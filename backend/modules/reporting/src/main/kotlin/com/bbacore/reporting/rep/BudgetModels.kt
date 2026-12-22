package com.bbacore.reporting.rep

import com.bbacore.approval.api.Barred
import com.bbacore.reporting.fin.ChartClassification
import com.bbacore.reporting.fin.IncomeSection
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.util.UUID

// The budget, slice 18c (UC-REP-010..015, UC-REP-023, UC-REP-024; BR-REP-014..018), by cell since V270 (T-BUD B1, BR-REP-014).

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

        /** The section of an account of families 4 to 6, null for the balance-sheet families 1 to 3 (V270 R-26). */
        fun ofOrNull(code: String): BudgetSection? = IncomeSection.of(code)?.let { of(it) }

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

/**
 * BR-REP-014: a line's own direction, the one its budget and its actual are in: the credit side for the credit sections of
 * BR-FIN-004 (gross sales, other income, the financial income under 6130102) and for the liabilities and equity (families 2 and 3);
 * the debit side for the assets (family 1), the costs and expenses, the contra accounts of net sales and the financial expenses.
 */
internal fun budgetCreditSide(code: String): Boolean =
    when (code.first()) {
        '1' -> false
        '2', '3' -> true
        else -> checkNotNull(IncomeSection.of(code)) { "account $code is not of families 1 to 6" }.creditSide
    }

/** The account families the income statement reads (BR-FIN-004): the actual of the result before tax is taken from the accounts of these families. */
internal val RESULT_FAMILIES = setOf("INCOME", "COST", "EXPENSE")

/** The family of an account by its code (BR-COA-005): `ASSET`, `LIABILITY`, `EQUITY`, `INCOME`, `COST` or `EXPENSE`. */
internal fun budgetFamily(code: String): String =
    ChartClassification.family(code) ?: when (code.first()) {
        '1' -> "ASSET"
        '2' -> "LIABILITY"
        '3' -> "EQUITY"
        '4' -> "INCOME"
        '5' -> "COST"
        else -> "EXPENSE"
    }

@Schema(description = "A cost centre or a business line named by id, code and name")
internal data class BudgetDimensionRef(
    val id: UUID,
    val code: String,
    val name: String,
)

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
    @field:Schema(description = "BR-APR-008: why segregation of duties keeps the session from deciding this version; null when it does not")
    val barred: Barred?,
    val version: Long,
)

@Schema(description = "UC-REP-010: one cell of an account in the version in force")
internal data class BudgetCellInForce(
    @field:Schema(description = "Null is \"Sin asignar\"") val costCenter: BudgetDimensionRef?,
    @field:Schema(description = "Null is \"Sin asignar\"") val businessLine: BudgetDimensionRef?,
    @field:Schema(description = "Cents, the sum of the months") val annual: Long,
    @field:ArraySchema(schema = Schema(description = "Cents, January to December"), minItems = 12, maxItems = 12)
    val months: List<Long>,
)

@Schema(description = "UC-REP-010: one account's amount in the version in force: the sum of its cells, and each cell")
internal data class BudgetAccountInForce(
    val versionNumber: Int,
    @field:Schema(description = "Cents, the sum of the cells") val annual: Long,
    @field:ArraySchema(schema = Schema(description = "Cents, January to December, the sum of the cells"), minItems = 12, maxItems = 12)
    val months: List<Long>,
    @field:Schema(description = "The account's cells by cost centre and business line code, \"Sin asignar\" last")
    val cells: List<BudgetCellInForce>,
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
    @field:Schema(description = "Null for an account of families 1 to 3 (ASSET, LIABILITY, EQUITY)") val section: BudgetSection?,
    @field:Schema(description = "ASSET, LIABILITY, EQUITY, INCOME, COST or EXPENSE") val family: String,
    @field:Schema(
        description =
            "The account's own direction (BR-REP-014): true for a credit-side account (gross sales, other income, a financial " +
                "income, a liability or equity account), false for a debit-side one (an asset, a contra account of net sales, a cost, " +
                "an expense, a financial expense). A line whose direction differs from its section's is subtracted from the " +
                "section's totals",
    )
    val creditSide: Boolean,
)

@Schema(description = "UC-REP-011: the original version's amounts of a line's cell (zeros when it did not carry it)")
internal data class BudgetLineAmounts(
    @field:Schema(description = "Cents") val annual: Long,
    @field:ArraySchema(schema = Schema(description = "Cents, January to December"), minItems = 12, maxItems = 12)
    val months: List<Long>,
)

@Schema(description = "UC-REP-011: one line, a cell of the version (account × cost centre × business line)")
internal data class BudgetLineResponse(
    val id: UUID,
    val account: BudgetLineAccount,
    @field:Schema(description = "Null is \"Sin asignar\"") val costCenter: BudgetDimensionRef?,
    @field:Schema(description = "Null is \"Sin asignar\"") val businessLine: BudgetDimensionRef?,
    @field:Schema(description = "Cents, the sum of the months") val annual: Long,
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
    @field:Schema(description = "Cents, any sign, within ±3 000 000 000 000: the annual goal of the result before tax (BR-REP-037)")
    val goal: Long?,
    @field:Schema(description = "The parameters of the simulation that made the lines, kept for the record (BR-REP-035)")
    val simulation: JsonNode?,
    val version: Long,
)

@Schema(description = "UC-REP-012: create a version")
internal data class CreateBudgetVersionRequest(
    @field:Schema(description = "From the current fiscal year -3 to +5", example = "2026") val year: Int,
    @field:Schema(description = "5 to 200 characters; required for a modification", nullable = true) val reason: String?,
)

@Schema(description = "UC-REP-024: a rejection")
internal data class BudgetRejectRequest(
    @field:Schema(description = "Why, for the version's creator", minLength = 5, maxLength = 500) val reason: String,
)

@Schema(description = "UC-REP-013: one line of the set")
internal data class BudgetLineRequest(
    val accountId: UUID,
    @field:Schema(description = "Null is \"Sin asignar\"", nullable = true) val costCenterId: UUID?,
    @field:Schema(description = "Null is \"Sin asignar\"", nullable = true) val businessLineId: UUID?,
    @field:Schema(description = "Cents, any sign; absent when `months` is sent", nullable = true) val annual: Long?,
    @field:ArraySchema(
        schema = Schema(description = "Cents, any sign, within ±30 000 000 000"),
        minItems = 12,
        maxItems = 12,
        arraySchema = Schema(description = "Absent: twelve parts of the annual amount, December the rest", nullable = true),
    )
    val months: List<Long>?,
)

@Schema(description = "UC-REP-013: a draft's whole set of lines")
internal data class BudgetLinesRequest(
    @field:ArraySchema(arraySchema = Schema(description = "At most 2 000 lines, each cell once"))
    val lines: List<BudgetLineRequest>,
    @field:Schema(
        description = "A draft's annual goal in cents (±3 000 000 000 000): absent keeps it, null clears it; a segment has none",
        nullable = true,
    )
    val goal: Long? = null,
    @field:Schema(
        description = "The simulation's parameters, a JSON object of at most 64 KB: absent keeps it, null clears it",
        nullable = true,
    )
    val simulation: JsonNode? = null,
)

/** One line as stored: its twelve months, and the annual amount, their sum (BR-REP-014; the database computes it too). */
internal data class BudgetAmounts(
    val months: List<Long>,
) {
    init {
        require(months.size == MONTHS)
    }

    val annual: Long get() = months.sum()

    companion object {
        const val MONTHS = 12

        /** The largest month a line may hold, in cents, either sign (Q300,000,000.00; `budget_line_m01_ck`). */
        const val MAX_MONTH = 30_000_000_000L

        /** BR-REP-014: January to November [annual] ÷ 12 truncated toward zero, December the rest. */
        fun equalParts(annual: Long): BudgetAmounts {
            val part = annual / MONTHS
            return BudgetAmounts(List(MONTHS - 1) { part } + (annual - part * (MONTHS - 1)))
        }

        val ZERO = BudgetAmounts(List(MONTHS) { 0L })
    }
}

/** A cell of a version: an account, and a cost centre and a business line, each null for "Sin asignar" (BR-REP-014). */
internal data class BudgetCell(
    val accountId: UUID,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
)

/** A line of UC-REP-013's body: [annual] null when only months were sent, [months] null when sent with the annual amount only. */
internal data class BudgetLineCommand(
    val cell: BudgetCell,
    val annual: Long?,
    val months: List<Long>?,
) {
    val accountId: UUID get() = cell.accountId
}
