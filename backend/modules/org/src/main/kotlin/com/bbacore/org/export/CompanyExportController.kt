package com.bbacore.org.export

import com.bbacore.kernel.SortKey
import com.bbacore.org.org.OrgPermissions
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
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
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID

/** UC-ORG-005..007: the company's data export (ADR-0026). */
@RestController
@RequestMapping("/api/v1/company/exports")
@Tag(name = "ORG")
internal class CompanyExportController(
    private val exports: CompanyExportService,
    private val idempotency: Idempotency,
) {
    // UC-ORG-006: offset paging, sortable by `createdAt`, newest first.
    private val listSpec = ListSpec(sortable = setOf("createdAt"), defaultSort = listOf(SortKey("createdAt", descending = true)))

    @RequiresPermission(OrgPermissions.COMPANY_EXPORT)
    @PostMapping
    @Operation(
        operationId = "requestCompanyExport",
        summary = "UC-ORG-005: Ask for the company's data as a ZIP of CSV files",
        responses = [
            ApiResponse(
                responseCode = "202",
                description = "The export, queued; follow its job with UC-ORG-008",
                headers = [Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = CompanyExportResponse::class))],
            ),
        ],
    )
    fun request(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> =
        idempotency
            .run(key, "POST", "/api/v1/company/exports", null, session.userId) {
                val export = exports.request(session)
                Created(202, mapOf(HttpHeaders.LOCATION to "/api/v1/jobs/${export.jobId}"), export)
            }.toResponseEntity()

    @RequiresPermission(OrgPermissions.COMPANY_EXPORT)
    @GetMapping
    @Operation(operationId = "listCompanyExports", summary = "UC-ORG-006: List the company's exports")
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`createdAt`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<CompanyExportResponse> = exports.list(listSpec.parse(request.parameterMap))

    @RequiresPermission(OrgPermissions.COMPANY_EXPORT)
    @PostMapping("/{id}/download")
    @Operation(operationId = "downloadCompanyExport", summary = "UC-ORG-007: Get a link to a ready export's file")
    fun download(
        @PathVariable id: UUID,
        @Parameter(hidden = true) session: CurrentSession,
    ): CompanyExportDownload = exports.download(id, session)
}
