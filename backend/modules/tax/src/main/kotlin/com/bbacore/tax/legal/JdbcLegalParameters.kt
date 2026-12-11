package com.bbacore.tax.legal

import com.bbacore.tax.api.LegalParameter
import com.bbacore.tax.api.LegalParameters
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.sql.Date
import java.sql.ResultSet
import java.time.LocalDate

/**
 * [LegalParameters] over `legal_parameter` (ADR-0012 as amended): a shared table without RLS, read by its primary key
 * `(key, valid_from)`. Joins the caller's transaction; a read-only one of its own otherwise.
 */
@Component
@Transactional(readOnly = true)
internal class JdbcLegalParameters(
    private val jdbc: JdbcClient,
) : LegalParameters {
    override fun find(
        key: String,
        date: LocalDate,
    ): LegalParameter? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM legal_parameter WHERE key = :key AND valid_from <= :date " +
                    "AND (valid_to IS NULL OR valid_to >= :date) ORDER BY valid_from DESC LIMIT 1",
            ).param("key", key)
            .param("date", Date.valueOf(date))
            .query { rs, _ -> rowOf(rs) }
            .optional()
            .orElse(null)

    override fun inForce(date: LocalDate): List<LegalParameter> =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM legal_parameter WHERE valid_from <= :date AND (valid_to IS NULL OR valid_to >= :date) " +
                    "ORDER BY key, valid_from",
            ).param("date", Date.valueOf(date))
            .query { rs, _ -> rowOf(rs) }
            .list()

    private fun rowOf(rs: ResultSet): LegalParameter =
        LegalParameter(
            key = rs.getString("key"),
            validFrom = rs.getDate("valid_from").toLocalDate(),
            validTo = rs.getDate("valid_to")?.toLocalDate(),
            value = rs.getLong("value"),
            unit = rs.getString("unit"),
            ruleId = rs.getString("rule_id"),
            citation = rs.getString("citation"),
            review = rs.getString("review"),
            reviewedBy = rs.getString("reviewed_by"),
            reviewedOn = rs.getDate("reviewed_on")?.toLocalDate(),
        )

    private companion object {
        const val COLUMNS = "key, valid_from, valid_to, value, unit, rule_id, citation, review, reviewed_by, reviewed_on"
    }
}
