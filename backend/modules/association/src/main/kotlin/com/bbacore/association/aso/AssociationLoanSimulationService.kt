package com.bbacore.association.aso

import com.bbacore.association.loan.Amortisation
import com.bbacore.association.loan.LoanBands
import com.bbacore.association.loan.LoanMethod
import com.bbacore.association.loan.LoanProduct
import com.bbacore.association.loan.PlanRefused
import com.bbacore.association.loan.PlanSpec
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** UC-ASO-030 (BR-ASO-010..014): the plan a loan would have, read-only; nothing is stored or audited. */
@Service
internal class AssociationLoanSimulationService(
    private val gate: AssociationGate,
    private val rates: AssociationRateService,
) {
    @Transactional(readOnly = true)
    fun simulate(values: LoanSimulationValues): LoanSimulationResponse {
        gate.require()
        val product = LoanProduct.valueOf(values.product)
        checkTermOrSeason(product, values)
        val rate = rateOf(values)
        val method = LoanMethod.valueOf(values.method ?: LoanMethod.UNICO.name)
        val spec =
            PlanSpec(
                principal = values.amount,
                rateBps = rate.bps,
                disbursedOn = values.disbursedOn,
                method = method,
                instalments = if (product.singlePayment) 1 else checkNotNull(values.termMonths),
                fee = values.fee,
                overrides = values.customInstalments,
                maturity = if (product.singlePayment) values.maturity ?: product.maturityFor(values.disbursedOn) else null,
                dayBase = values.dayBase ?: DEFAULT_DAY_BASE,
            )
        val plan =
            try {
                Amortisation.plan(spec)
            } catch (refused: PlanRefused) {
                throw refusal(refused, values)
            }
        return LoanSimulationResponse(
            product = product.name,
            method = method.name,
            policy = values.policy,
            band = rate.band,
            rateBps = rate.bps,
            rateSource = if (rate.formalisable) "AGREEMENT" else "FREE",
            formalisable = rate.formalisable,
            amount = values.amount,
            disbursedOn = values.disbursedOn,
            termMonths = values.termMonths.takeIf { !product.singlePayment },
            maturity = plan.last().dueOn,
            dayBase = if (product.singlePayment) spec.dayBase else null,
            instalments =
                plan.map {
                    LoanInstalmentResponse(
                        it.number,
                        it.dueOn,
                        it.opening,
                        it.interest,
                        it.capital,
                        it.payment,
                        it.closing,
                    )
                },
            totals = LoanTotals(plan.sumOf { it.capital }, plan.sumOf { it.interest }, plan.sumOf { it.payment }),
        )
    }

    /** BR-ASO-011: the term of an instalment product, or the season of a single payment's disbursement. */
    private fun checkTermOrSeason(
        product: LoanProduct,
        values: LoanSimulationValues,
    ) {
        if (product.singlePayment) {
            val month = values.disbursedOn.monthValue
            if (!product.inSeason(month)) {
                throw ApiException(AsoErrorCode.ASO_SEASON_INVALID, mapOf("product" to product.name, "month" to month))
            }
            return
        }
        val min = checkNotNull(product.min)
        val max = checkNotNull(product.max)
        if (checkNotNull(values.termMonths) !in min..max) {
            throw ApiException(AsoErrorCode.ASO_TERM_OUT_OF_RANGE, mapOf("product" to product.name, "min" to min, "max" to max))
        }
    }

    /** The rate and where it came from. [band] is null for a free rate. */
    private class Rate(
        val band: String?,
        val bps: Int,
        val formalisable: Boolean,
    )

    /** BR-ASO-012: the band's rate in force at the disbursement date, the vehicle band's, or the free rate. */
    private fun rateOf(values: LoanSimulationValues): Rate =
        when (values.policy) {
            LIBRE -> Rate(null, checkNotNull(values.freeRateBps), false)
            else -> {
                if (values.policy == VEHICULO &&
                    values.vehicleNote.isNullOrBlank()
                ) {
                    throw ApiException(AsoErrorCode.ASO_VEHICLE_NOTE_REQUIRED)
                }
                val band = if (values.policy == VEHICULO) LoanBands.VEHICLE else LoanBands.of(values.amount)
                val bps =
                    rates.rateOn(band, values.disbursedOn)
                        ?: throw ApiException(AsoErrorCode.ASO_RATE_UNDEFINED, mapOf("band" to band))
                Rate(band, bps, true)
            }
        }

    /** BR-ASO-014: the engine's refusals as the use case's codes. */
    private fun refusal(
        refused: PlanRefused,
        values: LoanSimulationValues,
    ): ApiException =
        when (refused.reason) {
            PlanRefused.Reason.AMOUNT_BELOW_TERM ->
                ApiException(
                    AsoErrorCode.ASO_AMOUNT_BELOW_TERM,
                    mapOf("amount" to values.amount, "instalments" to checkNotNull(values.termMonths)),
                )
            PlanRefused.Reason.INSTALMENT_BELOW_INTEREST ->
                ApiException(
                    AsoErrorCode.ASO_INSTALMENT_BELOW_INTEREST,
                    mapOf("instalment" to refused.params.getValue("number"), "interest" to refused.params.getValue("interest")),
                )
            PlanRefused.Reason.PLAN_SETTLES_EARLY ->
                ApiException(AsoErrorCode.ASO_PLAN_SETTLES_EARLY, mapOf("instalment" to refused.params.getValue("number")))
            // The controller has shaped the body, so the engine's own spec check is a second line of defence.
            PlanRefused.Reason.SPEC_INVALID -> ApiException(GenericErrorCode.VALIDATION_FAILED)
        }

    private companion object {
        const val LIBRE = "LIBRE"
        const val VEHICULO = "VEHICULO"
        const val DEFAULT_DAY_BASE = 365
    }
}

/** UC-ASO-032 (BR-ASO-011): the four products, code and not data. */
@Service
internal class AssociationLoanProductsService(
    private val gate: AssociationGate,
) {
    @Transactional(readOnly = true)
    fun products(): LoanProductsResponse {
        gate.require()
        return LoanProductsResponse(
            LoanProduct.entries.map {
                LoanProductResponse(
                    product = it.name,
                    repayment = if (it.singlePayment) "SINGLE_PAYMENT" else "INSTALMENTS",
                    minTermMonths = it.min,
                    maxTermMonths = it.max,
                    methods = it.methods.map { method -> method.name },
                    seasonMonths = it.seasonMonths,
                    defaultMaturity = it.defaultMaturity?.let { day -> MonthDayResponse(day.monthValue, day.dayOfMonth) },
                    dayBases = it.dayBases,
                )
            },
        )
    }
}
