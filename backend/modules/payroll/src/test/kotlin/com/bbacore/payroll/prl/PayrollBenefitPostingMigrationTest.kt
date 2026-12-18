package com.bbacore.payroll.prl

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * Slice P4 of T-PRL, `V20261214580200__prl_benefit_posting` (BR-PRL-050, BR-PRL-036 rev., BR-JRN-014). The database proves the payment's
 * entry for every writer: an application is PAGADA only with its own entry EG, the bank credit and the provision debit on the file's
 * dimensions, and ANULADA only once the entry is voided; an entry naming an application is that application's. The run lines accept the
 * netted application's negative line. Run on a scratch database migrated whole, as the superuser; the fixtures that need no guard are
 * written with `session_replication_role = replica`. Test names start with `P4 db:`.
 */
class PayrollBenefitPostingMigrationTest {
    private class Company(
        val tenant: UUID = UUID.randomUUID(),
        val file: UUID = UUID.randomUUID(),
        val partner: UUID = UUID.randomUUID(),
        val bank: UUID = UUID.randomUUID(),
        val otherBank: UUID = UUID.randomUUID(),
        val branch: UUID = UUID.randomUUID(),
        val provision: UUID = UUID.randomUUID(),
        val otherAccount: UUID = UUID.randomUUID(),
        val recorder: UUID = UUID.randomUUID(),
        val approver: UUID = UUID.randomUUID(),
        val payer: UUID = UUID.randomUUID(),
    )

    @Test
    fun `P4 db - the netted application is the one negative line a run keeps in its gross`() {
        val co = company()
        PostgresTestContainer.superuserConnection(url).use { db ->
            db.autoCommit = false
            db.run("SET LOCAL session_replication_role = replica")
            val run = UUID.randomUUID()
            assertNull(db.refused(line(co, run, 1, "APLICACION_NETEADA", -30_000)), "a netted application is a negative line")
            assertNotNull(db.refused(line(co, run, 2, "APLICACION_NETEADA", 30_000)), "never positive")
            assertTrue(db.refused(line(co, run, 3, "AGUINALDO_PAGO", -30_000))!!.contains("payroll_run_line_sign_ck"))
            assertTrue(db.refused(line(co, run, 4, "AUSENCIA", 5_000))!!.contains("payroll_run_line_sign_ck"))
            assertNull(db.refused(line(co, run, 5, "AUSENCIA", -5_000)), "the absence stays the other negative concept")
            assertNull(db.refused(line(co, run, 6, "AGUINALDO_PAGO", 100_000)))
            db.rollback()
        }
    }

    @Test
    fun `P4 db - a paid application has its own entry, its two lines and its provision account`() {
        val co = company()
        PostgresTestContainer.superuserConnection(url).use { db ->
            val id = authorised(db, co)
            // No entry at all, or another document's entry: refused at the payment's commit.
            assertTrue(pay(db, co, id).refusedWith { it.skipEntry = true }!!.isNotBlank())
            assertTrue(pay(db, co, id).refusedWith { it.document = UUID.randomUUID() }!!.isNotBlank(), "another document's entry")
            assertTrue(pay(db, co, id).refusedWith { it.total = 49_999 }!!.contains("its own EG"), "an entry of another amount")
            assertTrue(pay(db, co, id).refusedWith { it.date = "2026-12-12" }!!.contains("its own EG"), "an entry of another date")
            assertTrue(pay(db, co, id).refusedWith { it.debitAccount = co.otherAccount }!!.contains("provision account"), "the role")
            assertTrue(pay(db, co, id).refusedWith { it.creditAccount = co.otherAccount }!!.contains("bank account"), "the bank's line")
            assertTrue(pay(db, co, id).refusedWith { it.creditDimension = true }!!.contains("bank account"), "the bank's line has none")
            assertTrue(pay(db, co, id).refusedWith { it.debitBranch = UUID.randomUUID() }!!.contains("provision account"), "the dimensions")
            assertTrue(pay(db, co, id).refusedWith { it.extraLine = true }!!.contains("bank account"), "two lines only")
            assertEquals("AUTORIZADA", status(db, id))
            assertNull(pay(db, co, id).refusedWith { }, "the entry that agrees")
            assertEquals("PAGADA", status(db, id))
        }
    }

    @Test
    fun `P4 db - a void needs the entry voided, and an entry names its own application`() {
        val co = company()
        PostgresTestContainer.superuserConnection(url).use { db ->
            val id = authorised(db, co)
            assertNull(pay(db, co, id).refusedWith { })
            val voided =
                "status = 'ANULADA', voided_by = '${co.approver}', voided_at = now(), void_reason = 'Error', updated_by = '${co.approver}'"
            assertTrue(db.refused(update(id, voided))!!.contains("its own EG"), "the entry is still POSTED")
            setEntryStatus(co, id, "VOIDED")
            assertNull(db.refused(update(id, voided)))
            // An entry naming an application that does not point back at it.
            assertTrue(sqlRefused(co, insertEntry(co, UUID.randomUUID(), UUID.randomUUID(), "POSTED", 1, "2026-12-11")).isNotBlank())
        }
    }

    // ---- fixtures ------------------------------------------------------------------------------------------------------------------

    private class Payment(
        var skipEntry: Boolean = false,
        var document: UUID? = null,
        var total: Long = 50_000,
        var date: String = "2026-12-11",
        var debitAccount: UUID? = null,
        var creditAccount: UUID? = null,
        var creditDimension: Boolean = false,
        var debitBranch: UUID? = null,
        var extraLine: Boolean = false,
    )

    /** A payment to try: [refusedWith] writes the entry as [Payment] says, marks the application PAGADA and answers the refusal. */
    private inner class Attempt(
        val db: Connection,
        val co: Company,
        val id: UUID,
    ) {
        fun refusedWith(shape: (Payment) -> Unit): String? {
            val p = Payment()
            shape(p)
            val entry = UUID.randomUUID()
            if (!p.skipEntry) {
                PostgresTestContainer.superuserConnection(url).use { owner ->
                    owner.autoCommit = false
                    owner.run("SET LOCAL session_replication_role = replica")
                    owner.run(insertEntry(co, entry, p.document ?: id, "POSTED", p.total, p.date))

                    fun addLine(
                        no: Int,
                        account: UUID,
                        debit: Long,
                        credit: Long,
                        branch: UUID?,
                    ) = owner.run(
                        "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, entry_date, " +
                            "period_id, entry_number, posting_seq) SELECT tenant_id, id, $no, '$account', $debit, $credit, " +
                            "${branch?.let { "'$it'" } ?: "NULL"}, entry_date, period_id, number, posting_seq " +
                            "FROM journal_entry WHERE id = '$entry'",
                    )
                    addLine(1, p.debitAccount ?: co.provision, p.total, 0, p.debitBranch ?: co.branch)
                    addLine(2, p.creditAccount ?: bankLedger, 0, p.total, if (p.creditDimension) co.branch else null)
                    if (p.extraLine) addLine(3, co.otherAccount, 1, 0, null)
                    owner.commit()
                }
            }
            val refused =
                db.refused(
                    update(
                        id,
                        "status = 'PAGADA', paid_by = '${co.payer}', paid_at = now(), bank_account_id = '${co.bank}', " +
                            "payment_kind = 'TRANSFERENCIA', payment_reference = 'TRF-0001', payment_date = DATE '2026-12-11', " +
                            "entry_id = ${if (p.skipEntry) "NULL" else "'$entry'"}, updated_by = '${co.payer}'",
                    ),
                )
            if (refused != null && !p.skipEntry) dropEntry(entry)
            return refused
        }

        private val bankLedger: UUID = ledgerOf(co.bank)
    }

    private fun pay(
        db: Connection,
        co: Company,
        id: UUID,
    ) = Attempt(db, co, id)

    private fun ledgerOf(bank: UUID): UUID =
        PostgresTestContainer.superuserConnection(url).use { db ->
            UUID.fromString(db.strings("SELECT ledger_account_id FROM bank_account WHERE id = '$bank'").single())
        }

    private fun authorised(
        db: Connection,
        co: Company,
    ): UUID {
        val id = UUID.randomUUID()
        db.run(
            "INSERT INTO payroll_benefit_application (id, tenant_id, payroll_employee_id, benefit, cycle_start, amount, " +
                "application_date, reference, status, proposed_by, created_at, created_by) VALUES " +
                "('$id', '${co.tenant}', '${co.file}', 'AGUINALDO', " +
                "DATE '2026-12-01', 50000, DATE '2026-12-10', 'Solicitud demo', 'PENDIENTE', '${co.recorder}', now(), '${co.recorder}')",
        )
        assertNull(
            db.refused(
                update(id, "status = 'AUTORIZADA', approved_by = '${co.approver}', approved_at = now(), updated_by = '${co.approver}'"),
            ),
        )
        return id
    }

    private fun update(
        id: UUID,
        set: String,
    ) = "UPDATE payroll_benefit_application SET $set, updated_at = now(), version = version + 1 WHERE id = '$id'"

    private fun status(
        db: Connection,
        id: UUID,
    ) = db.strings("SELECT status FROM payroll_benefit_application WHERE id = '$id'").single()

    private fun line(
        co: Company,
        run: UUID,
        no: Int,
        concept: String,
        amount: Long,
    ) = "INSERT INTO payroll_run_line (tenant_id, run_id, line_no, payroll_employee_id, concept, amount, branch_id) " +
        "VALUES ('${co.tenant}', '$run', $no, '${co.file}', '$concept', $amount, '${co.branch}')"

    private fun insertEntry(
        co: Company,
        id: UUID,
        document: UUID,
        status: String,
        total: Long,
        date: String,
    ) = "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, total, " +
        "line_count, created_at, created_by, updated_at, updated_by, document_type, document_id, document_purpose, document_date, " +
        "posting_seq) VALUES ('$id', '${co.tenant}', 'EG-2026-${(100000..999999).random()}', 'EG', 'PAYROLL', DATE '$date', " +
        "'${UUID.randomUUID()}', 'Pago de prestacion', '$status', 'GTQ', $total, 2, now(), '${co.payer}', now(), '${co.payer}', " +
        "'PAYROLL_BENEFIT_PAYMENT', '$document', 'MAIN', DATE '$date', ${(1..900000).random()})"

    private fun setEntryStatus(
        co: Company,
        application: UUID,
        status: String,
    ) = PostgresTestContainer.superuserConnection(url).use { owner ->
        owner.autoCommit = false
        owner.run("SET LOCAL session_replication_role = replica")
        owner.run(
            "UPDATE journal_entry SET status = '$status', void_reason = 'Error', reversed_by = '${UUID.randomUUID()}' " +
                "WHERE tenant_id = '${co.tenant}' AND " +
                "id = (SELECT entry_id FROM payroll_benefit_application WHERE id = '$application')",
        )
        owner.commit()
    }

    private fun dropEntry(id: UUID) =
        PostgresTestContainer.superuserConnection(url).use { owner ->
            owner.autoCommit = false
            owner.run("SET LOCAL session_replication_role = replica")
            owner.run("DELETE FROM journal_entry_line WHERE entry_id = '$id'")
            owner.run("DELETE FROM journal_entry WHERE id = '$id'")
            owner.commit()
        }

    /** An insert that the journal's own trigger judges (origin role, deferred check at commit): the refusal's text, or null. */
    private fun sqlRefused(
        co: Company,
        sql: String,
    ): String =
        PostgresTestContainer.superuserConnection(url).use { db ->
            db.refused(sql) ?: error("not refused: ${co.tenant}")
        }

    private fun company(): Company {
        val c = Company()
        PostgresTestContainer.superuserConnection(url).use { db ->
            db.autoCommit = false
            db.run("SET LOCAL session_replication_role = replica")
            db.run("INSERT INTO tenant (id, name) VALUES ('${c.tenant}', 'Prueba P4 asiento')")
            db.run(
                "INSERT INTO employee (id, tenant_id, code, name, cui, status, bank_name, bank_account_type, bank_account_number, " +
                    "bank_details_set_by, bank_details_set_at, bank_verified, bank_verified_by, bank_verified_at) VALUES " +
                    "('${c.partner}', '${c.tenant}', 'EMP-2026-000001', 'Colaborador demo', '3900000000001', 'ACTIVO', 'Banco Demo', " +
                    "'MONETARIA', '00123456', '${c.recorder}', now(), true, '${c.approver}', now())",
            )
            db.run(
                "INSERT INTO payroll_employee (id, tenant_id, employee_id, employee_code, scheme, frequency, position, hire_date, " +
                    "work_centre, activity, branch_id, status, created_by) VALUES ('${c.file}', '${c.tenant}', '${c.partner}', 'T-0001', " +
                    "'SALARIO_FIJO', 'MENSUAL', 'Analista', DATE '2026-03-02', 'CE1', 'NO_AGRICOLA', '${c.branch}', 'ACTIVO', " +
                    "'${c.recorder}')",
            )
            db.run(
                "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', 'PROVISION_AGUINALDO', '${c.provision}')",
            )
            for (bank in listOf(c.bank, c.otherBank)) {
                db.run(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, active) " +
                        "VALUES ('$bank', '${c.tenant}', 'Cuenta demo', 'Banco Demo', 'MONETARIA', '${(10000000..99999999).random()}', " +
                        "'${UUID.randomUUID()}', true)",
                )
            }
            db.commit()
        }
        return c
    }

    // ---- plumbing ------------------------------------------------------------------------------------------------------------------

    /** The text of the refusal, or null when the statement went through. The connection stays usable. */
    private fun Connection.refused(sql: String): String? {
        val savepoint = if (autoCommit) null else setSavepoint()
        return try {
            run(sql)
            null
        } catch (e: java.sql.SQLException) {
            if (savepoint != null) rollback(savepoint)
            e.message ?: "refused"
        }
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { st ->
            st.executeQuery(sql).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toList() }
        }

    private companion object {
        /** One scratch database migrated whole for the class. */
        val url: String by lazy {
            val scratch = PostgresTestContainer.scratchDatabase("bba_p4_posting_${UUID.randomUUID().toString().replace("-", "").take(12)}")
            PostgresTestContainer.migrate(scratch)
            scratch
        }
    }
}
