package com.bbacore.integrations.dte

import com.bbacore.integrations.api.DteBatchSummary
import com.bbacore.integrations.api.ReceivedDteBatches
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** `integrations.api.ReceivedDteBatches` (slice 23c): the newest batches by import time. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class LatestDteBatches(
    private val jdbc: JdbcClient,
) : ReceivedDteBatches {
    override fun latest(limit: Int): List<DteBatchSummary> =
        jdbc
            .sql(
                "SELECT id, created_at, source, file_name, row_count, date_from, date_to FROM dte_import_batch " +
                    "WHERE tenant_id = :tenant ORDER BY created_at DESC, id DESC LIMIT :limit",
            ).param("tenant", TenantContext.require())
            .param("limit", limit)
            .query { rs, _ ->
                DteBatchSummary(
                    batchId = rs.getObject("id", UUID::class.java),
                    importedAt = rs.instant("created_at"),
                    source = rs.getString("source"),
                    fileName = rs.getString("file_name"),
                    rowCount = rs.getInt("row_count"),
                    dateFrom = rs.getObject("date_from", LocalDate::class.java),
                    dateTo = rs.getObject("date_to", LocalDate::class.java),
                )
            }.list()
}
