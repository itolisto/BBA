package com.bbacore.payroll.prl.operator

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.partners.api.Employees
import com.bbacore.payroll.prl.MonthlyEntryService
import com.bbacore.payroll.prl.PayrollAdvanceCut
import com.bbacore.payroll.prl.PayrollRunService
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.payroll.prl.RunKind
import com.bbacore.payroll.prl.RunStatus
import com.bbacore.payroll.prl.control.EntryDimensionBalance
import com.bbacore.payroll.prl.hr.ControlRefusal
import com.bbacore.payroll.prl.hr.PersonnelAnnexStore
import com.bbacore.payroll.prl.hr.PersonnelControl
import com.bbacore.payroll.prl.hr.PersonnelControlGate
import com.bbacore.payroll.prl.hr.Refusal
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.security.CurrentSession
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/**
 * UC-PRL-092 and UC-PRL-093 (T-PRL-RUN RUN-5, read-only half; BR-PRL-062): the preparer generates the operator report of a draft run, one row per
 * revision holding only the stamp over the run's figures; the reader's view is rebuilt from the run itself, so it never drifts. Neither call
 * writes the run. The submission's gate, which names the report and sets its check, is built after RUN-4.
 */
@Service
internal class OperatorReportService(
    private val runs: PayrollRunService,
    private val store: OperatorStore,
    private val composition: OperatorComposition,
    private val monthlyEntries: MonthlyEntryService,
    private val advanceCut: PayrollAdvanceCut,
    private val control: PersonnelControl,
    private val annexes: PersonnelAnnexStore,
    private val employees: Employees,
    private val audit: AuditWriter,
    private val actors: ActorDirectory,
    private val mapper: JsonMapper,
) {
    /** A generated report and whether it is a new revision (`201`) or the caller's own unchecked one returned again (`200`). */
    internal class Generated(
        val report: OperatorReportResponse,
        val created: Boolean,
    )

    // ---- UC-PRL-092 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun generate(
        runId: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): Generated {
        val (run, period) = runs.lockRun(runId) // the period, then the run
        if (run.status != RunStatus.BORRADOR) throw runs.statusInvalid(run) // E3
        runs.versionCheck(run, expectedVersion) // E2
        if (run.kind != RunKind.ORDINARIA && run.kind != RunKind.ANTICIPO) throw runs.notFound() // E4
        requireRoster(run) // E5
        monthlyEntries.requireCurrent(run) // E6
        if (run.kind == RunKind.ANTICIPO) {
            // E7 (BR-PRL-054; V338 L35295): the load is confirmed by the one generating, and its seal is current.
            val lines = advanceCut.lines(run, period)
            if (run.loadConfirmedBy != session.userId || run.loadStamp != advanceCut.stamp(run, lines)) {
                throw ApiException(PrlErrorCode.PRL_ADVANCE_LOAD_UNCONFIRMED)
            }
        }
        if (OperatorCardService.hasCards(run)) requireCards(run) // E8
        val stamp = composition.reportStamp(run)
        val latest = store.latestReport(runId)
        if (latest != null && latest.generatedBy == session.userId && latest.checkedBy == null && latest.stamp == stamp) {
            return Generated(response(latest, run), created = false) // A1: the same report again, no row and no event
        }
        val revision = (latest?.revision ?: 0) + 1
        val row = store.insertReport(runId, revision, "${run.number}-OP$revision", stamp, session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_operator_report.generate",
                entityType = ENTITY,
                entityId = row.id,
                after = mapOf("runId" to runId.toString(), "number" to row.number, "revision" to revision, "stamp" to stamp),
            ),
        )
        return Generated(response(row, run), created = true)
    }

    /**
     * BR-PRL-076: the gate the submission applies (`PayrollRunService.requireRoster`, private there): the control is confirmed and the roster is the
     * one the run was computed on.
     */
    private fun requireRoster(run: PayrollRunService.Run) {
        control.requireConfirmed(run.periodId, run.frequency)
        if (run.rosterFingerprint != control.roster(run.periodId, run.frequency).fingerprint) {
            throw PersonnelControlGate.notConfirmed(Refusal(ControlRefusal.ROSTER_CHANGED, emptyList()))
        }
    }

    /** E8 (BR-PRL-062): every employee the run pays has a card whose stamp is the one computed now; the codes of the others, at most 100. */
    private fun requireCards(run: PayrollRunService.Run) {
        val saved = store.cards(run.id).associateBy { it.employeeId }
        val missing = composition.cardStamps(run).filter { (employee, stamp) -> saved[employee]?.stamp != stamp }.keys
        if (missing.isEmpty()) return
        val codes =
            store
                .files(missing)
                .values
                .map { it.code }
                .sorted()
                .take(MAX_LISTED)
        throw ApiException(PrlErrorCode.PRL_CARDS_UNSAVED, mapOf("employees" to codes))
    }

    // ---- UC-PRL-093 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun get(id: UUID): OperatorReportResponse {
        val row = store.report(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val run = checkNotNull(runs.read(row.runId, lock = false)) { "a report's run exists" }
        return response(row, run)
    }

    /** The report as a reader sees it: rebuilt from the run now (UC-PRL-093). */
    private fun response(
        row: ReportRow,
        run: PayrollRunService.Run,
    ): OperatorReportResponse {
        val draft = run.status == RunStatus.BORRADOR
        val cards = if (OperatorCardService.hasCards(run)) store.cards(run.id).associateBy { it.employeeId } else null
        val stamps = if (draft && cards != null) composition.cardStamps(run) else emptyMap()
        val people = actors.namesOf(listOfNotNull(row.generatedBy, row.checkedBy) + (cards?.values?.map { it.savedBy } ?: emptyList()))
        val staff = runs.staff(run.id)
        val employeesOut =
            staff.map { e ->
                val card = cards?.get(e.fileId)
                OperatorReportEmployee(
                    employeeId = e.fileId,
                    code = e.employeeCode,
                    name = e.name,
                    gross = e.gross,
                    deductions = e.deductions,
                    net = e.net,
                    card =
                        card?.let {
                            OperatorReportCard(
                                it.savedBy,
                                people[it.savedBy],
                                it.savedAt,
                                if (draft) it.stamp == stamps[e.fileId] else null,
                            )
                        },
                )
            }
        val frozen = annexes.latest(run.id)
        val dimensions = runs.dimensionReadout(run)
        return OperatorReportResponse(
            id = row.id,
            runId = run.id,
            runNumber = run.number,
            number = row.number,
            revision = row.revision,
            stamp = row.stamp,
            current = if (draft) row.stamp == composition.reportStamp(run) else null,
            generatedBy = OperatorReportActor(row.generatedBy, people[row.generatedBy]),
            generatedAt = row.generatedAt,
            checkedBy = row.checkedBy?.let { OperatorReportActor(it, people[it]) },
            checkedAt = row.checkedAt,
            run =
                OperatorReportRun(
                    kind = run.kind,
                    status = run.status,
                    periodId = run.periodId,
                    periodStart = run.periodStart,
                    periodEnd = run.periodEnd,
                    frequency = run.frequency,
                    employeeCount = run.employeeCount,
                    gross = run.gross,
                    deductions = run.deductions,
                    net = run.net,
                    employerCost = run.employerCost,
                    provisions = run.provisions,
                ),
            employees = employeesOut,
            excluded = if (draft) rosterExclusions(run) else annexExclusions(frozen?.annex),
            excludedSource = if (draft) ROSTER else ANNEX,
            annexFingerprint = frozen?.fingerprint,
            dimensionBalance = dimensions,
            dimensionBalanced = EntryDimensionBalance.balanced(dimensions),
        )
    }

    /** While the run is a draft: the files the roster leaves out now (BR-PRL-075), by code then id. */
    private fun rosterExclusions(run: PayrollRunService.Run): List<OperatorReportExcluded> {
        val out = composition.exclusions(run)
        val files = store.files(out.map { it.payrollEmployeeId })
        val names = employees.byIds(files.values.map { it.partnerId }).mapValues { it.value.name }
        return out
            .map {
                OperatorReportExcluded(
                    it.payrollEmployeeId,
                    it.employeeCode,
                    files[it.payrollEmployeeId]?.let { f ->
                        names[f.partnerId]
                    },
                    it.reason,
                )
            }.sortedWith(compareBy({ it.code }, { it.employeeId.toString() }))
    }

    /** Once the run has left its draft: the records of the frozen annex flagged `outOfPay` (UC-PRL-126), one per file. */
    private fun annexExclusions(annex: String?): List<OperatorReportExcluded> {
        if (annex == null) return emptyList()

        fun JsonNode.text(field: String): String? = get(field)?.takeUnless { it.isNull }?.asString()
        return mapper
            .readTree(annex)["records"]
            .filter { it.get("outOfPay")?.asBoolean() == true }
            .map {
                val names = listOfNotNull(it.text("givenNames"), it.text("surnames")).joinToString(" ")
                OperatorReportExcluded(
                    employeeId = UUID.fromString(checkNotNull(it.text("employeeId"))),
                    code = checkNotNull(it.text("code")),
                    name = names.ifBlank { it.text("name") },
                    reason = checkNotNull(it.text("outReason")),
                )
            }.distinctBy { it.employeeId }
            .sortedWith(compareBy({ it.code }, { it.employeeId.toString() }))
    }

    companion object {
        const val ENTITY = "payroll_operator_report"
        const val ROSTER = "ROSTER"
        const val ANNEX = "ANNEX"
        const val MAX_LISTED = 100
    }
}
