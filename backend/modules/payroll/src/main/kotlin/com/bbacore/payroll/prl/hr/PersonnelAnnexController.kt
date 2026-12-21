package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * UC-PRL-126 (V338 HR-4 stage 1; BR-PRL-081): the personnel annex of a run as it was frozen at its latest submission, to read and print.
 * The stored row, never a rebuild; `ETag` is the submission number.
 */
@RestController
@RequestMapping(PersonnelAnnexController.PATH)
@Tag(name = "PRL")
internal class PersonnelAnnexController(
    private val annexes: PersonnelAnnexService,
) {
    @RequiresPermission(PrlPermissions.READ)
    @GetMapping
    @Operation(
        operationId = "getRunPersonnelAnnex",
        summary = "UC-PRL-126: A run's personnel annex as frozen at its latest submission, to read and print",
    )
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<PersonnelAnnexResponse> {
        val runId = JsonBody.parseUuid(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val response = annexes.get(runId)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(response.submission.toLong())).body(response)
    }

    companion object {
        const val PATH = "/api/v1/payroll/runs/{id}/personnel-annex"
    }
}
