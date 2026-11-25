package com.bbacore.ledger.jrn

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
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
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

@RestController
@RequestMapping("/api/v1")
@Tag(name = "JRN")
internal class JournalController(
    private val journal: JournalService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-JRN-002: offset paging, default `-date`, sortable by `date` and `number`.
    private val registerSpec =
        ListSpec(
            sortable = setOf("date", "number"),
            defaultSort = listOf(SortKey("date", descending = true)),
            filters = setOf(FROM, TO, STATUS, TYPE, ACCOUNT_ID, Q),
        )

    @RequiresPermission(JrnPermissions.JOURNAL_POST)
    @PostMapping("/journal-entries")
    @Operation(
        operationId = "postJournalEntry",
        summary = "UC-JRN-001: Post a manual journal entry",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The posted entry, with its lines",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = EntryResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PostEntryRequest::class))])
    fun post(
        @Parameter(description = "A UUID chosen by the client for this entry, kept on a retry", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body) // step 3, E2
        return idempotency
            .run(key, "POST", "/api/v1/journal-entries", body, session.userId) {
                val entry = journal.post(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "/api/v1/journal-entries/${entry.id}", HttpHeaders.ETAG to IfMatch.etag(entry.version)),
                    entry,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(JrnPermissions.JOURNAL_READ)
    @GetMapping("/journal-entries")
    @Operation(operationId = "listJournalEntries", summary = "UC-JRN-002: List journal entries")
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "ISO date; default 1 January of the year",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "ISO date; default 31 December of the year",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(allowableValues = ["POSTED", "VOIDED"])),
    )
    @Parameter(
        name = TYPE,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(allowableValues = ["DI", "AJ", "IN", "EG", "TB", "CO", "VE"])),
    )
    @Parameter(
        name = ACCOUNT_ID,
        `in` = ParameterIn.QUERY,
        description = "Entries with a line on this account",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Number or concept, at most 100 characters",
        schema = Schema(type = "string"),
    )
    @Parameter(
        name = "page",
        `in` = ParameterIn.QUERY,
        description = "1-based",
        schema = Schema(type = "integer", minimum = "1", defaultValue = "1"),
    )
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`date` or `number`, `-` for descending; default `-date`",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<EntrySummaryResponse> {
        val list = registerSpec.parse(request.parameterMap)
        // A page this deep is a scan, not browsing: past 10 000 rows the register asks for a narrower range instead.
        if (list.offset + list.size > MAX_ROWS_DEEP) throw invalid("page")
        return journal.list(list, filterOf(list))
    }

    @RequiresPermission(JrnPermissions.JOURNAL_READ)
    @GetMapping("/journal-entries/{id}")
    @Operation(operationId = "getJournalEntry", summary = "UC-JRN-003: Get one journal entry with its lines")
    fun get(
        @PathVariable id: UUID,
    ): ResponseEntity<EntryResponse> = withEtag(journal.get(id))

    @RequiresPermission(JrnPermissions.JOURNAL_VOID)
    @PostMapping("/journal-entries/{id}/void")
    @Operation(operationId = "voidJournalEntry", summary = "UC-JRN-004: Void a journal entry by a reversal")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = VoidEntryRequest::class))])
    fun void(
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<EntryResponse> {
        val expectedVersion = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = REASON_LENGTH, trim = true)
        fields.validate()
        return withEtag(journal.void(id, expectedVersion, reason.orEmpty(), session))
    }

    /** Step 3 of UC-JRN-001: every fault of the body in one answer, named by its path (`lines[2].debit`). */
    private fun parse(body: JsonNode?): PostEntryCommand {
        val fields = JsonBody.of(body, "date", "concept", "reference", "lines")
        val date = fields.date("date")
        val concept = fields.string("concept", required = false, maxLength = TEXT_LENGTH, trim = true)
        val reference = fields.string("reference", required = false, maxLength = REFERENCE_LENGTH, trim = true, singleLine = true)
        val lines =
            fields.objects("lines", MAX_LINES, "accountId", "description", "debit", "credit", *DIMENSION_FIELDS)?.map { line ->
                val accountId = line.uuid("accountId")
                val description = line.string("description", required = false, maxLength = TEXT_LENGTH, trim = true)
                val debit = line.integer("debit", 0, MAX_AMOUNT)
                val credit = line.integer("credit", 0, MAX_AMOUNT)
                val dimensions = DIMENSION_FIELDS.map { line.optionalUuid(it) }
                // Kept as nullable until validate() has had its say; a null never leaves this function.
                listOf(accountId, description, debit, credit) + dimensions
            }
        fields.validate()
        return PostEntryCommand(
            date = checkNotNull(date),
            concept = concept,
            reference = reference,
            lines =
                checkNotNull(lines).map {
                    LineCommand(
                        accountId = it[0] as UUID,
                        description = it[1] as String?,
                        debit = it[2] as Long,
                        credit = it[3] as Long,
                        branchId = it[4] as UUID?,
                        costCenterId = it[5] as UUID?,
                        businessLineId = it[6] as UUID?,
                        projectId = it[7] as UUID?,
                    )
                },
        )
    }

    private fun filterOf(list: ListRequest): RegisterFilter {
        val today = BusinessDate.today(clock)
        val from = date(list, FROM)
        val to = date(list, TO)
        val start = from ?: LocalDate.of((to ?: today).year, 1, 1)
        val end = to ?: LocalDate.of((from ?: today).year, 12, 31)
        if (start.isAfter(end)) throw invalid(FROM)
        val statuses = list.filter(STATUS).onEach { if (it !in STATUSES) throw invalid(STATUS) }
        val types = list.filter(TYPE).onEach { if (it !in TYPES) throw invalid(TYPE) }
        val account =
            single(list, ACCOUNT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(ACCOUNT_ID) }
        val text =
            single(list, Q)
                ?.also { if (it.length > TEXT_QUERY_LENGTH || JsonBody.hasControlCharacter(it)) throw invalid(Q) }
                ?.takeIf { it.isNotBlank() }
        // No index can serve a contains-search under RLS, so a search reads at most one year (UC-JRN-002, E2).
        if (text != null && start.plusDays(MAX_SEARCH_DAYS).isBefore(end)) throw invalid(Q)
        return RegisterFilter(start, end, statuses, types, account, text)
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
            if (!DATE.matches(it)) throw invalid(name)
            runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
        }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private fun withEtag(entry: EntryResponse): ResponseEntity<EntryResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(entry.version)).body(entry)

    private companion object {
        const val FROM = "from"
        const val TO = "to"
        const val STATUS = "status"
        const val TYPE = "type"
        const val ACCOUNT_ID = "accountId"

        /** The dimension values a line may carry, in the order of [LineCommand] (UC-JRN-001, BR-JRN-013). */
        val DIMENSION_FIELDS = arrayOf("branchId", "costCenterId", "businessLineId", "projectId")
        const val Q = "q"
        const val REASON = "reason"
        const val REASON_LENGTH = 500
        const val TEXT_LENGTH = 200
        const val REFERENCE_LENGTH = 30
        const val TEXT_QUERY_LENGTH = 100
        const val MAX_LINES = 500
        const val MAX_ROWS_DEEP = 10_000
        const val MAX_SEARCH_DAYS = 365L
        const val MAX_AMOUNT = 1_000_000_000_000L
        val STATUSES = setOf("POSTED", "VOIDED")
        val TYPES = setOf("DI", "AJ", "IN", "EG", "TB", "CO", "VE")
        val DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
