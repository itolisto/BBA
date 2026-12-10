package com.bbacore.integrations.dte

import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * UC-INT-011: a row's lines from its XML in line order, each with the map's answer (BR-INT-009, BR-INT-010). Until stage 4 builds the
 * map (`dte_item_map`), a goods line answers `NO_MAP` and a service line `SERVICE_LINE`. Reads `dte_import_row_line` by its primary
 * key (tenant, row, line number): at most 200 lines, the whole list.
 */
@Service
internal class DteLineService(
    private val jdbc: JdbcClient,
    private val store: DteStore,
) {
    @Transactional(readOnly = true)
    fun lines(
        batchId: UUID,
        rowId: UUID,
        session: CurrentSession,
    ): DteRowLinesResponse {
        // E1: the items are inventory's, read with `product.read` too.
        if (IntPermissions.PRODUCT_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to IntPermissions.PRODUCT_READ))
        }
        val row = store.row(batchId, rowId, DteLock.NONE) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val items =
            jdbc
                .sql(
                    "SELECT line_no, description, unit, kind, quantity, total, vat, idp, other_tax FROM dte_import_row_line " +
                        "WHERE tenant_id = :tenant AND row_id = :row ORDER BY line_no",
                ).param("tenant", TenantContext.require())
                .param("row", row.id)
                .query { rs, _ ->
                    val kind = rs.getString("kind")
                    DteLineView(
                        lineNo = rs.getInt("line_no"),
                        description = rs.getString("description"),
                        unit = rs.getString("unit"),
                        kind = kind,
                        quantity = rs.getLong("quantity"),
                        total = rs.getLong("total"),
                        vat = rs.getLong("vat"),
                        idp = rs.getLong("idp"),
                        otherTax = rs.getLong("other_tax"),
                        map = null,
                        resolved = null,
                        issue = DteIssue(if (kind == SERVICE) SERVICE_LINE else NO_MAP),
                    )
                }.list()
        return DteRowLinesResponse(row.id, row.version, row.issuerNit, row.lineCount, items)
    }

    companion object {
        const val SERVICE = "S"
        const val SERVICE_LINE = "SERVICE_LINE"
        const val NO_MAP = "NO_MAP"
    }
}
