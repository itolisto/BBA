package com.bbacore.sales.sal

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * UC-SAL-004 (BR-SAL-009): the money on a sale as its void sees it. Posted receipts that withheld no IVA do not stop a void: what they
 * applied is moved to what is owed to the customer. A posted receipt that withheld IVA, or a posted abono, is voided first. Never
 * stored; under the sale's lock, which every receipt writer takes first, the figures are exact.
 */
@Component
internal class SaleVoidMoney(
    private val jdbc: JdbcClient,
) {
    /** The posted receipts and abonos of each of [saleIds]; a sale with none is missing. */
    fun of(saleIds: Collection<UUID>): Map<UUID, VoidMoney> {
        if (saleIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT y.sale_id, sum(y.received) AS received, sum(y.withheld) AS withheld, sum(y.abonos) AS abonos FROM (" +
                    "SELECT x.sale_id, x.amount AS received, x.vat_withheld AS withheld, 0 AS abonos FROM receipt_application x " +
                    "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                    "WHERE x.tenant_id = :tenant AND x.sale_id = ANY(:ids) AND r.status = 'CONTABILIZADO' " +
                    "UNION ALL " +
                    "SELECT a.sale_id, 0, 0, a.amount FROM customer_note_application a " +
                    "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id " +
                    "WHERE a.tenant_id = :tenant AND a.sale_id = ANY(:ids) AND n.status = 'CONTABILIZADA') y " +
                    "GROUP BY y.sale_id ORDER BY y.sale_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *saleIds.distinct().toTypedArray()))
            .query { rs, _ ->
                rs.getObject("sale_id", UUID::class.java) to
                    VoidMoney(rs.getLong("received"), rs.getLong("withheld"), rs.getLong("abonos"))
            }.list()
            .toMap()
    }

    /** The posted receipts applied to [saleId], each with what it applies to this sale: the transfers its void makes. */
    fun liveReceipts(saleId: UUID): List<LiveReceipt> =
        jdbc
            .sql(
                "SELECT r.id, r.number, r.entry_id, x.amount FROM receipt_application x " +
                    "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                    "WHERE x.tenant_id = :tenant AND x.sale_id = :sale AND r.status = 'CONTABILIZADO' ORDER BY r.number, r.id",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .query { rs, _ ->
                LiveReceipt(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    amount = rs.getLong("amount"),
                )
            }.list()
}

/** What applies to a sale: [received] by its posted receipts, IVA withheld included ([withheld]), and by its posted [abonos]. */
internal class VoidMoney(
    val received: Long,
    val withheld: Long,
    val abonos: Long,
) {
    /** What has to be voided before the sale can be, or null. */
    val blockedBy: VoidBlock?
        get() =
            when {
                withheld > 0 -> VoidBlock.VAT_WITHHELD
                abonos > 0 -> VoidBlock.ABONO
                else -> null
            }
}

/** UC-SAL-004 E6, `params.reason`: what keeps a collected sale from being voided. */
internal enum class VoidBlock { VAT_WITHHELD, ABONO }

/** A posted receipt that applies [amount] to a sale, and its entry. */
internal class LiveReceipt(
    val id: UUID,
    val number: String,
    val entryId: UUID,
    val amount: Long,
)
