package com.bbacore.platform.idempotency

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.idempotency.IdempotentResponse
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.util.UUID

@Component
internal class JdbcIdempotency(
    private val jdbc: JdbcClient,
    private val json: JsonMapper,
    private val clock: Clock,
) : Idempotency {
    private class Stored(
        val hash: ByteArray,
        val response: IdempotentResponse,
        val createdAt: Instant,
    )

    // One transaction around the lookup, the work and the insert: the work and its stored response commit together.
    @Transactional
    override fun run(
        key: String?,
        method: String,
        path: String,
        body: JsonNode?,
        userId: UUID,
        work: () -> Created,
    ): IdempotentResponse {
        val id = parse(key)
        val tenant = TenantContext.require()
        val hash = MessageDigest.getInstance("SHA-256").digest("$method $path\n${body ?: ""}".toByteArray(Charsets.UTF_8))

        // A second request with this key while the first is still running is refused, not queued: it must never execute.
        val acquired =
            jdbc
                .sql("SELECT pg_try_advisory_xact_lock(hashtextextended(:text, 0))")
                .param("text", "$tenant:$userId:$id")
                .query(Boolean::class.java)
                .single()
        if (!acquired) throw ApiException(GenericErrorCode.IDEMPOTENCY_IN_PROGRESS)

        val now = clock.instant()
        find(tenant, userId, id)?.let { stored ->
            if (stored.createdAt.isAfter(now.minus(Idempotency.RETENTION))) {
                if (!MessageDigest.isEqual(stored.hash, hash)) throw ApiException(GenericErrorCode.IDEMPOTENCY_KEY_REUSED)
                return stored.response
            }
            forget(tenant, userId, id) // older than 24 hours: neither a replay nor an obstacle
        }

        val created = work()
        val text = json.writeValueAsString(created.body)
        jdbc
            .sql(
                "INSERT INTO idempotency_key (tenant_id, user_id, key, request_hash, response_status, response_headers, " +
                    "response_body, created_at) " +
                    "VALUES (:tenant, :user, :key, :hash, :status, CAST(:headers AS jsonb), :body, :now)",
            ).param("tenant", tenant)
            .param("user", userId)
            .param("key", id)
            .param("hash", hash)
            .param("status", created.status)
            .param("headers", json.writeValueAsString(created.headers))
            .param("body", text)
            .param("now", now.toSqlTimestamp())
            .update()
        return IdempotentResponse(created.status, created.headers, json.readTree(text))
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun purge(
        before: Instant,
        limit: Int,
    ): Int =
        jdbc
            .sql(
                "DELETE FROM idempotency_key WHERE (tenant_id, user_id, key) IN (" +
                    "SELECT tenant_id, user_id, key FROM idempotency_key WHERE tenant_id = :tenant AND created_at < :before " +
                    "ORDER BY created_at LIMIT :limit)",
            ).param("tenant", TenantContext.require())
            .param("before", before.toSqlTimestamp())
            .param("limit", limit)
            .update()

    private fun find(
        tenant: UUID,
        user: UUID,
        key: UUID,
    ): Stored? =
        jdbc
            .sql(
                "SELECT request_hash, response_status, response_headers::text AS headers, response_body, created_at " +
                    "FROM idempotency_key WHERE tenant_id = :tenant AND user_id = :user AND key = :key",
            ).param("tenant", tenant)
            .param("user", user)
            .param("key", key)
            .query { row, _ ->
                val headers = json.readTree(row.getString("headers")).properties().associate { it.key to it.value.stringValue() }
                Stored(
                    hash = row.getBytes("request_hash"),
                    response = IdempotentResponse(row.getInt("response_status"), headers, json.readTree(row.getString("response_body"))),
                    createdAt = row.instant("created_at"),
                )
            }.optional()
            .orElse(null)

    private fun forget(
        tenant: UUID,
        user: UUID,
        key: UUID,
    ) {
        jdbc
            .sql("DELETE FROM idempotency_key WHERE tenant_id = :tenant AND user_id = :user AND key = :key")
            .param("tenant", tenant)
            .param("user", user)
            .param("key", key)
            .update()
    }

    private fun parse(key: String?): UUID {
        if (key.isNullOrBlank()) throw invalid(FieldErrorCode.REQUIRED)
        return JsonBody.parseUuid(key.trim()) ?: throw invalid(FieldErrorCode.INVALID_FORMAT, mapOf("format" to "uuid"))
    }

    private fun invalid(
        code: FieldErrorCode,
        params: Map<String, Any?> = emptyMap(),
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(Idempotency.HEADER, code, params)))
}
