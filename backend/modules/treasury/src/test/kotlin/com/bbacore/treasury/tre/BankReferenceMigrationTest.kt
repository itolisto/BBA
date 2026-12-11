package com.bbacore.treasury.tre

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-TRE-007-13: slice 14b stage 1's migration `V20261211130000__tre_bank_reference` claims every live document's bank reference in
 * the registry (BR-TRE-018), in every company and in document order: a voided own cheque keeps its number, a transfer claims on both
 * accounts, a rejected, voided or legacy-transfer payment, a voided movement and a voided or cheque receipt claim nothing, and a later
 * duplicate of a claimed key is left unclaimed. It restores FORCE on the five documents' tables and leaves the registry forced and
 * guarded. On a scratch database migrated to the version before.
 */
class BankReferenceMigrationTest {
    @Test
    fun `TC-TRE-007-13 the backfill claims each live reference once`() {
        val url = PostgresTestContainer.scratchDatabase("bba_tre_007_13_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        val ba = UUID.randomUUID()
        val bb = UUID.randomUUID()
        val other = UUID.randomUUID()
        val names = mapOf(ba to "BA", bb to "BB", other to "OTHER")
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the schema before held them; the guards and the foreign keys are not under test here.
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$a', 'Uno'), ('$b', 'Dos')")
            connection.run(bankAccount(a, ba, "1001"))
            connection.run(bankAccount(a, bb, "1002"))
            connection.run(bankAccount(b, other, "2001"))
            connection.run(movement(a, "M1", "DEPOSITO", ba, null, "DEP-1", "REGISTRADO", minute = 1))
            connection.run(receipt(a, "REC-2026-000001", "DEPOSITO", ba, "dep-1", "CONTABILIZADO", minute = 2))
            connection.run(movement(a, "M2", "TRANSFERENCIA", ba, bb, "TR-1", "REGISTRADO", minute = 3))
            connection.run(movement(a, "M3", "DEPOSITO", ba, null, "DEP-2", "ANULADO", minute = 4))
            connection.run(payment(a, "PAG-2026-000001", "CHEQUE", ba, "00123", "ANULADO", minute = 5))
            connection.run(payment(a, "PAG-2026-000002", "ACH", ba, "ACH-1", "RECHAZADO", minute = 6))
            connection.run(payment(a, "PAG-2026-000003", "ELECTRONICO", ba, "E 1", "CONTABILIZADO", minute = 7))
            connection.run(payment(a, "PAG-2026-000004", "TRANSFERENCIA", ba, "T-1", "CONTABILIZADO", minute = 8))
            connection.run(receipt(a, "REC-2026-000002", "TRANSFERENCIA", ba, "T-9", "ANULADO", minute = 9))
            connection.run(receipt(a, "REC-2026-000003", "CHEQUE", ba, "77", "CONTABILIZADO", minute = 10))
            // Another company's same key: the backfill reaches every company (FORCE lifted).
            connection.run(movement(b, "M1", "DEPOSITO", other, null, "DEP-1", "REGISTRADO", minute = 1))
            connection.commit()
        }

        PostgresTestContainer.migrate(url)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            fun claims(tenant: UUID) =
                connection
                    .rows(
                        "SELECT r.bank_account_id::text, r.voucher_kind, r.reference_key, r.document_type, " +
                            "coalesce(m.concept, p.number, c.number) AS document FROM bank_reference r " +
                            "LEFT JOIN bank_movement m ON m.tenant_id = r.tenant_id AND m.id = r.document_id " +
                            "LEFT JOIN supplier_payment p ON p.tenant_id = r.tenant_id AND p.id = r.document_id " +
                            "LEFT JOIN receipt c ON c.tenant_id = r.tenant_id AND c.id = r.document_id " +
                            "WHERE r.tenant_id = '$tenant' AND r.released_at IS NULL",
                    ).map { "${names.getValue(UUID.fromString(it[0]))}:${it[1]}:${it[2]}:${it[3]}:${it[4]}" }
                    .sorted()
            assertEquals(
                listOf(
                    "BA:CHEQUE:123:SUPPLIER_PAYMENT:PAG-2026-000001",
                    "BA:DEPOSITO:DEP-1:BANK_MOVEMENT:M1",
                    "BA:ELECTRONICO:E1:SUPPLIER_PAYMENT:PAG-2026-000003",
                    "BA:TRANSFERENCIA:TR-1:BANK_MOVEMENT:M2",
                    "BB:TRANSFERENCIA:TR-1:BANK_MOVEMENT:M2",
                ),
                claims(a),
                "the live documents' references, the receipt's later duplicate unclaimed",
            )
            assertEquals(listOf("OTHER:DEPOSITO:DEP-1:BANK_MOVEMENT:M1"), claims(b), "another company")
            assertEquals(
                listOf(
                    "bank_movement true",
                    "bank_reference true",
                    "cash_deposit true",
                    "receipt true",
                    "sat_payment true",
                    "supplier_payment true",
                ),
                connection
                    .rows(
                        "SELECT relname, relforcerowsecurity::text FROM pg_class WHERE relname IN ('bank_movement', 'bank_reference', " +
                            "'cash_deposit', 'receipt', 'sat_payment', 'supplier_payment') AND relkind = 'r' ORDER BY relname",
                    ).map { "${it[0]} ${it[1]}" },
                "FORCE restored on the documents' tables and set on the registry",
            )
            assertEquals(
                listOf("bank_reference_guard_tg O"),
                connection
                    .rows(
                        "SELECT t.tgname, t.tgenabled::text FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid " +
                            "WHERE c.relname = 'bank_reference' AND t.tgname = 'bank_reference_guard_tg'",
                    ).map { "${it[0]} ${it[1]}" },
                "the registry's guard installed after the rows",
            )
        }
    }

    private fun bankAccount(
        tenant: UUID,
        id: UUID,
        number: String,
    ) = "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id) VALUES " +
        "('$id', '$tenant', 'Cuenta $number', 'Banco', 'MONETARIA', '$number', '${UUID.randomUUID()}')"

    /** A movement as the schema before held it; [concept] names it in the assertions. */
    private fun movement(
        tenant: UUID,
        concept: String,
        kind: String,
        bank: UUID,
        destination: UUID?,
        reference: String,
        status: String,
        minute: Int,
    ): String {
        val counterpart = if (destination == null) "'${UUID.randomUUID()}'" else "NULL"
        val void = if (status == "ANULADO") "'Error', now(), '${UUID.randomUUID()}'" else "NULL, NULL, NULL"
        return "INSERT INTO bank_movement (id, tenant_id, kind, bank_account_id, destination_bank_account_id, counterpart_account_id, " +
            "movement_date, amount, bank_reference, concept, status, entry_id, void_reason, voided_at, voided_by, created_at, " +
            "created_by) VALUES ('${UUID.randomUUID()}', '$tenant', '$kind', '$bank', ${destination?.let { "'$it'" } ?: "NULL"}, " +
            "$counterpart, DATE '2026-12-01', 1000, '$reference', '$concept', '$status', '${UUID.randomUUID()}', $void, " +
            "${at(minute)}, '${UUID.randomUUID()}')"
    }

    private fun payment(
        tenant: UUID,
        number: String,
        method: String,
        bank: UUID,
        reference: String,
        status: String,
        minute: Int,
    ): String {
        val entry = if (status in setOf("CONTABILIZADO", "ANULADO")) "'${UUID.randomUUID()}'" else "NULL"
        val void = if (status == "ANULADO") "'Error', now(), '${UUID.randomUUID()}'" else "NULL, NULL, NULL"
        return "INSERT INTO supplier_payment (id, tenant_id, number, supplier_id, bank_account_id, bank_ledger_account_id, method, " +
            "reference, payment_date, total, line_count, status, current_round_id, entry_id, void_reason, voided_at, voided_by, " +
            "created_at, created_by) VALUES ('${UUID.randomUUID()}', '$tenant', '$number', '${UUID.randomUUID()}', '$bank', " +
            "'${UUID.randomUUID()}', '$method', '$reference', DATE '2026-12-01', 1000, 1, '$status', '${UUID.randomUUID()}', $entry, " +
            "$void, ${at(minute)}, '${UUID.randomUUID()}')"
    }

    private fun receipt(
        tenant: UUID,
        number: String,
        form: String,
        bank: UUID,
        reference: String,
        status: String,
        minute: Int,
    ): String {
        val void = if (status == "ANULADO") "'Error', now(), '${UUID.randomUUID()}'" else "NULL, NULL, NULL"
        return "INSERT INTO receipt (id, tenant_id, number, customer_id, receipt_date, form, bank_account_id, debit_account_id, " +
            "reference, amount, application_count, status, entry_id, void_reason, voided_at, voided_by, created_at, created_by) " +
            "VALUES ('${UUID.randomUUID()}', '$tenant', '$number', '${UUID.randomUUID()}', DATE '2026-12-01', '$form', '$bank', " +
            "'${UUID.randomUUID()}', '$reference', 1000, 1, '$status', '${UUID.randomUUID()}', $void, ${at(minute)}, " +
            "'${UUID.randomUUID()}')"
    }

    private fun at(minute: Int) = "TIMESTAMPTZ '2026-12-01 10:00:00+00' + interval '$minute minutes'"

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.rows(sql: String): List<List<String>> =
        createStatement().use { st ->
            st.executeQuery(sql).use { rs ->
                val columns = rs.metaData.columnCount
                generateSequence { if (rs.next()) (1..columns).map { rs.getString(it) } else null }.toList()
            }
        }

    private companion object {
        /** The migration before the registry: 15b's last. */
        const val BEFORE = "20261211110600"
    }
}
