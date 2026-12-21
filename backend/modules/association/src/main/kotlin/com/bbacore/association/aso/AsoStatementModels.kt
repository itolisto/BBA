package com.bbacore.association.aso

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.util.UUID

/** UC-ASO-083: the member as the statement shows them, and no more (BR-ASO-030: no bank account, phone, e-mail or address). */
internal data class StatementMember(
    val id: UUID,
    @field:Schema(description = "`ASO-YYYY-NNNNNN`")
    val number: String,
    val employerCode: String,
    val name: String,
    val position: String?,
    val area: String?,
    @field:Schema(description = "As the member is now")
    val status: String,
    val affiliatedOn: LocalDate?,
    val leftOn: LocalDate?,
)

/** One live savings record on or before the date, with the member's balances after it (cents; a withdrawal is negative). */
internal data class StatementSavingRow(
    @field:Schema(description = "`AH-YYYY-NNNNNN`")
    val number: String,
    @field:Schema(allowableValues = ["PLANILLA", "DEPOSITO", "RETIRO"])
    val kind: String,
    val date: LocalDate,
    val reference: String,
    val ordinary: Long,
    val extraordinary: Long,
    val employer: Long,
    val balance: SavingBalances,
)

/** The live records of a kind on or before the date, summed. */
internal data class StatementKindTotals(
    @field:Schema(allowableValues = ["PLANILLA", "DEPOSITO", "RETIRO"])
    val kind: String,
    val records: Int,
    val ordinary: Long,
    val extraordinary: Long,
    val employer: Long,
)

internal data class StatementSavings(
    @field:Schema(description = "The balances at the date")
    val balances: SavingBalances,
    @field:Schema(description = "One row per kind that has a record, in the order `PLANILLA`, `DEPOSITO`, `RETIRO`")
    val byKind: List<StatementKindTotals>,
    @field:Schema(description = "Oldest first: by date, then by time recorded, then id")
    val items: List<StatementSavingRow>,
)

/** A live payment on or before the date. */
internal data class StatementPayment(
    @field:Schema(description = "`CB-YYYY-NNNNNN`")
    val number: String,
    @field:Schema(allowableValues = ["CUOTA", "RECUPERACION", "ABONO_CAPITAL", "LOTE"])
    val kind: String,
    val paidOn: LocalDate,
    val reference: String,
    val instalment: Int?,
    val amount: Long,
    val interest: Long,
    val capital: Long,
    @field:Schema(description = "The loan's balance after the payment, as the payment stored it")
    val balanceAfter: Long,
)

internal data class StatementDisbursement(
    @field:Schema(description = "`DS-YYYY-NNNNNN`")
    val number: String,
    val date: LocalDate,
    val amount: Long,
    @field:Schema(allowableValues = ["CHEQUE", "ACH", "ELECTRONICO"])
    val method: String,
)

/** One loan of the statement: its terms, payments and what is still to come, all as at the date. */
internal data class StatementLoan(
    val id: UUID,
    @field:Schema(description = "`PR-YYYY-NNNNNN`")
    val loanNumber: String,
    val contractNumber: String?,
    val product: String,
    val method: String,
    val amount: Long,
    val rateBps: Int,
    val termMonths: Int?,
    @field:Schema(description = "The plan's first date: the disbursement date the quote froze")
    val plannedOn: LocalDate,
    val maturityOn: LocalDate?,
    @field:Schema(
        allowableValues = ["VIGENTE", "PAGADO"],
        description = "At the date: `PAGADO` once a payment on or before it left nothing to pay",
    )
    val status: String,
    val disbursement: StatementDisbursement,
    val standing: AssociationLoanStandingResponse,
    @field:Schema(description = "What is unpaid per instalment at the date (the arrears' parts), oldest first")
    val owed: List<AssociationRemainingOwedResponse>,
    @field:Schema(description = "Oldest first, voided ones left out")
    val payments: List<StatementPayment>,
    @field:Schema(allowableValues = ["ORIGINAL", "REVISED"], description = "Where the instalments to come come from at the date")
    val planSource: String,
    @field:Schema(description = "The instalments after those taken at the date, in the plan in force at it")
    val nextInstalments: List<LoanInstalmentResponse>,
)

internal data class MemberStatementTotals(
    @field:Schema(description = "Cents: the loans' balances")
    val loanBalance: Long,
    val interestDue: Long,
    val arrears: Long,
    val savingsOwn: Long,
    val savingsTotal: Long,
)

/** UC-ASO-083: the data of the statement; the browser prints it (ADR-0024), UC-ASO-084 is its HTML copy. */
internal data class StatementResponse(
    @field:Schema(description = "The company's name as the books hold it")
    val association: String,
    @field:Schema(description = "The date the figures are as at")
    val asOf: LocalDate,
    val member: StatementMember,
    val savings: StatementSavings,
    @field:Schema(description = "Oldest disbursement first, then the loan's number")
    val loans: List<StatementLoan>,
    val totals: MemberStatementTotals,
)

/** UC-ASO-084: the self-contained copy: its file name and its HTML (UTF-8). */
internal class StatementCopy(
    val name: String,
    val html: String,
)
