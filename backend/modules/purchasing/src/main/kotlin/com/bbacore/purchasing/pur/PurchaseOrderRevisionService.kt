package com.bbacore.purchasing.pur

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundRole
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.segregationOfDuties
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.Products
import com.bbacore.inventory.api.productNotForPurchase
import com.bbacore.kernel.UuidV7
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * UC-PUR-011..015: the revision of an approved purchase order (BR-PUR-010). Plain SQL with a lock and a conditional update, as the
 * order's own writes; the database keeps the same rules (`V20261207235100__pur_order_revision`).
 *
 * Lock order (UseCase-PUR.md, "Revisions"). The proposal: the order `FOR NO KEY UPDATE`, the new lines' products `FOR SHARE`, then
 * the revision's round. Every action on a revision: the revision `FOR NO KEY UPDATE`, then (at the approval) the order, then the
 * round through `Approvals`. No path locks an invoice, so none meets an invoice-first path (UC-PAY-012..015) in reverse.
 */
@Service
internal class PurchaseOrderRevisionService(
    private val jdbc: JdbcClient,
    private val products: Products,
    private val approvals: Approvals,
    private val orders: PurchaseOrderService,
    /** BR-PUR-026: the test of a new line's account. */
    private val accountChecks: LineAccountChecks,
    private val suppliers: Suppliers,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Revision(
        val id: UUID,
        val orderId: UUID,
        val revisionNo: Int,
        val status: RevisionStatus,
        val total: Long,
        val approvalLevel: Int,
        val roundId: UUID?,
        val createdBy: UUID,
        val version: Long,
    )

    /** An order line as the revision reads it: base [quantity], price per presentation. */
    private class Current(
        val lineNo: Int,
        val kind: LineKind,
        val productId: UUID?,
        val description: String?,
        val presentation: String,
        val factor: Int,
        val quantity: Long,
        val unitPrice: Long,
        val accountId: UUID?,
    )

    /** A proposed line, as stored: base [quantity]. */
    private data class Proposed(
        val lineNo: Int,
        val kind: LineKind,
        val productId: UUID?,
        val description: String?,
        val presentation: String,
        val factor: Int,
        val quantity: Long,
        val unitPrice: Long,
        val quantityBefore: Long? = null,
        val unitPriceBefore: Long? = null,
        val accountId: UUID? = null,
    ) {
        val amount: Long get() = amountOfBase(quantity, unitPrice, factor)
    }

    /** UC-PUR-011: proposes a revision of an approved or invoiced order, after a rejected difference of one of its invoices. */
    @Transactional
    fun propose(
        orderId: UUID,
        expectedVersion: Long,
        command: RevisionCommand,
        session: CurrentSession,
    ): PurchaseOrderResponse {
        val order = lockOrder(orderId) ?: throw notFound()
        // The supplier shared after its order (an invoice's order): a pending revision keeps the supplier from stopping (UC-SUP-008
        // E6, slice T-SUP), so a stop and a proposal take turns.
        suppliers.find(listOf(order.supplierId), forShare = true)
        if (order.version != expectedVersion) throw versionConflict(order.version) // E8
        if (order.status !in REVISABLE) {
            throw ApiException(PurErrorCode.PUR_ORDER_STATUS_INVALID, mapOf("status" to order.status.name)) // E3
        }
        pendingOf(orderId)?.let { throw ApiException(PurErrorCode.PUR_REVISION_PENDING, mapOf("revision" to it)) } // E4
        // E5: the invoice is one of the order's, its difference rejected (read unlocked: its own writers lock it, then this order).
        if (!rejectedInvoiceOf(orderId, command.invoiceId)) throw ApiException(PurErrorCode.PUR_REVISION_NOT_ALLOWED)
        val current = currentLines(orderId)
        val proposed = proposedLines(current, command) // E2, E6
        val posted = orderBilling(jdbc, listOf(orderId)).getValue(orderId)
        requireAbovePosted(current, proposed, posted) // E7
        val total = proposed.sumOf { it.amount }
        val quote = if (command.quoteGiven) command.quoteReference else order.quoteReference
        if (total >
            MAX_TOTAL
        ) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(
                            LINES,
                            FieldErrorCode.OUT_OF_RANGE,
                            mapOf(
                                "min" to 1,
                                "max" to MAX_TOTAL,
                            ),
                        ),
                    ),
            )
        }
        // E9 (BR-PUR-003): above Q5,000.00 the revision carries a quote reference.
        if (total > LEVEL_1_LIMIT && quote == null) {
            throw ApiException(PurErrorCode.PUR_QUOTE_REFERENCE_REQUIRED, mapOf("threshold" to LEVEL_1_LIMIT, "total" to total))
        }
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val number = order.revisionNo.coerceAtLeast(lastRevisionNo(orderId)) + 1
        val tenant = TenantContext.require()
        jdbc
            .sql(
                "INSERT INTO purchase_order_revision (id, tenant_id, order_id, revision_no, invoice_id, reason, quote_reference, total, " +
                    "line_count, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :order, " +
                    ":number, :invoice, :reason, " +
                    ":quote, :total, :lineCount, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("order", orderId)
            .param("number", number)
            .param("invoice", command.invoiceId)
            .param("reason", command.reason)
            .param("quote", quote)
            .param("total", total)
            .param("lineCount", proposed.size)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        proposed.forEach { line ->
            jdbc
                .sql(
                    "INSERT INTO purchase_order_revision_line (tenant_id, revision_id, line_no, kind, " +
                        "product_id, description, presentation, " +
                        "factor, quantity, unit_price, quantity_before, unit_price_before, account_id) VALUES (:tenant, " +
                        ":revision, :lineNo, :kind, :product, " +
                        ":description, :presentation, :factor, :quantity, :unitPrice, :quantityBefore, :unitPriceBefore, :account)",
                ).param("tenant", tenant)
                .param("revision", id)
                .param("lineNo", line.lineNo)
                .param("kind", line.kind.name)
                .param("product", line.productId)
                .param("description", line.description)
                .param("presentation", line.presentation)
                .param("factor", line.factor)
                .param("quantity", line.quantity)
                .param("unitPrice", line.unitPrice)
                .param("quantityBefore", line.quantityBefore)
                .param("unitPriceBefore", line.unitPriceBefore)
                .param("account", line.accountId)
                .update()
        }
        // The round: its count comes from the revision's level (the purchasing trigger on approval_round), then the revision names it.
        val round = approvals.submit(Subject(SubjectType.PURCHASE_ORDER_REVISION, id), session.userId)
        val named =
            jdbc
                .sql(
                    "UPDATE purchase_order_revision SET current_round_id = :round, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = 1 AND current_round_id IS NULL",
                ).param("round", round.id)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", id)
                .update()
        check(named == 1) { "the revision was just inserted" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "purchase_order.revision.propose",
                entityType = PurchaseOrderService.ENTITY,
                entityId = orderId,
                after =
                    mapOf(
                        "number" to order.number,
                        "revision" to number,
                        "invoice" to command.invoiceId.toString(),
                        "reason" to command.reason,
                        "totalBefore" to order.total,
                        "total" to total,
                        "approvalLevel" to approvalLevelOf(total),
                        "stepCount" to round.stepCount,
                        "lineCount" to proposed.size,
                    ),
            ),
        )
        return orders.get(orderId, session)
    }

    /** UC-PUR-012: a one-step round of a level-1 revision is approved by the review, which applies it; a two-step round is validated. */
    @Transactional
    fun review(
        orderId: UUID,
        revisionNo: Int,
        expectedVersion: Long,
        session: CurrentSession,
    ): PurchaseOrderResponse {
        val revision = locked(orderId, revisionNo, expectedVersion) // E4
        requireStatus(revision, RevisionStatus.PENDIENTE_REVISION) // E2
        val roundId = checkNotNull(revision.roundId)
        val round = checkNotNull(approvals.summaries(listOf(roundId))[roundId])
        // E5 (R3): a level-2 revision's single step is the authorisation's.
        if (awaitingOf(OrderStatus.PENDIENTE_REVISION, round.stepCount, revision.approvalLevel) != OrderAwaiting.REVIEW) {
            throw forbidden(PurPermissions.PURCHASE_ORDER_APPROVE)
        }
        val status =
            if (round.stepCount == 1) {
                val order = checkNotNull(lockOrder(orderId)) { "a foreign key" }
                requireStillAbovePosted(revision) // E6
                approvals.approve(roundId, session.userId) // E3: the engine bars the proposer
                apply(revision, order, session)
                RevisionStatus.APROBADA
            } else {
                approvals.validate(roundId, session.userId) // E3
                transition(revision, RevisionStatus.PENDIENTE_AUTORIZACION, session)
                RevisionStatus.PENDIENTE_AUTORIZACION
            }
        write(
            session,
            "purchase_order.revision.review",
            revision,
            mapOf("status" to status.name, "approvalLevel" to revision.approvalLevel),
        )
        return orders.get(orderId, session)
    }

    /** UC-PUR-013: the authorisation of a validated two-step round, or the single step of a one-step round; applies the revision. */
    @Transactional
    fun approve(
        orderId: UUID,
        revisionNo: Int,
        expectedVersion: Long,
        session: CurrentSession,
    ): PurchaseOrderResponse {
        val revision = locked(orderId, revisionNo, expectedVersion) // E5
        val roundId = checkNotNull(revision.roundId)
        val round = checkNotNull(approvals.summaries(listOf(roundId))[roundId])
        val oneStep = revision.status == RevisionStatus.PENDIENTE_REVISION && round.stepCount == 1
        if (revision.status != RevisionStatus.PENDIENTE_AUTORIZACION && !oneStep) throw statusInvalid(revision) // E2
        if (revision.approvalLevel == UNLIMITED_LEVEL) requirePermission(session, PurPermissions.PURCHASE_ORDER_APPROVE_UNLIMITED) // E3
        val order = checkNotNull(lockOrder(orderId)) { "a foreign key" }
        requireStillAbovePosted(revision) // E6
        approvals.approve(roundId, session.userId) // E4: the engine's bar
        val applied = apply(revision, order, session)
        write(
            session,
            "purchase_order.revision.approve",
            revision,
            mapOf("status" to RevisionStatus.APROBADA.name, "total" to revision.total, "orderStatus" to applied.name),
        )
        return orders.get(orderId, session)
    }

    /** UC-PUR-014: rejects a pending revision with [reason]; the order stays as it was. The permission follows the step (E1). */
    @Transactional
    fun reject(
        orderId: UUID,
        revisionNo: Int,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): PurchaseOrderResponse {
        orders.checkMayReject(session)
        val revision = find(orderId, revisionNo, lock = true) ?: throw notFound()
        if (revision.status != RevisionStatus.PENDIENTE_REVISION && revision.status != RevisionStatus.PENDIENTE_AUTORIZACION) {
            throw statusInvalid(revision) // E2
        }
        val roundId = checkNotNull(revision.roundId)
        val round = checkNotNull(approvals.summaries(listOf(roundId))[roundId])
        val asOrder =
            if (revision.status ==
                RevisionStatus.PENDIENTE_REVISION
            ) {
                OrderStatus.PENDIENTE_REVISION
            } else {
                OrderStatus.PENDIENTE_AUTORIZACION
            }
        when {
            asOrder == OrderStatus.PENDIENTE_REVISION && round.stepCount == 1 && revision.approvalLevel == 1 -> Unit
            awaitingOf(asOrder, round.stepCount, revision.approvalLevel) == OrderAwaiting.REVIEW ->
                requirePermission(session, PurPermissions.PURCHASE_ORDER_REVIEW)
            else -> {
                requirePermission(session, PurPermissions.PURCHASE_ORDER_APPROVE)
                if (revision.approvalLevel == UNLIMITED_LEVEL) requirePermission(session, PurPermissions.PURCHASE_ORDER_APPROVE_UNLIMITED)
            }
        }
        if (revision.version != expectedVersion) throw versionConflict(revision.version) // E4
        // E3: at authorisation the reviewer may not reject (BR-PUR-002, as for an order); the engine refuses the proposer.
        if (revision.status == RevisionStatus.PENDIENTE_AUTORIZACION && round.validatedBy == session.userId) {
            throw segregationOfDuties(StepKind.REJECT, RoundRole.VALIDATOR)
        }
        approvals.reject(roundId, session.userId, reason)
        transition(revision, RevisionStatus.RECHAZADA, session)
        write(
            session,
            "purchase_order.revision.reject",
            revision,
            mapOf("status" to RevisionStatus.RECHAZADA.name, "reason" to reason),
            AuditSeverity.WARNING,
        )
        return orders.get(orderId, session)
    }

    /** UC-PUR-015: its proposer withdraws a pending revision; its round is withdrawn with it (ADR-0017, amendment 5). */
    @Transactional
    fun withdraw(
        orderId: UUID,
        revisionNo: Int,
        expectedVersion: Long,
        session: CurrentSession,
    ): PurchaseOrderResponse {
        val revision = locked(orderId, revisionNo, expectedVersion) // E4
        if (revision.status != RevisionStatus.PENDIENTE_REVISION && revision.status != RevisionStatus.PENDIENTE_AUTORIZACION) {
            throw statusInvalid(revision) // E2
        }
        if (revision.createdBy != session.userId) throw ApiException(PurErrorCode.PUR_NOT_DRAFT_CREATOR) // E3
        approvals.withdraw(checkNotNull(revision.roundId), session.userId)
        transition(revision, RevisionStatus.RETIRADA, session)
        write(session, "purchase_order.revision.withdraw", revision, mapOf("status" to RevisionStatus.RETIRADA.name), AuditSeverity.WARNING)
        return orders.get(orderId, session)
    }

    // ---- helpers ----------------------------------------------------------------------------------------------------------------

    /** The approved revision applied to the locked [order] (BR-PUR-010): the header first, then the lines; the order's new status. */
    private fun apply(
        revision: Revision,
        order: OrderHead,
        session: CurrentSession,
    ): OrderStatus {
        transition(revision, RevisionStatus.APROBADA, session)
        val proposed = revisionLines(revision.id)
        val current = currentLines(order.id).associateBy { it.lineNo }
        val posted = orderBilling(jdbc, listOf(order.id)).getValue(order.id)
        // BR-PUR-004: the status from what posted invoices bill on the revised quantities.
        val billed = proposed.sumOf { posted[it.lineNo]?.posted ?: 0 }
        val status =
            when {
                billed == 0L -> OrderStatus.APROBADA
                proposed.all { (posted[it.lineNo]?.posted ?: 0) >= it.quantity } -> OrderStatus.FACTURADA
                else -> OrderStatus.FACTURADA_PARCIAL
            }
        val tenant = TenantContext.require()
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE purchase_order SET revision_no = :revision, total = :total, line_count = " +
                        ":lineCount, quote_reference = :quote, " +
                        "status = :status, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("revision", revision.revisionNo)
                .param("total", revision.total)
                .param("lineCount", proposed.size)
                .param("quote", quoteOf(revision.id))
                .param("status", status.name)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", order.id)
                .param("version", order.version)
                .update()
        check(updated == 1) { "the order was locked, so the conditional update must find it" }
        proposed.forEach { line ->
            val was = current[line.lineNo]
            if (was == null) {
                jdbc
                    .sql(
                        "INSERT INTO purchase_order_line (tenant_id, order_id, line_no, kind, product_id, " +
                            "description, quantity, unit_price, " +
                            "presentation, factor, account_id) VALUES (:tenant, :order, :lineNo, :kind, :product, :description, " +
                            ":quantity, :unitPrice, " +
                            ":presentation, :factor, :account)",
                    ).param("tenant", tenant)
                    .param("order", order.id)
                    .param("lineNo", line.lineNo)
                    .param("kind", line.kind.name)
                    .param("product", line.productId)
                    .param("description", line.description)
                    .param("quantity", line.quantity)
                    .param("unitPrice", line.unitPrice)
                    .param("presentation", line.presentation)
                    .param("factor", line.factor)
                    .param("account", line.accountId)
                    .update()
            } else if (was.quantity != line.quantity || was.unitPrice != line.unitPrice) {
                jdbc
                    .sql(
                        "UPDATE purchase_order_line SET quantity = :quantity, unit_price = :unitPrice " +
                            "WHERE tenant_id = :tenant AND order_id = :order AND line_no = :lineNo",
                    ).param("quantity", line.quantity)
                    .param("unitPrice", line.unitPrice)
                    .param("tenant", tenant)
                    .param("order", order.id)
                    .param("lineNo", line.lineNo)
                    .update()
            }
        }
        return status
    }

    /** UC-PUR-011 E2 and E6: the body's lines over the order's, numbered after them; new lines copy their item's presentation. */
    private fun proposedLines(
        current: List<Current>,
        command: RevisionCommand,
    ): List<Proposed> {
        val errors = mutableListOf<FieldError>()
        val byNo = current.associateBy { it.lineNo }
        val changes = mutableMapOf<Int, RevisionLineInput.Existing>()
        command.lines.forEachIndexed { index, line ->
            if (line !is RevisionLineInput.Existing) return@forEachIndexed
            when {
                line.lineNo !in byNo -> errors += FieldError("$LINES[$index].lineNo", FieldErrorCode.REFERENCE_NOT_FOUND)
                line.lineNo in changes -> errors += FieldError("$LINES[$index].lineNo", FieldErrorCode.NOT_ALLOWED_VALUE)
                else -> changes[line.lineNo] = line
            }
        }
        val added = command.lines.withIndex().filter { it.value is RevisionLineInput.Added }
        if (current.size + added.size > MAX_LINES) {
            errors += FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES - current.size))
        }
        // New INVENTARIO lines: their products shared, active, of kind PRODUCTO and for purchase (BR-PUR-006, BR-INV-017).
        val found = products.find(added.mapNotNull { (it.value as RevisionLineInput.Added).productId }.distinct(), forShare = true)
        added.forEach { (index, value) ->
            val line = value as RevisionLineInput.Added
            val product = line.productId?.let { found[it] }
            val code =
                when {
                    line.productId == null -> null
                    product == null -> FieldErrorCode.REFERENCE_NOT_FOUND
                    product.kind != PRODUCT_KIND -> FieldErrorCode.REFERENCE_NOT_ALLOWED
                    !product.active -> FieldErrorCode.REFERENCE_INACTIVE
                    else -> null
                }
            code?.let { errors += FieldError("$LINES[$index].productId", it) }
        }
        // BR-PUR-026 (UC-PUR-011 E10, E11): a line the revision adds names its account as an order's new line does; the number it
        // would take is `current.size + n + 1`.
        val accountChecked =
            accountChecks.orderLines(
                added.mapIndexed { n, (index, value) ->
                    val line = value as RevisionLineInput.Added
                    OrderLineAccount("$LINES[$index]", current.size + n + 1, line.kind, line.accountId)
                },
            )
        errors += accountChecked.errors
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        added.forEach { (index, value) ->
            val product = (value as RevisionLineInput.Added).productId?.let { found.getValue(it) } ?: return@forEach
            if (!product.purchasable) throw productNotForPurchase(product.code, index + 1)
        }
        accountChecked.fault?.let { throw it }
        val kept =
            current.map { line ->
                val change = changes[line.lineNo]
                Proposed(
                    line.lineNo,
                    line.kind,
                    line.productId,
                    line.description,
                    line.presentation,
                    line.factor,
                    change?.let { it.quantity * line.factor } ?: line.quantity,
                    change?.unitPrice ?: line.unitPrice,
                    line.quantity,
                    line.unitPrice,
                    line.accountId,
                )
            }
        val fresh =
            added.mapIndexed { n, (_, value) ->
                val line = value as RevisionLineInput.Added
                val product = line.productId?.let { found.getValue(it) }
                val pack =
                    if (product == null ||
                        line.inBaseUnit
                    ) {
                        Pack.UNIT
                    } else {
                        Pack(product.purchasePresentation, product.unitsPerPresentation)
                    }
                Proposed(
                    current.size + n + 1,
                    line.kind,
                    line.productId,
                    line.description,
                    pack.presentation,
                    pack.factor,
                    line.quantity * pack.factor,
                    line.unitPrice,
                    accountId = line.accountId,
                )
            }
        val all = kept + fresh
        // Each line's base quantity and amount within the order line's bounds (BR-PUR-006, BR-PUR-008).
        all.forEach { line ->
            val index =
                command.lines.indexOfFirst { (it as? RevisionLineInput.Existing)?.lineNo == line.lineNo }.takeIf { it >= 0 }
                    ?: added.getOrNull(line.lineNo - current.size - 1)?.index
            if (line.quantity > MAX_BASE_QUANTITY || line.amount !in 1..MAX_AMOUNT) {
                errors +=
                    FieldError(index?.let { "$LINES[$it]" } ?: LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_AMOUNT))
            }
            // BR-AST-007 (slice 19a stage 2): an existing asset line's new quantity in whole units, 1 to 100 (a new one: the parser).
            if (line.kind == LineKind.ACTIVO_FIJO && index != null && line.quantity != line.quantityBefore) {
                assetUnitsError("$LINES[$index].quantity", line.quantity)?.let { errors += it }
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return all
    }

    /** UC-PUR-011 E7 (BR-PUR-010): a line whose quantity changes is not below what its posted invoices bill on it. */
    private fun requireAbovePosted(
        current: List<Current>,
        proposed: List<Proposed>,
        posted: Map<Int, LineBilling>,
    ) {
        val was = current.associateBy { it.lineNo }
        proposed.forEach { line ->
            val before = was[line.lineNo] ?: return@forEach
            val billed = posted[line.lineNo]?.posted ?: 0
            if (line.quantity != before.quantity && line.quantity < billed) {
                throw ApiException(PurErrorCode.PUR_REVISION_BELOW_BILLED, mapOf("line" to line.lineNo, "posted" to billed))
            }
        }
    }

    /** UC-PUR-012 E6, UC-PUR-013 E6: the floor again under the order's lock, since invoices may have posted while it waited. */
    private fun requireStillAbovePosted(revision: Revision) {
        requireAbovePosted(
            currentLines(revision.orderId),
            revisionLines(revision.id),
            orderBilling(jdbc, listOf(revision.orderId)).getValue(revision.orderId),
        )
    }

    private class OrderHead(
        val id: UUID,
        val number: String,
        val status: OrderStatus,
        val total: Long,
        val quoteReference: String?,
        val revisionNo: Int,
        val version: Long,
        val supplierId: UUID,
    )

    private fun lockOrder(id: UUID): OrderHead? =
        jdbc
            .sql(
                "SELECT id, number, status, total, quote_reference, revision_no, version, supplier_id FROM purchase_order " +
                    "WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                OrderHead(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    OrderStatus.valueOf(rs.getString("status")),
                    rs.getLong("total"),
                    rs.getString("quote_reference"),
                    rs.getInt("revision_no"),
                    rs.getLong("version"),
                    rs.getObject("supplier_id", UUID::class.java),
                )
            }.optional()
            .orElse(null)

    /** The number of the order's pending revision, or null (BR-PUR-010: one at a time). */
    private fun pendingOf(orderId: UUID): Int? = pendingRevisionOf(jdbc, orderId)

    private fun lastRevisionNo(orderId: UUID): Int =
        jdbc
            .sql("SELECT coalesce(max(revision_no), 0) FROM purchase_order_revision WHERE tenant_id = :tenant AND order_id = :order")
            .param("tenant", TenantContext.require())
            .param("order", orderId)
            .query(Int::class.java)
            .single()

    private fun rejectedInvoiceOf(
        orderId: UUID,
        invoiceId: UUID,
    ): Boolean =
        jdbc
            .sql(
                "SELECT count(*) FROM supplier_invoice WHERE tenant_id = :tenant AND id = :invoice AND purchase_order_id = :order " +
                    "AND status = 'DIFERENCIA_RECHAZADA'",
            ).param("tenant", TenantContext.require())
            .param("invoice", invoiceId)
            .param("order", orderId)
            .query(Long::class.java)
            .single() > 0

    private fun currentLines(orderId: UUID): List<Current> =
        jdbc
            .sql(
                "SELECT line_no, kind, product_id, description, presentation, factor, quantity, unit_price, account_id " +
                    "FROM purchase_order_line WHERE tenant_id = :tenant AND order_id = :order ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("order", orderId)
            .query { rs, _ ->
                Current(
                    rs.getInt("line_no"),
                    LineKind.valueOf(rs.getString("kind")),
                    rs.getObject("product_id", UUID::class.java),
                    rs.getString("description"),
                    rs.getString("presentation"),
                    rs.getInt("factor"),
                    rs.getLong("quantity"),
                    rs.getLong("unit_price"),
                    rs.getObject("account_id", UUID::class.java),
                )
            }.list()

    private fun revisionLines(revisionId: UUID): List<Proposed> =
        jdbc
            .sql(
                "SELECT line_no, kind, product_id, description, presentation, factor, quantity, unit_price, account_id " +
                    "FROM purchase_order_revision_line " +
                    "WHERE tenant_id = :tenant AND revision_id = :revision ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("revision", revisionId)
            .query { rs, _ ->
                Proposed(
                    rs.getInt("line_no"),
                    LineKind.valueOf(rs.getString("kind")),
                    rs.getObject("product_id", UUID::class.java),
                    rs.getString("description"),
                    rs.getString("presentation"),
                    rs.getInt("factor"),
                    rs.getLong("quantity"),
                    rs.getLong("unit_price"),
                    accountId = rs.getObject("account_id", UUID::class.java),
                )
            }.list()

    private fun quoteOf(revisionId: UUID): String? =
        jdbc
            .sql("SELECT quote_reference FROM purchase_order_revision WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", revisionId)
            .query { rs, _ -> rs.getString("quote_reference") }
            .single()

    private fun locked(
        orderId: UUID,
        revisionNo: Int,
        expectedVersion: Long,
    ): Revision {
        val revision = find(orderId, revisionNo, lock = true) ?: throw notFound()
        if (revision.version != expectedVersion) throw versionConflict(revision.version)
        return revision
    }

    private fun find(
        orderId: UUID,
        revisionNo: Int,
        lock: Boolean,
    ): Revision? =
        jdbc
            .sql(
                "SELECT id, order_id, revision_no, status, total, approval_level, current_round_id, created_by, version " +
                    "FROM purchase_order_revision WHERE tenant_id = :tenant AND order_id = :order AND revision_no = :number" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("order", orderId)
            .param("number", revisionNo)
            .query { rs, _ ->
                Revision(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("order_id", UUID::class.java),
                    rs.getInt("revision_no"),
                    RevisionStatus.valueOf(rs.getString("status")),
                    rs.getLong("total"),
                    rs.getInt("approval_level"),
                    rs.getObject("current_round_id", UUID::class.java),
                    rs.getObject("created_by", UUID::class.java),
                    rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    private fun transition(
        revision: Revision,
        status: RevisionStatus,
        session: CurrentSession,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE purchase_order_revision SET status = :status, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = :from",
                ).param("status", status.name)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", revision.id)
                .param("version", revision.version)
                .param("from", revision.status.name)
                .update()
        check(updated == 1) { "the revision was locked, so the conditional update must find it" }
    }

    private fun write(
        session: CurrentSession,
        action: String,
        revision: Revision,
        after: Map<String, Any?>,
        severity: AuditSeverity = AuditSeverity.INFO,
    ) = audit.write(
        AuditEvent(
            actor = AuditActor.User(session.userId),
            action = action,
            entityType = PurchaseOrderService.ENTITY,
            entityId = revision.orderId,
            before = mapOf("revision" to revision.revisionNo, "status" to revision.status.name),
            after = mapOf("revision" to revision.revisionNo) + after,
            severity = severity,
        ),
    )

    private fun requireStatus(
        revision: Revision,
        status: RevisionStatus,
    ) {
        if (revision.status != status) throw statusInvalid(revision)
    }

    private fun requirePermission(
        session: CurrentSession,
        permission: String,
    ) {
        if (permission !in session.permissions) throw forbidden(permission)
    }

    private fun forbidden(permission: String) = ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to permission))

    private fun statusInvalid(revision: Revision) =
        ApiException(PurErrorCode.PUR_REVISION_STATUS_INVALID, mapOf("status" to revision.status.name))

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        val REVISABLE = setOf(OrderStatus.APROBADA, OrderStatus.FACTURADA_PARCIAL, OrderStatus.FACTURADA)
        const val LINES = "lines"
        const val MAX_LINES = 50
        const val MAX_BASE_QUANTITY = 1_000_000_000L
        const val MAX_AMOUNT = 1_000_000_000_000L
        const val MAX_TOTAL = 9_000_000_000_000_000L
        const val PRODUCT_KIND = "PRODUCTO"
    }
}

/** The number of [orderId]'s pending revision, or null (BR-PUR-010), on `purchase_order_revision_pending_uq`. */
internal fun pendingRevisionOf(
    jdbc: JdbcClient,
    orderId: UUID,
): Int? =
    jdbc
        .sql(
            "SELECT revision_no FROM purchase_order_revision WHERE tenant_id = :tenant AND order_id = :order " +
                "AND status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION')",
        ).param("tenant", TenantContext.require())
        .param("order", orderId)
        .query(Int::class.java)
        .optional()
        .orElse(null)
