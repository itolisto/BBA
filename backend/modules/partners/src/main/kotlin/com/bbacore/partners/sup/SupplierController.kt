package com.bbacore.partners.sup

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
@RequestMapping("/api/v1/suppliers")
@Tag(name = "SUP")
internal class SupplierController(
    private val suppliers: SupplierService,
    private val idempotency: Idempotency,
) {
    // UC-SUP-001: offset paging, filters `q`, `status` (repeatable) and, since slice T-SUP, `origin`, sortable by `code` and
    // `legalName`.
    private val listSpec =
        ListSpec(sortable = setOf("code", "legalName"), defaultSort = listOf(SortKey("code")), filters = setOf(Q, STATUS, ORIGIN))

    @RequiresPermission(SupPermissions.SUPPLIER_READ)
    @GetMapping
    @Operation(operationId = "listSuppliers", summary = "UC-SUP-001: List suppliers")
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Code, names, NIT, foreign tax id or products",
        schema = Schema(type = "string", maxLength = 50),
    )
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(implementation = SupplierStatus::class)),
    )
    @Parameter(
        name = ORIGIN,
        `in` = ParameterIn.QUERY,
        description = "Since slice T-SUP: `LOCAL` or `EXTERIOR`",
        schema = Schema(type = "string", allowableValues = ["LOCAL", "EXTERIOR"]),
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
    ): SupplierListResponse {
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
                .map { value ->
                    SupplierStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS)
                }.toSet()
        val origins = list.filter(ORIGIN)
        if (origins.size > 1 || origins.any { it !in SupplierField.ORIGIN.allowed }) throw invalid(ORIGIN)
        return suppliers.list(list, SupplierFilter(text, statuses, origins.singleOrNull()), session.permissions)
    }

    @RequiresPermission(SupPermissions.SUPPLIER_READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getSupplier", summary = "UC-SUP-002: See a supplier and its approval history")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierResponse> {
        val supplier = suppliers.get(uuid(id), session.permissions)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(supplier.version)).body(supplier)
    }

    @RequiresPermission(SupPermissions.SUPPLIER_CREATE)
    @PostMapping
    @Operation(
        operationId = "createSupplier",
        summary = "UC-SUP-003: Request a new supplier",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new supplier, waiting for review",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = SupplierResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SupplierRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val values = read(body, create = true)
        return idempotency
            .run(key, "POST", "/api/v1/suppliers", body, session.userId) {
                val created = suppliers.create(values, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "/api/v1/suppliers/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(SupPermissions.SUPPLIER_UPDATE)
    @PatchMapping("/{id}")
    @Operation(operationId = "updateSupplier", summary = "UC-SUP-004: Change a supplier")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SupplierRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierResponse> {
        val supplierId = uuid(id)
        val version = IfMatch.parse(ifMatch) // E5
        val values = read(body, create = false)
        return answer(suppliers.update(supplierId, version, values, session))
    }

    @RequiresPermission(SupPermissions.SUPPLIER_REVIEW)
    @PostMapping("/{id}/validate")
    @Operation(operationId = "validateSupplier", summary = "UC-SUP-005: Validate a supplier")
    fun validate(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierResponse> {
        val supplierId = uuid(id)
        return answer(suppliers.validate(supplierId, IfMatch.parse(ifMatch), session))
    }

    @RequiresPermission(SupPermissions.SUPPLIER_APPROVE)
    @PostMapping("/{id}/approve")
    @Operation(operationId = "approveSupplier", summary = "UC-SUP-006: Approve a supplier")
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierResponse> {
        val supplierId = uuid(id)
        return answer(suppliers.approve(supplierId, IfMatch.parse(ifMatch), session))
    }

    // UC-SUP-007 E1: the permission depends on the supplier's status (review or approval), so the service checks it.
    @AuthenticatedOnly
    @PostMapping("/{id}/reject")
    @Operation(operationId = "rejectSupplier", summary = "UC-SUP-007: Reject a supplier")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = RejectRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierResponse> {
        val supplierId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate() // E2
        return answer(suppliers.reject(supplierId, version, checkNotNull(reason), session))
    }

    @RequiresPermission(SupPermissions.SUPPLIER_BLOCK)
    @PostMapping("/{id}/deactivate")
    @Operation(operationId = "deactivateSupplier", summary = "UC-SUP-008: Deactivate or block a supplier")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DeactivateRequest::class))])
    fun deactivate(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierResponse> {
        val supplierId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, STATUS, REASON)
        val status = fields.string(STATUS, required = true, maxLength = MAX_CODE)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        val stopped = status?.let { value -> STOP_STATUSES.firstOrNull { it.name == value } }
        val statusError = status != null && stopped == null
        refuse(
            fields,
            listOfNotNull(
                FieldError(
                    STATUS,
                    FieldErrorCode.NOT_ALLOWED_VALUE,
                    mapOf(
                        "allowed" to
                            STOP_STATUSES.map {
                                it.name
                            },
                    ),
                ).takeIf { statusError },
            ),
        )
        return answer(suppliers.deactivate(supplierId, version, checkNotNull(stopped), checkNotNull(reason), session))
    }

    @RequiresPermission(SupPermissions.SUPPLIER_BLOCK)
    @PostMapping("/{id}/reactivate")
    @Operation(operationId = "reactivateSupplier", summary = "UC-SUP-009: Reactivate a supplier")
    fun reactivate(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierResponse> {
        val supplierId = uuid(id)
        return answer(suppliers.reactivate(supplierId, IfMatch.parse(ifMatch), session))
    }

    private fun answer(supplier: SupplierResponse): ResponseEntity<SupplierResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(supplier.version)).body(supplier)

    /**
     * The supplier's fields from [body] (UC-SUP-003 E2, UC-SUP-004 E3). On a create every field is read, an absent one taking its
     * default (BR-SUP-008) and `legalName` and the regimes required, and the identifiers and the country checked against the origin
     * (BR-SUP-022); on a change only the fields sent, `null` clearing an optional one, the origin an unknown field, and the origin's
     * checks the service's, on the stored supplier.
     */
    private fun read(
        body: JsonNode?,
        create: Boolean,
    ): SupplierValues {
        val accepted = SupplierField.entries.filter { create || !it.createOnly }
        val fields = JsonBody.of(body, *accepted.map { it.json }.toTypedArray())
        val extra = mutableListOf<FieldError>()
        val values = mutableMapOf<SupplierField, Any?>()
        for (field in accepted) {
            if (!fields.has(field.json)) {
                if (create) {
                    if (field.required) extra += FieldError(field.json, FieldErrorCode.REQUIRED) else values[field] = field.default
                }
                continue
            }
            val value: Any? =
                when (field.kind) {
                    FieldKind.TEXT, FieldKind.MULTILINE ->
                        fields
                            .patchString(
                                field.json,
                                nullable = !field.required,
                                maxLength = field.max,
                                trim = true,
                                singleLine =
                                    field.kind == FieldKind.TEXT,
                            )?.let { Present(it.value) }
                    FieldKind.EMAIL ->
                        fields
                            .patchString(
                                field.json,
                                nullable = true,
                                maxLength = field.max,
                                trim = true,
                                singleLine = true,
                                pattern = EMAIL,
                            )?.let {
                                Present(it.value)
                            }
                    FieldKind.NIT ->
                        fields.patchString(field.json, nullable = true, maxLength = field.max, trim = true, singleLine = true)?.let {
                            // Punctuation and leading zeros go; any letter but K, or a K that is not last, is not a NIT. Null is an
                            // EXTERIOR supplier's (BR-SUP-022), checked against the origin.
                            val nit = it.value?.let(PartnerText::parseNit)
                            if (it.value == null || nit != null) {
                                Present(nit)
                            } else {
                                null.also { extra += FieldError(field.json, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "nit")) }
                            }
                        }
                    FieldKind.COUNTRY ->
                        fields.patchString(field.json, nullable = true, maxLength = field.max, trim = true, singleLine = true)?.let {
                            val country = it.value?.let(SupplierField::parseCountry)
                            if (it.value == null || country != null) {
                                Present(country)
                            } else {
                                null.also { extra += FieldError(field.json, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "country")) }
                            }
                        }
                    FieldKind.FOREIGN_TAX_ID ->
                        fields.patchString(field.json, nullable = true, maxLength = field.max, trim = true, singleLine = true)?.let {
                            val id = it.value?.let(SupplierField::parseForeignTaxId)
                            if (it.value == null || id != null) {
                                Present(id)
                            } else {
                                null.also {
                                    extra += FieldError(field.json, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "foreignTaxId"))
                                }
                            }
                        }
                    FieldKind.CODE ->
                        fields.patchString(field.json, nullable = false, maxLength = MAX_CODE)?.let { patched ->
                            if (patched.value in field.allowed) {
                                Present(patched.value)
                            } else {
                                null.also {
                                    extra +=
                                        FieldError(field.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to field.allowed))
                                }
                            }
                        }
                    FieldKind.BOOLEAN -> fields.patchBoolean(field.json)?.let { Present(it) }
                    FieldKind.MONEY -> fields.integer(field.json, 0, MAX_CREDIT_LIMIT)?.let { Present(it) }
                    FieldKind.DAYS -> fields.integer(field.json, 0, MAX_CREDIT_DAYS)?.let { Present(it) }
                    FieldKind.ACCOUNT, FieldKind.COST_CENTER -> fields.patchUuid(field.json)?.let { Present(it.value) }
                }
            if (value is Present) values[field] = value.value
        }
        // BR-SUP-022: a LOCAL supplier is in GT unless the body says otherwise; the origin's checks, only on a valid origin.
        val origin = SupplierField.ORIGIN
        if (create && values[origin] == SupplierField.LOCAL && !fields.has(SupplierField.COUNTRY.json)) {
            values[SupplierField.COUNTRY] = SupplierField.GUATEMALA
        }
        val cross = if (create && origin in values) SupplierField.originErrors(values) else emptyList()
        refuse(fields, extra, cross)
        return values
    }

    /**
     * One answer with JsonBody's errors and [extra], or nothing when there is none; [cross] (the origin's checks, BR-SUP-022) adds
     * an error only on a field that has none yet, so a NIT refused for its format is not also missing.
     */
    private fun refuse(
        fields: JsonBody,
        extra: List<FieldError>,
        cross: List<FieldError> = emptyList(),
    ) {
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        val all = errors + cross.filter { added -> errors.none { it.field == added.field } }
        if (all.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = all)
    }

    /** A path id that is not a UUID is a supplier that does not exist (UC-SUP-002 E2). */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    /** A value read from the body, which may itself be null (a cleared field). */
    private class Present(
        val value: Any?,
    )

    private companion object {
        const val Q = "q"
        const val STATUS = "status"
        const val ORIGIN = "origin"
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_REASON = 500
        const val MAX_CODE = 40
        const val MAX_CREDIT_LIMIT = 99_999_999_999L
        const val MAX_CREDIT_DAYS = 365L
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"3\"`"
        val STOP_STATUSES = listOf(SupplierStatus.INACTIVO, SupplierStatus.BLOQUEADO)
        val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    }
}
