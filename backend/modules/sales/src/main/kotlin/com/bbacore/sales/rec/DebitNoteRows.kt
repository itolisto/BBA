package com.bbacore.sales.rec

import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.sales.sal.FelStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/** A debit note (NDV) as the receipts and the receivable readers see it (BR-SAL-041, slice 15d stage 5). */
internal class DebitNoteRow(
    val id: UUID,
    val number: String,
    val customerId: UUID,
    val type: String,
    val status: String,
    val felStatus: FelStatus?,
    val noteDate: LocalDate,
    val dueDate: LocalDate?,
    val total: Long,
    val entryId: UUID?,
    val receivableAccountId: UUID?,
) {
    /** A debit note is open to collection only while authorised and certified (BR-SAL-041), as a sale is (BR-SAL-011). */
    val collectable: Boolean
        get() = type == "NDV" && status == "AUTORIZADA" && felStatus == FelStatus.CERTIFICADO
}

/**
 * Slice 15d stage 5: a debit note as a receivable document. Locked in id order BEFORE the sales (every receipt writer's order, so a
 * debit note's authorisation, which takes the note first, never meets a receipt the other way round; UseCase-SAL.md, "Lock order"),
 * its collections summed on each read and never stored (the database's `sale_note_holds` is the backstop at commit). Joins the
 * caller's transaction.
 */
@Component
internal class DebitNoteRows(
    private val jdbc: JdbcClient,
) {
    /** The notes among [ids], `FOR NO KEY UPDATE` in id order; an id that is not a note of the tenant is missing. */
    fun lock(ids: Collection<UUID>): Map<UUID, DebitNoteRow> = read(ids, lock = true)

    fun find(ids: Collection<UUID>): Map<UUID, DebitNoteRow> = read(ids, lock = false)

    private fun read(
        ids: Collection<UUID>,
        lock: Boolean,
    ): Map<UUID, DebitNoteRow> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, number, customer_id, type, status, fel_status, note_date, due_date, total, entry_id, receivable_account_id " +
                    "FROM sale_note WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id" + if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                DebitNoteRow(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    customerId = rs.getObject("customer_id", UUID::class.java),
                    type = rs.getString("type"),
                    status = rs.getString("status"),
                    felStatus = rs.getString("fel_status")?.let { FelStatus.valueOf(it) },
                    noteDate = rs.getObject("note_date", LocalDate::class.java),
                    dueDate = rs.getObject("due_date", LocalDate::class.java),
                    total = rs.getLong("total"),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    receivableAccountId = rs.getObject("receivable_account_id", UUID::class.java),
                )
            }.list()
            .associateBy { it.id }
    }

    /** The cents collected from each of the debit notes [ids] by their posted receipts; one with none is missing. */
    fun collected(ids: Collection<UUID>): Map<UUID, Long> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT x.sale_note_id, sum(x.amount) AS amount FROM receipt_application x " +
                    "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                    "WHERE x.tenant_id = :tenant AND x.sale_note_id = ANY(:ids) AND r.status = 'CONTABILIZADO' " +
                    "GROUP BY x.sale_note_id ORDER BY x.sale_note_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("sale_note_id", UUID::class.java) to rs.getLong("amount") }
            .list()
            .toMap()
    }
}
