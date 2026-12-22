package com.bbacore.inventory.inv

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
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
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-INV-001..006: products, their kardex and the stock page. The inventory book (UC-INV-007) is served by `reporting`. */
@RestController
@Tag(name = "INV")
internal class ProductController(
    private val products: ProductService,
    private val idempotency: Idempotency,
) {
    // UC-INV-001: offset paging, filters q, kind (repeatable), active, low; sortable by code and name.
    private val listSpec =
        ListSpec(
            sortable = setOf("code", "name"),
            defaultSort = listOf(SortKey("code")),
            filters = setOf(Q, KIND, ACTIVE, LOW, CLASS_ID, PURCHASABLE, SELLABLE, CONSUMABLE, ORIGIN),
        )

    // UC-INV-006: offset paging in code order, fixed (no `sort`).
    private val stockSpec =
        ListSpec(sortable = setOf("code"), defaultSort = listOf(SortKey("code")), filters = setOf(Q, BRANCH_ID, LOW, WITH_STOCK))

    @RequiresPermission(InvPermissions.PRODUCT_READ)
    @GetMapping("/api/v1/products")
    @Operation(operationId = "listProducts", summary = "UC-INV-001: List products")
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Code, name, barcode or category",
        schema = Schema(type = "string", maxLength = 50),
    )
    @Parameter(
        name = KIND,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(implementation = ProductKind::class)),
    )
    @Parameter(name = ACTIVE, `in` = ParameterIn.QUERY, schema = Schema(type = "boolean"))
    @Parameter(name = LOW, `in` = ParameterIn.QUERY, description = "Only `true`: low at some branch", schema = Schema(type = "boolean"))
    @Parameter(
        name = CLASS_ID,
        `in` = ParameterIn.QUERY,
        description = "The products on this catalogue node or on a node under it",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(name = PURCHASABLE, `in` = ParameterIn.QUERY, description = "BR-INV-017", schema = Schema(type = "boolean"))
    @Parameter(name = SELLABLE, `in` = ParameterIn.QUERY, description = "BR-INV-017", schema = Schema(type = "boolean"))
    @Parameter(name = CONSUMABLE, `in` = ParameterIn.QUERY, schema = Schema(type = "boolean"))
    @Parameter(
        name = ORIGIN,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(implementation = ProductOrigin::class)),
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
        description = "`code`, `name`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<ProductResponse> {
        val list = listSpec.parse(request.parameterMap)
        val kinds = list.filter(KIND).map { value -> ProductKind.entries.firstOrNull { it.name == value } ?: throw invalid(KIND) }.toSet()

        fun flag(name: String): Boolean? =
            list.filter(name).let { values ->
                when {
                    values.isEmpty() -> null
                    values.size == 1 && values[0] in setOf("true", "false") -> values[0] == "true"
                    else -> throw invalid(name)
                }
            }
        val active = flag(ACTIVE)
        val origins =
            list.filter(ORIGIN).map { value -> ProductOrigin.entries.firstOrNull { it.name == value } ?: throw invalid(ORIGIN) }.toSet()
        val classId =
            list.filter(CLASS_ID).let { values ->
                when {
                    values.isEmpty() -> null
                    values.size == 1 -> JsonBody.parseUuid(values[0]) ?: throw invalid(CLASS_ID)
                    else -> throw invalid(CLASS_ID)
                }
            }
        return products.list(
            list,
            ProductFilter(
                text(list.filter(Q)),
                kinds,
                active,
                low(list.filter(LOW)),
                classId = classId,
                purchasable = flag(PURCHASABLE),
                sellable = flag(SELLABLE),
                consumable = flag(CONSUMABLE),
                origins = origins,
            ),
            session,
        )
    }

    @RequiresPermission(InvPermissions.PRODUCT_READ)
    @GetMapping("/api/v1/products/{id}")
    @Operation(operationId = "getProduct", summary = "UC-INV-002: See a product with its prices and stock")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ProductResponse> = answer(products.get(uuid(id), session))

    @RequiresPermission(InvPermissions.STOCK_READ)
    @GetMapping("/api/v1/products/{id}/movements")
    @Operation(operationId = "listProductMovements", summary = "UC-INV-003: See a product's kardex at a branch")
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = CURSOR, `in` = ParameterIn.QUERY, schema = Schema(type = "string"))
    @Parameter(
        name = SIZE,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    fun movements(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<MovementResponse> {
        val productId = uuid(id)
        val params = Params(request, BRANCH_ID, CURSOR, SIZE)
        val branchId = params.uuid(BRANCH_ID, required = true)
        return products.movements(productId, checkNotNull(branchId), params.one(CURSOR), params.size(), session)
    }

    @RequiresPermission(InvPermissions.PRODUCT_CREATE)
    @PostMapping("/api/v1/products")
    @Operation(
        operationId = "createProduct",
        summary = "UC-INV-004: Create a product",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new product",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = ProductResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ProductRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val values = read(body, create = true)
        return idempotency
            .run(key, "POST", "/api/v1/products", body, session.userId) {
                val created = products.create(values, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "/api/v1/products/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(InvPermissions.PRODUCT_UPDATE)
    @PatchMapping("/api/v1/products/{id}")
    @Operation(operationId = "updateProduct", summary = "UC-INV-005: Change a product")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ProductRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ProductResponse> {
        val productId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(products.update(productId, version, read(body, create = false), session))
    }

    @RequiresPermission(InvPermissions.STOCK_READ)
    @GetMapping("/api/v1/stock")
    @Operation(operationId = "getStock", summary = "UC-INV-006: See the stock of every branch")
    @Parameter(name = Q, `in` = ParameterIn.QUERY, description = "Code or name", schema = Schema(type = "string", maxLength = 50))
    @Parameter(
        name = BRANCH_ID,
        `in` = ParameterIn.QUERY,
        description = "Only this branch's column",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(name = LOW, `in` = ParameterIn.QUERY, description = "Only `true`: low at a branch", schema = Schema(type = "boolean"))
    @Parameter(
        name = WITH_STOCK,
        `in` = ParameterIn.QUERY,
        description = "Only `true`: the products holding stock, at the branch asked for or at any",
        schema = Schema(type = "boolean"),
    )
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    fun stock(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): StockResponse {
        if (request.parameterMap.containsKey("sort")) throw invalid("sort") // the order is fixed
        val list = stockSpec.parse(request.parameterMap)
        val branch = list.filter(BRANCH_ID).let { if (it.size > 1) throw invalid(BRANCH_ID) else it.singleOrNull() }
        val branchId = branch?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }
        val filter =
            ProductFilter(
                text(list.filter(Q)),
                low = low(list.filter(LOW)),
                branchId = branchId,
                withStock = flag(list.filter(WITH_STOCK), WITH_STOCK),
            )
        return products.stock(list, filter, session)
    }

    private fun answer(product: ProductResponse): ResponseEntity<ProductResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(product.version)).body(product)

    /**
     * The product's fields from [body] (UC-INV-004 E2, UC-INV-005 E2). On a create every field is read, an absent optional one
     * taking its default; on a change only the fields sent, and `code` is an unknown field (BR-INV-010; the kind changes while the
     * product has no history, which the service checks under the product's lock).
     */
    private fun read(
        body: JsonNode?,
        create: Boolean,
    ): ProductValues {
        val accepted =
            if (create) {
                arrayOf(CODE, NAME, BARCODE, CATEGORY, KIND, UNIT, MINIMUM, PRICE_TIERS, *CLASS_AND_ACCOUNTS, *CARD)
            } else {
                // Slice 12d (UC-INV-005 as revised): the tiers change only through UC-INV-025, so they are an unknown field here.
                arrayOf(NAME, BARCODE, CATEGORY, KIND, UNIT, MINIMUM, ACTIVE, REVIEW_NOTE, *CLASS_AND_ACCOUNTS, *CARD)
            }
        val fields = JsonBody.of(body, *accepted)
        val extra = mutableListOf<FieldError>()
        // Optional: left out on a family or a subfamily it is generated (BR-INV-018); the service answers REQUIRED otherwise.
        val code = if (create) fields.string(CODE, required = false, maxLength = 30, pattern = CODE_FORMAT) else null
        val name =
            if (create) {
                fields.string(NAME, required = true, maxLength = 200, trim = true, singleLine = true)
            } else {
                fields.patchString(NAME, nullable = false, maxLength = 200, trim = true, singleLine = true)?.value
            }
        val barcode = fields.patchString(BARCODE, nullable = true, maxLength = 50, trim = true, singleLine = true, pattern = BARCODE_FORMAT)
        val category = fields.patchString(CATEGORY, nullable = true, maxLength = 60, trim = true, singleLine = true)
        val kind =
            if (fields.has(KIND)) {
                fields.string(KIND, required = true, maxLength = 20)?.let { value ->
                    ProductKind.entries.firstOrNull { it.name == value }
                        ?: null.also {
                            extra +=
                                FieldError(KIND, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to ProductKind.entries.map { it.name }))
                        }
                }
            } else if (create) {
                ProductKind.PRODUCTO
            } else {
                null
            }
        val unit =
            if (create && !fields.has(UNIT)) {
                DEFAULT_UNIT
            } else {
                fields.patchString(UNIT, nullable = false, maxLength = 20, trim = true, singleLine = true)?.value
            }
        val minimum =
            if (fields.has(MINIMUM)) {
                fields.integer(MINIMUM, 0, MAX_QUANTITY)
            } else if (create) {
                0L
            } else {
                null
            }
        // UC-INV-004 as revised by slice 12d: sent tiers need `sale_price.update` (the service decides); left out, the tier from 0 at 0.
        val tiers =
            if (fields.has(PRICE_TIERS)) {
                fields.priceTiers(PRICE_TIERS, extra)
            } else {
                listOf(PriceTier(0, 0))
            }
        val active = if (create) null else fields.patchBoolean(ACTIVE)
        // Slice 12g (UC-INV-005 A6): the import's review note, rewritten or cleared (`null` or empty); a create takes none.
        val reviewNote =
            if (create) null else fields.patchString(REVIEW_NOTE, nullable = true, maxLength = 500, trim = true, singleLine = true)

        fun id(field: String): Patch<UUID>? =
            if (create) {
                fields.optionalUuid(field)?.let { Patch(it) }
            } else {
                fields.patchUuid(field)?.let { Patch(it.value) }
            }
        val classId = id(CLASS_ID)
        val inventoryAccountId = id(INVENTORY_ACCOUNT)
        val salesAccountId = id(SALES_ACCOUNT)
        val costAccountId = id(COST_ACCOUNT)
        val businessLineId = id(BUSINESS_LINE)
        val mainSupplierId = id(MAIN_SUPPLIER)
        // Slice 12a-2: the origin is required on a create and never cleared on a change; the coverage days are optional.
        val origin =
            if (create || fields.has(ORIGIN)) {
                fields.string(ORIGIN, required = true, maxLength = 20)?.let { value ->
                    ProductOrigin.entries.firstOrNull { it.name == value }
                        ?: null.also {
                            extra +=
                                FieldError(
                                    ORIGIN,
                                    FieldErrorCode.NOT_ALLOWED_VALUE,
                                    mapOf(
                                        "allowed" to ProductOrigin.entries.map { it.name },
                                    ),
                                )
                        }
                }
            } else {
                null
            }
        // BR-INV-017: absent takes the default (the service's, by the kind); `null` is REQUIRED.
        val purchasable = fields.patchBoolean(PURCHASABLE)
        val sellable = fields.patchBoolean(SELLABLE)
        val consumable = fields.patchBoolean(CONSUMABLE)
        val coverageDays =
            when {
                !fields.has(COVERAGE_DAYS) -> if (create) Patch(null) else null
                body?.get(COVERAGE_DAYS)?.isNull == true -> Patch(null)
                else -> Patch(fields.integer(COVERAGE_DAYS, 0, MAX_COVERAGE_DAYS)?.toInt())
            }
        // BR-INV-016 (slice 12c): the purchase presentation and its units, each optional; the service checks the pair.
        val presentation =
            if (fields.has(PURCHASE_PRESENTATION)) {
                fields.string(PURCHASE_PRESENTATION, required = true, maxLength = 20)?.let { value ->
                    PurchasePresentation.entries.firstOrNull { it.name == value }
                        ?: null.also {
                            extra +=
                                FieldError(
                                    PURCHASE_PRESENTATION,
                                    FieldErrorCode.NOT_ALLOWED_VALUE,
                                    mapOf("allowed" to PurchasePresentation.entries.map { it.name }),
                                )
                        }
                }
            } else {
                null
            }
        val units =
            if (fields.has(UNITS_PER_PRESENTATION)) fields.integer(UNITS_PER_PRESENTATION, 1, MAX_UNITS_PER_PRESENTATION)?.toInt() else null
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return ProductValues(
            purchasePresentation = presentation,
            unitsPerPresentation = units,
            code = code,
            name = name,
            barcode = barcode?.let { Patch(it.value) } ?: if (create) Patch(null) else null,
            category = category?.let { Patch(it.value) } ?: if (create) Patch(null) else null,
            kind = kind,
            unit = unit,
            minimum = minimum,
            priceTiers = if (create) tiers else null,
            pricesSent = create && fields.has(PRICE_TIERS),
            active = active,
            classId = classId,
            inventoryAccountId = inventoryAccountId,
            salesAccountId = salesAccountId,
            costAccountId = costAccountId,
            businessLineId = businessLineId,
            origin = origin,
            mainSupplierId = mainSupplierId,
            coverageDays = coverageDays,
            reviewNote = reviewNote?.let { Patch(it.value) },
            purchasable = purchasable,
            sellable = sellable,
            consumable = consumable,
        )
    }

    private fun text(values: List<String>): String? {
        if (values.size > 1) throw invalid(Q)
        return values.singleOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.also {
            if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
        }
    }

    private fun low(values: List<String>): Boolean = flag(values, LOW)

    /** A filter that is only ever `true`: absent is off. */
    private fun flag(
        values: List<String>,
        name: String,
    ): Boolean =
        when {
            values.isEmpty() -> false
            values == listOf("true") -> true
            else -> throw invalid(name)
        }

    /** The query string of an endpoint without ListSpec: only [accepted] names, each at most once. */
    private inner class Params(
        request: HttpServletRequest,
        vararg accepted: String,
    ) {
        private val map: Map<String, Array<String>> = request.parameterMap

        init {
            map.keys
                .sorted()
                .firstOrNull { it !in accepted }
                ?.let { throw invalid(it) }
            map.entries.firstOrNull { it.value.size != 1 }?.let { throw invalid(it.key) }
        }

        fun one(name: String): String? = map[name]?.single()

        fun uuid(
            name: String,
            required: Boolean,
        ): UUID? {
            val text = one(name) ?: return null.also { if (required) throw invalid(name) }
            return JsonBody.parseUuid(text) ?: throw invalid(name)
        }

        fun size(): Int {
            val text = one(SIZE) ?: return ListSpec.DEFAULT_SIZE
            val n = text.toIntOrNull() ?: throw invalid(SIZE)
            if (n !in 1..ListSpec.MAX_SIZE) throw ApiException(GenericErrorCode.PAGE_SIZE_INVALID, mapOf("max" to ListSpec.MAX_SIZE))
            return n
        }
    }

    /** A path id that is not a UUID is a product that does not exist. */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val Q = "q"
        const val KIND = "kind"
        const val ACTIVE = "active"
        const val LOW = "low"
        const val WITH_STOCK = "withStock"
        const val BRANCH_ID = "branchId"
        const val CURSOR = "cursor"
        const val SIZE = "size"
        const val CODE = "code"
        const val NAME = "name"
        const val BARCODE = "barcode"
        const val CATEGORY = "category"
        const val UNIT = "unit"
        const val MINIMUM = "minimum"
        const val PRICE_TIERS = "priceTiers"
        const val CLASS_ID = "classId"
        const val INVENTORY_ACCOUNT = "inventoryAccountId"
        const val SALES_ACCOUNT = "salesAccountId"
        const val COST_ACCOUNT = "costAccountId"
        const val BUSINESS_LINE = "businessLineId"
        val CLASS_AND_ACCOUNTS = arrayOf(CLASS_ID, INVENTORY_ACCOUNT, SALES_ACCOUNT, COST_ACCOUNT, BUSINESS_LINE)
        const val ORIGIN = "origin"
        const val MAIN_SUPPLIER = "mainSupplierId"
        const val COVERAGE_DAYS = "coverageDays"

        const val PURCHASABLE = "purchasable"
        const val SELLABLE = "sellable"
        const val CONSUMABLE = "consumable"

        /** The item card's fields of slice 12a-2. */
        val CARD =
            arrayOf(ORIGIN, MAIN_SUPPLIER, COVERAGE_DAYS, PURCHASABLE, SELLABLE, CONSUMABLE, PURCHASE_PRESENTATION, UNITS_PER_PRESENTATION)
        const val MAX_COVERAGE_DAYS = 999L
        const val PURCHASE_PRESENTATION = "purchasePresentation"
        const val UNITS_PER_PRESENTATION = "unitsPerPresentation"
        const val MAX_UNITS_PER_PRESENTATION = 100_000L
        const val DEFAULT_UNIT = "unidad"
        const val REVIEW_NOTE = "reviewNote"
        const val MAX_Q = 50
        const val MAX_QUANTITY = 999_999_999_999L
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"3\"`"
        val CODE_FORMAT = Regex("^[A-Z0-9][A-Z0-9._-]*$")
        val BARCODE_FORMAT = Regex("^[0-9A-Za-z-]+$")
    }
}

/**
 * BR-INV-006: the tiers of [field] (UC-INV-004, UC-INV-025): at most [MAX_TIERS], each quantity 0 to [MAX_TIER_QUANTITY] and price
 * 0 to [MAX_PRICE] cents, one from 0 and distinct quantities (else `NOT_ALLOWED_VALUE` on the field, added to [extra]); null on any
 * fault.
 */
internal fun JsonBody.priceTiers(
    field: String,
    extra: MutableList<FieldError>,
): List<PriceTier>? =
    objects(field, MAX_TIERS, FROM_QUANTITY, UNIT_PRICE)?.let { items ->
        val read = items.map { it.integer(FROM_QUANTITY, 0, MAX_TIER_QUANTITY) to it.integer(UNIT_PRICE, 0, MAX_PRICE) }
        if (read.any { it.first == null || it.second == null }) {
            null
        } else {
            val tiers = read.map { PriceTier(checkNotNull(it.first), checkNotNull(it.second)) }
            if (tiers.none { it.fromQuantity == 0L } || tiers.map { it.fromQuantity }.toSet().size != tiers.size) {
                null.also { extra += FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE) }
            } else {
                tiers
            }
        }
    }

internal const val MAX_TIERS = 10
internal const val MAX_TIER_QUANTITY = 999_999_999_999L
internal const val MAX_PRICE = 99_999_999_999L
private const val FROM_QUANTITY = "fromQuantity"
private const val UNIT_PRICE = "unitPrice"
