package com.bbacore.payroll.prl

import com.bbacore.payroll.api.AttendanceKind
import com.bbacore.payroll.api.VerifiedHour
import com.bbacore.payroll.api.VerifiedHours
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * `payroll.api.VerifiedHours` (slice 20c, BR-PRL-023): the periods over a range are read `FOR SHARE` (a reopening, which locks its
 * period `FOR NO KEY UPDATE`, waits for the reader), then the `PRESENTE` rows of the `VALIDADO` ones are summed by line, day and kind
 * through `attendance_row_line_idx`. In the caller's transaction.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcVerifiedHours(
    private val jdbc: JdbcClient,
) : VerifiedHours {
    private class Covering(
        val start: LocalDate,
        val end: LocalDate,
        val validated: Boolean,
        val hasRows: Boolean,
    )

    override fun pendingDays(
        from: LocalDate,
        to: LocalDate,
    ): List<LocalDate> {
        require(!to.isBefore(from)) { "a range ends on or after its start" }
        val periods = share(from, to)
        return generateSequence(from) { it.plusDays(1) }
            .takeWhile { !it.isAfter(to) }
            .filter { day ->
                val covering = periods.filter { !day.isBefore(it.start) && !day.isAfter(it.end) }
                covering.none { it.validated } || covering.any { !it.validated && it.hasRows }
            }.toList()
    }

    override fun hours(
        lineIds: Collection<UUID>,
        from: LocalDate,
        to: LocalDate,
    ): List<VerifiedHour> {
        if (lineIds.isEmpty()) return emptyList()
        share(from, to)
        return jdbc
            .sql(
                "SELECT r.contract_line_id, r.work_date, r.kind, sum(r.hours) AS hours FROM attendance_row r " +
                    "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                    "WHERE r.tenant_id = :tenant AND r.contract_line_id = ANY(:lines) AND r.work_date BETWEEN :from AND :to " +
                    "AND r.status = 'PRESENTE' AND p.novelty_status = 'VALIDADO' " +
                    "GROUP BY r.contract_line_id, r.work_date, r.kind ORDER BY r.contract_line_id, r.work_date, r.kind",
            ).param("tenant", TenantContext.require())
            .param("lines", SqlArrayValue("uuid", *lineIds.toTypedArray()))
            .param("from", from)
            .param("to", to)
            .query { rs, _ ->
                VerifiedHour(
                    contractLineId = rs.getObject("contract_line_id", UUID::class.java),
                    date = rs.getObject("work_date", LocalDate::class.java),
                    kind = AttendanceKind.valueOf(rs.getString("kind")),
                    hours = rs.getLong("hours"),
                )
            }.list()
    }

    /** The periods that cover a day of the range, held `FOR SHARE`, with whether each holds attendance rows. */
    private fun share(
        from: LocalDate,
        to: LocalDate,
    ): List<Covering> =
        jdbc
            .sql(
                "SELECT p.start_date, p.end_date, p.novelty_status, " +
                    "EXISTS (SELECT 1 FROM attendance_row r WHERE r.tenant_id = p.tenant_id AND r.period_id = p.id) AS has_rows " +
                    "FROM payroll_period p WHERE p.tenant_id = :tenant AND p.start_date <= :to AND p.end_date >= :from " +
                    "ORDER BY p.start_date, p.kind, p.id FOR SHARE OF p",
            ).param("tenant", TenantContext.require())
            .param("from", from)
            .param("to", to)
            .query { rs, _ ->
                Covering(
                    start = rs.getObject("start_date", LocalDate::class.java),
                    end = rs.getObject("end_date", LocalDate::class.java),
                    validated = rs.getString("novelty_status") == NoveltyStatus.VALIDADO.name,
                    hasRows = rs.getBoolean("has_rows"),
                )
            }.list()
}
