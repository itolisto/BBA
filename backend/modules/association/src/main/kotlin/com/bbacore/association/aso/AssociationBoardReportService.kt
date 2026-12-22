package com.bbacore.association.aso

import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.util.UUID

/**
 * UC-ASO-085 (BR-ASO-031): the Board's report, for the whole company: tiles, the alerts, every requested loan with its route and signatures,
 * and the newest rows of the log. Data only (ADR-0024: the browser prints it). Nothing is written. Every count is a single indexed
 * aggregate over tenant-first tables.
 */
@Service
internal class AssociationBoardReportService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val log: AsoLogReader,
    private val store: LoanStore,
    private val loanReads: AssociationLoanReadService,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun report(): BoardReportResponse {
        gate.require()
        val since = clock.instant().minus(ALERT_WINDOW).toSqlTimestamp()
        val alertParams = mapOf<String, Any>("since" to since)
        val alertCount =
            jdbc
                .sql("SELECT count(*) FROM association_log WHERE tenant_id = :tenant AND flag AND at >= :since")
                .param("tenant", TenantContext.require())
                .param("since", since)
                .query(Long::class.java)
                .single()
        val alerts = log.rows(" AND l.flag AND l.at >= :since", alertParams, descending = true, limit = MAX_ALERTS + 1)
        val rows = log.rows("", emptyMap(), descending = true, limit = MAX_LOG + 1)
        return BoardReportResponse(
            association = loanReads.companyName(),
            generatedOn = clock.today(),
            tiles = tiles(alertCount),
            alerts = alerts.take(MAX_ALERTS),
            alertsTruncated = alerts.size > MAX_ALERTS,
            loans = loans(),
            log = rows.take(MAX_LOG),
            logTruncated = rows.size > MAX_LOG,
        )
    }

    private fun tiles(alerts: Long): BoardTiles {
        val byStatus =
            jdbc
                .sql(
                    "SELECT status, count(*) AS n, coalesce(sum(balance), 0) AS balance FROM association_loan " +
                        "WHERE tenant_id = :tenant AND status IN ('EN_APROBACION', 'APROBADO', 'EN_LIBERACION', 'AUTORIZADO', 'VIGENTE') " +
                        "GROUP BY status",
                ).param("tenant", TenantContext.require())
                .query { rs, _ -> Triple(rs.getString("status"), rs.getLong("n"), rs.getLong("balance")) }
                .list()
                .associateBy { it.first }
        val exceptions =
            jdbc
                .sql("SELECT count(*) FROM association_instalment_exception WHERE tenant_id = :tenant AND status = 'PENDIENTE'")
                .param("tenant", TenantContext.require())
                .query(Long::class.java)
                .single()
        val cancellations =
            jdbc
                .sql(
                    "SELECT count(*) FROM association_lot WHERE tenant_id = :tenant AND status IN ('EMITIDO', 'ENVIADO') " +
                        "AND cancel_round_id IS NOT NULL",
                ).param("tenant", TenantContext.require())
                .query(Long::class.java)
                .single()

        fun count(status: String) = byStatus[status]?.second ?: 0L
        val credits = count("EN_APROBACION")
        val releases = count("EN_LIBERACION")
        return BoardTiles(
            requests = credits + count("APROBADO") + releases + count("AUTORIZADO"),
            pendingApprovals =
                BoardPendingApprovals(
                    credits,
                    releases,
                    exceptions,
                    cancellations,
                    credits + releases + exceptions + cancellations,
                ),
            outstandingCapital = byStatus["VIGENTE"]?.third ?: 0L,
            alerts = alerts,
        )
    }

    /** Every loan that was requested, newest folio first; the signatures of all of them in one ordered read. */
    private fun loans(): List<BoardLoan> {
        val limit = store.approvalLimit()
        val signatures =
            jdbc
                .sql(
                    "SELECT loan_id, seat, signer, signed_at FROM association_release_signature WHERE tenant_id = :tenant " +
                        "ORDER BY loan_id, signed_at, id",
                ).param("tenant", TenantContext.require())
                .query { rs, _ ->
                    rs.getObject("loan_id", UUID::class.java) to
                        BoardSignature(
                            rs.getString("seat"),
                            rs.getObject("signer", UUID::class.java),
                            checkNotNull(rs.instantOrNull("signed_at")),
                        )
                }.list()
                .groupBy({ it.first }, { it.second })
        return jdbc
            .sql(
                "SELECT l.id, l.folio, l.loan_number, m.id AS member_id, m.member_number, m.name AS member_name, l.product, l.amount, " +
                    "l.status, " +
                    "l.approval_route, l.approved_at FROM association_loan l " +
                    "JOIN association_member m ON m.tenant_id = l.tenant_id AND m.id = l.member_id " +
                    "WHERE l.tenant_id = :tenant AND l.status NOT IN ('COTIZACION', 'DESCARTADO') ORDER BY l.folio DESC, l.id",
            ).param("tenant", TenantContext.require())
            .query { rs, _ ->
                val id = rs.getObject("id", UUID::class.java)
                val status = rs.getString("status")
                val amount = rs.getLong("amount")
                BoardLoan(
                    id = id,
                    folio = rs.getString("folio"),
                    loanNumber = rs.getString("loan_number"),
                    memberId = rs.getObject("member_id", UUID::class.java),
                    memberNumber = rs.getString("member_number"),
                    memberName = rs.getString("member_name"),
                    product = rs.getString("product"),
                    amount = amount,
                    status = status,
                    route = rs.getString("approval_route") ?: if (status == "EN_APROBACION") store.route(amount, limit) else null,
                    approvedAt = rs.instantOrNull("approved_at"),
                    signatures = signatures[id].orEmpty(),
                )
            }.list()
    }

    private companion object {
        val ALERT_WINDOW: Duration = Duration.ofDays(30)
        const val MAX_ALERTS = 200
        const val MAX_LOG = 2_000
    }
}
