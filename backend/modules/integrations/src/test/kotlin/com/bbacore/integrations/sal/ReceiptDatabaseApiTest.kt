package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * UC-SAL-009 TC-18 (A7): the database keeps the receipt, its applications, its entry and the customer's balance together, whoever
 * writes them (migrations `sal_receipt` and `jrn_receipt_line_exemption`). Each break runs as the owner role in one transaction.
 */
class ReceiptDatabaseApiTest : SaleTestBase() {
    @Test
    fun `TC-SAL-009-18 the database keeps the receipt, its applications and its entry`() {
        val c = company()
        val d = desk(c)
        val t = c.tenant
        val year = c.today().year
        val user = UUID.randomUUID()
        // 7d (BR-POS-004): a cash receipt names an open cash session of its recorder; the forged ones name this one.
        val till = UUID.randomUUID()
        c.owner(
            "INSERT INTO cash_session (id, tenant_id, number, branch_id, terminal_id, cashier_id, opening_date, opened_at, " +
                "opening_float, created_by) VALUES ('$till', '$t', 'CAJ-${c.today().year}-900001', '${c.b1}', " +
                "'${c.newTerminal(c.b1)}', '$user', '${c.today()}', now(), 0, '$user')",
        )
        val other = c.customer()
        val early = d.sale(100_000, date = c.today().minusDays(2))
        val open = d.sale(500_000)
        val otherSale = d.sale(200_000, customer = other)
        val cash = c.issued(c.cash(listOf(c.line(c.service, 1000, 10_000)), customer = c.credit))
        mode(SimulatedMode.UNREACHABLE)
        val pending = c.issued(c.body(listOf(c.line(c.service, 1000, 30_000))))
        mode(SimulatedMode.SUCCEED)
        val cancelling = d.sale(40_000)
        c.void(cancelling).andExpect(status().isOk)
        val voidPending = d.sale(45_000)
        mode(SimulatedMode.UNREACHABLE)
        c.void(voidPending).andExpect(status().isOk) // the certifier unreachable: ANULACION_PENDIENTE
        mode(SimulatedMode.SUCCEED)
        assertEquals("ANULACION_PENDIENTE", c.felStatus(voidPending))
        val posted = d.recorded(d.body(listOf(early to 60_000L), date = c.today().minusDays(2)))
        val voided = d.recorded(d.body(listOf(open to 10_000L)))
        d.void(voided).andExpect(status().isOk)
        val balance = c.balance()

        fun refused(
            vararg sql: String,
            expect: String? = null,
        ): String {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            expect?.let { assertTrue(message!!.contains(it), "'$it' in: $message") }
            return message!!
        }

        fun saleLine1(sale: String) =
            c
                .query(
                    "SELECT l.account_id, l.branch_id, l.cost_center_id FROM journal_entry_line l JOIN sale s ON s.entry_id = l.entry_id " +
                        "WHERE s.id = ?::uuid AND l.line_no = 1",
                    sale,
                ).single()

        fun value(v: Any?) = v?.let { "'$it'" } ?: "NULL"

        /**
         * A receipt written by hand as the application writes it: its entry IN (debit line 1 on [debit], a credit per application
         * copying line 1 of its sale's entry unless [credit] replaces its account or [branch] its branch), the receipt and its
         * applications. [header] replaces receipt columns, [entryDebit] the debit line's account.
         */
        fun forge(
            applications: List<Pair<String, Long>>,
            date: LocalDate = c.today(),
            form: String = "EFECTIVO",
            bank: UUID? = null,
            debit: UUID = c.account(Codes.CASH),
            entryDebit: UUID = debit,
            header: Map<String, String> = emptyMap(),
            credit: UUID? = null,
            branch: UUID? = null,
            status: String? = null,
            immediate: Boolean = true,
        ): Array<String> {
            val receipt = UUID.randomUUID()
            val entry = UUID.randomUUID()
            val amount = applications.sumOf { it.second }
            val last = c.counter("IN", date.year)
            val number = "REC-${date.year}-9${(10_000..99_999).random()}"
            val h = { column: String, default: String -> header[column] ?: default }
            val lines =
                listOf(
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                        "VALUES ('$t', '$entry', 1, '$entryDebit', $amount, 0)",
                ) +
                    applications.mapIndexed { index, (sale, part) ->
                        val l = saleLine1(sale)
                        "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, " +
                            "cost_center_id) VALUES ('$t', '$entry', ${index + 2}, '${credit ?: l["account_id"]}', 0, $part, " +
                            "${value(branch ?: l["branch_id"])}, ${value(l["cost_center_id"])})"
                    }
            return arrayOf(
                if (last == null) {
                    "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'IN', ${date.year}, 1)"
                } else {
                    "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'IN' AND year = ${date.year}"
                },
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, created_at, created_by, updated_at, updated_by, document_type, document_id, " +
                    "document_purpose) VALUES ('$entry', '$t', 'IN-${date.year}-${"%06d".format((last ?: 0) + 1)}', 'IN', " +
                    "'SALES', '$date', " +
                    "(SELECT id FROM accounting_period WHERE year = ${date.year} AND month = ${date.monthValue}), 'POSTED', 'GTQ', " +
                    "$amount, ${applications.size + 1}, '$number', now(), '$user', now(), '$user', 'RECEIPT', '$receipt', 'MAIN')",
                *lines.toTypedArray(),
                "INSERT INTO receipt (id, tenant_id, number, customer_id, receipt_date, form, bank_account_id, debit_account_id, " +
                    "reference, amount, application_count, entry_id, cash_session_id, created_by${status?.let {
                        ", status, void_reason, voided_at, voided_by"
                    } ?: ""}) " +
                    "VALUES ('$receipt', '$t', '$number', " +
                    "${h("customer_id", "'${c.credit}'")}, '$date', '$form', ${value(bank)}, '$debit', " +
                    "${if (form == "EFECTIVO") "NULL" else "'REF-1'"}, ${h("amount", "$amount")}, " +
                    "${h("application_count", "${applications.size}")}, '$entry', " +
                    "${if (form == "EFECTIVO") "'$till'" else "NULL"}, '$user'" +
                    (status?.let { ", '$it', 'x', now(), '$user'" } ?: "") + ")",
                *applications
                    .mapIndexed { index, (sale, part) ->
                        "INSERT INTO receipt_application (tenant_id, receipt_id, line_no, sale_id, amount) " +
                            "VALUES ('$t', '$receipt', ${index + 1}, '$sale', $part)"
                    }.toTypedArray(),
                // The receipt's own checks first, so each break names its own cause (the journal's side runs the entry check too).
                if (immediate) "SET CONSTRAINTS receipt_check_tg, receipt_application_check_tg IMMEDIATE" else "SELECT 1",
            )
        }

        // A receipt written by hand as the application writes it passes (and is kept: the balances follow it).
        assertNull(c.ownerError(*forge(listOf(open to 1_000L))))
        assertEquals(balance - 1_000, c.balance())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())

        // The status guard: inserted CONTABILIZADO, voided once, every other column frozen; no delete.
        refused(*forge(listOf(open to 1_000L), status = "ANULADO"), expect = "inserted CONTABILIZADO")
        refused(
            "UPDATE receipt SET status = 'CONTABILIZADO', void_reason = NULL, voided_at = NULL, voided_by = NULL, version = version + 1 " +
                "WHERE id = '$voided'",
            expect = "is not a change of BR-SAL-020",
        )
        listOf(
            "amount = amount + 1",
            "customer_id = '$other'",
            "form = 'CHEQUE'",
            "reference = 'X'",
            "receipt_date = receipt_date - 1",
            "notes = 'x'",
        ).forEach {
            refused(
                "UPDATE receipt SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '$user', $it, " +
                    "version = version + 1 WHERE id = '$posted'",
                expect = "changes only its own columns",
            )
        }
        refused("UPDATE receipt SET amount = amount + 1, version = version + 1 WHERE id = '$posted'", expect = "is not a change")
        refused("UPDATE receipt_application SET amount = amount - 1 WHERE receipt_id = '$posted'", expect = "written once")
        refused("DELETE FROM receipt_application WHERE receipt_id = '$posted'", expect = "written once")
        refused("DELETE FROM receipt WHERE id = '$posted'")

        // Applications and totals; what a sale's posted receipts hold.
        refused(
            *forge(listOf(open to 1_000L), header = mapOf("amount" to "1001")),
            expect = "its amount plus the IVA withheld is not its applications' sum",
        )
        refused(*forge(listOf(open to 1_000L), header = mapOf("application_count" to "2")), expect = "but application_count is 2")
        refused(*forge(listOf(otherSale to 1_000L)), expect = "collects a credit sale or a cargo of its customer")
        refused(*forge(listOf(cash to 1_000L)), expect = "collects a credit sale or a cargo of its customer")
        refused(*forge(listOf(open to 1_000L), date = c.today().minusDays(2)), expect = "dated on or before it")
        refused(*forge(listOf(pending to 1_000L)), expect = "PENDIENTE sale has a posted receipt")
        refused(*forge(listOf(voidPending to 1_000L)), expect = "ANULACION_PENDIENTE sale has a posted receipt")
        refused(*forge(listOf(early to 40_001L)), expect = "its posted receipts and abonos apply 100001 of a total of 100000")

        // A sale is voided with a posted receipt only when the void moves what it applied to what is owed (BR-SAL-009, BR-SAL-050;
        // the rest of that proof: TC-SAL-004-37), and no receipt is forged onto a sale on its way out.
        refused(
            "UPDATE sale SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
                "void_requested_by = '$user', ${GOODS_SAID}version = version + 1 WHERE id = '$early'",
            "UPDATE sale SET status = 'ANULADA', fel_status = 'ANULADO', fel_cancelled_at = now(), voided_at = now(), " +
                "voided_by = '$user', version = version + 1 WHERE id = '$early'",
            "SET CONSTRAINTS sale_note_applications_tg IMMEDIATE",
            expect = "moves each posted receipt",
        )
        refused(
            *forge(listOf(voidPending to 1_000L), immediate = false),
            "UPDATE sale SET status = 'ANULADA', fel_status = 'ANULADO', fel_cancelled_at = now(), voided_at = now(), " +
                "voided_by = '$user', version = version + 1 WHERE id = '$voidPending'",
            expect = "a voided sale takes a receipt only up to what was refunded on it",
        )

        // The receipt and its entry.
        val entry = c.entries(posted).single()
        val aj = (c.counter("RV") ?: 0) + 1
        val reversal = UUID.randomUUID()
        refused(
            if (c.counter("RV") == null) {
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'RV', $year, 1)"
            } else {
                "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'RV' AND year = $year"
            },
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                "'RV-$year-${"%06d".format(
                    aj,
                )}', 'RV', 'REVERSAL', entry_date, period_id, 'POSTED', 'GTQ', total, line_count, number, id, " +
                "now(), '$user', now(), '$user' FROM journal_entry WHERE id = '${entry["id"]}'",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id) SELECT " +
                "tenant_id, '$reversal', line_no, account_id, credit, debit, branch_id, cost_center_id FROM journal_entry_line " +
                "WHERE entry_id = '${entry["id"]}'",
            "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', version = version + 1 " +
                "WHERE id = '${entry["id"]}'",
            expect = "posted while it is posted",
        )
        refused(
            "UPDATE receipt SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '$user', version = version + 1 " +
                "WHERE id = '$posted'",
            expect = "posted while it is posted",
        )
        // An entry naming a receipt that names another entry, or a second live entry of a receipt.
        refused(
            *forge(
                listOf(open to 1_000L),
            ).take(4)
                .map { it.replace(Regex("'RECEIPT', '[0-9a-f-]{36}', 'MAIN'"), "'RECEIPT', '$voided', 'MAIN'") }
                .toTypedArray(),
            expect = "an entry of a receipt is that receipt's entry",
        )
        refused(
            *forge(
                listOf(open to 1_000L),
            ).take(4)
                .map { it.replace(Regex("'RECEIPT', '[0-9a-f-]{36}', 'MAIN'"), "'RECEIPT', '$posted', 'MAIN'") }
                .toTypedArray(),
            expect = "journal_entry_document_uq",
        )
        // The journal's checks of jrn_receipt_types: an entry of SALES of type IN names a RECEIPT, never a SALE.
        refused(
            *forge(listOf(open to 1_000L))
                .take(2)
                .map { it.replace(Regex("'RECEIPT', '[0-9a-f-]{36}', 'MAIN'"), "'SALE', '$open', 'MAIN'") }
                .toTypedArray(),
            expect = "journal_entry_document_ck",
        )
        refused(*forge(listOf(open to 1_000L), entryDebit = c.account(Codes.BANK)), expect = "debits the amount on its account first")
        refused(*forge(listOf(open to 1_000L), credit = c.account(Codes.RECEIVABLES_SIBLING)), expect = "each credit copies the debit line")
        refused(*forge(listOf(open to 1_000L), branch = c.b2), expect = "each credit copies the debit line")

        // The debit account at the insert and the bank account's mark (BR-SAL-018, BR-TRE-008).
        refused(
            *forge(listOf(open to 1_000L), debit = c.account(Codes.BANK)),
            expect = "a cash receipt debits the account the CASH role names",
        )
        refused(
            *forge(listOf(open to 1_000L), form = "TRANSFERENCIA", bank = c.bank, debit = c.account(Codes.CASH)),
            expect = "a bank receipt debits the ledger account of its active bank account",
        )
        refused(
            *forge(listOf(open to 1_000L), form = "TRANSFERENCIA", bank = c.bank, debit = c.account(Codes.BANK)),
            expect = "its bank account is marked as having movements",
        )

        // BR-JRN-016's narrowness: an inactive account is let through only on a copied credit line, which must then be a copy.
        c.owner("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE code = '${Codes.RECEIVABLES_THIRD}'")
        refused(
            *forge(listOf(open to 1_000L), credit = c.account(Codes.RECEIVABLES_THIRD)),
            expect = "each credit copies the debit line",
        )
        refused(
            *forge(listOf(open to 1_000L), entryDebit = c.account(Codes.RECEIVABLES_THIRD), debit = c.account(Codes.CASH)),
            expect = "active posting accounts",
        )
        val di = (c.counter("DI") ?: 0) + 1
        val manual = UUID.randomUUID()
        refused(
            if (c.counter("DI") == null) {
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'DI', $year, 1)"
            } else {
                "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'DI' AND year = $year"
            },
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "created_at, created_by, updated_at, updated_by) VALUES ('$manual', '$t', 'DI-$year-${"%06d".format(di)}', 'DI', " +
                "'MANUAL', '${c.today()}', (SELECT id FROM accounting_period WHERE year = $year AND month = ${c.today().monthValue}), " +
                "'POSTED', 'GTQ', 100, 2, now(), '$user', now(), '$user')",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) VALUES " +
                "('$t', '$manual', 1, '${c.account(Codes.CASH)}', 100, 0), " +
                "('$t', '$manual', 2, '${c.account(Codes.RECEIVABLES_THIRD)}', 0, 100)",
            expect = "active posting accounts",
        )
        c.owner("UPDATE account SET status = 'ACTIVE', version = version + 1 WHERE code = '${Codes.RECEIVABLES_THIRD}'")

        // The balance is the definer trigger's: the application role may only read it, and has no grant to change a receipt's figures.
        assertEquals("42501", c.asApp("UPDATE customer_balance SET balance = 0"))
        val privileges =
            c
                .query(
                    "SELECT has_table_privilege('bba_app', 'receipt_application', 'UPDATE') AS u, " +
                        "has_table_privilege('bba_app', 'receipt_application', 'DELETE') AS d, " +
                        "has_table_privilege('bba_app', 'receipt', 'DELETE') AS r, " +
                        "has_column_privilege('bba_app', 'receipt', 'amount', 'UPDATE') AS a, " +
                        "has_column_privilege('bba_app', 'receipt', 'customer_id', 'UPDATE') AS c",
                ).single()
        assertEquals(
            listOf(false, false, false, false, false),
            listOf(privileges["u"], privileges["d"], privileges["r"], privileges["a"], privileges["c"]),
        )
        // Nothing changed by the refusals.
        assertEquals(balance - 1_000, c.balance())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        assertEquals("CONTABILIZADO", d.receipt(posted).read<String>("$.status"))
        assertEquals("POSTED", c.entries(posted).single()["status"])
        assertEquals("CERTIFICADO", c.felStatus(early))

        // TC-SAL-009-42: a voided sale that owes again (its money refunded, its cheque then returned) takes no more than that.
        val r = RefundDesk(c) { permissions -> signedIn(t, *permissions) }
        val docs = RefundDocDesk(c) { permissions -> signedIn(t, *permissions) }
        val owing = r.sale()
        val cheque = r.returns.cheque(listOf(owing to 100_000L))
        docs.admin
            .post("$RECEIPTS/$cheque/confirm-cheque", """{"fundsReleasedOn":"${c.today()}"}""", ifMatch(r.returns.version(cheque)))
            .andExpect(status().isOk)
        c.void(owing, by = r.receipts.finance).andExpect(status().isOk)
        docs.approved(docs.prepared(owing, 60_000))
        r.returns.returned(cheque)
        refused(*forge(listOf(owing to 60_001L)), expect = "only up to what was refunded on it, 60001 of 60000")
    }

    @Test
    fun `TC-SAL-010-10 the database refuses the void of a receipt by whoever recorded it`() {
        val c = company()
        val d = desk(c)
        val id = d.recorded(d.body(listOf(d.sale(300_000) to 100_000L)))

        fun void(voider: String) =
            TestTenants.ownerAttempt(
                c.tenant,
                "UPDATE receipt SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = $voider, " +
                    "updated_at = now(), updated_by = $voider, version = version + 1 WHERE id = '$id'",
            )

        val refused = void("created_by")
        assertTrue(refused?.contains("whoever recorded a receipt cannot void it (BR-APR-007)") == true, refused)
        assertNull(void("gen_random_uuid()"), "another person's identical void passes the guard")
        assertEquals("CONTABILIZADO", d.receipt(id).read<String>("$.status"))
    }
}
