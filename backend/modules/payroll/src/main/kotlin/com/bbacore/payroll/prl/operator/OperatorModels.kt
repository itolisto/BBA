package com.bbacore.payroll.prl.operator

import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.RunKind
import com.bbacore.payroll.prl.RunStatus
import com.bbacore.payroll.prl.control.EntryDimensionRow
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-PRL-091: an employee's card as saved. */
internal data class OperatorCardResponse(
    val runId: UUID,
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
    val code: String,
    @field:Schema(description = "64 lowercase hexadecimal digits: the stamp of the employee's lines and monthly entry when it was saved")
    val stamp: String,
    val savedBy: UUID,
    val savedByName: String?,
    val savedAt: Instant,
    @field:Schema(description = "True while the stamp is the one computed now from the run's lines and inputs")
    val current: Boolean,
)

/** UC-PRL-093: who generated or checked a report. */
internal data class OperatorReportActor(
    val id: UUID,
    val name: String?,
)

/** UC-PRL-093: the run's header in the report, amounts in cents. */
internal data class OperatorReportRun(
    val kind: RunKind,
    val status: RunStatus,
    val periodId: UUID,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val frequency: PayFrequency,
    val employeeCount: Int,
    val gross: Long,
    val deductions: Long,
    val net: Long,
    val employerCost: Long,
    val provisions: Long,
)

/** UC-PRL-093: the card of an employee in the report. */
internal data class OperatorReportCard(
    val savedBy: UUID,
    val savedByName: String?,
    val savedAt: Instant,
    @field:Schema(
        description = "Null once the run has left its draft (its monthly entries are frozen and the figures are compared by the review)",
    )
    val current: Boolean?,
)

/** UC-PRL-093: an employee the run pays. */
internal data class OperatorReportEmployee(
    val employeeId: UUID,
    val code: String,
    val name: String?,
    val gross: Long,
    val deductions: Long,
    val net: Long,
    @field:Schema(description = "Null when the run has no cards (an `ANTICIPO`, a `Q1` run) or the employee has none saved yet")
    val card: OperatorReportCard?,
)

/** UC-PRL-093: a file the roster leaves out of the run (BR-PRL-075). */
internal data class OperatorReportExcluded(
    val employeeId: UUID,
    val code: String,
    val name: String?,
    @field:Schema(description = "`ALTA_POSTERIOR` or `SUSPENSION_VIGENTE`")
    val reason: String,
)

/** UC-PRL-092 and UC-PRL-093: an operator report, its figures rebuilt from the run. */
internal data class OperatorReportResponse(
    val id: UUID,
    val runId: UUID,
    val runNumber: String,
    @field:Schema(description = "`<run number>-OP<revision>`")
    val number: String,
    val revision: Int,
    val stamp: String,
    @field:Schema(description = "For a draft run: whether the stamp is the one computed now; null once the run has left its draft")
    val current: Boolean?,
    val generatedBy: OperatorReportActor,
    val generatedAt: Instant,
    val checkedBy: OperatorReportActor?,
    val checkedAt: Instant?,
    val run: OperatorReportRun,
    val employees: List<OperatorReportEmployee>,
    val excluded: List<OperatorReportExcluded>,
    @field:Schema(
        description = "`ROSTER` for a draft run (the roster now), `ANNEX` once it has left its draft (the frozen annex's records)",
    )
    val excludedSource: String,
    @field:Schema(description = "The fingerprint of the run's frozen personnel annex; null while it has none")
    val annexFingerprint: String?,
    @field:Schema(
        description =
            "UC-PRL-093 (V3-C11): the NOM and the PROV the run would post, netted per branch, cost centre, business line and " +
                "project: the run's own readout, which refuses nothing; empty for an `ANTICIPO` and a benefit run",
    )
    val dimensionBalance: List<EntryDimensionRow>,
    @field:Schema(description = "True when every row of `dimensionBalance` nets")
    val dimensionBalanced: Boolean,
)

/** UC-PRL-019, UC-PRL-091: an employee's card as the run's response shows it. */
internal data class RunEmployeeCard(
    val savedBy: UUID,
    val savedByName: String?,
    val savedAt: Instant,
    @field:Schema(description = "For a draft run: whether the saved stamp is the one computed now; null once the run has left its draft")
    val current: Boolean?,
)

/** UC-PRL-019, UC-PRL-092: the run's latest operator report as the run's response shows it. */
internal data class RunOperatorReport(
    val id: UUID,
    val number: String,
    val revision: Int,
    val generatedBy: UUID,
    val generatedByName: String?,
    val generatedAt: Instant,
    val checkedBy: UUID?,
    val checkedByName: String?,
    val checkedAt: Instant?,
    @field:Schema(description = "For a draft run: whether the report's stamp is the one computed now; null once the run has left its draft")
    val current: Boolean?,
)
