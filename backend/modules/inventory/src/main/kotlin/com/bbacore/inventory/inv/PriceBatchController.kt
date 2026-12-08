package com.bbacore.inventory.inv

import com.bbacore.inventory.api.CostSource
import com.bbacore.inventory.api.MarginPricing
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-INV-041 and UC-INV-042 (T-PRICE stage 2): a price batch's preview and its publication. */
@RestController
@Tag(name = "INV")
internal class PriceBatchController(
    private val batches: PriceBatchService,
    private val idempotency: Idempotency,
) {
    @RequiresPermission(InvPermissions.SALE_PRICE_UPDATE)
    @PostMapping("$PATH/preview")
    @Operation(
        operationId = "previewPriceBatch",
        summary = "UC-INV-041: Preview a price batch: each product's proposed price, margin and light; nothing is written",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PriceBatchPreviewRequest::class))])
    fun preview(
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): PriceBatchPreviewResponse {
        val fields = JsonBody.of(body, BRANCH_ID, METHOD, MARGIN_BP, COST_SOURCE, PRODUCT_IDS, NODE_ID, Q, PRICES)
        val extra = mutableListOf<FieldError>()
        val branchId = fields.optionalUuid(BRANCH_ID)
        val method = fields.string(METHOD, required = true, maxLength = 10, pattern = METHODS)
        val ask =
            if (method == MARGIN) {
                if (fields.has(PRICES)) extra += FieldError(PRICES, FieldErrorCode.NOT_ALLOWED_VALUE)
                val margin = fields.integer(MARGIN_BP, 0, MarginPricing.MAX_MARGIN_BP.toLong())
                val source = fields.string(COST_SOURCE, required = true, maxLength = 20, pattern = SOURCES)
                if (margin != null && source != null) MarginAsk(margin.toInt(), CostSource.valueOf(source)) else null
            } else {
                listOf(
                    MARGIN_BP,
                    COST_SOURCE,
                ).filter { fields.has(it) }.forEach { extra += FieldError(it, FieldErrorCode.NOT_ALLOWED_VALUE) }
                null
            }
        val ids = uuids(body, PRODUCT_IDS, extra)
        val nodeId = fields.optionalUuid(NODE_ID)
        val q =
            fields.string(Q, required = false, maxLength = MAX_Q, trim = true, singleLine = true)
        if (ids != null &&
            (fields.has(NODE_ID) && nodeId != null || q != null)
        ) {
            extra += FieldError(PRODUCT_IDS, FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        if (ids == null &&
            nodeId == null &&
            q == null &&
            !fields.has(PRODUCT_IDS)
        ) {
            extra += FieldError(PRODUCT_IDS, FieldErrorCode.REQUIRED)
        }
        val typed = mutableMapOf<UUID, Long>()
        if (method != MARGIN && fields.has(PRICES) && body?.get(PRICES)?.isNull != true) {
            fields.objects(PRICES, PriceBatchService.MAX_LINES, PRODUCT_ID, UNIT_PRICE)?.forEachIndexed { index, line ->
                val id = line.uuid(PRODUCT_ID)
                val price = line.integer(UNIT_PRICE, 1, PricingService.MAX_PRICE)
                if (id != null && price != null) {
                    if (typed.put(id, price) != null) extra += FieldError("$PRICES[$index].$PRODUCT_ID", FieldErrorCode.NOT_ALLOWED_VALUE)
                }
            }
        }
        validate(fields, extra)
        return batches.preview(
            branchId,
            BatchSelection(ids, nodeId, q),
            if (method == MARGIN) PriceMethod.MARGIN else PriceMethod.TYPED,
            ask,
            typed,
            session,
        )
    }

    @RequiresPermission(InvPermissions.SALE_PRICE_UPDATE)
    @PostMapping(PATH)
    @Operation(
        operationId = "publishPriceBatch",
        summary = "UC-INV-042: Publish a price batch: every line's price, one reason, all or none, numbered MP",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The batch as published (a replay: as it was committed)",
                headers = [Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = PriceBatchResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PriceBatchRequest::class))])
    fun publish(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, BRANCH_ID, REASON, CONFIRM, LINES)
        val extra = mutableListOf<FieldError>()
        val branchId = fields.optionalUuid(BRANCH_ID)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true, minLength = MIN_REASON)
        val confirm = fields.patchBoolean(CONFIRM) ?: false
        val seen = mutableSetOf<UUID>()
        val lines =
            fields.objects(LINES, PriceBatchService.MAX_LINES, *LINE_FIELDS)?.let { list ->
                if (list.isEmpty()) extra += FieldError(LINES, FieldErrorCode.TOO_SHORT, mapOf("min" to 1))
                list.mapIndexedNotNull { index, line ->
                    val id = line.uuid(PRODUCT_ID)
                    val version = line.integer(VERSION, 0, Long.MAX_VALUE)
                    val method = line.string(METHOD, required = false, maxLength = 10, pattern = METHODS)
                    val ask =
                        if (method == MARGIN) {
                            if (line.has(UNIT_PRICE)) extra += FieldError("$LINES[$index].$UNIT_PRICE", FieldErrorCode.NOT_ALLOWED_VALUE)
                            val margin = line.integer(MARGIN_BP, 0, MarginPricing.MAX_MARGIN_BP.toLong())
                            val source = line.string(COST_SOURCE, required = true, maxLength = 20, pattern = SOURCES)
                            if (margin != null && source != null) MarginAsk(margin.toInt(), CostSource.valueOf(source)) else null
                        } else {
                            listOf(MARGIN_BP, COST_SOURCE).filter { line.has(it) }.forEach {
                                extra += FieldError("$LINES[$index].$it", FieldErrorCode.NOT_ALLOWED_VALUE)
                            }
                            null
                        }
                    val price = if (method == MARGIN) null else line.integer(UNIT_PRICE, 1, PricingService.MAX_PRICE)
                    if (id != null && !seen.add(id)) extra += FieldError("$LINES[$index].$PRODUCT_ID", FieldErrorCode.NOT_ALLOWED_VALUE)
                    if (id != null && version != null && (ask != null || price != null)) BatchLineAsk(id, version, price, ask) else null
                }
            }
        validate(fields, extra)
        val stored =
            idempotency.run(key, "POST", PATH, body, session.userId) {
                val batch = batches.publish(branchId, checkNotNull(reason), confirm, checkNotNull(lines), session)
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to
                            "/api/v1/price-changes?batchNumber=${URLEncoder.encode(batch.number, StandardCharsets.UTF_8)}",
                    ),
                    batch,
                )
            }
        return stored.toResponseEntity()
    }

    /** An optional array of ids: not an array, or an item not a UUID, is `INVALID_FORMAT`; empty `TOO_SHORT`; above 500 `TOO_LONG`. */
    private fun uuids(
        body: JsonNode?,
        field: String,
        extra: MutableList<FieldError>,
    ): List<UUID>? {
        val value = body?.get(field) ?: return null
        if (value.isNull) return null
        if (!value.isArray) return null.also { extra += FieldError(field, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "array")) }
        if (value.size() > PriceBatchService.MAX_LINES) {
            return null.also { extra += FieldError(field, FieldErrorCode.TOO_LONG, mapOf("max" to PriceBatchService.MAX_LINES)) }
        }
        if (value.isEmpty) return null.also { extra += FieldError(field, FieldErrorCode.TOO_SHORT, mapOf("min" to 1)) }
        val ids = mutableListOf<UUID>()
        value.forEachIndexed { index, item ->
            val id = if (item.isString) JsonBody.parseUuid(item.stringValue()) else null
            when {
                id == null -> extra += FieldError("$field[$index]", FieldErrorCode.INVALID_FORMAT, mapOf("format" to "uuid"))
                id in ids -> extra += FieldError("$field[$index]", FieldErrorCode.NOT_ALLOWED_VALUE)
                else -> ids += id
            }
        }
        return ids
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

    private companion object {
        const val PATH = "/api/v1/price-batches"
        const val BRANCH_ID = "branchId"
        const val METHOD = "method"
        const val MARGIN = "MARGIN"
        const val MARGIN_BP = "marginBp"
        const val COST_SOURCE = "costSource"
        const val PRODUCT_IDS = "productIds"
        const val PRODUCT_ID = "productId"
        const val NODE_ID = "nodeId"
        const val Q = "q"
        const val PRICES = "prices"
        const val UNIT_PRICE = "unitPrice"
        const val VERSION = "version"
        const val REASON = "reason"
        const val CONFIRM = "confirmBelowCost"
        const val LINES = "lines"
        val LINE_FIELDS = arrayOf(PRODUCT_ID, VERSION, METHOD, UNIT_PRICE, MARGIN_BP, COST_SOURCE)
        val METHODS = Regex("^(TYPED|MARGIN)$")
        val SOURCES = Regex("^(AVERAGE|LAST_PURCHASE)$")
        const val MIN_REASON = 5
        const val MAX_REASON = 200
        const val MAX_Q = 50
    }
}
