package com.bbacore.org.org

import com.bbacore.org.dim.DEPARTMENTS
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.request.Patched
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.headers.Header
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

/** UC-ORG-001..004: the company profile and its FEL establishments. */
@RestController
@RequestMapping("/api/v1/company")
@Tag(name = "ORG")
internal class CompanyController(
    private val company: CompanyService,
    private val idempotency: Idempotency,
) {
    @AuthenticatedOnly
    @GetMapping
    @Operation(operationId = "getCompany", summary = "UC-ORG-001: Get the company profile and its establishments")
    fun get(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CompanyResponse> {
        // E1: one resource, no parameters.
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to it)) }
        val found = company.get(withBranches(session))
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(found.version)).body(found)
    }

    @RequiresPermission(OrgPermissions.COMPANY_UPDATE)
    @PatchMapping
    @Operation(operationId = "updateCompany", summary = "UC-ORG-002: Change the company profile")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CompanyPatchRequest::class))])
    fun update(
        @Parameter(description = "The profile's version as UC-ORG-001 gave it, quoted; `\"0\"` before the first save", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CompanyResponse> {
        val expectedVersion = IfMatch.parse(ifMatch) // E6
        val fields =
            JsonBody.of(
                body,
                CompanyService.LEGAL_NAME,
                CompanyService.TRADE_NAME,
                CompanyService.NIT,
                CompanyService.FISCAL_ADDRESS,
                CompanyService.DTE_EMAIL,
                CompanyService.VAT_REGIME,
                CompanyService.ISR_REGIME,
            )
        val legalName =
            fields.patchString(
                CompanyService.LEGAL_NAME,
                nullable = false,
                maxLength = NAME_LENGTH,
                trim = true,
                singleLine = true,
            )
        val tradeName =
            fields.patchString(
                CompanyService.TRADE_NAME,
                nullable = true,
                maxLength = NAME_LENGTH,
                trim = true,
                singleLine = true,
            )
        val nitText = fields.patchString(CompanyService.NIT, nullable = false, maxLength = NIT_TEXT_LENGTH, trim = true, singleLine = true)
        val fiscalAddress =
            fields.patchString(CompanyService.FISCAL_ADDRESS, nullable = false, maxLength = ADDRESS_LENGTH, trim = true, singleLine = true)
        val dteEmail =
            fields.patchString(CompanyService.DTE_EMAIL, nullable = true, maxLength = EMAIL_LENGTH, trim = true, pattern = EMAIL)
        val vatRegime = fields.patchString(CompanyService.VAT_REGIME, nullable = true, maxLength = REGIME_LENGTH, trim = true)
        val isrRegime = fields.patchString(CompanyService.ISR_REGIME, nullable = true, maxLength = REGIME_LENGTH, trim = true)
        // E7: a value outside its list (a null on a regime already set is the service's, which reads the row).
        val regimeErrors =
            listOfNotNull(
                notAllowed(CompanyService.VAT_REGIME, vatRegime, CompanyService.VAT_REGIMES),
                notAllowed(CompanyService.ISR_REGIME, isrRegime, CompanyService.ISR_REGIMES),
            )
        // E3: the NIT's own shape, which JsonBody cannot see (BR-SUP-007).
        val nit = nitText?.value?.let { OrgNit.parse(it) }
        val nitError = nitText?.value != null && nit == null
        try {
            fields.validate() // E2
        } catch (refused: ApiException) {
            throw withNitError(refused.fieldErrors + regimeErrors, nitError)
        }
        if (nitError || regimeErrors.isNotEmpty()) throw withNitError(regimeErrors, nitError)
        val saved =
            company.update(
                expectedVersion,
                ProfilePatch(legalName?.value, tradeName, nit, fiscalAddress?.value, dteEmail, vatRegime, isrRegime),
                session,
                withBranches(session),
            )
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    @RequiresPermission(OrgPermissions.COMPANY_UPDATE)
    @PostMapping("/establishments")
    @Operation(
        operationId = "createEstablishment",
        summary = "UC-ORG-003: Add an FEL establishment",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new establishment",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = EstablishmentResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = EstablishmentCreateRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, CODE, CompanyService.NAME, CompanyService.ADDRESS, CompanyService.DEPARTMENT)
        val code = fields.integer(CODE, MIN_CODE, MAX_CODE)
        val name =
            fields.string(
                CompanyService.NAME,
                required = true,
                maxLength = ESTABLISHMENT_NAME_LENGTH,
                trim = true,
                singleLine = true,
            )
        val address = fields.string(CompanyService.ADDRESS, required = true, maxLength = ADDRESS_LENGTH, trim = true, singleLine = true)
        val department = fields.string(CompanyService.DEPARTMENT, required = false, maxLength = DEPARTMENT_LENGTH, pattern = DEPARTMENT)
        val departmentError = department != null && department !in DEPARTMENTS
        try {
            fields.validate() // E2
        } catch (refused: ApiException) {
            throw withDepartmentError(refused.fieldErrors, departmentError)
        }
        if (departmentError) throw withDepartmentError(emptyList(), true)
        return idempotency
            .run(key, "POST", "/api/v1/company/establishments", body, session.userId) {
                val created =
                    company.createEstablishment(
                        EstablishmentCommand(checkNotNull(code).toInt(), checkNotNull(name), checkNotNull(address), department),
                        session,
                        withBranches(session),
                    )
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/company/establishments/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(OrgPermissions.COMPANY_UPDATE)
    @PatchMapping("/establishments/{id}")
    @Operation(operationId = "updateEstablishment", summary = "UC-ORG-004: Change an establishment")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = EstablishmentPatchRequest::class))])
    fun updateEstablishment(
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<EstablishmentResponse> {
        val expectedVersion = IfMatch.parse(ifMatch) // E5
        // E2: the code is not among the fields, so it is UNKNOWN_FIELD.
        val fields = JsonBody.of(body, CompanyService.NAME, CompanyService.ADDRESS, CompanyService.DEPARTMENT, CompanyService.ACTIVE)
        val name =
            fields.patchString(CompanyService.NAME, nullable = false, maxLength = ESTABLISHMENT_NAME_LENGTH, trim = true, singleLine = true)
        val address =
            fields.patchString(
                CompanyService.ADDRESS,
                nullable = false,
                maxLength = ADDRESS_LENGTH,
                trim = true,
                singleLine = true,
            )
        val department = fields.patchString(CompanyService.DEPARTMENT, nullable = true, maxLength = DEPARTMENT_LENGTH, pattern = DEPARTMENT)
        val active = fields.patchBoolean(CompanyService.ACTIVE)
        val departmentError = department?.value != null && department.value !in DEPARTMENTS
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw withDepartmentError(refused.fieldErrors, departmentError)
        }
        if (departmentError) throw withDepartmentError(emptyList(), true)
        val updated =
            company.updateEstablishment(
                id,
                expectedVersion,
                EstablishmentPatch(name?.value, address?.value, department, active),
                session,
                withBranches(session),
            )
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(updated.version)).body(updated)
    }

    /** UC-ORG-001: an establishment's branches are dimension values, shown only to who may read them. */
    private fun withBranches(session: CurrentSession) = DIMENSION_READ in session.permissions

    private fun notAllowed(
        field: String,
        sent: Patched<String>?,
        allowed: List<String>,
    ): FieldError? =
        sent?.value?.takeIf { it !in allowed }?.let { FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to allowed)) }

    private fun withNitError(
        errors: List<FieldError>,
        nitError: Boolean,
    ) = ApiException(
        GenericErrorCode.VALIDATION_FAILED,
        fieldErrors = errors + listOfNotNull(FieldError(CompanyService.NIT, FieldErrorCode.INVALID_FORMAT).takeIf { nitError }),
    )

    private fun withDepartmentError(
        errors: List<FieldError>,
        departmentError: Boolean,
    ) = ApiException(
        GenericErrorCode.VALIDATION_FAILED,
        fieldErrors =
            errors + listOfNotNull(FieldError(CompanyService.DEPARTMENT, FieldErrorCode.INVALID_FORMAT).takeIf { departmentError }),
    )

    private companion object {
        const val CODE = "code"
        const val DIMENSION_READ = "dimension.read"
        const val NAME_LENGTH = 200
        const val ESTABLISHMENT_NAME_LENGTH = 120
        const val ADDRESS_LENGTH = 300
        const val EMAIL_LENGTH = 254

        /** Longer than any NIT with its punctuation, so a long one is INVALID_FORMAT from its own check. */
        const val NIT_TEXT_LENGTH = 30
        const val DEPARTMENT_LENGTH = 3
        const val MIN_CODE = 1L
        const val MAX_CODE = 999L

        /** Longer than any regime, so a wrong value is `NOT_ALLOWED_VALUE` from its list, not `TOO_LONG`. */
        const val REGIME_LENGTH = 60
        val DEPARTMENT = Regex("[A-Z]{3}")
        val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    }
}
