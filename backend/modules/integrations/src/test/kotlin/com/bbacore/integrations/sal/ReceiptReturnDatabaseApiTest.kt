package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-SAL-011 TC-14: the database keeps the return, its receipt, its entry, its line's claim and the customer's balance together,
 * whoever writes them (migrations `jrn_receipt_return_type`, `sal_receipt_return`, `jrn_receipt_return_line_exemption`,
 * `tre_claim_return_type`). Each break runs as the owner role in one transaction; the return's own check is set IMMEDIATE before the
 * end, so each break names its own cause.
 */
class ReceiptReturnDatabaseApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    @Test
    fun `TC-SAL-011-14 the database keeps the return`() {
        val c = company()
        val r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        val t = c.tenant
        val user = UUID.randomUUID()
        val sale = r.sale(500_000, extra = """"costCenterId":"${c.cc}"""")
        val cheque = r.cheque(listOf(sale to 100_000L))
        val cheque2 = r.cheque(listOf(sale to 50_000L))
        val transfer = r.desk.recorded(r.desk.body(listOf(sale to 10_000L), form = "TRANSFERENCIA", bank = c.bank))
        val voided = r.cheque(listOf(sale to 10_000L))
        r.desk.void(voided).andExpect(status().isOk)
        val returned = r.cheque(listOf(sale to 20_000L))
        r.returned(returned)
        val s = r.statement(listOf(c.today() to -50_000L, c.today() to -30_000L))
        val line = r.lineId(s, -50_000)

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }

        fun value(v: Any?) = v?.let { "'$it'" } ?: "NULL"

        /**
         * A return of [receipt] written by hand as the application writes it: its entry EG (line 1 the credit of the amount on [credit],
         * then a debit per application copying the receipt's credit line unless [debitAccount] or [branch] replaces its account or
         * branch), the return ([rowAmount], [rowCredit], [date], [statementLine] its own columns) and the receipt DEVUELTO.
         */
        fun forge(
            receipt: String,
            credit: UUID? = null,
            debitAccount: UUID? = null,
            branch: UUID? = null,
            rowAmount: Long? = null,
            rowCredit: UUID? = null,
            date: LocalDate = c.today(),
            statementLine: UUID? = null,
            purpose: String = "MAIN",
        ): Array<String> {
            val head =
                c
                    .query(
                        "SELECT number, amount, debit_account_id, entry_id, application_count FROM receipt WHERE id = ?::uuid",
                        receipt,
                    ).single()
            val lines =
                c.query(
                    "SELECT line_no, account_id, credit, branch_id, cost_center_id FROM journal_entry_line " +
                        "WHERE entry_id = ? AND line_no > 1 " +
                        "ORDER BY line_no",
                    head["entry_id"],
                )
            val amount = head["amount"].long()
            val id = UUID.randomUUID()
            val entry = UUID.randomUUID()
            val last = c.counter("EG", date.year)
            return arrayOf(
                if (last == null) {
                    "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'EG', ${date.year}, 1)"
                } else {
                    "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'EG' AND year = ${date.year}"
                },
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, created_at, created_by, updated_at, updated_by, document_type, document_id, " +
                    "document_purpose) VALUES ('$entry', '$t', 'EG-${date.year}-${"%06d".format((last ?: 0) + 1)}', 'EG', 'SALES', " +
                    "'$date', (SELECT id FROM accounting_period WHERE year = ${date.year} AND month = ${date.monthValue}), 'POSTED', " +
                    "'GTQ', $amount, ${lines.size + 1}, '${head["number"]}', now(), '$user', now(), '$user', 'RECEIPT_RETURN', " +
                    "'$id', '$purpose')",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                    "VALUES ('$t', '$entry', 1, '${credit ?: head["debit_account_id"]}', 0, $amount)",
                *lines
                    .map { l ->
                        "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, " +
                            "cost_center_id) VALUES ('$t', '$entry', ${l["line_no"]}, '${debitAccount ?: l["account_id"]}', " +
                            "${l["credit"]}, 0, " +
                            "${value(branch ?: l["branch_id"])}, ${value(l["cost_center_id"])})"
                    }.toTypedArray(),
                "INSERT INTO receipt_return (id, tenant_id, receipt_id, return_date, amount, credit_account_id, reason, " +
                    "statement_line_id, entry_id, created_by) VALUES ('$id', '$t', '$receipt', '$date', ${rowAmount ?: amount}, " +
                    "'${rowCredit ?: head["debit_account_id"]}', 'Devuelto', ${value(statementLine)}, '$entry', '$user')",
                "UPDATE receipt SET status = 'DEVUELTO', updated_at = now(), updated_by = '$user', version = version + 1 " +
                    "WHERE id = '$receipt'",
                "SET CONSTRAINTS receipt_return_check_tg IMMEDIATE",
            )
        }

        // A return written by hand as the application writes it passes (and is kept: the balances follow it).
        val balance = c.balance()
        assertNull(c.ownerError(*forge(cheque)))
        assertEquals("DEVUELTO", r.status(cheque))
        assertEquals(balance + 100_000, c.balance())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())

        // The return's guard: only of a posted cheque receipt, of its amount and account, not before it; one live per receipt.
        refused(*forge(transfer), expect = "only a posted cheque receipt is returned")
        refused(*forge(voided), expect = "only a posted cheque receipt is returned")
        refused(*forge(cheque), expect = "only a posted cheque receipt is returned")
        refused(*forge(cheque2, rowAmount = 49_999), expect = "of its receipt's amount and credits the account the receipt debited")
        refused(
            *forge(cheque2, rowCredit = c.account(Codes.CASH)),
            expect = "of its receipt's amount and credits the account the receipt debited",
        )
        refused(*forge(cheque2, date = c.today().minusDays(1)), expect = "not dated before its receipt")

        // The receipt's status guard and the deferred state check: DEVUELTO exactly while a registered return names it.
        refused(
            "UPDATE receipt SET status = 'DEVUELTO', version = version + 1 WHERE id = '$cheque2'",
            expect = "DEVUELTO exactly while a registered return names it",
        )
        refused(
            "UPDATE receipt SET status = 'CONTABILIZADO', version = version + 1 WHERE id = '$returned'",
            expect = "DEVUELTO exactly while a registered return names it",
        )
        refused(
            "UPDATE receipt SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '$user', version = version + 1 " +
                "WHERE id = '$returned'",
            expect = "is not a change of BR-SAL-020",
        )
        refused(
            "UPDATE receipt SET status = 'DEVUELTO', reference = 'X', version = version + 1 WHERE id = '$cheque2'",
            expect = "changes only the status",
        )
        refused(*forge(cheque2).dropLast(2).toTypedArray(), "SET CONSTRAINTS ALL IMMEDIATE", expect = "DEVUELTO exactly while")

        // The return's columns are frozen but for its void; no delete.
        refused(
            "UPDATE receipt_return SET amount = amount + 1, version = version + 1 WHERE receipt_id = '$returned'",
            expect = "is not a change",
        )
        listOf("amount = amount + 1", "return_date = return_date + 1", "credit_account_id = '${c.account(Codes.CASH)}'").forEach {
            refused(
                "UPDATE receipt_return SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$user', " +
                    "updated_at = now(), updated_by = '$user', $it, version = version + 1 WHERE receipt_id = '$returned'",
                expect = "changes only its own columns",
            )
        }
        refused("DELETE FROM receipt_return WHERE receipt_id = '$returned'", expect = "")

        // The return and its entry: the entry is not voided alone; its lines are the receipt's mirrored.
        val live = r.returnsOf(returned).single()
        val entry = live["entry_id"]
        val aj = (c.counter("RV") ?: 0) + 1
        val reversal = UUID.randomUUID()
        refused(
            if (c.counter("RV") == null) {
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'RV', 2026, 1)"
            } else {
                "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'RV' AND year = 2026"
            },
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                "'RV-2026-${"%06d".format(aj)}', 'RV', 'REVERSAL', entry_date, period_id, 'POSTED', 'GTQ', total, line_count, number, " +
                "id, now(), '$user', now(), '$user' FROM journal_entry WHERE id = '$entry'",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id) SELECT " +
                "tenant_id, '$reversal', line_no, account_id, credit, debit, branch_id, cost_center_id FROM journal_entry_line " +
                "WHERE entry_id = '$entry'",
            "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', version = version + 1 " +
                "WHERE id = '$entry'",
            expect = "posted while registered and voided once annulled",
        )
        refused(
            *forge(cheque2, debitAccount = c.account(Codes.RECEIVABLES_SIBLING)),
            expect = "each debit copies the receipt's credit line",
        )
        refused(*forge(cheque2, branch = c.b2), expect = "each debit copies the receipt's credit line")
        refused(*forge(cheque2, credit = c.account(Codes.CASH)), expect = "credits the amount on the receipt's bank account first")
        // The journal's side: an entry naming a return that does not name it back; and the ledger's check of the document's purpose.
        refused(
            *forge(
                cheque2,
            ).take(4)
                .map { it.replace(Regex("'RECEIPT_RETURN', '[0-9a-f-]{36}'"), "'RECEIPT_RETURN', '${UUID.randomUUID()}'") }
                .toTypedArray(),
            expect = "an entry of a cheque's return is that return's entry",
        )
        refused(*forge(cheque2, purpose = "COST"), expect = "journal_entry_document_ck")

        // BR-JRN-016's narrowness: an inactive account is let through only on a copied debit line, which must then be a copy; the
        // return's credit line keeps every test.
        c.owner("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE code = '${Codes.RECEIVABLES_THIRD}'")
        refused(*forge(cheque2, debitAccount = c.account(Codes.RECEIVABLES_THIRD)), expect = "each debit copies the receipt's credit line")
        refused(*forge(cheque2, credit = c.account(Codes.RECEIVABLES_THIRD)), expect = "active posting accounts")
        c.owner("UPDATE account SET status = 'ACTIVE', version = version + 1 WHERE code = '${Codes.RECEIVABLES_THIRD}'")

        // The line and its claim (BR-TRE-015, BR-TRE-016): recorded from a line, matched with it at once; a claim names a return
        // recorded from its line.
        refused(*forge(cheque2, statementLine = line), expect = "it is matched with it when it is recorded")
        refused(
            "INSERT INTO bank_statement_line_claim (id, tenant_id, statement_line_id, document_type, document_id, entry_id) " +
                "VALUES ('${UUID.randomUUID()}', '$t', '$line', 'RECEIPT_RETURN', '${live["id"]}', '$entry')",
            expect = "it names a cheque's return recorded from its line",
        )

        // A return from a line holds its claim while registered: the claim released alone is refused at commit.
        val fromLine = r.cheque(listOf(sale to 30_000L))
        val claimed = r.lineId(s, -30_000)
        r.returned(fromLine, r.body(line = claimed))
        refused(
            "UPDATE bank_statement_line_claim SET status = 'LIBERADA', released_at = now(), released_by = '$user' " +
                "WHERE statement_line_id = '$claimed'",
            expect = "it holds the line's claim while registered and releases it once annulled",
        )

        // The balance is the definer trigger's; the application role has no grant to delete or reshape a return.
        assertEquals("42501", c.asApp("UPDATE customer_balance SET balance = 0"))
        assertEquals("42501", c.asApp("DELETE FROM receipt_return"))
        val privileges =
            c
                .query(
                    "SELECT has_table_privilege('bba_app', 'receipt_return', 'DELETE') AS d, " +
                        "has_column_privilege('bba_app', 'receipt_return', 'amount', 'UPDATE') AS a, " +
                        "has_column_privilege('bba_app', 'receipt_return', 'receipt_id', 'UPDATE') AS r, " +
                        "has_column_privilege('bba_app', 'receipt_return', 'status', 'UPDATE') AS s",
                ).single()
        assertEquals(listOf(false, false, false, true), listOf(privileges["d"], privileges["a"], privileges["r"], privileges["s"]))
        // Nothing changed by the refusals.
        assertEquals(balance + 100_000, c.balance())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        assertEquals(listOf("DEVUELTO", "CONTABILIZADO", "DEVUELTO"), listOf(cheque, cheque2, returned).map { r.status(it) })
        assertEquals("POSTED", r.entryOf("RECEIPT_RETURN", live["id"]!!)["status"])
        assertEquals(null, r.liveClaim(line))
    }
}
