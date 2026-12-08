package com.bbacore.partners.cli

import com.bbacore.kernel.SortKey
import com.bbacore.partners.common.PartnerText
import com.bbacore.partners.common.RejectRequest
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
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

@RestController
@RequestMapping("/api/v1/customers")
@Tag(name = "CLI")
internal class CustomerController(
    private val customers: CustomerService,
    private val idempotency: Idempotency,
) {
    // UC-CLI-001: offset paging, filters `q` and `status` (repeatable), sortable by `code` and `legalName`.
    private val listSpec =
        ListSpec(sortable = setOf("code", "legalName"), defaultSort = listOf(SortKey("code")), filters = setOf(Q, STATUS, SEGMENT))

    @RequiresPermission(CliPermissions.CUSTOMER_READ)
    @GetMapping
    @Operation(operationId = "listCustomers", summary = "UC-CLI-001: List customers")
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Code, names, NIT or CUI, or employee code",
        schema = Schema(type = "string", maxLength = 50),
    )
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(implementation = CustomerStatus::class)),
    )
    @Parameter(
        name = SEGMENT,
        `in` = ParameterIn.QUERY,
        description = "Repeatable (BR-CLI-013)",
        array =
            ArraySchema(
                schema = Schema(type = "string", allowableValues = ["SOCIO", "EMPLEADO", "PUBLICO", "INSTITUCIONAL", "ANTERIOR"]),
            ),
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
        description = "`code`, `legalName`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): CustomerListResponse {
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
                .map { value -> CustomerStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
                .toSet()
        val segments = list.filter(SEGMENT).onEach { if (it !in SEGMENTS) throw invalid(SEGMENT) }.toSet()
        return customers.list(list, CustomerFilter(text, statuses, segments), session.permissions)
    }

    @RequiresPermission(CliPermissions.CUSTOMER_READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getCustomer", summary = "UC-CLI-002: See a customer and its approval history")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerResponse> = answer(customers.get(uuid(id), session.permissions))

    @RequiresPermission(CliPermissions.CUSTOMER_CREATE)
    @PostMapping
    @Operation(
        operationId = "createCustomer",
        summary = "UC-CLI-003: Request a new customer",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new customer, waiting for review",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = CustomerResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CustomerRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val values = read(body, create = true)
        return idempotency
            .run(key, "POST", "/api/v1/customers", body, session.userId) {
                val created = customers.create(values, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "/api/v1/customers/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(CliPermissions.CUSTOMER_UPDATE)
    @PatchMapping("/{id}")
    @Operation(operationId = "updateCustomer", summary = "UC-CLI-004: Change a customer")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CustomerRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerResponse> {
        val customerId = uuid(id)
        val version = IfMatch.parse(ifMatch) // E5
        val values = read(body, create = false)
        return answer(customers.update(customerId, version, values, session))
    }

    @RequiresPermission(CliPermissions.CUSTOMER_REVIEW)
    @PostMapping("/{id}/validate")
    @Operation(operationId = "validateCustomer", summary = "UC-CLI-005: Validate a customer")
    fun validate(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerResponse> {
        val customerId = uuid(id)
        return answer(customers.validate(customerId, IfMatch.parse(ifMatch), session))
    }

    @RequiresPermission(CliPermissions.CUSTOMER_APPROVE)
    @PostMapping("/{id}/approve")
    @Operation(operationId = "approveCustomer", summary = "UC-CLI-006: Approve a customer")
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerResponse> {
        val customerId = uuid(id)
        return answer(customers.approve(customerId, IfMatch.parse(ifMatch), session))
    }

    // UC-CLI-007 E1: the permission depends on the customer's status (review or approval), so the service checks it.
    @AuthenticatedOnly
    @PostMapping("/{id}/reject")
    @Operation(operationId = "rejectCustomer", summary = "UC-CLI-007: Reject a customer")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = RejectRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerResponse> {
        val customerId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate() // E2
        return answer(customers.reject(customerId, version, checkNotNull(reason), session))
    }

    @RequiresPermission(CliPermissions.CUSTOMER_BLOCK)
    @PostMapping("/{id}/stop")
    @Operation(operationId = "stopCustomer", summary = "UC-CLI-008: Deactivate or block a customer")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CustomerStopRequest::class))])
    fun stop(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerResponse> {
        val customerId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, STATUS, REASON)
        val status = fields.string(STATUS, required = true, maxLength = MAX_CODE)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        val stopped = status?.let { value -> STOP_STATUSES.firstOrNull { it.name == value } }
        refuse(
            fields,
            listOfNotNull(
                FieldError(STATUS, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to STOP_STATUSES.map { it.name }))
                    .takeIf { status != null && stopped == null },
            ),
        ) // E2
        return answer(customers.stop(customerId, version, checkNotNull(stopped), checkNotNull(reason), session))
    }

    @RequiresPermission(CliPermissions.CUSTOMER_BLOCK)
    @PostMapping("/{id}/reactivate")
    @Operation(operationId = "reactivateCustomer", summary = "UC-CLI-009: Reactivate a customer")
    fun reactivate(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerResponse> {
        val customerId = uuid(id)
        return answer(customers.reactivate(customerId, IfMatch.parse(ifMatch), session))
    }

    private fun answer(customer: CustomerResponse): ResponseEntity<CustomerResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(customer.version)).body(customer)

    /**
     * The customer's fields from [body] (UC-CLI-003 E2, UC-CLI-004 E3): their types, limits and codes. On a create every field is
     * read, an absent one taking its default (BR-CLI-003) and `legalName` and `nit` required; on a change only the fields sent,
     * `null` clearing an optional one. The credit terms and the exemption are checked by the service, on the record as stored.
     */
    private fun read(
        body: JsonNode?,
        create: Boolean,
    ): CustomerValues {
        val fields = JsonBody.of(body, *CustomerField.entries.map { it.json }.toTypedArray())
        val extra = mutableListOf<FieldError>()
        val values = mutableMapOf<CustomerField, Any?>()
        // BR-CLI-002 as revised: the kind the NIT is read by. A change that does not send it leaves it to the service, which knows
        // the stored kind; here the text must be one or the other, so a malformed one is refused with the body's other errors.
        val sentKind =
            body
                ?.get(CustomerField.ID_KIND.json)
                ?.takeIf { it.isString }
                ?.stringValue()
                ?.takeIf { it in CustomerField.ID_KIND.allowed }
        val kind = sentKind ?: (CustomerField.ID_KIND.default as String).takeIf { create }
        for (field in CustomerField.entries) {
            if (!fields.has(field.json)) {
                if (create) {
                    if (field.required) extra += FieldError(field.json, FieldErrorCode.REQUIRED) else values[field] = field.default
                }
                continue
            }
            val value: Any? =
                when (field.kind) {
                    CustomerFieldKind.TEXT ->
                        fields
                            .patchString(field.json, nullable = !field.required, maxLength = field.max, trim = true, singleLine = true)
                            ?.let { Present(it.value) }
                    CustomerFieldKind.EMAIL ->
                        fields
                            .patchString(
                                field.json,
                                nullable = true,
                                maxLength = field.max,
                                trim = true,
                                singleLine = true,
                                pattern = EMAIL,
                            )?.let { Present(it.value) }
                    CustomerFieldKind.NIT ->
                        fields.patchString(field.json, nullable = false, maxLength = field.max, trim = true, singleLine = true)?.let {
                            val text = checkNotNull(it.value)
                            val parsed =
                                when (kind) {
                                    NIT_KIND -> PartnerText.parseNit(text)
                                    CUI_KIND -> PartnerText.parseCui(text)
                                    else -> PartnerText.parseNit(text) ?: PartnerText.parseCui(text)
                                }
                            when {
                                // BR-CLI-002: CF is the consumer final's alone (BR-CLI-007).
                                text.filter { c -> c.isLetterOrDigit() }.uppercase() == FINAL_CONSUMER_NIT ->
                                    null.also { extra += FieldError(field.json, FieldErrorCode.NOT_ALLOWED_VALUE) }
                                // A NIT: punctuation and leading zeros go; any letter but K, or a K that is not last, is not one. A
                                // CUI: 13 digits, spaces and hyphens apart. The text goes on as sent: the service reads it by the
                                // kind the customer will have.
                                parsed != null -> Present(text)
                                else ->
                                    null.also {
                                        extra +=
                                            FieldError(
                                                field.json,
                                                FieldErrorCode.INVALID_FORMAT,
                                                mapOf("format" to if (kind == CUI_KIND) "cui" else "nit"),
                                            )
                                    }
                            }
                        }
                    CustomerFieldKind.CODE ->
                        fields.patchString(field.json, nullable = false, maxLength = MAX_CODE)?.let { patched ->
                            // A kept value (the segment ANTERIOR) passes here; the service refuses choosing it (BR-CLI-013).
                            if (patched.value in field.allowed || (field.kept != null && patched.value == field.kept)) {
                                Present(patched.value)
                            } else {
                                null.also {
                                    extra += FieldError(field.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to field.allowed))
                                }
                            }
                        }
                    CustomerFieldKind.BOOLEAN -> fields.patchBoolean(field.json)?.let { Present(it) }
                    CustomerFieldKind.MONEY -> fields.integer(field.json, 0, MAX_CREDIT_LIMIT)?.let { Present(it) }
                    CustomerFieldKind.DAYS -> fields.integer(field.json, 0, MAX_CREDIT_DAYS)?.let { Present(it) }
                    // JsonBody's date() refuses null as REQUIRED; a merge patch clears the date with null.
                    CustomerFieldKind.DATE ->
                        if (checkNotNull(body).get(field.json).isNull) Present(null) else fields.date(field.json)?.let { Present(it) }
                    CustomerFieldKind.ACCOUNT, CustomerFieldKind.DIMENSION -> fields.patchUuid(field.json)?.let { Present(it.value) }
                }
            if (value is Present) values[field] = value.value
        }
        refuse(fields, extra)
        return values
    }

    /** One answer with JsonBody's errors and [extra], or nothing when there is none. */
    private fun refuse(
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

    /** A path id that is not a UUID is a customer that does not exist (UC-CLI-002 E2). */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    /** A value read from the body, which may itself be null (a cleared field). */
    private class Present(
        val value: Any?,
    )

    private companion object {
        const val Q = "q"
        const val STATUS = "status"
        const val SEGMENT = "segment"
        const val REASON = "reason"
        const val NIT_KIND = "NIT"
        const val CUI_KIND = "CUI"
        const val MAX_Q = 50
        const val MAX_REASON = 500
        const val MAX_CODE = 40
        const val MAX_CREDIT_LIMIT = 99_999_999_999L
        const val MAX_CREDIT_DAYS = 365L
        const val FINAL_CONSUMER_NIT = "CF"
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"3\"`"
        val STOP_STATUSES = listOf(CustomerStatus.INACTIVO, CustomerStatus.BLOQUEADO)
        val SEGMENTS = CustomerField.SEGMENT.allowed + listOfNotNull(CustomerField.SEGMENT.kept)
        val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    }
}
