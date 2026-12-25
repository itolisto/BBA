package com.bbacore.sales.sal

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.xlsx.XlsxWriter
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
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.YearMonth
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-SAL-050..059 (V270 build, T-AR slice A2): the monthly batch to RR.HH., its return, the holds and the ledger of an associate
 * (BR-SAL-047, BR-SAL-048, BR-SAL-049). One endpoint per use case.
 */
@RestController
@Tag(name = "SAL")
internal class StoreCreditBatchController(
    private val batches: StoreCreditBatchService,
    private val ledger: StoreCreditLedgerService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("month", "total"),
            defaultSort = listOf(SortKey("month", descending = true)),
            filters = setOf(STATUS),
        )

    // ---- UC-SAL-050 ---------------------------------------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.STORE_CREDIT_READ)
    @GetMapping("$PATH/preview")
    @Operation(operationId = "previewStoreCreditBatch", summary = "UC-SAL-050: The month's store-credit batch, sent or still a preview")
    @Parameter(name = MONTH, `in` = ParameterIn.QUERY, schema = Schema(type = "string", example = "2026-12"))
    fun preview(request: HttpServletRequest): StoreCreditBatchPreviewResponse = batches.preview(month(request) ?: batches.currentMonth())

    // ---- UC-SAL-051 ---------------------------------------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.STORE_CREDIT_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listStoreCreditBatches", summary = "UC-SAL-051: List the store-credit batches")
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        array = ArraySchema(schema = Schema(implementation = StoreCreditBatchStatus::class)),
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
        description = "`month` (default, descending) or `total`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): StoreCreditBatchListResponse {
        val list = listSpec.parse(request.parameterMap)
        val statuses =
            list
                .filter(STATUS)
                .map { value -> StoreCreditBatchStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
                .toSet()
        return batches.list(statuses, list)
    }

    // ---- UC-SAL-052 ---------------------------------------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.STORE_CREDIT_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getStoreCreditBatch", summary = "UC-SAL-052: See a store-credit batch")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<StoreCreditBatchResponse> = answer(batches.get(uuid(id)))

    // ---- UC-SAL-053 ---------------------------------------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.STORE_CREDIT_PREPARE)
    @PostMapping(PATH)
    @Operation(
        operationId = "emitStoreCreditBatch",
        summary = "UC-SAL-053: Emit the month's store-credit batch for RR.HH.",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The batch, EMITIDA",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = StoreCreditBatchResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = StoreCreditEmitRequest::class))])
    fun emit(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, MONTH)
        val text = fields.string(MONTH, required = true, maxLength = 7, trim = true, pattern = MONTH_FORMAT)
        fields.validate()
        val month = parseMonth(checkNotNull(text), MONTH)
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created = batches.emit(month, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    // ---- UC-SAL-054 ---------------------------------------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.STORE_CREDIT_READ)
    @GetMapping("$PATH/{id}/file")
    @Operation(
        operationId = "downloadStoreCreditBatchFile",
        summary = "UC-SAL-054: Download the batch's workbook for RR.HH. (.xlsx)",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The workbook, sheet PLANILLA",
                content = [Content(mediaType = XlsxWriter.MEDIA_TYPE, schema = Schema(type = "string", format = "binary"))],
            ),
        ],
    )
    fun file(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<ByteArray> {
        val (name, bytes) = batches.file(uuid(id))
        return download(name, bytes)
    }

    // ---- UC-SAL-055 ---------------------------------------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.STORE_CREDIT_PREPARE)
    @PutMapping("$PATH/{id}/return")
    @Operation(operationId = "loadStoreCreditReturn", summary = "UC-SAL-055: Load RR.HH.'s return of a store-credit batch")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = StoreCreditReturnRequest::class))])
    fun loadReturn(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<StoreCreditBatchResponse> {
        val batchId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, BATCH, PERIOD, ROWS)
        val batch = fields.string(BATCH, required = false, maxLength = 36, trim = true)
        val period = fields.string(PERIOD, required = false, maxLength = 7, trim = true)
        val items = fields.objects(ROWS, MAX_ROWS, SAP, GROCERIES, SOUVENIRS)
        val rows =
            items?.map { item ->
                val sap = item.string(SAP, required = true, maxLength = 20, trim = true, singleLine = true)
                val groceries = if (item.has(GROCERIES)) item.integer(GROCERIES, Long.MIN_VALUE, Long.MAX_VALUE) else 0L
                val souvenirs = if (item.has(SOUVENIRS)) item.integer(SOUVENIRS, Long.MIN_VALUE, Long.MAX_VALUE) else 0L
                if (sap != null && groceries != null && souvenirs != null) ReturnRowCommand(sap, groceries, souvenirs) else null
            }
        fields.validate()
        val command = ReturnCommand(batch, period, checkNotNull(rows).map { checkNotNull(it) })
        return answer(batches.loadReturn(batchId, version, command, session))
    }

    // ---- UC-SAL-056 ---------------------------------------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.STORE_CREDIT_POST)
    @PostMapping("$PATH/{id}/apply")
    @Operation(
        operationId = "applyStoreCreditReturn",
        summary = "UC-SAL-056: Apply RR.HH.'s return, one receipt per associate",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The batch, APLICADA",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = StoreCreditBatchResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = StoreCreditApplyRequest::class))])
    fun apply(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val batchId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val command = applyCommand(body)
        return idempotency
            .run(key, "POST", "$PATH/$batchId/apply", body, session.userId) {
                val applied = batches.apply(batchId, version, command, session)
                Created(200, mapOf(HttpHeaders.ETAG to IfMatch.etag(applied.version)), applied)
            }.toResponseEntity()
    }

    /**
     * The body of UC-SAL-056. With money received, the deposit's three fields are required. With `received` 0 the batch is closed
     * without deductions (A6): the client says so in `closeWithoutDeductions`, so that nothing is closed by accident, and sends no
     * deposit.
     */
    private fun applyCommand(body: JsonNode?): ApplyCommand {
        val fields = JsonBody.of(body, REFERENCE, PAY_DATE, BANK_ACCOUNT_ID, RECEIVED, CLOSE_WITHOUT_DEDUCTIONS)
        val received = fields.integer(RECEIVED, 0, MAX_AMOUNT)
        val confirmed = fields.patchBoolean(CLOSE_WITHOUT_DEDUCTIONS)
        if (received == 0L) {
            fields.validate()
            val refused =
                listOfNotNull(CLOSE_WITHOUT_DEDUCTIONS.takeIf { confirmed != true }?.let { FieldError(it, FieldErrorCode.REQUIRED) }) +
                    listOf(REFERENCE, PAY_DATE, BANK_ACCOUNT_ID)
                        .filter { fields.has(it) }
                        .map { FieldError(it, FieldErrorCode.NOT_ALLOWED_VALUE) }
            if (refused.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused)
            return ApplyCommand(0, null)
        }
        val reference = fields.string(REFERENCE, required = true, maxLength = 40, trim = true, pattern = REFERENCE_FORMAT)
        val payDate = fields.date(PAY_DATE)
        val bank = fields.uuid(BANK_ACCOUNT_ID)
        fields.validate()
        if (confirmed == true) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(CLOSE_WITHOUT_DEDUCTIONS, FieldErrorCode.NOT_ALLOWED_VALUE)),
            )
        }
        val deposit = ApplyDeposit(checkNotNull(reference), checkNotNull(payDate), checkNotNull(bank))
        return ApplyCommand(checkNotNull(received), deposit)
    }

    // ---- UC-SAL-057 ---------------------------------------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.STORE_CREDIT_PREPARE)
    @PostMapping("/api/v1/sales/{id}/store-credit/reconcile")
    @Operation(operationId = "reconcileStoreCreditSale", summary = "UC-SAL-057: Reconcile an invoice held out of the store-credit batch")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = StoreCreditReconcileRequest::class))])
    fun reconcile(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<StoreCreditReconcileResponse> {
        val saleId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, KIND, GROCERIES_OUTSIDE, SOUVENIRS_OUTSIDE, INSTALMENTS, REASON)
        val kind = fields.string(KIND, required = true, maxLength = 20, trim = true)
        if (kind != null && kind !in KINDS) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(invalidKind()))
        val groceries = if (fields.has(GROCERIES_OUTSIDE)) fields.integer(GROCERIES_OUTSIDE, 0, MAX_AMOUNT) else null
        val souvenirs = if (fields.has(SOUVENIRS_OUTSIDE)) fields.integer(SOUVENIRS_OUTSIDE, 0, MAX_AMOUNT) else null
        val instalments = if (fields.has(INSTALMENTS)) fields.integer(INSTALMENTS, 1, MAX_INSTALMENTS.toLong())?.toInt() else null
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, minLength = MIN_REASON)
        fields.validate()
        val response =
            ledger.reconcile(
                saleId,
                version,
                ReconcileCommand(checkNotNull(kind), groceries, souvenirs, instalments, checkNotNull(reason)),
                session,
            )
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(response.planVersion)).body(response)
    }

    // ---- UC-SAL-058, UC-SAL-059 ---------------------------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.STORE_CREDIT_READ)
    @GetMapping("$LEDGER")
    @Operation(operationId = "storeCreditLedger", summary = "UC-SAL-058: An associate's store-credit ledger")
    @Parameter(name = MONTH, `in` = ParameterIn.QUERY, schema = Schema(type = "string", example = "2026-12"))
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "uuid"))
    fun ledger(request: HttpServletRequest): StoreCreditLedgerResponse =
        ledger.ledger(month(request) ?: batches.currentMonth(), customer(request))

    @RequiresPermission(SalPermissions.STORE_CREDIT_READ)
    @GetMapping("$LEDGER.xlsx")
    @Operation(
        operationId = "storeCreditLedgerFile",
        summary = "UC-SAL-059: An associate's store-credit ledger as a workbook (.xlsx)",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The workbook, sheet CEDULA",
                content = [Content(mediaType = XlsxWriter.MEDIA_TYPE, schema = Schema(type = "string", format = "binary"))],
            ),
        ],
    )
    @Parameter(name = MONTH, `in` = ParameterIn.QUERY, schema = Schema(type = "string", example = "2026-12"))
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "uuid"))
    fun ledgerFile(request: HttpServletRequest): ResponseEntity<ByteArray> {
        val (name, bytes) = ledger.ledgerFile(month(request) ?: batches.currentMonth(), customer(request))
        return download(name, bytes)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    private fun month(request: HttpServletRequest): YearMonth? {
        val values = request.parameterMap[MONTH]?.filter { it.isNotEmpty() }.orEmpty()
        if (values.size > 1) throw invalid(MONTH)
        return values.firstOrNull()?.let { parseQueryMonth(it) }
    }

    private fun parseQueryMonth(text: String): YearMonth {
        val parsed = if (MONTH_FORMAT.matches(text)) runCatching { YearMonth.parse(text) }.getOrNull() else null
        if (parsed == null || parsed.isBefore(YearMonth.of(2026, 1))) throw invalid(MONTH)
        return parsed
    }

    private fun parseMonth(
        text: String,
        field: String,
    ): YearMonth {
        val parsed = runCatching { YearMonth.parse(text) }.getOrNull()
        if (parsed == null || parsed.isBefore(YearMonth.of(2026, 1))) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(field, FieldErrorCode.INVALID_FORMAT),
                    ),
            )
        }
        return parsed
    }

    private fun invalidKind() = FieldError(KIND, FieldErrorCode.INVALID_FORMAT)

    private fun customer(request: HttpServletRequest): UUID {
        val values = request.parameterMap[CUSTOMER_ID]?.filter { it.isNotEmpty() }.orEmpty()
        if (values.size != 1) throw invalid(CUSTOMER_ID)
        return JsonBody.parseUuid(values.single()) ?: throw invalid(CUSTOMER_ID)
    }

    private fun download(
        name: String,
        bytes: ByteArray,
    ): ResponseEntity<ByteArray> =
        ResponseEntity
            .ok()
            .contentType(MediaType.parseMediaType(XlsxWriter.MEDIA_TYPE))
            .header(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition
                    .attachment()
                    .filename(name)
                    .build()
                    .toString(),
            ).body(bytes)

    private fun answer(batch: StoreCreditBatchResponse): ResponseEntity<StoreCreditBatchResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(batch.version)).body(batch)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/store-credit-batches"
        const val LEDGER = "/api/v1/store-credit/ledger"
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"1\"`"
        const val MONTH = "month"
        const val STATUS = "status"
        const val CUSTOMER_ID = "customerId"
        const val BATCH = "batch"
        const val PERIOD = "period"
        const val ROWS = "rows"
        const val SAP = "sap"
        const val GROCERIES = "groceries"
        const val SOUVENIRS = "souvenirs"
        const val REFERENCE = "reference"
        const val PAY_DATE = "payDate"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val RECEIVED = "received"
        const val CLOSE_WITHOUT_DEDUCTIONS = "closeWithoutDeductions"
        const val KIND = "kind"
        const val GROCERIES_OUTSIDE = "groceriesOutside"
        const val SOUVENIRS_OUTSIDE = "souvenirsOutside"
        const val INSTALMENTS = "instalments"
        const val REASON = "reason"
        const val MAX_ROWS = 5000
        const val MAX_AMOUNT = 1_000_000_000_000L
        const val MAX_INSTALMENTS = 120
        const val MAX_REASON = 500
        const val MIN_REASON = 5
        val KINDS = setOf("OUTSIDE_PAYMENT", "CHANGED", "OUT_OF_RANGE", "THIRD_PURCHASE")
        val MONTH_FORMAT = Regex("^\\d{4}-\\d{2}$")
        val REFERENCE_FORMAT = Regex("^[A-Za-z0-9/ -]{1,40}$")
    }
}

internal data class StoreCreditEmitRequest(
    @field:Schema(description = "`YYYY-MM`", example = "2026-12") val month: String,
)

internal data class StoreCreditReturnRequestRow(
    @field:Schema(description = "The associate's SAP code (column B of the workbook)") val sap: String,
    @field:Schema(description = "Abarrotes returned, cents") val groceries: Long,
    @field:Schema(description = "Souvenirs returned, cents") val souvenirs: Long,
)

internal data class StoreCreditReturnRequest(
    @field:Schema(description = "The workbook's batch id (cell L7); a different one is refused") val batch: String?,
    @field:Schema(description = "The workbook's period `YYYY-MM` (cell D5); a different one is refused") val period: String?,
    val rows: List<StoreCreditReturnRequestRow>,
)

internal data class StoreCreditApplyRequest(
    @field:Schema(description = "RR.HH.'s one bank reference, claimed once by the batch; absent when `received` is 0")
    val reference: String?,
    @field:Schema(description = "Required with money received; absent when `received` is 0") val payDate: java.time.LocalDate?,
    @field:Schema(description = "Required with money received; absent when `received` is 0") val bankAccountId: UUID?,
    @field:Schema(description = "Cents received; equal to the return's total, 0 when RR.HH. deducted nothing") val received: Long,
    @field:Schema(description = "`true`, and only then, to close the batch without deductions (`received` 0)")
    val closeWithoutDeductions: Boolean?,
)

internal data class StoreCreditReconcileRequest(
    @field:Schema(description = "`OUTSIDE_PAYMENT`, `CHANGED`, `OUT_OF_RANGE` or `THIRD_PURCHASE`") val kind: String,
    @field:Schema(description = "With the first two: Abarrotes settled outside the batch, cents") val groceriesOutside: Long?,
    @field:Schema(description = "With the first two: Souvenirs settled outside the batch, cents") val souvenirsOutside: Long?,
    @field:Schema(description = "With the last two: the Souvenirs instalments, 1 to 120") val instalments: Int?,
    val reason: String,
)
