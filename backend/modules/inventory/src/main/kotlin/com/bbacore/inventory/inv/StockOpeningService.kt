package com.bbacore.inventory.inv

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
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
 * UC-INV-019..022: the opening loads of stock (slice 12f; BR-INV-021, BR-INV-022; ADR-0016, amendment 4). Saving a load posts it:
 * its number, its products' inventory accounts fixed, one AP entry through `ledger.api.Postings` and one `APERTURA` per line, in
 * one transaction. The database holds the same agreement (`stock_opening_check`, `journal_entry_stock_opening_tg`) and the stock
 * trigger refuses a line where the product moved (`stock_movement_apply`); the service answers each refusal first with its code.
 *
 * Lock order of the record: the branch and the cost centre (shared), the counter account (shared), the products (`FOR NO KEY
 * UPDATE`, id order, the order of every stock writer), the number counter, then the ledger's own (accounts and values shared, the
 * period shared, the entry counter). The void: the load (`FOR NO KEY UPDATE`), the ledger's void (the period, the entry), the
 * products.
 */
@Service
internal class StockOpeningService(
    private val jdbc: JdbcClient,
    private val dimensions: Dimensions,
    private val accounts: Accounts,
    private val holds: List<AccountHolds>,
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
        val branchId: UUID,
        val costCenterId: UUID?,
        val cutDate: LocalDate,
        val counterAccountId: UUID,
        val total: Long,
        val lineCount: Int,
        val source: StockOpeningSource,
        val status: StockOpeningStatus,
        val entryId: UUID,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID?,
    )

    private class LineRow(
        val lineNo: Int,
        val product: OpeningProduct,
        val quantity: Long,
        val value: Long,
    )

    private class LockedProduct(
        val id: UUID,
        val code: String,
        val kind: String,
        val active: Boolean,
    )

    /** UC-INV-019. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: StockOpeningFilter,
    ): ListResponse<StockOpeningSummary> {
        val conditions = mutableListOf("o.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.branchId?.let {
            conditions += "o.branch_id = :branch"
            params["branch"] = it
        }
        if (filter.statuses.isNotEmpty()) {
            conditions += "o.status IN (:statuses)"
            params["statuses"] = filter.statuses.map { it.name }
        }
        filter.from?.let {
            conditions += "o.cut_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "o.cut_date <= :to"
            params["to"] = it
        }
        // The last key is the number, unique per company (stock_opening_number_uq), in the first key's direction so the list's index
        // serves either way.
        val tieBreak = if (request.sort.first().descending) ", o.number DESC" else ", o.number ASC"
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "cutDate" -> "o.cut_date"
                        "number" -> "o.number"
                        else -> error("not a sortable field: ${key.field}")
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + if (request.sort.none { it.field == "number" }) tieBreak else ""
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM stock_opening o WHERE ${conditions.joinToString(
                        " AND ",
                    )} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        val page = ListResponse.ofFetched(rows, request.size)
        val refs = references(page.items)
        return ListResponse(
            page.items.map { row ->
                StockOpeningSummary(
                    id = row.id,
                    number = row.number,
                    branch = refs.branch(row.branchId),
                    cutDate = row.cutDate,
                    counterAccount = refs.account(row.counterAccountId),
                    costCenter = row.costCenterId?.let { refs.costCenter(it) },
                    lineCount = row.lineCount,
                    total = row.total,
                    status = row.status,
                    source = row.source,
                    createdAt = row.createdAt,
                    createdBy = row.createdBy?.let { PersonRef(it, refs.people[it]) },
                )
            },
            page.page,
        )
    }

    /** UC-INV-020. */
    @Transactional(readOnly = true)
    fun get(id: UUID): StockOpeningResponse = response(find(id, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND))

    /** UC-INV-021. */
    @Transactional
    fun create(
        command: StockOpeningCommand,
        session: CurrentSession,
    ): StockOpeningResponse {
        val tenant = TenantContext.require()
        // Step 4: the branch and the cost centre, shared, each active (E3); the counter account, shared (E4).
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
        val account = accounts.find(listOf(command.counterAccountId), forShare = true)[command.counterAccountId]
        val errors =
            listOfNotNull(
                when {
                    branch == null -> FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
                    !branch.active -> FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_INACTIVE)
                    else -> null
                },
                when {
                    command.costCenterId == null -> null
                    costCenter == null -> FieldError(COST_CENTER_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
                    !costCenter.active -> FieldError(COST_CENTER_ID, FieldErrorCode.REFERENCE_INACTIVE)
                    else -> null
                },
                when {
                    account == null -> FieldError(COUNTER_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
                    // BR-INV-021 (provisional, a-59 b): an equity posting account no system role names and no bank account holds.
                    account.role != POSTING ||
                        account.family != EQUITY ||
                        account.systemRoles.isNotEmpty() ||
                        holds.any { it.holder(HOLD_ROLE, account.id) != null } ->
                        FieldError(COUNTER_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)
                    !account.usable -> FieldError(COUNTER_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)
                    else -> null
                },
            )
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        checkNotNull(branch)

        // Step 5: the products under their lock, in id order (E5), then their inventory accounts fixed (E8).
        val productIds = command.lines.map { it.productId }
        val locked =
            jdbc
                .sql(
                    "SELECT id, code, kind, active FROM product WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR NO KEY UPDATE",
                ).param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *productIds.toTypedArray()))
                .query { rs, _ ->
                    LockedProduct(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("kind"), rs.getBoolean("active"))
                }.list()
                .associateBy { it.id }
        val productErrors =
            command.lines.mapIndexedNotNull { index, line ->
                val product = locked[line.productId]
                val field = "$LINES[$index].$PRODUCT_ID"
                when {
                    product == null -> FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)
                    product.kind != ProductKind.PRODUCTO.name -> FieldError(field, FieldErrorCode.REFERENCE_NOT_ALLOWED) // BR-INV-003
                    !product.active -> FieldError(field, FieldErrorCode.REFERENCE_INACTIVE)
                    else -> null
                }
            }
        if (productErrors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = productErrors)
        // A2: an opening is not a purchase, so `purchasable` (BR-INV-017) is not asked.
        val postingAccounts = itemAccounts.fixOpening(productIds)
        command.lines.firstOrNull { postingAccounts[it.productId]?.inventoryAccountId == null }?.let {
            throw ApiException(
                InvErrorCode.INV_INVENTORY_ACCOUNT_MISSING,
                mapOf("product" to locked.getValue(it.productId).code),
            ) // E8
        }

        // Step 6: under those locks, no movement at the branch but a voided load's pair (E6), and none of those after the cut date
        // (E7, BR-INV-009).
        val moved = movedAtBranch(productIds, command.branchId)
        command.lines.withIndex().firstOrNull { it.value.productId in moved }?.let { (index, line) ->
            throw ApiException(
                InvErrorCode.INV_OPENING_HAS_MOVEMENTS,
                mapOf("line" to index + 1, "product" to locked.getValue(line.productId).code),
            )
        }
        val lastDates = lastDates(productIds, command.branchId)
        command.lines.firstOrNull { lastDates[it.productId]?.isAfter(command.cutDate) == true }?.let {
            throw ApiException(
                InvErrorCode.INV_MOVEMENT_BEFORE_LAST,
                mapOf("product" to locked.getValue(it.productId).code, "lastDate" to lastDates.getValue(it.productId).toString()),
            )
        }

        // Step 7: the number and the load.
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val number = numbers.next(SERIES, command.cutDate.year)
        val total = command.lines.sumOf { it.value }

        // Step 8: the entry, line n debiting line n's product, the last line crediting the counter account (BR-INV-021).
        val debits =
            command.lines.map { line ->
                val item = postingAccounts.getValue(line.productId)
                PostingLine(
                    accountId = checkNotNull(item.inventoryAccountId),
                    debit = line.value,
                    credit = 0,
                    description = "Carga inicial ${item.code}".take(MAX_DESCRIPTION),
                    branchId = command.branchId,
                    costCenterId = command.costCenterId,
                    businessLineId = item.businessLineId,
                )
            }
        val credit =
            PostingLine(
                accountId = command.counterAccountId,
                debit = 0,
                credit = total,
                description = "Carga inicial $number".take(MAX_DESCRIPTION),
                branchId = command.branchId,
                costCenterId = command.costCenterId,
            )
        // The entry first: the load names it by a foreign key checked at once. Its agreement with the load, the lines and the
        // movements is checked at commit (`journal_entry_stock_opening_tg`, `stock_opening_check`).
        // Slice 13b: BR-INV-021 keeps the cut date in an open month, so the load posts on it or not at all (the strict check, not
        // Postings.post's late posting, BR-JRN-018); the same period lock the posting takes next.
        postings.checkPeriod(command.cutDate)
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.STOCK_OPENING, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = command.cutDate,
                    concept = "Carga inicial $number · ${branch.name}".take(MAX_DESCRIPTION),
                    reference = number,
                    lines = debits + credit,
                    actor = session.userId,
                ),
            ) // E9: the ledger's codes, unchanged
        jdbc
            .sql(
                "INSERT INTO stock_opening (id, tenant_id, number, branch_id, cost_center_id, cut_date, counter_account_id, total, " +
                    "line_count, source, entry_id, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, " +
                    ":branch, :costCenter, :cutDate, :account, :total, :lineCount, :source, :entry, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("number", number)
            .param("branch", command.branchId)
            .param("costCenter", command.costCenterId)
            .param("cutDate", command.cutDate)
            .param("account", command.counterAccountId)
            .param("total", total)
            .param("lineCount", command.lines.size)
            .param("source", command.source.name)
            .param("entry", entry.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        command.lines.forEachIndexed { index, line ->
            jdbc
                .sql(
                    "INSERT INTO stock_opening_line (tenant_id, opening_id, line_no, product_id, quantity, value) " +
                        "VALUES (:tenant, :opening, :lineNo, :product, :quantity, :value)",
                ).param("tenant", tenant)
                .param("opening", id)
                .param("lineNo", index + 1)
                .param("product", line.productId)
                .param("quantity", line.quantity)
                .param("value", line.value)
                .update()
        }
        // Step 9: one APERTURA per line, in product id order (the lock order); the trigger refuses one where the product moved.
        command.lines.sortedBy { it.productId }.forEach { line ->
            movement(id, number, line.productId, command.branchId, command.cutDate, OPENING_IN, line.quantity, line.value, session, now)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "stock_opening.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "branch" to branch.code,
                        "cutDate" to command.cutDate.toString(),
                        "counterAccount" to account?.code,
                        "lineCount" to command.lines.size,
                        "total" to total,
                        "source" to command.source.name,
                        "entry" to entry.number,
                    ),
            ),
        )
        return response(checkNotNull(find(id, lock = false)))
    }

    /**
     * UC-INV-022: the whole load, by another person than its recorder (BR-APR-007), while each line's `APERTURA` is still the last
     * movement of its product at the branch (BR-INV-022). Locks, in the use case's order: the load, then the ledger's in `voidFor`
     * (each entry's period shared, the entry, the reversal's counter), then the products in id order, as the other voids that move
     * stock after their reversal. A refusal rolls everything back, the reversal's number included.
     */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): StockOpeningResponse {
        // Step 4: the load, locked; its version, its status and its recorder (E2, E6, E4, E3).
        val row = find(id, lock = true) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        if (row.status != StockOpeningStatus.CONTABILIZADA) {
            throw ApiException(InvErrorCode.INV_OPENING_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        refuseVoidByAuthor(DocumentType.STOCK_OPENING, row.createdBy, session.userId)

        // Step 5: the entry reversed on its own date, or today once its month is closed (BR-JRN-019; E7: the ledger's or a holder's
        // answer, unchanged). The stock below still leaves on the cut date (ADR-0023 amendment 1, point 2).
        val reversal = postings.voidFor(DocumentRef(DocumentType.STOCK_OPENING, id), reason, session.userId).single()

        // Step 6: the products, locked in id order; each line's APERTURA is still the last movement there (E5).
        val tenant = TenantContext.require()
        val lines = lines(id).sortedBy { it.product.id }
        val ids = SqlArrayValue("uuid", *lines.map { it.product.id }.toTypedArray())
        jdbc
            .sql("SELECT id FROM product WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR NO KEY UPDATE")
            .param("tenant", tenant)
            .param("ids", ids)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()
        val stillLast =
            jdbc
                .sql(
                    // The last movement of each product at the branch, by the stored balance's last sequence (C-003): one row each.
                    "SELECT b.product_id, m.kind, m.document_type, m.document_id FROM stock_balance b " +
                        "JOIN stock_movement m ON m.tenant_id = b.tenant_id AND m.product_id = b.product_id " +
                        "AND m.branch_id = b.branch_id AND m.sequence = b.last_sequence " +
                        "WHERE b.tenant_id = :tenant AND b.branch_id = :branch AND b.product_id = ANY(:ids) ORDER BY b.product_id",
                ).param("tenant", tenant)
                .param("branch", row.branchId)
                .param("ids", ids)
                .query { rs, _ ->
                    rs.getObject("product_id", UUID::class.java) to
                        (
                            rs.getString("kind") == OPENING_IN &&
                                rs.getString("document_type") == DocumentType.STOCK_OPENING.name &&
                                rs.getObject("document_id", UUID::class.java) == id
                        )
                }.list()
                .toMap()
        lines.firstOrNull { stillLast[it.product.id] != true }?.let {
            throw ApiException(InvErrorCode.INV_OPENING_MOVED, mapOf("product" to it.product.code))
        }

        // Step 7: one exit per line on the cut date, valued by the trigger at its APERTURA; the load ANULADA; the audit event.
        val now = clock.instant()
        lines.forEach { line ->
            movement(id, row.number, line.product.id, row.branchId, row.cutDate, OPENING_OUT, line.quantity, 0, session, now)
        }
        val updated =
            jdbc
                .sql(
                    "UPDATE stock_opening SET status = 'ANULADA', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("reason", reason)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the load was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "stock_opening.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to StockOpeningStatus.ANULADA.name,
                        "reason" to reason,
                        "reversal" to reversal.reversalNumber,
                    ),
            ),
        )
        return response(checkNotNull(find(id, lock = false)))
    }

    /** A movement of the load [id]: an `APERTURA` in, or an `ANULACION_APERTURA` out (the trigger values it at its APERTURA). */
    private fun movement(
        id: UUID,
        number: String,
        productId: UUID,
        branchId: UUID,
        date: LocalDate,
        kind: String,
        quantity: Long,
        value: Long,
        session: CurrentSession,
        now: Instant,
    ) {
        val inflow = kind == OPENING_IN
        jdbc
            .sql(
                "INSERT INTO stock_movement (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_in, quantity_out, " +
                    "value_in, document_type, document_id, document_number, created_at, created_by) VALUES (:id, :tenant, :product, " +
                    ":branch, :date, :kind, :in, :out, :value, 'STOCK_OPENING', :opening, :number, :now, :user)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("product", productId)
            .param("branch", branchId)
            .param("date", date)
            .param("kind", kind)
            .param("in", if (inflow) quantity else 0L)
            .param("out", if (inflow) 0L else quantity)
            .param("value", if (inflow) value else 0L)
            .param("opening", id)
            .param("number", number)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
    }

    // ---- reads -------------------------------------------------------------------------------------------------------------------

    /** The products among [ids] with a movement at [branch] other than a voided load's `APERTURA` and `ANULACION_APERTURA`. */
    private fun movedAtBranch(
        ids: List<UUID>,
        branch: UUID,
    ): Set<UUID> =
        jdbc
            .sql(
                "SELECT DISTINCT m.product_id FROM stock_movement m WHERE m.tenant_id = :tenant AND m.branch_id = :branch " +
                    "AND m.product_id = ANY(:ids) AND NOT (m.document_type IS NOT DISTINCT FROM 'STOCK_OPENING' AND EXISTS (" +
                    "SELECT 1 FROM stock_movement x WHERE x.tenant_id = m.tenant_id AND x.document_type = 'STOCK_OPENING' " +
                    "AND x.document_id = m.document_id AND x.product_id = m.product_id AND x.kind = 'ANULACION_APERTURA')) " +
                    "ORDER BY m.product_id",
            ).param("tenant", TenantContext.require())
            .param("branch", branch)
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ -> rs.getObject("product_id", UUID::class.java) }
            .set()

    /** The date of the last movement of each of [ids] at [branch], from the stored balance (C-003). */
    private fun lastDates(
        ids: List<UUID>,
        branch: UUID,
    ): Map<UUID, LocalDate> =
        jdbc
            .sql(
                "SELECT product_id, last_date FROM stock_balance WHERE tenant_id = :tenant AND branch_id = :branch " +
                    "AND product_id = ANY(:ids) AND last_date IS NOT NULL ORDER BY product_id",
            ).param("tenant", TenantContext.require())
            .param("branch", branch)
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ -> rs.getObject("product_id", UUID::class.java) to rs.getObject("last_date", LocalDate::class.java) }
            .list()
            .toMap()

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM stock_opening o WHERE o.tenant_id = :tenant AND o.id = :id" + if (lock) " FOR NO KEY UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun lines(id: UUID): List<LineRow> =
        jdbc
            .sql(
                "SELECT l.line_no, l.quantity, l.value, p.id, p.code, p.name, p.unit FROM stock_opening_line l " +
                    "JOIN product p ON p.tenant_id = l.tenant_id AND p.id = l.product_id " +
                    "WHERE l.tenant_id = :tenant AND l.opening_id = :id ORDER BY l.line_no",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                LineRow(
                    rs.getInt("line_no"),
                    OpeningProduct(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name"), rs.getString("unit")),
                    rs.getLong("quantity"),
                    rs.getLong("value"),
                )
            }.list()

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            branchId = rs.getObject("branch_id", UUID::class.java),
            costCenterId = rs.getObject("cost_center_id", UUID::class.java),
            cutDate = rs.getObject("cut_date", LocalDate::class.java),
            counterAccountId = rs.getObject("counter_account_id", UUID::class.java),
            total = rs.getLong("total"),
            lineCount = rs.getInt("line_count"),
            source = StockOpeningSource.valueOf(rs.getString("source")),
            status = StockOpeningStatus.valueOf(rs.getString("status")),
            entryId = rs.getObject("entry_id", UUID::class.java),
            voidReason = rs.getString("void_reason"),
            voidedAt = rs.instantOrNull("voided_at"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
        )

    /** The branches, cost centres, accounts and people [rows] name, one read each. */
    private inner class References(
        rows: List<Row>,
    ) {
        private val branches = dimensions.find(DimensionKind.BRANCH, rows.map { it.branchId }.distinct())
        private val costCenters = dimensions.find(DimensionKind.COST_CENTER, rows.mapNotNull { it.costCenterId }.distinct())
        private val accountRefs = accounts.find(rows.map { it.counterAccountId }.distinct())
        val people: Map<UUID, String> = actors.namesOf(rows.flatMap { listOfNotNull(it.createdBy, it.voidedBy) }.toSet())

        fun branch(id: UUID): BranchRef = checkNotNull(branches[id]).ref()

        fun costCenter(id: UUID): OpeningDimensionRef = checkNotNull(costCenters[id]).let { OpeningDimensionRef(it.id, it.code, it.name) }

        fun account(id: UUID): OpeningAccountRef = checkNotNull(accountRefs[id]).let { OpeningAccountRef(it.id, it.code, it.name) }
    }

    private fun references(rows: List<Row>) = References(rows)

    private fun response(row: Row): StockOpeningResponse {
        val refs = references(listOf(row))
        val entry = postings.states(listOf(row.entryId))[row.entryId]
        return StockOpeningResponse(
            id = row.id,
            version = row.version,
            number = row.number,
            branch = refs.branch(row.branchId),
            cutDate = row.cutDate,
            counterAccount = refs.account(row.counterAccountId),
            costCenter = row.costCenterId?.let { refs.costCenter(it) },
            lineCount = row.lineCount,
            total = row.total,
            status = row.status,
            source = row.source,
            lines =
                lines(row.id).map {
                    StockOpeningLineResponse(it.lineNo, it.product, it.quantity, it.value, unitCost(it.value, it.quantity))
                },
            entry = entry?.let { OpeningEntryRef(it.id, it.number, it.status, it.reversalId, it.reversalNumber) },
            voidReason = row.voidReason,
            voidedAt = row.voidedAt,
            voidedBy = row.voidedBy?.let { PersonRef(it, refs.people[it]) },
            createdAt = row.createdAt,
            createdBy = row.createdBy?.let { PersonRef(it, refs.people[it]) },
        )
    }

    companion object {
        const val SERIES = "INI"
        const val ENTITY = "stock_opening"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        const val COUNTER_ACCOUNT_ID = "counterAccountId"
        const val LINES = "lines"
        const val PRODUCT_ID = "productId"
        private const val POSTING = "POSTING"
        private const val EQUITY = "EQUITY"

        /** The role a counter account is asked of `AccountHolds` with: a role outside the subledger roles (as purchasing's expense lines). */
        private const val HOLD_ROLE = "CASH"
        private const val MAX_DESCRIPTION = 200

        private const val ENTRY_TYPE = "AP"
        private const val OPENING_IN = "APERTURA"
        private const val OPENING_OUT = "ANULACION_APERTURA"

        private const val COLUMNS =
            "o.id, o.number, o.branch_id, o.cost_center_id, o.cut_date, o.counter_account_id, o.total, o.line_count, o.source, " +
                "o.status, o.entry_id, o.void_reason, o.voided_at, o.voided_by, o.version, o.created_at, o.created_by"

        /** Cents per unit of [value] cents for [quantity] thousandths, round half up (UC-INV-020: display only). */
        fun unitCost(
            value: Long,
            quantity: Long,
        ): Long = (value.toBigDecimal() * 1000.toBigDecimal()).divide(quantity.toBigDecimal(), 0, java.math.RoundingMode.HALF_UP).toLong()
    }
}
