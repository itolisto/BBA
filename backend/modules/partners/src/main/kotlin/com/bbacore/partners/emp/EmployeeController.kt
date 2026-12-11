package com.bbacore.partners.emp

import com.bbacore.kernel.SortKey
import com.bbacore.partners.common.PartnerText
import com.bbacore.partners.sup.SupPermissions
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
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-SUP-010..015: the employee record EMP (BR-SUP-023; slice 14b stage 4). */
@RestController
@RequestMapping("/api/v1/employees")
@Tag(name = "SUP")
internal class EmployeeController(
    private val employees: EmployeeService,
    private val idempotency: Idempotency,
) {
    // UC-SUP-010: offset paging, filters `q`, `status` (repeatable) and `bankVerified`, sortable by `code` and `name`.
    private val listSpec =
        ListSpec(sortable = setOf("code", "name"), defaultSort = listOf(SortKey("code")), filters = setOf(Q, STATUS, BANK_VERIFIED))

    @RequiresPermission(SupPermissions.EMPLOYEE_READ)
    @GetMapping
    @Operation(operationId = "listEmployees", summary = "UC-SUP-010: List employees")
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Code, name, CUI or NIT",
        schema = Schema(type = "string", maxLength = 50),
    )
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(implementation = EmployeeStatus::class)),
    )
    @Parameter(
        name = BANK_VERIFIED,
        `in` = ParameterIn.QUERY,
        description = "`true` or `false`",
        schema = Schema(type = "boolean"),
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
        description = "`code`, `name`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): EmployeeListResponse {
        val list = listSpec.parse(request.parameterMap)
        val q = list.filter(Q)
        if (q.size > 1) throw invalid(Q)
        val text =
            q.singleOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.also {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
            }
        val statuses =
            list
                .filter(STATUS)
                .map { value -> EmployeeStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
                .toSet()
        val verified = list.filter(BANK_VERIFIED)
        if (verified.size > 1 || verified.any { it != "true" && it != "false" }) throw invalid(BANK_VERIFIED)
        return employees.list(list, EmployeeFilter(text, statuses, verified.singleOrNull()?.toBooleanStrict()), session)
    }

    @RequiresPermission(SupPermissions.EMPLOYEE_READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getEmployee", summary = "UC-SUP-011: See an employee")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<EmployeeResponse> = answer(employees.get(uuid(id), session))

    @RequiresPermission(SupPermissions.EMPLOYEE_CREATE)
    @PostMapping
    @Operation(
        operationId = "createEmployee",
        summary = "UC-SUP-012: Register an employee",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new employee, ACTIVO",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = EmployeeResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = EmployeeRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val values = read(body, create = true)
        return idempotency
            .run(key, "POST", "/api/v1/employees", body, session.userId) {
                val created = employees.create(values, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "/api/v1/employees/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(SupPermissions.EMPLOYEE_UPDATE)
    @PatchMapping("/{id}")
    @Operation(operationId = "updateEmployee", summary = "UC-SUP-013: Change an employee")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = EmployeeRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<EmployeeResponse> {
        val employeeId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val values = read(body, create = false)
        return answer(employees.update(employeeId, version, values, session))
    }

    @RequiresPermission(SupPermissions.EMPLOYEE_VERIFY)
    @PostMapping("/{id}/verify-bank")
    @Operation(operationId = "verifyEmployeeBank", summary = "UC-SUP-014: Verify an employee's bank details")
    fun verifyBank(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<EmployeeResponse> {
        val employeeId = uuid(id)
        return answer(employees.verifyBank(employeeId, IfMatch.parse(ifMatch), session))
    }

    @RequiresPermission(SupPermissions.EMPLOYEE_BLOCK)
    @PostMapping("/{id}/status")
    @Operation(operationId = "changeEmployeeStatus", summary = "UC-SUP-015: Deactivate or reactivate an employee")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = EmployeeStatusRequest::class))])
    fun changeStatus(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<EmployeeResponse> {
        val employeeId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, STATUS, REASON)
        val status = fields.string(STATUS, required = true, maxLength = MAX_CODE)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        val parsed = status?.let { value -> EmployeeStatus.entries.firstOrNull { it.name == value } }
        refuse(
            fields,
            listOfNotNull(
                FieldError(STATUS, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to EmployeeStatus.entries.map { it.name }))
                    .takeIf { status != null && parsed == null },
            ),
        )
        return answer(employees.changeStatus(employeeId, version, checkNotNull(parsed), checkNotNull(reason), session))
    }

    private fun answer(employee: EmployeeResponse): ResponseEntity<EmployeeResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(employee.version)).body(employee)

    /**
     * The employee's fields from [body] (UC-SUP-012 E2, UC-SUP-013 E2). On a create every field is read, `name` and `cui` required
     * and an absent one null; on a change only the fields sent, `null` clearing an optional one.
     */
    private fun read(
        body: JsonNode?,
        create: Boolean,
    ): EmployeeValues {
        val fields = JsonBody.of(body, *EmployeeField.entries.map { it.json }.toTypedArray())
        val extra = mutableListOf<FieldError>()
        val values = mutableMapOf<EmployeeField, Any?>()
        for (field in EmployeeField.entries) {
            if (!fields.has(field.json)) {
                if (create) {
                    if (field in REQUIRED) extra += FieldError(field.json, FieldErrorCode.REQUIRED) else values[field] = null
                }
                continue
            }
            val patched: Pair<Boolean, Any?> =
                when (field) {
                    EmployeeField.NAME ->
                        fields.patchString(field.json, nullable = false, maxLength = MAX_NAME, trim = true, singleLine = true)?.let {
                            true to it.value
                        }
                    EmployeeField.CUI ->
                        fields.patchString(field.json, nullable = false, maxLength = MAX_CUI_TEXT, trim = true, singleLine = true)?.let {
                            val cui = it.value?.let(PartnerText::parseCui)
                            if (cui == null) {
                                extra += FieldError(field.json, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "cui"))
                            }
                            (cui != null) to cui
                        }
                    EmployeeField.NIT ->
                        fields.patchString(field.json, nullable = true, maxLength = MAX_NIT_TEXT, trim = true, singleLine = true)?.let {
                            val nit = it.value?.let(PartnerText::parseNit)
                            if (it.value != null && nit == null) {
                                extra += FieldError(field.json, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "nit"))
                            }
                            (it.value == null || nit != null) to nit
                        }
                    EmployeeField.BANK_NAME ->
                        fields.patchString(field.json, nullable = true, maxLength = MAX_BANK_NAME, trim = true, singleLine = true)?.let {
                            true to it.value
                        }
                    EmployeeField.BANK_ACCOUNT_NUMBER ->
                        fields
                            .patchString(field.json, nullable = true, maxLength = MAX_ACCOUNT_NUMBER, trim = true, singleLine = true)
                            ?.let { true to it.value }
                    EmployeeField.BANK_ACCOUNT_TYPE ->
                        fields.patchString(field.json, nullable = true, maxLength = MAX_CODE)?.let {
                            val ok = it.value == null || it.value in EmployeeField.ACCOUNT_TYPES
                            if (!ok) {
                                extra +=
                                    FieldError(
                                        field.json,
                                        FieldErrorCode.NOT_ALLOWED_VALUE,
                                        mapOf("allowed" to EmployeeField.ACCOUNT_TYPES),
                                    )
                            }
                            ok to it.value
                        }
                    EmployeeField.USER -> fields.patchUuid(field.json)?.let { true to it.value }
                } ?: continue
            if (patched.first) values[field] = patched.second
        }
        refuse(fields, extra)
        return values
    }

    /** One answer with JsonBody's errors and [extra], or nothing when there is none. */
    private fun refuse(
        fields: JsonBody,
        extra: List<FieldError>,
    ) {
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    /** A path id that is not a UUID is an employee that does not exist (UC-SUP-011 E2). */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val Q = "q"
        const val STATUS = "status"
        const val BANK_VERIFIED = "bankVerified"
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_REASON = 500
        const val MAX_CODE = 40
        const val MAX_NAME = 200
        const val MAX_CUI_TEXT = 20
        const val MAX_NIT_TEXT = 20
        const val MAX_BANK_NAME = 80
        const val MAX_ACCOUNT_NUMBER = 40
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"3\"`"
        val REQUIRED = setOf(EmployeeField.NAME, EmployeeField.CUI)
    }
}
