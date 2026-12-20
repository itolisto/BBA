package com.bbacore.association.aso

import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.xlsx.XlsxWriter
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
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-ASO-030, UC-ASO-031 and UC-ASO-032: the loan simulator, its XLSX export and the loan products. Nothing here writes. */
@RestController
@RequestMapping("/api/v1/association")
@Tag(name = "ASO")
internal class AssociationLoanController(
    private val simulations: AssociationLoanSimulationService,
    private val products: AssociationLoanProductsService,
    private val exports: AssociationLoanExportService,
) {
    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @PostMapping("/loan-simulations")
    @Operation(
        operationId = "simulateAssociationLoan",
        summary = "UC-ASO-030: Simulate a loan (the plan; nothing is stored)",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = LoanSimulationRequest::class))])
    fun simulate(
        @RequestBody(required = false) body: JsonNode?,
    ): LoanSimulationResponse = simulations.simulate(LoanBodies.simulation(body))

    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @PostMapping("/loan-simulations/export")
    @Operation(
        operationId = "exportAssociationLoanSimulation",
        summary = "UC-ASO-031: Export a simulated plan as XLSX (no PDF on the server; nothing is stored)",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The plan as a workbook, sheet SIMULACION",
                content = [Content(mediaType = XlsxWriter.MEDIA_TYPE, schema = Schema(type = "string", format = "binary"))],
            ),
        ],
    )
    @Parameter(
        name = FORMAT,
        `in` = ParameterIn.QUERY,
        required = true,
        schema = Schema(type = "string", allowableValues = ["xlsx"]),
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = LoanSimulationRequest::class))])
    fun export(
        request: HttpServletRequest,
        @RequestBody(required = false) body: JsonNode?,
    ): ResponseEntity<ByteArray> {
        val parameters = request.parameterMap
        parameters.keys
            .filter { it != FORMAT }
            .minOrNull()
            ?.let { throw AsoHttp.invalid(it) }
        if (parameters[FORMAT]?.singleOrNull() != XLSX) throw AsoHttp.invalid(FORMAT)
        val file = exports.export(LoanBodies.simulation(body))
        return ResponseEntity
            .ok()
            .contentType(MediaType.parseMediaType(XlsxWriter.MEDIA_TYPE))
            .header(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition
                    .attachment()
                    .filename(file.name)
                    .build()
                    .toString(),
            ).body(file.bytes)
    }

    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @GetMapping("/loan-products")
    @Operation(operationId = "listAssociationLoanProducts", summary = "UC-ASO-032: The loan products, with their terms, seasons and bases")
    fun products(): LoanProductsResponse = products.products()

    private companion object {
        const val FORMAT = "format"
        const val XLSX = "xlsx"
    }
}
