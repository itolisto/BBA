package com.bbacore.treasury.rec

import com.bbacore.kernel.SortKey
import com.bbacore.ledger.api.BookLineRef
import com.bbacore.org.api.DimensionKind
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
import com.bbacore.treasury.tre.BankMovementKind
import com.bbacore.treasury.tre.BankMovementResponse
import com.bbacore.treasury.tre.BankMovementService
import com.bbacore.treasury.tre.TrePermissions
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
import org.springframework.web.bind.annotation.DeleteMapping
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
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-TRE-009..013, UC-TRE-019..025: the bank statements and their reconciliation (increment 10a, stage 1). */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "TRE")
internal class StatementController(
    private val imports: StatementImportService,
    private val queries: StatementQueryService,
    private val matches: MatchService,
    private val closes: CloseService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-TRE-010: offset paging, default -period (then the bank account's name, then the id).
    private val statementSpec =
        ListSpec(
            sortable = setOf("period", "bankAccount"),
            defaultSort = listOf(SortKey("period", descending = true)),
            filters = setOf(BANK_ACCOUNT_ID, YEAR, STATUS),
        )

    // UC-TRE-020: offset paging, default date (then batch, position, id).
    private val lineSpec =
        ListSpec(sortable = setOf("date", "amount"), defaultSort = listOf(SortKey("date")), filters = setOf(STATUS, Q, CARRIED))

    // UC-TRE-021: offset paging, default date (then the posting order, the line).
    private val bookSpec =
        ListSpec(sortable = setOf("date", "amount"), defaultSort = listOf(SortKey("date")), filters = setOf(MATCHED, FROM, TO, Q, AMOUNT))

    // ---- UC-TRE-009 ---------------------------------------------------------------------------------------------------------------

    @RequiresPermission(TrePermissions.BANK_RECONCILE)
    @PostMapping("/bank-accounts/{id}/statements")
    @Operation(
        operationId = "importBankStatement",
        summary = "UC-TRE-009: Import a bank statement's lines for a month of a bank account",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The statement, created (201) or appended to (200), with `import`",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = BankStatementResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ImportStatementRequest::class))])
    fun import(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parseImport(body)
        val bankAccountId = uuid(id)
        return idempotency
            .run(key, "POST", "/api/v1/bank-accounts/$bankAccountId/statements", body, session.userId) {
                val outcome = imports.import(bankAccountId, command, session)
                Created(
                    if (outcome.created) CREATED else OK,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/bank-statements/${outcome.statement.id}",
                        HttpHeaders.ETAG to IfMatch.etag(outcome.statement.version),
                    ),
                    outcome.statement,
                )
            }.toResponseEntity()
    }

    // ---- UC-TRE-010, UC-TRE-019, UC-TRE-020, UC-TRE-021, UC-TRE-022 ---------------------------------------------------------------

    @RequiresPermission(TrePermissions.BANK_READ)
    @GetMapping("/bank-statements")
    @Operation(operationId = "listBankStatements", summary = "UC-TRE-010: List the bank statements")
    @Parameter(name = BANK_ACCOUNT_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = YEAR, `in` = ParameterIn.QUERY, schema = Schema(type = "integer"))
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "With none, ABIERTO and CERRADO",
        array = ArraySchema(schema = Schema(implementation = StatementStatus::class)),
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
        description = "`period`, `bankAccount`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<BankStatementResponse> {
        val list = statementSpec.parse(request.parameterMap)
        val account = single(list, BANK_ACCOUNT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BANK_ACCOUNT_ID) }
        val year = single(list, YEAR)?.let { text -> text.takeIf { YEAR_FORMAT.matches(it) }?.toInt() ?: throw invalid(YEAR) }
        val statuses =
            list.filter(STATUS).map { value ->
                StatementStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS)
            }
        return queries.list(list, StatementFilter(account, year, statuses))
    }

    @RequiresPermission(TrePermissions.BANK_READ)
    @GetMapping("/bank-statements/{id}")
    @Operation(operationId = "getBankStatement", summary = "UC-TRE-019: See a bank statement and its reconciliation")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<BankStatementResponse> = answer(queries.get(uuid(id)))

    @RequiresPermission(TrePermissions.BANK_READ)
    @GetMapping("/bank-statements/{id}/lines")
    @Operation(operationId = "listBankStatementLines", summary = "UC-TRE-020: List a statement's lines")
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "With none, the live lines",
        array = ArraySchema(schema = Schema(implementation = StatementLineStatus::class)),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Description or reference",
        schema = Schema(type = "string", maxLength = 50),
    )
    @Parameter(
        name = CARRIED,
        `in` = ParameterIn.QUERY,
        description = "Also the earlier statements' pending lines, first",
        schema = Schema(type = "boolean"),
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
        description = "`date`, `amount`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun lines(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        request: HttpServletRequest,
    ): ListResponse<StatementLineResponse> {
        val list = lineSpec.parse(request.parameterMap)
        if (list.offset + list.size > MAX_ROWS_DEEP) throw invalid("page") // as UC-TRE-016 (security review LOW-5)
        val statuses =
            list.filter(STATUS).map { value -> StatementLineStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        return queries.lines(uuid(id), list, LineFilter(statuses, text(list), bool(list, CARRIED) ?: false))
    }

    @RequiresPermission(TrePermissions.BANK_READ)
    @GetMapping("/bank-statements/{id}/book-items")
    @Operation(operationId = "listBankStatementBookItems", summary = "UC-TRE-021: List a statement's book items")
    @Parameter(name = MATCHED, `in` = ParameterIn.QUERY, description = "Those matched in this statement", schema = Schema(type = "boolean"))
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Entry number, reference or concept",
        schema = Schema(type = "string", maxLength = 50),
    )
    @Parameter(name = AMOUNT, `in` = ParameterIn.QUERY, description = "Signed cents", schema = Schema(type = "integer", format = "int64"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`date`, `amount`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun bookItems(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        request: HttpServletRequest,
    ): ListResponse<BookItemResponse> {
        val list = bookSpec.parse(request.parameterMap)
        if (list.offset + list.size > MAX_ROWS_DEEP) throw invalid("page") // as UC-TRE-016 (security review LOW-5)
        val from = date(list, FROM)
        val to = date(list, TO)
        val amount =
            single(list, AMOUNT)?.let { text ->
                text.takeIf { AMOUNT_FORMAT.matches(it) }?.toLongOrNull() ?: throw invalid(AMOUNT)
            }
        return queries.bookItems(uuid(id), list, BookItemFilter(bool(list, MATCHED) ?: false, from, to, text(list), amount))
    }

    @RequiresPermission(TrePermissions.BANK_RECONCILE)
    @GetMapping("/bank-statements/{id}/suggestions")
    @Operation(operationId = "suggestBankMatches", summary = "UC-TRE-022: Suggest matches of a statement's lines with book items")
    fun suggestions(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        request: HttpServletRequest,
    ): SuggestionsResponse {
        request.parameterMap.keys
            .sorted()
            .firstOrNull()
            ?.let { throw invalid(it) } // E2: no parameter
        return queries.suggestions(uuid(id))
    }

    // ---- UC-TRE-011, UC-TRE-023, UC-TRE-012 ---------------------------------------------------------------------------------------

    @RequiresPermission(TrePermissions.BANK_RECONCILE)
    @PostMapping("/bank-statements/{id}/matches")
    @Operation(
        operationId = "createBankMatch",
        summary = "UC-TRE-011: Match statement lines with book items (book items alone outside one document chain need bank.approve too)",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new match",
                headers = [Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = BankMatchResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CreateMatchRequest::class))])
    fun match(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val (lineIds, items) = parseMatch(body)
        val statementId = uuid(id)
        return idempotency
            .run(key, "POST", "/api/v1/bank-statements/$statementId/matches", body, session.userId) {
                val created = matches.match(statementId, lineIds, items, session)
                Created(
                    CREATED,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/bank-statements/$statementId/matches/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(TrePermissions.BANK_RECONCILE)
    @DeleteMapping("/bank-statements/{id}/matches/{matchId}")
    @Operation(operationId = "removeBankMatch", summary = "UC-TRE-023: Remove a match of an open statement")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReasonRequest::class))])
    fun removeMatch(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable matchId: String,
        @Parameter(description = "The match's version, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BankMatchResponse> {
        val statementId = uuid(id)
        val match = uuid(matchId)
        val version = IfMatch.parse(ifMatch)
        val removed = matches.remove(statementId, match, version, reason(body), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(removed.version)).body(removed)
    }

    @RequiresPermission(TrePermissions.BANK_MOVEMENT_CREATE)
    @PostMapping("/bank-statements/{id}/lines/{lineId}/movement")
    @Operation(
        operationId = "recordBankMovementFromLine",
        summary = "UC-TRE-012: Record a bank movement from a statement line, matched with it (needs bank.reconcile too)",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new movement, with its match",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = BankMovementResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = LineMovementRequest::class))])
    fun movementFromLine(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable lineId: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parseMovement(body)
        val statementId = uuid(id)
        val line = uuid(lineId)
        return idempotency
            .run(key, "POST", "/api/v1/bank-statements/$statementId/lines/$line/movement", body, session.userId) {
                val created = matches.recordFromLine(statementId, line, command, session)
                Created(
                    CREATED,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/bank-movements/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    // ---- UC-TRE-013, UC-TRE-024, UC-TRE-025 ---------------------------------------------------------------------------------------

    @RequiresPermission(TrePermissions.BANK_RECONCILE)
    @PostMapping("/bank-statements/{id}/close")
    @Operation(operationId = "closeBankStatement", summary = "UC-TRE-013: Close a month's reconciliation")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CloseStatementRequest::class))])
    fun close(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"14\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BankStatementResponse> {
        val statementId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, CLOSING_BALANCE)
        val closing = fields.integer(CLOSING_BALANCE, -MAX_BALANCE, MAX_BALANCE)
        fields.validate()
        return answer(closes.close(statementId, version, checkNotNull(closing), session))
    }

    @RequiresPermission(TrePermissions.BANK_APPROVE)
    @PostMapping("/bank-statements/{id}/reopen")
    @Operation(operationId = "reopenBankStatement", summary = "UC-TRE-024: Reopen a closed reconciliation (not by its closer)")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReasonRequest::class))])
    fun reopen(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"9\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BankStatementResponse> {
        val statementId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(closes.reopen(statementId, version, reason(body), session))
    }

    @RequiresPermission(TrePermissions.BANK_RECONCILE)
    @PostMapping("/bank-statements/{id}/discard")
    @Operation(operationId = "discardBankStatementLines", summary = "UC-TRE-025: Discard statement lines, a batch or the whole statement")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DiscardLinesRequest::class))])
    fun discard(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BankStatementResponse> {
        val statementId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val (target, reason) = parseDiscard(body)
        return answer(closes.discard(statementId, version, target, reason, session))
    }

    // ---- bodies -------------------------------------------------------------------------------------------------------------------

    /** UC-TRE-009 E2: every fault of the body in one answer. */
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun parseImport(body: JsonNode?): ImportCommand {
        val fields = JsonBody.of(body, YEAR, MONTH, SOURCE, FILE_NAME, FILE_SHA256, FORMAT, OPENING_BALANCE, SKIP_DUPLICATES, LINES)
        val extra = mutableListOf<FieldError>()
        val year = fields.integer(YEAR, MIN_YEAR.toLong(), MAX_YEAR.toLong())?.toInt()
        val month = fields.integer(MONTH, 1, MONTHS.toLong())?.toInt()
        val today = BusinessDate.today(clock)
        if (year != null && month != null && LocalDate.of(year, month, 1).isAfter(today.withDayOfMonth(1))) {
            extra += FieldError(MONTH, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to "${today.year}-%02d".format(today.monthValue)))
        }
        val source =
            fields.string(SOURCE, required = true, maxLength = 10)?.let { value ->
                StatementSource.entries.firstOrNull { it.name == value }
                    ?: null.also {
                        extra +=
                            FieldError(
                                SOURCE,
                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                mapOf(
                                    "allowed" to StatementSource.entries.map { s -> s.name },
                                ),
                            )
                    }
            }
        var fileName: String? = null
        var sha: String? = null
        var format: StatementFormatResponse? = null
        when (source) {
            StatementSource.CSV -> {
                fileName = fields.string(FILE_NAME, required = true, maxLength = MAX_FILE_NAME, trim = true, singleLine = true)
                sha = fields.string(FILE_SHA256, required = false, maxLength = SHA_LENGTH, trim = true, pattern = SHA_FORMAT)
                format = parseFormat(body?.get(FORMAT), extra)
            }
            StatementSource.MANUAL ->
                listOf(FORMAT, FILE_NAME, FILE_SHA256).filter { fields.has(it) }.forEach {
                    extra +=
                        FieldError(it, FieldErrorCode.UNKNOWN_FIELD)
                }
            null -> Unit
        }
        val openingNode = body?.get(OPENING_BALANCE)
        val openingSent = openingNode != null && !openingNode.isNull
        val opening = optionalInteger(openingNode, OPENING_BALANCE, -MAX_BALANCE, MAX_BALANCE, extra)
        val skip = optionalBoolean(body?.get(SKIP_DUPLICATES), SKIP_DUPLICATES, extra) ?: false
        val raw = body?.get(LINES)
        val lines = mutableListOf<ImportLine>()
        // A5 (slice 13b, BR-TRE-009 as revised): a month the bank shows no movement in is typed with no lines; a file has some.
        val minLines = if (source == StatementSource.MANUAL) 0 else 1
        if (raw != null && raw.isArray && (raw.size() < minLines || raw.size() > MAX_LINES)) {
            extra += FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to minLines, "max" to MAX_LINES))
        } else {
            val items = fields.objects(LINES, MAX_LINES, DATE, DESCRIPTION, REFERENCE, AMOUNT, BALANCE)
            items?.forEachIndexed { index, item ->
                val path = "$LINES[$index]"
                val node = raw?.get(index)
                val date = item.date(DATE)
                if (date != null && year != null && month != null && (date.year != year || date.monthValue != month)) {
                    extra += FieldError("$path.$DATE", FieldErrorCode.OUT_OF_RANGE)
                }
                val description = bankText(item, node, DESCRIPTION, MAX_DESCRIPTION, path, extra)
                val reference = bankText(item, node, REFERENCE, MAX_REFERENCE, path, extra)
                val amount = item.integer(AMOUNT, -MAX_LINE_AMOUNT, MAX_LINE_AMOUNT)
                if (amount ==
                    0L
                ) {
                    extra +=
                        FieldError("$path.$AMOUNT", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to -MAX_LINE_AMOUNT, "max" to MAX_LINE_AMOUNT))
                }
                val balance = optionalInteger(node?.get(BALANCE), "$path.$BALANCE", -MAX_BALANCE, MAX_BALANCE, extra)
                if (date != null && amount != null && amount != 0L) lines += ImportLine(date, description, reference, amount, balance)
            }
        }
        validate(fields, extra)
        return ImportCommand(
            year = checkNotNull(year),
            month = checkNotNull(month),
            source = checkNotNull(source),
            fileName = fileName,
            fileSha256 = sha?.lowercase(),
            format = format,
            openingSent = openingSent,
            openingBalance = opening,
            skipDuplicates = skip,
            lines = lines,
        )
    }

    /** The CSV mapping of UC-TRE-009 ("API Endpoint"): columns 1 to 100; either one signed amount or a debit and a credit column. */
    private fun parseFormat(
        node: JsonNode?,
        extra: MutableList<FieldError>,
    ): StatementFormatResponse? {
        if (node == null || node.isNull) return null.also { extra += FieldError(FORMAT, FieldErrorCode.REQUIRED) }
        if (!node.isObject) return null.also { extra += FieldError(FORMAT, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "object")) }
        val before = extra.size
        node.propertyNames().filterNot { it in FORMAT_MEMBERS }.sorted().forEach {
            extra +=
                FieldError("$FORMAT.$it", FieldErrorCode.UNKNOWN_FIELD)
        }

        fun column(
            name: String,
            required: Boolean,
        ): Int? {
            val value = node.get(name)
            if ((value == null || value.isNull) &&
                required
            ) {
                return null.also { extra += FieldError("$FORMAT.$name", FieldErrorCode.REQUIRED) }
            }
            return optionalInteger(value, "$FORMAT.$name", 1, MAX_COLUMN.toLong(), extra)?.toInt()
        }

        fun choice(
            name: String,
            allowed: List<String>,
        ): String? {
            val value = node.get(name)
            return when {
                value == null || value.isNull -> null.also { extra += FieldError("$FORMAT.$name", FieldErrorCode.REQUIRED) }
                !value.isString || value.stringValue() !in allowed ->
                    null.also { extra += FieldError("$FORMAT.$name", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to allowed)) }
                else -> value.stringValue()
            }
        }
        val date = column("dateColumn", required = true)
        val description = column("descriptionColumn", required = false)
        val reference = column("referenceColumn", required = false)
        val amount = column("amountColumn", required = false)
        val signed = node.get("amountColumn")?.isNull == false
        val debit = column("debitColumn", required = !signed)
        val credit = column("creditColumn", required = !signed)
        if (signed) {
            listOf("debitColumn", "creditColumn").filter { node.get(it)?.isNull == false }.forEach {
                extra += FieldError("$FORMAT.$it", FieldErrorCode.NOT_ALLOWED_VALUE)
            }
        }
        val balance = column("balanceColumn", required = false)
        val dateFormat = choice("dateFormat", DATE_FORMATS)
        val separator = choice("decimalSeparator", DECIMAL_SEPARATORS)
        val skipRows = optionalInteger(node.get("skipRows"), "$FORMAT.skipRows", 0, MAX_SKIP_ROWS, extra)?.toInt()
        val header = optionalBoolean(node.get("headerRow"), "$FORMAT.headerRow", extra)
        val debitPositive = optionalBoolean(node.get("debitPositive"), "$FORMAT.debitPositive", extra)
        if (extra.size > before) return null
        return StatementFormatResponse(
            dateColumn = checkNotNull(date),
            descriptionColumn = description,
            referenceColumn = reference,
            amountColumn = amount,
            debitColumn = debit,
            creditColumn = credit,
            balanceColumn = balance,
            dateFormat = checkNotNull(dateFormat),
            decimalSeparator = checkNotNull(separator),
            skipRows = skipRows,
            headerRow = header,
            debitPositive = debitPositive,
        )
    }

    /**
     * A bank's text of a line (UC-TRE-009 E2): optional, trimmed, null when empty; a tab is allowed, any other control character is
     * `INVALID_FORMAT`.
     */
    @Suppress("LongParameterList")
    private fun bankText(
        item: JsonBody,
        node: JsonNode?,
        name: String,
        max: Int,
        path: String,
        extra: MutableList<FieldError>,
    ): String? {
        val text = item.string(name, required = false, maxLength = max, trim = true) ?: return null
        if (text.any { Character.isISOControl(it) && it != '\t' }) {
            return null.also { extra += FieldError("$path.$name", FieldErrorCode.INVALID_FORMAT) }
        }
        return text.takeIf { node?.get(name)?.isString == true }
    }

    /** UC-TRE-011 E2 and E6. */
    private fun parseMatch(body: JsonNode?): Pair<List<UUID>, List<BookLineRef>> {
        val fields = JsonBody.of(body, LINE_IDS, ITEMS)
        val extra = mutableListOf<FieldError>()
        val lineIds = uuids(body?.get(LINE_IDS), LINE_IDS, MAX_MATCH_SIDE, required = true, extra)
        val rawItems = body?.get(ITEMS)
        val items = mutableListOf<BookLineRef>()
        if (rawItems != null && rawItems.isArray && rawItems.size() > MAX_MATCH_SIDE) {
            extra += FieldError(ITEMS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_MATCH_SIDE))
        } else {
            fields.objects(ITEMS, MAX_MATCH_SIDE, ENTRY_ID, LINE_NO)?.forEachIndexed { index, item ->
                val entry = item.uuid(ENTRY_ID)
                val raw = rawItems?.get(index)?.get(LINE_NO)
                val lineNo =
                    when {
                        raw == null || raw.isNull -> null.also { extra += FieldError("$ITEMS[$index].$LINE_NO", FieldErrorCode.REQUIRED) }
                        !raw.isIntegralNumber || !raw.canConvertToInt() || raw.intValue() < 1 ->
                            null.also {
                                extra +=
                                    FieldError("$ITEMS[$index].$LINE_NO", FieldErrorCode.INVALID_FORMAT, mapOf("format" to "integer"))
                            }
                        else -> raw.intValue()
                    }
                if (entry != null && lineNo != null) {
                    val ref = BookLineRef(entry, lineNo)
                    if (ref in items) extra += FieldError("$ITEMS[$index]", FieldErrorCode.NOT_UNIQUE) else items += ref
                }
            }
        }
        validate(fields, extra)
        val lines = checkNotNull(lineIds)
        // E6 (BR-TRE-011): an item at least, never many to many; no line only with two or more items (A5, 10a-2).
        if (items.isEmpty() || (lines.size > 1 && items.size > 1) || (lines.isEmpty() && items.size < 2)) {
            throw ApiException(
                com.bbacore.treasury.tre.TreErrorCode.TRE_MATCH_SHAPE_INVALID,
                mapOf("lines" to lines.size, "items" to items.size),
            )
        }
        return lines to items
    }

    /** UC-TRE-012 E2: UC-TRE-007's body without the bank account and the amount; the date and the reference are optional. */
    private fun parseMovement(body: JsonNode?): LineMovementCommand {
        val fields =
            JsonBody.of(
                body,
                KIND,
                DATE,
                CONCEPT,
                COUNTERPART_ACCOUNT_ID,
                DESTINATION_BANK_ACCOUNT_ID,
                BANK_REFERENCE,
                *BankMovementService.DIMENSION_FIELD.values.toTypedArray(),
            )
        val extra = mutableListOf<FieldError>()
        val kind =
            fields.string(KIND, required = true, maxLength = 30)?.let { value ->
                BankMovementKind.entries.firstOrNull { it.name == value }
                    ?: null.also {
                        extra +=
                            FieldError(
                                KIND,
                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                mapOf(
                                    "allowed" to BankMovementKind.entries.map { k -> k.name },
                                ),
                            )
                    }
            }
        val date = if (body?.get(DATE)?.isNull == false) fields.date(DATE) else null
        val concept = fields.string(CONCEPT, required = true, maxLength = CONCEPT_LENGTH, trim = true, singleLine = true)
        val reference = fields.string(BANK_REFERENCE, required = false, maxLength = REFERENCE_LENGTH, trim = true, singleLine = true)
        var counterpart: UUID? = null
        var destination: UUID? = null
        if (kind != null) {
            val transfer = kind == BankMovementKind.TRANSFERENCIA
            val (wanted, refused) =
                if (transfer) {
                    DESTINATION_BANK_ACCOUNT_ID to COUNTERPART_ACCOUNT_ID
                } else {
                    COUNTERPART_ACCOUNT_ID to
                        DESTINATION_BANK_ACCOUNT_ID
                }
            if (fields.has(refused)) extra += FieldError(refused, FieldErrorCode.UNKNOWN_FIELD)
            val id = fields.uuid(wanted)
            if (transfer) destination = id else counterpart = id
        }
        val dimensions =
            BankMovementService.DIMENSION_FIELD
                .mapNotNull { (dimension, field) -> fields.optionalUuid(field)?.let { dimension to it } }
                .toMap<DimensionKind, UUID>()
        validate(fields, extra)
        return LineMovementCommand(checkNotNull(kind), date, checkNotNull(concept), counterpart, destination, reference, dimensions)
    }

    /** UC-TRE-025 E2: exactly one of `lineIds`, `batch` and `all`, and the reason. */
    private fun parseDiscard(body: JsonNode?): Pair<DiscardTarget, String> {
        val fields = JsonBody.of(body, LINE_IDS, BATCH, ALL, REASON)
        val extra = mutableListOf<FieldError>()
        val reason = fields.string(REASON, required = true, maxLength = REASON_LENGTH, trim = true, singleLine = true)
        val sent = listOf(LINE_IDS, BATCH, ALL).filter { body?.get(it)?.isNull == false }
        var target: DiscardTarget? = null
        when {
            sent.isEmpty() -> extra += FieldError(LINE_IDS, FieldErrorCode.REQUIRED)
            sent.size > 1 -> sent.drop(1).forEach { extra += FieldError(it, FieldErrorCode.NOT_ALLOWED_VALUE) }
            sent.single() == LINE_IDS ->
                uuids(body?.get(LINE_IDS), LINE_IDS, MAX_LINES, required = true, extra)?.let {
                    if (it.isEmpty()) {
                        extra += FieldError(LINE_IDS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES))
                    } else {
                        target =
                            DiscardTarget.Lines(it)
                    }
                }
            sent.single() == BATCH ->
                optionalInteger(body?.get(BATCH), BATCH, 1, Int.MAX_VALUE.toLong(), extra)?.let {
                    target =
                        DiscardTarget.Batch(it.toInt())
                }
            else ->
                when (optionalBoolean(body?.get(ALL), ALL, extra)) {
                    true -> target = DiscardTarget.All
                    false -> extra += FieldError(ALL, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(true)))
                    null -> Unit
                }
        }
        validate(fields, extra)
        return checkNotNull(target) to checkNotNull(reason)
    }

    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = REASON_LENGTH, trim = true, singleLine = true)
        fields.validate()
        return checkNotNull(reason)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** An array of distinct ids of at most [max]: each one `INVALID_FORMAT` or `NOT_UNIQUE` on its own path. */
    private fun uuids(
        node: JsonNode?,
        field: String,
        max: Int,
        required: Boolean,
        extra: MutableList<FieldError>,
    ): List<UUID>? {
        if (node == null || node.isNull) return null.also { if (required) extra += FieldError(field, FieldErrorCode.REQUIRED) }
        if (!node.isArray) return null.also { extra += FieldError(field, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "array")) }
        if (node.size() > max) return null.also { extra += FieldError(field, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to max)) }
        val ids = mutableListOf<UUID>()
        node.forEachIndexed { index, value ->
            val id = if (value.isString) JsonBody.parseUuid(value.stringValue()) else null
            when {
                id == null -> extra += FieldError("$field[$index]", FieldErrorCode.INVALID_FORMAT, mapOf("format" to "uuid"))
                id in ids -> extra += FieldError("$field[$index]", FieldErrorCode.NOT_UNIQUE)
                else -> ids += id
            }
        }
        return ids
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

    private fun optionalBoolean(
        value: JsonNode?,
        path: String,
        extra: MutableList<FieldError>,
    ): Boolean? =
        when {
            value == null || value.isNull -> null
            !value.isBoolean -> null.also { extra += FieldError(path, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "boolean")) }
            else -> value.booleanValue()
        }

    /** The body's own errors and [extra] in one answer. */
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

    private fun answer(statement: BankStatementResponse): ResponseEntity<BankStatementResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(statement.version)).body(statement)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val CREATED = 201
        const val OK = 200
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val YEAR = "year"
        const val MONTH = "month"
        const val STATUS = "status"
        const val Q = "q"

        /** The deepest row a page may reach, as the card settlements' list (UC-TRE-016). */
        const val MAX_ROWS_DEEP = 10_000
        const val CARRIED = "carried"
        const val MATCHED = "matched"
        const val FROM = "from"
        const val TO = "to"
        const val AMOUNT = "amount"
        const val SOURCE = "source"
        const val FILE_NAME = "fileName"
        const val FILE_SHA256 = "fileSha256"
        const val FORMAT = "format"
        const val OPENING_BALANCE = "openingBalance"
        const val SKIP_DUPLICATES = "skipDuplicates"
        const val LINES = "lines"
        const val DATE = "date"
        const val DESCRIPTION = "description"
        const val REFERENCE = "reference"
        const val BALANCE = "balance"
        const val LINE_IDS = "lineIds"
        const val ITEMS = "items"
        const val ENTRY_ID = "entryId"
        const val LINE_NO = "lineNo"
        const val CLOSING_BALANCE = "closingBalance"
        const val REASON = "reason"
        const val BATCH = "batch"
        const val ALL = "all"
        const val KIND = "kind"
        const val CONCEPT = "concept"
        const val COUNTERPART_ACCOUNT_ID = "counterpartAccountId"
        const val DESTINATION_BANK_ACCOUNT_ID = "destinationBankAccountId"
        const val BANK_REFERENCE = "bankReference"
        const val MIN_YEAR = 2026
        const val MAX_YEAR = 9999
        const val MONTHS = 12
        const val MAX_LINES = 3000
        const val MAX_MATCH_SIDE = 200
        const val MAX_DESCRIPTION = 200
        const val MAX_REFERENCE = 40
        const val MAX_FILE_NAME = 200
        const val SHA_LENGTH = 64
        const val MAX_COLUMN = 100
        const val MAX_SKIP_ROWS = 50L
        const val MAX_Q = 50
        const val REASON_LENGTH = 500
        const val REFERENCE_LENGTH = 30
        const val CONCEPT_LENGTH = 200
        const val MAX_LINE_AMOUNT = 1_000_000_000_000L
        const val MAX_BALANCE = 100_000_000_000_000L
        val SHA_FORMAT = Regex("^[0-9a-fA-F]{64}$")
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        val YEAR_FORMAT = Regex("^\\d{4}$")
        val AMOUNT_FORMAT = Regex("^-?\\d{1,15}$")
        val FORMAT_MEMBERS =
            setOf(
                "dateColumn",
                "descriptionColumn",
                "referenceColumn",
                "amountColumn",
                "debitColumn",
                "creditColumn",
                "balanceColumn",
                "dateFormat",
                "decimalSeparator",
                "skipRows",
                "headerRow",
                "debitPositive",
            )
    }
}
