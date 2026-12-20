package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-PRL-109 to 111 (V338 HR-2 stage 1): a fortnight's "Control de personal": seen, declared kind by kind and confirmed (BR-PRL-075,
 * BR-PRL-076). The fingerprint a client saw (`seen`) is the concurrency token; no `If-Match` and no `Idempotency-Key`, a repeat of a
 * declaration or a confirmation that already holds changes nothing.
 */
@RestController
@RequestMapping(PersonnelControlController.PATH)
@Tag(name = "PRL")
internal class PersonnelControlController(
    private val control: PersonnelControlService,
) {
    @RequiresPermission(PrlPermissions.READ)
    @GetMapping
    @Operation(
        operationId = "getPersonnelControl",
        summary = "UC-PRL-109: See a fortnight's control: declarations, movements, roster, pending items and fingerprints",
    )
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(
            name = "frequency",
            `in` = ParameterIn.QUERY,
            required = true,
            schema = Schema(implementation = PayFrequency::class),
        ) @RequestParam(name = "frequency", required = false) frequency: String?,
    ): PersonnelControlResponse {
        val parsed =
            PayFrequency.entries.firstOrNull { it.name == frequency }
                ?: throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to PersonnelControlService.FREQUENCY))
        return control.get(uuid(id), parsed)
    }

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PutMapping("/declarations/{kind}")
    @Operation(
        operationId = "declarePersonnelControl",
        summary = "UC-PRL-110: Declare \"Sí\" or \"No\" for a kind of movement, on the fingerprint seen",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DeclarationRequest::class))])
    fun declare(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(implementation = MovementKind::class)) @PathVariable kind: String,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): PersonnelControlResponse {
        val parsed = MovementKind.entries.firstOrNull { it.name == kind } ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        return control.declare(uuid(id), parsed, body, session)
    }

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/confirm")
    @Operation(
        operationId = "confirmPersonnelControl",
        summary = "UC-PRL-111: Confirm the roster and start recording the run (\"Confirmar personal e iniciar grabación\")",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ConfirmRequest::class))])
    fun confirm(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): PersonnelControlResponse = control.confirm(uuid(id), body, session)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val PATH = "/api/v1/payroll/periods/{id}/personnel-control"
    }
}
