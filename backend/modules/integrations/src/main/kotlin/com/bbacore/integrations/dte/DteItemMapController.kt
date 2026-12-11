package com.bbacore.integrations.dte

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.Locale
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-INT-012..014: a supplier's item equivalences (slice 17-rest stage 4, BR-INT-010). The key is computed by the server from the
 * line's description and unit (`DteItemKeys`); the item is checked through `purchasing.api.PurchasableProducts`.
 */
@RestController
@RequestMapping("/api/v1/dte-item-map")
@Tag(name = "INT")
internal class DteItemMapController(
    private val service: DteItemMapService,
) {
    // UC-INT-013: offset paging, default -updatedAt (then the id).
    private val spec =
        ListSpec(
            sortable = setOf(DteItemMapService.UPDATED_AT, DteItemMapService.ISSUER_NIT),
            defaultSort = listOf(SortKey(DteItemMapService.UPDATED_AT, descending = true)),
            filters = setOf(NIT, PRODUCT_ID, Q),
        )

    @RequiresPermission(IntPermissions.DTE_IMPORT_READ)
    @GetMapping
    @Operation(operationId = "listDteItemMap", summary = "UC-INT-013: List the equivalences")
    @Parameter(name = NIT, `in` = ParameterIn.QUERY, description = "The issuer's NIT, normalised, exact", schema = Schema(type = "string"))
    @Parameter(name = PRODUCT_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "The description, contains, ignoring case, accents and punctuation",
        schema = Schema(type = "string", maxLength = 100),
    )
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`updatedAt`, `issuerNit`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<DteItemMapResponse> {
        requireProductRead(session)
        val list = spec.parse(request.parameterMap)
        val nit = single(list, NIT)?.let { DteController.normaliseNit(it) ?: throw invalid(NIT) }
        val product = single(list, PRODUCT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(PRODUCT_ID) }
        val q =
            single(list, Q)?.let {
                if (it.isBlank() || it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                DteItemKeys.key(it).ifEmpty { throw invalid(Q) }
            }
        return service.list(list, DteItemMapFilter(nit, product, q), session)
    }

    @RequiresPermission(IntPermissions.DTE_IMPORT_CREATE)
    @PutMapping
    @Operation(operationId = "saveDteItemMap", summary = "UC-INT-012: Save a line's equivalence (create or replace)")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DteItemMapRequest::class))])
    fun save(
        @Parameter(description = "The key's equivalence's version, quoted; `\"0\"` for a key with none", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<DteItemMapResponse> {
        requireProductRead(session)
        val values = read(body)
        val version = IfMatch.parse(ifMatch)
        val saved = service.save(values, version, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    @RequiresPermission(IntPermissions.DTE_IMPORT_CREATE)
    @DeleteMapping("/{id}")
    @Operation(
        operationId = "removeDteItemMap",
        summary = "UC-INT-014: Remove an equivalence",
        responses = [ApiResponse(responseCode = "204", description = "Removed")],
    )
    fun remove(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The equivalence's version, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<Void> {
        val mapId = JsonBody.parseUuid(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        service.remove(mapId, IfMatch.parse(ifMatch), session)
        return ResponseEntity.noContent().build()
    }

    /** UC-INT-012 E2: every field checked, the NIT normalised and the keys computed; every error in one answer. */
    private fun read(body: JsonNode?): DteItemMapValues {
        val fields = JsonBody.of(body, ISSUER_NIT, DESCRIPTION, UNIT, KIND, PRODUCT_ID, FACTOR)
        val extra = mutableListOf<FieldError>()
        val nit =
            fields.string(ISSUER_NIT, required = true, maxLength = NIT_TEXT_LENGTH, trim = true)?.let {
                DteController.normaliseNit(it) ?: null.also { extra += FieldError(ISSUER_NIT, FieldErrorCode.INVALID_FORMAT) }
            }
        val descriptionKey =
            fields.string(DESCRIPTION, required = true, maxLength = DESCRIPTION_LENGTH)?.let {
                val key = DteItemKeys.key(it)
                when {
                    key.isEmpty() -> null.also { extra += FieldError(DESCRIPTION, FieldErrorCode.REQUIRED) }
                    key.length > DteItemKeys.DESCRIPTION_KEY_LENGTH ->
                        null.also {
                            extra += FieldError(DESCRIPTION, FieldErrorCode.TOO_LONG, mapOf("max" to DteItemKeys.DESCRIPTION_KEY_LENGTH))
                        }
                    else -> key
                }
            }
        // The unit may be "" (a line with none): present and a string, at most 40 characters as the DTE gives it and as its key.
        val unitKey =
            when {
                !fields.has(UNIT) || body?.get(UNIT)?.isNull == true -> null.also { extra += FieldError(UNIT, FieldErrorCode.REQUIRED) }
                else ->
                    DteItemKeys.key(fields.string(UNIT, required = false, maxLength = UNIT_LENGTH, singleLine = true) ?: "").takeIf {
                        it.length <= DteItemKeys.UNIT_KEY_LENGTH
                    } ?: null.also { extra += FieldError(UNIT, FieldErrorCode.TOO_LONG, mapOf("max" to DteItemKeys.UNIT_KEY_LENGTH)) }
            }
        val kind =
            fields.string(KIND, required = true, maxLength = KIND_LENGTH, trim = true)?.uppercase(Locale.ROOT)?.let {
                it.takeIf { k -> k == DteItemKeys.GOOD }
                    ?: null.also {
                        extra +=
                            FieldError(
                                KIND,
                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                mapOf("allowed" to listOf(DteItemKeys.GOOD)),
                            )
                    }
            }
        val product = fields.uuid(PRODUCT_ID)
        val factor = fields.integer(FACTOR, MIN_FACTOR, MAX_FACTOR)
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        checkNotNull(kind)
        return DteItemMapValues(
            issuerNit = checkNotNull(nit),
            descriptionKey = checkNotNull(descriptionKey),
            unitKey = checkNotNull(unitKey),
            productId = checkNotNull(product),
            factor = checkNotNull(factor),
        )
    }

    private fun requireProductRead(session: CurrentSession) {
        if (IntPermissions.PRODUCT_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to IntPermissions.PRODUCT_READ))
        }
    }

    private fun single(
        list: ListRequest,
        name: String,
    ): String? =
        list.filter(name).let {
            if (it.size > 1) throw invalid(name)
            it.firstOrNull()
        }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        const val NIT = "nit"
        const val PRODUCT_ID = "productId"
        const val Q = "q"
        const val ISSUER_NIT = "issuerNit"
        const val DESCRIPTION = "description"
        const val UNIT = "unit"
        const val KIND = "kind"
        const val FACTOR = "factor"
        const val MAX_Q = 100
        const val NIT_TEXT_LENGTH = 20
        const val DESCRIPTION_LENGTH = 500
        const val UNIT_LENGTH = 40
        const val KIND_LENGTH = 10
        const val MIN_FACTOR = 1L
        const val MAX_FACTOR = 100_000L
    }
}
