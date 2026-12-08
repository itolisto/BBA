package com.bbacore.inventory.inv

import com.bbacore.approval.api.ApprovalRound
import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundSummary
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.ItemPostingAccounts
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.AccountRef
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-INV-030..034: the stock adjustments (slice 17-adj; BR-INV-030..032). A request opens a round of one step (ADR-0017 amendment 8);
 * another person approves it, which moves the stock and posts one `AJ` entry through `ledger.api.Postings` on the approval's business
 * date, or rejects it. Nothing moves while it is pending; there is no void. The database holds the same agreement
 * (`stock_adjustment_check`, `journal_entry_stock_adjustment_tg`) and the stock trigger values each exit (`stock_movement_apply`);
 * the service answers each refusal first with its code.
 *
 * Lock order of the approval (UseCase-INV.md, "The stock adjustments"): the adjustment (`FOR NO KEY UPDATE`), its round (the engine's
 * step), the branch, cost centre and consumption account (shared), the products (`FOR NO KEY UPDATE`, id order, the order of every
 * stock writer), the ledger's own (accounts and values shared, the period shared, the entry counter), then the movements, whose
 * balances the stock trigger locks. A rejection locks the adjustment and its round only.
 */
@Service
internal class StockAdjustmentService(
    private val jdbc: JdbcClient,
    private val approvals: Approvals,
    private val dimensions: Dimensions,
    private val accounts: Accounts,
    private val holds: List<AccountHolds>,
    private val controlled: ItemControlledAccounts,
    private val systemAccounts: SystemAccounts,
    private val suppliers: Suppliers,
    private val itemAccounts: JdbcItemAccounts,
    private val postings: Postings,
    private val numbers: NumberSequences,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val requestedOn: LocalDate,
        val branchId: UUID,
        val costCenterId: UUID?,
        val reason: AdjustmentReason,
        val supplierId: UUID?,
        val countReference: String?,
        val consumptionAccountId: UUID?,
        val notes: String?,
        val lineCount: Int,
        val status: StockAdjustmentStatus,
        val roundId: UUID,
        val appliedOn: LocalDate?,
        val entryId: UUID?,
        val valueIn: Long?,
        val valueOut: Long?,
        val rejectionReason: String?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
    )

    private class LineRow(
        val lineNo: Int,
        val product: AdjustmentProduct,
        val direction: AdjustmentDirection,
        val quantity: Long,
        val value: Long?,
    )

    private class LockedProduct(
        val id: UUID,
        val code: String,
        val kind: String,
        val active: Boolean,
        val consumable: Boolean,
    )

    /** A product's stock at a branch: thousandths and cents. */
    private class Balance(
        val quantity: Long,
        val value: Long,
    )

    /** UC-INV-030. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: StockAdjustmentFilter,
        session: CurrentSession,
    ): ListResponse<StockAdjustmentSummary> {
        val conditions = mutableListOf("a.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += "a.status IN (:statuses)"
            params["statuses"] = filter.statuses.map { it.name }
        }
        val reasons =
            filter.reasons
                .ifEmpty { AdjustmentReason.entries.toSet() }
                .filter { reason -> filter.direction == null || reason.allows(filter.direction) }
        if (reasons.size < AdjustmentReason.entries.size) {
            if (reasons.isEmpty()) conditions += "false" else conditions += "a.reason IN (:reasons)"
            params["reasons"] = reasons.map { it.name }.ifEmpty { listOf("") }
        }
        filter.branchId?.let {
            conditions += "a.branch_id = :branch"
            params["branch"] = it
        }
        filter.from?.let {
            conditions += "a.requested_on >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "a.requested_on <= :to"
            params["to"] = it
        }
        filter.text?.let {
            val like = "LIKE :q ESCAPE '\\'"
            conditions +=
                "(${ProductService.folded("a.number")} $like OR ${ProductService.folded("a.count_reference")} $like OR EXISTS (" +
                "SELECT 1 FROM stock_adjustment_line l JOIN product p ON p.tenant_id = l.tenant_id AND p.id = l.product_id " +
                "WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id AND (${ProductService.folded("p.code")} $like " +
                "OR ${ProductService.folded("p.name")} $like)))"
            params["q"] = ProductService.like(ProductService.fold(it))
        }
        val where = conditions.joinToString(" AND ")
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "number" -> "a.number"
                        "requestedOn" -> "a.requested_on"
                        else -> error("not a sortable field: ${key.field}")
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", a.id"
        val rows =
            jdbc
                .sql("SELECT $COLUMNS FROM stock_adjustment a WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM stock_adjustment a WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val page = rows.take(request.size)
        val refs = References(page, session)
        return ListResponse(
            page.map { summary(it, refs, session) },
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** UC-INV-031. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): StockAdjustmentResponse = response(find(id, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND), session)

    /** UC-INV-032. */
    @Transactional
    fun create(
        command: StockAdjustmentCommand,
        session: CurrentSession,
    ): StockAdjustmentResponse {
        val tenant = TenantContext.require()
        // Step 4: the references, shared (E3), then the products (E3), then the consumption's own refusals (E4, E5).
        val values =
            dimensions.findAll(
                mapOf(
                    DimensionKind.BRANCH to listOf(command.branchId),
                    DimensionKind.COST_CENTER to listOfNotNull(command.costCenterId),
                ),
                forShare = true,
            )
        val branch = values[DimensionKind.BRANCH]?.get(command.branchId)
        val costCenter = command.costCenterId?.let { values[DimensionKind.COST_CENTER]?.get(it) }
        val supplier = command.supplierId?.let { suppliers.find(listOf(it), forShare = true)[it] }
        val account = command.consumptionAccountId?.let { accounts.find(listOf(it), forShare = true)[it] }
        val productIds = command.lines.map { it.productId }
        val locked = products(productIds, lock = "FOR SHARE")
        val errors =
            listOfNotNull(
                activeError(BRANCH_ID, branch?.active),
                command.costCenterId?.let { activeError(COST_CENTER_ID, costCenter?.active) },
                FieldError(SUPPLIER_ID, FieldErrorCode.REFERENCE_NOT_FOUND).takeIf { command.supplierId != null && supplier == null },
                FieldError(CONSUMPTION_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
                    .takeIf { command.consumptionAccountId != null && account == null },
            ) + productErrors(command.lines.map { it.productId }, locked)
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        checkNotNull(branch)
        if (command.reason.takesConsumptionAccount) {
            consumable(command.lines.map { it.productId }, locked) // E4
            account?.let { consumptionAccountRefusal(it) }?.let { throw it } // E5
        }

        // Step 5: each exit against the branch's stock now (E6, BR-INV-002); the stock is not reserved.
        val balances = balances(productIds, command.branchId)
        command.lines.filter { it.direction == AdjustmentDirection.SALIDA }.forEach { line ->
            val available = balances[line.productId]?.quantity ?: 0L
            if (line.quantity > available) {
                throw insufficient(locked.getValue(line.productId).code, branch.code, available, line.quantity)
            }
        }
        val now = clock.instant()
        val today = BusinessDate.today(clock)
        val id = UuidV7.generate(now)
        val round = approvals.submit(Subject(SubjectType.STOCK_ADJUSTMENT, id), session.userId)
        val number = numbers.next(SERIES, today.year)
        jdbc
            .sql(
                "INSERT INTO stock_adjustment (id, tenant_id, number, requested_on, branch_id, cost_center_id, reason, supplier_id, " +
                    "count_reference, consumption_account_id, notes, line_count, current_round_id, created_at, created_by, updated_at, " +
                    "updated_by) VALUES (:id, :tenant, :number, :today, :branch, :costCenter, :reason, :supplier, :countReference, " +
                    ":account, :notes, :lineCount, :round, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("number", number)
            .param("today", today)
            .param("branch", command.branchId)
            .param("costCenter", command.costCenterId)
            .param("reason", command.reason.name)
            .param("supplier", command.supplierId)
            .param("countReference", command.countReference)
            .param("account", command.consumptionAccountId)
            .param("notes", command.notes)
            .param("lineCount", command.lines.size)
            .param("round", round.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        command.lines.forEachIndexed { index, line ->
            jdbc
                .sql(
                    "INSERT INTO stock_adjustment_line (tenant_id, adjustment_id, line_no, product_id, direction, quantity, value) " +
                        "VALUES (:tenant, :adjustment, :lineNo, :product, :direction, :quantity, :value)",
                ).param("tenant", tenant)
                .param("adjustment", id)
                .param("lineNo", index + 1)
                .param("product", line.productId)
                .param("direction", line.direction.name)
                .param("quantity", line.quantity)
                .param("value", line.value)
                .update()
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "stock_adjustment.request",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "branch" to branch.code,
                        "reason" to command.reason.name,
                        // Products and quantities only: no value reaches the audit of a request (UC-INV-032).
                        "lines" to
                            command.lines.map {
                                mapOf(
                                    "product" to locked.getValue(it.productId).code,
                                    "direction" to it.direction.name,
                                    "quantity" to it.quantity,
                                )
                            },
                    ),
            ),
        )
        return response(checkNotNull(find(id, lock = false)), session)
    }

    /** UC-INV-033: the stock moves and the entry posts, in this transaction, on the approval's business date. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        values: List<StockAdjustmentValueRequest>,
        session: CurrentSession,
    ): StockAdjustmentResponse {
        val tenant = TenantContext.require()
        // Step 3: the adjustment, locked; its version and status (E8, E2); the values sent and those missing (A1, E5).
        val row = locked(id, expectedVersion)
        val lines = lines(id)
        val sent = sentValues(lines, values)
        lines
            .firstOrNull { it.direction == AdjustmentDirection.ENTRADA && it.value == null && it.lineNo !in sent }
            ?.let { throw ApiException(InvErrorCode.INV_ADJUSTMENT_VALUE_REQUIRED, mapOf("line" to it.lineNo)) }

        // Step 4: the APPROVE step (E3: APR_SEGREGATION_OF_DUTIES).
        approvals.approve(row.roundId, session.userId)

        // Step 5: everything the request checked, again (E6), then the products locked in id order and their accounts fixed.
        val dims =
            dimensions.findAll(
                mapOf(DimensionKind.BRANCH to listOf(row.branchId), DimensionKind.COST_CENTER to listOfNotNull(row.costCenterId)),
                forShare = true,
            )
        val branch = checkNotNull(dims[DimensionKind.BRANCH]?.get(row.branchId))
        val dimensionErrors =
            listOfNotNull(
                activeError(BRANCH_ID, branch.active),
                row.costCenterId?.let { activeError(COST_CENTER_ID, dims[DimensionKind.COST_CENTER]?.get(it)?.active) },
            )
        if (dimensionErrors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = dimensionErrors)
        val counterAccount =
            if (row.reason.takesConsumptionAccount) {
                val accountId = checkNotNull(row.consumptionAccountId)
                val account = checkNotNull(accounts.find(listOf(accountId), forShare = true)[accountId])
                consumptionAccountRefusal(account)?.let { throw it }
                accountId
            } else {
                systemAccounts.accountFor(ROLE)
                    ?: throw ApiException(InvErrorCode.INV_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE))
            }
        val productIds = lines.map { it.product.id }
        val locked = products(productIds, lock = "FOR NO KEY UPDATE")
        val productErrors = productErrors(productIds, locked)
        if (productErrors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = productErrors)
        if (row.reason.takesConsumptionAccount) consumable(productIds, locked)
        // BR-INV-015: an entry that is a product's first movement fixes its inventory account, as an opening load's.
        val itemsAccounts = itemAccounts.fixLocked(productIds)
        lines.firstOrNull { itemsAccounts[it.product.id]?.inventoryAccountId == null }?.let {
            throw ApiException(InvErrorCode.INV_INVENTORY_ACCOUNT_MISSING, mapOf("product" to it.product.code))
        }

        // Step 6: each exit valued at the branch's average under the product's lock (BR-INV-001; E4, BR-INV-002), each entry its
        // own value or the one sent now.
        val balances = balances(productIds, row.branchId)
        val valued =
            lines.map { line ->
                val value =
                    when (line.direction) {
                        AdjustmentDirection.ENTRADA -> line.value ?: sent.getValue(line.lineNo)
                        AdjustmentDirection.SALIDA -> {
                            val balance = balances[line.product.id] ?: Balance(0, 0)
                            if (line.quantity > balance.quantity) {
                                throw insufficient(line.product.code, branch.code, balance.quantity, line.quantity)
                            }
                            exitValue(balance.quantity, balance.value, line.quantity)
                        }
                    }
                line to value
            }
        val valueIn = valued.filter { it.first.direction == AdjustmentDirection.ENTRADA }.sumOf { it.second }
        val valueOut = valued.filter { it.first.direction == AdjustmentDirection.SALIDA }.sumOf { it.second }
        valued.filter { it.first.value == null }.forEach { (line, value) ->
            jdbc
                .sql(
                    "UPDATE stock_adjustment_line SET value = :value WHERE tenant_id = :tenant AND adjustment_id = :id " +
                        "AND line_no = :lineNo AND value IS NULL",
                ).param("value", value)
                .param("tenant", tenant)
                .param("id", id)
                .param("lineNo", line.lineNo)
                .update()
        }

        val today = BusinessDate.today(clock)
        val entry =
            entryLines(valued, itemsAccounts, counterAccount, row).takeIf { it.isNotEmpty() }?.let { postingLines ->
                postings.post(
                    PostingCommand(
                        document = DocumentRef(DocumentType.STOCK_ADJUSTMENT, id),
                        purpose = PostingPurpose.MAIN,
                        type = ENTRY_TYPE,
                        date = today,
                        concept = "Ajuste de inventario ${row.number} · ${branch.name}".take(MAX_DESCRIPTION),
                        reference = row.number,
                        lines = postingLines,
                        actor = session.userId,
                    ),
                ) // E7: the ledger's codes, unchanged
            }

        // Step 7: one movement per line, in product id order (the lock order); the trigger values each exit as step 6 did.
        val now = clock.instant()
        valued.sortedBy { it.first.product.id }.forEach { (line, value) ->
            val moved = movement(row, line, value, today, session, now)
            check(moved == value) { "the stock trigger valued ${line.product.code}'s exit at $moved, the service at $value" }
        }
        val updated =
            jdbc
                .sql(
                    "UPDATE stock_adjustment SET status = 'APLICADO', applied_on = :today, entry_id = :entry, value_in = :valueIn, " +
                        "value_out = :valueOut, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("today", today)
                .param("entry", entry?.id)
                .param("valueIn", valueIn)
                .param("valueOut", valueOut)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the adjustment was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "stock_adjustment.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to StockAdjustmentStatus.APLICADO.name,
                        "entry" to entry?.number,
                        "valueIn" to valueIn,
                        "valueOut" to valueOut,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return response(checkNotNull(find(id, lock = false)), session)
    }

    /** UC-INV-034. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): StockAdjustmentResponse {
        val row = locked(id, expectedVersion)
        approvals.reject(row.roundId, session.userId, reason) // E4
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE stock_adjustment SET status = 'RECHAZADO', rejection_reason = :reason, updated_at = :now, " +
                        "updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("reason", reason)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the adjustment was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "stock_adjustment.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to StockAdjustmentStatus.RECHAZADO.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return response(checkNotNull(find(id, lock = false)), session)
    }

    // ---- the approval's parts ----------------------------------------------------------------------------------------------------

    private fun locked(
        id: UUID,
        expectedVersion: Long,
    ): Row {
        val row = find(id, lock = true) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        if (row.status != StockAdjustmentStatus.PENDIENTE) {
            throw ApiException(InvErrorCode.INV_ADJUSTMENT_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        return row
    }

    /** A1: the values sent, each for an entry line of this adjustment that has none, once; anything else is `NOT_ALLOWED_VALUE`. */
    private fun sentValues(
        lines: List<LineRow>,
        values: List<StockAdjustmentValueRequest>,
    ): Map<Int, Long> {
        val byNo = lines.associateBy { it.lineNo }
        val errors = mutableListOf<FieldError>()
        val seen = mutableSetOf<Int>()
        values.forEachIndexed { index, value ->
            val line = byNo[value.lineNo]
            when {
                !seen.add(value.lineNo) -> errors += FieldError("$LINES[$index].$LINE_NO", FieldErrorCode.NOT_UNIQUE)
                line == null || line.direction != AdjustmentDirection.ENTRADA || line.value != null ->
                    errors += FieldError("$LINES[$index].$VALUE", FieldErrorCode.NOT_ALLOWED_VALUE)
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return values.associate { it.lineNo to it.value }
    }

    /**
     * BR-INV-031: line n of the entry is the n-th line of a value above zero, on its product's fixed inventory account (a debit for an
     * entry, a credit for an exit), with the branch, the cost centre and the item's business line; then one counterpart per business
     * line, in the order the lines name them, for its net on [counterAccount] (a debit when more goes out than comes in); a business
     * line whose sides are worth the same has none (A2). Empty when no line has a value.
     */
    private fun entryLines(
        valued: List<Pair<LineRow, Long>>,
        items: Map<UUID, ItemPostingAccounts>,
        counterAccount: UUID,
        row: Row,
    ): List<PostingLine> {
        val withValue = valued.filter { it.second > 0 }
        val productLines =
            withValue.map { (line, value) ->
                val item = items.getValue(line.product.id)
                val entry = line.direction == AdjustmentDirection.ENTRADA
                PostingLine(
                    accountId = checkNotNull(item.inventoryAccountId),
                    debit = if (entry) value else 0,
                    credit = if (entry) 0 else value,
                    description = "Ajuste ${row.number} ${item.code}".take(MAX_DESCRIPTION),
                    branchId = row.branchId,
                    costCenterId = row.costCenterId,
                    businessLineId = item.businessLineId,
                )
            }
        val counterparts =
            productLines
                .groupBy { it.businessLineId }
                .mapNotNull { (businessLine, group) ->
                    val net = group.sumOf { it.credit } - group.sumOf { it.debit }
                    if (net == 0L) {
                        null
                    } else {
                        PostingLine(
                            accountId = counterAccount,
                            debit = if (net > 0) net else 0,
                            credit = if (net < 0) -net else 0,
                            description = "Ajuste de inventario ${row.number}".take(MAX_DESCRIPTION),
                            branchId = row.branchId,
                            costCenterId = row.costCenterId,
                            businessLineId = businessLine,
                        )
                    }
                }
        return productLines + counterparts
    }

    /** A movement of [line] dated [date]; answers what it moved in or out (the trigger values an exit, whatever is sent). */
    private fun movement(
        row: Row,
        line: LineRow,
        value: Long,
        date: LocalDate,
        session: CurrentSession,
        now: Instant,
    ): Long {
        val entry = line.direction == AdjustmentDirection.ENTRADA
        return jdbc
            .sql(
                "INSERT INTO stock_movement (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_in, quantity_out, " +
                    "value_in, document_type, document_id, document_number, created_at, created_by) VALUES (:id, :tenant, :product, " +
                    ":branch, :date, :kind, :in, :out, :value, 'STOCK_ADJUSTMENT', :adjustment, :number, :now, :user) " +
                    "RETURNING value_in + value_out",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("product", line.product.id)
            .param("branch", row.branchId)
            .param("date", date)
            .param("kind", if (entry) KIND_IN else KIND_OUT)
            .param("in", if (entry) line.quantity else 0L)
            .param("out", if (entry) 0L else line.quantity)
            .param("value", if (entry) value else 0L)
            .param("adjustment", row.id)
            .param("number", row.number)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .query(Long::class.java)
            .single()
    }

    // ---- checks ------------------------------------------------------------------------------------------------------------------

    private fun activeError(
        field: String,
        active: Boolean?,
    ): FieldError? =
        when (active) {
            null -> FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)
            false -> FieldError(field, FieldErrorCode.REFERENCE_INACTIVE)
            true -> null
        }

    /** E3: each line's product the company's (`REFERENCE_NOT_FOUND`), a `PRODUCTO` (BR-INV-003) and active. */
    private fun productErrors(
        ids: List<UUID>,
        locked: Map<UUID, LockedProduct>,
    ): List<FieldError> =
        ids.mapIndexedNotNull { index, id ->
            val product = locked[id]
            val field = "$LINES[$index].$PRODUCT_ID"
            when {
                product == null -> FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)
                product.kind != ProductKind.PRODUCTO.name -> FieldError(field, FieldErrorCode.REFERENCE_NOT_ALLOWED)
                !product.active -> FieldError(field, FieldErrorCode.REFERENCE_INACTIVE)
                else -> null
            }
        }

    /** BR-INV-032, BR-INV-017: each line's product available for internal consumption (E4), the first by line. */
    private fun consumable(
        ids: List<UUID>,
        locked: Map<UUID, LockedProduct>,
    ) {
        ids.withIndex().firstOrNull { !locked.getValue(it.value).consumable }?.let { (index, id) ->
            throw ApiException(
                InvErrorCode.INV_PRODUCT_NOT_FOR_CONSUMPTION,
                mapOf("line" to index + 1, "product" to locked.getValue(id).code),
            )
        }
    }

    /**
     * BR-INV-032: the consumption account is an active posting account of family 6 that passes a supplier invoice's expense line's
     * test (BR-PAY-009): no system role names it, not in the group of a subledger role's account, not a bank account's ledger account,
     * not an item's or a node's account nor in the group of one named as inventory. The first failing reason, in this order; null
     * when allowed.
     */
    private fun consumptionAccountRefusal(account: AccountRef): ApiException? {
        val reason =
            when {
                account.role != POSTING -> "NOT_POSTING"
                account.status != ACTIVE -> "INACTIVE"
                account.family != EXPENSE -> "NOT_EXPENSE"
                account.systemRoles.isNotEmpty() -> "SYSTEM_ROLE"
                account.subledgerGroup -> "SUBLEDGER_GROUP"
                holds.any { it.holder(HOLD_ROLE, account.id) != null } -> "BANK_ACCOUNT"
                account.id in controlled.controlledAmong(listOf(account.id)) -> "ITEM_ACCOUNT"
                else -> return null
            }
        return ApiException(InvErrorCode.INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED, mapOf("reason" to reason))
    }

    private fun insufficient(
        product: String,
        branch: String,
        available: Long,
        requested: Long,
    ) = ApiException(
        InvErrorCode.INV_INSUFFICIENT_STOCK,
        mapOf("product" to product, "branch" to branch, "available" to available, "requested" to requested),
    )

    // ---- reads -------------------------------------------------------------------------------------------------------------------

    /** The products among [ids], read under [lock] in id order. */
    private fun products(
        ids: List<UUID>,
        lock: String,
    ): Map<UUID, LockedProduct> =
        jdbc
            .sql("SELECT id, code, kind, active, consumable FROM product WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id $lock")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                LockedProduct(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("kind"),
                    rs.getBoolean("active"),
                    rs.getBoolean("consumable"),
                )
            }.list()
            .associateBy { it.id }

    /** The stock of each of [ids] at [branch] that has a record there. */
    private fun balances(
        ids: Collection<UUID>,
        branch: UUID,
    ): Map<UUID, Balance> =
        jdbc
            .sql(
                "SELECT product_id, quantity, value FROM stock_balance WHERE tenant_id = :tenant AND branch_id = :branch " +
                    "AND product_id = ANY(:ids) ORDER BY product_id",
            ).param("tenant", TenantContext.require())
            .param("branch", branch)
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("product_id", UUID::class.java) to Balance(rs.getLong("quantity"), rs.getLong("value")) }
            .list()
            .toMap()

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM stock_adjustment a WHERE a.tenant_id = :tenant AND a.id = :id" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun lines(id: UUID): List<LineRow> =
        jdbc
            .sql(
                "SELECT l.line_no, l.direction, l.quantity, l.value, p.id, p.code, p.name, p.unit, p.consumable " +
                    "FROM stock_adjustment_line l JOIN product p ON p.tenant_id = l.tenant_id AND p.id = l.product_id " +
                    "WHERE l.tenant_id = :tenant AND l.adjustment_id = :id ORDER BY l.line_no",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                LineRow(
                    rs.getInt("line_no"),
                    AdjustmentProduct(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("unit"),
                        rs.getBoolean("consumable"),
                    ),
                    AdjustmentDirection.valueOf(rs.getString("direction")),
                    rs.getLong("quantity"),
                    rs.getObject("value", java.lang.Long::class.java)?.toLong(),
                )
            }.list()

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            requestedOn = rs.getObject("requested_on", LocalDate::class.java),
            branchId = rs.getObject("branch_id", UUID::class.java),
            costCenterId = rs.getObject("cost_center_id", UUID::class.java),
            reason = AdjustmentReason.valueOf(rs.getString("reason")),
            supplierId = rs.getObject("supplier_id", UUID::class.java),
            countReference = rs.getString("count_reference"),
            consumptionAccountId = rs.getObject("consumption_account_id", UUID::class.java),
            notes = rs.getString("notes"),
            lineCount = rs.getInt("line_count"),
            status = StockAdjustmentStatus.valueOf(rs.getString("status")),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            appliedOn = rs.getObject("applied_on", LocalDate::class.java),
            entryId = rs.getObject("entry_id", UUID::class.java),
            valueIn = rs.getObject("value_in", java.lang.Long::class.java)?.toLong(),
            valueOut = rs.getObject("value_out", java.lang.Long::class.java)?.toLong(),
            rejectionReason = rs.getString("rejection_reason"),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
        )

    // ---- answers -----------------------------------------------------------------------------------------------------------------

    /** BR-INV-030 (the user's decision 1): the values of this adjustment, to a holder of these permissions or its requester. */
    private fun canSeeValues(
        row: Row,
        session: CurrentSession,
    ): Boolean =
        InvPermissions.STOCK_COST_READ in session.permissions ||
            InvPermissions.STOCK_ADJUSTMENT_APPROVE in session.permissions ||
            (InvPermissions.STOCK_ADJUSTMENT_CREATE in session.permissions && row.createdBy == session.userId)

    /** The branches, cost centres, suppliers, rounds, entries and people [rows] name, one read each. */
    private inner class References(
        rows: List<Row>,
        session: CurrentSession,
    ) {
        private val branches = dimensions.find(DimensionKind.BRANCH, rows.map { it.branchId }.distinct())
        private val costCenters = dimensions.find(DimensionKind.COST_CENTER, rows.mapNotNull { it.costCenterId }.distinct())
        private val supplierRefs =
            if (InvPermissions.SUPPLIER_READ in session.permissions) {
                suppliers.find(rows.mapNotNull { it.supplierId }.distinct())
            } else {
                emptyMap()
            }
        private val entries =
            if (JOURNAL_READ in session.permissions) postings.states(rows.mapNotNull { it.entryId }.distinct()) else emptyMap()
        val rounds: Map<UUID, RoundSummary> = approvals.summaries(rows.map { it.roundId })
        val people: Map<UUID, String> =
            actors.namesOf((rows.map { it.createdBy } + rounds.values.mapNotNull { it.closedBy }).toSet())

        fun branch(id: UUID): BranchRef = checkNotNull(branches[id]).ref()

        fun costCenter(id: UUID?): AdjustmentRef? =
            id?.let { checkNotNull(costCenters[it]) }?.let { AdjustmentRef(it.id, it.code, it.name) }

        fun supplier(id: UUID?): AdjustmentRef? = id?.let { supplierRefs[it] }?.let { AdjustmentRef(it.id, it.code, it.legalName) }

        fun entry(id: UUID?): AdjustmentEntryRef? = id?.let { entries[it] }?.let { AdjustmentEntryRef(it.id, it.number) }

        fun person(id: UUID): PersonRef = PersonRef(id, people[id])
    }

    private fun summary(
        row: Row,
        refs: References,
        session: CurrentSession,
    ): StockAdjustmentSummary {
        val round = checkNotNull(refs.rounds[row.roundId])
        val values = canSeeValues(row, session)
        return StockAdjustmentSummary(
            id = row.id,
            number = row.number,
            requestedOn = row.requestedOn,
            branch = refs.branch(row.branchId),
            costCenter = refs.costCenter(row.costCenterId),
            reason = row.reason,
            supplier = refs.supplier(row.supplierId),
            countReference = row.countReference,
            lineCount = row.lineCount,
            status = row.status,
            valueIn = row.valueIn.takeIf { values },
            valueOut = row.valueOut.takeIf { values },
            requestedBy = refs.person(row.createdBy),
            decidedBy = round.closedBy?.let { refs.person(it) },
            decidedAt = round.closedAt,
            appliedOn = row.appliedOn,
            rejectionReason = row.rejectionReason,
            entry = refs.entry(row.entryId),
            version = row.version,
            createdAt = row.createdAt,
            updatedAt = row.updatedAt,
        )
    }

    private fun response(
        row: Row,
        session: CurrentSession,
    ): StockAdjustmentResponse {
        val refs = References(listOf(row), session)
        val summary = summary(row, refs, session)
        val values = canSeeValues(row, session)
        val pending = row.status == StockAdjustmentStatus.PENDIENTE
        val lines = lines(row.id)
        val balances = if (pending) balances(lines.map { it.product.id }, row.branchId) else emptyMap()
        val history: ApprovalRound = approvals.history(Subject(SubjectType.STOCK_ADJUSTMENT, row.id)).first { it.id == row.roundId }
        val stepPeople = actors.namesOf(history.steps.map { it.actorId }.toSet())
        val account = row.consumptionAccountId?.let { accounts.find(listOf(it))[it] }
        return StockAdjustmentResponse(
            id = row.id,
            number = row.number,
            requestedOn = row.requestedOn,
            branch = summary.branch,
            costCenter = summary.costCenter,
            reason = row.reason,
            supplier = summary.supplier,
            countReference = row.countReference,
            consumptionAccount = account?.let { AdjustmentRef(it.id, it.code, it.name) },
            notes = row.notes,
            lineCount = row.lineCount,
            status = row.status,
            valueIn = summary.valueIn,
            valueOut = summary.valueOut,
            requestedBy = summary.requestedBy,
            decidedBy = summary.decidedBy,
            decidedAt = summary.decidedAt,
            appliedOn = row.appliedOn,
            rejectionReason = row.rejectionReason,
            entry = summary.entry,
            canSeeValues = values,
            round =
                AdjustmentRound(
                    number = history.number,
                    status = history.status.name,
                    steps =
                        history.steps.map {
                            AdjustmentRoundStep(
                                it.kind.name,
                                PersonRef(it.actorId, stepPeople[it.actorId]),
                                it.occurredAt,
                                it.reason,
                            )
                        },
                ),
            lines =
                lines.map { line ->
                    val balance = if (pending) balances[line.product.id] ?: Balance(0, 0) else null
                    val average = balance?.takeIf { values && it.quantity > 0 }?.let { StockOpeningService.unitCost(it.value, it.quantity) }
                    StockAdjustmentLineResponse(
                        lineNo = line.lineNo,
                        product = line.product,
                        direction = line.direction,
                        quantity = line.quantity,
                        value = line.value.takeIf { values },
                        available = balance?.quantity,
                        averageCost = average,
                        estimatedValue =
                            balance
                                ?.takeIf { values && line.direction == AdjustmentDirection.SALIDA && line.quantity <= it.quantity }
                                ?.let { exitValue(it.quantity, it.value, line.quantity) },
                    )
                },
            version = row.version,
            createdAt = row.createdAt,
            updatedAt = row.updatedAt,
        )
    }

    companion object {
        const val SERIES = "AJI"
        const val ENTITY = "stock_adjustment"
        const val ROLE = "INVENTORY_ADJUSTMENT"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        const val SUPPLIER_ID = "supplierId"
        const val CONSUMPTION_ACCOUNT_ID = "consumptionAccountId"
        const val LINES = "lines"
        const val LINE_NO = "lineNo"
        const val PRODUCT_ID = "productId"
        const val VALUE = "value"
        private const val JOURNAL_READ = "journal.read"
        private const val POSTING = "POSTING"
        private const val ACTIVE = "ACTIVE"
        private const val EXPENSE = "EXPENSE"

        /** The role an account is asked of `AccountHolds` with: one outside the subledger roles (as purchasing's expense lines). */
        private const val HOLD_ROLE = "CASH"
        private const val MAX_DESCRIPTION = 200
        private const val ENTRY_TYPE = "AJ"
        private const val KIND_IN = "AJUSTE_ENTRADA"
        private const val KIND_OUT = "AJUSTE_SALIDA"

        private const val COLUMNS =
            "a.id, a.number, a.requested_on, a.branch_id, a.cost_center_id, a.reason, a.supplier_id, a.count_reference, " +
                "a.consumption_account_id, a.notes, a.line_count, a.status, a.current_round_id, a.applied_on, a.entry_id, a.value_in, " +
                "a.value_out, a.rejection_reason, a.version, a.created_at, a.created_by, a.updated_at"

        /**
         * BR-INV-001: what an exit of [quantity] takes out of a stock of [stock] thousandths worth [value] cents: the whole value when it
         * empties the stock, else its share at the average cost, half up, exactly as `stock_movement_apply` computes it.
         */
        fun exitValue(
            stock: Long,
            value: Long,
            quantity: Long,
        ): Long =
            if (quantity == stock) {
                value
            } else {
                (value.toBigInteger() * quantity.toBigInteger() * 2.toBigInteger() + stock.toBigInteger())
                    .divide(stock.toBigInteger() * 2.toBigInteger())
                    .toLong()
            }
    }
}
