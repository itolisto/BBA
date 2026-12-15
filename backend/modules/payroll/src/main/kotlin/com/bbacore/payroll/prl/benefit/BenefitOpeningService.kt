package com.bbacore.payroll.prl.benefit

import com.bbacore.approval.api.RoundRole
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.segregationOfDuties
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** What a recording carries once its body is read (UC-PRL-061): the controller has checked the shape of each field. */
internal class BenefitOpeningInput(
    val benefit: BenefitKind,
    val cycleStart: LocalDate,
    val amount: Long,
    val days: Long?,
    val reference: String,
)

/** The filters of UC-PRL-073, already checked. */
internal class BenefitOpeningFilter(
    val statuses: List<String>,
    val employeeId: UUID?,
)

/**
 * UC-PRL-061..063, UC-PRL-073 (BR-PRL-048): the opening balances of the benefit accounts. Recorded by one holder of `payroll.employee`,
 * approved or rejected by another holder of `payroll_change.approve` (payroll's own check, proved again by the database; no approval
 * round), one live opening per file, benefit and cycle. An opening posts nothing and, once approved, never changes. Locks: the file
 * (`FOR NO KEY UPDATE`, so two openings of one file wait for each other and the unique index only backs the check), then the insert; a
 * decision locks the opening alone.
 */
@Service
internal class BenefitOpeningService(
    private val jdbc: JdbcClient,
    private val accounts: BenefitAccountService,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Locked(
        val id: UUID,
        val benefit: BenefitKind,
        val cycleStart: LocalDate,
        val amount: Long,
        val days: Long?,
        val status: OpeningStatus,
        val recordedBy: UUID,
        val version: Long,
    )

    // ---- UC-PRL-061 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun record(
        fileId: UUID,
        input: BenefitOpeningInput,
        session: CurrentSession,
    ): BenefitOpeningResponse {
        val file = accounts.file(fileId, " FOR NO KEY UPDATE") ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E2
        val errors = cycleErrors(file, input) // E3
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        liveOf(fileId, input.benefit, input.cycleStart)?.let {
            throw ApiException(PrlErrorCode.PRL_OPENING_EXISTS, mapOf("opening" to it.toString())) // E4
        }
        val id = UuidV7.generate(clock.instant())
        val now = clock.instant().toSqlTimestamp()
        try {
            jdbc
                .sql(
                    "INSERT INTO payroll_benefit_opening (id, tenant_id, payroll_employee_id, benefit, cycle_start, amount, days, " +
                        "reference, status, recorded_by, created_at, created_by, updated_at, updated_by) VALUES " +
                        "(:id, :tenant, :file, :benefit, :cycle, :amount, :days, :reference, 'PENDIENTE', :user, :now, :user, :now, :user)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("file", fileId)
                .param("benefit", input.benefit.name)
                .param("cycle", input.cycleStart)
                .param("amount", input.amount)
                .param("days", input.days)
                .param("reference", input.reference)
                .param("user", session.userId)
                .param("now", now)
                .update()
        } catch (raced: DuplicateKeyException) {
            throw ApiException(PrlErrorCode.PRL_OPENING_EXISTS)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_benefit_opening.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "employeeCode" to file.code,
                        "benefit" to input.benefit.name,
                        "cycleStart" to input.cycleStart.toString(),
                        "amount" to input.amount,
                        "days" to input.days,
                    ),
            ),
        )
        return checkNotNull(read(id))
    }

    /** E3: what the file's hire date adds to the shape the controller read (BR-PRL-048). */
    private fun cycleErrors(
        file: BenefitFile,
        input: BenefitOpeningInput,
    ): List<FieldError> {
        val errors = mutableListOf<FieldError>()
        val start = input.cycleStart
        val problem =
            when (input.benefit) {
                BenefitKind.AGUINALDO -> fixedStart(start, DECEMBER, file)
                BenefitKind.BONO14 -> fixedStart(start, JULY, file)
                BenefitKind.VACACION -> if (start.isBefore(file.hireDate)) FieldErrorCode.OUT_OF_RANGE else null
                BenefitKind.INDEMNIZACION -> if (start != file.hireDate) FieldErrorCode.NOT_ALLOWED_VALUE else null
            }
        if (problem != null) errors += FieldError(CYCLE_START, problem)
        if (input.benefit == BenefitKind.VACACION && input.days == null) errors += FieldError(DAYS, FieldErrorCode.REQUIRED)
        if (input.benefit != BenefitKind.VACACION && input.days != null) errors += FieldError(DAYS, FieldErrorCode.NOT_ALLOWED_VALUE)
        return errors
    }

    /** The aguinaldo's and Bono 14's cycles start on the 1st of a fixed month and end on or after the hire. */
    private fun fixedStart(
        start: LocalDate,
        month: Int,
        file: BenefitFile,
    ): FieldErrorCode? =
        when {
            start.monthValue != month || start.dayOfMonth != 1 -> FieldErrorCode.NOT_ALLOWED_VALUE
            start.plusYears(1).minusDays(1).isBefore(file.hireDate) -> FieldErrorCode.OUT_OF_RANGE
            else -> null
        }

    private fun liveOf(
        fileId: UUID,
        benefit: BenefitKind,
        cycleStart: LocalDate,
    ): UUID? =
        jdbc
            .sql(
                "SELECT id FROM payroll_benefit_opening WHERE tenant_id = :tenant AND payroll_employee_id = :file AND benefit = :benefit " +
                    "AND cycle_start = :cycle AND status IN ('PENDIENTE', 'APROBADO') ORDER BY id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("benefit", benefit.name)
            .param("cycle", cycleStart)
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    // ---- UC-PRL-062, UC-PRL-063 ---------------------------------------------------------------------------------------------

    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): BenefitOpeningResponse {
        val opening = lockPending(id, expectedVersion)
        if (opening.recordedBy == session.userId) throw segregationOfDuties(StepKind.APPROVE, RoundRole.SUBMITTER) // E4
        resolve(opening, "APROBADO", null, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_benefit_opening.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to OpeningStatus.PENDIENTE.name),
                after = auditAfter(opening, OpeningStatus.APROBADO, null),
            ),
        )
        return checkNotNull(read(id))
    }

    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): BenefitOpeningResponse {
        val opening = lockPending(id, expectedVersion)
        if (opening.recordedBy == session.userId) throw segregationOfDuties(StepKind.REJECT, RoundRole.SUBMITTER) // E4
        resolve(opening, "RECHAZADO", reason, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_benefit_opening.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to OpeningStatus.PENDIENTE.name),
                after = auditAfter(opening, OpeningStatus.RECHAZADO, reason),
            ),
        )
        return checkNotNull(read(id))
    }

    private fun auditAfter(
        opening: Locked,
        status: OpeningStatus,
        reason: String?,
    ): Map<String, Any?> =
        mapOf(
            "status" to status.name,
            "benefit" to opening.benefit.name,
            "cycleStart" to opening.cycleStart.toString(),
            "amount" to opening.amount,
            "days" to opening.days,
            "reason" to reason,
        )

    /** E2, E3: the opening locked, at the version the client read and still `PENDIENTE`. */
    private fun lockPending(
        id: UUID,
        expectedVersion: Long,
    ): Locked {
        val opening = lock(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (opening.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to opening.version))
        }
        if (opening.status != OpeningStatus.PENDIENTE) {
            throw ApiException(PrlErrorCode.PRL_BENEFIT_STATUS_INVALID, mapOf("status" to opening.status.name))
        }
        return opening
    }

    private fun resolve(
        opening: Locked,
        status: String,
        reason: String?,
        session: CurrentSession,
    ) {
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_benefit_opening SET status = :status, resolved_by = :user, resolved_at = :now, " +
                        "reject_reason = :reason, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("status", status)
                .param("user", session.userId)
                .param("now", now)
                .param("reason", reason)
                .param("tenant", TenantContext.require())
                .param("id", opening.id)
                .param("version", opening.version)
                .update()
        check(updated == 1) { "the opening was locked, so the conditional update must find it" }
    }

    private fun lock(id: UUID): Locked? =
        jdbc
            .sql(
                "SELECT id, benefit, cycle_start, amount, days, status, recorded_by, version FROM payroll_benefit_opening " +
                    "WHERE tenant_id = :tenant AND id = :id FOR UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                Locked(
                    id = rs.getObject("id", UUID::class.java),
                    benefit = BenefitKind.valueOf(rs.getString("benefit")),
                    cycleStart = rs.getObject("cycle_start", LocalDate::class.java),
                    amount = rs.getLong("amount"),
                    days = rs.getLong("days").takeUnless { rs.wasNull() },
                    status = OpeningStatus.valueOf(rs.getString("status")),
                    recordedBy = rs.getObject("recorded_by", UUID::class.java),
                    version = rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    // ---- UC-PRL-073 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: BenefitOpeningFilter,
    ): BenefitOpeningListResponse {
        val conditions = mutableListOf("o.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += "o.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *filter.statuses.toTypedArray())
        }
        filter.employeeId?.let {
            conditions += "o.payroll_employee_id = :employee"
            params["employee"] = it
        }
        val order = (request.sort.map { orderOf(it) } + "o.id").joinToString()
        val rows =
            jdbc
                .sql("$OPENING_SELECT WHERE ${conditions.joinToString(" AND ")} ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> openingOf(rs) }
                .list()
        return BenefitOpeningListResponse(
            rows.take(request.size),
            PageInfo(size = request.size, hasNext = rows.size > request.size),
        )
    }

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "createdAt" -> "o.created_at"
                "amount" -> "o.amount"
                "employeeCode" -> "f.employee_code"
                else -> error("whitelisted by the list's spec")
            }
        return if (key.descending) "$column DESC" else column
    }

    // ---- reads --------------------------------------------------------------------------------------------------------------

    private fun read(id: UUID): BenefitOpeningResponse? =
        jdbc
            .sql("$OPENING_SELECT WHERE o.tenant_id = :tenant AND o.id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> openingOf(rs) }
            .optional()
            .orElse(null)

    companion object {
        const val ENTITY = "payroll_benefit_opening"
        private const val DAYS = "days"
        private const val CYCLE_START = "cycleStart"
        private const val DECEMBER = 12
        private const val JULY = 7
    }
}
