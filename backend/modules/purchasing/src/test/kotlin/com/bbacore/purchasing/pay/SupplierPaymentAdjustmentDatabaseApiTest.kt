package com.bbacore.purchasing.pay

import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * Slice 14b-5, migration `pay_payment_adjustments` (BR-PAY-042, BR-PAY-043): the database refuses what the application would, each
 * clause proved as the owner with the text of its own check.
 */
class SupplierPaymentAdjustmentDatabaseApiTest : AbstractApiTest() {
    private fun desk(): PaymentDesk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        return PaymentDesk(PayCompany(clock, signer), signer)
    }

    private fun PayCompany.refused(
        vararg sql: String,
        expect: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    private fun PayCompany.proof(
        account: UUID,
        branch: String = "NULL",
        costCenter: String = "NULL",
    ): Boolean =
        query(
            "SELECT supplier_payment_adjustment_proof('$tenant', '$account', $branch, $costCenter, NULL, NULL) AS ok",
        ).single()["ok"] as Boolean

    @Test
    fun `TC-PAY-008-40 the adjustment's account proof`() {
        val d = desk()
        val c = d.c
        assertTrue(c.proof(c.account(Codes.EXPENSE)))
        assertTrue(c.proof(c.account(Codes.EXPENSE), "'${c.b1}'", "'${c.cc}'"))
        // A bank account's ledger account and a system role's account are held.
        assertEquals(false, c.proof(c.account(Codes.BANK)))
        assertEquals(false, c.proof(c.account(Codes.SUPPLIERS)))
        // A header account is not a posting account.
        assertEquals(false, c.proof(c.account(Codes.GROUP)))
        // An inactive dimension value.
        c.owner("UPDATE cost_center SET active = false, version = version + 1 WHERE id = '${c.cc}'")
        assertEquals(false, c.proof(c.account(Codes.EXPENSE), costCenter = "'${c.cc}'"))
        // An inactive account.
        c.owner("UPDATE account SET status = 'INACTIVE' WHERE id = '${c.account(Codes.EXPENSE)}'")
        assertEquals(false, c.proof(c.account(Codes.EXPENSE)))
    }

    @Test
    fun `TC-PAY-008-41 a required dimension the adjustment lacks`() {
        val d = desk()
        val c = d.c
        c.owner("UPDATE account SET require_cost_center = true WHERE id = '${c.account(Codes.EXPENSE)}'")
        assertEquals(false, c.proof(c.account(Codes.EXPENSE)))
        assertTrue(c.proof(c.account(Codes.EXPENSE), costCenter = "'${c.cc}'"))
    }

    @Test
    fun `TC-PAY-008-42 an adjustment line on an account that cannot take it is refused at its insert`() {
        val d = desk()
        val c = d.c
        val id = d.prepared(d.body(listOf(d.invoiceOf(50_000) to 10_000L)))

        fun line(account: UUID) =
            "INSERT INTO supplier_payment_line (tenant_id, payment_id, line_no, kind, amount, account_id, side, description) " +
                "VALUES ('${c.tenant}', '$id', 99, 'AJUSTE', 100, '$account', 'DEBITO', 'Ajuste de prueba')"
        c.refused(
            line(c.account(Codes.BANK)),
            expect = "an adjustment names an active posting account no bank account or system role holds",
        )
        c.refused(
            line(c.account(Codes.SUPPLIERS)),
            expect = "an adjustment names an active posting account no bank account or system role holds",
        )
    }

    @Test
    fun `TC-PAY-009-40 a payment is approved only while its adjustments' accounts hold`() {
        val d = desk()
        val c = d.c
        val id =
            d.prepared(
                d.body(
                    listOf(d.invoiceOf(50_000) to 10_000L),
                    extra = """"adjustments":[{"accountId":"${c.account(
                        Codes.EXPENSE,
                    )}","side":"DEBITO","description":"Ajuste de prueba","amount":100}]""",
                ),
            )
        c.owner("UPDATE account SET status = 'INACTIVE' WHERE id = '${c.account(Codes.EXPENSE)}'")
        c.refused(
            "UPDATE supplier_payment SET status = 'CONTABILIZADO' WHERE id = '$id'",
            expect = "an adjustment is posted only on an active posting account no bank account or system role holds",
        )
    }

    @Test
    fun `TC-PAY-008-43 a new payment is not by TRANSFERENCIA`() {
        val d = desk()
        val c = d.c
        val id = d.prepared(d.body(listOf(d.invoiceOf(50_000) to 10_000L)))
        val forged = UUID.randomUUID()
        val round = UUID.randomUUID()
        c.refused(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '${c.tenant}', 'PAYMENT', '$forged', 1, now())",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "SELECT '${c.tenant}', '$round', 'SUBMIT', created_by, now() FROM supplier_payment WHERE id = '$id'",
            "INSERT INTO supplier_payment (id, tenant_id, number, supplier_id, bank_account_id, bank_ledger_account_id, method, " +
                "reference, payment_date, total, bank_amount, line_count, status, current_round_id, payee_fingerprint, created_by) " +
                "SELECT '$forged', tenant_id, 'PAG-2026-999999', supplier_id, bank_account_id, bank_ledger_account_id, " +
                "'TRANSFERENCIA', 'F-X', payment_date, total, bank_amount, line_count, status, '$round', payee_fingerprint, " +
                "created_by FROM supplier_payment WHERE id = '$id'",
            expect = "a new payment is by CHEQUE, ACH or ELECTRONICO; TRANSFERENCIA stays on payments written before",
        )
    }

    @Test
    fun `TC-PAY-008-44 the payment's line numbers and settings checks`() {
        val d = desk()
        val c = d.c
        val id = d.prepared(d.body(listOf(d.invoiceOf(50_000) to 10_000L)))
        // The guard stops any update of the payment, so the widened checks are read from the catalogue.
        listOf("supplier_payment_line_count_ck", "supplier_payment_line_no_ck").forEach { name ->
            val definition =
                c.query("SELECT pg_get_constraintdef(oid) AS def FROM pg_constraint WHERE conname = '$name'").single()["def"] as String
            assertTrue(definition.contains("100"), "$name: $definition")
        }
        c.refused(
            "INSERT INTO payment_setting (id, tenant_id, excluded_prefixes, created_by) VALUES (gen_random_uuid(), '${c.tenant}', ARRAY['12a'], gen_random_uuid())",
            expect = "payment_setting_prefixes_ck",
        )
        c.refused(
            "INSERT INTO payment_setting (id, tenant_id, excluded_prefixes, created_by, version) VALUES (gen_random_uuid(), '${c.tenant}', ARRAY['111'], gen_random_uuid(), 2)",
            expect = "a setting is inserted at version 1",
        )
        c.owner(
            "INSERT INTO payment_setting (id, tenant_id, excluded_prefixes, created_by) VALUES (gen_random_uuid(), '${c.tenant}', ARRAY['111'], '${UUID.randomUUID()}')",
        )
        c.refused("DELETE FROM payment_setting WHERE tenant_id = '${c.tenant}'", expect = "a row is never deleted")
        c.refused("TRUNCATE payment_setting", expect = "never truncated")
        c.refused(
            "UPDATE payment_setting SET version = version + 2 WHERE tenant_id = '${c.tenant}'",
            expect = "payment_setting: version goes up by one",
        )
    }

    // ---- the payment's lines and its entry, written by hand -------------------------------------------------------------------------

    private class Forge(
        val c: PayCompany,
        val d: PaymentDesk,
    ) {
        val t = c.tenant
        val year = c.today().year
        val invoice = c.recorded(c.body(listOf(c.expense(500_000)), vatCredit = false, extra = """"costCenterId":"${c.cc}""""))
        val open = d.prepared(d.body(listOf(invoice to 10_000L)))

        /** Adjustment lines as (side, account, amount); the payment is copied from [open] with its own round and one invoice line. */
        fun payment(
            adjustments: List<Triple<String, UUID, Long>>,
            bankAmount: Long? = null,
            lineCount: Int? = null,
            firstLine: Boolean = true,
            extraLines: List<String> = emptyList(),
        ): Pair<String, Array<String>> {
            val id = UUID.randomUUID()
            val round = UUID.randomUUID()
            val bank = bankAmount ?: (10_000L + adjustments.sumOf { if (it.first == "DEBITO") it.third else -it.third })
            val count = lineCount ?: ((if (firstLine) 1 else 0) + adjustments.size)
            val offset = if (firstLine) 1 else 0
            val sql =
                mutableListOf(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                        "VALUES ('$round', '$t', 'PAYMENT', '$id', 1, now())",
                    "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                        "SELECT '$t', '$round', 'SUBMIT', created_by, now() FROM supplier_payment WHERE id = '$open'",
                    "INSERT INTO supplier_payment (id, tenant_id, number, supplier_id, bank_account_id, bank_ledger_account_id, method, " +
                        "reference, payment_date, total, bank_amount, line_count, status, current_round_id, payee_fingerprint, " +
                        "created_by) " +
                        "SELECT '$id', tenant_id, 'PAG-$year-9${(10_000..99_999).random()}', supplier_id, bank_account_id, " +
                        "bank_ledger_account_id, 'ACH', 'F-$id', payment_date, ${if (firstLine) 10_000 else 0}, $bank, $count, " +
                        "'PENDIENTE_APROBACION', '$round', payee_fingerprint, created_by FROM supplier_payment WHERE id = '$open'",
                )
            if (firstLine) {
                sql +=
                    "INSERT INTO supplier_payment_line (tenant_id, payment_id, line_no, invoice_id, amount) VALUES ('$t', '$id', 1, '$invoice', 10000)"
            }
            adjustments.forEachIndexed { i, (side, account, amount) ->
                sql +=
                    "INSERT INTO supplier_payment_line (tenant_id, payment_id, line_no, kind, amount, account_id, side, description) " +
                    "VALUES ('$t', '$id', ${offset + i + 1}, 'AJUSTE', $amount, '$account', '$side', 'Ajuste de prueba')"
            }
            sql += extraLines.map { it.replace("{id}", id.toString()) }
            return id.toString() to sql.toTypedArray()
        }

        /**
         * The approval of [payment] (one invoice line, one debit adjustment) written by hand as the application writes it; [adjustmentAmount],
         * [adjustmentAccount] and [bankCredit] are what the entry carries in place of the payment's own.
         */
        fun approve(
            payment: String,
            adjustmentAmount: String = "pl.amount",
            adjustmentAccount: String = "pl.account_id",
            bankCredit: String = "p.bank_amount",
            entryTotal: String = "p.total + 2000",
            adjustmentCostCenter: String = "pl.cost_center_id",
        ): Array<String> {
            val entry = UUID.randomUUID()
            val user = UUID.randomUUID()
            return arrayOf(
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "SELECT '$t', current_round_id, 'APPROVE', '$user', now() FROM supplier_payment WHERE id = '$payment'",
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'EG', $year, 1) " +
                    "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, document_type, document_id, document_purpose, created_at, created_by, updated_at, " +
                    "updated_by) " +
                    "SELECT '$entry', p.tenant_id, 'EG-$year-' || lpad(s.last_value::text, 6, '0'), 'EG', 'PURCHASING', p.payment_date, " +
                    "ap.id, 'POSTED', 'GTQ', $entryTotal, p.line_count + 1, p.number, 'SUPPLIER_PAYMENT', '$payment', 'MAIN', now(), " +
                    "'$user', now(), '$user' FROM supplier_payment p " +
                    "JOIN number_sequence s ON s.tenant_id = p.tenant_id AND s.type = 'EG' " +
                    "AND s.year = $year JOIN accounting_period ap ON ap.tenant_id = p.tenant_id " +
                    "AND ap.year = extract(year FROM p.payment_date) " +
                    "AND ap.month = extract(month FROM p.payment_date) WHERE p.id = '$payment'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id, " +
                    "business_line_id, project_id) SELECT pl.tenant_id, '$entry', pl.line_no, il.account_id, pl.amount, 0, il.branch_id, " +
                    "il.cost_center_id, il.business_line_id, il.project_id FROM supplier_payment_line pl " +
                    "JOIN supplier_invoice i ON i.tenant_id = pl.tenant_id AND i.id = pl.invoice_id " +
                    "JOIN journal_entry_line il ON il.tenant_id = i.tenant_id AND il.entry_id = i.entry_id AND il.credit > 0 " +
                    "WHERE pl.payment_id = '$payment' AND pl.kind = 'APLICACION'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id, " +
                    "business_line_id, project_id) SELECT pl.tenant_id, '$entry', pl.line_no, $adjustmentAccount, $adjustmentAmount, 0, " +
                    "pl.branch_id, $adjustmentCostCenter, pl.business_line_id, pl.project_id FROM supplier_payment_line pl " +
                    "WHERE pl.payment_id = '$payment' AND pl.kind = 'AJUSTE'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) SELECT p.tenant_id, '$entry', " +
                    "p.line_count + 1, p.bank_ledger_account_id, 0, $bankCredit FROM supplier_payment p WHERE p.id = '$payment'",
                "UPDATE bank_account SET has_movements = true, version = version + 1 " +
                    "WHERE id = (SELECT bank_account_id FROM supplier_payment WHERE id = '$payment') AND NOT has_movements",
                "UPDATE supplier_payment SET status = 'CONTABILIZADO', entry_id = '$entry', version = version + 1 WHERE id = '$payment'",
            )
        }
    }

    private fun forge(): Forge {
        val d = desk()
        return Forge(d.c, d)
    }

    @Test
    fun `TC-PAY-008-45 the lines' agreement holds the adjustments (supplier_payment_lines_agree)`() {
        val f = forge()
        val c = f.c
        val expense = c.account(Codes.EXPENSE)
        // The hand-written payment itself passes.
        assertNull(c.ownerError(*f.payment(listOf(Triple("DEBITO", expense, 2_000L))).second), "a payment with one debit adjustment")
        assertNull(c.ownerError(*f.payment(listOf(Triple("DEBITO", expense, 2_000L), Triple("CREDITO", expense, 500L))).second))
        // At most 30 adjustments.
        c.refused(
            *f.payment(List(31) { Triple("DEBITO", expense, 1L) }).second,
            expect = "at most 30 adjustment lines, and a payment is not made of adjustments alone",
        )
        // A payment is not made of adjustments alone.
        c.refused(
            *f.payment(listOf(Triple("DEBITO", expense, 2_000L)), bankAmount = 2_000L, firstLine = false).second,
            expect = "a payment is not made of adjustments alone",
        )
        // The lines run by kind: an adjustment credit before an adjustment debit.
        c.refused(
            *f.payment(listOf(Triple("CREDITO", expense, 500L), Triple("DEBITO", expense, 2_000L))).second,
            expect = "the lines run by kind: invoices, advances and ABONO applications, adjustment debits, then adjustment credits and",
        )
        // The bank amount is the total plus the debits less the credits.
        c.refused(
            *f.payment(listOf(Triple("DEBITO", expense, 2_000L)), bankAmount = 10_000L).second,
            expect = "its bank amount is its total less the ISR plus its advances and adjustment debits less its adjustment credits",
        )
        // The line count is the lines'.
        c.refused(
            *f.payment(listOf(Triple("DEBITO", expense, 2_000L)), lineCount = 3).second,
            expect = "lines, numbered up to",
        )
    }

    @Test
    fun `TC-PAY-008-46 the line checks (kind and target)`() {
        val f = forge()
        val c = f.c
        val expense = c.account(Codes.EXPENSE)

        fun line(
            columns: String,
            values: String,
        ) = arrayOf(
            "INSERT INTO supplier_payment_line (tenant_id, payment_id, line_no, amount, $columns) VALUES ('${f.t}', '{id}', 2, 100, $values)",
        )
        val withLine = { extra: Array<String> -> f.payment(emptyList(), extraLines = extra.toList(), lineCount = 2) }
        // A kind the check does not know.
        c.refused(*withLine(line("kind", "'FONDO'")).second, expect = "supplier_payment_line_kind_ck")
        // An adjustment that names an invoice, or whose description is shorter than 5, or with no side.
        c.refused(
            *withLine(
                line(
                    "kind, account_id, side, description, invoice_id",
                    "'AJUSTE', '$expense', 'DEBITO', 'Ajuste de prueba', '${f.invoice}'",
                ),
            ).second,
            expect = "supplier_payment_line_target_ck",
        )
        c.refused(
            *withLine(line("kind, account_id, side, description", "'AJUSTE', '$expense', 'DEBITO', 'abc'")).second,
            expect = "supplier_payment_line_description_ck",
        )
        c.refused(
            *withLine(line("kind, account_id, description", "'AJUSTE', '$expense', 'Ajuste de prueba'")).second,
            expect = "supplier_payment_line_target_ck",
        )
        // An invoice line that carries an account.
        c.refused(
            *withLine(line("invoice_id, account_id", "'${f.invoice}', '$expense'")).second,
            expect = "supplier_payment_line_target_ck",
        )
    }

    @Test
    fun `TC-PAY-009-41 the entry's agreement holds the adjustment (supplier_payment_entry_agrees)`() {
        val f = forge()
        val c = f.c
        val expense = c.account(Codes.EXPENSE)
        val forged = f.payment(listOf(Triple("DEBITO", expense, 2_000L)))
        assertNull(c.ownerError(*forged.second))
        val payment = forged.first
        val agreement =
            "or is its adjustment, each offset credits the account its source debited, each ISR withheld is credited to its withholding's account"
        // The entry's adjustment debit on another account, or on another cost centre than its line's.
        c.refused(*f.approve(payment, adjustmentAccount = "'${c.account(Codes.OTHER_EXPENSE)}'"), expect = agreement)
        c.refused(*f.approve(payment, adjustmentCostCenter = "'${c.cc}'"), expect = agreement)
        // An entry whose total is not the payment's plus its adjustment debits (balanced, so the ledger's own check passes it).
        c.refused(
            *f.approve(payment, adjustmentAmount = "pl.amount + 1", bankCredit = "p.bank_amount + 1", entryTotal = "p.total + 2001"),
            expect = "its entry must be its own, of its date and total",
        )
        // The hand-written approval itself passes.
        assertNull(
            c.ownerError(*f.approve(payment, bankCredit = "p.bank_amount")),
            "an approval written by hand as the application writes it",
        )
    }
}
