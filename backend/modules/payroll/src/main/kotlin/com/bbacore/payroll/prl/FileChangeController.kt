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
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-PRL-112..119 (V338 HR-3 stage A): the file-change requests, "Solicitudes de cambio de expediente" (BR-PRL-077, BR-PRL-078,
 * BR-PRL-079): proposed, corrected, discarded, listed, seen, authorised, returned and closed.
 */
@RestController
@RequestMapping(FileChangeController.PATH)
@Tag(name = "PRL")
internal class FileChangeController(
    private val changes: FileChangeService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("createdAt", "number", "employeeCode"),
            defaultSort = listOf(SortKey("createdAt", descending = true)),
            filters = setOf(STATUS, SCOPE, EMPLOYEE_ID),
        )

    // ---- UC-PRL-112 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/employees/{id}/file-changes")
    @Operation(
        operationId = "proposeFileChange",
        summary = "UC-PRL-112: Propose a file change in one scope (or save its draft)",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The request, PENDIENTE with its round, or BORRADOR",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = FileChangeResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = FileChangeRequest::class))])
    fun propose(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fileId = uuid(id)
        val input = readInput(body, scope = null)
        return idempotency
            .run(key, "POST", "$PATH/employees/$fileId/file-changes", body, session.userId) {
                val created = changes.propose(fileId, input, session)
                Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(created.version)), created)
            }.toResponseEntity()
    }

    // ---- UC-PRL-113 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PutMapping("/file-changes/{id}")
    @Operation(operationId = "updateFileChange", summary = "UC-PRL-113: Correct a draft or a returned file change, and send it")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = FileChangeUpdateRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<FileChangeResponse> {
        val changeId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val input = readInput(body, scope = changes.scopeOf(changeId))
        return answer(changes.update(changeId, version, input, session))
    }

    // ---- UC-PRL-114 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/file-changes/{id}/discard")
    @Operation(operationId = "discardFileChange", summary = "UC-PRL-114: Discard a draft file change")
    fun discard(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<FileChangeResponse> {
        val changeId = uuid(id)
        return answer(changes.discard(changeId, IfMatch.parse(ifMatch), session))
    }

    // ---- UC-PRL-115 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/file-changes")
    @Operation(operationId = "listFileChanges", summary = "UC-PRL-115: List file changes")
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = FileChangeStatus::class)))
    @Parameter(name = SCOPE, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = FileChangeScope::class)))
    @Parameter(name = EMPLOYEE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`createdAt`, `number` or `employeeCode`, `-` for descending; default `-createdAt`",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): FileChangeListResponse {
        val parsed = listSpec.parse(request.parameterMap)
        val statuses = parsed.filter(STATUS)
        val scopes = parsed.filter(SCOPE)
        allowed(statuses, FileChangeStatus.entries.map { it.name }, STATUS)
        allowed(scopes, FileChangeScope.entries.map { it.name }, SCOPE)
        val employee = parsed.filter(EMPLOYEE_ID)
        if (employee.size > 1) throw invalid(EMPLOYEE_ID)
        val employeeId = employee.singleOrNull()?.let { JsonBody.parseUuid(it) ?: throw invalid(EMPLOYEE_ID) }
        return changes.list(parsed, FileChangeService.Filter(statuses, scopes, employeeId), session)
    }

    // ---- UC-PRL-116 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/file-changes/{id}")
    @Operation(operationId = "getFileChange", summary = "UC-PRL-116: See a file change, its revisions and rounds")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<FileChangeResponse> = answer(changes.get(uuid(id), session))

    // ---- UC-PRL-117 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @PostMapping("/file-changes/{id}/approve")
    @Operation(operationId = "approveFileChange", summary = "UC-PRL-117: Authorise a file change, which applies at once")
    @OpenApiBody(required = false, content = [Content(schema = Schema(implementation = FileChangeApproval::class))])
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<FileChangeResponse> {
        val changeId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        var note: String? = null
        if (body != null && !body.isNull) {
            val fields = JsonBody.of(body, NOTE)
            note =
                fields
                    .string(
                        NOTE,
                        required = false,
                        maxLength = DecisionNotes.MAX,
                        trim = true,
                        singleLine = true,
                    )?.takeIf { it.isNotEmpty() }
            fields.validate()
        }
        return answer(changes.approve(changeId, version, note, session))
    }

    // ---- UC-PRL-118, UC-PRL-119 ---------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @PostMapping("/file-changes/{id}/return")
    @Operation(operationId = "returnFileChange", summary = "UC-PRL-118: Return a file change for correction, with a note")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = FileChangeNote::class))])
    fun returnChange(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<FileChangeResponse> = decide(id, ifMatch, body, FileChangeStatus.DEVUELTA, session)

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @PostMapping("/file-changes/{id}/close")
    @Operation(operationId = "closeFileChange", summary = "UC-PRL-119: Close a file change as not authorised, with a note")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = FileChangeNote::class))])
    fun close(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<FileChangeResponse> = decide(id, ifMatch, body, FileChangeStatus.NO_AUTORIZADA, session)

    private fun decide(
        id: String,
        ifMatch: String?,
        body: JsonNode?,
        status: FileChangeStatus,
        session: CurrentSession,
    ): ResponseEntity<FileChangeResponse> {
        val changeId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, NOTE)
        val note = fields.string(NOTE, required = true, maxLength = DecisionNotes.MAX, trim = true, singleLine = true)
        fields.validate()
        if (!DecisionNotes.isValid(checkNotNull(note))) throw ApiException(PrlErrorCode.PRL_DECISION_NOTE_INVALID)
        return answer(changes.decide(changeId, version, status, note, session))
    }

    // ---- reading ------------------------------------------------------------------------------------------------------------

    /** UC-PRL-112's body, or UC-PRL-113's when [scope] is the stored request's (the body then carries none). */
    private fun readInput(
        body: JsonNode?,
        scope: FileChangeScope?,
    ): FileChangeInput {
        val fields =
            JsonBody.of(
                body,
                *(listOfNotNull(SCOPE.takeIf { scope == null }) + listOf(BEFORE, AFTER, SUPPORT, DRAFT)).toTypedArray(),
            )
        val node = checkNotNull(body)
        val extra = mutableListOf<FieldError>()
        var read = scope
        if (scope == null) {
            val text = fields.string(SCOPE, required = true, maxLength = MAX_CHOICE)
            read = text?.let { value -> FileChangeScope.entries.firstOrNull { it.name == value } }
            if (text != null && read == null) {
                extra += FieldError(SCOPE, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to FileChangeScope.entries.map { it.name }))
            }
        }
        val draft =
            node.get(DRAFT)?.let { value ->
                when {
                    value.isNull -> false
                    value.isBoolean -> value.booleanValue()
                    else -> false.also { extra += FieldError(DRAFT, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "boolean")) }
                }
            } ?: false
        val support =
            fields.string(SUPPORT, required = false, maxLength = MAX_SUPPORT, trim = true, singleLine = true, minLength = MIN_SUPPORT)
        var before: ChangeValues? = null
        var after: ChangeValues? = null
        if (read != null) {
            before = ChangeValuesReader.read(fields, node, BEFORE, read, extra)
            after = ChangeValuesReader.read(fields, node, AFTER, read, extra)
            if (before != null && after != null) {
                if (after.isEmpty()) extra += FieldError(AFTER, FieldErrorCode.REQUIRED)
                if (before.keys != after.keys) extra += FieldError(BEFORE, FieldErrorCode.REQUIRED, mapOf("fields" to "same as after"))
            }
            if (support == null && !draft && read != FileChangeScope.LIBRO) extra += FieldError(SUPPORT, FieldErrorCode.REQUIRED)
        } else {
            fields.nested(BEFORE)
            fields.nested(AFTER)
        }
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return FileChangeInput(checkNotNull(read), checkNotNull(before), checkNotNull(after), support, draft)
    }

    private fun answer(change: FileChangeResponse): ResponseEntity<FileChangeResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(change.version)).body(change)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun allowed(
        values: List<String>,
        allowed: List<String>,
        param: String,
    ) {
        if (values.any { it !in allowed }) throw invalid(param)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        const val PATH = "/api/v1/payroll"
        private const val STATUS = "status"
        private const val SCOPE = "scope"
        private const val EMPLOYEE_ID = "employeeId"
        private const val BEFORE = "before"
        private const val AFTER = "after"
        private const val SUPPORT = "support"
        private const val DRAFT = "draft"
        private const val NOTE = "note"
        private const val MAX_CHOICE = 20
        private const val MAX_SUPPORT = 160
        private const val MIN_SUPPORT = 3
        private const val IF_MATCH_TEXT = "The request's version as the client read it, quoted: `\"1\"`"
    }
}
