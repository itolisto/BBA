package com.bbacore.sales.rec

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/** A cheque receipt whose funds treasury has not confirmed (BR-SAL-053). */
internal data class WaitingCheque(
    val id: UUID,
    val number: String,
)

/**
 * What the posted (`CONTABILIZADO`) receipts applied to one sale brought, in cents. The IVA the customer withheld is apart: it is
 * not money received. A voided or returned receipt brought nothing.
 */
internal data class ReceivedMoney(
    /** The money received: the applications less their withholdings. */
    val received: Long,
    /** [received] less the cheques not confirmed: what may be counted as money of the company's (BR-SAL-053). */
    val confirmed: Long,
    /** The IVA withheld, whatever the receipt's form and confirmation. */
    val withheld: Long,
    /** The cheque receipts waiting for confirmation, by number then id. */
    val waiting: List<WaitingCheque>,
    /** The latest day a confirmed cheque's funds were released, or null with none: what pays them back is dated on or after it. */
    val latestFundsReleasedOn: LocalDate?,
    /** Who confirmed the cheques counted in [confirmed] (V344:Q3h: none of them approves what pays the money back). */
    val confirmedBy: Set<UUID>,
)

/**
 * BR-SAL-053: the money of a sale, its cheques confirmed or not. Never stored: summed on each read through
 * `receipt_application_sale_idx` joined to the receipts by primary key, as `sales.sal.SaleCollections`. Joins the caller's
 * transaction; under the sale's lock (every receipt writer and a confirmation take it first) the figures are exact.
 */
@Component
internal class SaleMoneyReceived(
    private val jdbc: JdbcClient,
) {
    private class Line(
        val saleId: UUID,
        val receiptId: UUID,
        val number: String,
        val money: Long,
        val withheld: Long,
        val cheque: Boolean,
        val releasedOn: LocalDate?,
        val confirmedBy: UUID?,
    )

    /** The money of each of [saleIds] that a posted receipt applies to; a sale with none is missing. */
    fun of(saleIds: Collection<UUID>): Map<UUID, ReceivedMoney> {
        if (saleIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT x.sale_id, r.id, r.number, x.amount - x.vat_withheld AS money, x.vat_withheld, r.form = 'CHEQUE' AS cheque, " +
                    "r.funds_released_on, r.funds_confirmed_by FROM receipt_application x " +
                    "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                    "WHERE x.tenant_id = :tenant AND x.sale_id = ANY(:ids) AND r.status = 'CONTABILIZADO' " +
                    "ORDER BY x.sale_id, r.number, r.id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *saleIds.distinct().toTypedArray()))
            .query { rs, _ ->
                Line(
                    saleId = rs.getObject("sale_id", UUID::class.java),
                    receiptId = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    money = rs.getLong("money"),
                    withheld = rs.getLong("vat_withheld"),
                    cheque = rs.getBoolean("cheque"),
                    releasedOn = rs.getObject("funds_released_on", LocalDate::class.java),
                    confirmedBy = rs.getObject("funds_confirmed_by", UUID::class.java),
                )
            }.list()
            .groupBy { it.saleId }
            .mapValues { (_, lines) ->
                val waiting = lines.filter { it.cheque && it.releasedOn == null }
                ReceivedMoney(
                    received = lines.sumOf { it.money },
                    confirmed = lines.sumOf { it.money } - waiting.sumOf { it.money },
                    withheld = lines.sumOf { it.withheld },
                    waiting = waiting.map { WaitingCheque(it.receiptId, it.number) },
                    latestFundsReleasedOn = lines.mapNotNull { it.releasedOn }.maxOrNull(),
                    confirmedBy = lines.mapNotNull { it.confirmedBy }.toSet(),
                )
            }
    }
}
