package com.bbacore.inventory.inv

import com.bbacore.inventory.api.ProductRef
import com.bbacore.inventory.api.Products
import com.bbacore.inventory.api.productNotForSale
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcProducts(
    private val jdbc: JdbcClient,
) : Products {
    override fun find(
        ids: Collection<UUID>,
        forShare: Boolean,
    ): Map<UUID, ProductRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, code, name, unit, kind, active, purchasable, sellable FROM product WHERE tenant_id = :tenant " +
                    "AND id IN (:ids) ORDER BY id" +
                    if (forShare) " FOR SHARE" else "",
            ).param("tenant", TenantContext.require())
            .param("ids", ids.toSet())
            .query { rs, _ ->
                ProductRef(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("unit"),
                    rs.getString("kind"),
                    rs.getBoolean("active"),
                    rs.getBoolean("purchasable"),
                    rs.getBoolean("sellable"),
                )
            }.list()
            .associateBy { it.id }
    }

    override fun shareServices(ids: Collection<UUID>) {
        if (ids.isEmpty()) return
        val changed =
            jdbc
                .sql("SELECT code, kind, sellable FROM product WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id FOR SHARE")
                .param("tenant", TenantContext.require())
                .param("ids", ids.toSet())
                .query { rs, _ -> Triple(rs.getString("code"), rs.getString("kind"), rs.getBoolean("sellable")) }
                .list()
        changed.firstOrNull { it.second != ProductKind.SERVICIO.name }?.let {
            throw ApiException(InvErrorCode.INV_PRODUCT_KIND_CHANGED, mapOf("product" to it.first))
        }
        changed.firstOrNull { !it.third }?.let { throw productNotForSale(it.first) } // BR-INV-017, under the lock
    }

    override fun tierPrices(quantities: List<Pair<UUID, Long>>): List<Long?> {
        if (quantities.isEmpty()) return emptyList()
        val tiers =
            jdbc
                .sql(
                    "SELECT product_id, from_quantity, unit_price FROM product_price_tier WHERE tenant_id = :tenant " +
                        "AND product_id IN (:ids) ORDER BY product_id, from_quantity",
                ).param("tenant", TenantContext.require())
                .param("ids", quantities.map { it.first }.toSet())
                .query {
                    rs,
                    _,
                    ->
                    rs.getObject("product_id", UUID::class.java) to (rs.getLong("from_quantity") to rs.getLong("unit_price"))
                }.list()
                .groupBy({ it.first }, { it.second })
        return quantities.map { (product, quantity) -> tiers[product]?.lastOrNull { it.first <= quantity }?.second }
    }
}
