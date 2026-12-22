package com.bbacore.inventory.inv

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundStatus
import com.bbacore.approval.api.RoundSummary
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.barredFor
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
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
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-INV-008 filters. */
internal class TransferFilter(
    val text: String?,
    val statuses: Set<TransferStatus>,
)

/**
 * UC-INV-008..011: transfers between branches, authorised in one step by someone other than the requester (BR-INV-005,
 * BR-APR-002; ADR-0017 as amended). The stock moves through the movement trigger, which values the outflow at the origin's average
 * cost and refuses an overdraft (BR-INV-001, BR-INV-002); the product row is locked first, so two transfers of one product queue.
 */
@Service
internal class TransferService(
    private val jdbc: JdbcClient,
    private val approvals: Approvals,
    private val dimensions: Dimensions,
    private val numbers: NumberSequences,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val requestedOn: LocalDate,
        val originId: UUID,
        val destinationId: UUID,
        val product: TransferProduct,
        val productActive: Boolean,
        val productKind: ProductKind,
        val quantity: Long,
        val status: TransferStatus,
        val roundId: UUID,
        val value: Long?,
        val completedOn: LocalDate?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID?,
        val updatedAt: Instant,
    )

    /** UC-INV-008. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: TransferFilter,
        session: CurrentSession,
    ): ListResponse<TransferResponse> {
        val conditions = mutableListOf("t.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += "t.status IN (:statuses)"
            params["statuses"] = filter.statuses.map { it.name }
        }
        filter.text?.let {
            conditions +=
                "(" +
                listOf(
                    "t.number",
                    "p.code",
                    "p.name",
                ).joinToString(" OR ") { c -> "${ProductService.folded(c)} LIKE :q ESCAPE '\\'" } +
                ")"
            params["q"] = ProductService.like(ProductService.fold(it))
        }
        val where = conditions.joinToString(" AND ")
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "number" -> "t.number"
                        "requestedOn" -> "t.requested_on"
                        else -> error("not a sortable field: ${key.field}")
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", t.id"
        val rows =
            jdbc
                .sql("SELECT $COLUMNS $FROM WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) $FROM WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        return ListResponse(
            responses(rows.take(request.size), session),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** UC-INV-009. */
    @Transactional
    fun create(
        request: TransferRequest,
        session: CurrentSession,
    ): TransferResponse {
        val tenant = TenantContext.require()
        val product =
            jdbc
                .sql("SELECT id, code, kind, active FROM product WHERE tenant_id = :tenant AND id = :id FOR SHARE")
                .param("tenant", tenant)
                .param("id", request.productId)
                .query { rs, _ -> Triple(rs.getString("code"), ProductKind.valueOf(rs.getString("kind")), rs.getBoolean("active")) }
                .optional()
                .orElse(null)
        val branches =
            dimensions.find(DimensionKind.BRANCH, listOf(request.originBranchId, request.destinationBranchId), forShare = true)
        val errors =
            listOfNotNull(
                when {
                    product == null -> FieldError(PRODUCT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
                    product.second != ProductKind.PRODUCTO -> FieldError(PRODUCT_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED) // BR-INV-003
                    !product.third -> FieldError(PRODUCT_ID, FieldErrorCode.REFERENCE_INACTIVE) // BR-INV-010
                    else -> null
                },
                branchError(ORIGIN_BRANCH_ID, branches[request.originBranchId]?.active),
                if (request.originBranchId == request.destinationBranchId) {
                    FieldError(DESTINATION_BRANCH_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
                } else {
                    branchError(DESTINATION_BRANCH_ID, branches[request.destinationBranchId]?.active)
                },
            )
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val origin = checkNotNull(branches[request.originBranchId])
        val available = available(request.productId, request.originBranchId)
        if (available < request.quantity) throw insufficient(checkNotNull(product).first, origin.code, available, request.quantity)

        val now = clock.instant()
        val today = LocalDate.now(clock.withZone(GUATEMALA))
        val id = UuidV7.generate(now)
        val round = approvals.submit(Subject(SubjectType.STOCK_TRANSFER, id), session.userId)
        val number = numbers.next(SERIES, today.year)
        jdbc
            .sql(
                "INSERT INTO stock_transfer (id, tenant_id, number, requested_on, origin_branch_id, destination_branch_id, product_id, " +
                    "quantity, status, current_round_id, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, " +
                    ":today, :origin, :destination, :product, :quantity, 'PENDIENTE', :round, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("number", number)
            .param("today", today)
            .param("origin", request.originBranchId)
            .param("destination", request.destinationBranchId)
            .param("product", request.productId)
            .param("quantity", request.quantity)
            .param("round", round.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "stock_transfer.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "product" to product?.first,
                        "origin" to origin.code,
                        "destination" to branches[request.destinationBranchId]?.code,
                        "quantity" to request.quantity,
                    ),
            ),
        )
        return responses(listOf(checkNotNull(find(id, lock = false))), session).single()
    }

    /** UC-INV-010: the stock moves out of the origin and into the destination, in this transaction. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): TransferResponse {
        val row = locked(id, expectedVersion)
        approvals.approve(row.roundId, session.userId) // E3: APR_SEGREGATION_OF_DUTIES
        val tenant = TenantContext.require()
        // The lock order of every stock writer (V20261121120100__inv_stock.sql): the product row first.
        jdbc
            .sql("SELECT id FROM product WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE")
            .param("tenant", tenant)
            .param("id", row.product.id)
            .query(UUID::class.java)
            .single()
        val available = available(row.product.id, row.originId)
        if (available < row.quantity) {
            val origin = dimensions.find(DimensionKind.BRANCH, listOf(row.originId))[row.originId]
            throw insufficient(row.product.code, origin?.code, available, row.quantity) // E4
        }
        val today = LocalDate.now(clock.withZone(GUATEMALA))
        val now = clock.instant()
        val value =
            jdbc
                .sql(
                    "INSERT INTO stock_movement (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_out, document_type, " +
                        "document_id, document_number, created_at, created_by) VALUES (:id, :tenant, :product, :branch, :today, " +
                        "'TRASPASO_SALIDA', :quantity, 'STOCK_TRANSFER', :transfer, :number, :now, :user) RETURNING value_out",
                ).param("id", UuidV7.generate(now))
                .param("tenant", tenant)
                .param("product", row.product.id)
                .param("branch", row.originId)
                .param("today", today)
                .param("quantity", row.quantity)
                .param("transfer", row.id)
                .param("number", row.number)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .query(Long::class.java)
                .single()
        jdbc
            .sql(
                "INSERT INTO stock_movement (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in, " +
                    "document_type, document_id, document_number, created_at, created_by) VALUES (:id, :tenant, :product, :branch, " +
                    ":today, 'TRASPASO_ENTRADA', :quantity, :value, 'STOCK_TRANSFER', :transfer, :number, :now, :user)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", tenant)
            .param("product", row.product.id)
            .param("branch", row.destinationId)
            .param("today", today)
            .param("quantity", row.quantity)
            .param("value", value)
            .param("transfer", row.id)
            .param("number", row.number)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        write(row, "status = 'COMPLETADO', value = :value, completed_on = :today", mapOf("value" to value, "today" to today), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "stock_transfer.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to TransferStatus.COMPLETADO.name, "value" to value),
                severity = AuditSeverity.WARNING,
            ),
        )
        return responses(listOf(checkNotNull(find(id, lock = false))), session).single()
    }

    /** UC-INV-011. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): TransferResponse {
        val row = locked(id, expectedVersion)
        approvals.reject(row.roundId, session.userId, reason) // E3
        write(row, "status = 'RECHAZADO'", emptyMap(), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "stock_transfer.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to TransferStatus.RECHAZADO.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return responses(listOf(checkNotNull(find(id, lock = false))), session).single()
    }

    private fun locked(
        id: UUID,
        expectedVersion: Long,
    ): Row {
        val row = find(id, lock = true) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        if (row.status != TransferStatus.PENDIENTE) {
            throw ApiException(InvErrorCode.INV_TRANSFER_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        return row
    }

    private fun write(
        row: Row,
        sets: String,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE stock_transfer SET $sets, updated_at = :updatedAt, updated_by = :updatedBy, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(
                    params +
                        mapOf(
                            "updatedAt" to clock.instant().toSqlTimestamp(),
                            "updatedBy" to session.userId,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                        ),
                ).update()
        check(updated == 1) { "the transfer was locked, so the conditional update must find it" }
    }

    private fun available(
        productId: UUID,
        branchId: UUID,
    ): Long =
        jdbc
            .sql("SELECT quantity FROM stock_balance WHERE tenant_id = :tenant AND product_id = :product AND branch_id = :branch")
            .param("tenant", TenantContext.require())
            .param("product", productId)
            .param("branch", branchId)
            .query(Long::class.java)
            .optional()
            .orElse(0L)

    private fun branchError(
        field: String,
        active: Boolean?,
    ): FieldError? =
        when (active) {
            null -> FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)
            false -> FieldError(field, FieldErrorCode.REFERENCE_INACTIVE)
            true -> null
        }

    private fun insufficient(
        product: String,
        branch: String?,
        available: Long,
        requested: Long,
    ) = ApiException(
        InvErrorCode.INV_INSUFFICIENT_STOCK,
        mapOf("product" to product, "branch" to branch, "available" to available, "requested" to requested),
    )

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS $FROM WHERE t.tenant_id = :tenant AND t.id = :id" + if (lock) " FOR UPDATE OF t" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            requestedOn = rs.getObject("requested_on", LocalDate::class.java),
            originId = rs.getObject("origin_branch_id", UUID::class.java),
            destinationId = rs.getObject("destination_branch_id", UUID::class.java),
            product =
                TransferProduct(
                    rs.getObject("product_id", UUID::class.java),
                    rs.getString("product_code"),
                    rs.getString("product_name"),
                    rs.getString("product_unit"),
                ),
            productActive = rs.getBoolean("product_active"),
            productKind = ProductKind.valueOf(rs.getString("product_kind")),
            quantity = rs.getLong("quantity"),
            status = TransferStatus.valueOf(rs.getString("status")),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            value = rs.getObject("value", java.lang.Long::class.java)?.toLong(),
            completedOn = rs.getObject("completed_on", LocalDate::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
        )

    /** The answers of [rows], with their branches, rounds and people read in one call each. */
    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
    ): List<TransferResponse> {
        val branches = dimensions.find(DimensionKind.BRANCH, rows.flatMap { listOf(it.originId, it.destinationId) })
        val rounds: Map<UUID, RoundSummary> = approvals.summaries(rows.map { it.roundId })
        val people = actors.namesOf(rounds.values.flatMap { listOfNotNull(it.submittedBy, it.closedBy) }.toSet())
        val costs = InvPermissions.STOCK_COST_READ in session.permissions
        // BR-APR-008 (UX-19): a transfer waiting for an authorisation the session may give, from which segregation bars it (BR-APR-002).
        val open = approvals.openAmong(rounds.values.filter { it.status == RoundStatus.OPEN }.map { it.id }, session.userId)
        val mayApprove = InvPermissions.STOCK_TRANSFER_APPROVE in session.permissions
        return rows.map { row ->
            val round = checkNotNull(rounds[row.roundId])
            val requester = checkNotNull(round.submittedBy)
            TransferResponse(
                id = row.id,
                number = row.number,
                requestedOn = row.requestedOn,
                origin = checkNotNull(branches[row.originId]).ref(),
                destination = checkNotNull(branches[row.destinationId]).ref(),
                product = row.product,
                quantity = row.quantity,
                status = row.status,
                value = if (costs) row.value else null,
                completedOn = row.completedOn,
                requestedBy = PersonRef(requester, people[requester]),
                decidedBy = round.closedBy?.let { PersonRef(it, people[it]) },
                decidedAt = round.closedAt,
                rejectionReason = round.reason,
                barred = open.barredFor(row.roundId) { mayApprove },
                version = row.version,
                createdAt = row.createdAt,
                updatedAt = row.updatedAt,
            )
        }
    }

    companion object {
        const val SERIES = "TRA"
        const val ENTITY = "stock_transfer"
        const val ORIGIN_BRANCH_ID = "originBranchId"
        const val DESTINATION_BRANCH_ID = "destinationBranchId"
        const val PRODUCT_ID = "productId"
        private val GUATEMALA: ZoneId = ZoneId.of("America/Guatemala")

        private const val COLUMNS =
            "t.id, t.number, t.requested_on, t.origin_branch_id, t.destination_branch_id, t.product_id, t.quantity, t.status, " +
                "t.current_round_id, t.value, t.completed_on, t.version, t.created_at, t.created_by, t.updated_at, " +
                "p.code AS product_code, p.name AS product_name, p.unit AS product_unit, p.active AS product_active, p.kind AS product_kind"

        private const val FROM = "FROM stock_transfer t JOIN product p ON p.tenant_id = t.tenant_id AND p.id = t.product_id"
    }
}
