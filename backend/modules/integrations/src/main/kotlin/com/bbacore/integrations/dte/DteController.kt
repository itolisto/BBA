package com.bbacore.integrations.dte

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
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.SupplierInvoices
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
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-INT-001..006: the DTEs the company received, imported from SAT (increment 10b; the import, the analysis and the discard with
 * stage 1, the records UC-INT-004 and UC-INT-005 with stage 2).
 *
 * The import's body comes from the browser, so every field is checked against the database's own check on its column before
 * anything is written (no input reaches a `500`): the NIT normalised as BR-SUP-007 and then in the supplier's form, the codes
 * upper-cased and matched with ASCII classes, the texts trimmed with their control characters refused (a tab allowed in the
 * issuer's name only), each integer bounded by its column.
 */
@RestController
@RequestMapping("/api/v1/dte-batches")
@Tag(name = "INT")
internal class DteController(
    private val imports: DteImportService,
    private val batches: DteBatchService,
    private val records: DteRecordService,
    private val lineReads: DteLineService,
    private val invoices: SupplierInvoices,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-INT-001: offset paging, default -importedAt (then the id).
    private val batchSpec =
        ListSpec(
            sortable = setOf(DteBatchService.IMPORTED_AT, DteBatchService.DATE_FROM),
            defaultSort = listOf(SortKey(DteBatchService.IMPORTED_AT, descending = true)),
            filters = setOf(IMPORTED_FROM, IMPORTED_TO, Q),
        )

    // UC-INT-003: offset paging of the rows, default issueDate (then the position, then the id).
    private val rowSpec =
        ListSpec(
            sortable = setOf(DteBatchService.ISSUE_DATE, DteBatchService.POSITION, DteBatchService.ISSUER, DteBatchService.TOTAL),
            defaultSort = listOf(SortKey(DteBatchService.ISSUE_DATE)),
            filters = setOf(STATUS, BULK_READY, ALERT, Q),
        )

    @RequiresPermission(IntPermissions.DTE_IMPORT_READ)
    @GetMapping
    @Operation(operationId = "listDteBatches", summary = "UC-INT-001: List the batches of received DTEs")
    @Parameter(name = IMPORTED_FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = IMPORTED_TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "The file name, contains",
        schema = Schema(type = "string", maxLength = 100),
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
        description = "`importedAt`, `dateFrom`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<DteBatchResponse> {
        val list = batchSpec.parse(request.parameterMap)
        val from = date(list, IMPORTED_FROM)
        val to = date(list, IMPORTED_TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(IMPORTED_FROM)
        return batches.list(list, BatchFilter(from, to, text(list)))
    }

    @RequiresPermission(IntPermissions.DTE_IMPORT_CREATE)
    @PostMapping
    @Operation(
        operationId = "importDteBatch",
        summary = "UC-INT-002: Import a SAT file of received DTEs",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The batch, with `import`",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = DteBatchResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ImportDteBatchRequest::class))])
    fun import(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parseImport(body)
        return idempotency
            .run(key, "POST", "/api/v1/dte-batches", body, session.userId) {
                val batch = imports.import(command, session)
                Created(
                    CREATED,
                    mapOf(HttpHeaders.LOCATION to "/api/v1/dte-batches/${batch.id}", HttpHeaders.ETAG to IfMatch.etag(batch.version)),
                    batch,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(IntPermissions.DTE_IMPORT_READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getDteBatch", summary = "UC-INT-003: See a batch and its analysed rows")
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable: a state of the analysis",
        array = ArraySchema(schema = Schema(implementation = DteRowState::class)),
    )
    @Parameter(name = BULK_READY, `in` = ParameterIn.QUERY, schema = Schema(type = "boolean"))
    @Parameter(name = ALERT, `in` = ParameterIn.QUERY, schema = Schema(type = "boolean"))
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "The NIT, the issuer's name, the series or the number, contains, ignoring case and accents",
        schema = Schema(type = "string", maxLength = 100),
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
        description = "`issueDate`, `position`, `issuer`, `total`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<DteBatchResponse> {
        val list = rowSpec.parse(request.parameterMap)
        val states =
            list.filter(STATUS).mapTo(mutableSetOf()) { value ->
                DteRowState.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS)
            }
        val filter = RowFilter(states, bool(list, BULK_READY), bool(list, ALERT), text(list))
        val batch = batches.get(uuid(id), list, filter, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(batch.version)).body(batch)
    }

    @RequiresPermission(IntPermissions.DTE_IMPORT_READ)
    @GetMapping("/{id}/rows/{rowId}/lines")
    @Operation(
        operationId = "listDteRowLines",
        summary = "UC-INT-011: See a row's lines with the map's answer for each; also needs `product.read`",
    )
    fun lines(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable rowId: String,
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): DteRowLinesResponse {
        // Not paged, in line order: no filter or sort parameter is taken.
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw invalid(it) }
        return lineReads.lines(uuid(id), uuid(rowId), session)
    }

    @RequiresPermission(IntPermissions.DTE_IMPORT_CREATE)
    @PostMapping("/{id}/rows/{rowId}/discard")
    @Operation(operationId = "discardDteRow", summary = "UC-INT-006: Discard a row")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DiscardDteRowRequest::class))])
    fun discard(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable rowId: String,
        @Parameter(description = "The row's version, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<DteRowResponse> {
        val fields = JsonBody.of(body, REASON)
        // A single line (the column refuses every control character, as every reason of the schema; UC-INT-006 E2 allows line breaks).
        val reason = fields.string(REASON, required = true, maxLength = REASON_LENGTH, trim = true, singleLine = true)
        fields.validate()
        val batchId = uuid(id)
        val row = uuid(rowId)
        val version = IfMatch.parse(ifMatch)
        val discarded = batches.discard(batchId, row, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(discarded.version)).body(discarded)
    }

    @RequiresPermission(IntPermissions.DTE_IMPORT_CREATE)
    @PostMapping("/{id}/rows/{rowId}/record")
    @Operation(
        operationId = "recordDteRow",
        summary = "UC-INT-004: Record a row as a supplier invoice, with UC-PAY-003's body; also needs `supplier_invoice.post`",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The row, `REGISTRADA` with its invoice",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = DteRowResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(ref = "#/components/schemas/SupplierInvoiceRequest"))])
    fun record(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable rowId: String,
        @Parameter(description = "The row's version, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        requirePost(session) // E1, before the body (step 3)
        val batchId = uuid(id)
        val row = uuid(rowId)
        val version = IfMatch.parse(ifMatch) // E5
        val command = invoices.parse(body) // E2: UC-PAY-003's parser
        return idempotency
            .run(key, "POST", "/api/v1/dte-batches/$batchId/rows/$row/record", body, session.userId) {
                val recorded = records.record(batchId, row, version, command, session)
                Created(OK, mapOf(HttpHeaders.ETAG to IfMatch.etag(recorded.version)), recorded)
            }.toResponseEntity()
    }

    @RequiresPermission(IntPermissions.DTE_IMPORT_CREATE)
    @PostMapping("/{id}/record")
    @Operation(
        operationId = "recordDteRows",
        summary = "UC-INT-005: Record the ready rows in bulk as one-line expense invoices; also needs `supplier_invoice.post`",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The batch, with `recorded`",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = DteBatchResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = RecordDteRowsRequest::class))])
    fun recordBulk(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The batch's version, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        requirePost(session) // E1, before the body (step 3)
        val batchId = uuid(id)
        val version = IfMatch.parse(ifMatch) // E6
        // E2: the branch and 1 to 50 distinct row ids; nothing else (the lines, the accounts and the dates are the rows').
        val fields = JsonBody.of(body, BRANCH_ID, ROW_IDS)
        val extra = mutableListOf<FieldError>()
        val branch = fields.uuid(BRANCH_ID)
        val raw = body?.get(ROW_IDS)
        val rowIds = mutableListOf<UUID>()
        when {
            raw == null || raw.isNull -> extra += FieldError(ROW_IDS, FieldErrorCode.REQUIRED)
            !raw.isArray -> extra += FieldError(ROW_IDS, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "array"))
            raw.size() == 0 || raw.size() > MAX_BULK ->
                extra += FieldError(ROW_IDS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_BULK))
            else ->
                raw.forEachIndexed { index, item ->
                    val parsed = item.takeIf { it.isString }?.let { JsonBody.parseUuid(it.stringValue()) }
                    when {
                        parsed == null -> extra += FieldError("$ROW_IDS[$index]", FieldErrorCode.INVALID_FORMAT, mapOf("format" to "uuid"))
                        parsed in rowIds -> extra += FieldError("$ROW_IDS[$index]", FieldErrorCode.NOT_UNIQUE)
                        else -> rowIds += parsed
                    }
                }
        }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return idempotency
            .run(key, "POST", "/api/v1/dte-batches/$batchId/record", body, session.userId) {
                val batch = records.recordBulk(batchId, version, checkNotNull(branch), rowIds, session)
                Created(OK, mapOf(HttpHeaders.ETAG to IfMatch.etag(batch.version)), batch)
            }.toResponseEntity()
    }

    /** UC-INT-004 and UC-INT-005 E1: recording also needs `supplier_invoice.post` (purchasing checks it again). */
    private fun requirePost(session: CurrentSession) {
        if (IntPermissions.SUPPLIER_INVOICE_POST !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to IntPermissions.SUPPLIER_INVOICE_POST))
        }
    }

    // ---- UC-INT-002's body ------------------------------------------------------------------------------------------------------

    /** UC-INT-002 E2: every fault of the body in one answer. */
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun parseImport(body: JsonNode?): DteImportCommand {
        val fields = JsonBody.of(body, SOURCE, FILE_NAME, FILE_SHA256, FILES, OMITTED_ROWS, ROWS)
        val extra = mutableListOf<FieldError>()
        val source =
            fields.string(SOURCE, required = true, maxLength = CODE_LENGTH, trim = true)?.let {
                if (it in
                    SOURCES
                ) {
                    it
                } else {
                    null.also { _ ->
                        extra +=
                            FieldError(SOURCE, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to SOURCES))
                    }
                }
            }
        val xml = source == DteImportCommand.XML
        val fileName = fields.string(FILE_NAME, required = true, maxLength = NAME_LENGTH, trim = true, singleLine = true)
        val sha = fields.string(FILE_SHA256, required = false, maxLength = SHA_LENGTH, trim = true, pattern = SHA_FORMAT)
        if (xml && sha != null) extra += FieldError(FILE_SHA256, FieldErrorCode.NOT_ALLOWED_VALUE)
        val files = parseFiles(fields, body?.get(FILES), source, extra)
        val omitted = optionalInteger(body?.get(OMITTED_ROWS), OMITTED_ROWS, 0, MAX_OMITTED, extra) ?: 0
        val today = BusinessDate.today(clock)
        val raw = body?.get(ROWS)
        val rows = mutableListOf<DteImportRow>()
        val maxRows = if (xml) MAX_XML_ROWS else MAX_ROWS
        var loadLines = 0
        if (raw != null && raw.isArray && (raw.size() == 0 || raw.size() > maxRows)) {
            extra += FieldError(ROWS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to maxRows))
        } else {
            fields.objects(ROWS, MAX_ROWS, *ROW_FIELDS)?.forEachIndexed { index, item ->
                val path = "$ROWS[$index]"
                val node = raw?.get(index)
                val nit =
                    item.string(ISSUER_NIT, required = true, maxLength = NIT_LENGTH, trim = true, singleLine = true)?.let {
                        normaliseNit(it) ?: null.also { extra += FieldError("$path.$ISSUER_NIT", FieldErrorCode.INVALID_FORMAT) }
                    }
                // A tab is allowed in the issuer's name, as in a bank's texts; no other control character (the column's check).
                val name =
                    item.string(ISSUER_NAME, required = true, maxLength = NAME_LENGTH, trim = true)?.let { text ->
                        if (text.any { Character.isISOControl(it) && it != '\t' }) {
                            null.also { extra += FieldError("$path.$ISSUER_NAME", FieldErrorCode.INVALID_FORMAT) }
                        } else {
                            text
                        }
                    }
                val type = code(item, DTE_TYPE, required = true, TYPE_FORMAT, "$path.$DTE_TYPE", extra)
                val series = item.string(SERIES, required = true, maxLength = DTE_PART_LENGTH, trim = true, pattern = DTE_PART)
                val number = item.string(NUMBER, required = true, maxLength = DTE_PART_LENGTH, trim = true, pattern = DTE_PART)
                val authorization = item.optionalUuid(AUTHORIZATION)
                val date =
                    item.date(ISSUE_DATE)?.let {
                        when {
                            it.isBefore(FIRST_DATE) ->
                                null.also { _ ->
                                    extra +=
                                        FieldError("$path.$ISSUE_DATE", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to FIRST_DATE.toString()))
                                }
                            it.isAfter(today) ->
                                null.also { _ ->
                                    extra += FieldError("$path.$ISSUE_DATE", FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                                }
                            else -> it
                        }
                    }
                val sat =
                    item.string(SAT_STATUS, required = true, maxLength = CODE_LENGTH, trim = true)?.uppercase(Locale.ROOT)?.let {
                        if (it in SAT_STATES) {
                            it
                        } else {
                            null.also { _ ->
                                extra += FieldError("$path.$SAT_STATUS", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to SAT_STATES))
                            }
                        }
                    }
                val currencySent = node?.get(CURRENCY)?.let { !it.isNull } ?: false
                val currency = if (currencySent) code(item, CURRENCY, required = true, CURRENCY_FORMAT, "$path.$CURRENCY", extra) else GTQ
                val total = item.integer(TOTAL, 1, MAX_TOTAL)
                val vat = optionalInteger(node?.get(VAT), "$path.$VAT", 0, total ?: MAX_TOTAL, extra)
                val idp = optionalInteger(node?.get(IDP), "$path.$IDP", 0, total ?: MAX_TOTAL, extra)
                if (total != null && vat != null && idp != null && vat + idp > total) {
                    extra += FieldError("$path.$IDP", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 0, "max" to total - vat))
                }
                // Slice 17-rest (BR-INT-009): the receiver and the lines come only with an XML load.
                val receiverSent = node?.get(RECEIVER_NIT)?.let { !it.isNull } ?: false
                val linesSent = node?.get(LINES)?.let { !it.isNull } ?: false
                if (!xml && source != null && receiverSent) extra += FieldError("$path.$RECEIVER_NIT", FieldErrorCode.NOT_ALLOWED_VALUE)
                if (!xml && source != null && linesSent) extra += FieldError("$path.$LINES", FieldErrorCode.NOT_ALLOWED_VALUE)
                val receiver =
                    if (xml && receiverSent) {
                        item.string(RECEIVER_NIT, required = false, maxLength = NIT_LENGTH, trim = true, singleLine = true)?.let {
                            normaliseNit(it) ?: null.also { extra += FieldError("$path.$RECEIVER_NIT", FieldErrorCode.INVALID_FORMAT) }
                        }
                    } else {
                        null
                    }
                val lines = if (xml) parseLines(item, node?.get(LINES), path, extra) else emptyList()
                loadLines += lines.size
                if (nit != null &&
                    name != null &&
                    type != null &&
                    series != null &&
                    number != null &&
                    date != null &&
                    sat != null &&
                    currency != null &&
                    total != null
                ) {
                    rows +=
                        DteImportRow(nit, name, type, series, number, authorization, date, sat, currency, total, vat, idp, receiver, lines)
                }
            }
        }
        if (loadLines > MAX_LOAD_LINES) extra += FieldError(ROWS, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to MAX_LOAD_LINES))
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return DteImportCommand(
            checkNotNull(fileName),
            sha?.lowercase(Locale.ROOT),
            omitted.toInt(),
            rows,
            checkNotNull(source),
            files,
        )
    }

    /** An XML load's `files` (1 to 200 `{ name, sha256 }`, BR-INT-009); refused with any other source. */
    private fun parseFiles(
        fields: JsonBody,
        raw: JsonNode?,
        source: String?,
        extra: MutableList<FieldError>,
    ): List<DteImportFile> {
        val sent = raw != null && !raw.isNull
        if (source != DteImportCommand.XML) {
            if (sent && source != null) extra += FieldError(FILES, FieldErrorCode.NOT_ALLOWED_VALUE)
            return emptyList()
        }
        if (raw != null && raw.isArray && (raw.size() == 0 || raw.size() > MAX_FILES)) {
            extra += FieldError(FILES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_FILES))
            return emptyList()
        }
        return fields
            .objects(FILES, MAX_FILES, FILE_NAME_FIELD, SHA256)
            ?.mapNotNull { file ->
                val name = file.string(FILE_NAME_FIELD, required = true, maxLength = NAME_LENGTH, trim = true, singleLine = true)
                val sha = file.string(SHA256, required = true, maxLength = SHA_LENGTH, trim = true, pattern = SHA_FORMAT)
                if (name != null && sha != null) DteImportFile(name, sha.lowercase(Locale.ROOT)) else null
            }.orEmpty()
    }

    /** An XML row's `lines` (1 to 200, BR-INT-009, UC-INT-002 E2 as revised); each tax at most the line's total. */
    private fun parseLines(
        item: JsonBody,
        raw: JsonNode?,
        path: String,
        extra: MutableList<FieldError>,
    ): List<DteImportLine> {
        if (raw != null && raw.isArray && (raw.size() == 0 || raw.size() > MAX_LINES)) {
            extra += FieldError("$path.$LINES", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES))
            return emptyList()
        }
        return item
            .objects(LINES, MAX_LINES, *LINE_FIELDS)
            ?.mapIndexedNotNull { index, line ->
                val at = "$path.$LINES[$index]"
                val node = raw?.get(index)
                // A tab is allowed in the description, as in the issuer's name; no other control character (the column's check).
                val description =
                    line.string(DESCRIPTION, required = true, maxLength = DESCRIPTION_LENGTH, trim = true)?.let { text ->
                        if (text.any { Character.isISOControl(it) && it != '\t' }) {
                            null.also { extra += FieldError("$at.$DESCRIPTION", FieldErrorCode.INVALID_FORMAT) }
                        } else {
                            text
                        }
                    }
                val unit = line.string(UNIT, required = false, maxLength = UNIT_LENGTH, trim = true, singleLine = true) ?: ""
                val kind =
                    line.string(KIND, required = true, maxLength = CODE_LENGTH, trim = true)?.uppercase(Locale.ROOT)?.let {
                        if (it in
                            KINDS
                        ) {
                            it
                        } else {
                            null.also { _ ->
                                extra +=
                                    FieldError("$at.$KIND", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to KINDS))
                            }
                        }
                    }
                val quantity = line.integer(QUANTITY, 1, MAX_QUANTITY)
                val total = line.integer(TOTAL, 0, MAX_TOTAL)
                val cap = total ?: MAX_TOTAL
                val vat = optionalInteger(node?.get(VAT), "$at.$VAT", 0, cap, extra) ?: 0
                val idp = optionalInteger(node?.get(IDP), "$at.$IDP", 0, cap, extra) ?: 0
                val other = optionalInteger(node?.get(OTHER_TAX), "$at.$OTHER_TAX", 0, cap, extra) ?: 0
                if (description != null && kind != null && quantity != null && total != null) {
                    DteImportLine(description, unit, kind, quantity, total, vat, idp, other)
                } else {
                    null
                }
            }.orEmpty()
    }

    /** A code upper-cased and matched whole with an ASCII [format] (the column's check); `INVALID_FORMAT` otherwise. */
    @Suppress("LongParameterList")
    private fun code(
        item: JsonBody,
        name: String,
        required: Boolean,
        format: Regex,
        path: String,
        extra: MutableList<FieldError>,
    ): String? =
        item.string(name, required = required, maxLength = CODE_LENGTH, trim = true, singleLine = true)?.uppercase(Locale.ROOT)?.let {
            if (format.matches(it)) it else null.also { extra += FieldError(path, FieldErrorCode.INVALID_FORMAT) }
        }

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

    // ---- query parameters -------------------------------------------------------------------------------------------------------

    private fun text(list: ListRequest): String? {
        val q = list.filter(Q)
        if (q.size > 1) throw invalid(Q)
        return q.singleOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.also {
            if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
        }
    }

    private fun bool(
        list: ListRequest,
        name: String,
    ): Boolean? =
        single(list, name)?.let {
            when (it) {
                "true" -> true
                "false" -> false
                else -> throw invalid(name)
            }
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

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        private const val CREATED = 201
        private const val OK = 200
        private const val MAX_BULK = 50
        const val BRANCH_ID = "branchId"
        const val ROW_IDS = "rowIds"
        const val IMPORTED_FROM = "importedFrom"
        const val IMPORTED_TO = "importedTo"
        const val Q = "q"
        const val STATUS = "status"
        const val BULK_READY = "bulkReady"
        const val ALERT = "alert"
        const val SOURCE = "source"
        const val FILE_NAME = "fileName"
        const val FILE_SHA256 = "fileSha256"
        const val OMITTED_ROWS = "omittedRows"
        const val ROWS = "rows"
        const val ISSUER_NIT = "issuerNit"
        const val ISSUER_NAME = "issuerName"
        const val DTE_TYPE = "dteType"
        const val SERIES = "series"
        const val NUMBER = "number"
        const val AUTHORIZATION = "authorization"
        const val ISSUE_DATE = "issueDate"
        const val SAT_STATUS = "satStatus"
        const val CURRENCY = "currency"
        const val TOTAL = "total"
        const val VAT = "vat"
        const val IDP = "idp"
        const val REASON = "reason"
        const val FILES = "files"
        const val FILE_NAME_FIELD = "name"
        const val SHA256 = "sha256"
        const val RECEIVER_NIT = "receiverNit"
        const val LINES = "lines"
        const val DESCRIPTION = "description"
        const val UNIT = "unit"
        const val KIND = "kind"
        const val QUANTITY = "quantity"
        const val OTHER_TAX = "otherTax"
        val ROW_FIELDS =
            arrayOf(
                ISSUER_NIT,
                ISSUER_NAME,
                DTE_TYPE,
                SERIES,
                NUMBER,
                AUTHORIZATION,
                ISSUE_DATE,
                SAT_STATUS,
                CURRENCY,
                TOTAL,
                VAT,
                IDP,
                RECEIVER_NIT,
                LINES,
            )
        val LINE_FIELDS = arrayOf(DESCRIPTION, UNIT, KIND, QUANTITY, TOTAL, VAT, IDP, OTHER_TAX)
        val SOURCES = listOf(DteImportCommand.CSV, DteImportCommand.XLSX, DteImportCommand.XML)
        val KINDS = listOf("B", "S")
        const val MAX_XML_ROWS = 200
        const val MAX_FILES = 200
        const val MAX_LINES = 200
        const val MAX_LOAD_LINES = 2000
        const val MAX_QUANTITY = 999_999_999_999L
        const val DESCRIPTION_LENGTH = 500
        const val UNIT_LENGTH = 40
        const val CSV = "CSV"
        const val GTQ = "GTQ"
        val SAT_STATES = listOf("VIGENTE", "ANULADO")
        const val MAX_ROWS = 2000
        const val MAX_OMITTED = 1_000_000L
        const val MAX_TOTAL = 1_000_000_000_000L
        const val MAX_Q = 100
        const val NAME_LENGTH = 200
        const val NIT_LENGTH = 20
        const val DTE_PART_LENGTH = 20
        const val CODE_LENGTH = 100
        const val SHA_LENGTH = 64
        const val REASON_LENGTH = 500
        val FIRST_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        val SHA_FORMAT = Regex("^[0-9a-fA-F]{64}$")
        val DTE_PART = Regex("^[A-Za-z0-9-]+$")
        val TYPE_FORMAT = Regex("^[A-Z]{2,10}$")
        val CURRENCY_FORMAT = Regex("^[A-Z]{3}$")
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        private val NIT = Regex("^[1-9][0-9]{0,11}[0-9K]$")

        /**
         * BR-SUP-007 (as partners' suppliers keep it): digits and K, upper case, without leading zeros; punctuation goes, any other
         * letter or a K that is not last is refused, and what is left is the supplier's form (2 to 13 characters, the column's check).
         * Null when [text] is not a NIT.
         */
        fun normaliseNit(text: String): String? {
            val characters = text.uppercase(Locale.ROOT).filter { it in '0'..'9' || it == 'K' }
            if (characters.length != text.count { it.isLetterOrDigit() }) return null
            return characters.trimStart('0').takeIf { NIT.matches(it) }
        }
    }
}
