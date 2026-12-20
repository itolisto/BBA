package com.bbacore.association.aso

import com.bbacore.association.loan.LoanMethod
import com.bbacore.association.loan.LoanProduct
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.request.JsonBody
import tools.jackson.databind.JsonNode
import java.time.LocalDate

/**
 * The body of the loan simulator (UC-ASO-030), read once for every endpoint that takes the same terms: the simulation and its export,
 * and the loan's quote (UC-ASO-040, UC-ASO-041). Never copied: the shape and the combination of the terms (BR-ASO-011, BR-ASO-012,
 * BR-ASO-014) are one thing.
 */
internal object LoanBodies {
    val TERM_FIELDS =
        listOf(
            "product",
            "amount",
            "disbursedOn",
            "policy",
            "vehicleNote",
            "freeRateBps",
            "termMonths",
            "method",
            "fee",
            "customInstalments",
            "maturity",
            "dayBase",
        )

    /** The shape and the combination of the body (BR-ASO-011, BR-ASO-012, BR-ASO-014): every problem in one `VALIDATION_FAILED`. */
    fun simulation(body: JsonNode?): LoanSimulationValues = read(body, emptyList()) { _, _ -> }.first

    /**
     * The terms of a body and what [more] reads beside them ([extraFields] are the other fields the endpoint accepts), every problem of
     * both in one `VALIDATION_FAILED`.
     */
    fun <X> read(
        body: JsonNode?,
        extraFields: List<String>,
        more: (JsonBody, MutableList<FieldError>) -> X,
    ): Pair<LoanSimulationValues, X> {
        val fields = JsonBody.of(body, *(TERM_FIELDS + extraFields).toTypedArray())
        val extra = mutableListOf<FieldError>()
        val product = allowed(fields, extra, "product", PRODUCTS)?.let { LoanProduct.valueOf(it) }
        val amount = fields.integer("amount", 1, MAX_CENTS)
        val disbursedOn = fields.date("disbursedOn")
        if (disbursedOn != null && disbursedOn.year !in MIN_YEAR..MAX_YEAR) {
            extra += FieldError("disbursedOn", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_YEAR, "max" to MAX_YEAR))
        }
        val policy = allowed(fields, extra, "policy", POLICIES)
        val note = fields.string("vehicleNote", required = false, maxLength = MAX_NOTE, trim = true, singleLine = true)
        val free = optionalInteger(fields, body, "freeRateBps", 0, MAX_BPS)?.toInt()
        // A free rate belongs to `LIBRE` alone, and `LIBRE` needs one.
        if (policy == "LIBRE" && !present(body, "freeRateBps")) extra += FieldError("freeRateBps", FieldErrorCode.REQUIRED)
        if (policy != null &&
            policy != "LIBRE" &&
            present(body, "freeRateBps")
        ) {
            extra += FieldError("freeRateBps", FieldErrorCode.UNKNOWN_FIELD)
        }

        var term: Int? = null
        var method: String? = null
        var fee: Long? = null
        var custom = emptyMap<Int, Long>()
        var maturity: LocalDate? = null
        var dayBase: Int? = null
        if (product != null) {
            if (product.singlePayment) {
                method = single(fields, body, extra)
                maturity = if (present(body, "maturity")) fields.date("maturity") else null
                if (maturity != null && disbursedOn != null && !maturity.isAfter(disbursedOn)) {
                    extra += FieldError("maturity", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to disbursedOn.plusDays(1).toString()))
                }
                dayBase = optionalInteger(fields, body, "dayBase", 0, MAX_BASE)?.toInt()
                if (dayBase != null &&
                    dayBase !in BASES
                ) {
                    extra += FieldError("dayBase", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to BASES))
                }
                refuseGiven(body, extra, "termMonths", "fee", "customInstalments")
            } else {
                term = optionalInteger(fields, body, "termMonths", 0, MAX_TERM)?.toInt()
                if (term == null && !present(body, "termMonths")) extra += FieldError("termMonths", FieldErrorCode.REQUIRED)
                method = allowed(fields, extra, "method", INSTALMENT_METHODS, required = true)
                fee = optionalInteger(fields, body, "fee", 1, MAX_CENTS)
                if (method == LoanMethod.PLAN_VARIABLE.name && fee == null && !present(body, "fee")) {
                    extra += FieldError("fee", FieldErrorCode.REQUIRED)
                }
                if (method != null && method != LoanMethod.PLAN_VARIABLE.name && present(body, "fee")) {
                    extra += FieldError("fee", FieldErrorCode.UNKNOWN_FIELD)
                }
                custom = overrides(fields, body, extra, product, term)
                refuseGiven(body, extra, "maturity", "dayBase")
            }
        }
        val other = more(fields, extra)
        AsoHttp.refuse(fields, extra)
        val values =
            LoanSimulationValues(
                product = checkNotNull(product).name,
                amount = checkNotNull(amount),
                disbursedOn = checkNotNull(disbursedOn),
                policy = checkNotNull(policy),
                vehicleNote = note,
                freeRateBps = free,
                termMonths = term,
                method = method,
                fee = fee,
                customInstalments = custom,
                maturity = maturity,
                dayBase = dayBase,
            )
        return values to other
    }

    /** A single payment's method: `UNICO` or absent (then `UNICO`). */
    private fun single(
        fields: JsonBody,
        body: JsonNode?,
        extra: MutableList<FieldError>,
    ): String? {
        if (!present(body, "method")) return LoanMethod.UNICO.name
        return allowed(fields, extra, "method", listOf(LoanMethod.UNICO.name), required = false)
    }

    /** `customInstalments`: from 1 to the term less one, a payment above 0, each number once; any method (BR-ASO-013). */
    private fun overrides(
        fields: JsonBody,
        body: JsonNode?,
        extra: MutableList<FieldError>,
        product: LoanProduct,
        term: Int?,
    ): Map<Int, Long> {
        if (!present(body, "customInstalments")) return emptyMap()
        val items = fields.objects("customInstalments", MAX_OVERRIDES, "number", "payment") ?: return emptyMap()
        // The term's own range is answered later (ASO_TERM_OUT_OF_RANGE); the bound of a number follows a term in range.
        val last = term?.takeIf { it in checkNotNull(product.min)..checkNotNull(product.max) }?.minus(1) ?: MAX_OVERRIDES
        val result = linkedMapOf<Int, Long>()
        items.forEachIndexed { index, item ->
            val number = item.integer("number", 1, last.toLong())?.toInt()
            val payment = item.integer("payment", 1, MAX_CENTS)
            if (number != null && payment != null && result.put(number, payment) != null) {
                extra += FieldError("customInstalments[$index].number", FieldErrorCode.NOT_UNIQUE)
            }
        }
        return result
    }

    /** A field the product or the method does not take, sent with a value, is refused as one the endpoint does not know here. */
    private fun refuseGiven(
        body: JsonNode?,
        extra: MutableList<FieldError>,
        vararg names: String,
    ) {
        names.filter { present(body, it) }.forEach { extra += FieldError(it, FieldErrorCode.UNKNOWN_FIELD) }
    }

    /** A required text among [values]: absent is `REQUIRED`, another value `NOT_ALLOWED_VALUE`. */
    private fun allowed(
        fields: JsonBody,
        extra: MutableList<FieldError>,
        field: String,
        values: List<String>,
        required: Boolean = true,
    ): String? {
        val text = fields.string(field, required = required, maxLength = MAX_CODE)
        if (text != null && text !in values) {
            extra += FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to values))
            return null
        }
        return text
    }

    /** True when the field is in the body with a value (not `null`). */
    private fun present(
        body: JsonNode?,
        field: String,
    ): Boolean = body != null && body.has(field) && !body.get(field).isNull

    /** An integer that may be absent or `null`. */
    private fun optionalInteger(
        fields: JsonBody,
        body: JsonNode?,
        field: String,
        min: Long,
        max: Long,
    ): Long? = if (present(body, field)) fields.integer(field, min, max) else null

    private const val MAX_CODE = 40
    private const val MAX_NOTE = 300
    private const val MAX_CENTS = 1_000_000_000_000L
    private const val MAX_BPS = 10_000L
    private const val MAX_TERM = 1_000L
    private const val MAX_BASE = 1_000L
    private const val MAX_OVERRIDES = 59
    private const val MIN_YEAR = 2000
    private const val MAX_YEAR = 2100
    private val BASES = listOf(365, 360)
    private val PRODUCTS = LoanProduct.entries.map { it.name }
    private val POLICIES = listOf("TARIFARIO", "VEHICULO", "LIBRE")
    private val INSTALMENT_METHODS = LoanProduct.INSTALMENT_METHODS.map { it.name }
}
