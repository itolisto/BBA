package com.bbacore.sales.bil

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.partners.api.ContractLineRef
import com.bbacore.partners.api.CustomerContracts
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

internal data class ExtraCommand(
    val contractLineId: UUID,
    val workDate: LocalDate,
    val hours: Long,
    val reference: String,
)

internal data class ExtraFilter(
    val from: LocalDate,
    val to: LocalDate,
    val statuses: List<ExtraStatus>,
    val contractId: UUID?,
    val customerId: UUID?,
)

/**
 * UC-BIL-001..003: the extra services (BR-BIL-007). Plain SQL; the database keeps the same rules (`billing_extra_service_guard`).
 * Lock order: a record shares the line's customer (`CustomerContracts.shareLine`), then reads the period's emitted pre-invoice; a
 * cancel locks the extra `FOR UPDATE` alone.
 */
@Service
internal class ExtraServices(
    private val jdbc: JdbcClient,
    private val store: BillingStore,
    private val contracts: CustomerContracts,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: ExtraFilter,
    ): ListResponse<ExtraServiceResponse> {
        val conditions = mutableListOf("e.work_date BETWEEN :from AND :to")
        val params = mutableMapOf<String, Any?>("from" to filter.from, "to" to filter.to)
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "e.status IN (:statuses)"
            params["statuses"] = it.map { s -> s.name }
        }
        // The contract's and the customer's filters name their lines (partners' api; no join of its tables).
        val contractIds =
            listOfNotNull(
                filter.contractId?.let { setOf(it) },
                filter.customerId?.let { customer -> contracts.contractsOf(customer).map { it.id }.toSet() },
            ).reduceOrNull { a, b -> a intersect b }
        if (contractIds != null) {
            val lines = contracts.contractLines(contractIds).map { it.id }
            if (lines.isEmpty()) return ListResponse(emptyList(), PageInfo(request.size, false))
            conditions += "e.contract_line_id IN (:lines)"
            params["lines"] = lines.toSet()
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "workDate" -> "e.work_date$direction"
                    "reference" -> "e.reference$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", e.id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            store.extras(
                conditions.joinToString(" AND "),
                params + mapOf("limit" to request.size + 1, "offset" to request.offset),
                "ORDER BY $order LIMIT :limit OFFSET :offset",
            )
        return ListResponse(store.extraResponses(rows.take(request.size)), PageInfo(request.size, rows.size > request.size))
    }

    @Transactional
    fun record(
        command: ExtraCommand,
        session: CurrentSession,
    ): ExtraServiceResponse {
        val line = contracts.shareLine(command.contractLineId) ?: throw lineRefused(FieldErrorCode.REFERENCE_NOT_FOUND, null)
        when {
            line.kind != ContractLineRef.PUESTO -> throw lineRefused(FieldErrorCode.REFERENCE_NOT_ALLOWED, NOT_POST) // E3
            line.customerSegment != ContractLineRef.INSTITUCIONAL || !line.inForce(command.workDate) ->
                throw lineRefused(FieldErrorCode.REFERENCE_NOT_ALLOWED, NOT_IN_FORCE)
        }
        // E4: the contract's period holding the day has an emitted pre-invoice.
        jdbc
            .sql(
                "SELECT id FROM billing_bill WHERE tenant_id = :tenant AND contract_id = :contract AND status = 'EMITIDA' " +
                    "AND period_start <= :day AND period_end >= :day ORDER BY id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("contract", line.contractId)
            .param("day", command.workDate)
            .query(UUID::class.java)
            .optional()
            .ifPresent { throw ApiException(BilErrorCode.BIL_BILL_EXISTS, mapOf("bill" to it.toString())) }
        val id = UuidV7.generate(clock.instant())
        jdbc
            .sql(
                "INSERT INTO billing_extra_service (id, tenant_id, contract_line_id, work_date, hours, reference, " +
                    "recorded_by, created_by, " +
                    "updated_by) VALUES (:id, :tenant, :line, :day, :hours, :reference, :user, :user, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("line", line.id)
            .param("day", command.workDate)
            .param("hours", command.hours)
            .param("reference", command.reference)
            .param("user", session.userId)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "billing_extra.record",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "contractLineId" to line.id.toString(),
                        "contract" to line.contractReference,
                        "post" to line.number,
                        "workDate" to command.workDate.toString(),
                        "hours" to command.hours,
                        "reference" to command.reference,
                    ),
            ),
        )
        return one(id)
    }

    @Transactional
    fun cancel(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): ExtraServiceResponse {
        val row = store.extras("e.id = :id", mapOf("id" to id), "FOR UPDATE OF e").firstOrNull() ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        if (row.status != ExtraStatus.PENDIENTE) throw ApiException(BilErrorCode.BIL_EXTRA_BILLED, mapOf("status" to row.status.name))
        jdbc
            .sql(
                "UPDATE billing_extra_service SET status = 'CANCELADO', cancel_reason = :reason, updated_at = :now, updated_by = :user, " +
                    "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
            ).param("reason", reason)
            .param("now", clock.instant().toSqlTimestamp())
            .param("user", session.userId)
            .param("tenant", TenantContext.require())
            .param("id", id)
            .param("version", expectedVersion)
            .update()
            .also { check(it == 1) { "the extra is locked" } }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "billing_extra.cancel",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to row.status.name),
                after = mapOf("status" to ExtraStatus.CANCELADO.name, "reason" to reason),
            ),
        )
        return one(id)
    }

    private fun one(id: UUID): ExtraServiceResponse = store.extraResponses(store.extras("e.id = :id", mapOf("id" to id), "")).single()

    private fun lineRefused(
        code: FieldErrorCode,
        reason: String?,
    ) = ApiException(
        GenericErrorCode.VALIDATION_FAILED,
        fieldErrors = listOf(FieldError(CONTRACT_LINE_ID, code, reason?.let { mapOf("reason" to it) } ?: emptyMap())),
    )

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val ENTITY = "billing_extra_service"
        const val CONTRACT_LINE_ID = "contractLineId"
        const val NOT_POST = "NOT_POST"
        const val NOT_IN_FORCE = "NOT_IN_FORCE"
    }
}
