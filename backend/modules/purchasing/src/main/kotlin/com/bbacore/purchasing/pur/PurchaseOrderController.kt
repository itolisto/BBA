package com.bbacore.purchasing.pur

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
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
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
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

@RestController
@RequestMapping("/api/v1/purchase-orders")
@Tag(name = "PUR")
internal class PurchaseOrderController(
    private val orders: PurchaseOrderService,
    private val revisions: PurchaseOrderRevisionService,
    private val proposals: PurchaseCostProposals,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-PUR-001: offset paging, default `-orderDate` (then number and id, descending), sortable by `orderDate`, `number`, `total`.
    private val listSpec =
        ListSpec(
            sortable = setOf("orderDate", "number", "total"),
            defaultSort = listOf(SortKey("orderDate", descending = true)),
            filters = setOf(STATUS, SUPPLIER_ID, BRANCH_ID, FROM, TO, Q, AWAITING, REVISION),
        )

    @RequiresPermission(PurPermissions.PURCHASE_ORDER_READ)
    @GetMapping
    @Operation(operationId = "listPurchaseOrders", summary = "UC-PUR-001: List purchase orders")
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = OrderStatus::class)))
    @Parameter(name = SUPPLIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Order date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Order date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the number, any case",
        schema = Schema(type = "string", maxLength = MAX_Q),
    )
    @Parameter(
        name = AWAITING,
        `in` = ParameterIn.QUERY,
        description = "The open orders waiting for the review or for the authorisation (R3, BR-PUR-001)",
        schema = Schema(implementation = OrderAwaiting::class),
    )
    @Parameter(
        name = REVISION,
        `in` = ParameterIn.QUERY,
        description = "`PENDIENTE`: the orders with a pending revision (BR-PUR-010)",
        schema = Schema(type = "string", allowableValues = [REVISION_PENDING]),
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
        description = "`orderDate`, `number`, `total`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<PurchaseOrderResponse> {
        val list = listSpec.parse(request.parameterMap)
        val statuses = list.filter(STATUS).map { value -> OrderStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val supplier = single(list, SUPPLIER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(SUPPLIER_ID) }
        val branch = single(list, BRANCH_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        val awaiting =
            single(list, AWAITING)?.let { value ->
                OrderAwaiting.entries.firstOrNull { it.name == value }
                    ?: throw invalid(AWAITING)
            }
        val revision = single(list, REVISION)?.let { if (it != REVISION_PENDING) throw invalid(REVISION) else true } ?: false
        return orders.list(list, OrderFilter(statuses, supplier, branch, from, to, q, awaiting, revision), session)
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_POST)
    @GetMapping("/open-for-invoice")
    @Operation(operationId = "listOrdersOpenForInvoice", summary = "UC-PUR-010: List a supplier's orders open for invoicing")
    @Parameter(name = SUPPLIER_ID, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "uuid"))
    fun openForInvoice(request: HttpServletRequest): ListResponse<OpenOrderView> {
        // E2: a fixed order and no paging, so `supplierId` is the only parameter.
        request.parameterMap.keys
            .sorted()
            .firstOrNull { it != SUPPLIER_ID }
            ?.let { throw invalid(it) }
        val values = request.parameterMap[SUPPLIER_ID]
        if (values == null || values.size != 1) throw invalid(SUPPLIER_ID)
        val supplier = JsonBody.parseUuid(values[0]) ?: throw invalid(SUPPLIER_ID)
        return ListResponse.ofAll(orders.openForInvoice(supplier))
    }

    @RequiresPermission(PurPermissions.PURCHASE_ORDER_CREATE)
    @GetMapping("/cost-proposals")
    @Operation(
        operationId = "proposePurchaseCosts",
        summary = "UC-PUR-032: The proposed price of items for a supplier's order lines",
        description = "Needs `purchase_order.create` and `supplier_invoice.read` (BR-PUR-023, BR-INV-028 as revised).",
    )
    @Parameter(name = SUPPLIER_ID, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = PRODUCT_ID,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "Repeated, 1 to 50 products",
        array = ArraySchema(schema = Schema(type = "string", format = "uuid")),
    )
    @Parameter(
        name = DATE,
        `in` = ParameterIn.QUERY,
        description = "The order's date; today when absent",
        schema = Schema(type = "string", format = "date"),
    )
    fun costProposals(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): CostProposalsResponse {
        request.parameterMap.keys
            .sorted()
            .firstOrNull { it != SUPPLIER_ID && it != PRODUCT_ID && it != DATE }
            ?.let { throw invalid(it) }
        val suppliers = request.parameterMap[SUPPLIER_ID]
        if (suppliers == null || suppliers.size != 1) throw invalid(SUPPLIER_ID)
        val supplier = JsonBody.parseUuid(suppliers[0]) ?: throw invalid(SUPPLIER_ID)
        val dates = request.parameterMap[DATE]
        if (dates != null && dates.size != 1) throw invalid(DATE)
        val date =
            dates?.get(0)?.let {
                if (!DATE_FORMAT.matches(it)) throw invalid(DATE)
                runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(DATE)
            } ?: BusinessDate.today(clock)
        val sent = request.parameterMap[PRODUCT_ID]
        if (sent == null || sent.isEmpty() || sent.size > MAX_LINES) throw invalid(PRODUCT_ID)
        val products = sent.map { JsonBody.parseUuid(it) ?: throw invalid(PRODUCT_ID) }
        return proposals.of(supplier, date, products, session)
    }

    @RequiresPermission(PurPermissions.PURCHASE_ORDER_READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getPurchaseOrder", summary = "UC-PUR-002: See a purchase order and its approval")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PurchaseOrderResponse> = answer(orders.get(uuid(id), session))

    @RequiresPermission(PurPermissions.PURCHASE_ORDER_CREATE)
    @PostMapping
    @Operation(
        operationId = "createPurchaseOrder",
        summary = "UC-PUR-003: Create a purchase order as a draft",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new draft",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = PurchaseOrderResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PurchaseOrderRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created = orders.create(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(PurPermissions.PURCHASE_ORDER_CREATE)
    @PutMapping("/{id}")
    @Operation(operationId = "updatePurchaseOrder", summary = "UC-PUR-004: Change a draft")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PurchaseOrderRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PurchaseOrderResponse> {
        val orderId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(orders.update(orderId, version, parse(body), session))
    }

    @RequiresPermission(PurPermissions.PURCHASE_ORDER_CREATE)
    @PostMapping("/{id}/submit")
    @Operation(operationId = "submitPurchaseOrder", summary = "UC-PUR-005: Submit a draft for approval")
    fun submit(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PurchaseOrderResponse> {
        val orderId = uuid(id)
        return answer(orders.submit(orderId, IfMatch.parse(ifMatch), session))
    }

    @RequiresPermission(PurPermissions.PURCHASE_ORDER_REVIEW)
    @PostMapping("/{id}/review")
    @Operation(operationId = "reviewPurchaseOrder", summary = "UC-PUR-006: Review a purchase order")
    fun review(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PurchaseOrderResponse> {
        val orderId = uuid(id)
        return answer(orders.review(orderId, IfMatch.parse(ifMatch), session))
    }

    // UC-PUR-007 E2: `purchase_order.approve_unlimited` is checked by the service for a level-3 order.
    @RequiresPermission(PurPermissions.PURCHASE_ORDER_APPROVE)
    @PostMapping("/{id}/approve")
    @Operation(operationId = "approvePurchaseOrder", summary = "UC-PUR-007: Authorise a purchase order")
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PurchaseOrderResponse> {
        val orderId = uuid(id)
        return answer(orders.approve(orderId, IfMatch.parse(ifMatch), session))
    }

    // UC-PUR-008 E1: the permission depends on the order's status and level, so the service checks it; a caller with neither
    // `purchase_order.review` nor `purchase_order.approve` is refused before anything else is read.
    @AuthenticatedOnly
    @PostMapping("/{id}/reject")
    @Operation(operationId = "rejectPurchaseOrder", summary = "UC-PUR-008: Reject a purchase order")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PurchaseOrderReasonRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PurchaseOrderResponse> {
        orders.checkMayReject(session)
        val orderId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(orders.reject(orderId, version, reason(body), session))
    }

    // UC-PUR-009 E1: the permission depends on the order's status, so the service checks it; a caller with neither
    // `purchase_order.create` nor `purchase_order.cancel` is refused before anything else is read.
    @AuthenticatedOnly
    @PostMapping("/{id}/cancel")
    @Operation(operationId = "cancelPurchaseOrder", summary = "UC-PUR-009: Cancel a purchase order")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PurchaseOrderReasonRequest::class))])
    fun cancel(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PurchaseOrderResponse> {
        orders.checkMayCancel(session)
        val orderId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(orders.cancel(orderId, version, reason(body), session))
    }

    // ---- UC-PUR-011..015: the order's revisions (BR-PUR-010) -----------------------------------------------------------------

    @RequiresPermission(PurPermissions.PURCHASE_ORDER_CREATE)
    @PostMapping("/{id}/revisions")
    @Operation(
        operationId = "proposePurchaseOrderRevision",
        summary = "UC-PUR-011: Propose a revision of an approved order after a rejected difference",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The order with its new revision",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = PurchaseOrderResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PurchaseOrderRevisionRequest::class))])
    fun propose(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The order's version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PurchaseOrderResponse> {
        val orderId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val order = revisions.propose(orderId, version, parseRevision(body), session)
        val number = checkNotNull(order.pendingRevision) { "the revision was just proposed" }
        return ResponseEntity
            .status(201)
            .header(HttpHeaders.LOCATION, "$PATH/$orderId/revisions/$number")
            .header(HttpHeaders.ETAG, IfMatch.etag(order.version))
            .body(order)
    }

    @RequiresPermission(PurPermissions.PURCHASE_ORDER_REVIEW)
    @PostMapping("/{id}/revisions/{number}/review")
    @Operation(operationId = "reviewPurchaseOrderRevision", summary = "UC-PUR-012: Review a revision of a purchase order")
    fun reviewRevision(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @PathVariable number: String,
        @Parameter(description = REVISION_IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PurchaseOrderResponse> {
        val orderId = uuid(id)
        val n = revisionNumber(number)
        return answer(revisions.review(orderId, n, IfMatch.parse(ifMatch), session))
    }

    // UC-PUR-013 E3: `purchase_order.approve_unlimited` is checked by the service for a level-3 revision.
    @RequiresPermission(PurPermissions.PURCHASE_ORDER_APPROVE)
    @PostMapping("/{id}/revisions/{number}/approve")
    @Operation(operationId = "approvePurchaseOrderRevision", summary = "UC-PUR-013: Authorise a revision, which applies it to the order")
    fun approveRevision(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @PathVariable number: String,
        @Parameter(description = REVISION_IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PurchaseOrderResponse> {
        val orderId = uuid(id)
        val n = revisionNumber(number)
        return answer(revisions.approve(orderId, n, IfMatch.parse(ifMatch), session))
    }

    // UC-PUR-014 E1: the permission of the step the rejection replaces, checked by the service.
    @AuthenticatedOnly
    @PostMapping("/{id}/revisions/{number}/reject")
    @Operation(operationId = "rejectPurchaseOrderRevision", summary = "UC-PUR-014: Reject a revision; the order stays as it was")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PurchaseOrderReasonRequest::class))])
    fun rejectRevision(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @PathVariable number: String,
        @Parameter(description = REVISION_IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PurchaseOrderResponse> {
        orders.checkMayReject(session)
        val orderId = uuid(id)
        val n = revisionNumber(number)
        val version = IfMatch.parse(ifMatch)
        return answer(revisions.reject(orderId, n, version, reason(body), session))
    }

    @RequiresPermission(PurPermissions.PURCHASE_ORDER_CREATE)
    @PostMapping("/{id}/revisions/{number}/withdraw")
    @Operation(operationId = "withdrawPurchaseOrderRevision", summary = "UC-PUR-015: Withdraw one's own pending revision")
    fun withdrawRevision(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @PathVariable number: String,
        @Parameter(description = REVISION_IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PurchaseOrderResponse> {
        val orderId = uuid(id)
        val n = revisionNumber(number)
        return answer(revisions.withdraw(orderId, n, IfMatch.parse(ifMatch), session))
    }

    private fun revisionNumber(text: String): Int =
        text.toIntOrNull()?.takeIf { it in 1..MAX_REVISION && text == it.toString() }
            ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    /** UC-PUR-011 E2: every fault of the revision's body in one answer. */
    private fun parseRevision(body: JsonNode?): RevisionCommand {
        val fields = JsonBody.of(body, INVOICE_ID, REASON, QUOTE_REFERENCE, LINES)
        val extra = mutableListOf<FieldError>()
        val invoice = fields.uuid(INVOICE_ID)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        val quote = fields.string(QUOTE_REFERENCE, required = false, maxLength = MAX_QUOTE, trim = true, singleLine = true)
        val quoteGiven = fields.has(QUOTE_REFERENCE)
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
                        LINE_NO,
                        KIND,
                        PRODUCT_ID,
                        DESCRIPTION,
                        QUANTITY,
                        UNIT_PRICE,
                        IN_BASE_UNIT,
                        ACCOUNT_ID,
                    )?.also {
                        if (it.isEmpty()) extra += linesOutOfRange()
                    }
            }
        val parsed =
            lines?.mapIndexed { index, line ->
                val path = "$LINES[$index]"
                val sent = raw?.get(index)
                val quantity = line.integer(QUANTITY, 1, MAX_QUANTITY)
                val unitPrice = line.integer(UNIT_PRICE, 1, MAX_UNIT_PRICE)
                if (sent?.get(LINE_NO)?.isNull == false) {
                    // An existing line: only its quantity and price.
                    val lineNo = line.integer(LINE_NO, 1, MAX_LINES.toLong())
                    listOf(KIND, PRODUCT_ID, DESCRIPTION, IN_BASE_UNIT, ACCOUNT_ID).forEach { field ->
                        if (sent.get(field)?.isNull == false) extra += FieldError("$path.$field", FieldErrorCode.NOT_ALLOWED_VALUE)
                    }
                    if (lineNo != null && quantity != null && unitPrice != null) {
                        RevisionLineInput.Existing(lineNo.toInt(), quantity, unitPrice)
                    } else {
                        null
                    }
                } else {
                    val kindText = line.string(KIND, required = true, maxLength = MAX_KIND)
                    val kind =
                        kindText?.let { value ->
                            LineKind.ORDERABLE.firstOrNull { it.name == value }
                                ?: null.also {
                                    extra +=
                                        FieldError(
                                            "$path.$KIND",
                                            FieldErrorCode.NOT_ALLOWED_VALUE,
                                            mapOf("allowed" to LineKind.ORDERABLE.map { k -> k.name }),
                                        )
                                }
                        }
                    val product =
                        when (kind) {
                            LineKind.INVENTARIO -> line.uuid(PRODUCT_ID)
                            null -> line.optionalUuid(PRODUCT_ID)
                            else -> {
                                if (sent?.get(PRODUCT_ID)?.isNull ==
                                    false
                                ) {
                                    extra += FieldError("$path.$PRODUCT_ID", FieldErrorCode.NOT_ALLOWED_VALUE)
                                }
                                null
                            }
                        }
                    val description =
                        line.string(
                            DESCRIPTION,
                            required = kind != null && kind != LineKind.INVENTARIO,
                            maxLength = MAX_DESCRIPTION,
                            trim = true,
                            singleLine = true,
                        )
                    val inBaseUnit = line.patchBoolean(IN_BASE_UNIT) ?: false
                    // BR-AST-007 (slice 19a stage 2): a new asset line in whole units, 1 to 100; an existing one is checked by the service.
                    if (kind == LineKind.ACTIVO_FIJO && quantity != null) assetUnitsError("$path.$QUANTITY", quantity)?.let { extra += it }
                    if (kind != null && quantity != null && unitPrice != null) {
                        RevisionLineInput.Added(
                            kind,
                            product,
                            description,
                            quantity,
                            unitPrice,
                            inBaseUnit && kind == LineKind.INVENTARIO,
                            line.optionalUuid(ACCOUNT_ID),
                        )
                    } else {
                        null
                    }
                }
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return RevisionCommand(
            invoiceId = checkNotNull(invoice),
            reason = checkNotNull(reason),
            quoteReference = quote,
            quoteGiven = quoteGiven,
            lines = checkNotNull(parsed).map { checkNotNull(it) },
        )
    }

    /** UC-PUR-008 E2, UC-PUR-009 E4. */
    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate()
        return checkNotNull(reason)
    }

    /** UC-PUR-003 E2, UC-PUR-004 E2: every fault of the draft's body in one answer (BR-PUR-006). */
    private fun parse(body: JsonNode?): DraftCommand {
        val fields =
            JsonBody.of(
                body,
                ORDER_DATE,
                REQUIRED_DATE,
                SUPPLIER_ID,
                BRANCH_ID,
                COST_CENTER_ID,
                BUSINESS_LINE_ID,
                QUOTE_REFERENCE,
                NOTES,
                CURRENCY,
                LINES,
            )
        val extra = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        val orderDate =
            fields.date(ORDER_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(ORDER_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                // The number series takes years 2000 to 2999 (BR-NUM-002): an earlier date is refused here, not by the database.
                if (it.isBefore(MIN_ORDER_DATE)) {
                    extra += FieldError(ORDER_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_ORDER_DATE.toString()))
                }
            }
        val requiredDate =
            fields.date(REQUIRED_DATE)?.also {
                if (orderDate != null && it.isBefore(orderDate)) {
                    extra += FieldError(REQUIRED_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to orderDate.toString()))
                }
            }
        val supplier = fields.uuid(SUPPLIER_ID)
        val branch = fields.uuid(BRANCH_ID)
        val costCenter = fields.optionalUuid(COST_CENTER_ID)
        val businessLine = fields.optionalUuid(BUSINESS_LINE_ID)
        val quote = fields.string(QUOTE_REFERENCE, required = false, maxLength = MAX_QUOTE, trim = true, singleLine = true)
        val notes = fields.string(NOTES, required = false, maxLength = MAX_NOTES, trim = true)
        body?.get(CURRENCY)?.takeUnless { it.isNull }?.let {
            if (!it.isString || it.stringValue() != CURRENCY_GTQ) {
                extra += FieldError(CURRENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(CURRENCY_GTQ)))
            }
        }
        // 1 to 50 lines: an empty list and one of more than 50 are both OUT_OF_RANGE on `lines`.
        val raw = body?.get(LINES)
        val lines =
            if (raw != null && raw.isArray && raw.size() > MAX_LINES) {
                extra += linesOutOfRange()
                null
            } else {
                fields.objects(LINES, MAX_LINES, KIND, PRODUCT_ID, DESCRIPTION, QUANTITY, UNIT_PRICE, IN_BASE_UNIT, ACCOUNT_ID)?.also {
                    if (it.isEmpty()) extra += linesOutOfRange()
                }
            }
        val parsed =
            lines?.mapIndexed { index, line ->
                val path = "$LINES[$index]"
                val kindText = line.string(KIND, required = true, maxLength = MAX_KIND)
                val kind =
                    kindText?.let { value ->
                        LineKind.ORDERABLE.firstOrNull { it.name == value }
                            ?: null.also {
                                extra +=
                                    FieldError(
                                        "$path.$KIND",
                                        FieldErrorCode.NOT_ALLOWED_VALUE,
                                        mapOf("allowed" to LineKind.ORDERABLE.map { k -> k.name }),
                                    )
                            }
                    }
                val product =
                    when (kind) {
                        LineKind.INVENTARIO -> line.uuid(PRODUCT_ID)
                        null -> line.optionalUuid(PRODUCT_ID)
                        else -> {
                            val sent = raw?.get(index)?.get(PRODUCT_ID)
                            if (sent != null && !sent.isNull) extra += FieldError("$path.$PRODUCT_ID", FieldErrorCode.NOT_ALLOWED_VALUE)
                            null
                        }
                    }
                val description =
                    line.string(
                        DESCRIPTION,
                        required = kind != null && kind != LineKind.INVENTARIO,
                        maxLength = MAX_DESCRIPTION,
                        trim = true,
                        singleLine = true,
                    )
                val quantity = line.integer(QUANTITY, 1, MAX_QUANTITY)
                // BR-AST-007 (slice 19a stage 2): an asset line in whole units, 1 to 100.
                if (kind == LineKind.ACTIVO_FIJO && quantity != null) assetUnitsError("$path.$QUANTITY", quantity)?.let { extra += it }
                val unitPrice = line.integer(UNIT_PRICE, 1, MAX_UNIT_PRICE)
                if (quantity != null && unitPrice != null && amountOf(quantity, unitPrice) !in 1..MAX_AMOUNT) {
                    extra += FieldError(path, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_AMOUNT))
                }
                // BR-PUR-008 (slice 12c): an INVENTARIO line in the base unit instead of its card's presentation (decision 2).
                val inBaseUnit = line.patchBoolean(IN_BASE_UNIT) ?: false
                val account = line.optionalUuid(ACCOUNT_ID)
                kind?.let { k ->
                    DraftLine(k, product, description, quantity ?: 0, unitPrice ?: 0, inBaseUnit && k == LineKind.INVENTARIO, account)
                }
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return DraftCommand(
            orderDate = checkNotNull(orderDate),
            requiredDate = checkNotNull(requiredDate),
            supplierId = checkNotNull(supplier),
            branchId = checkNotNull(branch),
            costCenterId = costCenter,
            businessLineId = businessLine,
            quoteReference = quote,
            notes = notes,
            lines = checkNotNull(parsed).map { checkNotNull(it) },
        )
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

    private fun answer(order: PurchaseOrderResponse): ResponseEntity<PurchaseOrderResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(order.version)).body(order)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        private val MIN_ORDER_DATE: LocalDate = LocalDate.of(2000, 1, 1)
        const val PATH = "/api/v1/purchase-orders"
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"1\"`"
        const val STATUS = "status"
        const val SUPPLIER_ID = "supplierId"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val ACCOUNT_ID = "accountId"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val AWAITING = "awaiting"
        const val REVISION = "revision"
        const val REVISION_PENDING = "PENDIENTE"
        const val REVISION_IF_MATCH_TEXT = "The revision's version the client read (`revisions[].version`), quoted: `\"1\"`"
        const val INVOICE_ID = "invoiceId"
        const val LINE_NO = "lineNo"
        const val MAX_REVISION = 100_000
        const val ORDER_DATE = "orderDate"
        const val REQUIRED_DATE = "requiredDate"
        const val QUOTE_REFERENCE = "quoteReference"
        const val NOTES = "notes"
        const val CURRENCY = "currency"
        const val LINES = "lines"
        const val KIND = "kind"
        const val PRODUCT_ID = "productId"
        const val DATE = "date"
        const val DESCRIPTION = "description"
        const val QUANTITY = "quantity"
        const val UNIT_PRICE = "unitPrice"
        const val IN_BASE_UNIT = "inBaseUnit"
        const val REASON = "reason"
        const val CURRENCY_GTQ = "GTQ"
        const val MAX_Q = 50
        const val MAX_QUOTE = 60
        const val MAX_NOTES = 500
        const val MAX_REASON = 500
        const val MAX_DESCRIPTION = 200
        const val MAX_KIND = 30
        const val MAX_LINES = 50
        const val MAX_QUANTITY = 1_000_000_000L
        const val MAX_UNIT_PRICE = 1_000_000_000_000L
        const val MAX_AMOUNT = 1_000_000_000_000L
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
