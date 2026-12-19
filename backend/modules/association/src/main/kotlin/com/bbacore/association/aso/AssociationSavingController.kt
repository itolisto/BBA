package com.bbacore.association.aso

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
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
import java.time.LocalDate
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** The body of UC-ASO-020: cents, never negative; the month is the date's. */
internal data class PayrollSavingRequest(
    @field:Schema(
        description = "The day the payroll deduction is recorded: not in the future, not before the affiliation; its month is the record's",
    )
    val date: LocalDate,
    @field:Schema(description = "1 to 60 characters")
    val reference: String,
    @field:Schema(description = "The month's salary, above 0")
    val salary: Long,
    val ordinary: Long,
    val extraordinary: Long,
    @field:Schema(description = "At most 300 bps of the salary, half-up (BR-ASO-007)")
    val employer: Long,
    @field:Schema(description = "1 to 300 characters; required when the record differs from what is expected (BR-ASO-007)")
    val reason: String?,
)

/** The body of UC-ASO-021: the amounts are magnitudes; a withdrawal is stored negative. */
internal data class MovementRequest(
    @field:Schema(allowableValues = ["DEPOSITO", "RETIRO"])
    val kind: String,
    @field:Schema(allowableValues = ["CAJA", "BANCO", "TRANSFERENCIA"])
    val channel: String,
    val date: LocalDate,
    val reference: String,
    @field:Schema(description = "Cents, 0 or more")
    val ordinary: Long?,
    @field:Schema(description = "Cents, 0 or more; at least one of the two is above 0")
    val extraordinary: Long?,
)

internal data class YieldSimulationRequest(
    val year: Int,
    @field:Schema(description = "Basis points, 1 to 10 000; used only while the year has no `RENDIMIENTO_AHORRO` agreement")
    val scenarioRateBps: Int?,
)

internal data class VoidSavingRequest(
    @field:Schema(description = "1 to 300 characters")
    val reason: String,
)

/** UC-ASO-020..026: a member's savings and contributions. */
@RestController
@RequestMapping("/api/v1/association")
@Tag(name = "ASO")
internal class AssociationSavingController(
    private val savings: AssociationSavingService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("flagged", "date", "number", "name"),
            defaultSort = listOf(SortKey("flagged", true), SortKey("date", true), SortKey("number", true)),
            filters = setOf(MONTH, KIND),
        )

    @RequiresPermission(AsoPermissions.SAVING_CREATE)
    @PostMapping("/members/{id}/savings/payroll")
    @Operation(
        operationId = "createAssociationPayrollSaving",
        summary = "UC-ASO-020: Record the month's payroll savings confirmed by HR",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new record",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = SavingResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PayrollSavingRequest::class))])
    fun recordPayroll(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val memberId = AsoHttp.uuid(id)
        val values = readPayroll(body)
        return idempotency
            .run(key, "POST", "$BASE/members/$memberId/savings/payroll", body, session.userId) {
                created(savings.recordPayroll(memberId, values, session))
            }.toResponseEntity()
    }

    @RequiresPermission(AsoPermissions.SAVING_CREATE)
    @PostMapping("/members/{id}/savings/movements")
    @Operation(
        operationId = "createAssociationSavingMovement",
        summary = "UC-ASO-021: Record a deposit or withdrawal of ordinary or extraordinary savings",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new record",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = SavingResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = MovementRequest::class))])
    fun recordMovement(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val memberId = AsoHttp.uuid(id)
        val values = readMovement(body)
        return idempotency
            .run(key, "POST", "$BASE/members/$memberId/savings/movements", body, session.userId) {
                created(savings.recordMovement(memberId, values, session))
            }.toResponseEntity()
    }

    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @GetMapping("/members/{id}/savings")
    @Operation(operationId = "getAssociationMemberSavings", summary = "UC-ASO-022: A member's savings ledger, with running balances")
    fun ledger(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        request: HttpServletRequest,
    ): SavingsLedgerResponse {
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw AsoHttp.invalid(it) }
        return savings.ledger(AsoHttp.uuid(id))
    }

    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @PostMapping("/members/{id}/savings/yield-simulation")
    @Operation(operationId = "simulateAssociationSavingsYield", summary = "UC-ASO-023: Simulate the year's yield distribution")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = YieldSimulationRequest::class))])
    fun simulateYield(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @RequestBody(required = false) body: JsonNode?,
    ): YieldSimulationResponse {
        val memberId = AsoHttp.uuid(id)
        val fields = JsonBody.of(body, "year", "scenarioRateBps")
        val year = fields.integer("year", MIN_YEAR.toLong(), MAX_YEAR.toLong())
        val scenario =
            if (fields.has("scenarioRateBps") && !checkNotNull(body).get("scenarioRateBps").isNull) {
                fields.integer("scenarioRateBps", 1, MAX_BPS)
            } else {
                null
            }
        AsoHttp.refuse(fields, emptyList())
        return savings.simulateYield(memberId, checkNotNull(year).toInt(), scenario?.toInt())
    }

    @RequiresPermission(AsoPermissions.SAVING_CREATE)
    @GetMapping("/payroll-instructions/export")
    @Operation(
        operationId = "exportAssociationPayrollInstructions",
        summary = "UC-ASO-024: The contributions file for HR: the month's enabled instructions (CSV)",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "A CSV file (UTF-8 with a byte order mark, Spanish headers)",
                content = [Content(mediaType = "text/csv", schema = Schema(type = "string", format = "binary"))],
            ),
        ],
    )
    @Parameter(name = MONTH, `in` = ParameterIn.QUERY, required = true, description = "`YYYY-MM`", schema = Schema(type = "string"))
    fun export(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val parameters = request.parameterMap
        parameters.keys
            .filter { it != MONTH }
            .minOrNull()
            ?.let { throw AsoHttp.invalid(it) }
        val month = parameters[MONTH]?.singleOrNull()?.takeIf { MONTH_FORMAT.matches(it) } ?: throw AsoHttp.invalid(MONTH)
        return savings.payrollInstructionsCsv(month, session).toResponse("instrucciones-planilla-$month.csv")
    }

    @RequiresPermission(AsoPermissions.SAVING_VOID)
    @PostMapping("/savings/{id}/void")
    @Operation(operationId = "voidAssociationSaving", summary = "UC-ASO-025: Void an unposted savings record (another person)")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = VoidSavingRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SavingResponse> {
        val savingId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, "reason")
        val reason = fields.string("reason", required = true, maxLength = MAX_REASON, trim = true, singleLine = true)
        AsoHttp.refuse(fields, emptyList())
        val voided = savings.void(savingId, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(voided.version)).body(voided)
    }

    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @GetMapping("/savings")
    @Operation(operationId = "listAssociationSavings", summary = "UC-ASO-026: The month's savings records (flagged first)")
    @Parameter(name = MONTH, `in` = ParameterIn.QUERY, description = "`YYYY-MM`", schema = Schema(type = "string"))
    @Parameter(
        name = KIND,
        `in` = ParameterIn.QUERY,
        description = "`PLANILLA`, `DEPOSITO` or `RETIRO`",
        schema = Schema(type = "string", allowableValues = ["PLANILLA", "DEPOSITO", "RETIRO"]),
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
        description = "`flagged`, `date`, `number`, `name`, with `-` for descending; default `-flagged,-date,-number`",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): SavingListResponse {
        val list = listSpec.parse(request.parameterMap)
        val month = list.filter(MONTH).also { if (it.size > 1) throw AsoHttp.invalid(MONTH) }.singleOrNull()
        if (month != null && !MONTH_FORMAT.matches(month)) throw AsoHttp.invalid(MONTH)
        val kind = list.filter(KIND).also { if (it.size > 1) throw AsoHttp.invalid(KIND) }.singleOrNull()
        if (kind != null && kind !in KINDS) throw AsoHttp.invalid(KIND)
        return savings.list(list, SavingFilter(month, kind))
    }

    private fun created(saving: SavingResponse) =
        Created(
            201,
            mapOf(
                HttpHeaders.LOCATION to "$BASE/members/${saving.memberId}/savings",
                HttpHeaders.ETAG to IfMatch.etag(saving.version),
            ),
            saving,
        )

    private fun readPayroll(body: JsonNode?): PayrollSavingValues {
        val fields = JsonBody.of(body, "date", "reference", "salary", "ordinary", "extraordinary", "employer", "reason")
        val date = fields.date("date")
        val reference = fields.string("reference", required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        val salary = fields.integer("salary", 1, MAX_CENTS)
        val ordinary = fields.integer("ordinary", 0, MAX_CENTS)
        val extraordinary = fields.integer("extraordinary", 0, MAX_CENTS)
        val employer = fields.integer("employer", 0, MAX_CENTS)
        val reason = fields.string("reason", required = false, maxLength = MAX_REASON, trim = true, singleLine = true)
        val extra = mutableListOf<FieldError>()
        if (ordinary == 0L && extraordinary == 0L && employer == 0L) {
            extra += FieldError("ordinary", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1))
        }
        AsoHttp.refuse(fields, extra)
        return PayrollSavingValues(
            checkNotNull(date),
            checkNotNull(reference),
            checkNotNull(salary),
            checkNotNull(ordinary),
            checkNotNull(extraordinary),
            checkNotNull(employer),
            reason,
        )
    }

    private fun readMovement(body: JsonNode?): MovementValues {
        val fields = JsonBody.of(body, "kind", "channel", "date", "reference", "ordinary", "extraordinary")
        val extra = mutableListOf<FieldError>()
        val kind = fields.string("kind", required = true, maxLength = MAX_CODE)
        if (kind != null &&
            kind !in MOVEMENT_KINDS
        ) {
            extra += FieldError("kind", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to MOVEMENT_KINDS))
        }
        val channel = fields.string("channel", required = true, maxLength = MAX_CODE)
        if (channel != null &&
            channel !in CHANNELS
        ) {
            extra += FieldError("channel", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to CHANNELS))
        }
        val date = fields.date("date")
        val reference = fields.string("reference", required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        val ordinary = optionalCents(fields, body, "ordinary")
        val extraordinary = optionalCents(fields, body, "extraordinary")
        if (ordinary == 0L && extraordinary == 0L) {
            extra += FieldError("ordinary", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1))
        }
        AsoHttp.refuse(fields, extra)
        return MovementValues(
            checkNotNull(kind),
            checkNotNull(channel),
            checkNotNull(date),
            checkNotNull(reference),
            ordinary,
            extraordinary,
        )
    }

    /** An amount that may be absent or `null` (0). */
    private fun optionalCents(
        fields: JsonBody,
        body: JsonNode?,
        field: String,
    ): Long = if (fields.has(field) && !checkNotNull(body).get(field).isNull) fields.integer(field, 0, MAX_CENTS) ?: 0L else 0L

    private companion object {
        const val BASE = "/api/v1/association"
        const val MONTH = "month"
        const val KIND = "kind"
        const val MAX_REFERENCE = 60
        const val MAX_REASON = 300
        const val MAX_CODE = 40
        const val MAX_CENTS = 1_000_000_000_000L
        const val MAX_BPS = 10_000L
        const val MIN_YEAR = 2000
        const val MAX_YEAR = 2100
        val MONTH_FORMAT = Regex("[0-9]{4}-(0[1-9]|1[0-2])")
        val KINDS = listOf("PLANILLA", "DEPOSITO", "RETIRO")
        val MOVEMENT_KINDS = listOf("DEPOSITO", "RETIRO")
        val CHANNELS = listOf("CAJA", "BANCO", "TRANSFERENCIA")
    }
}
