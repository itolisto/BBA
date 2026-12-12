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
 * Slice 14f stage 1 (migration `sal_receipt_vat_withheld`, BR-SAL-035): the database keeps a receipt's withholding, its applications'
 * certificates, its entry's line 2 and a cheque return's mirror of it, whoever writes them. Each break runs as the owner role in one
 * transaction and asserts the refusing check's own text. The clock is noon of 2026-11-26 in Guatemala.
 */
class ReceiptVatWithholdingDatabaseApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    /** One application of a forged receipt: its sale, the amount it applies, the IVA it withholds and its certificate's date. */
    private data class Part(
        val sale: String,
        val amount: Long,
        val withheld: Long = 0,
        val certificate: LocalDate? = LocalDate.of(2026, 11, 26),
    )

    @Test
    fun `TC-SAL-009-26 the database keeps the receipt's withholding`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        val t = c.tenant
        val user = UUID.randomUUID()
        val till = UUID.randomUUID()
        c.owner(
            "INSERT INTO cash_session (id, tenant_id, number, branch_id, terminal_id, cashier_id, opening_date, opened_at, " +
                "opening_float, created_by) VALUES ('$till', '$t', 'CAJ-2026-900001', '${c.b1}', " +
                "'${c.newTerminal(c.b1)}', '$user', '${c.today()}', now(), 0, '$user')",
        )
        val agent =
            c.customer().also {
                c.owner(
                    "UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '$it'",
                )
            }
        val open = r.sale(500_000, customer = agent)
        val early = r.sale(500_000, customer = agent, date = c.today().minusDays(2))
        val taken = r.sale(500_000, customer = agent)
        val plain = r.sale(500_000)
        val vat = c.query("SELECT vat_total FROM sale WHERE id = ?::uuid", open).single()["vat_total"].long()
        // A live withholding on `taken`, recorded by the application.
        r.desk.recorded(
            """{"customerId":"$agent","receiptDate":"${c.today()}","form":"EFECTIVO","branchId":"${c.b1}","amount":96000,""" +
                """"applications":[{"saleId":"$taken","amount":100000,"vatWithheld":{"amount":4000,"certificateNumber":"CR-1",""" +
                """"certificateDate":"${c.today()}"}}]}""",
        )
        val role = c.account("112020106")

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }

        fun value(v: Any?) = v?.let { "'$it'" } ?: "NULL"

        fun saleLine1(sale: String) =
            c
                .query(
                    "SELECT l.account_id, l.branch_id, l.cost_center_id FROM journal_entry_line l JOIN sale s ON s.entry_id = l.entry_id " +
                        "WHERE s.id = ?::uuid AND l.line_no = 1",
                    sale,
                ).single()

        /**
         * A cash receipt of [customer] written by hand as the application writes it: its entry IN (line 1 the money on the cash
         * account, line 2 the IVA withheld on [line2Account], the credits copying line 1 of each sale's entry), the receipt and its
         * applications. [withheld] replaces the receipt's `vat_withheld` (the money received keeps the applications' sum less it),
         * [account] its `vat_withheld_account_id`, [amount] its `amount`; [certificate] false leaves the certificates out.
         */
        fun forge(
            parts: List<Part>,
            customer: UUID = agent,
            withheld: Long = parts.sumOf { it.withheld },
            account: UUID? = if (withheld > 0) role else null,
            line2Account: UUID? = account,
            amount: Long = parts.sumOf { it.amount } - withheld,
            certificate: Boolean = true,
        ): Array<String> {
            val receipt = UUID.randomUUID()
            val entry = UUID.randomUUID()
            val w = if (withheld > 0) 1 else 0
            val date = c.today()
            val last = c.counter("IN", date.year)
            val number = "REC-${date.year}-9${(10_000..99_999).random()}"
            val lines =
                listOf(
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                        "VALUES ('$t', '$entry', 1, '${c.account(Codes.CASH)}', $amount, 0)",
                ) +
                    (
                        if (w == 1) {
                            listOf(
                                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                                    "VALUES ('$t', '$entry', 2, '$line2Account', $withheld, 0)",
                            )
                        } else {
                            emptyList()
                        }
                    ) +
                    parts.mapIndexed { index, part ->
                        val l = saleLine1(part.sale)
                        "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, " +
                            "cost_center_id) VALUES ('$t', '$entry', ${index + 2 + w}, '${l["account_id"]}', 0, ${part.amount}, " +
                            "${value(l["branch_id"])}, ${value(l["cost_center_id"])})"
                    }
            return arrayOf(
                if (last == null) {
                    "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'IN', ${date.year}, 1)"
                } else {
                    "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'IN' AND year = ${date.year}"
                },
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, created_at, created_by, updated_at, updated_by, document_type, document_id, " +
                    "document_purpose) VALUES ('$entry', '$t', 'IN-${date.year}-${"%06d".format((last ?: 0) + 1)}', 'IN', 'SALES', " +
                    "'$date', (SELECT id FROM accounting_period WHERE year = ${date.year} AND month = ${date.monthValue}), 'POSTED', " +
                    "'GTQ', ${amount + withheld}, ${parts.size + 1 + w}, '$number', now(), '$user', now(), '$user', 'RECEIPT', " +
                    "'$receipt', 'MAIN')",
                *lines.toTypedArray(),
                "INSERT INTO receipt (id, tenant_id, number, customer_id, receipt_date, form, debit_account_id, amount, vat_withheld, " +
                    "vat_withheld_account_id, application_count, entry_id, cash_session_id, created_by) VALUES ('$receipt', '$t', " +
                    "'$number', '$customer', '$date', 'EFECTIVO', '${c.account(Codes.CASH)}', $amount, $withheld, ${value(account)}, " +
                    "${parts.size}, '$entry', '$till', '$user')",
                *parts
                    .mapIndexed { index, part ->
                        val cert = part.withheld > 0 && certificate
                        "INSERT INTO receipt_application (tenant_id, receipt_id, line_no, sale_id, amount, vat_withheld, " +
                            "vat_certificate_number, vat_certificate_date) VALUES ('$t', '$receipt', ${index + 1}, '${part.sale}', " +
                            "${part.amount}, ${part.withheld}, ${if (cert) "'CR-${index + 1}'" else "NULL"}, " +
                            "${if (cert) value(part.certificate) else "NULL"})"
                    }.toTypedArray(),
                "SET CONSTRAINTS receipt_check_tg, receipt_application_check_tg IMMEDIATE",
            )
        }

        // A receipt with a withholding written as the application writes it passes, and the balance falls by the applications' sum.
        val balance = c.balance(agent)
        assertNull(c.ownerError(*forge(listOf(Part(open, 100_000, 4_000)))))
        assertEquals(balance - 100_000, c.balance(agent))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        val open2 = r.sale(500_000, customer = agent)

        // The columns' checks (a withholding with no account is the insert check's, a BEFORE trigger, below).
        refused(*forge(listOf(Part(open2, 100_000)), withheld = 0, account = role), expect = "receipt_vat_withheld_account_ck")
        refused(*forge(listOf(Part(open2, 100_000, 4_000)), certificate = false), expect = "receipt_application_vat_certificate_ck")
        refused(
            *forge(listOf(Part(open2, 1_000, 1_001)), withheld = 1_001, amount = 1),
            expect = "receipt_application_vat_withheld_ck",
        )

        // The insert check: the role's account, and an agent's receipt only.
        refused(
            *forge(listOf(Part(open2, 100_000, 4_000)), account = c.account("112020101")),
            expect = "the IVA withheld is debited to the account the VAT_WITHHELD_RECEIVED role names (BR-SAL-035)",
        )
        refused(
            *forge(listOf(Part(open2, 100_000, 4_000)), account = null, line2Account = role),
            expect = "the IVA withheld is debited to the account the VAT_WITHHELD_RECEIVED role names (BR-SAL-035)",
        )
        refused(
            *forge(listOf(Part(plain, 100_000, 4_000)), customer = c.credit),
            expect = "only an approved (ACTIVO) customer marked a withholding agent withholds IVA (BR-SAL-035)",
        )
        // The security review of 2026-12-11: an agent that is not ACTIVO (here stopped, INACTIVO) withholds nothing.
        c.owner(
            "UPDATE customer SET status = 'INACTIVO', stop_reason = 'Prueba', stopped_at = now(), version = version + 1 " +
                "WHERE id = '$agent'",
        )
        refused(
            *forge(listOf(Part(open2, 100_000, 4_000))),
            expect = "only an approved (ACTIVO) customer marked a withholding agent withholds IVA (BR-SAL-035)",
        )
        c.owner(
            "UPDATE customer SET status = 'ACTIVO', stop_reason = NULL, stopped_at = NULL, version = version + 1 WHERE id = '$agent'",
        )

        // The applications' agreement: the sum, the withholdings, the certificate's dates.
        refused(
            *forge(listOf(Part(open2, 100_000, 4_000)), amount = 96_001),
            expect = "its amount plus the IVA withheld is not its applications' sum (BR-SAL-017)",
        )
        refused(
            *forge(listOf(Part(open2, 100_000, 4_000)), withheld = 4_001),
            expect = "its IVA withheld is not its applications' withholdings (BR-SAL-035)",
        )
        refused(
            *forge(listOf(Part(early, 100_000, 4_000, certificate = c.today().minusDays(3)))),
            expect = "a withholding certificate is dated between its sale's date and the receipt's (BR-SAL-035)",
        )
        refused(
            *forge(listOf(Part(open2, 100_000, 4_000, certificate = c.today().plusDays(1)))),
            expect = "a withholding certificate is dated between its sale's date and the receipt's (BR-SAL-035)",
        )

        // What a sale's live receipts hold: one withholding, at most 15 % of its IVA, half up (the security review of 2026-12-11).
        refused(*forge(listOf(Part(taken, 100_000, 1_000))), expect = "posted receipts withhold its IVA; at most one does (BR-SAL-035)")
        val cap = (vat * 1_500 + 5_000) / 10_000
        refused(
            *forge(listOf(Part(open2, 100_000, cap + 1))),
            expect = "is above 15 % of its IVA $vat, $cap (BR-SAL-035)",
        )
        refused(*forge(listOf(Part(open2, 100_000, vat))), expect = "is above 15 % of its IVA $vat, $cap (BR-SAL-035)")
        val atCap = r.sale(500_000, customer = agent)
        assertNull(c.ownerError(*forge(listOf(Part(atCap, 100_000, cap)))), "exactly the cap passes")

        // The entry: line 2 on the withholding's account, and the entry's total.
        refused(
            *forge(listOf(Part(open2, 100_000, 4_000)), line2Account = c.account("112020101")),
            expect = "its entry debits the amount on its account first, then the IVA withheld",
        )
        refused(
            *forge(listOf(Part(open2, 100_000, 4_000)))
                .map { it.replace(Regex(", 'GTQ', 100000, "), ", 'GTQ', 96000, ") }
                .toTypedArray(),
            expect = "its entry must be its own, of its date and amount",
        )

        // The application role writes the new columns only at the insert.
        val privileges =
            c
                .query(
                    "SELECT has_column_privilege('bba_app', 'receipt', 'vat_withheld', 'UPDATE') AS a, " +
                        "has_column_privilege('bba_app', 'receipt_application', 'vat_withheld', 'UPDATE') AS b, " +
                        "has_column_privilege('bba_app', 'receipt', 'vat_withheld', 'INSERT') AS c",
                ).single()
        assertEquals(listOf(false, false, true), listOf(privileges["a"], privileges["b"], privileges["c"]))
        // The owner cannot rewrite a posted withholding either: receipt_guard and the application guard, not restated, freeze them.
        refused(
            "UPDATE receipt SET vat_withheld = 3000 WHERE id = (SELECT receipt_id FROM receipt_application WHERE sale_id = '$taken')",
            expect = "is not a change of BR-SAL-020",
        )
        refused(
            "UPDATE receipt_application SET vat_certificate_number = 'CR-2', vat_certificate_date = vat_certificate_date - 1 " +
                "WHERE sale_id = '$taken'",
            expect = "an application is written once with its receipt",
        )
        assertEquals(
            balance - 100_000 + 500_000 + 500_000 - 100_000,
            c.balance(agent),
            "the two forged receipts kept, and open2's and atCap's sales",
        )
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-011-20 the database keeps a returned cheque's withholding`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        val t = c.tenant
        val user = UUID.randomUUID()
        val agent =
            c.customer().also {
                c.owner(
                    "UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '$it'",
                )
            }
        val sale = r.sale(500_000, customer = agent)

        fun cheque(): String =
            r.desk
                .record(
                    """{"customerId":"$agent","receiptDate":"${c.today()}","form":"CHEQUE","bankAccountId":"${c.bank}",""" +
                        """"reference":"CHQ-${(100_000..999_999).random()}","amount":96000,"applications":[{"saleId":"$sale",""" +
                        """"amount":100000,"vatWithheld":{"amount":4000,"certificateNumber":"CR-1","certificateDate":"${c.today()}"}}]}""",
                    by = r.treasurer,
                ).andExpect(status().isCreated)
                .read("$.id")

        val receipt = cheque()

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }

        /**
         * The return of [receipt] written by hand as the application writes it: line 1 the money's credit on the bank, line 2 the IVA
         * withheld's credit on [line2Account] (left out with [dropLine2]), then the debits copying the receipt's credit lines.
         */
        fun forge(
            line2Account: UUID = c.account("112020106"),
            dropLine2: Boolean = false,
        ): Array<String> {
            val head = c.query("SELECT number, debit_account_id, entry_id FROM receipt WHERE id = ?::uuid", receipt).single()
            val credits =
                c.query(
                    "SELECT line_no, account_id, credit, branch_id, cost_center_id FROM journal_entry_line WHERE entry_id = ? " +
                        "AND credit > 0 ORDER BY line_no",
                    head["entry_id"],
                )
            val id = UUID.randomUUID()
            val entry = UUID.randomUUID()
            val date = c.today()
            val last = c.counter("EG", date.year)
            val lineCount = credits.size + if (dropLine2) 1 else 2
            val total = if (dropLine2) 96_000 else 100_000
            return listOfNotNull(
                if (last == null) {
                    "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'EG', ${date.year}, 1)"
                } else {
                    "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'EG' AND year = ${date.year}"
                },
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, created_at, created_by, updated_at, updated_by, document_type, document_id, " +
                    "document_purpose) VALUES ('$entry', '$t', 'EG-${date.year}-${"%06d".format((last ?: 0) + 1)}', 'EG', 'SALES', " +
                    "'$date', (SELECT id FROM accounting_period WHERE year = ${date.year} AND month = ${date.monthValue}), 'POSTED', " +
                    "'GTQ', $total, $lineCount, '${head["number"]}', now(), '$user', now(), '$user', 'RECEIPT_RETURN', '$id', 'MAIN')",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                    "VALUES ('$t', '$entry', 1, '${head["debit_account_id"]}', 0, 96000)",
                if (dropLine2) {
                    null
                } else {
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                        "VALUES ('$t', '$entry', 2, '$line2Account', 0, 4000)"
                },
                *credits
                    .map { l ->
                        "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, " +
                            "cost_center_id) VALUES ('$t', '$entry', ${l["line_no"]}, '${l["account_id"]}', ${l["credit"]}, 0, " +
                            "${l["branch_id"]?.let { "'$it'" } ?: "NULL"}, ${l["cost_center_id"]?.let { "'$it'" } ?: "NULL"})"
                    }.toTypedArray(),
                "INSERT INTO receipt_return (id, tenant_id, receipt_id, return_date, amount, credit_account_id, reason, entry_id, " +
                    "created_by) VALUES ('$id', '$t', '$receipt', '$date', 96000, '${head["debit_account_id"]}', 'Devuelto', '$entry', " +
                    "'$user')",
                "UPDATE receipt SET status = 'DEVUELTO', updated_at = now(), updated_by = '$user', version = version + 1 " +
                    "WHERE id = '$receipt'",
                "SET CONSTRAINTS receipt_return_check_tg IMMEDIATE",
            ).toTypedArray()
        }

        refused(*forge(line2Account = c.account("112020101")), expect = "then the IVA withheld, and each debit copies the receipt's credit")
        refused(*forge(dropLine2 = true), expect = "its entry must be its own, of its date and amount and the receipt's number")
        // As the application writes it, it passes, and the balance rises by the applications' sum.
        val balance = c.balance(agent)
        assertNull(c.ownerError(*forge()))
        assertEquals("DEVUELTO", r.status(receipt))
        assertEquals(balance + 100_000, c.balance(agent))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }
}
