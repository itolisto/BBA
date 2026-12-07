package com.bbacore.auth

import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** The body of `POST /auth/co-signatures`, for the OpenAPI document (UC-AUTH-015). */
internal data class CoSignatureRequest(
    @field:Schema(description = "A purpose a module declares (`PRICE_OVERRIDE`, `SALE_DISCOUNT`)", maxLength = 40)
    val purpose: String,
    @field:Schema(description = "The operation to authorise; its fields are the purpose's (UC-AUTH-015, the purposes' use cases)")
    val subject: Map<String, Any?>,
    @field:Schema(minLength = 5, maxLength = 200)
    val reason: String,
    @field:Schema(description = "The co-signer's email", maxLength = 254)
    val email: String,
    @field:Schema(description = "The co-signer's password; stored nowhere", maxLength = 128)
    val password: String,
)

/** The co-signer of a proof. */
internal data class CoSignerView(
    val id: UUID,
    val name: String,
)

/** UC-AUTH-015's answer: the proof the requester's next request names (BR-AUTH-011). */
internal data class CoSignatureResponse(
    val id: UUID,
    val purpose: String,
    val expiresAt: Instant,
    val cosigner: CoSignerView,
    @field:Schema(description = "The values the proof is good for, as the purpose states them")
    val bound: Map<String, Any?>,
)

/**
 * UC-AUTH-015: a supervisor co-signs an operation within another user's session (BR-AUTH-010, ADR-0006 as amended 2026-12-07).
 * Open to a session: the purpose names the codes. No idempotency: the store would keep a hash derived from the password.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "AUTH")
internal class CoSignController(
    private val coSignatures: CoSignService,
) {
    @AuthenticatedOnly
    @PostMapping("/auth/co-signatures")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createCoSignature", summary = "UC-AUTH-015: A supervisor co-signs an operation on another user's screen")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CoSignatureRequest::class))])
    fun create(
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): CoSignatureResponse = coSignatures.coSign(coSignatures.read(body), session)
}
