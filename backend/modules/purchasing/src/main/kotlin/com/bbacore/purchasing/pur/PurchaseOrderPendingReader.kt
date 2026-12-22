package com.bbacore.purchasing.pur

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.OpenRound
import com.bbacore.approval.api.PendingCount
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.openedOn
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.api.PurchaseOrderApprovals
import com.bbacore.purchasing.api.PurchaseOrderPending
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * `purchasing.api.PurchaseOrderApprovals`: the open `PURCHASE_ORDER` rounds from the engine, with the person's bar, and their orders'
 * status and level through the primary key, kept only where the order still names the round (`current_round_id`). The step follows
 * R3's table ([awaitingOf]), as [PurchaseOrderService.review] and [PurchaseOrderService.approve] apply it.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PurchaseOrderPendingReader(
    private val approvals: Approvals,
    private val jdbc: JdbcClient,
) : PurchaseOrderApprovals {
    override fun pending(
        actor: UUID,
        mayApproveUnlimited: Boolean,
    ): PurchaseOrderPending {
        val rounds = approvals.open(setOf(SubjectType.PURCHASE_ORDER), actor)
        if (rounds.isEmpty()) return PurchaseOrderPending(PendingCount(0, 0), PendingCount(0, 0))

        class Order(
            val status: OrderStatus,
            val level: Int,
            val roundId: UUID?,
        )
        val orders =
            jdbc
                .sql(
                    "SELECT id, status, approval_level, current_round_id FROM purchase_order " +
                        "WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *rounds.map { it.subject.id }.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("id", UUID::class.java) to
                        Order(
                            OrderStatus.valueOf(rs.getString("status")),
                            rs.getInt("approval_level"),
                            rs.getObject("current_round_id", UUID::class.java),
                        )
                }.list()
                .toMap()
        val current = rounds.mapNotNull { round -> orders[round.subject.id]?.takeIf { it.roundId == round.roundId }?.let { round to it } }
        // R3's table (awaitingOf): the step follows the round's own count, so a level-2 order of one step waits for its authorisation
        // while still PENDIENTE_REVISION, and a level-1 one is the reviewer's.
        val review = current.filter { (round, order) -> awaitingOf(order.status, round.stepCount, order.level) == OrderAwaiting.REVIEW }
        val authorization =
            current.filter { (round, order) -> awaitingOf(order.status, round.stepCount, order.level) == OrderAwaiting.AUTHORIZATION }
        val reviewMine = review.filter { (round, _) -> round.barredAs == null }
        val authorizationMine =
            authorization.filter { (round, order) -> round.barredAs == null && (order.level != UNLIMITED_LEVEL || mayApproveUnlimited) }
        return PurchaseOrderPending(
            review = PendingCount(reviewMine.size, review.size).since(oldestOf(reviewMine)),
            authorization = PendingCount(authorizationMine.size, authorization.size).since(oldestOf(authorizationMine)),
        )
    }

    /**
     * The open `PURCHASE_ORDER_REVISION` rounds with [actor]'s bar, kept where the revision still names the round and is pending;
     * through the primary key. A company holds a handful of pending revisions (one per order at most, BR-PUR-010).
     */
    override fun revisions(
        actor: UUID,
        mayReview: Boolean,
        mayApprove: Boolean,
        mayApproveUnlimited: Boolean,
    ): PendingCount {
        val rounds = approvals.open(setOf(SubjectType.PURCHASE_ORDER_REVISION), actor)
        if (rounds.isEmpty()) return PendingCount(0, 0)

        class Revision(
            val status: OrderStatus,
            val level: Int,
            val roundId: UUID?,
        )
        val revisions =
            jdbc
                .sql(
                    "SELECT id, status, approval_level, current_round_id FROM purchase_order_revision " +
                        "WHERE tenant_id = :tenant AND id = ANY(:ids) AND status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') " +
                        "ORDER BY id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *rounds.map { it.subject.id }.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("id", UUID::class.java) to
                        Revision(
                            OrderStatus.valueOf(rs.getString("status")),
                            rs.getInt("approval_level"),
                            rs.getObject("current_round_id", UUID::class.java),
                        )
                }.list()
                .toMap()
        val current =
            rounds.mapNotNull { round -> revisions[round.subject.id]?.takeIf { it.roundId == round.roundId }?.let { round to it } }
        // A revision's step follows R3's table as its order's does (PurchaseOrderRevisionService.review and approve).
        val mayTake =
            current.filter { (round, revision) ->
                round.barredAs == null &&
                    when (awaitingOf(revision.status, round.stepCount, revision.level)) {
                        OrderAwaiting.REVIEW -> mayReview
                        OrderAwaiting.AUTHORIZATION -> mayApprove && (revision.level != UNLIMITED_LEVEL || mayApproveUnlimited)
                        else -> false
                    }
            }
        return PendingCount(count = mayTake.size, waiting = current.size).since(oldestOf(mayTake))
    }

    /** The business date the oldest of these rounds opened on (UC-REP-004's `oldest`). */
    private fun <T> oldestOf(counted: List<Pair<OpenRound, T>>) = counted.minOfOrNull { (round, _) -> round.openedAt }?.let(::openedOn)
}
