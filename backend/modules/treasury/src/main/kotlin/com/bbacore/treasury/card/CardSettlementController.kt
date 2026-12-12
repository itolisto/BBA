package com.bbacore.treasury.card

import com.bbacore.kernel.SortKey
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

/** UC-TRE-015..018: the card processors' settlements (increment 10a, stage 2). */
@RestController
@RequestMapping("/api/v1/card-settlements")
@Tag(name = "TRE")
internal class CardSettlementController(
    private val settlements: CardSettlementService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-TRE-016: offset paging, default `-date` (then id descending), sortable by `date` and `gross`.
    private val listSpec =
        ListSpec(
            sortable = setOf("date", "gross"),
            defaultSort = listOf(SortKey("date", descending = true)),
            filters = setOf(BANK_ACCOUNT_ID, FROM, TO, PROCESSOR, STATUS),
        )

    @RequiresPermission(TrePermissions.BANK_READ)
    @GetMapping
    @Operation(operationId = "listCardSettlements", summary = "UC-TRE-016: List the card settlements")
    @Parameter(name = BANK_ACCOUNT_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = PROCESSOR,
        `in` = ParameterIn.QUERY,
        description = "Contains, ignoring case and accents",
        schema = Schema(type = "string", maxLength = 80),
    )
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = CardSettlementStatus::class)))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`date`, `gross`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<CardSettlementResponse> {
        val list = listSpec.parse(request.parameterMap)
        if (list.offset + list.size > MAX_ROWS_DEEP) throw invalid("page")
        val account = single(list, BANK_ACCOUNT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BANK_ACCOUNT_ID) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val processor =
            single(list, PROCESSOR)?.trim()?.takeIf { it.isNotEmpty() }?.also {
                if (it.length > PROCESSOR_LENGTH || JsonBody.hasControlCharacter(it)) throw invalid(PROCESSOR)
            }
        val statuses =
            list.filter(STATUS).map { value ->
                CardSettlementStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS)
            }
        return settlements.list(list, SettlementFilter(account, from, to, processor, statuses))
    }

    @RequiresPermission(TrePermissions.BANK_READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getCardSettlement", summary = "UC-TRE-017: See a card settlement")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<CardSettlementResponse> = answer(settlements.get(uuid(id)))

    @RequiresPermission(TrePermissions.BANK_MOVEMENT_CREATE)
    @PostMapping
    @Operation(
        operationId = "recordCardSettlement",
        summary = "UC-TRE-015: Record a card settlement from its payout line; posts its entry and matches it (needs bank.reconcile)",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new settlement, with its match",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = CardSettlementResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CardSettlementRequest::class))])
    fun record(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        return idempotency
            .run(key, "POST", "/api/v1/card-settlements", body, session.userId) {
                val created = settlements.record(command, session)
                Created(
                    CREATED,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/card-settlements/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(TrePermissions.BANK_MOVEMENT_VOID)
    @PostMapping("/{id}/void")
    @Operation(
        operationId = "voidCardSettlement",
        summary = "UC-TRE-018: Void a card settlement, which reverses its entry (not by its recorder)",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = VoidCardSettlementRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CardSettlementResponse> {
        val settlementId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = REASON_LENGTH, trim = true, singleLine = true)
        fields.validate()
        return answer(settlements.void(settlementId, version, checkNotNull(reason), session))
    }

    /** UC-TRE-015 E2: every fault of the body in one answer. */
    private fun parse(body: JsonNode?): CardSettlementCommand {
        val fields =
            JsonBody.of(
                body,
                STATEMENT_LINE_ID,
                BANK_ACCOUNT_ID,
                DATE,
                PROCESSOR,
                PROCESSOR_REFERENCE,
                GROSS,
                FEE,
                VAT_WITHHELD,
                CONCEPT,
                *CardSettlementService.DIMENSION_FIELD.values.toTypedArray(),
            )
        val extra = mutableListOf<FieldError>()
        val line = fields.uuid(STATEMENT_LINE_ID)
        val bank = fields.uuid(BANK_ACCOUNT_ID)
        val date = fields.date(DATE)
        val today = BusinessDate.today(clock)
        if (date != null && date.isAfter(today)) extra += FieldError(DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
        val processor = fields.string(PROCESSOR, required = true, maxLength = PROCESSOR_LENGTH, trim = true, singleLine = true)
        val reference =
            fields.string(PROCESSOR_REFERENCE, required = true, maxLength = REFERENCE_LENGTH, trim = true, singleLine = true)
        val gross = fields.integer(GROSS, 1, MAX_AMOUNT)
        val fee = fields.integer(FEE, 0, MAX_AMOUNT)
        if (gross != null && fee != null && fee >= gross) {
            extra += FieldError(FEE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 0, "max" to gross - 1))
        }
        // Slice 14f (BR-TRE-014 as revised): the IVA the processor withheld, 0 when absent or null; its bound against the gross less
        // the commission is UC-TRE-015 E10 (TRE_SETTLEMENT_VAT_WITHHELD_TOO_HIGH), answered by the service.
        val vatWithheld =
            if (body?.get(VAT_WITHHELD)?.isNull == false) fields.integer(VAT_WITHHELD, 0, MAX_AMOUNT) else 0L
        val concept = fields.string(CONCEPT, required = true, maxLength = CONCEPT_LENGTH, trim = true, singleLine = true)
        val dimensions =
            CardSettlementService.DIMENSION_FIELD
                .mapNotNull { (dimension, field) -> fields.optionalUuid(field)?.let { dimension to it } }
                .toMap<DimensionKind, UUID>()
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return CardSettlementCommand(
            statementLineId = checkNotNull(line),
            bankAccountId = checkNotNull(bank),
            date = checkNotNull(date),
            processor = checkNotNull(processor),
            processorReference = checkNotNull(reference),
            gross = checkNotNull(gross),
            fee = checkNotNull(fee),
            vatWithheld = checkNotNull(vatWithheld),
            concept = checkNotNull(concept),
            dimensions = dimensions,
        )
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

    private fun answer(settlement: CardSettlementResponse): ResponseEntity<CardSettlementResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(settlement.version)).body(settlement)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val CREATED = 201
        const val STATEMENT_LINE_ID = "statementLineId"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val FROM = "from"
        const val TO = "to"
        const val PROCESSOR = "processor"
        const val PROCESSOR_REFERENCE = "processorReference"
        const val STATUS = "status"
        const val DATE = "date"
        const val GROSS = "gross"
        const val FEE = "fee"
        const val VAT_WITHHELD = "vatWithheld"
        const val CONCEPT = "concept"
        const val REASON = "reason"
        const val REASON_LENGTH = 500
        const val PROCESSOR_LENGTH = 80
        const val REFERENCE_LENGTH = 30
        const val CONCEPT_LENGTH = 200
        const val MAX_AMOUNT = 1_000_000_000_000L
        const val MAX_ROWS_DEEP = 10_000
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
