package com.bbacore.association.aso

import com.bbacore.audit.api.NamedPerson
import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-ASO-087, UC-ASO-085: one row of the association's log (BR-ASO-032); `detail` holds codes, numbers and dates, never text for a person. */
internal data class LogRowResponse(
    val id: UUID,
    val at: Instant,
    @field:Schema(description = "The user who did it; null for a row no user made. Kept for the screens that compare it; `actor` names it")
    val actorId: UUID?,
    @field:Schema(description = "The user who did it, named (BR-AUD-005); null for a row no user made")
    val actor: NamedPerson?,
    @field:Schema(description = "The seat the actor acted as, when the event is a seat's")
    val seat: String?,
    @field:Schema(description = "`association_loan.reject`, ...")
    val event: String,
    @field:Schema(description = "`ASSOCIATION_LOAN`, `ASSOCIATION_LOT`, `ASSOCIATION_MEMBER`, ...")
    val subjectType: String,
    val subjectId: UUID?,
    @field:Schema(
        description =
            "The subject's number or code when it has one (`SC-...`, `ASO-...`, `RH-...`, `AH-...`); null otherwise (BR-AUD-005)",
    )
    val subjectNumber: String?,
    @field:Schema(description = "A difference, a rejection, an exception, a limit or a rate change (BR-ASO-032)")
    val flagged: Boolean,
    val detail: Map<String, Any?>,
)

/** UC-ASO-087: no total (the log only grows; `hasNext` is enough). */
internal data class LogListResponse(
    val items: List<LogRowResponse>,
    val page: PageInfo,
)

internal class LogFilter(
    val subjectType: String?,
    val subjectId: UUID?,
    val flagged: Boolean?,
)

internal data class BoardPendingApprovals(
    @field:Schema(description = "Loans `EN_APROBACION`")
    val credits: Long,
    @field:Schema(description = "Loans `EN_LIBERACION`")
    val releases: Long,
    @field:Schema(description = "Exceptions `PENDIENTE`")
    val exceptions: Long,
    @field:Schema(description = "Open lots with a cancellation waiting for its decision")
    val lotCancellations: Long,
    val total: Long,
)

internal data class BoardTiles(
    @field:Schema(description = "Loans `EN_APROBACION`, `APROBADO`, `EN_LIBERACION` and `AUTORIZADO`")
    val requests: Long,
    val pendingApprovals: BoardPendingApprovals,
    @field:Schema(description = "Cents: the sum of the balances of the `VIGENTE` loans")
    val outstandingCapital: Long,
    @field:Schema(description = "The flagged rows of the last 30 days, all of them (the list below may be cut)")
    val alerts: Long,
)

internal data class BoardSignature(
    @field:Schema(allowableValues = ["PRESIDENCIA", "VICEPRESIDENCIA", "TESORERIA"])
    val seat: String,
    val signerId: UUID,
    val signedAt: Instant,
)

internal data class BoardLoan(
    val id: UUID,
    @field:Schema(description = "`SC-YYYY-NNNNNN`")
    val folio: String,
    @field:Schema(description = "`PR-YYYY-NNNNNN`, once the release is authorised")
    val loanNumber: String?,
    @field:Schema(description = "The member the credit is for, to open their file")
    val memberId: UUID,
    val memberNumber: String,
    val memberName: String,
    val product: String,
    val amount: Long,
    val status: String,
    @field:Schema(
        allowableValues = ["GERENCIA", "JUNTA"],
        description = "The route stored at the approval, else the one the limit in force gives while the credit is open; null otherwise",
    )
    val route: String?,
    val approvedAt: Instant?,
    @field:Schema(description = "The release's signatures in the order they were given")
    val signatures: List<BoardSignature>,
)

/** UC-ASO-085: the data of the Board report; the browser prints it (ADR-0024). */
internal data class BoardReportResponse(
    @field:Schema(description = "The company's name as the books hold it")
    val association: String,
    val generatedOn: LocalDate,
    val tiles: BoardTiles,
    @field:Schema(description = "Flagged rows of the last 30 days, newest first, at most 200: shown before the loans")
    val alerts: List<LogRowResponse>,
    val alertsTruncated: Boolean,
    @field:Schema(description = "Every requested loan (not a quote or a dropped one), newest folio first")
    val loans: List<BoardLoan>,
    @field:Schema(description = "The newest rows, at most 2 000; UC-ASO-087 pages the whole")
    val log: List<LogRowResponse>,
    val logTruncated: Boolean,
)

/** One member's row of a month's lot with what HR deducted. */
internal data class SummaryRow(
    val loanId: UUID,
    val loanNumber: String,
    val memberCode: String,
    val memberName: String,
    @field:Schema(description = "Cents: what the lot asked, as it froze")
    val expected: Long,
    @field:Schema(description = "Cents: what HR took; null while no return says")
    val deducted: Long?,
    @field:Schema(description = "`deducted - expected`, cents; null with `deducted`")
    val difference: Long?,
    @field:Schema(description = "The reason given for a deduction other than what was asked")
    val reason: String?,
    val exceptionId: UUID?,
)

internal data class SummaryLot(
    val id: UUID,
    @field:Schema(description = "`RH-YYYY-NNNNNN`")
    val number: String,
    @field:Schema(allowableValues = ["EMITIDO", "ENVIADO", "APLICADO"])
    val status: String,
    @field:Schema(
        allowableValues = ["APPLIED", "RETURN", "NONE"],
        description = "Where `deducted` comes from: the applied payments, the lot's last return (not applied yet), or nothing yet",
    )
    val source: String,
    val sentReference: String?,
    val appliedAt: Instant?,
    val expectedTotal: Long,
    @field:Schema(description = "Cents: the sum of the deductions; null with `source` `NONE`")
    val deductedTotal: Long?,
    @field:Schema(description = "Ordered by the member's employer code, then the loan's number, then the loan's id")
    val rows: List<SummaryRow>,
)

internal data class SummaryTotals(
    val expected: Long,
    @field:Schema(description = "Cents: what the applied lots took")
    val deducted: Long,
    @field:Schema(description = "`deducted - expected` of the applied lots")
    val difference: Long,
    @field:Schema(description = "Rows of applied lots whose deduction is not what was asked")
    val rowsWithDifference: Int,
)

/** UC-ASO-086. */
internal data class DeductionSummaryResponse(
    @field:Schema(description = "`YYYY-MM`")
    val month: String,
    @field:Schema(description = "The month's lots but the cancelled ones, by number")
    val lots: List<SummaryLot>,
    val totals: SummaryTotals,
)
