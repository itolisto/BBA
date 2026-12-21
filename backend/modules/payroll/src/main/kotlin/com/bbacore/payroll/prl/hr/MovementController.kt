package com.bbacore.payroll.prl.hr

import com.bbacore.kernel.SortKey
import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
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

/**
 * UC-PRL-100 to 108 (V338 HR-1): the Alta, the Baja and the IGSS suspension recorded in the open fortnight, corrected, withdrawn,
 * listed and seen, and the suspension's proof uploaded and downloaded (BR-PRL-071 to BR-PRL-074, BR-PRL-078).
 */
@RestController
@RequestMapping(MovementController.PATH)
@Tag(name = "PRL")
internal class MovementController(
    private val hires: HireService,
    private val suspensions: SuspensionService,
    private val movements: MovementService,
    private val proofs: SuspensionProofCopier,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("createdAt", "number", "effectiveFrom"),
            defaultSort = listOf(SortKey("createdAt", descending = true)),
            filters = setOf(PERIOD_ID, FREQUENCY, KIND, STATUS, EMPLOYEE_ID),
        )

    // ---- UC-PRL-100 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/hires")
    @Operation(
        operationId = "recordHire",
        summary = "UC-PRL-100: Record an Alta in the open fortnight (or save its draft)",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The movement, REGISTRADA with its file ALTA_REGISTRADA, or BORRADOR",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = MovementResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = HireRequest::class))])
    fun hire(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> =
        idempotency
            .run(key, "POST", "$PATH/hires", body, session.userId) {
                val row = hires.record(body, session)
                val created = movements.answer(row, session)
                Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(created.version)), created)
            }.toResponseEntity()

    // ---- UC-PRL-101 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/terminations")
    @Operation(
        operationId = "recordTermination",
        summary = "UC-PRL-101: Record a Baja in the open fortnight (or save its draft)",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The movement, REGISTRADA, or BORRADOR",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = MovementResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = TerminationMovementRequest::class))])
    fun termination(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> =
        idempotency
            .run(key, "POST", "$PATH/terminations", body, session.userId) {
                val row = movements.recordBaja(body, session)
                val created = movements.answer(row, session)
                Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(created.version)), created)
            }.toResponseEntity()

    // ---- UC-PRL-102 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/suspension-proofs/uploads")
    @Operation(
        operationId = "askSuspensionProofUpload",
        summary = "UC-PRL-102: Ask to upload an IGSS suspension's proof",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The upload id and a presigned PUT",
                content = [Content(schema = Schema(implementation = SuspensionProofUploadResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SuspensionProofUploadRequest::class))])
    fun askProofUpload(
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SuspensionProofUploadResponse> {
        val fields = JsonBody.of(body, FILE)
        val file =
            fields.nested(FILE, CONTENT_TYPE, SIZE)?.let { nested ->
                val type = nested.string(CONTENT_TYPE, required = true, maxLength = 100, singleLine = true)
                val size = nested.integer(SIZE, min = 1, max = Long.MAX_VALUE)
                if (type != null && size != null) SuspensionProofFile(type, size) else null
            }
        fields.validate()
        return ResponseEntity.status(HttpStatus.CREATED).body(suspensions.askUpload(checkNotNull(file), session))
    }

    // ---- UC-PRL-103 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/suspensions")
    @Operation(
        operationId = "recordSuspension",
        summary = "UC-PRL-103: Record an IGSS suspension with its proof in the open fortnight (or save its draft)",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The movement, REGISTRADA with its proof attached, or BORRADOR",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = MovementResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SuspensionMovementRequest::class))])
    fun suspension(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        // The proof's server-owned copy is made before the movement's transaction and outside any (BR-PRL-073): a replay of a recorded
        // request finds its upload spent, which the copy step leaves to the transaction to answer, so the replay never reaches it.
        val proof = proofs.forRecord(body, session)
        try {
            return idempotency
                .run(key, "POST", "$PATH/suspensions", body, session.userId) {
                    val row = suspensions.record(body, session, proof)
                    val created = movements.answer(row, session)
                    Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(created.version)), created)
                }.toResponseEntity()
        } finally {
            proofs.finish(proof)
        }
    }

    // ---- UC-PRL-104 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PutMapping("/{id}")
    @Operation(
        operationId = "updateMovement",
        summary = "UC-PRL-104: Save, complete or correct a draft or registered movement",
    )
    @OpenApiBody(
        required = true,
        content = [
            Content(
                schema = Schema(oneOf = [HireRequest::class, TerminationMovementRequest::class, SuspensionMovementRequest::class]),
            ),
        ],
    )
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MovementResponse> {
        val movementId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val proof = proofs.forUpdate(movementId, body, session)
        try {
            return answer(movements.update(movementId, version, body, session, proof))
        } finally {
            proofs.finish(proof)
        }
    }

    // ---- UC-PRL-105 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/{id}/withdraw")
    @Operation(operationId = "withdrawMovement", summary = "UC-PRL-105: Withdraw a registered movement, or discard a draft")
    @OpenApiBody(required = false, content = [Content(schema = Schema(implementation = MovementWithdrawRequest::class))])
    fun withdraw(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MovementResponse> {
        val movementId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(movements.withdraw(movementId, version, body, session))
    }

    // ---- UC-PRL-106 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping
    @Operation(operationId = "listMovements", summary = "UC-PRL-106: List personnel movements")
    @Parameter(name = PERIOD_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = FREQUENCY, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = PayFrequency::class)))
    @Parameter(name = KIND, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = MovementKind::class)))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = MovementStatus::class)))
    @Parameter(name = EMPLOYEE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`createdAt`, `number` or `effectiveFrom`, `-` for descending; default `-createdAt`",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): MovementListResponse {
        val parsed = listSpec.parse(request.parameterMap)
        val frequencies = parsed.filter(FREQUENCY)
        val kinds = parsed.filter(KIND)
        val statuses = parsed.filter(STATUS)
        allowed(frequencies, PayFrequency.entries.map { it.name }, FREQUENCY)
        allowed(kinds, MovementKind.entries.map { it.name }, KIND)
        allowed(statuses, MovementStatus.entries.map { it.name }, STATUS)
        return movements.list(
            parsed,
            MovementFilter(
                single(parsed.filter(PERIOD_ID), PERIOD_ID),
                single(parsed.filter(EMPLOYEE_ID), EMPLOYEE_ID),
                frequencies,
                kinds,
                statuses,
            ),
        )
    }

    // ---- UC-PRL-107 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getMovement", summary = "UC-PRL-107: See a personnel movement, its values and revisions")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MovementResponse> {
        val response = movements.get(uuid(id), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(response.version)).body(response)
    }

    // ---- UC-PRL-108 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/{id}/proof")
    @Operation(
        operationId = "getSuspensionProof",
        summary = "UC-PRL-108: Download an IGSS suspension's proof (a short-lived link)",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "A presigned GET and the proof's name, type and size",
                content = [Content(schema = Schema(implementation = MovementProofDownload::class))],
            ),
        ],
    )
    fun proof(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): MovementProofDownload = suspensions.proof(uuid(id))

    // ---- reading ------------------------------------------------------------------------------------------------------------

    private fun answer(response: MovementResponse): ResponseEntity<MovementResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(response.version)).body(response)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun single(
        values: List<String>,
        param: String,
    ): UUID? {
        if (values.size > 1) throw invalid(param)
        return values.singleOrNull()?.let { JsonBody.parseUuid(it) ?: throw invalid(param) }
    }

    private fun allowed(
        values: List<String>,
        allowed: List<String>,
        param: String,
    ) {
        if (values.any { it !in allowed }) throw invalid(param)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        const val PATH = "/api/v1/payroll/movements"
        private const val PERIOD_ID = "periodId"
        private const val FREQUENCY = "frequency"
        private const val KIND = "kind"
        private const val STATUS = "status"
        private const val EMPLOYEE_ID = "employeeId"
        private const val FILE = "file"
        private const val CONTENT_TYPE = "contentType"
        private const val SIZE = "size"
        private const val IF_MATCH_TEXT = "The movement's version as the client read it, quoted: `\"1\"`"
    }
}
