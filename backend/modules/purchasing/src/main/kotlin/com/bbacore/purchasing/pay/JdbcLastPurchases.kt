package com.bbacore.purchasing.pay

import com.bbacore.inventory.api.LastPurchase
import com.bbacore.inventory.api.LastPurchases
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.pur.PurPermissions
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * BR-INV-028: each product's last net purchase, the lines UC-INV-015 lists (a live, `CONTABILIZADA`, invoice's inventory line; an
 * invoice waiting for the authorisation of its differences, rejected, discarded or voided is not a purchase), the latest by invoice
 * date, then CMP number, then line number. `quantity` is in base units since slice 12c (a presentation's line keeps it so), so the
 * base per unit is the cost per base unit, as the stock entry values it. One statement through `supplier_invoice_line_product_idx`:
 * it reads every posted inventory line of each product asked, so its cost grows with each product's purchase history, and the
 * callers ask for one page (UC-INV-023, at most 200) or one batch (at most 500) at a time ([MAX_PRODUCTS]).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcLastPurchases(
    private val jdbc: JdbcClient,
) : LastPurchases {
    override fun of(
        productIds: Collection<UUID>,
        permissions: Set<String>,
    ): Map<UUID, LastPurchase> {
        if (productIds.isEmpty()) return emptyMap()
        // The invoice's number and the supplier's name are purchasing's data: shown with UC-INV-015's code only.
        val reveal = PurPermissions.SUPPLIER_INVOICE_READ in permissions
        require(productIds.size <= MAX_PRODUCTS) { "at most $MAX_PRODUCTS products a read" }
        return jdbc
            .sql(
                "SELECT DISTINCT ON (l.product_id) l.product_id, i.invoice_date, i.number, i.supplier_name, l.base, l.quantity " +
                    "FROM supplier_invoice_line l JOIN supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id " +
                    "WHERE l.tenant_id = :tenant AND l.product_id = ANY(:ids) AND l.kind = 'INVENTARIO' AND l.quantity > 0 " +
                    "AND i.status = 'CONTABILIZADA' " +
                    "ORDER BY l.product_id, i.invoice_date DESC, i.number DESC, l.line_no DESC",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *productIds.distinct().toTypedArray()))
            .query { rs, _ ->
                LastPurchase(
                    productId = rs.getObject("product_id", UUID::class.java),
                    unitCost = ProductPurchaseService.unitCost(rs.getLong("base"), rs.getLong("quantity")),
                    date = rs.getObject("invoice_date", LocalDate::class.java),
                    invoiceNumber = if (reveal) rs.getString("number") else null,
                    supplierName = if (reveal) rs.getString("supplier_name") else null,
                )
            }.list()
            .associateBy { it.productId }
    }

    private companion object {
        const val MAX_PRODUCTS = 500
    }
}
