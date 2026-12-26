package com.bbacore.sales.sal

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.AccessErrorCode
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
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.tax.api.SalesParameters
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

@RestController
@Tag(name = "SAL")
internal class SaleController(
    private val sales: SaleService,
    private val fel: SaleFel,
    private val idempotency: Idempotency,
    private val parameters: SalesParameters,
    private val clock: Clock,
) {
    // UC-SAL-001: offset paging, default `-saleDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("saleDate", "number", "total", "dueDate"),
            defaultSort = listOf(SortKey("saleDate", descending = true)),
            filters = setOf(CUSTOMER_ID, STATUS, FEL_STATUS, CONDITION, BRANCH_ID, FROM, TO, Q, OPEN, CREDITABLE, QUOTE_ID),
        )

    @RequiresPermission(SalPermissions.SALE_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listSales", summary = "UC-SAL-001: List sales")
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = SaleStatus::class)))
    @Parameter(name = FEL_STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = FelStatus::class)))
    @Parameter(name = CONDITION, `in` = ParameterIn.QUERY, schema = Schema(implementation = SaleCondition::class))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Sale date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = TO, `in` = ParameterIn.QUERY, description = "Sale date, inclusive", schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description =
            "Part of the VTA number, the DTE's series or number (\"series-number\" too), the receiver's name (any case and accents) or " +
                "NIT; or the DTE's whole authorisation number (a UUID)",
        schema = Schema(type = "string", maxLength = MAX_Q),
    )
    @Parameter(
        name = OPEN,
        `in` = ParameterIn.QUERY,
        description =
            "`true`: the credit sales with a balance above 0 (\"Con saldo\"), a voided one that owes again among them; `false`: the others",
        schema = Schema(type = "boolean"),
    )
    @Parameter(
        name = CREDITABLE,
        `in` = ParameterIn.QUERY,
        description =
            "`true`: the certified credit sales a further credit note can still take from, paid ones included (`creditNoteAvailable` " +
                "above 0); `false`: the others",
        schema = Schema(type = "boolean"),
    )
    @Parameter(
        name = QUOTE_ID,
        `in` = ParameterIn.QUERY,
        description = "15a: the sales that name this quote",
        schema = Schema(type = "string", format = "uuid"),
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
        description = "`saleDate`, `number`, `total`, `dueDate`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<SaleResponse> {
        val list = listSpec.parse(request.parameterMap)
        val customer = single(list, CUSTOMER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(CUSTOMER_ID) }
        val statuses = list.filter(STATUS).map { value -> SaleStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val felStatuses =
            list.filter(FEL_STATUS).map { value -> FelStatus.entries.firstOrNull { it.name == value } ?: throw invalid(FEL_STATUS) }
        val condition =
            single(list, CONDITION)?.let { value -> SaleCondition.entries.firstOrNull { it.name == value } ?: throw invalid(CONDITION) }
        val branch = single(list, BRANCH_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        val open =
            single(list, OPEN)?.let {
                when (it) {
                    "true" -> true
                    "false" -> false
                    else -> throw invalid(OPEN)
                }
            }
        val creditable =
            single(list, CREDITABLE)?.let {
                when (it) {
                    "true" -> true
                    "false" -> false
                    else -> throw invalid(CREDITABLE)
                }
            }
        val quote = single(list, QUOTE_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(QUOTE_ID) }
        return sales.list(
            list,
            SaleFilter(customer, statuses, felStatuses, condition, branch, from, to, q, open, quote, creditable),
            session.permissions,
        )
    }

    @RequiresPermission(SalPermissions.SALE_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getSale", summary = "UC-SAL-002: See a sale")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SaleResponse> = answer(sales.get(uuid(id), session.permissions))

    @RequiresPermission(SalPermissions.SALE_CREATE)
    @PostMapping(PATH)
    @Operation(
        operationId = "issueSale",
        summary = "UC-SAL-003: Issue a sale invoice, which posts its entries, takes its stock out and is sent to the certifier",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The sale as it stands after the certifier's answer (a replay: as it was committed, `PENDIENTE`)",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = SaleResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SaleRequest::class))])
    fun issue(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<Any> {
        // E4 (BR-INT-006): no certifier, nothing saved, and never the simulated one in its place.
        if (!fel.configured()) throw ApiException(SalErrorCode.SAL_CERTIFIER_NOT_CONFIGURED)
        val command = parse(body)
        var issued: SaleResponse? = null
        val stored =
            idempotency.run(key, "POST", PATH, body, session.userId) {
                val created = sales.issue(command, session)
                issued = created
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }
        // A5: a replay answers what was stored at the commit and asks the certifier nothing.
        val first =
            issued ?: return stored.toResponseEntity().let { ResponseEntity.status(it.statusCode).headers(it.headers).body(it.body) }
        // Steps 13 and 14, A1 to A3: after the commit, with no transaction open.
        fel.afterIssue(TenantContext.require(), first.id, session.userId)
        val now = sales.get(first.id, session.permissions)
        return ResponseEntity
            .status(201)
            .header(HttpHeaders.LOCATION, "$PATH/${now.id}")
            .header(HttpHeaders.ETAG, IfMatch.etag(now.version))
            .body(now)
    }

    // `sale.void`, or `sale.void_till` for the sales the till covers: two codes, so checked here and in the service (UC-SAL-004 E1).
    @AuthenticatedOnly
    @PostMapping("$PATH/{id}/void")
    @Operation(
        operationId = "voidSale",
        summary = "UC-SAL-004: Void a sale: its DTE is cancelled through the certifier, then its entries and stock are reversed",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The sale annulled, or with its cancellation pending (a replay: as the request committed it)",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = SaleResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = VoidSaleRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<Any> {
        requireVoidPermission(session) // E1, first: without it nothing else is answered
        if (!fel.configured()) throw ApiException(SalErrorCode.SAL_CERTIFIER_NOT_CONFIGURED) // E13
        val saleId = uuid(id)
        val version = IfMatch.parse(ifMatch) // E10
        val fields = JsonBody.of(body, REASON, GOODS_OUTCOME, GOODS_REFERENCE)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        val extra = mutableListOf<FieldError>()
        val goods = goodsStatement(fields, extra)
        try {
            fields.validate() // E8
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        val tenant = TenantContext.require()
        // E1 (the till's reach) and E15 (BR-APR-007: the issuer cannot void it) first, then E23 (what happened to the goods), before the
        // certifier is asked anything. A3: a sale still pending is resolved with find before the void's transaction (ADR-0018
        // amendment 1(c)).
        val certifiedFrom =
            if (sales.felStatusForVoid(saleId, goods, session) ==
                FelStatus.PENDIENTE
            ) {
                fel.resolvePending(tenant, saleId, session.userId)
            } else {
                null
            }
        var requested: SaleResponse? = null
        val stored =
            idempotency.run(key, "POST", "$PATH/$saleId/void", body, session.userId) {
                val marked = sales.requestVoid(saleId, version, certifiedFrom, checkNotNull(reason), goods, session)
                requested = marked
                Created(200, mapOf(HttpHeaders.ETAG to IfMatch.etag(marked.version)), marked)
            }
        // E11: a replay answers what was stored (ANULACION_PENDIENTE) and never asks the certifier again: the outbox row carries it.
        if (requested == null) {
            return stored.toResponseEntity().let { ResponseEntity.status(it.statusCode).headers(it.headers).body(it.body) }
        }
        val outcome = fel.afterVoidRequest(tenant, saleId, checkNotNull(reason), session.userId) // steps 5 and 6
        if (outcome is CancelOutcome.Refused) throw ApiException(SalErrorCode.SAL_FEL_CANCEL_REFUSED, mapOf("felCode" to outcome.code))
        val now = sales.get(saleId, session.permissions)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(now.version)).body(now)
    }

    /** UC-SAL-004 E1: `sale.void`; else `sale.void_till` with `sale.read`, whose reach the service checks per sale (V344:R-74a). */
    private fun requireVoidPermission(session: CurrentSession) {
        if (SalPermissions.SALE_VOID in session.permissions) return
        val missing =
            when {
                SalPermissions.SALE_VOID_TILL !in session.permissions -> SalPermissions.SALE_VOID
                SalPermissions.SALE_READ !in session.permissions -> SalPermissions.SALE_READ
                else -> return
            }
        throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to missing))
    }

    /** UC-SAL-003 step 3, E2: every fault of the body in one answer (BR-SAL-006, BR-SAL-008). */
    private fun parse(body: JsonNode?): SaleCommand {
        val fields =
            JsonBody.of(
                body,
                CUSTOMER_ID,
                SALE_DATE,
                BRANCH_ID,
                COST_CENTER_ID,
                BUSINESS_LINE_ID,
                PROJECT_ID,
                CONDITION,
                RECEIVED_IN,
                CASH_TENDERED,
                DISCOUNT,
                DISCOUNT_COSIGNATURE_ID,
                CURRENCY,
                NOTES,
                LINES,
                QUOTE_ID,
                KIND,
                ADVANCE_APPLICATIONS,
                CONTRACT_ID,
            )
        val extra = mutableListOf<FieldError>()
        // Slice 14f (BR-SAL-033): VENTA by default, or ANTICIPO, a customer's advance with its own invoice.
        val kind =
            fields.string(KIND, required = false, maxLength = MAX_CODE)?.let { value ->
                SaleKind.entries.firstOrNull { it.name == value }
                    ?: SaleKind.VENTA.also {
                        extra +=
                            FieldError(KIND, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to SaleKind.entries.map { k -> k.name }))
                    }
            } ?: SaleKind.VENTA
        val advance = kind == SaleKind.ANTICIPO
        val today = BusinessDate.today(clock)
        val customer = fields.uuid(CUSTOMER_ID)
        val saleDate =
            fields.date(SALE_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(SALE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                // BR-SAL-008: not before the first IVA rate on record, nor further back than the certifier accepts (a Draft parameter).
                val tolerance = today.minusDays(parameters.dteEmissionBackDays(today).toLong())
                val min = if (tolerance.isAfter(MIN_SALE_DATE)) tolerance else MIN_SALE_DATE
                if (it.isBefore(min)) extra += FieldError(SALE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to min.toString()))
            }
        val branch = fields.uuid(BRANCH_ID)
        val costCenter = fields.optionalUuid(COST_CENTER_ID)
        val businessLine = fields.optionalUuid(BUSINESS_LINE_ID)
        val project = fields.optionalUuid(PROJECT_ID)
        val condition =
            fields.string(CONDITION, required = true, maxLength = MAX_CODE)?.let { value ->
                SaleCondition.entries.firstOrNull { it.name == value }
                    ?: null.also {
                        extra +=
                            FieldError(
                                CONDITION,
                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                mapOf(
                                    "allowed" to SaleCondition.entries.map { c -> c.name },
                                ),
                            )
                    }
            }
        val receivedIn = receivedIn(body?.get(RECEIVED_IN), condition, extra)
        val paymentReference = paymentReference(body?.get(RECEIVED_IN), condition, receivedIn, extra)
        // 7d (BR-POS-003): the cash tendered, only on a cash sale received in Caja; at least the total is the service's check.
        val cashTendered =
            optionalInteger(body?.get(CASH_TENDERED), CASH_TENDERED, 1, SaleService.MAX_AMOUNT, extra)?.let {
                if (condition == SaleCondition.CREDITO || (receivedIn != null && receivedIn !is ReceivedIn.Cash)) {
                    null.also { extra += FieldError(CASH_TENDERED, FieldErrorCode.NOT_ALLOWED_VALUE) }
                } else {
                    it
                }
            }
        val discount = optionalInteger(body?.get(DISCOUNT), DISCOUNT, 0, MAX_TOTAL, extra) ?: 0L
        // Slice 12d (BR-SAL-023): a manual discount's co-signature, only with a discount above 0.
        val discountProof =
            fields.optionalUuid(DISCOUNT_COSIGNATURE_ID)?.also {
                if (discount == 0L) extra += FieldError(DISCOUNT_COSIGNATURE_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
            }
        body?.get(CURRENCY)?.takeUnless { it.isNull }?.let {
            if (!it.isString || it.stringValue() != SaleService.CURRENCY) {
                extra += FieldError(CURRENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(SaleService.CURRENCY)))
            }
        }
        val notes = fields.string(NOTES, required = false, maxLength = MAX_NOTES, trim = true)
        val quote = fields.optionalUuid(QUOTE_ID)
        // Slice 21b (BR-BIL-012): the customer's service contract, with its lines named below; not with an advance, an asset sale
        // or a quote's conversion (a quote's lines are the quote's).
        val contract = fields.optionalUuid(CONTRACT_ID)
        // 1 to 50 lines: an empty list and one of more than 50 are both OUT_OF_RANGE on `lines`.
        val raw = body?.get(LINES)
        val lines =
            if (raw != null && raw.isArray && raw.size() > MAX_LINES) {
                extra += linesOutOfRange()
                null
            } else {
                fields
                    .objects(
                        LINES,
                        MAX_LINES,
                        PRODUCT_ID,
                        FIXED_ASSET_ID,
                        DESCRIPTION,
                        QUANTITY,
                        UNIT_PRICE,
                        PRICE_COSIGNATURE_ID,
                        AMOUNT,
                        CONTRACT_LINE_ID,
                    )?.also {
                        if (it.isEmpty()) {
                            extra +=
                                linesOutOfRange()
                        }
                    }
            }
        // Slice 19c (BR-AST-017): a line that names `fixedAssetId` sells an asset: one unit at the price sent, no product, no
        // co-signature; an asset sale has asset lines only.
        val assetLine = raw?.takeIf { it.isArray }?.map { it.get(FIXED_ASSET_ID)?.isNull == false } ?: emptyList()
        val assetSale = assetLine.any { it }
        val parsed =
            lines?.mapIndexed { index, line ->
                val path = "$LINES[$index]"
                val isAsset = assetLine.getOrNull(index) == true
                val rawLine = raw?.get(index)
                if (advance) {
                    // Slice 14f (BR-SAL-033): an advance's one line is its description and amount, one unit at that price.
                    val description =
                        line.string(DESCRIPTION, required = true, maxLength = MAX_DESCRIPTION, trim = true, singleLine = true)
                    val amount = part(rawLine?.get(AMOUNT), "$path.$AMOUNT", extra)
                    listOf(PRODUCT_ID, FIXED_ASSET_ID, QUANTITY, UNIT_PRICE, PRICE_COSIGNATURE_ID)
                        .filter { rawLine?.get(it)?.isNull == false }
                        .forEach { extra += FieldError("$path.$it", FieldErrorCode.NOT_ALLOWED_VALUE) }
                    return@mapIndexed if (description != null && amount != null) {
                        SaleLineCommand(null, description, ADVANCE_QUANTITY, amount)
                    } else {
                        null
                    }
                }
                if (rawLine?.get(AMOUNT)?.isNull == false) extra += FieldError("$path.$AMOUNT", FieldErrorCode.NOT_ALLOWED_VALUE)
                // A contract line only in a sale naming a contract, and never on an asset line (UC-SAL-003 E28).
                val contractLine =
                    line.optionalUuid(CONTRACT_LINE_ID)?.also {
                        if (contract == null || isAsset) extra += FieldError("$path.$CONTRACT_LINE_ID", FieldErrorCode.NOT_ALLOWED_VALUE)
                    }
                if (isAsset) {
                    val asset = line.uuid(FIXED_ASSET_ID)
                    val description =
                        line.string(
                            DESCRIPTION,
                            required = false,
                            maxLength = MAX_DESCRIPTION,
                            trim = true,
                            singleLine = true,
                        )
                    val price = optionalInteger(rawLine?.get(UNIT_PRICE), "$path.$UNIT_PRICE", 1, MAX_UNIT_PRICE, extra)
                    if (rawLine?.get(UNIT_PRICE)?.isNull != false) extra += FieldError("$path.$UNIT_PRICE", FieldErrorCode.REQUIRED)
                    listOf(PRODUCT_ID, QUANTITY, PRICE_COSIGNATURE_ID).filter { rawLine?.get(it)?.isNull == false }.forEach {
                        extra += FieldError("$path.$it", FieldErrorCode.NOT_ALLOWED_VALUE)
                    }
                    if (price != null && SaleMoney.amountOf(ASSET_QUANTITY, price).toLong() !in 1..SaleService.MAX_AMOUNT) {
                        extra += FieldError(path, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to SaleService.MAX_AMOUNT))
                    }
                    return@mapIndexed if (asset != null && price != null) {
                        SaleLineCommand(null, description, ASSET_QUANTITY, price, null, asset)
                    } else {
                        null
                    }
                }
                if (assetSale) extra += FieldError("$path.$FIXED_ASSET_ID", FieldErrorCode.REQUIRED) // asset lines only
                val product = line.uuid(PRODUCT_ID)
                val description = line.string(DESCRIPTION, required = false, maxLength = MAX_DESCRIPTION, trim = true, singleLine = true)
                val quantity = line.integer(QUANTITY, 1, MAX_QUANTITY)
                val unitPrice = optionalInteger(raw?.get(index)?.get(UNIT_PRICE), "$path.$UNIT_PRICE", 1, MAX_UNIT_PRICE, extra)
                // Slice 12d (BR-SAL-023): a price's co-signature, only with a price sent.
                val proof =
                    line.optionalUuid(PRICE_COSIGNATURE_ID)?.also {
                        if (raw?.get(index)?.get(UNIT_PRICE)?.isNull != false) {
                            extra += FieldError("$path.$PRICE_COSIGNATURE_ID", FieldErrorCode.NOT_ALLOWED_VALUE)
                        }
                    }
                if (quantity != null &&
                    unitPrice != null &&
                    SaleMoney.amountOf(quantity, unitPrice).toLong() !in 1..SaleService.MAX_AMOUNT
                ) {
                    extra += FieldError(path, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to SaleService.MAX_AMOUNT))
                }
                if (product != null && quantity != null) {
                    SaleLineCommand(product, description, quantity, unitPrice, proof, contractLineId = contractLine)
                } else {
                    null
                }
            }
        // Slice 14f (BR-SAL-034): the advances applied, 1 to 10 when sent, each once; never on an advance (E30, the service's
        // answer) nor on an asset sale.
        val applications = advanceApplications(fields, body, extra)
        if (advance) {
            // BR-SAL-033: an advance is CONTADO, one line, with no discount, quote or asset.
            if (condition == SaleCondition.CREDITO) extra += FieldError(CONDITION, FieldErrorCode.NOT_ALLOWED_VALUE)
            if (discount > 0) extra += FieldError(DISCOUNT, FieldErrorCode.NOT_ALLOWED_VALUE)
            if (discountProof != null) extra += FieldError(DISCOUNT_COSIGNATURE_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
            if (quote != null) extra += FieldError(QUOTE_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
            if (raw != null && raw.isArray && raw.size() > 1) {
                extra += FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to 1))
            }
        }
        if (assetSale && applications.isNotEmpty()) extra += FieldError(ADVANCE_APPLICATIONS, FieldErrorCode.NOT_ALLOWED_VALUE)
        if (contract != null && (advance || assetSale || quote != null)) extra += FieldError(CONTRACT_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
        // The discount against the subtotal when every price is sent; the service checks it again with the tier prices (A9).
        if (assetSale) {
            // BR-AST-017 and the user's decision of 2026-12-09: an asset sale takes no discount of any kind and no quote, and is never
            // received in Caja or by card: on credit, or on a bank account.
            if (discount > 0) extra += FieldError(DISCOUNT, FieldErrorCode.NOT_ALLOWED_VALUE)
            if (discountProof != null) extra += FieldError(DISCOUNT_COSIGNATURE_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
            if (quote != null) extra += FieldError(QUOTE_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
            if (condition == SaleCondition.CONTADO && receivedIn !is ReceivedIn.Bank) {
                extra += FieldError(RECEIVED_IN, if (receivedIn == null) FieldErrorCode.REQUIRED else FieldErrorCode.NOT_ALLOWED_VALUE)
            }
        }
        val complete = parsed?.takeIf { all -> all.isNotEmpty() && all.all { it?.unitPrice != null } }?.map { checkNotNull(it) }
        if (complete != null && extra.none { it.field.startsWith(LINES) }) {
            val subtotal = complete.sumOf { SaleMoney.amountOf(it.quantity, checkNotNull(it.unitPrice)).toLong() }
            if (discount > subtotal) {
                extra += FieldError(DISCOUNT, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to subtotal))
            } else if (discount == subtotal) {
                extra += FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1)) // a total of 0
            }
        }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return SaleCommand(
            customerId = checkNotNull(customer),
            saleDate = checkNotNull(saleDate),
            branchId = checkNotNull(branch),
            costCenterId = costCenter,
            businessLineId = businessLine,
            projectId = project,
            condition = checkNotNull(condition),
            receivedIn = if (condition == SaleCondition.CONTADO) receivedIn ?: ReceivedIn.Cash else null,
            assetSale = assetSale,
            discount = discount,
            notes = notes,
            lines = checkNotNull(parsed).map { checkNotNull(it) },
            cashTendered = cashTendered,
            paymentReference = paymentReference,
            discountCosignatureId = discountProof,
            quoteId = quote,
            kind = kind,
            advanceApplications = applications,
            contractId = contract,
        )
    }

    /** Slice 14f (BR-SAL-034): `advanceApplications`, absent or `null` for none; 1 to 10 items `{ advanceSaleId, amount }`, each once. */
    private fun advanceApplications(
        fields: JsonBody,
        body: JsonNode?,
        extra: MutableList<FieldError>,
    ): List<AdvanceApplicationCommand> {
        val raw = body?.get(ADVANCE_APPLICATIONS)
        if (raw == null || raw.isNull) return emptyList()
        val items = fields.objects(ADVANCE_APPLICATIONS, MAX_ADVANCES, ADVANCE_SALE_ID, AMOUNT) ?: return emptyList()
        if (items.isEmpty()) {
            extra += FieldError(ADVANCE_APPLICATIONS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_ADVANCES))
            return emptyList()
        }
        val parsed =
            items.mapIndexed { index, item ->
                val id = item.uuid(ADVANCE_SALE_ID)
                val amount = item.integer(AMOUNT, 1, MAX_TOTAL)
                if (id != null && amount != null) AdvanceApplicationCommand(id, amount) else null
            }
        parsed
            .withIndex()
            .filter { (index, it) -> it != null && parsed.take(index).any { p -> p?.advanceSaleId == it.advanceSaleId } }
            .forEach { extra += FieldError("$ADVANCE_APPLICATIONS[${it.index}].$ADVANCE_SALE_ID", FieldErrorCode.NOT_UNIQUE) }
        return parsed.filterNotNull()
    }

    /**
     * `receivedIn` (cash only): `{ "kind": "CASH" }`, from 7d `{ "kind": "CARD" }`, or `{ "kind": "BANK_ACCOUNT", "bankAccountId": "…" }`.
     */
    private fun receivedIn(
        node: JsonNode?,
        condition: SaleCondition?,
        extra: MutableList<FieldError>,
    ): ReceivedIn? {
        if (node == null || node.isNull) return null
        if (condition == SaleCondition.CREDITO) return null.also { extra += FieldError(RECEIVED_IN, FieldErrorCode.NOT_ALLOWED_VALUE) }
        if (!node.isObject) {
            return null.also {
                extra +=
                    FieldError(
                        RECEIVED_IN,
                        FieldErrorCode.INVALID_FORMAT,
                        mapOf("format" to "object"),
                    )
            }
        }
        node
            .propertyNames()
            .filterNot {
                it in setOf(KIND, BANK_ACCOUNT_ID, REFERENCE, CASH_AMOUNT, CARD_AMOUNT)
            }.sorted()
            .take(MAX_UNKNOWN)
            .forEach {
                extra += FieldError("$RECEIVED_IN.$it", FieldErrorCode.UNKNOWN_FIELD)
            }
        val kind = node.get(KIND)
        val bank = node.get(BANK_ACCOUNT_ID)?.takeUnless { it.isNull }
        // Slice 15b stage 3 (BR-POS-012): the two parts of a MIXED sale, refused with any other form.
        val mixed = kind != null && kind.isString && kind.stringValue() == SaleReads.RECEIVED_MIXED
        if (!mixed) {
            listOf(CASH_AMOUNT, CARD_AMOUNT).filter { node.get(it)?.isNull == false }.forEach {
                extra += FieldError("$RECEIVED_IN.$it", FieldErrorCode.NOT_ALLOWED_VALUE)
            }
        }
        return when {
            kind == null || kind.isNull -> null.also { extra += FieldError("$RECEIVED_IN.$KIND", FieldErrorCode.REQUIRED) }
            kind.isString && kind.stringValue() == SaleReads.RECEIVED_CASH -> {
                if (bank != null) extra += FieldError("$RECEIVED_IN.$BANK_ACCOUNT_ID", FieldErrorCode.NOT_ALLOWED_VALUE)
                ReceivedIn.Cash
            }
            kind.isString && kind.stringValue() == SaleReads.RECEIVED_CARD -> {
                if (bank != null) extra += FieldError("$RECEIVED_IN.$BANK_ACCOUNT_ID", FieldErrorCode.NOT_ALLOWED_VALUE)
                ReceivedIn.Card
            }
            mixed -> {
                if (bank != null) extra += FieldError("$RECEIVED_IN.$BANK_ACCOUNT_ID", FieldErrorCode.NOT_ALLOWED_VALUE)
                val cash = part(node.get(CASH_AMOUNT), "$RECEIVED_IN.$CASH_AMOUNT", extra)
                val card = part(node.get(CARD_AMOUNT), "$RECEIVED_IN.$CARD_AMOUNT", extra)
                if (cash != null && card != null) ReceivedIn.Mixed(cash, card) else null
            }
            kind.isString && kind.stringValue() == SaleReads.RECEIVED_BANK -> {
                val id = bank?.takeIf { it.isString }?.let { JsonBody.parseUuid(it.stringValue()) }
                when {
                    bank == null -> null.also { extra += FieldError("$RECEIVED_IN.$BANK_ACCOUNT_ID", FieldErrorCode.REQUIRED) }
                    id == null ->
                        null.also {
                            extra += FieldError("$RECEIVED_IN.$BANK_ACCOUNT_ID", FieldErrorCode.INVALID_FORMAT, mapOf("format" to "uuid"))
                        }
                    else -> ReceivedIn.Bank(id)
                }
            }
            else ->
                null.also {
                    extra +=
                        FieldError(
                            "$RECEIVED_IN.$KIND",
                            FieldErrorCode.NOT_ALLOWED_VALUE,
                            mapOf(
                                "allowed" to
                                    listOf(
                                        SaleReads.RECEIVED_CASH,
                                        SaleReads.RECEIVED_CARD,
                                        SaleReads.RECEIVED_BANK,
                                        SaleReads.RECEIVED_MIXED,
                                    ),
                            ),
                        )
                }
        }
    }

    /**
     * Slice 15b (BR-POS-011): `receivedIn.reference`, the card voucher's authorisation or the transfer's reference, trimmed: required
     * for `CARD` and `BANK_ACCOUNT` (`REQUIRED`, also when blank), refused for `CASH` (`NOT_ALLOWED_VALUE`); 1 to 30 of letters,
     * digits, dashes, slashes and spaces (`TOO_LONG` with `max`, else `INVALID_FORMAT`), a deposit slip's shape (BR-POS-002). A
     * form that did not parse, or a credit sale (whose `receivedIn` is refused already), adds nothing here.
     */
    private fun paymentReference(
        node: JsonNode?,
        condition: SaleCondition?,
        receivedIn: ReceivedIn?,
        extra: MutableList<FieldError>,
    ): String? {
        if (node == null || !node.isObject || condition == SaleCondition.CREDITO) return null
        val path = "$RECEIVED_IN.$REFERENCE"
        val value = node.get(REFERENCE)?.takeUnless { it.isNull }
        val needed = receivedIn is ReceivedIn.Card || receivedIn is ReceivedIn.Bank || receivedIn is ReceivedIn.Mixed
        // A MIXED form whose parts did not parse still asks for its reference, so the answer carries every field error at once.
        val mixedKind = node.get(KIND)?.let { it.isString && it.stringValue() == SaleReads.RECEIVED_MIXED } == true
        if (receivedIn == null && !mixedKind) return null
        if (receivedIn == null) {
            if (node.get(REFERENCE)?.takeUnless { it.isNull } == null) extra += FieldError(path, FieldErrorCode.REQUIRED)
            return null
        }
        if (!needed) return null.also { if (value != null) extra += FieldError(path, FieldErrorCode.NOT_ALLOWED_VALUE) }
        if (value == null) return null.also { extra += FieldError(path, FieldErrorCode.REQUIRED) }
        if (!value.isString) return null.also { extra += FieldError(path, FieldErrorCode.INVALID_FORMAT) }
        val text = value.stringValue().trim()
        return when {
            text.isEmpty() -> null.also { extra += FieldError(path, FieldErrorCode.REQUIRED) }
            text.length > MAX_REFERENCE -> null.also { extra += FieldError(path, FieldErrorCode.TOO_LONG, mapOf("max" to MAX_REFERENCE)) }
            !REFERENCE_FORMAT.matches(text) -> null.also { extra += FieldError(path, FieldErrorCode.INVALID_FORMAT) }
            else -> text
        }
    }

    /** Slice 15b stage 3 (BR-POS-012): a MIXED sale's part, required, a whole number of cents from 1 to [SaleService.MAX_AMOUNT]. */
    private fun part(
        value: JsonNode?,
        path: String,
        extra: MutableList<FieldError>,
    ): Long? {
        if (value == null || value.isNull) return null.also { extra += FieldError(path, FieldErrorCode.REQUIRED) }
        return optionalInteger(value, path, 1, SaleService.MAX_AMOUNT, extra)
    }

    /** An optional whole number within [min]..[max]: absent or `null` is null; the rest as `JsonBody.integer` answers it. */
    private fun optionalInteger(
        value: JsonNode?,
        path: String,
        min: Long,
        max: Long,
        extra: MutableList<FieldError>,
    ): Long? =
        when {
            value == null || value.isNull -> null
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

    private fun answer(sale: SaleResponse): ResponseEntity<SaleResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(sale.version)).body(sale)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        /** BR-SAL-008: the first date with an IVA rate on record (`tax.api.TaxRates`). */
        val MIN_SALE_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        const val PATH = "/api/v1/sales"
        const val CUSTOMER_ID = "customerId"
        const val STATUS = "status"
        const val FEL_STATUS = "felStatus"
        const val CONDITION = "condition"
        const val BRANCH_ID = "branchId"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val OPEN = "open"
        const val CREDITABLE = "creditable"
        const val QUOTE_ID = "quoteId"
        const val SALE_DATE = "saleDate"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val PROJECT_ID = "projectId"
        const val RECEIVED_IN = "receivedIn"
        const val CASH_AMOUNT = "cashAmount"
        const val CARD_AMOUNT = "cardAmount"
        const val CASH_TENDERED = "cashTendered"
        const val KIND = "kind"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val REFERENCE = "reference"

        /** Slice 15b (BR-POS-011): a payment reference, a deposit slip's shape (BR-POS-002). */
        const val MAX_REFERENCE = 30
        val REFERENCE_FORMAT = Regex("^[A-Za-z0-9/ -]{1,30}$")
        const val DISCOUNT = "discount"
        const val DISCOUNT_COSIGNATURE_ID = "discountCosignatureId"
        const val PRICE_COSIGNATURE_ID = "priceCosignatureId"
        const val CURRENCY = "currency"
        const val NOTES = "notes"
        const val LINES = "lines"
        const val PRODUCT_ID = "productId"
        const val FIXED_ASSET_ID = "fixedAssetId"
        const val CONTRACT_ID = "contractId"
        const val CONTRACT_LINE_ID = "contractLineId"

        /** BR-AST-017: an asset line is one unit, in thousandths. */
        const val ASSET_QUANTITY = 1000L
        const val DESCRIPTION = "description"
        const val QUANTITY = "quantity"
        const val UNIT_PRICE = "unitPrice"
        const val AMOUNT = "amount"
        const val ADVANCE_APPLICATIONS = "advanceApplications"
        const val ADVANCE_SALE_ID = "advanceSaleId"
        const val MAX_ADVANCES = 10
        const val ADVANCE_QUANTITY = 1000L
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_CODE = 30
        const val MAX_NOTES = 500
        const val MAX_REASON = 500
        const val MAX_DESCRIPTION = 200
        const val MAX_LINES = 50
        const val MAX_UNKNOWN = 20
        const val MAX_QUANTITY = SaleService.MAX_QUANTITY
        const val MAX_UNIT_PRICE = SaleService.MAX_UNIT_PRICE
        const val MAX_TOTAL = SaleService.MAX_TOTAL
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
