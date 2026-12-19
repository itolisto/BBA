package com.bbacore.payroll.prl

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

/** UC-PRL-003..006, UC-PRL-009 (UC-PRL-007 is retired, T-PRL P3): the labour files ("Expedientes"; BR-PRL-019, BR-PRL-020). */
@RestController
@RequestMapping(LabourFileController.PATH)
@Tag(name = "PRL")
internal class LabourFileController(
    private val files: LabourFileService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("employeeCode", "hireDate"),
            defaultSort = listOf(SortKey("employeeCode")),
            filters = setOf(Q, STATUS, SCHEME, FREQUENCY, BRANCH_ID),
        )

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping
    @Operation(operationId = "listLabourFiles", summary = "UC-PRL-004: List labour files")
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "The file's code, the employee's name or EMP- code",
        schema = Schema(maxLength = 50),
    )
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = FileStatus::class)))
    @Parameter(name = SCHEME, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = PayScheme::class)))
    @Parameter(name = FREQUENCY, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = PayFrequency::class)))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`employeeCode` or `hireDate`, `-` for descending; default `employeeCode`",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): LabourFileListResponse {
        val parsed = listSpec.parse(request.parameterMap)
        val q =
            parsed.filter(Q).let { values ->
                if (values.size > 1) throw invalid(Q)
                values
                    .singleOrNull()
                    ?.trim()
                    ?.also {
                        if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                    }?.takeIf { it.isNotEmpty() }
            }
        allowed(parsed.filter(STATUS), FileStatus.entries.map { it.name }, STATUS)
        allowed(parsed.filter(SCHEME), PayScheme.entries.map { it.name }, SCHEME)
        allowed(parsed.filter(FREQUENCY), PayFrequency.entries.map { it.name }, FREQUENCY)
        parsed.filter(BRANCH_ID).let { values ->
            if (values.size > 1 || values.any { JsonBody.parseUuid(it) == null }) throw invalid(BRANCH_ID)
        }
        return files.list(parsed, q)
    }

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getLabourFile", summary = "UC-PRL-005: See a labour file")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<LabourFileResponse> = answer(files.get(uuid(id)))

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping
    @Operation(
        operationId = "openLabourFile",
        summary = "UC-PRL-003: Open an employee's labour file",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new file, ACTIVO, with its first salary",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = LabourFileResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = LabourFileRequest::class))])
    fun open(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val opening = readOpening(body)
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created = files.create(opening, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PatchMapping("/{id}")
    @Operation(operationId = "updateLabourFile", summary = "UC-PRL-006: Change a labour file (not its salary)")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = LabourFilePatch::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<LabourFileResponse> {
        val fileId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, *FileField.entries.map { it.json }.toTypedArray())
        val extra = mutableListOf<FieldError>()
        val values = readFields(body!!, fields, extra, create = false)
        refuse(fields, extra)
        return answer(files.update(fileId, version, values, session))
    }

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/{id}/termination")
    @Operation(operationId = "terminateLabourFile", summary = "UC-PRL-009: End an employment")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = TerminationRequest::class))])
    fun terminate(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<LabourFileResponse> {
        val fileId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, TERMINATION_DATE, REASON)
        val date = fields.date(TERMINATION_DATE)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true)
        fields.validate()
        return answer(files.terminate(fileId, version, checkNotNull(date), checkNotNull(reason), session))
    }

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/{id}/post-assignments")
    @Operation(operationId = "assignLabourFilePost", summary = "UC-PRL-008: Assign a guard to a post from a date")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PostAssignmentRequest::class))])
    @ApiResponse(
        responseCode = "201",
        headers = [Header(name = HttpHeaders.ETAG, description = "The file's new version")],
        content = [Content(schema = Schema(implementation = LabourFileResponse::class))],
    )
    fun assignPost(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<LabourFileResponse> {
        val fileId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, CONTRACT_LINE_ID, VALID_FROM)
        val line = fields.uuid(CONTRACT_LINE_ID)
        val from = fields.date(VALID_FROM)
        fields.validate() // E2
        val file = files.assignPost(fileId, version, checkNotNull(line), checkNotNull(from), session)
        return ResponseEntity.status(201).header(HttpHeaders.ETAG, IfMatch.etag(file.version)).body(file)
    }

    // ---- reading ------------------------------------------------------------------------------------------------------------

    private fun readOpening(body: JsonNode?): FileOpening {
        val accepted = FileField.entries.map { it.json } + listOf(EMPLOYEE_ID, MONTHLY_SALARY, SALARY_FROM)
        val fields = JsonBody.of(body, *accepted.toTypedArray())
        val extra = mutableListOf<FieldError>()
        val employeeId = fields.uuid(EMPLOYEE_ID)
        val values = readFields(body!!, fields, extra, create = true)
        val salary = fields.integer(MONTHLY_SALARY, 1, MAX_SALARY)
        val salaryFrom = if (body.get(SALARY_FROM)?.isNull == false) fields.date(SALARY_FROM) else null
        refuse(fields, extra)
        return FileOpening(checkNotNull(employeeId), values, checkNotNull(salary), salaryFrom)
    }

    /**
     * The file's fields of [body] (UC-PRL-003 E2, UC-PRL-006 E2). On a create every field is read: a required one missing is
     * `REQUIRED` (but the [DEFAULTED] fields: `frequency`, which defaults to the company's, `paymentMethod`, a transfer by default, and V338's contract permissions and ISR method), an optional one absent is null. On a patch only the fields
     * sent; `null` clears an optional one and is `REQUIRED` on a required one.
     */
    private fun readFields(
        body: JsonNode,
        fields: JsonBody,
        extra: MutableList<FieldError>,
        create: Boolean,
    ): FileValues {
        val values = mutableMapOf<FileField, Any?>()
        for (field in FileField.entries) {
            val node = body.get(field.json)
            if (node == null || (create && node.isNull)) {
                if (create) {
                    if (field.required && field !in DEFAULTED) {
                        extra += FieldError(field.json, FieldErrorCode.REQUIRED)
                    } else {
                        values[field] = null
                    }
                }
                continue
            }
            if (node.isNull) {
                if (field.required) extra += FieldError(field.json, FieldErrorCode.REQUIRED) else values[field] = null
                continue
            }
            val value: Any? =
                when (field) {
                    FileField.EMPLOYEE_CODE ->
                        fields
                            .string(field.json, required = true, maxLength = MAX_CODE, singleLine = true)
                            ?.also {
                                if (it.trim() != it) extra += FieldError(field.json, FieldErrorCode.INVALID_FORMAT)
                            }?.takeIf { it.trim() == it }
                    FileField.POSITION ->
                        fields.string(
                            field.json,
                            required = true,
                            maxLength = MAX_POSITION,
                            trim = true,
                            singleLine = true,
                        )
                    FileField.IGSS_NUMBER -> fields.string(field.json, required = true, maxLength = MAX_IGSS, pattern = IGSS)
                    FileField.HIRE_DATE -> fields.date(field.json)
                    FileField.REST_WEEKDAY -> fields.integer(field.json, 1, 7)?.toInt()
                    FileField.BRANCH, FileField.COST_CENTRE, FileField.BUSINESS_LINE, FileField.PROJECT -> fields.uuid(field.json)
                    FileField.SCHEME -> choice(fields, field, PayScheme.entries.map { it.name }, extra)
                    FileField.FREQUENCY -> choice(fields, field, PayFrequency.entries.map { it.name }, extra)
                    FileField.WORK_CENTRE -> choice(fields, field, WorkCentre.entries.map { it.name }, extra)
                    FileField.ACTIVITY -> choice(fields, field, WorkActivity.entries.map { it.name }, extra)
                    FileField.PAYMENT_METHOD -> choice(fields, field, PaymentMethod.entries.map { it.name }, extra)
                    FileField.ADDRESS -> text(fields, field, MAX_ADDRESS)
                    FileField.PHONE -> text(fields, field, MAX_PHONE)
                    FileField.DEPARTMENT -> text(fields, field, MAX_UNIT)
                    FileField.SECTION -> text(fields, field, MAX_UNIT)
                    FileField.LICENCE_NUMBER -> text(fields, field, MAX_LICENCE)
                    FileField.BIRTH_DATE -> fields.date(field.json)
                    FileField.GENDER -> text(fields, field, MAX_GENDER)
                    FileField.NATIONALITY -> text(fields, field, MAX_NATIONALITY)
                    FileField.OVERTIME_ALLOWED, FileField.PRODUCTIVITY_ALLOWED -> fields.patchBoolean(field.json)
                    FileField.ISR_METHOD -> choice(fields, field, IsrMethod.entries.map { it.name }, extra)
                    FileField.GIVEN_NAMES, FileField.SURNAMES -> text(fields, field, MAX_NAME)
                    FileField.LICENCE_STATUS -> choice(fields, field, LicenceStatus.entries.map { it.name }, extra)
                }
            if (value != null) values[field] = value
        }
        return values
    }

    /** T-PRL P4 (N-44): a trimmed one-line text of the file's own data, within its column's length. */
    private fun text(
        fields: JsonBody,
        field: FileField,
        max: Int,
    ): String? = fields.string(field.json, required = true, maxLength = max, trim = true, singleLine = true)

    private fun choice(
        fields: JsonBody,
        field: FileField,
        allowed: List<String>,
        extra: MutableList<FieldError>,
    ): String? {
        val text = fields.string(field.json, required = true, maxLength = MAX_CHOICE) ?: return null
        if (text in allowed) return text
        extra += FieldError(field.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to allowed))
        return null
    }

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

    private fun allowed(
        values: List<String>,
        allowed: List<String>,
        param: String,
    ) {
        if (values.any { it !in allowed }) throw invalid(param)
    }

    private fun answer(file: LabourFileResponse): ResponseEntity<LabourFileResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(file.version)).body(file)

    /** A path id that is not a UUID is a file that does not exist (UC-PRL-005 E2). */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        const val PATH = "/api/v1/payroll/employees"
        private const val Q = "q"
        private const val STATUS = "status"
        private const val SCHEME = "scheme"
        private const val FREQUENCY = "frequency"
        private const val BRANCH_ID = "branchId"
        private const val EMPLOYEE_ID = "employeeId"
        private const val MONTHLY_SALARY = "monthlySalary"
        private const val SALARY_FROM = "salaryFrom"
        private const val VALID_FROM = "validFrom"
        private const val CONTRACT_LINE_ID = "contractLineId"
        private const val TERMINATION_DATE = "terminationDate"
        private const val REASON = "reason"
        private const val MAX_Q = 50
        private const val MAX_CODE = 20
        private const val MAX_POSITION = 80
        private const val MAX_IGSS = 20
        private const val MAX_CHOICE = 20
        private const val MAX_ADDRESS = 200
        private const val MAX_PHONE = 30
        private const val MAX_UNIT = 80
        private const val MAX_LICENCE = 30
        private const val MAX_GENDER = 20
        private const val MAX_NATIONALITY = 60
        private const val MAX_NAME = 120

        /** Required on a patch (never cleared), but a create may omit them: the service gives them their default (BR-PRL-070). */
        private val DEFAULTED =
            setOf(
                FileField.FREQUENCY,
                FileField.PAYMENT_METHOD,
                FileField.OVERTIME_ALLOWED,
                FileField.PRODUCTIVITY_ALLOWED,
                FileField.ISR_METHOD,
            )
        private const val MAX_REASON = 200
        private const val MAX_SALARY = 100_000_000L
        private const val IF_MATCH_TEXT = "The file's version as the client read it, quoted: `\"3\"`"
        private val IGSS = Regex("^[0-9]{1,20}$")
    }
}
