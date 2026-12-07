package com.bbacore.auth

import com.bbacore.auth.api.CoSignUse
import com.bbacore.auth.api.CoSignatureRefused
import com.bbacore.auth.api.CoSignatureRefused.Reason
import com.bbacore.auth.api.CoSignatures
import com.bbacore.auth.api.CoSigned
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * [CoSignatures] on `co_signature` (BR-AUTH-011): the proof locked `FOR UPDATE`, checked, and its use recorded by a conditional
 * update, in the caller's transaction. The bound values are compared as `jsonb`, so key order and number spelling do not matter.
 */
@Component
internal class JdbcCoSignatures(
    private val jdbc: JdbcClient,
    private val mapper: JsonMapper,
    private val clock: Clock,
) : CoSignatures {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun consume(
        id: UUID,
        purpose: String,
        bound: Map<String, Any?>,
        requesterId: UUID,
        use: CoSignUse,
    ): CoSigned {
        val tenant = TenantContext.require()
        val row =
            jdbc
                .sql(
                    """
                    SELECT purpose, requester_id, cosigner_id, reason, created_at, expires_at, used_at IS NOT NULL AS used,
                           bound = CAST(:bound AS jsonb) AS same, bound::text AS stored
                    FROM co_signature
                    WHERE tenant_id = :tenant AND id = :id
                    FOR UPDATE
                    """.trimIndent(),
                ).param("bound", mapper.writeValueAsString(bound))
                .param("tenant", tenant)
                .param("id", id)
                .query { rs, _ ->
                    Found(
                        rs.getString("purpose"),
                        rs.getObject("requester_id", UUID::class.java),
                        CoSigned(
                            id,
                            rs.getObject("cosigner_id", UUID::class.java),
                            rs.getString("reason"),
                            rs.getTimestamp("created_at").toInstant(),
                        ),
                        rs.getTimestamp("expires_at").toInstant(),
                        rs.getBoolean("used"),
                        rs.getBoolean("same"),
                        rs.getString("stored"),
                    )
                }.optional()
                .orElse(null)
        // A proof of another user answers as one that does not exist (BR-AUTH-011).
        if (row == null || row.requesterId != requesterId) throw CoSignatureRefused(Reason.NOT_FOUND)
        if (row.used) throw CoSignatureRefused(Reason.USED)
        // Truncated as the database stores it, so the test below and `co_signature_used_in_life_ck` judge the same instant.
        val now = clock.instant().truncatedTo(ChronoUnit.MICROS)
        if (!now.isBefore(row.expiresAt)) throw CoSignatureRefused(Reason.EXPIRED)
        // The stored values go back only here, past the requester's check: the caller's own proof (slice 12d stage 3).
        if (row.purpose != purpose || !row.same) {
            val stored = mapper.readValue(row.stored, Map::class.java).entries.associate { (key, value) -> key.toString() to value }
            throw CoSignatureRefused(Reason.MISMATCH, stored)
        }
        val updated =
            jdbc
                .sql(
                    """
                    UPDATE co_signature
                    SET used_at = :now, used_document_type = :type, used_document_id = :document, used_line = :line
                    WHERE tenant_id = :tenant AND id = :id AND used_at IS NULL
                    """.trimIndent(),
                ).param("now", now.toSqlTimestamp())
                .param("type", use.documentType)
                .param("document", use.documentId)
                .param("line", use.line)
                .param("tenant", tenant)
                .param("id", id)
                .update()
        check(updated == 1) { "co_signature $id: locked unused, not updated" }
        return row.signed
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun find(ids: Collection<UUID>): Map<UUID, CoSigned> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, cosigner_id, reason, created_at FROM co_signature WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id",
            ).param("tenant", TenantContext.require())
            .param("ids", ids.distinct())
            .query { rs, _ ->
                CoSigned(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("cosigner_id", UUID::class.java),
                    rs.getString("reason"),
                    rs.getTimestamp("created_at").toInstant(),
                )
            }.list()
            .associateBy { it.id }
    }

    private class Found(
        val purpose: String,
        val requesterId: UUID,
        val signed: CoSigned,
        val expiresAt: java.time.Instant,
        val used: Boolean,
        val same: Boolean,
        val stored: String,
    )
}
