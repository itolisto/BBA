package com.bbacore.purchasing.pur

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundRole
import com.bbacore.approval.api.RoundSummary
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.barredFor
import com.bbacore.approval.api.segregationOfDuties
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.ProductRef
import com.bbacore.inventory.api.Products
import com.bbacore.inventory.api.productNotForPurchase
import com.bbacore.kernel.UuidV7
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.SupplierRef
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.error.AccessErrorCode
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
 * UC-PUR-001..009: purchase orders. Plain SQL with a lock and a conditional update for every write, as the other guarded documents
 * (backend/CLAUDE.md, "Persistence"); the database keeps the same rules (migration `pur_purchase_order`). An order posts nothing
 * and moves no stock.
 *
 * Lock order (UseCase-PUR.md, "Lock order"). Create: the supplier, branch, cost centre and products `FOR SHARE`, then the `OC`
 * counter, then the insert. Every action: the order's row `FOR NO KEY UPDATE`, then the supplier `FOR SHARE` (and the branch,
 * cost centre and products when they are checked), then the round through `Approvals`. So two actions on one order queue on its
 * row and never deadlock.
 */
@Service
internal class PurchaseOrderService(
    private val jdbc: JdbcClient,
    private val suppliers: Suppliers,
    private val products: Products,
    private val dimensions: Dimensions,
    /** BR-PUR-026: the test of a line's account, the invoice's own. */
    private val accountChecks: LineAccountChecks,
    /** BR-PUR-027: the cells of the lines, as the posting resolves them. */
    private val lineCells: LineCells,
    private val numbers: NumberSequences,
    private val approvals: Approvals,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val status: OrderStatus,
        val orderDate: LocalDate,
        val requiredDate: LocalDate,
        val supplierId: UUID,
        val branchId: UUID,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val quoteReference: String?,
        val notes: String?,
        val currency: String,
        val total: Long,
        val lineCount: Int,
        val approvalLevel: Int,
        val roundId: UUID?,
        val cancelReason: String?,
        val cancelledAt: Instant?,
        val cancelledBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
        val revisionNo: Int,
    )

    /** UC-PUR-001. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: OrderFilter,
        session: CurrentSession,
    ): ListResponse<PurchaseOrderResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "status IN (:statuses)"
            params["statuses"] = it.map { s -> s.name }
        }
        filter.supplierId?.let {
            conditions += "supplier_id = :supplier"
            params["supplier"] = it
        }
        filter.branchId?.let {
            conditions += "branch_id = :branch"
            params["branch"] = it
        }
        filter.from?.let {
            conditions += "order_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "order_date <= :to"
            params["to"] = it
        }
        filter.q?.let {
            conditions += "number ILIKE :q ESCAPE '\\'"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        if (filter.revisionPending) conditions += PENDING_REVISION_EXISTS
        filter.awaiting?.let { awaiting ->
            // R3's table (awaitingOf) needs the round's own count, which the engine keeps: its open rounds (tens per company).
            // The actor only marks segregation, which a list ignores.
            val open = approvals.open(setOf(SubjectType.PURCHASE_ORDER), NOBODY)
            params["oneStep"] = SqlArrayValue("uuid", *open.filter { it.stepCount == 1 }.map { it.roundId }.toTypedArray())
            params["twoStep"] = SqlArrayValue("uuid", *open.filter { it.stepCount == 2 }.map { it.roundId }.toTypedArray())
            conditions +=
                when (awaiting) {
                    OrderAwaiting.REVIEW ->
                        "status = 'PENDIENTE_REVISION' AND (current_round_id = ANY(:twoStep) " +
                            "OR (approval_level = 1 AND current_round_id = ANY(:oneStep)))"
                    OrderAwaiting.AUTHORIZATION ->
                        "(status = 'PENDIENTE_AUTORIZACION' " +
                            "OR (status = 'PENDIENTE_REVISION' AND approval_level <> 1 AND current_round_id = ANY(:oneStep)))"
                }
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "orderDate" -> "order_date$direction, number$direction"
                    "number" -> "number$direction"
                    "total" -> "total$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM purchase_order WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size), session), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-PUR-002. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): PurchaseOrderResponse = detail(find(id, lock = false) ?: throw notFound(), session)

    /** UC-PUR-003. Runs in the transaction of the idempotent request. */
    @Transactional
    fun create(
        command: DraftCommand,
        session: CurrentSession,
    ): PurchaseOrderResponse {
        val refs = references(command) // E3
        if (refs.errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refs.errors)
        val number = numbers.next(SERIES, command.orderDate.year)
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val total = command.total
        jdbc
            .sql(
                "INSERT INTO purchase_order (id, tenant_id, number, order_date, required_date, supplier_id, branch_id, cost_center_id, " +
                    "business_line_id, quote_reference, notes, total, line_count, created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :number, :orderDate, :requiredDate, :supplier, :branch, :costCenter, :businessLine, :quote, " +
                    ":notes, :total, :lineCount, :now, :user, :now, :user)",
            ).params(header(command) + mapOf("id" to id, "tenant" to TenantContext.require(), "number" to number))
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        insertLines(id, command.lines, refs.packs)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "purchase_order.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "supplier" to refs.supplier?.code,
                        "branch" to refs.branch?.code,
                        "businessLineId" to command.businessLineId?.toString(),
                        "total" to total,
                        "approvalLevel" to approvalLevelOf(total),
                        "lineCount" to command.lines.size,
                    ),
            ),
        )
        return get(id, session)
    }

    /** UC-PUR-004: the header and the lines replaced as a whole. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        command: DraftCommand,
        session: CurrentSession,
    ): PurchaseOrderResponse {
        val row = locked(id, expectedVersion) // E6
        requireStatus(row, OrderStatus.BORRADOR) // E4
        requireCreator(row, session) // E5
        // E3: the number never changes, so the order date stays in its year, and not after today.
        val year = row.number.substring(YEAR_START, YEAR_END).toInt()
        if (command.orderDate.year != year) {
            val today = BusinessDate.today(clock)
            val last = LocalDate.of(year, 12, 31).let { if (it.isAfter(today)) today else it }
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(
                            ORDER_DATE,
                            FieldErrorCode.OUT_OF_RANGE,
                            mapOf("min" to LocalDate.of(year, 1, 1).toString(), "max" to last.toString()),
                        ),
                    ),
            )
        }
        val stored = lines(listOf(id)).getValue(id)
        if (same(row, command, stored)) return detail(row, session) // A1: nothing changes
        val refs = references(command) // E2
        if (refs.errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refs.errors)

        jdbc
            .sql("DELETE FROM purchase_order_line WHERE tenant_id = :tenant AND order_id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .update()
        insertLines(id, command.lines, refs.packs)
        val updated =
            jdbc
                .sql(
                    "UPDATE purchase_order SET order_date = :orderDate, required_date = :requiredDate, supplier_id = :supplier, " +
                        "branch_id = :branch, cost_center_id = :costCenter, business_line_id = :businessLine, quote_reference = :quote, " +
                        "notes = :notes, total = :total, " +
                        "line_count = :lineCount, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'BORRADOR'",
                ).params(header(command) + standard(row, session))
                .update()
        check(updated == 1) { "the order was locked, so the conditional update must find it" }
        val before = summary(row) + mapOf(LINE_ACCOUNTS to stored.map { it.accountId?.toString() })
        val after = summary(command) + mapOf(LINE_ACCOUNTS to command.lines.map { it.accountId?.toString() })
        val changed = after.keys.filter { before[it] != after[it] || it in ALWAYS_AUDITED }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "purchase_order.update",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number) + changed.associateWith { before[it] },
                after = mapOf("number" to row.number) + changed.associateWith { after[it] },
            ),
        )
        return get(id, session)
    }

    /** UC-PUR-005. */
    @Transactional
    fun submit(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): PurchaseOrderResponse {
        val row = locked(id, expectedVersion) // E7
        requireStatus(row, OrderStatus.BORRADOR) // E2
        requireCreator(row, session) // E3
        requireActiveSupplier(row) // E4
        // E5: the branch, the cost centre and the products, read shared, still active.
        val stored = lines(listOf(id)).getValue(id)
        val branch = dimensions.find(DimensionKind.BRANCH, listOf(row.branchId), forShare = true)[row.branchId]
        val center =
            row.costCenterId?.let { dimensions.find(DimensionKind.COST_CENTER, listOf(it), forShare = true)[it] }
        val found = products.find(stored.mapNotNull { it.productId }, forShare = true)
        val inactive =
            listOfNotNull(
                BRANCH_ID.takeIf { branch?.active != true },
                COST_CENTER_ID.takeIf {
                    row.costCenterId != null &&
                        center?.active != true
                },
            ) +
                stored.filter { it.productId != null && found[it.productId]?.active != true }.map { "lines[${it.lineNo - 1}].productId" }
        if (inactive.isNotEmpty()) throw ApiException(PurErrorCode.PUR_REFERENCE_INACTIVE, mapOf("fields" to inactive))
        // E6 (BR-PUR-003).
        if (row.total > LEVEL_1_LIMIT && row.quoteReference == null) {
            throw ApiException(PurErrorCode.PUR_QUOTE_REFERENCE_REQUIRED, mapOf("threshold" to LEVEL_1_LIMIT, "total" to row.total))
        }
        val round = approvals.submit(Subject(SubjectType.PURCHASE_ORDER, id), session.userId)
        transition(row, OrderStatus.PENDIENTE_REVISION, session, roundId = round.id)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "purchase_order.submit",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to OrderStatus.PENDIENTE_REVISION.name,
                        "total" to row.total,
                        "approvalLevel" to row.approvalLevel,
                        "stepCount" to round.stepCount,
                    ),
            ),
        )
        return get(id, session)
    }

    /**
     * UC-PUR-006: a one-step round of a level-1 order is approved by the review; a two-step round is validated by it; a one-step
     * round of a level-2 order is the authorisation's alone (E6, R3).
     */
    @Transactional
    fun review(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): PurchaseOrderResponse {
        val row = locked(id, expectedVersion) // E5
        requireStatus(row, OrderStatus.PENDIENTE_REVISION) // E2
        val roundId = checkNotNull(row.roundId)
        val round = checkNotNull(approvals.summaries(listOf(roundId))[roundId])
        // E6 (BR-PUR-001, R3): the order waits for its authorisation, which needs `purchase_order.approve`.
        if (awaitingOf(row.status, round.stepCount, row.approvalLevel) != OrderAwaiting.REVIEW) {
            throw forbidden(PurPermissions.PURCHASE_ORDER_APPROVE)
        }
        requireActiveSupplier(row) // E4
        // E3: the engine refuses the submitter.
        val status =
            if (round.stepCount == 1) {
                approvals.approve(roundId, session.userId)
                OrderStatus.APROBADA
            } else {
                approvals.validate(roundId, session.userId)
                OrderStatus.PENDIENTE_AUTORIZACION
            }
        transition(row, status, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "purchase_order.review",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "approvalLevel" to row.approvalLevel, "status" to status.name),
            ),
        )
        return get(id, session)
    }

    /**
     * UC-PUR-007: the authorisation of a validated two-step round (`PENDIENTE_AUTORIZACION`), or the single step of a one-step round
     * (`PENDIENTE_REVISION`, R3: level 2 always, level 1 as the review's alternative).
     */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): PurchaseOrderResponse {
        val row = locked(id, expectedVersion) // E6
        val roundId = row.roundId
        val round = roundId?.let { approvals.summaries(listOf(it))[it] }
        val oneStep = row.status == OrderStatus.PENDIENTE_REVISION && round?.stepCount == 1
        if (row.status != OrderStatus.PENDIENTE_AUTORIZACION && !oneStep) throw statusInvalid(row) // E4
        if (row.approvalLevel == UNLIMITED_LEVEL) requirePermission(session, PurPermissions.PURCHASE_ORDER_APPROVE_UNLIMITED) // E2
        requireActiveSupplier(row) // E5
        approvals.approve(checkNotNull(roundId), session.userId) // E3
        transition(row, OrderStatus.APROBADA, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "purchase_order.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to OrderStatus.APROBADA.name,
                        "total" to row.total,
                        "approvalLevel" to row.approvalLevel,
                        "stepCount" to checkNotNull(round).stepCount,
                    ),
            ),
        )
        return get(id, session)
    }

    /** UC-PUR-008 E1, first: neither permission learns nothing about the order. */
    fun checkMayReject(session: CurrentSession) {
        if (PurPermissions.PURCHASE_ORDER_REVIEW !in session.permissions &&
            PurPermissions.PURCHASE_ORDER_APPROVE !in session.permissions
        ) {
            throw forbidden(PurPermissions.PURCHASE_ORDER_REVIEW)
        }
    }

    /** UC-PUR-008. The permission follows the status and the level (E1). */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): PurchaseOrderResponse {
        checkMayReject(session)
        val row = find(id, lock = true) ?: throw notFound()
        if (row.status != OrderStatus.PENDIENTE_REVISION && row.status != OrderStatus.PENDIENTE_AUTORIZACION) {
            throw statusInvalid(row) // E4
        }
        val roundId = checkNotNull(row.roundId)
        val round = checkNotNull(approvals.summaries(listOf(roundId))[roundId])
        // E1: the permission of the step the rejection replaces (R3's table, `awaitingOf`): a one-step level-1 round is the review's
        // or the authorisation's, so either code rejects it.
        when {
            row.status == OrderStatus.PENDIENTE_REVISION && round.stepCount == 1 && row.approvalLevel == 1 -> Unit
            awaitingOf(row.status, round.stepCount, row.approvalLevel) == OrderAwaiting.REVIEW ->
                requirePermission(session, PurPermissions.PURCHASE_ORDER_REVIEW)
            else -> {
                requirePermission(session, PurPermissions.PURCHASE_ORDER_APPROVE)
                if (row.approvalLevel == UNLIMITED_LEVEL) requirePermission(session, PurPermissions.PURCHASE_ORDER_APPROVE_UNLIMITED)
            }
        }
        requireVersion(row, expectedVersion) // E5
        // E3: at authorisation the reviewer may not reject (BR-PUR-002); the engine refuses the submitter.
        if (row.status == OrderStatus.PENDIENTE_AUTORIZACION && round.validatedBy == session.userId) {
            throw segregationOfDuties(StepKind.REJECT, RoundRole.VALIDATOR)
        }
        approvals.reject(roundId, session.userId, reason)
        transition(row, OrderStatus.RECHAZADA, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "purchase_order.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to OrderStatus.RECHAZADA.name,
                        "fromStatus" to row.status.name,
                        "reason" to reason,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id, session)
    }

    /** UC-PUR-009 E1, first: neither permission learns nothing about the order. */
    fun checkMayCancel(session: CurrentSession) {
        if (PurPermissions.PURCHASE_ORDER_CREATE !in session.permissions &&
            PurPermissions.PURCHASE_ORDER_CANCEL !in session.permissions
        ) {
            throw forbidden(PurPermissions.PURCHASE_ORDER_CANCEL)
        }
    }

    /** UC-PUR-009. A draft by its creator, an approved order with `purchase_order.cancel`. */
    @Transactional
    fun cancel(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): PurchaseOrderResponse {
        checkMayCancel(session)
        val row = find(id, lock = true) ?: throw notFound()
        when (row.status) {
            OrderStatus.BORRADOR -> {
                requirePermission(session, PurPermissions.PURCHASE_ORDER_CREATE)
                requireCreator(row, session) // E2
            }
            OrderStatus.APROBADA -> requirePermission(session, PurPermissions.PURCHASE_ORDER_CANCEL)
            else -> throw statusInvalid(row) // E3
        }
        requireVersion(row, expectedVersion) // E5
        // E7 (BR-PUR-002 as revised, slice 12c): no invoice of the order waits for its authorisation; read under the order's lock,
        // which every recorder of its invoices takes first (the database's guard refuses it again).
        if (row.status == OrderStatus.APROBADA) {
            // E6 (BR-PUR-010): nor while a revision of it is pending.
            pendingRevisionOf(jdbc, id)?.let { throw ApiException(PurErrorCode.PUR_REVISION_PENDING, mapOf("revision" to it)) }
            waitingInvoiceOf(id)?.let { throw ApiException(PurErrorCode.PUR_ORDER_HAS_WAITING_INVOICE, mapOf("invoice" to it)) }
        }
        val updated =
            jdbc
                .sql(
                    "UPDATE purchase_order SET status = 'CANCELADA', cancel_reason = :reason, cancelled_at = :now, cancelled_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = :status",
                ).params(standard(row, session) + mapOf("status" to row.status.name, "reason" to reason))
                .update()
        check(updated == 1) { "the order was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "purchase_order.cancel",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to OrderStatus.CANCELADA.name,
                        "fromStatus" to row.status.name,
                        "reason" to reason,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id, session)
    }

    // ---- helpers ----------------------------------------------------------------------------------------------------------------

    private class References(
        val supplier: SupplierRef?,
        val branch: DimensionRef?,
        val errors: List<FieldError>,
        /** BR-PUR-008: each line's presentation and factor, in line order. */
        val packs: List<Pack>,
    )

    /**
     * UC-PUR-003 E3, UC-PUR-004 E2: the supplier, branch, cost centre and products of the body, read shared in that order, so a
     * change of their status waits for this transaction (BR-PUR-007, BR-SUP-003, BR-DIM-001, BR-INV-003, BR-PUR-006).
     */
    private fun references(command: DraftCommand): References {
        val errors = mutableListOf<FieldError>()
        val supplier = suppliers.find(listOf(command.supplierId), forShare = true)[command.supplierId]
        when {
            supplier == null -> errors += FieldError(SUPPLIER_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            supplier.status != SUPPLIER_ACTIVE -> errors += FieldError(SUPPLIER_ID, FieldErrorCode.REFERENCE_INACTIVE)
        }
        val branch = dimensions.find(DimensionKind.BRANCH, listOf(command.branchId), forShare = true)[command.branchId]
        dimensionError(branch)?.let { errors += FieldError(BRANCH_ID, it) }
        command.costCenterId?.let { id ->
            dimensionError(dimensions.find(DimensionKind.COST_CENTER, listOf(id), forShare = true)[id])?.let {
                errors += FieldError(COST_CENTER_ID, it)
            }
        }
        command.businessLineId?.let { id ->
            dimensionError(dimensions.find(DimensionKind.BUSINESS_LINE, listOf(id), forShare = true)[id])?.let {
                errors += FieldError(BUSINESS_LINE_ID, it)
            }
        }
        val found: Map<UUID, ProductRef> = products.find(command.lines.mapNotNull { it.productId }.distinct(), forShare = true)
        command.lines.forEachIndexed { index, line ->
            val productId = line.productId ?: return@forEachIndexed
            val product = found[productId]
            val code =
                when {
                    product == null -> FieldErrorCode.REFERENCE_NOT_FOUND
                    product.kind != PRODUCT_KIND -> FieldErrorCode.REFERENCE_NOT_ALLOWED
                    !product.active -> FieldErrorCode.REFERENCE_INACTIVE
                    else -> null
                }
            code?.let { errors += FieldError("lines[$index].productId", it) }
        }
        // UC-PUR-003 E6, UC-PUR-004 E7 (BR-INV-017): a product not for purchase, read under the share lock taken above, once the
        // references themselves are sound; the first such line.
        if (errors.isEmpty()) {
            command.lines.forEachIndexed { index, line ->
                val product = line.productId?.let { found[it] } ?: return@forEachIndexed
                if (!product.purchasable) throw productNotForPurchase(product.code, index + 1)
            }
        }
        // BR-PUR-008 (slice 12c): an INVENTARIO line copies its item's purchase presentation (read under the share lock above), unless
        // it is in the base unit; its base quantity stays within the line's bound.
        val packs = packsOf(command.lines, found)
        command.lines.forEachIndexed { index, line ->
            if (line.quantity * packs[index].factor > MAX_BASE_QUANTITY) {
                errors +=
                    FieldError(
                        "lines[$index].quantity",
                        FieldErrorCode.OUT_OF_RANGE,
                        mapOf(
                            "min" to 1,
                            "max" to MAX_BASE_QUANTITY / packs[index].factor,
                        ),
                    )
            }
        }
        // BR-PUR-026 (UC-PUR-003 E7, E8): each GASTO or ACTIVO_FIJO line names an account the invoice would accept; an account
        // not found or inactive is a field error with the others, the rest a coded refusal once the references are sound.
        val accountChecked =
            accountChecks.orderLines(
                command.lines.mapIndexed { index, line -> OrderLineAccount("$LINES[$index]", index + 1, line.kind, line.accountId) },
            )
        errors += accountChecked.errors
        if (errors.isEmpty()) accountChecked.fault?.let { throw it }
        return References(supplier, branch, errors, packs)
    }

    private fun dimensionError(value: DimensionRef?): FieldErrorCode? =
        when {
            value == null -> FieldErrorCode.REFERENCE_NOT_FOUND
            !value.active -> FieldErrorCode.REFERENCE_INACTIVE
            else -> null
        }

    /** BR-PUR-007 on an action: the supplier, read shared, is still ACTIVO. */
    private fun requireActiveSupplier(row: Row) {
        val supplier = checkNotNull(suppliers.find(listOf(row.supplierId), forShare = true)[row.supplierId]) { "a foreign key" }
        if (supplier.status != SUPPLIER_ACTIVE) {
            throw ApiException(PurErrorCode.PUR_SUPPLIER_NOT_ACTIVE, mapOf("supplier" to supplier.code, "status" to supplier.status))
        }
    }

    private fun header(command: DraftCommand): Map<String, Any?> =
        mapOf(
            "orderDate" to command.orderDate,
            "requiredDate" to command.requiredDate,
            "supplier" to command.supplierId,
            "branch" to command.branchId,
            "costCenter" to command.costCenterId,
            "businessLine" to command.businessLineId,
            "quote" to command.quoteReference,
            "notes" to command.notes,
            "total" to command.total,
            "lineCount" to command.lines.size,
        )

    private fun standard(
        row: Row,
        session: CurrentSession,
    ): Map<String, Any?> =
        mapOf(
            "now" to clock.instant().toSqlTimestamp(),
            "user" to session.userId,
            "tenant" to TenantContext.require(),
            "id" to row.id,
            "version" to row.version,
        )

    private fun insertLines(
        orderId: UUID,
        lines: List<DraftLine>,
        packs: List<Pack>,
    ) {
        val tenant = TenantContext.require()
        lines.forEachIndexed { index, line ->
            jdbc
                .sql(
                    "INSERT INTO purchase_order_line (tenant_id, order_id, line_no, kind, product_id, description, quantity, unit_price, " +
                        "presentation, factor, account_id) VALUES (:tenant, :order, :lineNo, :kind, :product, :description, :quantity, " +
                        ":unitPrice, :presentation, :factor, :account)",
                ).param("tenant", tenant)
                .param("presentation", packs[index].presentation)
                .param("factor", packs[index].factor)
                .param("order", orderId)
                .param("lineNo", index + 1)
                .param("kind", line.kind.name)
                .param("product", line.productId)
                .param("description", line.description)
                .param("quantity", line.quantity * packs[index].factor) // the base quantity (BR-PUR-008)
                .param("unitPrice", line.unitPrice)
                .param("account", line.accountId)
                .update()
        }
    }

    /** A status change with the version up by one; at the submission it names the round. */
    private fun transition(
        row: Row,
        status: OrderStatus,
        session: CurrentSession,
        roundId: UUID? = row.roundId,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE purchase_order SET status = :status, current_round_id = :round, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = :from",
                ).params(standard(row, session) + mapOf("status" to status.name, "round" to roundId, "from" to row.status.name))
                .update()
        check(updated == 1) { "the order was locked, so the conditional update must find it" }
    }

    /** [quantity] in base units, [presentationQuantity] in the line's presentation (BR-PUR-008). */
    private class StoredLine(
        val lineNo: Int,
        val kind: LineKind,
        val productId: UUID?,
        val description: String?,
        val quantity: Long,
        val unitPrice: Long,
        val amount: Long,
        val presentation: String,
        val factor: Int,
        val presentationQuantity: Long,
        val accountId: UUID?,
    )

    /** The lines of [orderIds] in line order. */
    private fun lines(orderIds: List<UUID>): Map<UUID, List<StoredLine>> {
        if (orderIds.isEmpty()) return emptyMap()
        val rows =
            jdbc
                .sql(
                    "SELECT order_id, line_no, kind, product_id, description, quantity, unit_price, amount, presentation, factor, " +
                        "presentation_quantity, account_id FROM purchase_order_line " +
                        "WHERE tenant_id = :tenant AND order_id IN (:ids) ORDER BY order_id, line_no",
                ).param("tenant", TenantContext.require())
                .param("ids", orderIds.toSet())
                .query { rs, _ ->
                    rs.getObject("order_id", UUID::class.java) to
                        StoredLine(
                            rs.getInt("line_no"),
                            LineKind.valueOf(rs.getString("kind")),
                            rs.getObject("product_id", UUID::class.java),
                            rs.getString("description"),
                            rs.getLong("quantity"),
                            rs.getLong("unit_price"),
                            rs.getLong("amount"),
                            rs.getString("presentation"),
                            rs.getInt("factor"),
                            rs.getLong("presentation_quantity"),
                            rs.getObject("account_id", UUID::class.java),
                        )
                }.list()
                .groupBy({ it.first }, { it.second })
        return orderIds.associateWith { rows[it] ?: emptyList() }
    }

    /** UC-PUR-004 A1: the body repeats what is stored. */
    private fun same(
        row: Row,
        command: DraftCommand,
        stored: List<StoredLine>,
    ): Boolean =
        row.orderDate == command.orderDate &&
            row.requiredDate == command.requiredDate &&
            row.supplierId == command.supplierId &&
            row.branchId == command.branchId &&
            row.costCenterId == command.costCenterId &&
            row.businessLineId == command.businessLineId &&
            row.quoteReference == command.quoteReference &&
            row.notes == command.notes &&
            stored.map {
                DraftLine(
                    it.kind,
                    it.productId,
                    it.description,
                    it.presentationQuantity,
                    it.unitPrice,
                    accountId = it.accountId,
                )
            } ==
            command.lines.map { it.copy(inBaseUnit = false) } &&
            stored.map { Pack(it.presentation, it.factor) } ==
            packsOf(command.lines, products.find(command.lines.mapNotNull { it.productId }.distinct()))

    /** BR-PUR-008: each line's presentation and factor, the card's of its item ([found]) unless it is in the base unit. */
    private fun packsOf(
        lines: List<DraftLine>,
        found: Map<UUID, ProductRef>,
    ): List<Pack> =
        lines.map { line ->
            val product = line.productId?.let { found[it] }
            if (product == null || line.inBaseUnit) Pack.UNIT else Pack(product.purchasePresentation, product.unitsPerPresentation)
        }

    /** The header and totals an update audits, before and after (the lines summarised, never copied). */
    private fun summary(row: Row): Map<String, Any?> =
        mapOf(
            "orderDate" to row.orderDate.toString(),
            "requiredDate" to row.requiredDate.toString(),
            "supplierId" to row.supplierId.toString(),
            "branchId" to row.branchId.toString(),
            "costCenterId" to row.costCenterId?.toString(),
            "businessLineId" to row.businessLineId?.toString(),
            "quoteReference" to row.quoteReference,
            "notes" to row.notes,
            "total" to row.total,
            "approvalLevel" to row.approvalLevel,
            "lineCount" to row.lineCount,
        )

    private fun summary(command: DraftCommand): Map<String, Any?> =
        mapOf(
            "orderDate" to command.orderDate.toString(),
            "requiredDate" to command.requiredDate.toString(),
            "supplierId" to command.supplierId.toString(),
            "branchId" to command.branchId.toString(),
            "costCenterId" to command.costCenterId?.toString(),
            "businessLineId" to command.businessLineId?.toString(),
            "quoteReference" to command.quoteReference,
            "notes" to command.notes,
            "total" to command.total,
            "approvalLevel" to approvalLevelOf(command.total),
            "lineCount" to command.lines.size,
        )

    private fun locked(
        id: UUID,
        expectedVersion: Long,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        requireVersion(row, expectedVersion)
        return row
    }

    private fun requireVersion(
        row: Row,
        expectedVersion: Long,
    ) {
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
    }

    private fun requireStatus(
        row: Row,
        status: OrderStatus,
    ) {
        if (row.status != status) throw statusInvalid(row)
    }

    private fun requireCreator(
        row: Row,
        session: CurrentSession,
    ) {
        if (row.createdBy != session.userId) throw ApiException(PurErrorCode.PUR_NOT_DRAFT_CREATOR)
    }

    private fun requirePermission(
        session: CurrentSession,
        permission: String,
    ) {
        if (permission !in session.permissions) throw forbidden(permission)
    }

    private fun forbidden(permission: String) = ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to permission))

    private fun statusInvalid(row: Row) = ApiException(PurErrorCode.PUR_ORDER_STATUS_INVALID, mapOf("status" to row.status.name))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM purchase_order WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            status = OrderStatus.valueOf(rs.getString("status")),
            orderDate = rs.getObject("order_date", LocalDate::class.java),
            requiredDate = rs.getObject("required_date", LocalDate::class.java),
            supplierId = rs.getObject("supplier_id", UUID::class.java),
            branchId = rs.getObject("branch_id", UUID::class.java),
            costCenterId = rs.getObject("cost_center_id", UUID::class.java),
            businessLineId = rs.getObject("business_line_id", UUID::class.java),
            quoteReference = rs.getString("quote_reference"),
            notes = rs.getString("notes"),
            currency = rs.getString("currency"),
            total = rs.getLong("total"),
            lineCount = rs.getInt("line_count"),
            approvalLevel = rs.getInt("approval_level"),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            cancelReason = rs.getString("cancel_reason"),
            cancelledAt = rs.instantOrNull("cancelled_at"),
            cancelledBy = rs.getObject("cancelled_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
            revisionNo = rs.getInt("revision_no"),
        )

    /** One order with its lines and its rounds (UC-PUR-002; also the answer of every write). */
    private fun detail(
        row: Row,
        session: CurrentSession,
    ): PurchaseOrderResponse {
        val stored = lines(listOf(row.id)).getValue(row.id)
        val found = products.find(stored.mapNotNull { it.productId }.distinct())
        val history = approvals.history(Subject(SubjectType.PURCHASE_ORDER, row.id))
        val billed = billed(listOf(row.id)).getValue(row.id)
        val names = actors.namesOf(history.flatMap { round -> round.steps.map { it.actorId } }.toSet())
        val cells = lineCells.resolve(row.costCenterId, row.businessLineId, stored.map { CellLine(it.kind, it.productId, it.accountId) })
        return responses(listOf(row), session).single().copy(
            lines =
                stored.mapIndexed { index, line ->
                    OrderLineView(
                        lineNo = line.lineNo,
                        kind = line.kind,
                        product =
                            line.productId
                                ?.let {
                                    found.getValue(
                                        it,
                                    )
                                }?.let { OrderProductRef(it.id, it.code, it.name, it.unit, it.active) },
                        description = line.description,
                        presentation = line.presentation,
                        factor = line.factor,
                        quantity = line.presentationQuantity,
                        baseQuantity = line.quantity,
                        unitPrice = line.unitPrice,
                        amount = line.amount,
                        invoicedQuantity = billed[line.lineNo]?.posted ?: 0,
                        heldQuantity = billed[line.lineNo]?.held ?: 0,
                        authorizedExcess = billed[line.lineNo]?.excess ?: 0,
                        account = cells[index].account.takeIf { line.kind != LineKind.INVENTARIO },
                        cell = cells[index],
                    )
                },
            invoices = invoicesOf(row.id),
            revisions = revisionsOf(row),
            rounds =
                history.map { round ->
                    OrderRoundView(
                        number = round.number,
                        status = round.status.name,
                        stepCount = round.stepCount,
                        openedAt = round.openedAt,
                        closedAt = round.closedAt,
                        steps =
                            round.steps.map {
                                OrderStepView(
                                    it.kind.name,
                                    OrderPerson(it.actorId, names[it.actorId]),
                                    it.occurredAt,
                                    it.reason,
                                )
                            },
                    )
                },
        )
    }

    /** UC-PUR-010: the supplier's orders open for invoicing, oldest first, each with its lines that have a pending quantity. */
    @Transactional(readOnly = true)
    fun openForInvoice(supplierId: UUID): List<OpenOrderView> {
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM purchase_order WHERE tenant_id = :tenant AND supplier_id = :supplier " +
                        "AND status IN ('APROBADA', 'FACTURADA_PARCIAL') AND NOT $PENDING_REVISION_EXISTS ORDER BY order_date, number, id",
                ).param("tenant", TenantContext.require())
                .param("supplier", supplierId)
                .query { rs, _ -> row(rs) }
                .list()
        if (rows.isEmpty()) return emptyList()
        val stored = lines(rows.map { it.id })
        val billed = billed(rows.map { it.id })
        val found =
            products.find(
                stored.values
                    .flatten()
                    .mapNotNull { it.productId }
                    .distinct(),
            )
        val branches = dimensions.find(DimensionKind.BRANCH, rows.map { it.branchId }.distinct())
        val businessLines = dimensions.find(DimensionKind.BUSINESS_LINE, rows.mapNotNull { it.businessLineId }.distinct())
        return rows.mapNotNull { row ->
            val lineCellsOf =
                stored.getValue(row.id).let { all ->
                    lineCells
                        .resolve(row.costCenterId, row.businessLineId, all.map { CellLine(it.kind, it.productId, it.accountId) })
                        .withIndex()
                        .associate { (index, cell) -> all[index].lineNo to cell }
                }
            val open =
                stored.getValue(row.id).mapNotNull { line ->
                    val billing = billed.getValue(row.id)[line.lineNo] ?: LineBilling()
                    val pending = billing.pendingOf(line.quantity)
                    if (pending <= 0) return@mapNotNull null
                    OpenOrderLineView(
                        lineNo = line.lineNo,
                        kind = line.kind,
                        product =
                            line.productId
                                ?.let {
                                    found.getValue(
                                        it,
                                    )
                                }?.let { OrderProductRef(it.id, it.code, it.name, it.unit, it.active) },
                        description = line.description,
                        presentation = line.presentation,
                        factor = line.factor,
                        quantity = line.quantity,
                        invoicedQuantity = billing.posted,
                        heldQuantity = billing.held,
                        pendingQuantity = pending,
                        unitPrice = line.unitPrice,
                        pendingAmount = amountOfBase(pending, line.unitPrice, line.factor),
                        account = lineCellsOf.getValue(line.lineNo).account.takeIf { line.kind != LineKind.INVENTARIO },
                        cell = lineCellsOf.getValue(line.lineNo),
                    )
                }
            if (open.isEmpty()) return@mapNotNull null
            val branch = branches.getValue(row.branchId)
            OpenOrderView(
                id = row.id,
                number = row.number,
                orderDate = row.orderDate,
                status = row.status,
                branch = OrderDimensionRef(branch.id, branch.code, branch.name, branch.active),
                businessLine =
                    row.businessLineId?.let { businessLines[it] }?.let { OrderDimensionRef(it.id, it.code, it.name, it.active) },
                total = row.total,
                pendingAmount = open.sumOf { it.pendingAmount },
                lines = open,
            )
        }
    }

    /** The number of the first invoice of the order waiting for its authorisation (BR-PAY-021), or null. */
    private fun waitingInvoiceOf(orderId: UUID): String? =
        jdbc
            .sql(
                "SELECT number FROM supplier_invoice WHERE tenant_id = :tenant AND purchase_order_id = :order " +
                    "AND status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') ORDER BY number LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("order", orderId)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /** BR-PUR-004 as revised: what the posted invoices bill and the waiting ones hold of each line of [orderIds] ([orderBilling]). */
    private fun billed(orderIds: List<UUID>): Map<UUID, Map<Int, LineBilling>> = orderBilling(jdbc, orderIds)

    /** UC-PUR-002: the supplier invoices that bill [orderId], voided ones included, newest first. */
    private fun invoicesOf(orderId: UUID): List<OrderInvoiceView> =
        jdbc
            .sql(
                "SELECT id, number, invoice_date, dte_series, dte_number, total, status FROM supplier_invoice WHERE tenant_id = :tenant " +
                    "AND purchase_order_id = :order ORDER BY invoice_date DESC, number DESC, id DESC",
            ).param("tenant", TenantContext.require())
            .param("order", orderId)
            .query { rs, _ ->
                OrderInvoiceView(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    rs.getObject("invoice_date", LocalDate::class.java),
                    rs.getString("dte_series"),
                    rs.getString("dte_number"),
                    rs.getLong("total"),
                    rs.getString("status"),
                )
            }.list()

    /** The answers of [rows], with what they name read in one call per kind of reference. */
    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
    ): List<PurchaseOrderResponse> {
        if (rows.isEmpty()) return emptyList()
        val supplierMap = suppliers.find(rows.map { it.supplierId }.distinct())
        val values =
            dimensions.findAll(
                mapOf(
                    DimensionKind.BRANCH to rows.map { it.branchId }.distinct(),
                    DimensionKind.COST_CENTER to rows.mapNotNull { it.costCenterId }.distinct(),
                    DimensionKind.BUSINESS_LINE to rows.mapNotNull { it.businessLineId }.distinct(),
                ),
            )
        val rounds: Map<UUID, RoundSummary> = approvals.summaries(rows.mapNotNull { it.roundId })

        // BR-APR-008 (UX-19): an order waiting for a decision the session may give, from which segregation bars it (BR-APR-002).
        val open =
            approvals.openAmong(
                rows
                    .filter { it.status == OrderStatus.PENDIENTE_REVISION || it.status == OrderStatus.PENDIENTE_AUTORIZACION }
                    .mapNotNull { it.roundId },
                session.userId,
            )
        val people = actors.namesOf((rows.map { it.createdBy } + rows.mapNotNull { it.cancelledBy }).toSet())
        val pending = pendingRevisions(rows.map { it.id })

        fun dimension(
            kind: DimensionKind,
            id: UUID,
        ) = values.getValue(kind).getValue(id).let { OrderDimensionRef(it.id, it.code, it.name, it.active) }

        return rows.map { row ->
            val supplier = supplierMap.getValue(row.supplierId)
            PurchaseOrderResponse(
                id = row.id,
                number = row.number,
                status = row.status,
                orderDate = row.orderDate,
                requiredDate = row.requiredDate,
                supplier = OrderSupplierRef(supplier.id, supplier.code, supplier.legalName, supplier.nit, supplier.status),
                branch = dimension(DimensionKind.BRANCH, row.branchId),
                costCenter = row.costCenterId?.let { dimension(DimensionKind.COST_CENTER, it) },
                businessLine = row.businessLineId?.let { dimension(DimensionKind.BUSINESS_LINE, it) },
                quoteReference = row.quoteReference,
                notes = row.notes,
                currency = row.currency,
                total = row.total,
                lineCount = row.lineCount,
                approvalLevel = row.approvalLevel,
                creator = OrderPerson(row.createdBy, people[row.createdBy]),
                round =
                    row.roundId?.let { rounds.getValue(it) }?.let {
                        OrderRoundSummary(
                            number = it.number,
                            status = it.status.name,
                            stepCount = it.stepCount,
                            submittedBy = it.submittedBy,
                            validatedBy = it.validatedBy,
                            closedBy = it.closedBy,
                            rejectionReason = it.reason,
                        )
                    },
                cancelReason = row.cancelReason,
                cancelledAt = row.cancelledAt,
                cancelledBy = row.cancelledBy?.let { OrderPerson(it, people[it]) },
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
                revisionNo = row.revisionNo,
                pendingRevision = pending[row.id],
                barred =
                    open.barredFor(row.roundId) {
                        mayDecide(row, rounds[row.roundId]?.stepCount ?: 0, session.permissions)
                    },
            )
        }
    }

    /**
     * Whether [permissions] hold the permission of the step an open order waits for (R3's table, [awaitingOf]): the review's alone,
     * the authorisation's alone (and the unlimited one at level 3), or either for a one-step level-1 round (UC-PUR-006, UC-PUR-007).
     */
    private fun mayDecide(
        row: Row,
        stepCount: Int,
        permissions: Set<String>,
    ): Boolean {
        val review = PurPermissions.PURCHASE_ORDER_REVIEW in permissions
        val approve =
            PurPermissions.PURCHASE_ORDER_APPROVE in permissions &&
                (row.approvalLevel != UNLIMITED_LEVEL || PurPermissions.PURCHASE_ORDER_APPROVE_UNLIMITED in permissions)
        return when (awaitingOf(row.status, stepCount, row.approvalLevel)) {
            OrderAwaiting.REVIEW -> review || (stepCount == 1 && approve)
            OrderAwaiting.AUTHORIZATION -> approve
            null -> false
        }
    }

    /** BR-PUR-010: the pending revision's number of each of [orderIds] that has one. */
    private fun pendingRevisions(orderIds: List<UUID>): Map<UUID, Int> =
        jdbc
            .sql(
                "SELECT order_id, revision_no FROM purchase_order_revision WHERE tenant_id = :tenant AND order_id IN (:ids) " +
                    "AND status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') ORDER BY order_id",
            ).param("tenant", TenantContext.require())
            .param("ids", orderIds.toSet())
            .query { rs, _ -> rs.getObject("order_id", UUID::class.java) to rs.getInt("revision_no") }
            .list()
            .toMap()

    /** UC-PUR-002: the order's revisions, newest first, each with its lines (against the order's at the proposal) and rounds. */
    private fun revisionsOf(order: Row): List<OrderRevisionView> {
        val orderId = order.id

        class Head(
            val id: UUID,
            val number: Int,
            val status: RevisionStatus,
            val reason: String,
            val invoiceId: UUID,
            val invoiceNumber: String,
            val quote: String?,
            val total: Long,
            val level: Int,
            val roundId: UUID?,
            val createdAt: Instant,
            val createdBy: UUID,
            val version: Long,
        )
        val tenant = TenantContext.require()
        val heads =
            jdbc
                .sql(
                    "SELECT v.id, v.revision_no, v.status, v.reason, v.invoice_id, i.number AS invoice_number, " +
                        "v.quote_reference, v.total, " +
                        "v.approval_level, v.current_round_id, v.created_at, v.created_by, v.version FROM purchase_order_revision v " +
                        "JOIN supplier_invoice i ON i.tenant_id = v.tenant_id AND i.id = v.invoice_id " +
                        "WHERE v.tenant_id = :tenant AND v.order_id = :order ORDER BY v.revision_no DESC",
                ).param("tenant", tenant)
                .param("order", orderId)
                .query { rs, _ ->
                    Head(
                        rs.getObject("id", UUID::class.java),
                        rs.getInt("revision_no"),
                        RevisionStatus.valueOf(rs.getString("status")),
                        rs.getString("reason"),
                        rs.getObject("invoice_id", UUID::class.java),
                        rs.getString("invoice_number"),
                        rs.getString("quote_reference"),
                        rs.getLong("total"),
                        rs.getInt("approval_level"),
                        rs.getObject("current_round_id", UUID::class.java),
                        checkNotNull(rs.instantOrNull("created_at")),
                        rs.getObject("created_by", UUID::class.java),
                        rs.getLong("version"),
                    )
                }.list()
        if (heads.isEmpty()) return emptyList()
        // Each revision's lines, with the order line's base quantity and price at the proposal (null for a new line).
        val lineRows =
            jdbc
                .sql(
                    "SELECT revision_id, line_no, kind, product_id, description, presentation, factor, quantity, unit_price, amount, " +
                        "presentation_quantity, account_id, quantity_before, unit_price_before FROM " +
                        "purchase_order_revision_line WHERE tenant_id = :tenant AND revision_id IN (:ids) " +
                        "ORDER BY revision_id, line_no",
                ).param("tenant", tenant)
                .param("ids", heads.map { it.id }.toSet())
                .query { rs, _ ->
                    rs.getObject("revision_id", UUID::class.java) to
                        Pair(
                            StoredLine(
                                rs.getInt("line_no"),
                                LineKind.valueOf(rs.getString("kind")),
                                rs.getObject("product_id", UUID::class.java),
                                rs.getString("description"),
                                rs.getLong("quantity"),
                                rs.getLong("unit_price"),
                                rs.getLong("amount"),
                                rs.getString("presentation"),
                                rs.getInt("factor"),
                                rs.getLong("presentation_quantity"),
                                rs.getObject("account_id", UUID::class.java),
                            ),
                            rs.getObject("quantity_before", java.lang.Long::class.java)?.toLong() to
                                rs.getObject("unit_price_before", java.lang.Long::class.java)?.toLong(),
                        )
                }.list()
                .groupBy({ it.first }, { it.second })
        val found =
            products.find(
                lineRows.values
                    .flatten()
                    .mapNotNull { it.first.productId }
                    .distinct(),
            )
        val histories = heads.associate { it.id to approvals.history(Subject(SubjectType.PURCHASE_ORDER_REVISION, it.id)) }
        val summaries = approvals.summaries(heads.mapNotNull { it.roundId })
        val names =
            actors.namesOf(
                (heads.map { it.createdBy } + histories.values.flatten().flatMap { round -> round.steps.map { it.actorId } }).toSet(),
            )
        return heads.map { head ->
            OrderRevisionView(
                number = head.number,
                status = head.status,
                reason = head.reason,
                invoice = OrderInvoiceRef(head.invoiceId, head.invoiceNumber),
                quoteReference = head.quote,
                total = head.total,
                approvalLevel = head.level,
                creator = OrderPerson(head.createdBy, names[head.createdBy]),
                createdAt = head.createdAt,
                version = head.version,
                round =
                    head.roundId?.let { summaries[it] }?.let {
                        OrderRoundSummary(
                            number = it.number,
                            status = it.status.name,
                            stepCount = it.stepCount,
                            submittedBy = it.submittedBy,
                            validatedBy = it.validatedBy,
                            closedBy = it.closedBy,
                            rejectionReason = it.reason,
                        )
                    },
                rounds =
                    histories.getValue(head.id).map { round ->
                        OrderRoundView(
                            number = round.number,
                            status = round.status.name,
                            stepCount = round.stepCount,
                            openedAt = round.openedAt,
                            closedAt = round.closedAt,
                            steps =
                                round.steps.map {
                                    OrderStepView(
                                        it.kind.name,
                                        OrderPerson(it.actorId, names[it.actorId]),
                                        it.occurredAt,
                                        it.reason,
                                    )
                                },
                        )
                    },
                lines =
                    (lineRows[head.id] ?: emptyList()).let { revisionLines ->
                        val cells =
                            lineCells.resolve(
                                order.costCenterId,
                                order.businessLineId,
                                revisionLines.map { (line, _) -> CellLine(line.kind, line.productId, line.accountId) },
                            )
                        revisionLines.mapIndexed { index, (line, before) ->
                            OrderRevisionLineView(
                                lineNo = line.lineNo,
                                kind = line.kind,
                                product =
                                    line.productId
                                        ?.let {
                                            found.getValue(
                                                it,
                                            )
                                        }?.let { OrderProductRef(it.id, it.code, it.name, it.unit, it.active) },
                                description = line.description,
                                presentation = line.presentation,
                                factor = line.factor,
                                quantity = line.presentationQuantity,
                                baseQuantity = line.quantity,
                                unitPrice = line.unitPrice,
                                amount = line.amount,
                                baseQuantityBefore = before.first,
                                unitPriceBefore = before.second,
                                account = cells[index].account.takeIf { line.kind != LineKind.INVENTARIO },
                                cell = cells[index],
                            )
                        }
                    },
            )
        }
    }

    companion object {
        /** The largest base quantity of a line (BR-PUR-008): the bound a quantity in units always had. */
        private const val MAX_BASE_QUANTITY = 1_000_000_000L

        const val ENTITY = "purchase_order"
        const val SERIES = "OC"
        const val ORDER_DATE = "orderDate"
        const val SUPPLIER_ID = "supplierId"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        private const val LINES = "lines"
        private const val SUPPLIER_ACTIVE = "ACTIVO"
        private const val PRODUCT_KIND = "PRODUCTO"
        const val BUSINESS_LINE_ID = "businessLineId"

        /** An update's audit event names the lines' accounts, in line order, when they change (BR-PUR-026). */
        private const val LINE_ACCOUNTS = "lineAccounts"

        /** No user: the actor `Approvals.open` marks segregation for, which the list's `awaiting` filter does not use. */
        private val NOBODY = UUID(0, 0)

        /** `OC-YYYY-NNNNNN`: the year's characters. */
        private const val YEAR_START = 3
        private const val YEAR_END = 7

        /** An update's audit event always carries the total, the level and the number of lines, before and after (UC-PUR-004). */
        private val ALWAYS_AUDITED = setOf("total", "approvalLevel", "lineCount")
        private const val COLUMNS =
            "id, number, status, order_date, required_date, supplier_id, branch_id, cost_center_id, business_line_id, quote_reference, " +
                "notes, currency, " +
                "total, line_count, approval_level, current_round_id, cancel_reason, cancelled_at, cancelled_by, version, created_at, " +
                "created_by, updated_at, updated_by, revision_no"

        /** BR-PUR-010: the order has a pending revision (`purchase_order_revision_pending_uq`). */
        private const val PENDING_REVISION_EXISTS =
            "EXISTS (SELECT 1 FROM purchase_order_revision v WHERE v.tenant_id = purchase_order.tenant_id " +
                "AND v.order_id = purchase_order.id AND v.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION'))"
    }
}
