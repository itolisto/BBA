package com.bbacore.sales.quote

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.sal.SalPermissions
import com.bbacore.sales.sal.SaleMoney
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-SAL-020..024: quotes (BR-SAL-030). Written under `sale.create`, read under `sale.read` (the approved 15a list). */
@RestController
@Tag(name = "SAL")
internal class QuoteController(
    private val quotes: QuoteService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-SAL-020: offset paging, default `-quoteDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("quoteDate", "number", "total"),
            defaultSort = listOf(SortKey("quoteDate", descending = true)),
            filters = setOf(STATUS, CUSTOMER_ID, FROM, TO, Q),
        )

    @RequiresPermission(SalPermissions.SALE_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listQuotes", summary = "UC-SAL-020: List quotes")
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "The state as read (BR-SAL-030); several allowed",
        array = ArraySchema(schema = Schema(implementation = QuoteStatus::class)),
    )
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Quote date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Quote date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the COT number, or of the prospect's name (any case and accents) or NIT",
        schema = Schema(type = "string", maxLength = MAX_Q),
    )
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`quoteDate`, `number`, `total`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<QuoteResponse> {
        val list = listSpec.parse(request.parameterMap)
        val statuses = list.filter(STATUS).map { value -> QuoteStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val customer = single(list, CUSTOMER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(CUSTOMER_ID) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        return quotes.list(list, QuoteFilter(statuses, customer, from, to, q))
    }

    @RequiresPermission(SalPermissions.SALE_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getQuote", summary = "UC-SAL-021: See a quote")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<QuoteResponse> = answer(quotes.get(uuid(id)))

    @RequiresPermission(SalPermissions.SALE_CREATE)
    @PostMapping(PATH)
    @Operation(
        operationId = "createQuote",
        summary = "UC-SAL-022: Create a quote for a customer or a prospect",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The quote created",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = QuoteResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = QuoteRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parseCreate(body)
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created = quotes.create(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(SalPermissions.SALE_CREATE)
    @PatchMapping("$PATH/{id}")
    @Operation(operationId = "updateQuote", summary = "UC-SAL-023: Change an open quote; its lines are replaced whole")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = QuotePatchRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<QuoteResponse> {
        val quoteId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(quotes.update(quoteId, version, parsePatch(body), session))
    }

    @RequiresPermission(SalPermissions.SALE_CREATE)
    @PostMapping("$PATH/{id}/cancel")
    @Operation(operationId = "cancelQuote", summary = "UC-SAL-024: Cancel an open quote, with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CancelQuoteRequest::class))])
    fun cancel(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<QuoteResponse> {
        val quoteId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate()
        return answer(quotes.cancel(quoteId, version, checkNotNull(reason), session))
    }

    // ---- parsing ------------------------------------------------------------------------------------------------------------------

    private fun parseCreate(body: JsonNode?): QuoteCommand {
        val fields = JsonBody.of(body, *ACCEPTED)
        val extra = mutableListOf<FieldError>()
        val quoteDate = fields.date(QUOTE_DATE)?.let { checkDate(it, extra) }
        val validity = optionalInteger(body?.get(VALIDITY_DAYS), VALIDITY_DAYS, 1, MAX_VALIDITY, extra)?.toInt() ?: DEFAULT_VALIDITY
        val party = party(fields, body, extra, required = true)
        val branch = fields.uuid(BRANCH_ID)
        val discount = optionalInteger(body?.get(DISCOUNT), DISCOUNT, 0, MAX_TOTAL, extra) ?: 0L
        currency(body, extra)
        val notes = fields.string(NOTES, required = false, maxLength = MAX_NOTES, trim = true)
        val lines = lines(fields, body, discount, extra)
        finish(fields, extra)
        return QuoteCommand(
            quoteDate = checkNotNull(quoteDate),
            validityDays = validity,
            customerId = party?.first,
            prospect = party?.second,
            branchId = checkNotNull(branch),
            discount = discount,
            notes = notes,
            lines = checkNotNull(lines),
        )
    }

    private fun parsePatch(body: JsonNode?): QuotePatch {
        val fields = JsonBody.of(body, *ACCEPTED)
        val extra = mutableListOf<FieldError>()
        val quoteDate = if (fields.has(QUOTE_DATE)) fields.date(QUOTE_DATE)?.let { checkDate(it, extra) } else null
        val validity =
            if (fields.has(VALIDITY_DAYS)) {
                integer(body?.get(VALIDITY_DAYS), VALIDITY_DAYS, 1, MAX_VALIDITY, extra)?.toInt()
            } else {
                null
            }
        val party = if (fields.has(CUSTOMER_ID) || fields.has(PROSPECT)) party(fields, body, extra, required = true) else null
        val branch = if (fields.has(BRANCH_ID)) fields.uuid(BRANCH_ID) else null
        val discount = if (fields.has(DISCOUNT)) integer(body?.get(DISCOUNT), DISCOUNT, 0, MAX_TOTAL, extra) else null
        currency(body, extra)
        val notes = fields.patchString(NOTES, nullable = true, maxLength = MAX_NOTES, trim = true)
        val lines = if (fields.has(LINES)) lines(fields, body, discount ?: 0L, extra, checkDiscount = discount != null) else null
        finish(fields, extra)
        return QuotePatch(
            quoteDate = quoteDate,
            validityDays = validity,
            party = party,
            branchId = branch,
            discount = discount,
            notes = notes?.let { it.value to Unit },
            lines = lines,
        )
    }

    /** BR-SAL-030: not after today, not before the first IVA rate on record. */
    private fun checkDate(
        date: LocalDate,
        extra: MutableList<FieldError>,
    ): LocalDate? {
        val today = BusinessDate.today(clock)
        return when {
            date.isAfter(today) ->
                null.also {
                    extra +=
                        FieldError(QUOTE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                }
            date.isBefore(MIN_DATE) ->
                null.also { extra += FieldError(QUOTE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_DATE.toString())) }
            else -> date
        }
    }

    /**
     * Exactly one of `customerId` and `prospect` (BR-SAL-030): neither is `customerId` `REQUIRED`, both is `prospect`
     * `NOT_ALLOWED_VALUE`. A prospect's NIT is normalised as a customer's; one that is not a NIT is `INVALID_FORMAT`.
     */
    private fun party(
        fields: JsonBody,
        body: JsonNode?,
        extra: MutableList<FieldError>,
        required: Boolean,
    ): Pair<UUID?, Prospect?>? {
        val customer = fields.optionalUuid(CUSTOMER_ID)
        val sent = body?.get(PROSPECT)?.takeUnless { it.isNull }
        val prospect =
            sent?.let {
                fields.nested(PROSPECT, NAME, NIT, CONTACT)?.let { p ->
                    val name = p.string(NAME, required = true, maxLength = MAX_NAME, trim = true, singleLine = true)
                    val nitText = p.string(NIT, required = false, maxLength = MAX_NIT_TEXT, trim = true, singleLine = true)
                    val nit =
                        nitText?.let { text ->
                            parseNit(text) ?: null.also { extra += FieldError("$PROSPECT.$NIT", FieldErrorCode.INVALID_FORMAT) }
                        }
                    val contact = p.string(CONTACT, required = false, maxLength = MAX_NAME, trim = true, singleLine = true)
                    name?.let { Prospect(it, nit, contact) }
                }
            }
        val customerSent = body?.get(CUSTOMER_ID)?.takeUnless { it.isNull } != null
        return when {
            customerSent && sent != null -> null.also { extra += FieldError(PROSPECT, FieldErrorCode.NOT_ALLOWED_VALUE) }
            !customerSent && sent == null -> null.also { if (required) extra += FieldError(CUSTOMER_ID, FieldErrorCode.REQUIRED) }
            customer != null -> customer to null
            prospect != null -> null to prospect
            else -> null
        }
    }

    private fun currency(
        body: JsonNode?,
        extra: MutableList<FieldError>,
    ) {
        body?.get(CURRENCY)?.takeUnless { it.isNull }?.let {
            if (!it.isString || it.stringValue() != GTQ) {
                extra += FieldError(CURRENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(GTQ)))
            }
        }
    }

    /** 1 to 50 lines: an empty list and one of more than 50 are both `OUT_OF_RANGE` on `lines`, as a sale's (UC-SAL-003). */
    private fun lines(
        fields: JsonBody,
        body: JsonNode?,
        discount: Long,
        extra: MutableList<FieldError>,
        checkDiscount: Boolean = true,
    ): List<QuoteLineCommand>? {
        val raw = body?.get(LINES)
        val lines =
            if (raw != null && raw.isArray && raw.size() > MAX_LINES) {
                extra += linesOutOfRange()
                null
            } else {
                fields.objects(LINES, MAX_LINES, PRODUCT_ID, DESCRIPTION, QUANTITY, UNIT_PRICE)?.also {
                    if (it.isEmpty()) extra += linesOutOfRange()
                }
            }
        val parsed =
            lines?.mapIndexed { index, line ->
                val path = "$LINES[$index]"
                val product = line.uuid(PRODUCT_ID)
                val description = line.string(DESCRIPTION, required = false, maxLength = MAX_DESCRIPTION, trim = true, singleLine = true)
                val quantity = line.integer(QUANTITY, 1, MAX_QUANTITY)
                val unitPrice = optionalInteger(raw?.get(index)?.get(UNIT_PRICE), "$path.$UNIT_PRICE", 1, MAX_UNIT_PRICE, extra)
                if (quantity != null &&
                    unitPrice != null &&
                    SaleMoney.amountOf(quantity, unitPrice).toLong() !in 1..QuoteService.MAX_AMOUNT
                ) {
                    extra += FieldError(path, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to QuoteService.MAX_AMOUNT))
                }
                if (product != null && quantity != null) QuoteLineCommand(product, description, quantity, unitPrice) else null
            }
        // The discount against the subtotal when every price is sent; the service checks it again with the list prices.
        val complete = parsed?.takeIf { all -> all.isNotEmpty() && all.all { it?.unitPrice != null } }?.map { checkNotNull(it) }
        if (checkDiscount && complete != null && extra.none { it.field.startsWith(LINES) }) {
            val subtotal = complete.sumOf { SaleMoney.amountOf(it.quantity, checkNotNull(it.unitPrice)).toLong() }
            if (discount > subtotal) {
                extra += FieldError(DISCOUNT, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to subtotal))
            } else if (discount == subtotal) {
                extra += FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1)) // a total of 0
            }
        }
        return parsed?.takeIf { all -> all.all { it != null } }?.map { checkNotNull(it) }
    }

    private fun finish(
        fields: JsonBody,
        extra: List<FieldError>,
    ) {
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
    }

    /** An integer that may be absent (null). */
    private fun optionalInteger(
        value: JsonNode?,
        path: String,
        min: Long,
        max: Long,
        extra: MutableList<FieldError>,
    ): Long? = if (value == null || value.isNull) null else integer(value, path, min, max, extra)

    /** An integer sent in a patch: `null` is `REQUIRED` (the column cannot be empty). */
    private fun integer(
        value: JsonNode?,
        path: String,
        min: Long,
        max: Long,
        extra: MutableList<FieldError>,
    ): Long? =
        when {
            value == null || value.isNull -> null.also { extra += FieldError(path, FieldErrorCode.REQUIRED) }
            !value.isIntegralNumber || !value.canConvertToLong() ->
                null.also { extra += FieldError(path, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "integer")) }
            value.longValue() !in min..max ->
                null.also {
                    extra +=
                        FieldError(path, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to min, "max" to max))
                }
            else -> value.longValue()
        }

    private fun linesOutOfRange() = FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES))

    private fun single(
        list: ListRequest,
        name: String,
    ): String? =
        list.filter(name).let {
            if (it.size > 1) throw invalid(name)
            it.firstOrNull()
        }

    private fun date(
        list: ListRequest,
        name: String,
    ): LocalDate? =
        single(list, name)?.let {
            if (!DATE_FORMAT.matches(it)) throw invalid(name)
            runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
        }

    private fun answer(quote: QuoteResponse): ResponseEntity<QuoteResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(quote.version)).body(quote)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        /** BR-SAL-030: the first date with an IVA rate on record (`tax.api.TaxRates`). */
        val MIN_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        private val NIT_FORMAT = Regex("^[1-9][0-9]{0,11}[0-9K]$")

        /** A customer's NIT as stored (partners' rule, copied: punctuation goes, any letter but a final K is refused). */
        fun parseNit(text: String): String? {
            val characters = text.uppercase().filter { it.isDigit() || it == 'K' }
            if (characters.length != text.count { it.isLetterOrDigit() }) return null
            return characters.trimStart('0').takeIf { NIT_FORMAT.matches(it) }
        }

        const val PATH = "/api/v1/quotes"
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"1\"`"
        const val STATUS = "status"
        const val CUSTOMER_ID = "customerId"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val QUOTE_DATE = "quoteDate"
        const val VALIDITY_DAYS = "validityDays"
        const val PROSPECT = "prospect"
        const val NAME = "name"
        const val NIT = "nit"
        const val CONTACT = "contact"
        const val BRANCH_ID = "branchId"
        const val DISCOUNT = "discount"
        const val CURRENCY = "currency"
        const val NOTES = "notes"
        const val LINES = "lines"
        const val PRODUCT_ID = "productId"
        const val DESCRIPTION = "description"
        const val QUANTITY = "quantity"
        const val UNIT_PRICE = "unitPrice"
        const val REASON = "reason"
        const val GTQ = "GTQ"
        val ACCEPTED = arrayOf(QUOTE_DATE, VALIDITY_DAYS, CUSTOMER_ID, PROSPECT, BRANCH_ID, DISCOUNT, CURRENCY, NOTES, LINES)
        const val MAX_Q = 50
        const val MAX_NAME = 200
        const val MAX_NIT_TEXT = 20
        const val MAX_NOTES = 500
        const val MAX_REASON = 500
        const val MAX_DESCRIPTION = 200
        const val MAX_LINES = 50
        const val MAX_VALIDITY = 365L
        const val DEFAULT_VALIDITY = 15
        const val MAX_QUANTITY = 1_000_000_000L
        const val MAX_UNIT_PRICE = 1_000_000_000_000L
        const val MAX_TOTAL = 50_000_000_000_000L
    }
}
