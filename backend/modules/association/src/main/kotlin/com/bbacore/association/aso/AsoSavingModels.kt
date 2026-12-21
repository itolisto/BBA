package com.bbacore.association.aso

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The running or closing balances of a member's savings (BR-ASO-008), cents. */
internal data class SavingBalances(
    val ordinary: Long,
    val extraordinary: Long,
    val employer: Long,
    @field:Schema(description = "The member's own savings: ordinary + extraordinary")
    val own: Long,
    @field:Schema(description = "Own savings + the employer's contribution")
    val total: Long,
)

/** One record of the member's savings (UC-ASO-020, UC-ASO-021, UC-ASO-025). Amounts are signed: negative for a `RETIRO`. */
internal data class SavingResponse(
    val id: UUID,
    @field:Schema(description = "`AH-YYYY-NNNNNN`")
    val number: String,
    val memberId: UUID,
    @field:Schema(allowableValues = ["PLANILLA", "DEPOSITO", "RETIRO"])
    val kind: String,
    @field:Schema(allowableValues = ["CAJA", "BANCO", "TRANSFERENCIA"], description = "Null for a payroll record")
    val channel: String?,
    val date: LocalDate,
    @field:Schema(description = "`YYYY-MM` of the date")
    val month: String,
    val reference: String,
    val ordinary: Long,
    val extraordinary: Long,
    val employer: Long,
    @field:Schema(description = "A payroll record's salary of the month; null otherwise")
    val salary: Long?,
    @field:Schema(description = "A payroll record that differs from what is expected (BR-ASO-007); it carries its reason")
    val flagged: Boolean,
    val reason: String?,
    @field:Schema(allowableValues = ["REGISTRADO", "ANULADO"])
    val status: String,
    @field:Schema(description = "The ledger entry that posts it (slice S6); null until then")
    val entryId: UUID?,
    val voidedBy: UUID?,
    val voidedAt: Instant?,
    val voidReason: String?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
)

/** A ledger row: the record and the member's balances after it (a void record leaves them as they were). */
internal data class LedgerRow(
    val saving: SavingResponse,
    val balance: SavingBalances,
)

internal data class MemberRef(
    val id: UUID,
    val number: String,
    val name: String,
)

/** UC-ASO-022. */
internal data class SavingsLedgerResponse(
    val member: MemberRef,
    @field:Schema(description = "The balances of the member's `REGISTRADO` records")
    val balances: SavingBalances,
    @field:Schema(description = "Oldest first: by date, then by time recorded, then id")
    val items: List<LedgerRow>,
)

/** UC-ASO-023 (BR-ASO-009): nothing here is stored or posted. */
internal data class YieldSimulationResponse(
    val memberId: UUID,
    val year: Int,
    @field:Schema(description = "The last day counted: 31 December, or today when the year is the current one")
    val through: LocalDate,
    @field:Schema(description = "365 or 366: the divisor of the average")
    val daysInYear: Int,
    @field:Schema(description = "The days counted, from 1 January to `through`")
    val daysCounted: Int,
    @field:Schema(description = "Cents-days: the sum of each day's end-of-day balance (ordinary + extraordinary + employer)")
    val sumOfDailyBalances: Long,
    @field:Schema(description = "Cents, half-up: the sum over `daysInYear`")
    val averageBalance: Long,
    val rateBps: Int,
    @field:Schema(allowableValues = ["AGREEMENT", "SCENARIO"])
    val rateSource: String,
    @field:Schema(description = "Cents: the sum x the rate over (`daysInYear` x 10 000), half-up once")
    val yieldAmount: Long,
    @field:Schema(description = "10 % of the yield, half-up")
    val reserve: Long,
    @field:Schema(description = "The yield less the reserve")
    val memberShare: Long,
)

/** One member in the month's list (UC-ASO-026): the record with who it belongs to. */
internal data class MonthSavingRow(
    val saving: SavingResponse,
    val member: MemberRef,
)

internal data class MonthTotals(
    val ordinary: Long,
    val extraordinary: Long,
    val employer: Long,
)

internal data class SavingListResponse(
    val items: List<MonthSavingRow>,
    val page: PageInfo,
    @field:Schema(description = "Of the `REGISTRADO` records that match the filters, whatever the page")
    val totals: MonthTotals,
)

internal class SavingFilter(
    val month: String?,
    val kind: String?,
)

/** The body of UC-ASO-020, read. */
internal class PayrollSavingValues(
    val date: LocalDate,
    val reference: String,
    val salary: Long,
    val ordinary: Long,
    val extraordinary: Long,
    val employer: Long,
    val reason: String?,
)

/** The body of UC-ASO-021, read: magnitudes, never negative. */
internal class MovementValues(
    val kind: String,
    val channel: String,
    val date: LocalDate,
    val reference: String,
    val ordinary: Long,
    val extraordinary: Long,
)
