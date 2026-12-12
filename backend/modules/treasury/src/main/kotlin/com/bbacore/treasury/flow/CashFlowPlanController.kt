package com.bbacore.treasury.flow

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
import com.bbacore.treasury.api.CashFlowDirection
import com.bbacore.treasury.api.CashFlowDocumentType
import com.bbacore.treasury.flow.CashFlowPlanService.Companion.AMOUNT
import com.bbacore.treasury.flow.CashFlowPlanService.Companion.COUNTERPARTY
import com.bbacore.treasury.flow.CashFlowPlanService.Companion.DESCRIPTION
import com.bbacore.treasury.flow.CashFlowPlanService.Companion.DIRECTION
import com.bbacore.treasury.flow.CashFlowPlanService.Companion.DOCUMENT_ID
import com.bbacore.treasury.flow.CashFlowPlanService.Companion.DOCUMENT_TYPE
import com.bbacore.treasury.flow.CashFlowPlanService.Companion.EXPECTED_DATE
import com.bbacore.treasury.flow.CashFlowPlanService.Companion.MINIMUM_RESERVE
import com.bbacore.treasury.flow.CashFlowPlanService.Companion.REASON
import com.bbacore.treasury.flow.CashFlowPlanService.Companion.RUBRO_ID
import com.bbacore.treasury.flow.CashFlowPlanService.Companion.STATUS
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
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** The body of `POST /cash-flow/commitments`, for the OpenAPI document. */
internal data class CashFlowCommitmentCreateRequest(
    val direction: CashFlowDirection,
    val rubroId: UUID,
    @field:Schema(description = "1 to 200 characters") val description: String,
    @field:Schema(description = "1 to 120 characters, free text, or null") val counterparty: String?,
    @field:Schema(description = "Cents, 1 to 10^12") val amount: Long,
    @field:Schema(format = "date") val expectedDate: LocalDate,
)

/** The body of `PATCH /cash-flow/commitments/{id}`: any of these; `reason` required when the amount or the date changes. */
internal data class CashFlowCommitmentPatchRequest(
    val rubroId: UUID?,
    val description: String?,
    val counterparty: String?,
    val amount: Long?,
    @field:Schema(format = "date") val expectedDate: LocalDate?,
    @field:Schema(description = "1 to 500 characters") val reason: String?,
)

/** The body of `POST /cash-flow/commitments/{id}/close`. */
internal data class CashFlowCommitmentCloseRequest(
    @field:Schema(allowableValues = ["CUMPLIDO", "CANCELADO"]) val status: String,
    val documentType: CashFlowDocumentType?,
    val documentId: UUID?,
    @field:Schema(description = "1 to 500 characters, for CANCELADO") val reason: String?,
)

/** The body of `PUT /cash-flow/expected-dates/{documentType}/{documentId}`. */
internal data class CashFlowExpectedDateRequest(
    @field:Schema(format = "date") val expectedDate: LocalDate,
    @field:Schema(description = "1 to 500 characters") val reason: String,
)

/** The body of `PUT /cash-flow/settings`. */
internal data class CashFlowSettingsRequest(
    @field:Schema(description = "Cents, 0 to 10^12, or null to clear") val minimumReserve: Long?,
)

/** UC-TRE-036..043: the commitments, the moved expected dates and the minimum reserve (slice 14g). */
@RestController
@RequestMapping("/api/v1/cash-flow")
@Tag(name = "TRE")
internal class CashFlowPlanController(
    private val service: CashFlowPlanService,
    private val idempotency: Idempotency,
) {
    // UC-TRE-036: offset paging, sorted by expected date then id.
    private val listSpec =
        ListSpec(
            sortable = setOf(EXPECTED_DATE),
            defaultSort = listOf(SortKey(EXPECTED_DATE)),
            filters = setOf(STATUS, DIRECTION, RUBRO_ID, FROM, TO),
        )

    @RequiresPermission(TrePermissions.CASH_FLOW_PLAN_READ)
    @GetMapping("/commitments")
    @Operation(operationId = "listCashFlowCommitments", summary = "UC-TRE-036: List the cash-flow commitments")
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = CommitmentStatus::class)))
    @Parameter(name = DIRECTION, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = CashFlowDirection::class)))
    @Parameter(name = RUBRO_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(name = "sort", `in` = ParameterIn.QUERY, description = "`expectedDate` or `-expectedDate`", schema = Schema(type = "string"))
    fun list(request: HttpServletRequest): ListResponse<CashFlowCommitmentResponse> {
        val list = listSpec.parse(request.parameterMap)
        val statuses = list.filter(STATUS).map { v -> CommitmentStatus.entries.firstOrNull { it.name == v } ?: throw invalid(STATUS) }
        val directions =
            list.filter(DIRECTION).map { v -> CashFlowDirection.entries.firstOrNull { it.name == v } ?: throw invalid(DIRECTION) }
        val rubro = single(list, RUBRO_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(RUBRO_ID) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        return service.list(list, CommitmentFilter(statuses, directions, rubro, from, to))
    }

    @RequiresPermission(TrePermissions.CASH_FLOW_PLAN_UPDATE)
    @PostMapping("/commitments")
    @Operation(
        operationId = "createCashFlowCommitment",
        summary = "UC-TRE-037: Create a cash-flow commitment",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new commitment",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = CashFlowCommitmentResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CashFlowCommitmentCreateRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val values = read(body, create = true)
        return idempotency
            .run(key, "POST", "/api/v1/cash-flow/commitments", body, session.userId) {
                val created = service.create(values, session)
                Created(
                    CREATED,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/cash-flow/commitments/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(TrePermissions.CASH_FLOW_PLAN_UPDATE)
    @PatchMapping("/commitments/{id}")
    @Operation(operationId = "updateCashFlowCommitment", summary = "UC-TRE-038: Change a planned cash-flow commitment")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CashFlowCommitmentPatchRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The commitment's version, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashFlowCommitmentResponse> {
        val commitment = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val saved = service.update(commitment, version, read(body, create = false), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    @RequiresPermission(TrePermissions.CASH_FLOW_PLAN_UPDATE)
    @PostMapping("/commitments/{id}/close")
    @Operation(operationId = "closeCashFlowCommitment", summary = "UC-TRE-039: Close a cash-flow commitment, fulfilled or cancelled")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CashFlowCommitmentCloseRequest::class))])
    fun close(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The commitment's version, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashFlowCommitmentResponse> {
        val commitment = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val saved = service.close(commitment, version, readClose(body), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    @RequiresPermission(TrePermissions.CASH_FLOW_PLAN_UPDATE)
    @PutMapping("/expected-dates/{documentType}/{documentId}")
    @Operation(operationId = "setCashFlowExpectedDate", summary = "UC-TRE-040: Move an open item's expected date")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CashFlowExpectedDateRequest::class))])
    fun moveDate(
        @Parameter(schema = Schema(allowableValues = ["SALE", "SUPPLIER_INVOICE"])) @PathVariable documentType: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable documentId: String,
        @Parameter(description = "The moved date's version, quoted; `\"0\"` for a document with none", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashFlowExpectedDateResponse> {
        val type = openItemType(documentType)
        val document = uuid(documentId)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, EXPECTED_DATE, REASON)
        val date = fields.date(EXPECTED_DATE)
        val reason = fields.string(REASON, required = true, maxLength = REASON_LENGTH, trim = true, singleLine = true)
        validate(fields, listOfNotNull(date?.let { early(EXPECTED_DATE, it) }))
        val saved = service.moveDate(type, document, version, checkNotNull(date), checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    @RequiresPermission(TrePermissions.CASH_FLOW_PLAN_UPDATE)
    @DeleteMapping("/expected-dates/{documentType}/{documentId}")
    @Operation(operationId = "clearCashFlowExpectedDate", summary = "UC-TRE-041: Clear an open item's moved date")
    fun clearDate(
        @Parameter(schema = Schema(allowableValues = ["SALE", "SUPPLIER_INVOICE"])) @PathVariable documentType: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable documentId: String,
        @Parameter(description = "The moved date's version, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<Void> {
        val type = openItemType(documentType)
        val document = uuid(documentId)
        service.clearDate(type, document, IfMatch.parse(ifMatch), session)
        return ResponseEntity.noContent().build()
    }

    @RequiresPermission(TrePermissions.CASH_FLOW_PLAN_READ)
    @GetMapping("/settings")
    @Operation(operationId = "getCashFlowSettings", summary = "UC-TRE-042: See the cash-flow planning settings")
    fun settings(request: HttpServletRequest): ResponseEntity<CashFlowSettingsResponse> {
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw invalid(it) }
        val settings = service.settings()
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(settings.version)).body(settings)
    }

    @RequiresPermission(TrePermissions.CASH_FLOW_PLAN_UPDATE)
    @PutMapping("/settings")
    @Operation(operationId = "updateCashFlowSettings", summary = "UC-TRE-043: Change the minimum reserve")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CashFlowSettingsRequest::class))])
    fun updateSettings(
        @Parameter(description = "The settings' version, quoted; `\"0\"` before the first change", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashFlowSettingsResponse> {
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, MINIMUM_RESERVE)
        // E1: the field is required, `null` clears it.
        val reserve =
            when {
                !fields.has(MINIMUM_RESERVE) -> {
                    validate(fields, listOf(FieldError(MINIMUM_RESERVE, FieldErrorCode.REQUIRED)))
                    null
                }
                body?.get(MINIMUM_RESERVE)?.isNull == true -> {
                    fields.validate()
                    null
                }
                else -> fields.integer(MINIMUM_RESERVE, 0, MAX_AMOUNT).also { fields.validate() }
            }
        val saved = service.updateSettings(version, reserve, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    /** UC-TRE-037 E1, UC-TRE-038 E1: on a create every field but `counterparty` is required; a change takes any but `direction`. */
    private fun read(
        body: JsonNode?,
        create: Boolean,
    ): CommitmentValues {
        val fields =
            JsonBody.of(
                body,
                *(
                    if (create) {
                        arrayOf(DIRECTION, RUBRO_ID, DESCRIPTION, COUNTERPARTY, AMOUNT, EXPECTED_DATE)
                    } else {
                        arrayOf(RUBRO_ID, DESCRIPTION, COUNTERPARTY, AMOUNT, EXPECTED_DATE, REASON)
                    }
                ),
            )
        val extra = mutableListOf<FieldError>()
        val direction =
            if (create) {
                fields.string(DIRECTION, required = true, maxLength = 20)?.let { text ->
                    CashFlowDirection.entries.firstOrNull { it.name == text }
                        ?: null.also {
                            extra +=
                                FieldError(
                                    DIRECTION,
                                    FieldErrorCode.NOT_ALLOWED_VALUE,
                                    mapOf("allowed" to CashFlowDirection.entries.map { it.name }),
                                )
                        }
                }
            } else {
                null
            }
        val rubro = if (create || fields.has(RUBRO_ID)) fields.uuid(RUBRO_ID) else null
        val description =
            if (create) {
                fields.string(DESCRIPTION, required = true, maxLength = DESCRIPTION_LENGTH, trim = true, singleLine = true)
            } else {
                fields.patchString(DESCRIPTION, nullable = false, maxLength = DESCRIPTION_LENGTH, trim = true, singleLine = true)?.value
            }
        val counterparty =
            fields.patchString(COUNTERPARTY, nullable = true, maxLength = COUNTERPARTY_LENGTH, trim = true, singleLine = true)
        val amount = if (create || fields.has(AMOUNT)) fields.integer(AMOUNT, 1, MAX_AMOUNT) else null
        val date = if (create || fields.has(EXPECTED_DATE)) fields.date(EXPECTED_DATE) else null
        date?.let { early(EXPECTED_DATE, it) }?.let { extra += it }
        val reason =
            if (create) null else fields.string(REASON, required = false, maxLength = REASON_LENGTH, trim = true, singleLine = true)
        validate(fields, extra)
        return CommitmentValues(direction, rubro, description, counterparty != null, counterparty?.value, amount, date, reason)
    }

    /** UC-TRE-039 E1. */
    private fun readClose(body: JsonNode?): CommitmentClose {
        val fields = JsonBody.of(body, STATUS, DOCUMENT_TYPE, DOCUMENT_ID, REASON)
        val extra = mutableListOf<FieldError>()
        val status =
            fields.string(STATUS, required = true, maxLength = 20)?.let { text ->
                listOf(CommitmentStatus.CUMPLIDO, CommitmentStatus.CANCELADO).firstOrNull { it.name == text }
                    ?: null.also {
                        extra += FieldError(STATUS, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf("CUMPLIDO", "CANCELADO")))
                    }
            }
        var type: CashFlowDocumentType? = null
        var document: UUID? = null
        var reason: String? = null
        when (status) {
            CommitmentStatus.CUMPLIDO -> {
                type =
                    fields.string(DOCUMENT_TYPE, required = true, maxLength = 30)?.let { text ->
                        CashFlowDocumentType.entries.firstOrNull { it.name == text }
                            ?: null.also {
                                extra +=
                                    FieldError(
                                        DOCUMENT_TYPE,
                                        FieldErrorCode.NOT_ALLOWED_VALUE,
                                        mapOf("allowed" to CashFlowDocumentType.entries.map { it.name }),
                                    )
                            }
                    }
                document = fields.uuid(DOCUMENT_ID)
                if (fields.has(REASON)) extra += FieldError(REASON, FieldErrorCode.UNKNOWN_FIELD)
            }
            CommitmentStatus.CANCELADO -> {
                reason = fields.string(REASON, required = true, maxLength = REASON_LENGTH, trim = true, singleLine = true)
                if (fields.has(DOCUMENT_TYPE)) extra += FieldError(DOCUMENT_TYPE, FieldErrorCode.UNKNOWN_FIELD)
                if (fields.has(DOCUMENT_ID)) extra += FieldError(DOCUMENT_ID, FieldErrorCode.UNKNOWN_FIELD)
            }
            else -> Unit
        }
        validate(fields, extra)
        return CommitmentClose(checkNotNull(status), type, document, reason)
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

    /** A date before 2026-01-01 (the databases's check) is out of range. */
    private fun early(
        field: String,
        date: LocalDate,
    ): FieldError? =
        if (date.isBefore(FIRST_DATE)) FieldError(field, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to FIRST_DATE.toString())) else null

    /** UC-TRE-040 E2, UC-TRE-041 E1: a type other than an open item's is no such document. */
    private fun openItemType(text: String): CashFlowDocumentType =
        CashFlowDocumentType.entries.firstOrNull { it.name == text && it.openItem }
            ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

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

    private companion object {
        const val CREATED = 201
        const val FROM = "from"
        const val TO = "to"
        const val DESCRIPTION_LENGTH = 200
        const val COUNTERPARTY_LENGTH = 120
        const val REASON_LENGTH = 500
        const val MAX_AMOUNT = 1_000_000_000_000L
        val FIRST_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        val DATE_FORMAT = Regex("\\d{4}-\\d{2}-\\d{2}")
    }
}
