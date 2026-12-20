package com.bbacore.payroll.prl

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/** BR-PRL-057 (T-PRL-RUN RUN-3): where a monthly entry stands. */
internal enum class MonthlyEntryStatus { BORRADOR, EN_PLANILLA, INTEGRADA, DESCARTADA }

/** UC-PRL-095's body: the month's three values of one fixed-salary file and their support. */
internal data class MonthlyEntryRequest(
    @field:Schema(description = "Thousandths of an hour, 0 to 100 000, at most two decimals of an hour (a multiple of 10)")
    val overtimeHours: Long,
    @field:Schema(description = "Cents, 0 to 100 000 000")
    val extraBonus: Long,
    @field:Schema(description = "Cents, 0 to 100 000 000")
    val productivity: Long,
    @field:Schema(description = "3 to 160 characters; required when the entry has hours or a value that differs from the standing one")
    val support: String? = null,
    @field:Schema(
        description =
            "3 to 160 characters; with the indicator, required when the productivity is above 0 and differs from" +
                " the standing one",
    )
    val agreement: String? = null,
    @field:Schema(description = "3 to 160 characters; with the agreement")
    val indicator: String? = null,
)

/** The extra bonus and the productivity the file's standing concepts pay in the month (BR-PRL-043, with the split of the 16th), in cents. */
internal data class StandingValues(
    val extraBonus: Long,
    val productivity: Long,
)

/** One live monthly entry (`payroll_monthly_entry`). [runNumber] names the run that froze it. */
internal data class MonthlyEntryResponse(
    val id: UUID,
    val status: MonthlyEntryStatus,
    val overtimeHours: Long,
    val extraBonus: Long,
    val productivity: Long,
    val support: String?,
    val agreement: String?,
    val indicator: String?,
    val runNumber: String?,
    val savedBy: UUID,
    val savedAt: Instant,
    val version: Long,
)

/** UC-PRL-086, UC-PRL-095: a fixed-salary file of the period, what it is paid without an entry and the entry saved over it. */
internal data class MonthlyEntryRow(
    val employeeId: UUID,
    val code: String,
    val name: String?,
    val overtimeAllowed: Boolean,
    val productivityAllowed: Boolean,
    val standing: StandingValues,
    val entry: MonthlyEntryResponse?,
)

/** UC-PRL-086: the grid of a closing period, by the employee's code. */
internal data class MonthlyEntriesResponse(
    val items: List<MonthlyEntryRow>,
)
