package com.bbacore.numbering

import com.bbacore.numbering.api.NumberSequences
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
internal class JdbcNumberSequences(
    private val jdbc: JdbcClient,
) : NumberSequences {
    // MANDATORY: a counter moved outside the transaction of its document would survive a rollback and leave a gap.
    @Transactional(propagation = Propagation.MANDATORY)
    override fun next(
        type: String,
        year: Int,
    ): String {
        require(type in SERIES_TYPES) { "not a series type: $type" }
        // One atomic statement: the first number of a type and year creates the row at 1, every other adds one. The
        // database refuses any other change to a counter (trigger `number_sequence_step`).
        val value =
            jdbc
                .sql(
                    """
                    INSERT INTO number_sequence (tenant_id, type, year, last_value)
                    VALUES (:tenant, :type, :year, 1)
                    ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1
                    RETURNING last_value
                    """.trimIndent(),
                ).param("tenant", TenantContext.require())
                .param("type", type)
                .param("year", year)
                .query(Long::class.java)
                .single()
        return formatNumber(type, year, value)
    }

    @Transactional(readOnly = true)
    override fun peek(
        type: String,
        year: Int,
    ): String {
        require(type in SERIES_TYPES) { "not a series type: $type" }
        val last =
            jdbc
                .sql("SELECT last_value FROM number_sequence WHERE tenant_id = :tenant AND type = :type AND year = :year")
                .param("tenant", TenantContext.require())
                .param("type", type)
                .param("year", year)
                .query(Long::class.java)
                .optional()
                .orElse(0L)
        return formatNumber(type, year, last + 1)
    }
}
