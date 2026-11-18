package com.bbacore.platform.idempotency

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A stand-in create for the idempotency tests, since the platform has no create of its own. Its work counts how often it
 * ran, can be held on a latch (a request "still running"), and can be made to fail.
 */
@RestController
@RequestMapping("/api/v1/probe-idempotent")
class IdempotencyProbe(
    private val idempotency: Idempotency,
    private val jdbc: JdbcClient,
) {
    val runs = AtomicInteger()

    @Volatile var entered: CountDownLatch? = null

    @Volatile var gate: CountDownLatch? = null

    @Volatile var failWith: Boolean = false

    fun reset() {
        runs.set(0)
        entered = null
        gate = null
        failWith = false
    }

    @AuthenticatedOnly
    @PostMapping("/a")
    fun a(
        @RequestHeader(Idempotency.HEADER, required = false) key: String?,
        @RequestBody body: JsonNode,
        session: CurrentSession,
    ): ResponseEntity<JsonNode> = run("/api/v1/probe-idempotent/a", key, body, session)

    @AuthenticatedOnly
    @PostMapping("/b")
    fun b(
        @RequestHeader(Idempotency.HEADER, required = false) key: String?,
        @RequestBody body: JsonNode,
        session: CurrentSession,
    ): ResponseEntity<JsonNode> = run("/api/v1/probe-idempotent/b", key, body, session)

    private fun run(
        path: String,
        key: String?,
        body: JsonNode,
        session: CurrentSession,
    ): ResponseEntity<JsonNode> =
        idempotency
            .run(key, "POST", path, body, session.userId) {
                val n = runs.incrementAndGet()
                entered?.countDown()
                gate?.await(HOLD_SECONDS, TimeUnit.SECONDS)
                if (failWith) throw ApiException(GenericErrorCode.VALIDATION_FAILED)
                Created(201, mapOf("Location" to "/probe/$n"), mapOf("run" to n, "echo" to body.toString()))
            }.toResponseEntity()

    /** Waits on a row another connection holds, for the lock-timeout test (the role's `lock_timeout` is 5 s). */
    @AuthenticatedOnly
    @PostMapping("/locked")
    @Transactional
    fun locked(
        @RequestBody body: JsonNode,
        session: CurrentSession,
    ): ResponseEntity<Map<String, Int>> {
        val key = UUID.fromString(body.get("key").stringValue())
        val updated = jdbc.sql("DELETE FROM idempotency_key WHERE key = :key").param("key", key).update()
        return ResponseEntity.ok(mapOf("deleted" to updated))
    }

    private companion object {
        const val HOLD_SECONDS = 30L
    }
}
