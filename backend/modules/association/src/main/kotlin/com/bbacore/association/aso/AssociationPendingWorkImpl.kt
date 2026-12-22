package com.bbacore.association.aso

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.OpenRound
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.openedOn
import com.bbacore.association.api.AssociationPendingCount
import com.bbacore.association.api.AssociationPendingWork
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/**
 * [AssociationPendingWork] over the loans' tenant and status index, the engine's open rounds and the lots' tenant and status index
 * (a company holds tens of each). The route is `LoanStore.route` (BR-ASO-016) and the bars are those of the actions: the credit's and
 * the release's from the engine (`barredAs`), a seat the person already signed, the recorder who signed the release (BR-ASO-020), the
 * exception's requester (BR-APR-002, BR-APR-007).
 */
@Component
internal class AssociationPendingWorkImpl(
    private val jdbc: JdbcClient,
    private val approvals: Approvals,
    private val store: LoanStore,
) : AssociationPendingWork {
    override fun creditsToDecide(
        userId: UUID,
        permissions: Set<String>,
    ): AssociationPendingCount {
        val open = approvals.open(setOf(SubjectType.ASOC_CREDIT), userId).associateBy { it.roundId }
        if (open.isEmpty()) return AssociationPendingCount(0, 0)
        val limit = store.approvalLimit()
        val loans = loansOf("EN_APROBACION", "credit_round_id", open)
        val may = AsoPermissions.CREDIT_APPROVE_UNLIMITED in permissions
        val mine =
            loans.filter { (round, amount) -> open.getValue(round).barredAs == null && (store.route(amount, limit) == GERENCIA || may) }
        return AssociationPendingCount(mine.size.toLong(), loans.size.toLong()).since(oldestOf(open, mine.map { it.first }))
    }

    override fun releasesToSign(
        userId: UUID,
        permissions: Set<String>,
    ): AssociationPendingCount {
        val open = approvals.open(setOf(SubjectType.ASOC_RELEASE), userId).associateBy { it.roundId }
        if (open.isEmpty()) return AssociationPendingCount(0, 0)
        val loans = loansOf("EN_LIBERACION", "release_round_id", open)
        val signed =
            jdbc
                .sql(
                    "SELECT round_id, seat FROM association_release_signature WHERE tenant_id = :tenant AND round_id IN (:rounds)",
                ).param("tenant", TenantContext.require())
                .param("rounds", open.keys)
                .query { rs, _ -> rs.getObject("round_id", UUID::class.java) to rs.getString("seat") }
                .list()
                .groupBy({ it.first }, { it.second })
        val seats = AssociationReleaseService.RELEASE_SEATS.filter { it.second in permissions }.map { it.first }
        val mine = loans.filter { (round, _) -> open.getValue(round).barredAs == null && seats.any { it !in signed[round].orEmpty() } }
        return AssociationPendingCount(mine.size.toLong(), loans.size.toLong()).since(oldestOf(open, mine.map { it.first }))
    }

    override fun disbursementsToRecord(userId: UUID): AssociationPendingCount =
        jdbc
            .sql(
                "SELECT count(*) FILTER (WHERE mine), count(*), $OLDEST_FILTERED FROM (SELECT l.released_at, NOT EXISTS (SELECT 1 FROM " +
                    "association_release_signature s WHERE s.tenant_id = l.tenant_id AND s.loan_id = l.id AND s.signer = :me) AS mine " +
                    "FROM association_loan l WHERE l.tenant_id = :tenant AND l.status = 'AUTORIZADO') x",
            ).param("tenant", TenantContext.require())
            .param("me", userId)
            .query { rs, _ -> AssociationPendingCount(rs.getLong(1), rs.getLong(2)).since(rs.getObject(3, LocalDate::class.java)) }
            .single()

    override fun lotsToApply(): AssociationPendingCount =
        jdbc
            .sql(
                "SELECT count(*), (min(l.sent_at) AT TIME ZONE 'America/Guatemala')::date FROM association_lot l " +
                    "WHERE l.tenant_id = :tenant AND l.status = 'ENVIADO' " +
                    "AND l.cancel_round_id IS NULL " +
                    "AND (SELECT jsonb_array_length(r.errors) FROM association_lot_return r WHERE r.tenant_id = l.tenant_id " +
                    "AND r.lot_id = l.id ORDER BY r.created_at DESC, r.id DESC LIMIT 1) = 0",
            ).param("tenant", TenantContext.require())
            .query { rs, _ -> AssociationPendingCount(rs.getLong(1), null).since(rs.getObject(2, LocalDate::class.java)) }
            .single()

    override fun exceptionsToDecide(
        userId: UUID,
        permissions: Set<String>,
    ): AssociationPendingCount {
        val limit = store.approvalLimit()
        val may = AsoPermissions.EXCEPTION_APPROVE_UNLIMITED in permissions
        val rows =
            jdbc
                .sql(
                    "SELECT e.created_by, l.amount, e.created_at FROM association_instalment_exception e " +
                        "JOIN association_loan l ON l.tenant_id = e.tenant_id AND l.id = e.loan_id " +
                        "WHERE e.tenant_id = :tenant AND e.status = 'PENDIENTE' AND l.status = 'VIGENTE' " +
                        "AND e.instalment = l.instalments_taken + 1",
                ).param("tenant", TenantContext.require())
                .query { rs, _ ->
                    Triple(rs.getObject("created_by", UUID::class.java), rs.getLong("amount"), checkNotNull(rs.instantOrNull("created_at")))
                }.list()
        val mine = rows.filter { (by, amount, _) -> by != userId && (store.route(amount, limit) == GERENCIA || may) }
        return AssociationPendingCount(mine.size.toLong(), rows.size.toLong()).since(mine.minOfOrNull { it.third }?.let(::openedOn))
    }

    /** The (round, amount) of the loans at [status] whose [roundColumn] is one of [open]. */
    private fun loansOf(
        status: String,
        roundColumn: String,
        open: Map<UUID, OpenRound>,
    ): List<Pair<UUID, Long>> =
        jdbc
            .sql(
                "SELECT $roundColumn AS round, amount FROM association_loan WHERE tenant_id = :tenant AND status = :status " +
                    "AND $roundColumn IN (:rounds)",
            ).param("tenant", TenantContext.require())
            .param("status", status)
            .param("rounds", open.keys)
            .query { rs, _ -> rs.getObject("round", UUID::class.java) to rs.getLong("amount") }
            .list()

    /** The business date the oldest of [rounds] opened on, among the [open] ones (UC-REP-004's `oldest`). */
    private fun oldestOf(
        open: Map<UUID, OpenRound>,
        rounds: List<UUID>,
    ): LocalDate? = rounds.minOfOrNull { open.getValue(it).openedAt }?.let(::openedOn)

    private companion object {
        const val GERENCIA = "GERENCIA"

        /** The oldest `released_at` (the day the loan was authorised for release) of the rows the person may act on (`mine`), as a business date. */
        const val OLDEST_FILTERED = "(min(x.released_at) FILTER (WHERE x.mine) AT TIME ZONE 'America/Guatemala')::date"
    }
}
