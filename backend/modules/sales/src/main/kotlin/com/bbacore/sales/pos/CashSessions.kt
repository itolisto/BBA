package com.bbacore.sales.pos

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.util.UUID

/** A session as a counted document names it: its number and branch. */
internal data class CashSessionRef(
    val id: UUID,
    val number: String,
    val branchId: UUID,
    val status: CashSessionStatus,
)

/** A session's live totals now (`cash_session_totals`): cents, and the count of its sales still pending certification. */
internal data class CashTotals(
    val cashSales: Long,
    val cashReceipts: Long,
    val cardSales: Long,
    val deposits: Long,
    val pending: Long,
    /** BR-POS-014 (slice 15b stage 5): the live shortage repayments the session counts. */
    val shortageRepayments: Long,
    /** BR-SAL-040 (slice 15d stage 4): the cash credit notes refunded from the session, live. */
    val noteRefunds: Long,
) {
    /** BR-POS-001: the float plus the cash sales, the cash receipts and the shortage repayments less the deposits. */
    fun expected(openingFloat: Long): Long = openingFloat + cashSales + cashReceipts + shortageRepayments - noteRefunds - deposits

    /** BR-POS-002 (fix round of 7d, M1 (a)): what a deposit may take, the documents' cash without the float. */
    fun available(): Long = cashSales + cashReceipts + shortageRepayments - noteRefunds - deposits
}

/**
 * The cash sessions as the counted documents of `sales.sal` and `sales.rec` see them (BR-POS-004, BR-POS-005), in the caller's
 * transaction: the issuer's open session at a branch, shared; a counted document's session, shared before its reversal; the
 * numbers an answer names. Every writer of a counted document holds its session `FOR SHARE`, so a deposit, a deposit's void and a
 * close (which hold it `FOR NO KEY UPDATE`) see each such document committed or not (UseCase-POS.md, "Lock order").
 */
@Component
internal class CashSessions(
    private val jdbc: JdbcClient,
) {
    /** [shareOpen] read without a lock, for what writes nothing (UC-SAL-070's preview of a cash refund). */
    fun open(
        cashier: UUID,
        branch: UUID,
    ): CashSessionRef? = openOf(cashier, branch, "")

    /**
     * The open session of [cashier] at [branch], locked `FOR SHARE` (`cash_session_open_key`); null when there is none. A close in
     * progress is waited for, and the row is then read as it committed: a session closed meanwhile is not answered.
     */
    fun shareOpen(
        cashier: UUID,
        branch: UUID,
    ): CashSessionRef? = openOf(cashier, branch, " FOR SHARE")

    private fun openOf(
        cashier: UUID,
        branch: UUID,
        lock: String,
    ): CashSessionRef? =
        jdbc
            .sql(
                "SELECT id, number, branch_id FROM cash_session WHERE tenant_id = :tenant AND cashier_id = :cashier " +
                    "AND branch_id = :branch AND status = 'ABIERTA'" + lock,
            ).param("tenant", TenantContext.require())
            .param("cashier", cashier)
            .param("branch", branch)
            .query {
                rs,
                _,
                ->
                CashSessionRef(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    rs.getObject("branch_id", UUID::class.java),
                    CashSessionStatus.ABIERTA,
                )
            }.optional()
            .orElse(null)

    /**
     * Whether the session [id] is `ABIERTA` (not closed, nor its close waiting for review). With [share] its row is locked
     * `FOR SHARE` to the end of the caller's transaction: a close in progress is waited for and the row read as it committed, and a
     * later close waits for the caller (UC-SAL-004, `sale.void_till`, V344:R-74a).
     */
    fun isOpen(
        id: UUID,
        share: Boolean,
    ): Boolean =
        jdbc
            .sql("SELECT status FROM cash_session WHERE tenant_id = :tenant AND id = :id" + if (share) " FOR SHARE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .optional()
            .orElse(null) == CashSessionStatus.ABIERTA.name

    /** The session [id] locked `FOR SHARE`: a counted document's reversal takes it after the document (BR-POS-005). */
    fun share(id: UUID) {
        jdbc
            .sql("SELECT id FROM cash_session WHERE tenant_id = :tenant AND id = :id FOR SHARE")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(UUID::class.java)
            .optional()
    }

    /**
     * The live totals of the session [id] now. Read in a statement of its own, after the caller locked the session: under READ
     * COMMITTED a statement's snapshot is taken before it waits for a lock, so a sum in the locking statement could miss a document
     * whose commit released it.
     */
    fun totals(id: UUID): CashTotals =
        jdbc
            .sql(
                "SELECT cash_sales, cash_receipts, card_sales, deposits, pending, shortage_repayments, note_refunds FROM cash_session_totals(:tenant, :id)",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                CashTotals(
                    rs.getLong("cash_sales"),
                    rs.getLong("cash_receipts"),
                    rs.getLong("card_sales"),
                    rs.getLong("deposits"),
                    rs.getLong("pending"),
                    rs.getLong("shortage_repayments"),
                    rs.getLong("note_refunds"),
                )
            }.single()

    /**
     * [totals] of each session among [ids] in one statement (a list page's open sessions, UC-POS-001; db-reviewer 2026-11-26, W3).
     * A read for display: a decision reads [totals] after the session's lock.
     */
    fun totalsOf(ids: Collection<UUID>): Map<UUID, CashTotals> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT i.id, t.cash_sales, t.cash_receipts, t.card_sales, t.deposits, t.pending, t.shortage_repayments, t.note_refunds " +
                    "FROM unnest(:ids) AS i (id) " +
                    "CROSS JOIN LATERAL cash_session_totals(:tenant, i.id) AS t ORDER BY i.id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                rs.getObject("id", UUID::class.java) to
                    CashTotals(
                        rs.getLong("cash_sales"),
                        rs.getLong("cash_receipts"),
                        rs.getLong("card_sales"),
                        rs.getLong("deposits"),
                        rs.getLong("pending"),
                        rs.getLong("shortage_repayments"),
                        rs.getLong("note_refunds"),
                    )
            }.list()
            .toMap()
    }

    /**
     * BR-POS-002 (2026-11-26): what remains to deposit of each closed session among [ids] now, `cash_session_to_deposit` (the count
     * above the float less the deposits since the close), never below 0; read after the session's lock when a deposit decides on it.
     */
    fun toDepositOf(ids: Collection<UUID>): Map<UUID, Long> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT i.id, cash_session_to_deposit(:tenant, i.id) AS remaining FROM unnest(:ids) AS i (id) ORDER BY i.id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to maxOf(0L, rs.getLong("remaining")) }
            .list()
            .toMap()
    }

    /** The sessions among [ids], for the answers of the documents they count; an id that is not a session of the tenant is missing. */
    fun refs(ids: Collection<UUID>): Map<UUID, CashSessionRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT id, number, branch_id, status FROM cash_session WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query {
                rs,
                _,
                ->
                CashSessionRef(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    rs.getObject("branch_id", UUID::class.java),
                    CashSessionStatus.valueOf(rs.getString("status")),
                )
            }.list()
            .associateBy { it.id }
    }
}
