package com.bbacore.payroll.prl

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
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

/** UC-PRL-095, UC-PRL-086, UC-PRL-087 (T-PRL-RUN RUN-3; BR-PRL-057): the month's entries of a fixed-salary file's hours, bonus and productivity. */
@RestController
@RequestMapping("/api/v1/payroll")
@Tag(name = "PRL")
internal class MonthlyEntryController(
    private val entries: MonthlyEntryService,
) {
    // ---- UC-PRL-095 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PREPARE)
    @PutMapping("/periods/{id}/monthly-entries/{employeeId}")
    @Operation(operationId = "saveMonthlyEntry", summary = "UC-PRL-095: Save an employee's monthly entry of a period")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = MonthlyEntryRequest::class))])
    fun save(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The labour file's id", schema = Schema(type = "string", format = "uuid")) @PathVariable employeeId:
            String,
        @Parameter(description = "The entry's version when it exists", required = false)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MonthlyEntryRow> {
        val periodId = uuid(id)
        val fileId = uuid(employeeId)
        val version = if (ifMatch.isNullOrBlank()) null else IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, OVERTIME_HOURS, EXTRA_BONUS, PRODUCTIVITY, SUPPORT, AGREEMENT, INDICATOR)
        val hours = fields.integer(OVERTIME_HOURS, 0, MAX_HOURS)
        val bonus = fields.integer(EXTRA_BONUS, 0, MAX_CENTS)
        val productivity = fields.integer(PRODUCTIVITY, 0, MAX_CENTS)
        val support = text(fields, SUPPORT)
        val agreement = text(fields, AGREEMENT)
        val indicator = text(fields, INDICATOR)
        val extra = mutableListOf<FieldError>()
        if (hours != null && hours % HOUR_STEP != 0L) {
            extra += FieldError(OVERTIME_HOURS, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "hours with two decimals"))
        }
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val (row, created) =
            entries.save(
                periodId,
                fileId,
                version,
                MonthlyEntryRequest(checkNotNull(hours), checkNotNull(bonus), checkNotNull(productivity), support, agreement, indicator),
                session,
            )
        val answer = ResponseEntity.status(if (created) HttpStatus.CREATED else HttpStatus.OK)
        return answer.header(HttpHeaders.ETAG, IfMatch.etag(checkNotNull(row.entry).version)).body(row)
    }

    // ---- UC-PRL-086 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/periods/{id}/monthly-entries")
    @Operation(operationId = "listMonthlyEntries", summary = "UC-PRL-086: List a period's monthly entries with the values they replace")
    fun list(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): MonthlyEntriesResponse = entries.list(uuid(id))

    // ---- UC-PRL-087 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PREPARE)
    @PostMapping("/monthly-entries/{id}/discard")
    @Operation(operationId = "discardMonthlyEntry", summary = "UC-PRL-087: Discard a draft monthly entry")
    fun discard(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The entry's version", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MonthlyEntryRow> {
        val row = entries.discard(uuid(id), IfMatch.parse(ifMatch), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(checkNotNull(row.entry).version)).body(row)
    }

    private fun text(
        fields: JsonBody,
        field: String,
    ): String? = fields.string(field, required = false, maxLength = MAX_TEXT, trim = true, singleLine = true, minLength = MIN_TEXT)

    /** A path id that is not a UUID names nothing of the company. */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val OVERTIME_HOURS = "overtimeHours"
        const val EXTRA_BONUS = "extraBonus"
        const val PRODUCTIVITY = "productivity"
        const val SUPPORT = "support"
        const val AGREEMENT = "agreement"
        const val INDICATOR = "indicator"
        const val MAX_HOURS = 100_000L
        const val HOUR_STEP = 10L
        const val MAX_CENTS = 100_000_000L
        const val MIN_TEXT = 3
        const val MAX_TEXT = 160
    }
}
