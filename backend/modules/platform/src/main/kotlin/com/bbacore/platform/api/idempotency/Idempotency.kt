package com.bbacore.platform.api.idempotency

import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import tools.jackson.databind.JsonNode
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** What a create produced: the status, the headers worth replaying (`Location`, `ETag`) and the body, which is stored as JSON. */
class Created(
    val status: Int,
    val headers: Map<String, String>,
    val body: Any,
)

/**
 * The response of a create as it was sent the first time and as it is sent again on a replay: the same status, headers
 * and JSON (backend/API_CONVENTIONS.md, section 8).
 */
class IdempotentResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: JsonNode,
) {
    fun toResponseEntity(): ResponseEntity<JsonNode> =
        ResponseEntity
            .status(status)
            .headers { http -> headers.forEach { (name, value) -> http.set(name, value) } }
            .contentType(MediaType.APPLICATION_JSON)
            .body(body)
}

/**
 * Makes a create safe to retry (ADR-0009, API_CONVENTIONS.md section 8). A controller of a create passes the header
 * value, the request, and the work; [run] does that work once per `(tenant, user, key)`:
 *
 *  * the same key and the same request again: the stored response is sent again and the work does not run, even if the
 *    world has changed since (a period closed, say): the lookup comes before any state check;
 *  * the same key with another request (method, path or body): `422 IDEMPOTENCY_KEY_REUSED`;
 *  * the first request with that key still running: `409 IDEMPOTENCY_IN_PROGRESS`, never a second execution;
 *  * a missing or malformed key: `400 VALIDATION_FAILED` naming the header.
 *
 * The work and the stored response share one transaction: both exist or neither does. Only a success is stored, so a
 * failed request can be sent again with the same key. A stored response older than 24 hours is forgotten.
 */
interface Idempotency {
    fun run(
        key: String?,
        method: String,
        path: String,
        body: JsonNode?,
        userId: UUID,
        work: () -> Created,
    ): IdempotentResponse

    /**
     * Deletes up to [limit] stored responses of the tenant bound to the transaction that were made before [before]; returns how
     * many. The housekeeping job calls it per tenant while it returns [limit]. Needs a transaction.
     */
    fun purge(
        before: Instant,
        limit: Int,
    ): Int

    companion object {
        const val HEADER = "Idempotency-Key"

        /** API_CONVENTIONS.md, section 8: a stored response is kept 24 hours. */
        val RETENTION: Duration = Duration.ofHours(24)
    }
}
