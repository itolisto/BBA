package com.bbacore.sales.sal

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.util.UUID

// UC-SAL-049 (T-AR A1): the plans per invoice of an associate's store credit (BR-SAL-046).

/** Where a plan stands (UC-SAL-049). */
internal enum class StoreCreditPlanState {
    /** The Souvenirs have their instalments (or there are none) and the invoice's balance is open. */
    PROGRAMADA,

    /** The Souvenirs wait for a version in force, an amount in range or UC-SAL-054 (BR-SAL-046). */
    SOUVENIRS_PENDIENTES,
}

internal data class StoreCreditPlanSale(
    val id: UUID,
    val number: String,
    val saleDate: LocalDate,
    @field:Schema(description = "Cents") val total: Long,
)

internal data class StoreCreditPlanCustomer(
    val id: UUID,
    val code: String,
    val legalName: String,
    @field:Schema(description = "The associate's employee code") val employeeCode: String?,
)

internal data class StoreCreditPlanMatrix(
    val id: UUID,
    val number: Int,
)

internal data class StoreCreditScheduleLine(
    @field:Schema(description = "AB (Abarrotes) or SO (Souvenirs)") val group: String,
    val no: Int,
    val of: Int,
    @field:Schema(description = "`YYYY-MM`") val month: String,
    @field:Schema(description = "Cents") val amount: Long,
)

internal data class StoreCreditPlanItem(
    val sale: StoreCreditPlanSale,
    val customer: StoreCreditPlanCustomer,
    @field:Schema(description = "Cents") val groceries: Long,
    @field:Schema(description = "Cents") val souvenirs: Long,
    @field:Schema(description = "Cents: goods other than Abarrotes and Souvenirs, left to ordinary receipts") val other: Long,
    @field:Schema(description = "1 or 2; null while the Souvenirs are pending or there are none") val turn: Int?,
    @field:Schema(description = "The Souvenirs instalments (1 to 120); null while pending or when there are none") val instalments: Int?,
    @field:Schema(description = "`YYYY-MM`: the month after the sale") val firstMonth: String,
    val matrix: StoreCreditPlanMatrix?,
    @field:Schema(description = "Cents: the invoice's total less what receipts, abonos and credit notes took") val balance: Long,
    @field:Schema(description = "Cents: the lines due in the month asked") val dueInMonth: Long,
    val state: StoreCreditPlanState,
    val schedule: List<StoreCreditScheduleLine>,
    @field:Schema(description = "The plan's version") val version: Long,
)

internal data class StoreCreditPlansSummary(
    val plans: Int,
    @field:Schema(description = "Cents: Abarrotes due in the month") val groceriesDue: Long,
    @field:Schema(description = "Cents: Souvenirs instalments due in the month") val souvenirsDue: Long,
    @field:Schema(description = "How many plans wait for their Souvenirs plan") val pending: Int,
)

internal data class StoreCreditPlansResponse(
    @field:Schema(description = "`YYYY-MM`") val month: String,
    val items: List<StoreCreditPlanItem>,
    val summary: StoreCreditPlansSummary,
    val page: PageInfo,
)
