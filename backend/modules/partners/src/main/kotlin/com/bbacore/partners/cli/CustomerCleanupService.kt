package com.bbacore.partners.cli

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.partners.api.CustomerHolds
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * UC-CLI-013 and UC-CLI-014 (BR-CLI-015): the clean-up of the customers from before the segments. The confirmation locks the
 * chosen customers `FOR UPDATE` in id order (the stop's lock, UC-CLI-008), checks each is still in the proposal, asks every
 * [CustomerHolds] what they owe under the locks (one read each), and stops them all in one statement, or none.
 */
@Service
internal class CustomerCleanupService(
    private val jdbc: JdbcClient,
    private val holds: List<CustomerHolds>,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Locked(
        val id: UUID,
        val code: String,
        val inProposal: Boolean,
    )

    /** UC-CLI-013: the ACTIVO customers still ANTERIOR, never the consumer final, through `customer_status_idx`. */
    @Transactional(readOnly = true)
    fun proposal(
        request: ListRequest,
        permissions: Set<String>,
    ): ListResponse<CleanupCandidate> {
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "code" -> "c.code"
                        "legalName" -> "c.legal_name"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", c.id"
        val params = mapOf("tenant" to TenantContext.require(), "status" to ACTIVE, "segment" to FORMER)
        val rows =
            jdbc
                .sql(
                    "SELECT c.id, c.code, c.legal_name, c.nit, c.id_kind, c.credit_enabled, c.credit_limit FROM customer c " +
                        "WHERE $PROPOSAL ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ ->
                    CleanupCandidate(
                        id = rs.getObject("id", UUID::class.java),
                        code = rs.getString("code"),
                        legalName = rs.getString("legal_name"),
                        nit = rs.getString("nit"),
                        idKind = rs.getString("id_kind"),
                        creditEnabled = rs.getBoolean("credit_enabled"),
                        creditLimit = rs.getLong("credit_limit"),
                        balance = null,
                        holdReason = null,
                    )
                }.list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM customer c WHERE $PROPOSAL")
                .params(params)
                .query(Long::class.java)
                .single()
        val page = rows.take(request.size)
        val ids = page.map { it.id }
        val owed = owed(ids)
        val shown = shownBalances(ids, permissions)
        return ListResponse(
            page.map { candidate ->
                val held = (owed[candidate.id] ?: 0L) > 0
                candidate.copy(balance = shown?.get(candidate.id), holdReason = if (held) HAS_BALANCE else null)
            },
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** UC-CLI-014: [ids] (distinct, 1 to 500, checked by the controller) INACTIVO with [reason], all or none. */
    @Transactional
    fun confirm(
        ids: List<UUID>,
        reason: String,
        session: CurrentSession,
    ): CleanupResponse {
        val tenant = TenantContext.require()
        val locked =
            jdbc
                .sql(
                    "SELECT c.id, c.code, ($PROPOSAL_ROW) AS in_proposal FROM customer c " +
                        "WHERE c.tenant_id = :tenant AND c.id = ANY(:ids) ORDER BY c.id FOR UPDATE",
                ).param("tenant", tenant)
                .param("status", ACTIVE)
                .param("segment", FORMER)
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ -> Locked(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getBoolean("in_proposal")) }
                .list()
                .associateBy { it.id }
        // E2: an id that is not a customer of the company, named by its place in the body.
        val missing =
            ids
                .withIndex()
                .filter { it.value !in locked }
                .map { FieldError("$CUSTOMER_IDS[${it.index}]", FieldErrorCode.REFERENCE_NOT_FOUND) }
        if (missing.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = missing)

        // E3 (BR-CLI-015, BR-CLI-009): what each owes, read under the locks whatever the session may read.
        val owed = owed(locked.values.filter { it.inProposal }.map { it.id })
        val refused =
            locked.values
                .mapNotNull { customer ->
                    when {
                        !customer.inProposal -> customer.code to STATUS
                        (owed[customer.id] ?: 0L) > 0 -> customer.code to HAS_BALANCE
                        else -> null
                    }
                }.sortedBy { it.first }
        if (refused.isNotEmpty()) {
            throw ApiException(
                CliErrorCode.CLI_CLEANUP_REFUSED,
                mapOf("customers" to refused.map { (code, why) -> mapOf("code" to code, "reason" to why) }),
            )
        }

        val stopped =
            jdbc
                .sql(
                    "UPDATE customer SET status = 'INACTIVO', stop_reason = :reason, stopped_at = :now, stopped_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                        // A second line behind the lock and the check above (db-reviewer 2026-12-08): only a proposal's row.
                        "AND status = 'ACTIVO' AND segment = 'ANTERIOR' AND NOT final_consumer " +
                        "RETURNING id, code, status, version",
                ).param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .param("reason", reason)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .query { rs, _ ->
                    CleanupStopped(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("code"),
                        CustomerStatus.valueOf(rs.getString("status")),
                        rs.getLong("version"),
                    )
                }.list()
                .sortedBy { it.code }
        check(stopped.size == ids.size) { "the customers are locked, so each is stopped" }
        stopped.forEach { customer ->
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(session.userId),
                    action = "customer.stop",
                    entityType = CustomerService.ENTITY,
                    entityId = customer.id,
                    before = mapOf("code" to customer.code, "status" to ACTIVE),
                    after = mapOf("code" to customer.code, "status" to customer.status.name, "reason" to reason, "cleanup" to true),
                    severity = AuditSeverity.WARNING,
                ),
            )
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer.cleanup",
                entityType = CustomerService.ENTITY,
                entityId = null,
                after = mapOf("count" to stopped.size, "reason" to reason, "codes" to stopped.map { it.code }),
                severity = AuditSeverity.WARNING,
            ),
        )
        return CleanupResponse(stopped.size, stopped)
    }

    /** What each customer owes, summed over the modules that hold receivables, whatever the session may read. */
    private fun owed(ids: List<UUID>): Map<UUID, Long> {
        if (ids.isEmpty() || holds.isEmpty()) return emptyMap()
        val parts = holds.map { it.owed(ids) }
        return ids.associateWith { id -> parts.sumOf { it[id] ?: 0L } }
    }

    /** The balances the session may see, as UC-CLI-001 shows them: null when one holder does not show its part. */
    private fun shownBalances(
        ids: List<UUID>,
        permissions: Set<String>,
    ): Map<UUID, Long>? {
        if (holds.isEmpty()) return null
        val parts = holds.map { it.balances(ids, permissions) ?: return null }
        return ids.associateWith { id -> parts.sumOf { it[id] ?: 0L } }
    }

    companion object {
        const val CUSTOMER_IDS = "customerIds"
        const val MAX_IDS = 500
        const val HAS_BALANCE = "HAS_BALANCE"
        const val STATUS = "STATUS"
        private const val ACTIVE = "ACTIVO"
        private const val FORMER = "ANTERIOR"
        private const val PROPOSAL_ROW = "c.status = :status AND c.segment = :segment AND NOT c.final_consumer"
        private const val PROPOSAL = "c.tenant_id = :tenant AND $PROPOSAL_ROW"
    }
}
