package com.bbacore.reporting.rep

import com.bbacore.reporting.fin.IncomeSection
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

// The budget, slice 18c (UC-REP-010..015, UC-REP-023, UC-REP-024; BR-REP-014..018).

/** BR-REP-015: a version's states. */
internal enum class BudgetStatus { BORRADOR, EN_APROBACION, APROBADA, REEMPLAZADA, DESCARTADA }

/**
 * BR-FIN-004's sections, by which a version's lines are grouped and ordered (UC-REP-011): family 41 (its discounts included) is
 * NET_SALES, the rest of family 4 OTHER_INCOME, family 5 COST_OF_SALES, the two financial prefixes of family 6 FINANCIAL_ITEMS and the
 * rest of family 6 OPERATING_EXPENSES, the cut of `StatementService.income` ([IncomeSection], its one classifier) and of the result
 * by dimension. [creditSide]: the section's figures are in the credit direction (net sales, other income, the financial items' net,
 * BR-REP-020); a line of the other direction inside it (a contra account, a financial expense) is subtracted.
 */
internal enum class BudgetSection(
    val label: String,
    val creditSide: Boolean,
) {
    NET_SALES("Ventas netas", true),
    COST_OF_SALES("Costo de ventas", false),
    OPERATING_EXPENSES("Gastos de operación", false),
    OTHER_INCOME("Otros ingresos", true),
    FINANCIAL_ITEMS("Partidas financieras", true),
    ;

    companion object {
        fun of(code: String): BudgetSection = of(checkNotNull(IncomeSection.of(code)) { "account $code is not of families 4 to 6" })

        fun of(section: IncomeSection): BudgetSection =
            when (section) {
                IncomeSection.GROSS_SALES, IncomeSection.SALES_DISCOUNTS -> NET_SALES
                IncomeSection.OTHER_INCOME -> OTHER_INCOME
                IncomeSection.COST_OF_SALES -> COST_OF_SALES
                IncomeSection.OPERATING_EXPENSES -> OPERATING_EXPENSES
                IncomeSection.FINANCIAL_INCOME, IncomeSection.FINANCIAL_EXPENSES -> FINANCIAL_ITEMS
            }
    }
}

@Schema(description = "A version named by its id and number")
internal data class BudgetVersionRef(
    val id: UUID,
    val number: Int,
)

@Schema(description = "UC-REP-010: the year's version in force")
internal data class BudgetInForceRef(
    val id: UUID,
    val number: Int,
    @field:Schema(description = "Its round's closing time") val approvedAt: Instant?,
)

@Schema(description = "A user named by id")
internal data class BudgetPersonRef(
    val id: UUID,
    val name: String?,
)

@Schema(description = "UC-REP-010: one version of the year")
internal data class BudgetVersionItem(
    val id: UUID,
    val number: Int,
    val status: BudgetStatus,
    val basedOn: BudgetVersionRef?,
    val reason: String?,
    val createdBy: BudgetPersonRef,
    val createdAt: Instant,
    @field:Schema(description = "How many lines it has") val lineCount: Int,
    val version: Long,
)

@Schema(description = "UC-REP-010: one account's annual amount and months in the version in force")
internal data class BudgetAccountInForce(
    val versionNumber: Int,
    @field:Schema(description = "Cents") val annual: Long,
    @field:ArraySchema(schema = Schema(description = "Cents, January to December"), minItems = 12, maxItems = 12)
    val months: List<Long>,
)

@Schema(description = "UC-REP-010: one account's annual amount in the year's original version")
internal data class BudgetAccountOriginal(
    val versionNumber: Int,
    @field:Schema(description = "Cents") val annual: Long,
)

@Schema(description = "UC-REP-010: one account's amount in force, and its original when that is another version")
internal data class BudgetAccountAmounts(
    val id: UUID,
    @field:Schema(description = "Null without a version in force") val inForce: BudgetAccountInForce?,
    @field:Schema(description = "Null when the original is the version in force, or there is none") val original: BudgetAccountOriginal?,
)

@Schema(description = "UC-REP-010: a year's budget versions")
internal data class BudgetVersionListResponse(
    val year: Int,
    val inForce: BudgetInForceRef?,
    @field:Schema(description = "The year's first approved version, null when it is the version in force or there is none")
    val original: BudgetVersionRef?,
    val items: List<BudgetVersionItem>,
    @field:Schema(description = "With accountId only") val account: BudgetAccountAmounts?,
)

@Schema(description = "UC-REP-011: a line's account")
internal data class BudgetLineAccount(
    val id: UUID,
    val code: String,
    val name: String,
    @field:Schema(description = "ACTIVE or INACTIVE") val status: String,
    val budgetable: Boolean,
    val section: BudgetSection,
    @field:Schema(
        description =
            "The account's own direction in the income statement (BR-FIN-004): true for a credit-side account (gross sales, other " +
                "income, a financial income), false for a debit-side one (a contra account of net sales, a cost, an expense, a " +
                "financial expense). A line whose direction differs from its section's is subtracted from the section's totals",
    )
    val creditSide: Boolean,
)

@Schema(description = "UC-REP-011: the original version's amounts of a line's account (zeros when it did not carry it)")
internal data class BudgetLineAmounts(
    @field:Schema(description = "Cents") val annual: Long,
    @field:ArraySchema(schema = Schema(description = "Cents, January to December"), minItems = 12, maxItems = 12)
    val months: List<Long>,
)

@Schema(description = "UC-REP-011: one line")
internal data class BudgetLineResponse(
    val account: BudgetLineAccount,
    @field:Schema(description = "Cents") val annual: Long,
    @field:ArraySchema(schema = Schema(description = "Cents, January to December"), minItems = 12, maxItems = 12)
    val months: List<Long>,
    @field:Schema(description = "Null on the original itself, or when the year has no approved version")
    val original: BudgetLineAmounts?,
)

@Schema(description = "UC-REP-011: one approval round of the version")
internal data class BudgetRoundResponse(
    val id: UUID,
    val number: Int,
    @field:Schema(description = "OPEN, APPROVED, REJECTED") val status: String,
    val stepCount: Int,
    val submittedBy: UUID?,
    val closedBy: UUID?,
    val closedAt: Instant?,
    @field:Schema(description = "A rejection's reason") val reason: String?,
)

@Schema(description = "UC-REP-011: a budget version")
internal data class BudgetVersionResponse(
    val id: UUID,
    val year: Int,
    val number: Int,
    val status: BudgetStatus,
    val basedOn: BudgetVersionRef?,
    val reason: String?,
    val createdBy: BudgetPersonRef,
    val createdAt: Instant,
    @field:Schema(description = "Its round's closing time, for APROBADA and REEMPLAZADA") val approvedAt: Instant?,
    @field:Schema(description = "The year's original, null on the original itself or when the year has none")
    val original: BudgetVersionRef?,
    @field:ArraySchema(schema = Schema(description = "A month of the year whose period is closed, 1 to 12"))
    val closedMonths: List<Int>,
    val lines: List<BudgetLineResponse>,
    val rounds: List<BudgetRoundResponse>,
    val version: Long,
)

@Schema(description = "UC-REP-012: create a version")
internal data class CreateBudgetVersionRequest(
    @field:Schema(description = "The current fiscal year or the next", example = "2026") val year: Int,
    @field:Schema(description = "5 to 200 characters; required for a modification", nullable = true) val reason: String?,
)

@Schema(description = "UC-REP-024: a rejection")
internal data class BudgetRejectRequest(
    @field:Schema(description = "Why, for the version's creator", minLength = 5, maxLength = 500) val reason: String,
)

@Schema(description = "UC-REP-013: one line of the set")
internal data class BudgetLineRequest(
    val accountId: UUID,
    @field:Schema(description = "Cents, above 0") val annual: Long,
    @field:ArraySchema(
        schema = Schema(description = "Cents, 0 or more"),
        minItems = 12,
        maxItems = 12,
        arraySchema = Schema(description = "Absent: twelve equal parts, December the rest", nullable = true),
    )
    val months: List<Long>?,
)

@Schema(description = "UC-REP-013: a draft's whole set of lines")
internal data class BudgetLinesRequest(
    @field:ArraySchema(arraySchema = Schema(description = "At most 1 000 lines, each account once"))
    val lines: List<BudgetLineRequest>,
)

/** One line as stored: the annual amount and its twelve months. */
internal data class BudgetAmounts(
    val annual: Long,
    val months: List<Long>,
) {
    init {
        require(months.size == MONTHS)
    }

    companion object {
        const val MONTHS = 12

        /** BR-REP-014: January to November the floor of [annual] ÷ 12, December the rest. */
        fun equalParts(annual: Long): BudgetAmounts {
            val part = annual / MONTHS
            return BudgetAmounts(annual, List(MONTHS - 1) { part } + (annual - part * (MONTHS - 1)))
        }

        val ZERO = BudgetAmounts(0, List(MONTHS) { 0L })
    }
}

/** A line of UC-REP-013's body: [months] null when sent with the annual amount only. */
internal data class BudgetLineCommand(
    val accountId: UUID,
    val annual: Long,
    val months: List<Long>?,
)
