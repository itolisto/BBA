package com.bbacore.sales.sal

import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.api.FelQueue
import com.bbacore.sales.api.FelQueueCounts
import com.bbacore.sales.api.FelQueueItem
import com.bbacore.sales.api.FelQueueSort
import com.bbacore.sales.api.FelQueueState
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * `sales.api.FelQueue` (slice 23c, BR-INT-011). The two pending states read `sale_fel_open_idx`; the rejected ones of the window
 * (the same 30 days of sale dates as "Por atender", BR-SAL-013) read `sale_date_idx`, the state checked on the row. A row's attempts, last error and next
 * attempt come from the newest outbox row of the sale's action, through `sale_fel_outbox_sale_idx`.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class SaleFelQueue(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) : FelQueue {
    /** The window of the rejected, as "Por atender" counts them (`Pending.SALES_REJECTED_SQL`): the sale's date on or after today less 30. */
    private fun since(): LocalDate = BusinessDate.today(clock).minusDays(FelQueue.REJECTED_DAYS)

    override fun counts(): FelQueueCounts {
        val tenant = TenantContext.require()
        val since = since()

        fun count(
            state: FelQueueState,
            window: Boolean,
        ): Int {
            val statement =
                jdbc
                    .sql(
                        "SELECT count(*) FROM sale WHERE tenant_id = :tenant AND fel_status = '${state.name}'" +
                            if (window) " AND sale_date >= :since" else "",
                    ).param("tenant", tenant)
            return (if (window) statement.param("since", since) else statement).query(Int::class.java).single()
        }
        return FelQueueCounts(
            pending = count(FelQueueState.PENDIENTE, false),
            cancellationPending = count(FelQueueState.ANULACION_PENDIENTE, false),
            rejected = count(FelQueueState.RECHAZADO, true),
        )
    }

    override fun page(
        state: FelQueueState?,
        sort: FelQueueSort,
        descending: Boolean,
        limit: Int,
        offset: Int,
    ): List<FelQueueItem> {
        val states = if (state == null) FelQueueState.entries else listOf(state)
        // One branch per state, so each uses its own partial index; the union is the queue, small by nature.
        val branches =
            states.joinToString(" UNION ALL ") { s ->
                val action = if (s == FelQueueState.ANULACION_PENDIENTE) "CANCEL" else "CERTIFY"
                val sinceColumn =
                    when (s) {
                        FelQueueState.PENDIENTE -> "s.created_at"
                        FelQueueState.ANULACION_PENDIENTE -> "s.void_requested_at"
                        FelQueueState.RECHAZADO -> "s.voided_at"
                    }
                "(SELECT s.id, s.number, s.sale_date, s.fel_status, s.receiver_name, s.total, s.fel_reject_code, $sinceColumn AS since, " +
                    "o.attempts, o.last_error, o.next_attempt_at FROM sale s " +
                    "LEFT JOIN LATERAL (SELECT x.attempts, x.last_error, " +
                    "CASE WHEN x.done_at IS NULL THEN x.next_attempt_at END AS next_attempt_at " +
                    "FROM sale_fel_outbox x WHERE x.tenant_id = s.tenant_id AND x.sale_id = s.id AND x.action = '$action' " +
                    "ORDER BY x.created_at DESC, x.id DESC LIMIT 1) o ON true " +
                    "WHERE s.tenant_id = :tenant AND s.fel_status = '${s.name}'" +
                    (if (s == FelQueueState.RECHAZADO) " AND s.sale_date >= :since" else "") + ")"
            }
        val direction = if (descending) "DESC" else "ASC"
        val order =
            when (sort) {
                FelQueueSort.DATE -> "sale_date $direction, number $direction, id $direction"
                FelQueueSort.ATTEMPTS -> "attempts $direction NULLS LAST, sale_date $direction, number $direction, id $direction"
            }
        return jdbc
            .sql("SELECT * FROM ($branches) q ORDER BY $order LIMIT :limit OFFSET :offset")
            .param("tenant", TenantContext.require())
            .param("since", since())
            .param("limit", limit)
            .param("offset", offset)
            .query { rs, _ ->
                FelQueueItem(
                    saleId = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    saleDate = rs.getObject("sale_date", LocalDate::class.java),
                    state = FelQueueState.valueOf(rs.getString("fel_status")),
                    receiverName = rs.getString("receiver_name"),
                    total = rs.getLong("total"),
                    attempts = rs.getObject("attempts", java.lang.Integer::class.java)?.toInt(),
                    lastError = rs.getString("last_error"),
                    nextAttemptAt = rs.instantOrNull("next_attempt_at"),
                    rejectCode = rs.getString("fel_reject_code"),
                    since = rs.instant("since"),
                )
            }.list()
    }
}
