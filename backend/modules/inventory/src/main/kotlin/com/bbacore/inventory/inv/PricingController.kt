package com.bbacore.inventory.inv

import com.bbacore.inventory.api.CostSource
import com.bbacore.inventory.api.DiscountSegment
import com.bbacore.inventory.api.MarginPricing
import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-INV-023..028 (slice 12d): prices per branch, base and tier prices, their history and the associate rate. */
@RestController
@Tag(name = "INV")
internal class PricingController(
    private val pricing: PricingService,
) {
    // UC-INV-023: offset paging, the branch required, `q` optional, sortable by code (default) and name.
    private val priceListSpec =
        ListSpec(sortable = setOf(CODE, NAME), defaultSort = listOf(SortKey(CODE)), filters = setOf(BRANCH_ID, Q))

    // UC-INV-026: offset paging, newest first; filters product, branch (or `BASE`), from and to.
    private val historySpec =
        ListSpec(
            sortable = setOf(CHANGED_AT),
            defaultSort = listOf(SortKey(CHANGED_AT, descending = true)),
            filters = setOf(PRODUCT_ID, BRANCH_ID, FROM, TO, BATCH_NUMBER),
        )

    @RequiresPermission(InvPermissions.PRODUCT_READ)
    @GetMapping("/api/v1/sale-prices")
    @Operation(operationId = "listSalePrices", summary = "UC-INV-023: See a branch's price list and margins")
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = Q, `in` = ParameterIn.QUERY, description = "Code, name or barcode", schema = Schema(type = "string", maxLength = 50))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`code`, `name`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun priceList(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): SalePriceListResponse {
        val list = priceListSpec.parse(request.parameterMap)
        val branch = list.filter(BRANCH_ID).singleOrNull()?.let { JsonBody.parseUuid(it) } ?: throw invalid(BRANCH_ID)
        val q = list.filter(Q)
        if (q.size > 1) throw invalid(Q)
        val text =
            q.singleOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.also {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
            }
        return pricing.priceList(branch, text, list, session)
    }

    @RequiresPermission(InvPermissions.SALE_PRICE_UPDATE)
    @PutMapping("/api/v1/products/{id}/branch-prices/{branchId}")
    @Operation(operationId = "setBranchPrice", summary = "UC-INV-024: Set or remove a product's price at a branch")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BranchPriceRequest::class))])
    fun setBranchPrice(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable branchId: String,
        @Parameter(description = "The branch price's version, quoted; `\"0\"` when the branch has none", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BranchPriceResponse> {
        val productId = uuid(id)
        val branch = uuid(branchId)
        val fields = JsonBody.of(body, METHOD, UNIT_PRICE, MARGIN_BP, COST_SOURCE, REASON, CONFIRM)
        val extra = mutableListOf<FieldError>()
        val ask = margin(fields, body, extra, UNIT_PRICE)
        val marginMethod = body?.get(METHOD)?.let { it.isString && it.stringValue() == MARGIN } == true
        // TYPED: absent is REQUIRED; `null` removes the branch's price.
        val price =
            when {
                marginMethod -> null
                body?.get(UNIT_PRICE)?.isNull == true -> null
                else -> fields.integer(UNIT_PRICE, 1, MAX_PRICE)
            }
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true, minLength = MIN_REASON)
        val confirm = fields.patchBoolean(CONFIRM) ?: false
        validate(fields, extra)
        val version = IfMatch.parse(ifMatch)
        val saved = pricing.setBranchPrice(productId, branch, version, price, ask, checkNotNull(reason), confirm, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    @RequiresPermission(InvPermissions.SALE_PRICE_UPDATE)
    @PutMapping("/api/v1/products/{id}/price-tiers")
    @Operation(operationId = "setPriceTiers", summary = "UC-INV-025: Change a product's base and tier prices")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PriceTiersRequest::class))])
    fun setTiers(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The product's version, quoted", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ProductResponse> {
        val productId = uuid(id)
        val fields = JsonBody.of(body, METHOD, PRICE_TIERS, MARGIN_BP, COST_SOURCE, REASON, CONFIRM)
        val extra = mutableListOf<FieldError>()
        val ask = margin(fields, body, extra, PRICE_TIERS)
        val marginMethod = body?.get(METHOD)?.let { it.isString && it.stringValue() == MARGIN } == true
        val tiers = if (marginMethod) null else fields.priceTiers(PRICE_TIERS, extra)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true, minLength = MIN_REASON)
        val confirm = fields.patchBoolean(CONFIRM) ?: false
        validate(fields, extra)
        val version = IfMatch.parse(ifMatch)
        val saved = pricing.setTiers(productId, version, tiers, ask, checkNotNull(reason), confirm, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    @RequiresPermission(InvPermissions.PRODUCT_READ)
    @GetMapping("/api/v1/price-changes")
    @Operation(operationId = "listPriceChanges", summary = "UC-INV-026: See the price history")
    @Parameter(name = PRODUCT_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = BRANCH_ID,
        `in` = ParameterIn.QUERY,
        description = "A branch's id, or `BASE` for the base and tier changes",
        schema = Schema(type = "string"),
    )
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "First day, Guatemala",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = TO, `in` = ParameterIn.QUERY, description = "Last day, Guatemala", schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = BATCH_NUMBER,
        `in` = ParameterIn.QUERY,
        description = "A batch's number, `MP-YYYY-NNNNNN`: its rows only",
        schema = Schema(type = "string", pattern = "^MP-[0-9]{4}-[0-9]{6,7}$"),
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
        description = "`changedAt`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun history(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<PriceChangeResponse> {
        val list = historySpec.parse(request.parameterMap)
        val product = one(list.filter(PRODUCT_ID), PRODUCT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(PRODUCT_ID) }
        val branchText = one(list.filter(BRANCH_ID), BRANCH_ID)
        val base = branchText == BASE
        val branch = if (base) null else branchText?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }
        val from = one(list.filter(FROM), FROM)?.let { date(it, FROM) }
        val to = one(list.filter(TO), TO)?.let { date(it, TO) }
        if (from != null && to != null && from.isAfter(to)) throw invalid(TO)
        val batch = one(list.filter(BATCH_NUMBER), BATCH_NUMBER)?.also { if (!BATCH.matches(it)) throw invalid(BATCH_NUMBER) }
        return pricing.history(PriceChangeFilter(product, branch, base, from, to, batch), list, session)
    }

    @RequiresPermission(InvPermissions.PRODUCT_READ)
    @GetMapping(SETTINGS)
    @Operation(operationId = "getPriceSettings", summary = "UC-INV-027: See the pricing settings")
    fun settings(request: HttpServletRequest): ResponseEntity<PriceSettingsResponse> {
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw invalid(it) }
        val found = pricing.settings()
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(found.version)).body(found)
    }

    @RequiresPermission(InvPermissions.SALE_PRICE_UPDATE)
    @PatchMapping(SETTINGS)
    @Operation(operationId = "updatePriceSettings", summary = "UC-INV-028: Change one segment's discount rate")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PriceSettingsRequest::class))])
    fun changeSettings(
        @Parameter(description = "The settings' version as UC-INV-027 gave it, quoted; `\"0\"` when never set", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PriceSettingsResponse> {
        val fields = JsonBody.of(body, SEGMENT, RATE_BP, REASON)
        val segment = fields.string(SEGMENT, required = true, maxLength = 20, pattern = SEGMENTS)
        val rate = fields.integer(RATE_BP, 0, PricingService.MAX_RATE.toLong())
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true, minLength = MIN_REASON)
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        val saved =
            pricing.changeSettings(
                version,
                DiscountSegment.valueOf(checkNotNull(segment)),
                checkNotNull(rate).toInt(),
                checkNotNull(reason),
                session,
            )
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    /**
     * BR-INV-040: `method` (`TYPED`, the default, or `MARGIN`); with `MARGIN`, `marginBp` (0 to 9 999) and `costSource` are
     * required and [typedField] is refused (`NOT_ALLOWED_VALUE`); with `TYPED`, the two are refused. Null for a typed price.
     */
    private fun margin(
        fields: JsonBody,
        body: JsonNode?,
        extra: MutableList<FieldError>,
        typedField: String,
    ): MarginAsk? {
        val method = fields.string(METHOD, required = false, maxLength = 10, pattern = METHODS)
        if (method != MARGIN) {
            if (method == null && fields.has(METHOD) && body?.get(METHOD)?.isNull != true) return null // INVALID_FORMAT already
            listOf(MARGIN_BP, COST_SOURCE).filter { fields.has(it) }.forEach { extra += FieldError(it, FieldErrorCode.NOT_ALLOWED_VALUE) }
            return null
        }
        if (fields.has(typedField)) extra += FieldError(typedField, FieldErrorCode.NOT_ALLOWED_VALUE)
        val margin = fields.integer(MARGIN_BP, 0, MarginPricing.MAX_MARGIN_BP.toLong())
        val source = fields.string(COST_SOURCE, required = true, maxLength = 20, pattern = SOURCES)
        return if (margin != null && source != null) MarginAsk(margin.toInt(), CostSource.valueOf(source)) else null
    }

    private fun validate(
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

    private fun one(
        values: List<String>,
        name: String,
    ): String? {
        if (values.size > 1) throw invalid(name)
        return values.singleOrNull()
    }

    private fun date(
        text: String,
        name: String,
    ): LocalDate = if (DATE.matches(text)) runCatching { LocalDate.parse(text) }.getOrNull() ?: throw invalid(name) else throw invalid(name)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val SETTINGS = "/api/v1/price-settings"
        const val Q = "q"
        const val CODE = "code"
        const val NAME = "name"
        const val BRANCH_ID = "branchId"
        const val PRODUCT_ID = "productId"
        const val FROM = "from"
        const val TO = "to"
        const val BASE = "BASE"
        const val CHANGED_AT = "changedAt"
        const val BATCH_NUMBER = "batchNumber"
        val BATCH = Regex("^MP-[0-9]{4}-[0-9]{6,7}$")
        const val UNIT_PRICE = "unitPrice"
        const val METHOD = "method"
        const val MARGIN = "MARGIN"
        const val MARGIN_BP = "marginBp"
        const val COST_SOURCE = "costSource"
        val METHODS = Regex("^(TYPED|MARGIN)$")
        val SOURCES = Regex("^(AVERAGE|LAST_PURCHASE)$")
        const val PRICE_TIERS = "priceTiers"
        const val REASON = "reason"
        const val CONFIRM = "confirmBelowCost"
        const val SEGMENT = "segment"
        const val RATE_BP = "rateBp"
        val SEGMENTS = Regex("^(SOCIO|EMPLEADO|INSTITUCIONAL)$")
        const val MIN_REASON = 5
        const val MAX_REASON = 200
        const val MAX_Q = 50
        val DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
