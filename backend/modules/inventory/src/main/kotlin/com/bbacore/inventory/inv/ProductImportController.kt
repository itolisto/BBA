package com.bbacore.inventory.inv

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-INV-035 and UC-INV-036: the item import, a chunk checked and a chunk imported (slice 12g, BR-INV-033). */
@RestController
@RequestMapping("/api/v1/product-imports")
@Tag(name = "INV")
internal class ProductImportController(
    private val imports: ProductImportService,
    private val idempotency: Idempotency,
) {
    @RequiresPermission(InvPermissions.PRODUCT_IMPORT)
    @PostMapping("/check")
    @Operation(operationId = "checkProductImport", summary = "UC-INV-035: Check a chunk of the item import")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ProductImportRequest::class))])
    fun check(
        @RequestBody(required = false) body: JsonNode?,
    ): ProductImportCheckResponse = imports.check(parse(body))

    @RequiresPermission(InvPermissions.PRODUCT_IMPORT)
    @PostMapping
    @Operation(
        operationId = "importProducts",
        summary = "UC-INV-036: Import a chunk of the item master",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "What the chunk created and skipped",
                content = [Content(schema = Schema(implementation = ProductImportResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ProductImportRequest::class))])
    fun import(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val rows = parse(body)
        return idempotency
            .run(key, "POST", "/api/v1/product-imports", body, session.userId) {
                Created(OK, emptyMap(), imports.import(rows, session))
            }.toResponseEntity()
    }

    /** UC-INV-036 E2 (and UC-INV-035 E2): every fault of the body in one answer. */
    private fun parse(body: JsonNode?): List<ImportRow> {
        val fields = JsonBody.of(body, ROWS)
        val extra = mutableListOf<FieldError>()
        // 1 to 499 rows: an empty list and one of more than 499 are both OUT_OF_RANGE on `rows`, as an opening load's lines.
        val raw = body?.get(ROWS)
        val items =
            if (raw != null && raw.isArray && raw.size() > MAX_ROWS) {
                extra += rowsOutOfRange()
                null
            } else {
                fields.objects(ROWS, MAX_ROWS, *ROW_FIELDS)?.also { if (it.isEmpty()) extra += rowsOutOfRange() }
            }
        val codes = mutableSetOf<String>()
        val barcodes = mutableSetOf<String>()
        val parsed =
            items?.mapIndexed { index, item ->
                val code = item.string(CODE, required = true, maxLength = 30, trim = true, singleLine = true, pattern = CODE_FORMAT)
                val barcode =
                    item.string(
                        BARCODE,
                        required = false,
                        maxLength = 50,
                        trim = true,
                        singleLine = true,
                        pattern = BARCODE_FORMAT,
                    )
                val name = item.string(NAME, required = true, maxLength = 200, trim = true, singleLine = true)
                val unit = item.string(UNIT, required = true, maxLength = 20, trim = true, singleLine = true)
                val note = item.string(REVIEW_NOTE, required = false, maxLength = 500, trim = true, singleLine = true)
                val classCode = item.string(CLASS_CODE, required = true, maxLength = 6, trim = true, pattern = NODE_FORMAT)
                val familyCode = item.string(FAMILY_CODE, required = true, maxLength = 6, trim = true, pattern = NODE_FORMAT)
                val familyName = item.string(FAMILY_NAME, required = true, maxLength = 100, trim = true, singleLine = true)
                val subfamilyCode = item.string(SUBFAMILY_CODE, required = true, maxLength = 6, trim = true, pattern = NODE_FORMAT)
                val subfamilyName = item.string(SUBFAMILY_NAME, required = true, maxLength = 100, trim = true, singleLine = true)
                // BR-INV-033: a code or a barcode appears once in a chunk; the second occurrence is named.
                if (code != null && !codes.add(code)) extra += FieldError("$ROWS[$index].$CODE", FieldErrorCode.NOT_UNIQUE)
                if (barcode != null && !barcodes.add(barcode)) extra += FieldError("$ROWS[$index].$BARCODE", FieldErrorCode.NOT_UNIQUE)
                if (code == null ||
                    name == null ||
                    unit == null ||
                    classCode == null ||
                    familyCode == null ||
                    familyName == null ||
                    subfamilyCode == null ||
                    subfamilyName == null
                ) {
                    null
                } else {
                    ImportRow(code, barcode, name, unit, note, classCode, familyCode, familyName, subfamilyCode, subfamilyName)
                }
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return checkNotNull(parsed).map { checkNotNull(it) }
    }

    private fun rowsOutOfRange() = FieldError(ROWS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_ROWS))

    private companion object {
        const val OK = 200
        const val ROWS = "rows"
        const val CODE = "code"
        const val BARCODE = "barcode"
        const val NAME = "name"
        const val UNIT = "unit"
        const val REVIEW_NOTE = "reviewNote"
        const val CLASS_CODE = "classCode"
        const val FAMILY_CODE = "familyCode"
        const val FAMILY_NAME = "familyName"
        const val SUBFAMILY_CODE = "subfamilyCode"
        const val SUBFAMILY_NAME = "subfamilyName"
        const val MAX_ROWS = 499
        val ROW_FIELDS =
            arrayOf(CODE, BARCODE, NAME, UNIT, REVIEW_NOTE, CLASS_CODE, FAMILY_CODE, FAMILY_NAME, SUBFAMILY_CODE, SUBFAMILY_NAME)
        val CODE_FORMAT = Regex("^[A-Z0-9][A-Z0-9._-]*$")
        val BARCODE_FORMAT = Regex("^[0-9A-Za-z-]+$")
        val NODE_FORMAT = Regex("^[A-Z0-9]{1,6}$")
    }
}
