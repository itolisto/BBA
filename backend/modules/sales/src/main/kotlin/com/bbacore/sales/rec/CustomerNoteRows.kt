package com.bbacore.sales.rec

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/** A customer note as the receivable documents' readers see it (BR-SAL-017 as revised, BR-SAL-036). */
internal class NoteRow(
    val id: UUID,
    val number: String,
    val customerId: UUID,
    val kind: CustomerNoteKind,
    val status: CustomerNoteStatus,
    val noteDate: LocalDate,
    val dueDate: LocalDate?,
    val amount: Long,
    val entryId: UUID?,
    val receivableAccountId: UUID?,
) {
    /** A cargo is open to collection only while posted (BR-SAL-036). */
    val collectable: Boolean get() = kind == CustomerNoteKind.CARGO && status == CustomerNoteStatus.CONTABILIZADA
}

/**
 * Slice 15c (stage 1): a cargo as a receivable document. Locks in id order after the sales (every receipt and abono writer's order,
 * UseCase-SAL.md) and sums what its live receipts and live abonos collected, never stored (the database's `customer_note_holds` is the
 * backstop at commit). Joins the caller's transaction.
 */
@Component
internal class CustomerNoteRows(
    private val jdbc: JdbcClient,
) {
    /** The notes among [ids], `FOR NO KEY UPDATE` in id order; an id that is not a note of the tenant is missing. */
    fun lock(ids: Collection<UUID>): Map<UUID, NoteRow> = read(ids, lock = true)

    fun find(ids: Collection<UUID>): Map<UUID, NoteRow> = read(ids, lock = false)

    private fun read(
        ids: Collection<UUID>,
        lock: Boolean,
    ): Map<UUID, NoteRow> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, number, customer_id, kind, status, note_date, due_date, amount, entry_id, receivable_account_id " +
                    "FROM customer_note WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id" + if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                NoteRow(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    customerId = rs.getObject("customer_id", UUID::class.java),
                    kind = CustomerNoteKind.valueOf(rs.getString("kind")),
                    status = CustomerNoteStatus.valueOf(rs.getString("status")),
                    noteDate = rs.getObject("note_date", LocalDate::class.java),
                    dueDate = rs.getObject("due_date", LocalDate::class.java),
                    amount = rs.getLong("amount"),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    receivableAccountId = rs.getObject("receivable_account_id", UUID::class.java),
                )
            }.list()
            .associateBy { it.id }
    }

    /** The cents collected from each of the cargos [ids] by their posted receipts and posted abonos; one with none is missing. */
    fun collected(ids: Collection<UUID>): Map<UUID, Long> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT y.note_id, sum(y.amount) AS amount FROM (" +
                    "SELECT x.customer_note_id AS note_id, x.amount FROM receipt_application x " +
                    "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                    "WHERE x.tenant_id = :tenant AND x.customer_note_id = ANY(:ids) AND r.status = 'CONTABILIZADO' " +
                    "UNION ALL " +
                    "SELECT a.customer_note_id, a.amount FROM customer_note_application a " +
                    "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id " +
                    "WHERE a.tenant_id = :tenant AND a.customer_note_id = ANY(:ids) AND n.status = 'CONTABILIZADA') y " +
                    "GROUP BY y.note_id ORDER BY y.note_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("note_id", UUID::class.java) to rs.getLong("amount") }
            .list()
            .toMap()
    }
}
