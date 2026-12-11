package com.bbacore.integrations.dte

import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.api.PurchasableProduct
import com.bbacore.purchasing.api.PurchasableProducts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** One line of a row's XML as stored (`dte_import_row_line`). */
private data class StoredLine(
    val lineNo: Int,
    val description: String,
    val unit: String,
    val kind: String,
    val quantity: Long,
    val total: Long,
    val vat: Long,
    val idp: Long,
    val otherTax: Long,
)

/**
 * UC-INT-011: a row's lines from its XML in line order, each with the map's answer (BR-INT-009, BR-INT-010). Reads
 * `dte_import_row_line` by its primary key (tenant, row, line number), at most 200 lines, the whole list; the equivalences of the
 * goods lines' keys under the row's issuer in one statement (`dte_item_map_key_uq`), and their items through
 * `purchasing.api.PurchasableProducts` in one more. A read: no lock.
 */
@Service
internal class DteLineService(
    private val jdbc: JdbcClient,
    private val store: DteStore,
    private val map: DteItemMapService,
    private val products: PurchasableProducts,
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
        val lines =
            jdbc
                .sql(
                    "SELECT line_no, description, unit, kind, quantity, total, vat, idp, other_tax FROM dte_import_row_line " +
                        "WHERE tenant_id = :tenant AND row_id = :row ORDER BY line_no",
                ).param("tenant", TenantContext.require())
                .param("row", row.id)
                .query { rs, _ ->
                    StoredLine(
                        lineNo = rs.getInt("line_no"),
                        description = rs.getString("description"),
                        unit = rs.getString("unit"),
                        kind = rs.getString("kind"),
                        quantity = rs.getLong("quantity"),
                        total = rs.getLong("total"),
                        vat = rs.getLong("vat"),
                        idp = rs.getLong("idp"),
                        otherTax = rs.getLong("other_tax"),
                    )
                }.list()
        val keys = lines.associate { it.lineNo to if (it.kind == DteItemKeys.GOOD) DteItemKeys.lineKey(it.description, it.unit) else null }
        val found = map.equivalences(row.issuerNit, keys.values.filterNotNull())
        val items = products.find(found.values.map { it.productId }.toSet())
        val views =
            lines.map { line ->
                val equivalence = keys[line.lineNo]?.let { found[it] }
                val product = equivalence?.let { items[it.productId] }
                val answer = resolve(line, equivalence, product)
                DteLineView(
                    lineNo = line.lineNo,
                    description = line.description,
                    unit = line.unit,
                    kind = line.kind,
                    quantity = line.quantity,
                    total = line.total,
                    vat = line.vat,
                    idp = line.idp,
                    otherTax = line.otherTax,
                    map =
                        if (equivalence != null && product != null) {
                            DteLineMap(
                                id = equivalence.id,
                                version = equivalence.version,
                                product = DteMapProduct(product.id, product.code, product.name, product.unit),
                                factor = equivalence.factor,
                            )
                        } else {
                            null
                        },
                    resolved = answer.first,
                    issue = answer.second,
                )
            }
        return DteRowLinesResponse(row.id, row.version, row.issuerNit, row.lineCount, views)
    }

    /** BR-INT-010: a line's base quantity and price per base unit, or why it has none. */
    private fun resolve(
        line: StoredLine,
        equivalence: StoredItemMap?,
        product: PurchasableProduct?,
    ): Pair<DteLineResolved?, DteIssue?> {
        if (line.kind != DteItemKeys.GOOD) return null to DteIssue(SERVICE_LINE)
        if (equivalence == null || product == null) return null to DteIssue(NO_MAP)
        product.unavailable?.let { return null to DteIssue(PRODUCT_NOT_AVAILABLE, mapOf("reason" to it)) }
        val base =
            runCatching { Math.multiplyExact(line.quantity, equivalence.factor) }
                .getOrNull()
                ?.takeIf { it in 1..MAX_BASE_QUANTITY }
                ?: return null to DteIssue(QUANTITY_OUT_OF_RANGE)
        // The price per base unit in whole cents: (total - IDP) × 1000 / base (the base in thousandths), exact or not at all. Since slice
        // 17-rest stage 5 (BR-TAX-030) a fuel line's IDP is the invoice's, outside its lines and the IVA base.
        val net = line.total - line.idp
        if (net < 1) return null to DteIssue(PRICE_NOT_EXACT)
        val scaled = net * THOUSAND
        if (scaled % base != 0L) return null to DteIssue(PRICE_NOT_EXACT)
        return DteLineResolved(product.id, base, scaled / base) to null
    }

    companion object {
        const val SERVICE_LINE = "SERVICE_LINE"
        const val NO_MAP = "NO_MAP"
        const val PRODUCT_NOT_AVAILABLE = "PRODUCT_NOT_AVAILABLE"
        const val QUANTITY_OUT_OF_RANGE = "QUANTITY_OUT_OF_RANGE"
        const val PRICE_NOT_EXACT = "PRICE_NOT_EXACT"
        const val MAX_BASE_QUANTITY = 999_999_999_999L
        private const val THOUSAND = 1000L
    }
}
