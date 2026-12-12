package com.bbacore.purchasing.imp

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
import com.bbacore.purchasing.pur.PurPermissions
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

/** UC-PUR-020..026, UC-PUR-030, UC-PUR-031: the import files, their DUCAs and their advances (BR-PUR-015..017, BR-PUR-021, slice 16c). */
@RestController
@Tag(name = "PUR")
internal class ImportFileController(
    private val files: ImportFileService,
    private val closes: ImportCloseService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-PUR-020: offset paging, default `-fileDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("fileDate", "number", "status"),
            defaultSort = listOf(SortKey("fileDate", descending = true)),
            filters = setOf(SUPPLIER_ID, STATUS, BRANCH_ID, FROM, TO, Q),
        )

    @RequiresPermission(PurPermissions.IMPORT_FILE_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listImportFiles", summary = "UC-PUR-020: List the import files")
    @Parameter(name = SUPPLIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = ImportFileStatus::class)))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "File date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = TO, `in` = ParameterIn.QUERY, description = "File date, inclusive", schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the IMP number, the shipment reference or the supplier's name, any case",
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
        description = "`fileDate`, `number`, `status`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<ImportFileSummary> {
        val list = listSpec.parse(request.parameterMap)
        val supplier = single(list, SUPPLIER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(SUPPLIER_ID) }
        val statuses =
            list.filter(STATUS).map { value ->
                ImportFileStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS)
            }
        val branch = single(list, BRANCH_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        return files.list(list, ImportFileFilter(supplier, statuses, branch, from, to, q))
    }

    @RequiresPermission(PurPermissions.IMPORT_FILE_READ)
    @GetMapping("$PATH/{id}")
    @Operation(
        operationId = "getImportFile",
        summary = "UC-PUR-021: See an import file with its lines, rubros, DUCA, advances and documents",
    )
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<ImportFileResponse> = answer(files.get(uuid(id)))

    @RequiresPermission(PurPermissions.IMPORT_FILE_CREATE)
    @PostMapping(PATH)
    @Operation(
        operationId = "createImportFile",
        summary = "UC-PUR-022: Open an import file of a supplier from abroad",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The open file",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = ImportFileResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ImportFileRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parseCreate(body)
        val answer =
            idempotency.run(key, "POST", PATH, body, session.userId) {
                val created = files.create(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }
        return answer.toResponseEntity()
    }

    @RequiresPermission(PurPermissions.IMPORT_FILE_CREATE)
    @PatchMapping("$PATH/{id}")
    @Operation(
        operationId = "updateImportFile",
        summary = "UC-PUR-023: Change an open import file, tick its rubros reviewed, replace its lines",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ImportFilePatchRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ImportFileResponse> {
        val fileId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(files.update(fileId, version, parsePatch(body), session))
    }

    @RequiresPermission(PurPermissions.IMPORT_FILE_CREATE)
    @PostMapping("$PATH/{id}/cancel")
    @Operation(operationId = "cancelImportFile", summary = "UC-PUR-030: Cancel an import file with nothing attached, with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ImportFileCancelRequest::class))])
    fun cancel(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ImportFileResponse> {
        val fileId = uuid(id)
        val reason = reason(body)
        return answer(files.cancel(fileId, IfMatch.parse(ifMatch), reason, session))
    }

    @RequiresPermission(PurPermissions.IMPORT_FILE_CLOSE)
    @PostMapping("$PATH/{id}/close")
    @Operation(
        operationId = "requestImportClose",
        summary = "UC-PUR-027: Request the close of an import file; the checks run and another person approves",
    )
    fun requestClose(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ImportFileResponse> = answer(closes.request(uuid(id), IfMatch.parse(ifMatch), session))

    @RequiresPermission(PurPermissions.IMPORT_FILE_APPROVE)
    @PostMapping("$PATH/{id}/close/approve")
    @Operation(
        operationId = "approveImportClose",
        summary = "UC-PUR-028: Approve the close: the checks again, the costs allocated, the entry posted and the stock entered",
    )
    fun approveClose(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ImportFileResponse> = answer(closes.approve(uuid(id), IfMatch.parse(ifMatch), session))

    @RequiresPermission(PurPermissions.IMPORT_FILE_APPROVE)
    @PostMapping("$PATH/{id}/close/reject")
    @Operation(operationId = "rejectImportClose", summary = "UC-PUR-029: Reject the close with a reason; the file goes back to open")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ImportCloseRejectRequest::class))])
    fun rejectClose(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ImportFileResponse> {
        val fileId = uuid(id)
        val reason = reason(body)
        return answer(closes.reject(fileId, IfMatch.parse(ifMatch), reason, session))
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_POST)
    @PostMapping("$PATH/{id}/ducas")
    @Operation(
        operationId = "recordImportDuca",
        summary = "UC-PUR-024: Record the DUCA of an import file; it fixes the file's rate and posts the DAI and the IVA",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The posted DUCA",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = DucaResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DucaRequest::class))])
    fun recordDuca(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fileId = uuid(id)
        val command = parseDuca(body)
        val answer =
            idempotency.run(key, "POST", "$PATH/$fileId/ducas", body, session.userId) {
                val created = files.recordDuca(fileId, command, session)
                Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(created.version)), created)
            }
        return answer.toResponseEntity()
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_VOID)
    @PostMapping("$DUCA_PATH/{id}/void")
    @Operation(operationId = "voidImportDuca", summary = "UC-PUR-025: Void a DUCA, by another person than its recorder, with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DucaVoidRequest::class))])
    fun voidDuca(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<DucaResponse> {
        val ducaId = uuid(id)
        val reason = reason(body)
        val voided = files.voidDuca(ducaId, IfMatch.parse(ifMatch), reason, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(voided.version)).body(voided)
    }

    @RequiresPermission(PurPermissions.IMPORT_FILE_CREATE)
    @PostMapping("$PATH/{id}/advances")
    @Operation(operationId = "attachImportAdvance", summary = "UC-PUR-031: Attach an import advance of the file's supplier to the file")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ImportAdvanceAttachRequest::class))])
    fun attachAdvance(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ImportFileResponse> {
        val fileId = uuid(id)
        val fields = JsonBody.of(body, ADVANCE_ID)
        val advance = fields.uuid(ADVANCE_ID)
        fields.validate()
        return answer(files.attachAdvance(fileId, checkNotNull(advance), session))
    }

    @RequiresPermission(PurPermissions.IMPORT_FILE_CREATE)
    @PostMapping("$PATH/{id}/advances/{advanceId}/detach")
    @Operation(operationId = "detachImportAdvance", summary = "UC-PUR-026: Detach an advance's leftover from the file, with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ImportAdvanceDetachRequest::class))])
    fun detachAdvance(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable advanceId: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ImportFileResponse> {
        val fileId = uuid(id)
        val advance = uuid(advanceId)
        val reason = reason(body)
        return answer(files.detachAdvance(fileId, advance, IfMatch.parse(ifMatch), reason, session))
    }

    // ---- parsing ------------------------------------------------------------------------------------------------------------------

    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_TEXT, trim = true)
        fields.validate()
        return checkNotNull(reason)
    }

    /** UC-PUR-022 E1: every fault of the body in one answer; the file date not after today. */
    private fun parseCreate(body: JsonNode?): ImportFileCommand {
        val fields = JsonBody.of(body, SUPPLIER_ID, BRANCH_ID, FILE_DATE, ETA, SHIPMENT_REF, LINES)
        val extra = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        val supplier = fields.uuid(SUPPLIER_ID)
        val branch = fields.uuid(BRANCH_ID)
        val date =
            fields.date(FILE_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(FILE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                if (it.isBefore(MIN_DATE)) extra += FieldError(FILE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_DATE.toString()))
            }
        val eta = optionalDate(body, ETA, extra)
        val ref = fields.string(SHIPMENT_REF, required = false, maxLength = MAX_REF, trim = true, singleLine = true)
        val lines = parseLines(fields, body, extra)
        finish(fields, extra)
        return ImportFileCommand(checkNotNull(supplier), checkNotNull(branch), checkNotNull(date), eta, ref, checkNotNull(lines))
    }

    private fun parsePatch(body: JsonNode?): ImportFilePatch {
        val fields = JsonBody.of(body, ETA, SHIPMENT_REF, RUBROS_REVIEWED, LINES)
        val extra = mutableListOf<FieldError>()
        val eta = optionalDate(body, ETA, extra)
        val ref = fields.string(SHIPMENT_REF, required = false, maxLength = MAX_REF, trim = true, singleLine = true)
        val reviewed =
            body?.get(RUBROS_REVIEWED)?.let { node ->
                if (node.isNull || !node.isArray || node.size() > ImportRubro.COSTS.size) {
                    extra += FieldError(RUBROS_REVIEWED, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "array"))
                    null
                } else {
                    node.mapIndexedNotNull { index, item ->
                        ImportRubro.COSTS.firstOrNull { item.isString && it.name == item.stringValue() }
                            ?: null.also {
                                extra +=
                                    FieldError(
                                        "$RUBROS_REVIEWED[$index]",
                                        FieldErrorCode.NOT_ALLOWED_VALUE,
                                        mapOf("allowed" to ImportRubro.COSTS.map { r -> r.name }),
                                    )
                            }
                    }
                }
            }
        val lines = if (body?.has(LINES) == true) parseLines(fields, body, extra) else null
        finish(fields, extra)
        return ImportFilePatch(
            etaGiven = body?.has(ETA) == true,
            eta = eta,
            shipmentGiven = body?.has(SHIPMENT_REF) == true,
            shipmentRef = ref,
            rubrosReviewed = reviewed,
            lines = lines,
        )
    }

    private fun parseLines(
        fields: JsonBody,
        body: JsonNode?,
        extra: MutableList<FieldError>,
    ): List<ImportLineCommand>? {
        val raw = body?.get(LINES)
        if (raw != null && raw.isArray && (raw.size() > MAX_LINES || raw.size() == 0)) {
            extra += FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES))
            return null
        }
        val objects = fields.objects(LINES, MAX_LINES, PRODUCT_ID, QUANTITY, AMOUNT_USD) ?: return null
        val parsed =
            objects.map { line ->
                val product = line.uuid(PRODUCT_ID)
                val quantity = line.integer(QUANTITY, 1, MAX_FIGURE)
                val amount = line.integer(AMOUNT_USD, 1, MAX_FIGURE)
                if (product != null && quantity != null && amount != null) ImportLineCommand(product, quantity, amount) else null
            }
        return if (parsed.any { it == null }) null else parsed.map { checkNotNull(it) }
    }

    private fun parseDuca(body: JsonNode?): DucaCommand {
        val fields = JsonBody.of(body, DUCA_NUMBER, DUCA_DATE, DAI, IVA)
        val extra = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        val number = fields.string(DUCA_NUMBER, required = true, maxLength = MAX_DUCA_NUMBER, trim = true, singleLine = true)
        val date =
            fields.date(DUCA_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(DUCA_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                if (it.isBefore(MIN_DATE)) extra += FieldError(DUCA_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_DATE.toString()))
            }
        val dai = fields.integer(DAI, 0, MAX_FIGURE)
        val iva = fields.integer(IVA, 0, MAX_FIGURE)
        if (dai != null && iva != null && dai + iva == 0L) extra += FieldError(DAI, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1))
        finish(fields, extra)
        return DucaCommand(checkNotNull(number), checkNotNull(date), checkNotNull(dai), checkNotNull(iva))
    }

    /** An optional date: absent or `null` is null; anything that is not `YYYY-MM-DD` is `INVALID_FORMAT`. */
    private fun optionalDate(
        body: JsonNode?,
        field: String,
        extra: MutableList<FieldError>,
    ): LocalDate? {
        val node = body?.get(field)
        if (node == null || node.isNull) return null
        val parsed =
            if (node.isString &&
                DATE_FORMAT.matches(node.stringValue())
            ) {
                runCatching { LocalDate.parse(node.stringValue()) }.getOrNull()
            } else {
                null
            }
        if (parsed == null) extra += FieldError(field, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "date"))
        return parsed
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

    private fun answer(file: ImportFileResponse): ResponseEntity<ImportFileResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(file.version)).body(file)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/import-files"
        const val DUCA_PATH = "/api/v1/import-ducas"
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"1\"`"
        const val SUPPLIER_ID = "supplierId"
        const val STATUS = "status"
        const val BRANCH_ID = "branchId"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val FILE_DATE = "fileDate"
        const val ETA = "eta"
        const val SHIPMENT_REF = "shipmentRef"
        const val RUBROS_REVIEWED = "rubrosReviewed"
        const val LINES = "lines"
        const val PRODUCT_ID = "productId"
        const val QUANTITY = "quantity"
        const val AMOUNT_USD = "amountUsd"
        const val DUCA_NUMBER = "ducaNumber"
        const val DUCA_DATE = "ducaDate"
        const val DAI = "dai"
        const val IVA = "iva"
        const val ADVANCE_ID = "advanceId"
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_REF = 80
        const val MAX_DUCA_NUMBER = 40
        const val MAX_TEXT = 500
        const val MAX_LINES = 500
        const val MAX_FIGURE = 1_000_000_000_000L
        val MIN_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
