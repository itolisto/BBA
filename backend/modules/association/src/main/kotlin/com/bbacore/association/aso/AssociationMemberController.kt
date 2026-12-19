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
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** The body of UC-ASO-005 and UC-ASO-006: every field optional but `employerCode` and `name` on a create; `null` clears an optional one. */
internal data class MemberRequest(
    @field:Schema(description = "The employer's payroll code, 1 to 20 characters, unique")
    val employerCode: String?,
    val legacyCode: String?,
    val name: String?,
    val position: String?,
    val area: String?,
    val workEmail: String?,
    val phone: String?,
    val address: String?,
    val hiredOn: LocalDate?,
    val affiliatedOn: LocalDate?,
    val leftOn: LocalDate?,
    @field:Schema(allowableValues = ["POR_CONFIRMAR", "ACTIVO", "INACTIVO"])
    val status: String?,
)

internal data class BankRequest(
    val bankCode: String?,
    @field:Schema(allowableValues = ["MONETARIA", "AHORRO"])
    val bankAccountType: String?,
    @field:Schema(description = "6 to 34 characters: digits, spaces or hyphens")
    val bankAccountNumber: String?,
)

internal data class InstructionRequest(
    @field:Schema(description = "`YYYY-MM`")
    val effectiveMonth: String,
    @field:Schema(allowableValues = ["PENDIENTE", "HABILITADA", "SUSPENDIDA"])
    val state: String,
    @field:Schema(description = "Cents")
    val baseSalary: Long?,
    @field:Schema(description = "Basis points of the base; at least 300 when enabled")
    val ordinaryBps: Int?,
    @field:Schema(allowableValues = ["NO_APLICA", "PORCENTAJE", "MONTO_FIJO"])
    val extraMode: String?,
    val extraBps: Int?,
    val extraAmount: Long?,
    val otherAmount: Long?,
    val otherLabel: String?,
)

/** UC-ASO-003..010: the members and their payroll instructions. */
@RestController
@RequestMapping("/api/v1/association/members")
@Tag(name = "ASO")
internal class AssociationMemberController(
    private val members: AssociationMemberService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(sortable = setOf("name", "number"), defaultSort = listOf(SortKey("name")), filters = setOf(Q, STATUS))

    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @GetMapping
    @Operation(operationId = "listAssociationMembers", summary = "UC-ASO-003: List members")
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Name, employer code, legacy code or number",
        schema = Schema(type = "string", maxLength = 50),
    )
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(allowableValues = ["POR_CONFIRMAR", "ACTIVO", "INACTIVO"])),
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
        description = "`name`, `number`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): MemberListResponse {
        val list = listSpec.parse(request.parameterMap)
        val q = list.filter(Q)
        if (q.size > 1) throw AsoHttp.invalid(Q)
        val text =
            q.singleOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.also {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw AsoHttp.invalid(Q)
            }
        val statuses = list.filter(STATUS).onEach { if (it !in STATUSES) throw AsoHttp.invalid(STATUS) }.toSet()
        return members.list(list, MemberFilter(text, statuses), session)
    }

    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getAssociationMember", summary = "UC-ASO-004: See a member")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MemberResponse> = answer(members.get(AsoHttp.uuid(id), session))

    @RequiresPermission(AsoPermissions.MEMBER_CREATE)
    @PostMapping
    @Operation(
        operationId = "createAssociationMember",
        summary = "UC-ASO-005: Create a member",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new member",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = MemberResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = MemberRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val values = read(body, create = true)
        return idempotency
            .run(key, "POST", "/api/v1/association/members", body, session.userId) {
                val created = members.create(values, session)
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/association/members/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(AsoPermissions.MEMBER_UPDATE)
    @PatchMapping("/{id}")
    @Operation(operationId = "updateAssociationMember", summary = "UC-ASO-006: Change a member")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = MemberRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MemberResponse> {
        val memberId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(members.update(memberId, version, read(body, create = false), session))
    }

    @RequiresPermission(AsoPermissions.MEMBER_UPDATE)
    @PutMapping("/{id}/bank")
    @Operation(operationId = "setAssociationMemberBank", summary = "UC-ASO-007: Set or clear a member's bank details")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BankRequest::class))])
    fun setBank(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MemberResponse> {
        val memberId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, "bankCode", "bankAccountType", "bankAccountNumber")
        val code = fields.patchString("bankCode", nullable = true, maxLength = MAX_CODE, trim = true, singleLine = true)
        val type = fields.patchString("bankAccountType", nullable = true, maxLength = MAX_CODE)
        val number =
            fields.patchString(
                "bankAccountNumber",
                nullable = true,
                maxLength = MAX_ACCOUNT_NUMBER,
                trim = true,
                singleLine = true,
            )
        val extra = mutableListOf<FieldError>()
        val given = listOf("bankCode" to code?.value, "bankAccountType" to type?.value, "bankAccountNumber" to number?.value)
        // All three or none (BR-ASO-004): a missing one beside a given one is REQUIRED.
        if (given.any { it.second != null }) {
            given.filter { it.second == null }.forEach { extra += FieldError(it.first, FieldErrorCode.REQUIRED) }
        }
        if (type?.value != null && type.value !in ACCOUNT_TYPES) {
            extra += FieldError("bankAccountType", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to ACCOUNT_TYPES))
        }
        if (number?.value != null && !ACCOUNT_NUMBER.matches(number.value!!)) {
            extra += FieldError("bankAccountNumber", FieldErrorCode.INVALID_FORMAT, mapOf("format" to "accountNumber"))
        }
        AsoHttp.refuse(fields, extra)
        return answer(members.setBank(memberId, version, code?.value, type?.value, number?.value, session))
    }

    @RequiresPermission(AsoPermissions.MEMBER_VERIFY)
    @PostMapping("/{id}/bank/verify")
    @Operation(operationId = "verifyAssociationMemberBank", summary = "UC-ASO-008: Verify a member's bank details")
    fun verifyBank(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MemberResponse> {
        val memberId = AsoHttp.uuid(id)
        return answer(members.verifyBank(memberId, IfMatch.parse(ifMatch), session))
    }

    @RequiresPermission(AsoPermissions.MEMBER_UPDATE)
    @PostMapping("/{id}/instructions")
    @Operation(
        operationId = "createAssociationInstruction",
        summary = "UC-ASO-009: Record a payroll instruction from a month",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new instruction",
                content = [Content(schema = Schema(implementation = InstructionResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = InstructionRequest::class))])
    fun addInstruction(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val memberId = AsoHttp.uuid(id)
        val values = readInstruction(body)
        return idempotency
            .run(key, "POST", "/api/v1/association/members/$memberId/instructions", body, session.userId) {
                Created(201, emptyMap(), members.addInstruction(memberId, values, session))
            }.toResponseEntity()
    }

    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @GetMapping("/{id}/instructions")
    @Operation(operationId = "listAssociationInstructions", summary = "UC-ASO-010: A member's instruction history and projected deductions")
    fun instructions(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): InstructionListResponse = members.instructions(AsoHttp.uuid(id))

    private fun answer(member: MemberResponse): ResponseEntity<MemberResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(member.version)).body(member)

    /** The fields sent by [body]: on a create every field (absent ones null, `employerCode` and `name` required); on a change only those sent. */
    private fun read(
        body: JsonNode?,
        create: Boolean,
    ): MemberValues {
        val fields = JsonBody.of(body, *MemberField.entries.map { it.json }.toTypedArray())
        val extra = mutableListOf<FieldError>()
        val values = mutableMapOf<MemberField, Any?>()
        for (field in MemberField.entries) {
            if (!fields.has(field.json)) {
                if (create) {
                    if (field in REQUIRED) extra += FieldError(field.json, FieldErrorCode.REQUIRED) else values[field] = null
                }
                continue
            }
            val node = checkNotNull(body).get(field.json)
            when {
                field.date ->
                    if (node.isNull) {
                        values[field] = null
                    } else {
                        fields.date(field.json)?.let { values[field] = it }
                    }
                field == MemberField.STATUS -> {
                    val status = fields.string(field.json, required = true, maxLength = MAX_CODE)
                    if (status != null && status !in STATUSES) {
                        extra += FieldError(field.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to STATUSES))
                    } else if (status != null) {
                        values[field] = status
                    }
                }
                else -> {
                    val patched =
                        fields.patchString(
                            field.json,
                            nullable = field !in REQUIRED,
                            maxLength =
                                if (field ==
                                    MemberField.NAME
                                ) {
                                    MAX_NAME
                                } else if (field == MemberField.ADDRESS) {
                                    MAX_ADDRESS
                                } else {
                                    MAX_TEXT
                                },
                            trim = true,
                            singleLine = true,
                        )
                    if (patched != null) values[field] = patched.value
                }
            }
        }
        AsoHttp.refuse(fields, extra)
        return values
    }

    private fun readInstruction(body: JsonNode?): InstructionValues {
        val fields =
            JsonBody.of(
                body,
                "effectiveMonth",
                "state",
                "baseSalary",
                "ordinaryBps",
                "extraMode",
                "extraBps",
                "extraAmount",
                "otherAmount",
                "otherLabel",
            )
        val extra = mutableListOf<FieldError>()
        val month = fields.string("effectiveMonth", required = true, maxLength = MONTH_LENGTH, trim = true, pattern = MONTH)
        val state = fields.string("state", required = true, maxLength = MAX_CODE)
        if (state != null && state !in INSTRUCTION_STATES) {
            extra += FieldError("state", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to INSTRUCTION_STATES))
        }
        val mode =
            if (fields.has("extraMode") &&
                !checkNotNull(body).get("extraMode").isNull
            ) {
                fields.string("extraMode", true, MAX_CODE)
            } else {
                "NO_APLICA"
            }
        if (mode != null &&
            mode !in EXTRA_MODES
        ) {
            extra += FieldError("extraMode", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to EXTRA_MODES))
        }
        val base = optionalInteger(fields, body, "baseSalary", 0, MAX_CENTS) ?: 0L
        val ordinary = optionalInteger(fields, body, "ordinaryBps", 0, MAX_BPS.toLong())?.toInt() ?: 0
        val extraBps = optionalInteger(fields, body, "extraBps", 0, MAX_BPS.toLong())?.toInt()
        val extraAmount = optionalInteger(fields, body, "extraAmount", 0, MAX_CENTS)
        val other = optionalInteger(fields, body, "otherAmount", 0, MAX_CENTS) ?: 0L
        val label = fields.patchString("otherLabel", nullable = true, maxLength = MAX_LABEL, trim = true, singleLine = true)?.value
        // The extraordinary deduction is given as the mode says: a percentage, a fixed amount, or none.
        if (mode == "PORCENTAJE" && extraBps == null) extra += FieldError("extraBps", FieldErrorCode.REQUIRED)
        if (mode == "MONTO_FIJO" && extraAmount == null) extra += FieldError("extraAmount", FieldErrorCode.REQUIRED)
        if (state == "HABILITADA" && base <= 0) extra += FieldError("baseSalary", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1))
        AsoHttp.refuse(fields, extra)
        return InstructionValues(
            effectiveMonth = checkNotNull(month),
            state = checkNotNull(state),
            baseSalary = base,
            ordinaryBps = ordinary,
            extraMode = checkNotNull(mode),
            extraBps = extraBps.takeIf { mode == "PORCENTAJE" },
            extraAmount = extraAmount.takeIf { mode == "MONTO_FIJO" },
            otherAmount = other,
            otherLabel = label,
        )
    }

    /** An integer field that may be absent or `null`. */
    private fun optionalInteger(
        fields: JsonBody,
        body: JsonNode?,
        field: String,
        min: Long,
        max: Long,
    ): Long? = if (fields.has(field) && !checkNotNull(body).get(field).isNull) fields.integer(field, min, max) else null

    private companion object {
        const val Q = "q"
        const val STATUS = "status"
        const val MAX_Q = 50
        const val MAX_CODE = 40
        const val MAX_NAME = 200
        const val MAX_ADDRESS = 300
        const val MAX_TEXT = 100
        const val MAX_LABEL = 100
        const val MAX_ACCOUNT_NUMBER = 34
        const val MONTH_LENGTH = 7
        const val MAX_CENTS = 1_000_000_000_000L
        const val MAX_BPS = 10_000
        val STATUSES = listOf("POR_CONFIRMAR", "ACTIVO", "INACTIVO")
        val INSTRUCTION_STATES = listOf("PENDIENTE", "HABILITADA", "SUSPENDIDA")
        val EXTRA_MODES = listOf("NO_APLICA", "PORCENTAJE", "MONTO_FIJO")
        val ACCOUNT_TYPES = listOf("MONETARIA", "AHORRO")
        val ACCOUNT_NUMBER = Regex("[0-9][0-9 -]{4,32}[0-9]")
        val MONTH = Regex("[0-9]{4}-(0[1-9]|1[0-2])")
        val REQUIRED = setOf(MemberField.EMPLOYER_CODE, MemberField.NAME)
    }
}
