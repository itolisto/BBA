package com.bbacore.association.aso

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate

/** One instalment the borrower pays, for UC-ASO-030's body (`customInstalments`): the payment replaces the instalment's own. */
internal data class CustomInstalmentRequest(
    @field:Schema(description = "From 1 to the term less one: the last instalment is never overridden")
    val number: Int,
    @field:Schema(description = "Cents, above 0")
    val payment: Long,
)

/** The body of UC-ASO-030. A field a product or a policy does not take is refused (`VALIDATION_FAILED`). */
internal data class LoanSimulationRequest(
    @field:Schema(allowableValues = ["FINANCIAMIENTO", "EXTRAFINANCIAMIENTO", "BONO14", "AGUINALDO"])
    val product: String,
    @field:Schema(description = "Cents, above 0")
    val amount: Long,
    @field:Schema(description = "`YYYY-MM-DD`, the year 2000 to 2100")
    val disbursedOn: LocalDate,
    @field:Schema(allowableValues = ["TARIFARIO", "VEHICULO", "LIBRE"])
    val policy: String,
    @field:Schema(description = "1 to 300 characters; required by `VEHICULO` (BR-ASO-012)")
    val vehicleNote: String?,
    @field:Schema(description = "Basis points a year, 0 to 10 000; required by, and only with, `LIBRE`")
    val freeRateBps: Int?,
    @field:Schema(description = "Months: 13 to 60 for `FINANCIAMIENTO`, 1 to 12 for `EXTRAFINANCIAMIENTO`; not for a single payment")
    val termMonths: Int?,
    @field:Schema(
        allowableValues = ["ANTICIPADA", "VENCIDA", "CAPITAL_UNIFORME", "PLAN_VARIABLE", "UNICO"],
        description = "Required by an instalment product; `UNICO` or absent for a single payment",
    )
    val method: String?,
    @field:Schema(description = "Cents, above 0; required by, and only with, `PLAN_VARIABLE`")
    val fee: Long?,
    @field:Schema(description = "Instalments paid differently from the plan (BR-ASO-013), in any method; not for a single payment")
    val customInstalments: List<CustomInstalmentRequest>?,
    @field:Schema(description = "A single payment's maturity, after `disbursedOn`; 14 July (Bono 14) or 15 December (Aguinaldo) by default")
    val maturity: LocalDate?,
    @field:Schema(allowableValues = ["360", "365"], description = "A single payment's day base; 365 by default")
    val dayBase: Int?,
)

/** A request's values once read and shaped (UC-ASO-030). */
internal data class LoanSimulationValues(
    val product: String,
    val amount: Long,
    val disbursedOn: LocalDate,
    val policy: String,
    val vehicleNote: String?,
    val freeRateBps: Int?,
    val termMonths: Int?,
    val method: String?,
    val fee: Long?,
    val customInstalments: Map<Int, Long>,
    val maturity: LocalDate?,
    val dayBase: Int?,
)

/** One line of a plan (BR-ASO-013): `opening` + `interest` - `payment` = `closing`; `payment` = `interest` + `capital`. Cents. */
internal data class LoanInstalmentResponse(
    val number: Int,
    val dueOn: LocalDate,
    val opening: Long,
    val interest: Long,
    val capital: Long,
    val payment: Long,
    val closing: Long,
)

internal data class LoanTotals(
    val capital: Long,
    val interest: Long,
    val payments: Long,
)

/** UC-ASO-030: nothing here is stored. */
internal data class LoanSimulationResponse(
    @field:Schema(allowableValues = ["FINANCIAMIENTO", "EXTRAFINANCIAMIENTO", "BONO14", "AGUINALDO"])
    val product: String,
    @field:Schema(allowableValues = ["ANTICIPADA", "VENCIDA", "CAPITAL_UNIFORME", "PLAN_VARIABLE", "UNICO"])
    val method: String,
    @field:Schema(allowableValues = ["TARIFARIO", "VEHICULO", "LIBRE"])
    val policy: String,
    @field:Schema(
        allowableValues = ["HASTA_100K", "TRAMO_100K_101K", "MAYOR_101K", "VEHICULO"],
        description = "The rate band; null for `LIBRE`",
    )
    val band: String?,
    @field:Schema(description = "Basis points a year")
    val rateBps: Int,
    @field:Schema(allowableValues = ["AGREEMENT", "FREE"])
    val rateSource: String,
    @field:Schema(description = "False for a free rate: only a simulation may use it (BR-ASO-012)")
    val formalisable: Boolean,
    val amount: Long,
    val disbursedOn: LocalDate,
    @field:Schema(description = "Null for a single payment")
    val termMonths: Int?,
    @field:Schema(description = "The last instalment's date")
    val maturity: LocalDate,
    @field:Schema(description = "Null for an instalment product")
    val dayBase: Int?,
    val instalments: List<LoanInstalmentResponse>,
    val totals: LoanTotals,
)

/** A single payment's default maturity. */
internal data class MonthDayResponse(
    val month: Int,
    val day: Int,
)

/** UC-ASO-032. */
internal data class LoanProductResponse(
    @field:Schema(allowableValues = ["FINANCIAMIENTO", "EXTRAFINANCIAMIENTO", "BONO14", "AGUINALDO"])
    val product: String,
    @field:Schema(allowableValues = ["INSTALMENTS", "SINGLE_PAYMENT"])
    val repayment: String,
    @field:Schema(description = "Months; null for a single payment")
    val minTermMonths: Int?,
    val maxTermMonths: Int?,
    @field:Schema(description = "The four instalment methods, or `UNICO`")
    val methods: List<String>,
    @field:Schema(description = "The months (1-12) a single payment may be disbursed in, ascending; null for an instalment product")
    val seasonMonths: List<Int>?,
    val defaultMaturity: MonthDayResponse?,
    @field:Schema(description = "`[365, 360]` for a single payment, null otherwise")
    val dayBases: List<Int>?,
)

/** UC-ASO-032: the four products in a fixed order. */
internal data class LoanProductsResponse(
    val items: List<LoanProductResponse>,
)
