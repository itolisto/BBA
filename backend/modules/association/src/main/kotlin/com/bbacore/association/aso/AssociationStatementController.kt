package com.bbacore.association.aso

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
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * UC-ASO-083 and UC-ASO-084 (BR-ASO-030, BR-ASO-034): a member's statement as at a date, as data, and its self-contained HTML copy. The
 * server renders no PDF (ADR-0024): the browser prints the screen, so there is no `format` parameter and sending one is refused.
 */
@RestController
@RequestMapping("/api/v1/association/members")
@Tag(name = "ASO")
internal class AssociationStatementController(
    private val statements: AssociationStatementService,
    private val clock: Clock,
) {
    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @GetMapping("/{id}/statement")
    @Operation(
        operationId = "getAssociationMemberStatement",
        summary = "UC-ASO-083: A member's statement as at a date: savings, loans, payments, next instalments and arrears",
    )
    @Parameter(name = DATE, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    fun statement(
        request: HttpServletRequest,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): StatementResponse = statements.statement(AsoHttp.uuid(id), date(request))

    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @GetMapping("/{id}/statement/copy")
    @Operation(
        operationId = "getAssociationMemberStatementCopy",
        summary = "UC-ASO-084: The statement as one self-contained HTML file (a read-only copy made by staff; audited)",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The copy, `text/html`, as an attachment",
                content = [Content(mediaType = MediaType.TEXT_HTML_VALUE, schema = Schema(type = "string"))],
            ),
        ],
    )
    @Parameter(name = DATE, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    fun copy(
        request: HttpServletRequest,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val file = statements.copy(AsoHttp.uuid(id), date(request), session)
        return ResponseEntity
            .ok()
            .contentType(MediaType("text", "html", Charsets.UTF_8))
            .header(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition
                    .attachment()
                    .filename(file.name)
                    .build()
                    .toString(),
            ).header("X-Content-Type-Options", "nosniff")
            .body(file.html.toByteArray(Charsets.UTF_8))
    }

    /** `date`: absent is today; otherwise `YYYY-MM-DD`, from 2000-01-01 to today. Any other parameter (`format` included) is refused. */
    private fun date(request: HttpServletRequest): LocalDate? {
        val parameters = request.parameterMap
        parameters.keys
            .sorted()
            .firstOrNull { it != DATE }
            ?.let { throw AsoHttp.invalid(it) }
        val values = parameters[DATE] ?: return null
        val text = values.singleOrNull() ?: throw AsoHttp.invalid(DATE)
        val date =
            try {
                LocalDate.parse(text)
            } catch (_: DateTimeParseException) {
                throw AsoHttp.invalid(DATE)
            }
        if (date.isBefore(EARLIEST) || date.isAfter(clock.today())) throw AsoHttp.invalid(DATE)
        return date
    }

    private companion object {
        const val DATE = "date"
        val EARLIEST: LocalDate = LocalDate.of(2000, 1, 1)
    }
}
