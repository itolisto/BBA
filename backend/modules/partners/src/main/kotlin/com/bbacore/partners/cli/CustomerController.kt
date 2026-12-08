package com.bbacore.partners.cli

import com.bbacore.kernel.SortKey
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
import org.springframework.web.bind.annotation.PutMapping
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
    private val reader: CustomerBodyReader,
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
        val values = reader.read(body, create = true)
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
        val values = reader.read(body, create = false)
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
        reader.refuse(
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

    @RequiresPermission(CliPermissions.CUSTOMER_UPDATE)
    @PutMapping("/{id}/contracts")
    @Operation(operationId = "replaceCustomerContracts", summary = "UC-CLI-015: Replace an institutional customer's contracts")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CustomerContractsRequest::class))])
    fun replaceContracts(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerResponse> {
        val customerId = uuid(id)
        val version = IfMatch.parse(ifMatch) // E4
        val items = readContracts(body) // E2
        return answer(customers.replaceContracts(customerId, version, items, session))
    }

    /** UC-CLI-015 E2: the set, each contract's fields, its references unique ignoring case and its dates in order. */
    private fun readContracts(body: JsonNode?): List<ContractInput> {
        val fields = JsonBody.of(body, CustomerContracts.CONTRACTS)
        val bodies = fields.objects(CustomerContracts.CONTRACTS, CustomerContracts.MAX_CONTRACTS, *CONTRACT_FIELDS)
        val nodes =
            body
                ?.get(CustomerContracts.CONTRACTS)
                ?.takeIf { it.isArray }
                ?.toList()
                .orEmpty()
        val extra = mutableListOf<FieldError>()
        val seen = mutableSetOf<String>()
        val items =
            if (bodies == null || bodies.size != nodes.size) {
                emptyList()
            } else {
                bodies.mapIndexedNotNull { index, item ->
                    val prefix = "${CustomerContracts.CONTRACTS}[$index]."
                    val reference = item.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
                    val unit = item.string(UNIT, required = true, maxLength = MAX_UNIT, trim = true, singleLine = true)
                    val line = item.optionalUuid(BUSINESS_LINE_ID)
                    val node = nodes[index]
                    val from = if (node.get(VALID_FROM).let { it == null || it.isNull }) null else item.date(VALID_FROM)
                    val to = if (node.get(VALID_TO).let { it == null || it.isNull }) null else item.date(VALID_TO)
                    if (reference != null && !seen.add(CustomerContracts.key(reference))) {
                        extra += FieldError(prefix + REFERENCE, FieldErrorCode.NOT_UNIQUE)
                    }
                    if (from != null && to != null && to.isBefore(from)) {
                        extra += FieldError(prefix + VALID_TO, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to from.toString()))
                    }
                    if (reference == null || unit == null) null else ContractInput(reference, line, unit, from, to)
                }
            }
        reader.refuse(fields, extra)
        return items
    }

    private fun answer(customer: CustomerResponse): ResponseEntity<CustomerResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(customer.version)).body(customer)

    /** A path id that is not a UUID is a customer that does not exist (UC-CLI-002 E2). */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val Q = "q"
        const val STATUS = "status"
        const val SEGMENT = "segment"
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_REASON = 500
        const val MAX_CODE = 40
        const val REFERENCE = "reference"
        const val UNIT = "unit"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val VALID_FROM = "validFrom"
        const val VALID_TO = "validTo"
        const val MAX_REFERENCE = 40
        const val MAX_UNIT = 60
        val CONTRACT_FIELDS = arrayOf(REFERENCE, BUSINESS_LINE_ID, UNIT, VALID_FROM, VALID_TO)
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"3\"`"
        val STOP_STATUSES = listOf(CustomerStatus.INACTIVO, CustomerStatus.BLOQUEADO)
        val SEGMENTS = CustomerField.SEGMENT.allowed + listOfNotNull(CustomerField.SEGMENT.kept)
    }
}
