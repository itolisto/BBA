package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * TC-PAY-009-09: the database keeps a payment, its lines, its round and its entry together, for every writer: each break below is
 * written as the owner role and refused (migrations `pay_supplier_payment`, `apr_payment_subject`, `jrn_payment_types`). With it,
 * the narrowness of BR-JRN-015: the ledger exempts only the debit lines of a supplier payment's entry from the active checks, and
 * purchasing proves at commit that each is a copy of its invoice's credit line.
 */
class SupplierPaymentDatabaseApiTest : AbstractApiTest() {
    @Test
    fun `TC-PAY-009-09 the database keeps the payment, its lines, its round and its entry`() {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        val c = PayCompany(clock, signer)
        val d = PaymentDesk(c, signer)
        val t = c.tenant
        val year = c.today().year
        val invoice = c.recorded(c.body(listOf(c.expense(500_000)), vatCredit = false, extra = """"costCenterId":"${c.cc}""""))
        val otherInvoice = d.invoiceOf(100_000, supplier = c.supplier())
        val posted = d.posted(d.body(listOf(invoice to 10_000L)))
        val voided = d.posted(d.body(listOf(invoice to 10_000L))).also { d.void(it).andExpect(status().isOk) }

        fun pending(amount: Long = 10_000L) = d.prepared(d.body(listOf(invoice to amount)))
        val open = pending()

        fun refused(
            vararg sql: String,
            expect: String? = null,
        ): String {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            expect?.let { assertTrue(message!!.contains(it), "'$it' in: $message") }
            return message!!
        }

        /** A new payment copied from [from] (its supplier, bank account and date), with its own round and one line, as SQL. */
        fun forge(
            from: String,
            status: String = "'PENDIENTE_APROBACION'",
            total: String = "10000",
            lineInvoice: String = invoice,
            lineAmount: String = "10000",
            round: String? = null,
            ledger: String = "bank_ledger_account_id",
        ): Array<String> {
            val id = UUID.randomUUID()
            val ownRound = UUID.randomUUID()
            return arrayOfNotNull(
                (
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                        "VALUES ('$ownRound', '$t', 'PAYMENT', '$id', 1, now())"
                ).takeIf { round == null },
                (
                    "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                        "SELECT '$t', '$ownRound', 'SUBMIT', created_by, now() FROM supplier_payment WHERE id = '$from'"
                ).takeIf { round == null },
                "INSERT INTO supplier_payment (id, tenant_id, number, supplier_id, bank_account_id, bank_ledger_account_id, method, " +
                    "reference, payment_date, total, bank_amount, line_count, status, current_round_id, payee_fingerprint, created_by) " +
                    "SELECT '$id', tenant_id, " +
                    "'PAG-$year-9${(10_000..99_999).random()}', supplier_id, bank_account_id, $ledger, 'TRANSFERENCIA', " +
                    // Since slice 14c-1 the bank amount is stored (total - ISR + advances; no ISR and no advance here).
                    "'F-$id', payment_date, $total, $total, 1, $status, '${round ?: ownRound}', payee_fingerprint, created_by " +
                    "FROM supplier_payment WHERE id = '$from'",
                "INSERT INTO supplier_payment_line (tenant_id, payment_id, line_no, invoice_id, amount) " +
                    "VALUES ('$t', '$id', 1, '$lineInvoice', $lineAmount)",
            )
        }

        /**
         * The approval of the pending payment [payment] written by hand as the owner: its APPROVE step, the next EG number, an entry
         * of its document whose lines are [debitLines] (default: each payment line copying its invoice's credit line) and the bank's
         * credit ([bankAccount] default the stored ledger account), the bank account marked ([mark]), and the status.
         */
        fun approveBySql(
            payment: String,
            debitAccount: String = "il.account_id",
            debitCostCenter: String = "il.cost_center_id",
            bankAccount: String = "bank_ledger_account_id",
            mark: Boolean = true,
            documentId: String = payment,
            setStatus: Boolean = true,
        ): Array<String> {
            val entry = UUID.randomUUID()
            val user = UUID.randomUUID()
            return arrayOfNotNull(
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "SELECT '$t', current_round_id, 'APPROVE', '$user', now() FROM supplier_payment WHERE id = '$payment'",
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'EG', $year, 1) " +
                    "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, document_type, document_id, document_purpose, created_at, created_by, updated_at, " +
                    "updated_by) " +
                    "SELECT '$entry', p.tenant_id, 'EG-$year-' || lpad(s.last_value::text, 6, '0'), 'EG', 'PURCHASING', p.payment_date, " +
                    "ap.id, 'POSTED', 'GTQ', p.total, p.line_count + 1, p.number, 'SUPPLIER_PAYMENT', '$documentId', 'MAIN', now(), " +
                    "'$user', now(), '$user' FROM supplier_payment p " +
                    "JOIN number_sequence s ON s.tenant_id = p.tenant_id AND s.type = 'EG' " +
                    "AND s.year = $year JOIN accounting_period ap ON ap.tenant_id = p.tenant_id " +
                    "AND ap.year = extract(year FROM p.payment_date) " +
                    "AND ap.month = extract(month FROM p.payment_date) WHERE p.id = '$payment'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id, " +
                    "business_line_id, project_id) SELECT pl.tenant_id, '$entry', pl.line_no, $debitAccount, pl.amount, 0, il.branch_id, " +
                    "$debitCostCenter, il.business_line_id, il.project_id FROM supplier_payment_line pl " +
                    "JOIN supplier_invoice i ON i.tenant_id = pl.tenant_id AND i.id = pl.invoice_id " +
                    "JOIN journal_entry_line il ON il.tenant_id = i.tenant_id AND il.entry_id = i.entry_id AND il.credit > 0 " +
                    "WHERE pl.payment_id = '$payment'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) SELECT tenant_id, '$entry', " +
                    "line_count + 1, $bankAccount, 0, total FROM supplier_payment WHERE id = '$payment'",
                (
                    "UPDATE bank_account SET has_movements = true, version = version + 1 " +
                        "WHERE id = (SELECT bank_account_id FROM supplier_payment WHERE id = '$payment') AND NOT has_movements"
                ).takeIf { mark },
                (
                    "UPDATE supplier_payment SET status = 'CONTABILIZADO', entry_id = '$entry', version = version + 1 " +
                        "WHERE id = '$payment'"
                ).takeIf { setStatus },
            )
        }

        // The hand-written approval itself passes: the checks below refuse only what differs from it.
        val byHand = pending()
        assertNull(c.ownerError(*approveBySql(byHand)), "an approval written by hand as the application writes it")
        assertEquals("CONTABILIZADO", d.status(byHand))

        // The status guard and the round (BR-PAY-017, ADR-0017).
        refused(*forge(open, status = "'CONTABILIZADO'"), expect = "inserted PENDIENTE_APROBACION")
        val openRound = c.query("SELECT current_round_id FROM supplier_payment WHERE id = ?::uuid", open).single()["current_round_id"]
        refused(*forge(open, round = openRound.toString()), expect = "the round is not this payment's")
        refused(*forge(open, ledger = "'${c.account(Codes.OTHER_BANK)}'"), expect = "crediting its ledger account")
        refused(
            "UPDATE supplier_payment SET status = 'CONTABILIZADO', " +
                "entry_id = (SELECT entry_id FROM supplier_payment WHERE id = '$posted'), " +
                "version = version + 1 WHERE id = '$open'",
            expect = "CONTABILIZADO only with its round approved",
        )
        refused(
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$t', '$openRound', 'APPROVE', " +
                "gen_random_uuid(), now())",
            "UPDATE supplier_payment SET status = 'RECHAZADO', version = version + 1 WHERE id = '$open'",
            expect = "RECHAZADO only with its round rejected",
        )
        refused(
            "UPDATE supplier_payment SET status = 'CONTABILIZADO', void_reason = NULL, voided_at = NULL, voided_by = NULL, " +
                "version = version + 1 WHERE id = '$voided'",
            expect = "is not a transition",
        )
        listOf(
            "total = total + 1",
            "supplier_id = (SELECT id FROM supplier WHERE id <> supplier_id LIMIT 1)",
            "bank_account_id = '${c.otherBank}'",
        ).forEach { refused("UPDATE supplier_payment SET $it, version = version + 1 WHERE id = '$open'", expect = "only the status") }
        // Slice 14b: a reference changes only on a posted ACH or electronic payment, by a change of its own (BR-PAY-029).
        refused("UPDATE supplier_payment SET reference = 'OTRA', version = version + 1 WHERE id = '$open'", expect = "BR-PAY-029")
        refused("UPDATE supplier_payment_line SET amount = amount + 1 WHERE payment_id = '$open'", expect = "written once")
        refused("DELETE FROM supplier_payment_line WHERE payment_id = '$open'", expect = "written once")
        refused("DELETE FROM supplier_payment WHERE id = '$open'")
        assertEquals("42501", c.asApp("UPDATE supplier_payment_line SET amount = 1 WHERE payment_id = '$open'"))
        assertEquals("42501", c.asApp("DELETE FROM supplier_payment_line WHERE payment_id = '$open'"))
        assertEquals("42501", c.asApp("UPDATE supplier_payment SET total = 1 WHERE id = '$open'"))
        refused(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                "VALUES (gen_random_uuid(), '$t', 'PAYMENT', gen_random_uuid(), 1, now(), 2)",
            expect = "approval_round_step_count_ck",
        )
        // A PAYMENT subject has one round only: a second one would supersede the first and strand the payment.
        refused(
            "UPDATE approval_round SET status = 'SUPERSEDED', closed_at = now() WHERE id = '$openRound'",
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES (gen_random_uuid(), '$t', 'PAYMENT', '$open', 2, now())",
            expect = "approval_round_payment_one_ck",
        )
        refused(
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$t', '$openRound', 'VALIDATE', " +
                "gen_random_uuid(), now())",
            expect = "has no validation",
        )

        // The lines and the amounts (BR-PAY-006, BR-PAY-013, BR-PAY-011).
        refused(*forge(open, total = "10001"), expect = "its total is not its lines' sum")
        refused(*forge(open, lineInvoice = otherInvoice), expect = "an invoice of its supplier")
        refused(*forge(open, total = "500000", lineAmount = "500000"), expect = "pending and posted payments hold")
        val held = d.invoiceOf(30_000).also { d.prepared(d.body(listOf(it to 1_000L))) }
        refused(
            "UPDATE supplier_invoice SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = gen_random_uuid(), " +
                "version = version + 1 WHERE id = '$held'",
            expect = "has a pending or posted payment",
        )

        // The payment and its entry (BR-JRN-014, BR-PAY-018, BR-TRE-008).
        val entry = d.entryOf(posted)
        val aj = (c.counter("RV") ?: 0) + 1
        val reversal = UUID.randomUUID()
        refused(
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'RV' AND year = $year",
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                "'RV-$year-${"%06d".format(
                    aj,
                )}', 'RV', 'REVERSAL', entry_date, period_id, 'POSTED', 'GTQ', total, line_count, number, id, " +
                "now(), gen_random_uuid(), now(), gen_random_uuid() FROM journal_entry WHERE id = '${entry["id"]}'",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id) " +
                "SELECT tenant_id, '$reversal', line_no, account_id, credit, debit, branch_id, cost_center_id FROM journal_entry_line " +
                "WHERE entry_id = '${entry["id"]}'",
            "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', version = version + 1 " +
                "WHERE id = '${entry["id"]}'",
            expect = "posted while it is posted",
        )
        val p1 = pending()
        refused(*approveBySql(p1, setStatus = false), expect = "is that payment's entry")
        refused(*approveBySql(p1, bankAccount = "'${c.account(Codes.OTHER_BANK)}'"), expect = "copies the payables credit")
        val fresh = c.bankAccount("111020104", "Sin movimientos", true)
        val p2 = d.prepared(d.body(listOf(invoice to 10_000L), bank = fresh))
        refused(*approveBySql(p2, mark = false), expect = "BR-TRE-008")

        // BR-JRN-015, narrow: an inactive account or value on a debit line is refused unless it is the invoice's credit line's.
        c.owner("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE id = '${c.account(Codes.OTHER_EXPENSE)}'")
        val stray = refused(*approveBySql(p1, debitAccount = "'${c.account(Codes.OTHER_EXPENSE)}'"), expect = "copies the payables credit")
        assertTrue(!stray.contains("journal_entry_line: a manual entry"), "the ledger's guard let the debit line through: $stray")
        val inactive = TestDimensions.costCenter(t, "97", active = false)
        refused(*approveBySql(p1, debitCostCenter = "'$inactive'"), expect = "copies the payables credit")
        c.owner("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE id = '${c.account(Codes.OTHER_BANK)}'")
        refused(*approveBySql(p1, bankAccount = "'${c.account(Codes.OTHER_BANK)}'"), expect = "active posting accounts")
        refused(*approveBySql(p1, documentId = UUID.randomUUID().toString()), expect = "is that payment's entry")
        // The exemption is the payment's alone: a manual entry's debit on the inactive account is refused at once.
        refused(
            "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'DI', $year, 1) " +
                "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "created_at, created_by, updated_at, updated_by) SELECT '${UUID.randomUUID()}', ap.tenant_id, 'DI-$year-' || " +
                "lpad(s.last_value::text, 6, '0'), 'DI', 'MANUAL', CURRENT_DATE, ap.id, 'POSTED', 'GTQ', 1, 2, now(), gen_random_uuid(), " +
                "now(), " +
                "gen_random_uuid() FROM accounting_period ap JOIN number_sequence s ON s.tenant_id = ap.tenant_id AND s.type = 'DI' " +
                "AND s.year = $year WHERE ap.year = $year AND ap.month = extract(month FROM CURRENT_DATE)",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) SELECT tenant_id, id, 1, " +
                "'${c.account(Codes.OTHER_EXPENSE)}', 1, 0 FROM journal_entry WHERE type = 'DI' ORDER BY created_at DESC LIMIT 1",
            expect = "active posting accounts",
        )
        assertEquals("PENDIENTE_APROBACION", d.status(p1))
        assertTrue(c.drift().isEmpty(), c.drift().toString())
        assertEquals(
            10_000L + 10_000L,
            c
                .query(
                    "SELECT sum(total) AS s FROM supplier_payment WHERE status = 'CONTABILIZADO'",
                ).single()["s"]
                .let {
                    (it as Number).toLong()
                },
        )
        assertEquals("PENDIENTE_APROBACION", d.reader.get("$PAYMENTS/$open").read<String>("$.status"))

        // BR-JRN-015 widened by the user on 2026-11-24: a copied debit line is not refused for a dimension its account requires now
        // (migration jrn_payment_required_dimension); a debit line that is not a copy is still refused, and a manual entry's line on
        // such an account too. The invoice below credits the SUPPLIERS role's account with no cost centre.
        val bare = d.invoiceOf(20_000)
        val p3 = d.prepared(d.body(listOf(bare to 10_000L)))
        c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE id = '${c.account(Codes.SUPPLIERS)}'")
        c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE id = '${c.account(Codes.OTHER_PAYABLES)}'")
        val strayLine =
            refused(*approveBySql(p3, debitAccount = "'${c.account(Codes.OTHER_PAYABLES)}'"), expect = "copies the payables credit")
        assertTrue(!strayLine.contains("journal_entry_line: a manual line"), "the ledger's guard refused it first: $strayLine")
        refused(
            "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'DI', $year, 1) " +
                "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "created_at, created_by, updated_at, updated_by) SELECT '${UUID.randomUUID()}', ap.tenant_id, 'DI-$year-' || " +
                "lpad(s.last_value::text, 6, '0'), 'DI', 'MANUAL', CURRENT_DATE, ap.id, 'POSTED', 'GTQ', 1, 2, now(), gen_random_uuid(), " +
                "now(), gen_random_uuid() FROM accounting_period ap JOIN number_sequence s ON s.tenant_id = ap.tenant_id " +
                "AND s.type = 'DI' AND s.year = $year WHERE ap.year = $year AND ap.month = extract(month FROM CURRENT_DATE)",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) SELECT tenant_id, id, 1, " +
                "'${c.account(Codes.OTHER_PAYABLES)}', 1, 0 FROM journal_entry WHERE type = 'DI' ORDER BY created_at DESC LIMIT 1",
            expect = "dimensions its account requires",
        )
        assertNull(c.ownerError(*approveBySql(p3)), "the copy of a credit line with no cost centre, on an account that requires one now")
        assertEquals("CONTABILIZADO", d.status(p3))

        // BR-PAY-016, BR-PAY-020 (migration pay_cheque_number_payee): a new payment keeps its payee's fingerprint, and the
        // fingerprint never changes after.
        refused(
            *forge(open).map { it.replace(", payee_fingerprint, created_by FROM", ", NULL, created_by FROM") }.toTypedArray(),
            expect = "fingerprint of the payee",
        )
        refused(
            "UPDATE supplier_payment SET payee_fingerprint = repeat('0', 64), version = version + 1 WHERE id = '$open'",
            expect = "only the status",
        )
        assertEquals("42501", c.asApp("UPDATE supplier_payment SET payee_fingerprint = repeat('0', 64) WHERE id = '$open'"))
    }

    private fun arrayOfNotNull(vararg sql: String?): Array<String> = sql.filterNotNull().toTypedArray()
}
