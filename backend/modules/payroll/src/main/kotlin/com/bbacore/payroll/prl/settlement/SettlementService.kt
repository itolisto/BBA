package com.bbacore.payroll.prl.settlement

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.partners.api.Employees
import com.bbacore.payroll.prl.LabourFileService
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-PRL-036's input once the body is read and its shape checked: the typed figures and the draft's wording. */
internal class SettlementInput(
    val cause: SettlementCause,
    val basis: String,
    val figures: SettlementFigures,
)

/**
 * UC-PRL-036..038 (V338 HR-5 stage 1, BR-PRL-082): the finiquito drafts. One row per labour file; the typed figures are stored, the
 * computation never is (it is run at each save, to refuse what cannot be computed, and at each read). Nothing here posts, pays, or
 * writes another table. The severance already paid is read from the file's `PAGADA` `INDEMNIZACION` applications (BR-PRL-050).
 */
@Service
internal class SettlementService(
    private val jdbc: JdbcClient,
    private val files: LabourFileService,
    private val employees: Employees,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** A stored draft with the file's own columns it is read with. */
    private class Draft(
        val id: UUID,
        val fileId: UUID,
        val partnerId: UUID,
        val code: String,
        val fileStatus: String,
        val hireDate: LocalDate,
        val lastDay: LocalDate,
        val cause: SettlementCause,
        val basis: String,
        val figures: SettlementFigures,
        val savedBy: UUID,
        val savedAt: Instant,
        val version: Long,
    )

    // ---- UC-PRL-036 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun save(
        fileId: UUID,
        expectedVersion: Long?,
        input: SettlementInput,
        session: CurrentSession,
    ): SettlementDraftResponse {
        // E3: the file of the company, locked (two first saves at once take it in turn).
        val file = files.lockedRow(fileId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val hire = file.hireDate
        if (input.figures.lastDay.isBefore(hire)) { // E2
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(LAST_DAY, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to hire.toString()))),
            )
        }
        val existing = draftOf(fileId, lock = true)
        val current = existing?.version ?: 0 // E4
        // A draft exists: the header is required (428); the first save, with no draft, goes without it.
        if (existing != null && expectedVersion == null) throw ApiException(GenericErrorCode.VERSION_REQUIRED)
        if ((existing == null && expectedVersion != null) || (existing != null && expectedVersion != existing.version)) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))
        }
        val cash = cashPaid(fileId)
        when (val outcome = SettlementComputation.compute(hire, input.figures, cash)) { // E5
            is SettlementOutcome.Refused ->
                throw ApiException(
                    PrlErrorCode.PRL_SETTLEMENT_INVALID,
                    listOfNotNull("reason" to outcome.reason.name, outcome.concept?.let { "concept" to it.name }).toMap(),
                )
            is SettlementOutcome.Computed -> {
                val now = clock.instant().toSqlTimestamp()
                val id = existing?.id ?: UuidV7.generate(clock.instant())
                if (existing == null) {
                    insert(id, fileId, input, session, now)
                } else {
                    update(existing, input, session, now)
                }
                audit.write(
                    AuditEvent(
                        actor = AuditActor.User(session.userId),
                        action = "payroll_settlement_draft.save",
                        entityType = ENTITY,
                        entityId = id,
                        before = existing?.let { auditOf(it.code, it.lastDay, it.cause, it.figures, null) },
                        after = auditOf(file.code, input.figures.lastDay, input.cause, input.figures, outcome.result.total),
                    ),
                )
            }
        }
        return read(checkNotNull(draftOf(fileId, lock = false)))
    }

    private fun insert(
        id: UUID,
        fileId: UUID,
        input: SettlementInput,
        session: CurrentSession,
        now: java.time.OffsetDateTime,
    ) {
        try {
            bind(
                jdbc
                    .sql(
                        "INSERT INTO payroll_settlement_draft (id, tenant_id, payroll_employee_id, last_day, cause, severance_decision, " +
                            "basis, " +
                            "aguinaldo_base, aguinaldo_paid, bono14_base, bono14_paid, vacation_carry_days, vacation_annual_days, " +
                            "vacation_used_days, vacation_base, severance_base, average_months, aguinaldo_in_average, bono14_in_average, " +
                            "severance_paid_outside, saved_by, saved_at, created_at, created_by, updated_at, updated_by) VALUES " +
                            "(:id, :tenant, :file, :lastDay, :cause, :decision, :basis, :aguBase, :aguPaid, :bonBase, :bonPaid, :carry, " +
                            ":annual, :used, :vacBase, :sevBase, :months, :aguAvg, :bonAvg, :outside, :user, :now, :now, :user, :now, :user)",
                    ).param("id", id)
                    .param("file", fileId),
                input,
                session,
                now,
            ).update()
        } catch (duplicate: DuplicateKeyException) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to 1L)).also { it.addSuppressed(duplicate) }
        }
    }

    private fun update(
        existing: Draft,
        input: SettlementInput,
        session: CurrentSession,
        now: java.time.OffsetDateTime,
    ) {
        val rows =
            bind(
                jdbc
                    .sql(
                        "UPDATE payroll_settlement_draft SET last_day = :lastDay, cause = :cause, severance_decision = :decision, " +
                            "basis = :basis, aguinaldo_base = :aguBase, aguinaldo_paid = :aguPaid, bono14_base = :bonBase, " +
                            "bono14_paid = :bonPaid, vacation_carry_days = :carry, vacation_annual_days = :annual, " +
                            "vacation_used_days = :used, vacation_base = :vacBase, severance_base = :sevBase, average_months = :months, " +
                            "aguinaldo_in_average = :aguAvg, bono14_in_average = :bonAvg, severance_paid_outside = :outside, " +
                            "saved_by = :user, saved_at = :now, updated_at = :now, updated_by = :user, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).param("id", existing.id)
                    .param("version", existing.version),
                input,
                session,
                now,
            ).update()
        if (rows != 1) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to existing.version))
    }

    private fun bind(
        statement: JdbcClient.StatementSpec,
        input: SettlementInput,
        session: CurrentSession,
        now: java.time.OffsetDateTime,
    ): JdbcClient.StatementSpec {
        val f = input.figures
        return statement
            .param("tenant", TenantContext.require())
            .param("lastDay", f.lastDay)
            .param("cause", input.cause.name)
            .param("decision", f.decision.name)
            .param("basis", input.basis)
            .param("aguBase", f.aguinaldoBase)
            .param("aguPaid", f.aguinaldoPaid)
            .param("bonBase", f.bono14Base)
            .param("bonPaid", f.bono14Paid)
            .param("carry", f.vacationCarryDays)
            .param("annual", f.vacationAnnualDays)
            .param("used", f.vacationUsedDays)
            .param("vacBase", f.vacationBase)
            .param("sevBase", f.severanceBase)
            .param("months", f.averageMonths)
            .param("aguAvg", f.aguinaldoInAverage)
            .param("bonAvg", f.bono14InAverage)
            .param("outside", f.severancePaidOutside)
            .param("user", session.userId)
            .param("now", now)
    }

    // ---- UC-PRL-037 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun get(fileId: UUID): SettlementDraftResponse =
        read(draftOf(fileId, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND))

    // ---- UC-PRL-038 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: Filter,
    ): SettlementListResponse {
        val conditions = mutableListOf("d.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.decisions.isNotEmpty()) {
            conditions += "d.severance_decision = ANY(:decisions)"
            params["decisions"] = SqlArrayValue("text", *filter.decisions.toTypedArray())
        }
        if (filter.fileStatuses.isNotEmpty()) {
            conditions += "f.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *filter.fileStatuses.toTypedArray())
        }
        val where = conditions.joinToString(" AND ")
        val order = (request.sort.map { orderOf(it) } + "d.id").joinToString()
        val total =
            jdbc
                .sql("$COUNT WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val fetched =
            jdbc
                .sql("$SELECT WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> draftOf(rs) }
                .list()
        val page = fetched.take(request.size)
        // One grouped read for the whole page's paid severance, one for the names.
        val cash = cashPaidByFile(page.map { it.fileId })
        val names = employees.byIds(page.map { it.partnerId }).mapValues { it.value.name }
        val items =
            page.map { draft ->
                val outcome = SettlementComputation.compute(draft.hireDate, draft.figures, cash[draft.fileId] ?: 0)
                val result = (outcome as? SettlementOutcome.Computed)?.result
                SettlementSummaryResponse(
                    id = draft.id,
                    employeeId = draft.fileId,
                    employeeCode = draft.code,
                    employeeName = names[draft.partnerId],
                    fileStatus = draft.fileStatus,
                    lastDay = draft.lastDay,
                    cause = draft.cause,
                    severanceDecision = draft.figures.decision,
                    savedAt = draft.savedAt,
                    total = result?.total,
                    subtotal = result?.subtotal,
                    needsReview = result?.needsReview,
                    version = draft.version,
                )
            }
        return SettlementListResponse(items, PageInfo(size = request.size, hasNext = fetched.size > request.size, total = total))
    }

    class Filter(
        val decisions: List<String>,
        val fileStatuses: List<String>,
    )

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "savedAt" -> "d.saved_at"
                "employeeCode" -> "f.employee_code"
                "lastDay" -> "d.last_day"
                else -> error("whitelisted by the list's spec")
            }
        return if (key.descending) "$column DESC" else column
    }

    // ---- reads --------------------------------------------------------------------------------------------------------------

    /** The draft's answer: its figures, and the computation run now (null with its reason when it no longer computes). */
    private fun read(draft: Draft): SettlementDraftResponse {
        val outcome = SettlementComputation.compute(draft.hireDate, draft.figures, cashPaid(draft.fileId))
        val f = draft.figures
        return SettlementDraftResponse(
            id = draft.id,
            employeeId = draft.fileId,
            employeeCode = draft.code,
            employeeName = employees.find(draft.partnerId)?.name,
            fileStatus = draft.fileStatus,
            hireDate = draft.hireDate,
            lastDay = draft.lastDay,
            cause = draft.cause,
            severanceDecision = f.decision,
            basis = draft.basis,
            aguinaldoBase = f.aguinaldoBase,
            aguinaldoPaid = f.aguinaldoPaid,
            bono14Base = f.bono14Base,
            bono14Paid = f.bono14Paid,
            vacationCarryDays = f.vacationCarryDays,
            vacationAnnualDays = f.vacationAnnualDays,
            vacationUsedDays = f.vacationUsedDays,
            vacationBase = f.vacationBase,
            severanceBase = f.severanceBase,
            averageMonths = f.averageMonths,
            aguinaldoInAverage = f.aguinaldoInAverage,
            bono14InAverage = f.bono14InAverage,
            severancePaidOutside = f.severancePaidOutside,
            savedBy = draft.savedBy,
            savedAt = draft.savedAt,
            version = draft.version,
            computation = (outcome as? SettlementOutcome.Computed)?.result?.let(::computationOf),
            computationError = (outcome as? SettlementOutcome.Refused)?.let { SettlementComputationError(it.reason, it.concept) },
        )
    }

    private fun computationOf(result: SettlementResult) =
        SettlementComputationResponse(
            lines =
                result.lines.map {
                    SettlementLineResponse(
                        it.concept,
                        it.base,
                        it.periodStart,
                        it.periodEnd,
                        it.days,
                        it.cycleDays,
                        it.years,
                        it.quantity,
                        it.earned,
                        it.paid,
                        it.pending,
                    )
                },
            severanceCashPaid = result.severanceCashPaid,
            severancePaidOutside = result.severancePaidOutside,
            total = result.total,
            subtotal = result.subtotal,
            needsReview = result.needsReview,
        )

    private fun draftOf(
        fileId: UUID,
        lock: Boolean,
    ): Draft? =
        jdbc
            .sql("$SELECT WHERE d.tenant_id = :tenant AND d.payroll_employee_id = :file" + if (lock) " FOR UPDATE OF d" else "")
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .query { rs, _ -> draftOf(rs) }
            .optional()
            .orElse(null)

    private fun draftOf(rs: ResultSet): Draft {
        val figures =
            SettlementFigures(
                lastDay = rs.getObject("last_day", LocalDate::class.java),
                decision = SeveranceDecision.valueOf(rs.getString("severance_decision")),
                aguinaldoBase = rs.getLong("aguinaldo_base"),
                aguinaldoPaid = rs.getLong("aguinaldo_paid"),
                bono14Base = rs.getLong("bono14_base"),
                bono14Paid = rs.getLong("bono14_paid"),
                vacationCarryDays = rs.getLong("vacation_carry_days"),
                vacationAnnualDays = rs.getLong("vacation_annual_days"),
                vacationUsedDays = rs.getLong("vacation_used_days"),
                vacationBase = rs.getLong("vacation_base"),
                severanceBase = rs.getLong("severance_base"),
                averageMonths = rs.getInt("average_months"),
                aguinaldoInAverage = rs.getLong("aguinaldo_in_average"),
                bono14InAverage = rs.getLong("bono14_in_average"),
                severancePaidOutside = rs.getLong("severance_paid_outside"),
            )
        return Draft(
            id = rs.getObject("id", UUID::class.java),
            fileId = rs.getObject("payroll_employee_id", UUID::class.java),
            partnerId = rs.getObject("employee_id", UUID::class.java),
            code = rs.getString("employee_code"),
            fileStatus = rs.getString("file_status"),
            hireDate = rs.getObject("hire_date", LocalDate::class.java),
            lastDay = figures.lastDay,
            cause = SettlementCause.valueOf(rs.getString("cause")),
            basis = rs.getString("basis"),
            figures = figures,
            savedBy = rs.getObject("saved_by", UUID::class.java),
            savedAt = rs.instant("saved_at"),
            version = rs.getLong("version"),
        )
    }

    /** The cash already paid as severance: every `PAGADA` `INDEMNIZACION` application of the file (BR-PRL-050), cents. */
    private fun cashPaid(fileId: UUID): Long = cashPaidByFile(listOf(fileId))[fileId] ?: 0

    private fun cashPaidByFile(fileIds: List<UUID>): Map<UUID, Long> {
        if (fileIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT payroll_employee_id, sum(amount) AS paid FROM payroll_benefit_application " +
                    "WHERE tenant_id = :tenant AND payroll_employee_id = ANY(:files) AND benefit = 'INDEMNIZACION' AND status = 'PAGADA' " +
                    "GROUP BY payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("files", SqlArrayValue("uuid", *fileIds.toTypedArray()))
            .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("paid") }
            .list()
            .toMap()
    }

    /** The audit's figures: amounts and the decision, no free text (the basis stays out) and no personal data. */
    private fun auditOf(
        code: String,
        lastDay: LocalDate,
        cause: SettlementCause,
        f: SettlementFigures,
        total: Long?,
    ): Map<String, Any?> =
        mapOf(
            "employeeCode" to code,
            "lastDay" to lastDay.toString(),
            "cause" to cause.name,
            "severanceDecision" to f.decision.name,
            "aguinaldoBase" to f.aguinaldoBase,
            "aguinaldoPaid" to f.aguinaldoPaid,
            "bono14Base" to f.bono14Base,
            "bono14Paid" to f.bono14Paid,
            "vacationCarryDays" to f.vacationCarryDays,
            "vacationAnnualDays" to f.vacationAnnualDays,
            "vacationUsedDays" to f.vacationUsedDays,
            "vacationBase" to f.vacationBase,
            "severanceBase" to f.severanceBase,
            "averageMonths" to f.averageMonths,
            "aguinaldoInAverage" to f.aguinaldoInAverage,
            "bono14InAverage" to f.bono14InAverage,
            "severancePaidOutside" to f.severancePaidOutside,
        ) + (total?.let { mapOf("total" to it) } ?: emptyMap())

    private companion object {
        const val ENTITY = "payroll_settlement_draft"
        const val LAST_DAY = "lastDay"
        const val FROM =
            "FROM payroll_settlement_draft d JOIN payroll_employee f ON f.tenant_id = d.tenant_id AND f.id = d.payroll_employee_id"
        const val COUNT = "SELECT count(*) $FROM"
        const val SELECT =
            "SELECT d.id, d.payroll_employee_id, f.employee_id, f.employee_code, f.status AS file_status, f.hire_date, d.last_day, " +
                "d.cause, " +
                "d.severance_decision, d.basis, d.aguinaldo_base, d.aguinaldo_paid, d.bono14_base, d.bono14_paid, d.vacation_carry_days, " +
                "d.vacation_annual_days, d.vacation_used_days, d.vacation_base, d.severance_base, d.average_months, " +
                "d.aguinaldo_in_average, d.bono14_in_average, d.severance_paid_outside, d.saved_by, d.saved_at, d.version $FROM"
    }
}
