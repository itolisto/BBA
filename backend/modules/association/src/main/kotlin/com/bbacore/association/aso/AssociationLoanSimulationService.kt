package com.bbacore.association.aso

import com.bbacore.association.loan.Amortisation
import com.bbacore.association.loan.Instalment
import com.bbacore.association.loan.LoanBands
import com.bbacore.association.loan.LoanMethod
import com.bbacore.association.loan.LoanProduct
import com.bbacore.association.loan.PlanRefused
import com.bbacore.association.loan.PlanSpec
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

/** The rate a loan takes and where it came from. [band] is null for a free rate. */
internal class LoanRate(
    val band: String?,
    val bps: Int,
    val formalisable: Boolean,
)

/** What a request computes to: the product and method, the rate, the engine's spec and the plan (BR-ASO-011..014). */
internal class ComputedLoan(
    val product: LoanProduct,
    val method: LoanMethod,
    val rate: LoanRate,
    val spec: PlanSpec,
    val plan: List<Instalment>,
)

/**
 * The one computation of a plan from a request's terms (BR-ASO-011..014): the term or season, the band and the rate in force at the
 * disbursement date, the engine's plan and its refusals as the use cases' codes. [AssociationLoanSimulationService] answers it
 * (UC-ASO-030) and the loan's quote stores its terms through it (UC-ASO-040, UC-ASO-041), so what is saved is what the simulator showed.
 */
@Service
internal class LoanPlanComputer(
    private val rates: AssociationRateService,
) {
    /**
     * The plan of [values]. With [formal] the rate must be one the Board agreed: `LIBRE` and a band with no rate are refused
     * `ASO_RATE_NOT_FORMALISABLE` (BR-ASO-012), where a simulation answers them as it can (a free rate; `ASO_RATE_UNDEFINED`).
     */
    fun compute(
        values: LoanSimulationValues,
        formal: Boolean = false,
    ): ComputedLoan {
        val product = LoanProduct.valueOf(values.product)
        LoanPlans.checkTermOrSeason(product, values.termMonths, values.disbursedOn)
        val rate = rateOf(values, formal)
        val method = LoanMethod.valueOf(values.method ?: LoanMethod.UNICO.name)
        val spec =
            LoanPlans.spec(
                product,
                method,
                values.amount,
                rate.bps,
                values.disbursedOn,
                values.termMonths,
                values.fee,
                values.customInstalments,
                values.maturity,
                values.dayBase,
            )
        return ComputedLoan(product, method, rate, spec, LoanPlans.plan(spec, values.amount, values.termMonths))
    }

    /** BR-ASO-012: the band's rate in force at the disbursement date, the vehicle band's, or the free rate. */
    private fun rateOf(
        values: LoanSimulationValues,
        formal: Boolean,
    ): LoanRate =
        when (values.policy) {
            LIBRE -> {
                if (formal) throw ApiException(AsoErrorCode.ASO_RATE_NOT_FORMALISABLE, mapOf("reason" to "FREE_RATE"))
                LoanRate(null, checkNotNull(values.freeRateBps), false)
            }
            else -> {
                if (values.policy == VEHICULO &&
                    values.vehicleNote.isNullOrBlank()
                ) {
                    throw ApiException(AsoErrorCode.ASO_VEHICLE_NOTE_REQUIRED)
                }
                val band = if (values.policy == VEHICULO) LoanBands.VEHICLE else LoanBands.of(values.amount)
                val bps =
                    rates.rateOn(band, values.disbursedOn)
                        ?: throw if (formal) {
                            ApiException(AsoErrorCode.ASO_RATE_NOT_FORMALISABLE, mapOf("reason" to "BAND_UNDEFINED", "band" to band))
                        } else {
                            ApiException(AsoErrorCode.ASO_RATE_UNDEFINED, mapOf("band" to band))
                        }
                LoanRate(band, bps, true)
            }
        }

    private companion object {
        const val LIBRE = "LIBRE"
        const val VEHICULO = "VEHICULO"
    }
}

/** UC-ASO-030 (BR-ASO-010..014): the plan a loan would have, read-only; nothing is stored or audited. */
@Service
internal class AssociationLoanSimulationService(
    private val gate: AssociationGate,
    private val computer: LoanPlanComputer,
) {
    @Transactional(readOnly = true)
    fun simulate(values: LoanSimulationValues): LoanSimulationResponse {
        gate.require()
        val computed = computer.compute(values)
        val product = computed.product
        val plan = computed.plan
        val rate = computed.rate
        return LoanSimulationResponse(
            product = product.name,
            method = computed.method.name,
            policy = values.policy,
            band = rate.band,
            rateBps = rate.bps,
            rateSource = if (rate.formalisable) "AGREEMENT" else "FREE",
            formalisable = rate.formalisable,
            amount = values.amount,
            disbursedOn = values.disbursedOn,
            termMonths = values.termMonths.takeIf { !product.singlePayment },
            maturity = plan.last().dueOn,
            dayBase = if (product.singlePayment) computed.spec.dayBase else null,
            instalments = plan.map(Instalment::toResponse),
            totals = LoanTotals(plan.sumOf { it.capital }, plan.sumOf { it.interest }, plan.sumOf { it.payment }),
        )
    }
}

/** BR-ASO-011, BR-ASO-014: what a plan's computation needs and refuses, shared by every caller. */
internal object LoanPlans {
    const val DEFAULT_DAY_BASE = 365

    /** BR-ASO-011: the term of an instalment product, or the season of a single payment's disbursement. */
    fun checkTermOrSeason(
        product: LoanProduct,
        termMonths: Int?,
        disbursedOn: LocalDate,
    ) {
        if (product.singlePayment) {
            val month = disbursedOn.monthValue
            if (!product.inSeason(month)) {
                throw ApiException(AsoErrorCode.ASO_SEASON_INVALID, mapOf("product" to product.name, "month" to month))
            }
            return
        }
        val min = checkNotNull(product.min)
        val max = checkNotNull(product.max)
        if (checkNotNull(termMonths) !in min..max) {
            throw ApiException(AsoErrorCode.ASO_TERM_OUT_OF_RANGE, mapOf("product" to product.name, "min" to min, "max" to max))
        }
    }

    /** The engine's spec of a loan's terms: a single payment's maturity and day base default as UC-ASO-030 says. */
    fun spec(
        product: LoanProduct,
        method: LoanMethod,
        amount: Long,
        rateBps: Int,
        disbursedOn: LocalDate,
        termMonths: Int?,
        fee: Long?,
        overrides: Map<Int, Long>,
        maturity: LocalDate?,
        dayBase: Int?,
    ): PlanSpec =
        PlanSpec(
            principal = amount,
            rateBps = rateBps,
            disbursedOn = disbursedOn,
            method = method,
            instalments = if (product.singlePayment) 1 else checkNotNull(termMonths),
            fee = fee,
            overrides = overrides,
            maturity = if (product.singlePayment) maturity ?: product.maturityFor(disbursedOn) else null,
            dayBase = dayBase ?: DEFAULT_DAY_BASE,
        )

    /** The plan of [spec], or the engine's refusal (BR-ASO-014) as the use cases' codes. */
    fun plan(
        spec: PlanSpec,
        amount: Long,
        termMonths: Int?,
    ): List<Instalment> =
        try {
            Amortisation.plan(spec)
        } catch (refused: PlanRefused) {
            throw refusal(refused, amount, termMonths)
        }

    private fun refusal(
        refused: PlanRefused,
        amount: Long,
        termMonths: Int?,
    ): ApiException =
        when (refused.reason) {
            PlanRefused.Reason.AMOUNT_BELOW_TERM ->
                ApiException(
                    AsoErrorCode.ASO_AMOUNT_BELOW_TERM,
                    mapOf("amount" to amount, "instalments" to checkNotNull(termMonths)),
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
}

internal fun Instalment.toResponse() = LoanInstalmentResponse(number, dueOn, opening, interest, capital, payment, closing)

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
