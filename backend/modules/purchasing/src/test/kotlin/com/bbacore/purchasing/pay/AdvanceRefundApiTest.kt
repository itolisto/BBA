package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.body
import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 14c-1 part c: an advance's refund (UC-PAY-031..034, UC-PAY-028 as revised, UC-PAY-004 E18 and UC-PAY-010 E13 as revised;
 * BR-PAY-031, BR-PAY-045, BR-TRE-016, BR-TRE-018, BR-APR-007; the migration `pay_advance_refund`).
 */
class AdvanceRefundApiTest : AbstractApiTest() {
    private class Desk(
        val d: PaymentDesk,
    ) {
        val c: PayCompany get() = d.c
        val recorder: TestClient by lazy { d.person(ADV_READ, ADV_CREATE) }
        val refunder: TestClient by lazy { d.person(ADV_READ, REFUND_CREATE) }
        val voider: TestClient by lazy { d.person(ADV_READ, REFUND_VOID) }
        val reader: TestClient by lazy { d.person(ADV_READ) }

        /** TESORERIA with the reconciliation: imports statements and records a refund from a line. */
        val treasurer: TestClient by lazy { d.person(ADV_READ, REFUND_CREATE, REFUND_VOID, "bank.read", "bank.reconcile") }

        /** The payment that paid each advance. */
        val payment = mutableMapOf<String, String>()

        fun advance(
            amount: Long = 500_000,
            supplier: UUID = c.supplier,
            kind: String = "PROVEEDOR",
            paid: Boolean = true,
        ): String {
            val body =
                """{"kind":"$kind","supplierId":"$supplier","branchId":"${c.b1}","advanceDate":"${c.today()}","amount":$amount,""" +
                    """"purpose":"Anticipo de compra"}"""
            val id = recorder.post(ADVANCES, body, key()).andExpect(status().isCreated).read<String>("$.id")
            if (paid) {
                val line = """{"kind":"ANTICIPO","advanceId":"$id","amount":$amount}"""
                payment[id] =
                    d.posted(
                        """{"supplierId":"$supplier","bankAccountId":"${c.bank}","method":"CHEQUE","reference":"${reference()}",""" +
                            """"paymentDate":"${c.today()}","lines":[$line]}""",
                    )
            }
            return id
        }

        fun body(
            advance: String,
            amount: Long,
            reference: String = reference(),
            bank: UUID = c.bank,
            date: LocalDate? = null,
            line: UUID? = null,
        ): String =
            """{"advanceId":"$advance","bankAccountId":"$bank","amount":$amount,"reference":"$reference"""" +
                (date?.let { ""","refundDate":"$it"""" } ?: "") + (line?.let { ""","statementLineId":"$it"""" } ?: "") + "}"

        fun record(
            body: String,
            by: TestClient = refunder,
        ): ResultActions = by.post(REFUNDS, body, key())

        fun refunded(
            advance: String,
            amount: Long,
            reference: String = reference(),
        ): String = record(body(advance, amount, reference)).andExpect(status().isCreated).read("$.id")

        fun get(refund: String): ResultActions = reader.get("$REFUNDS/$refund").andExpect(status().isOk)

        fun void(
            refund: String,
            by: TestClient = voider,
            version: Long = get(refund).read<Number>("$.version").toLong(),
        ): ResultActions = by.post("$REFUNDS/$refund/void", """{"reason":"Depósito equivocado"}""", ifMatch(version))

        fun balance(advance: String): Long = reader.get("$ADVANCES/$advance").read<Number>("$.balance").toLong()

        fun row(refund: String): Map<String, Any?> = c.query("SELECT * FROM advance_refund WHERE id = ?::uuid", refund).single()

        fun lines(refund: String): List<List<Any?>> =
            c.entryLines(row(refund)["entry_id"]).map { listOf(it["code"], it["debit"].long(), it["credit"].long(), it["branch_id"]) }

        /** The statement of [month]'s month (the current one) of [bank] with [lines] (date, amount), imported as the treasurer. */
        fun statement(
            lines: List<Pair<LocalDate, Long>>,
            bank: UUID = c.bank,
            month: LocalDate = c.today(),
        ): UUID {
            val today = month
            val body =
                """{"year":${today.year},"month":${today.monthValue},"source":"MANUAL","openingBalance":0,""" +
                    """"lines":[${lines.joinToString(",") { (d, a) -> """{"date":"$d","amount":$a}""" }}]}"""
            val result = treasurer.post("/api/v1/bank-accounts/$bank/statements", body, key())
            check(result.andReturn().response.status in setOf(200, 201)) { result.body() }
            return UUID.fromString(result.read("$.id"))
        }

        fun lineOf(
            statement: UUID,
            amount: Long,
        ): UUID =
            c
                .query("SELECT id FROM bank_statement_line WHERE statement_id = ? AND amount = ? ORDER BY id LIMIT 1", statement, amount)
                .single()["id"] as UUID

        fun lineRow(line: UUID): Map<String, Any?> = c.query("SELECT status, match_id FROM bank_statement_line WHERE id = ?", line).single()

        fun events(
            refund: String,
            action: String,
        ): List<Map<String, Any?>> =
            c.query(
                "SELECT action, severity, after::text AS after FROM audit_event WHERE entity_id = ?::uuid AND action = ?",
                refund,
                action,
            )
    }

    private fun desk(): Desk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        val d = Desk(PaymentDesk(PayCompany(clock, signer), signer))
        d.c.role("ADVANCES", ADVANCES_ACCOUNT)
        return d
    }

    @Test
    fun `TC-PAY-033-01 a refund posts the bank's debit and the advance's credit and lowers its balance`() {
        val a = desk()
        val c = a.c
        val advance = a.advance(500_000)
        val recorded = a.record(a.body(advance, 200_000, reference = "DEP-77")).andExpect(status().isCreated)
        val id = recorded.read<String>("$.id")
        assertTrue(recorded.read<String>("$.number").matches(Regex("^RAN-${c.today().year}-\\d{6}$")))
        assertEquals("CONTABILIZADO", recorded.read<String>("$.status"))
        assertEquals(c.today().toString(), recorded.read<String>("$.refundDate"), "today when no date is given")
        assertEquals("DEP-77", recorded.read<String>("$.reference"))
        assertEquals(a.payment.getValue(advance), recorded.read<String>("$.payment.id"))
        assertEquals(c.supplier.toString(), recorded.read<String>("$.supplier.id"))
        assertEquals(300_000L, recorded.read<Number>("$.advance.balance").toLong())
        assertEquals("POSTED", recorded.read<String>("$.entry.status"))
        assertNull(recorded.read<Any?>("$.reversal"))
        assertNotNull(recorded.andReturn().response.getHeader("ETag"))

        // The entry: IN, the bank's ledger account debited with no dimension, the advance's account credited with its branch.
        assertEquals(
            listOf(listOf(Codes.BANK, 200_000L, 0L, null), listOf(ADVANCES_ACCOUNT, 0L, 200_000L, c.b1)),
            a.lines(id),
        )
        val entry = c.query("SELECT type, origin, reference, document_type FROM journal_entry WHERE id = ?", a.row(id)["entry_id"]).single()
        assertEquals(listOf("IN", "PURCHASING", recorded.read<String>("$.number"), "ADVANCE_REFUND"), entry.values.toList())

        // UC-PAY-028: the advance shows what was refunded and the refund.
        val page = a.reader.get("$ADVANCES/$advance").andExpect(status().isOk)
        assertEquals(300_000L, page.read<Number>("$.balance").toLong())
        assertEquals(200_000L, page.read<Number>("$.refunded").toLong())
        assertEquals(listOf(id), page.read<List<String>>("$.refunds[*].id"))
        assertEquals("PAGADO", page.read<String>("$.status"))

        // The deposit's reference is claimed on the bank account (BR-TRE-018); the audit event is critical.
        val claim = c.query("SELECT voucher_kind, document_type FROM bank_reference WHERE document_id = ?::uuid", id).single()
        assertEquals(listOf("DEPOSITO", "ADVANCE_REFUND"), claim.values.toList())
        assertEquals("CRITICAL", a.events(id, "advance_refund.record").single()["severity"])

        // The rest refunded whole; then nothing is left (E6).
        a.refunded(advance, 300_000)
        assertEquals(0L, a.balance(advance))
        a.record(a.body(advance, 1)).refused(422, "PAY_REFUND_ABOVE_BALANCE").also {
            assertEquals(0, it.read<Number>("$.params.available").toInt())
        }
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-033-02 refusals`() {
        val a = desk()
        val c = a.c
        val advance = a.advance(100_000)

        // E2: the body's faults in one answer.
        a.record("""{"amount":0,"reference":""}""").refused(400, "VALIDATION_FAILED").also {
            val fields = it.fieldErrors().map { e -> e.first }.toSet()
            assertTrue(fields.containsAll(setOf("advanceId", "bankAccountId", "amount", "reference")), fields.toString())
        }
        // E6: above the open balance.
        a.record(a.body(advance, 100_001)).refused(422, "PAY_REFUND_ABOVE_BALANCE").also {
            assertEquals(100_000, it.read<Number>("$.params.available").toInt())
        }
        // E5: an advance not paid.
        val pending = a.advance(50_000, paid = false)
        a.record(a.body(pending, 1)).refused(409, "PAY_ADVANCE_STATUS_INVALID").also {
            assertEquals("PENDIENTE_PAGO", it.read<String>("$.params.status"))
        }
        // E3: an advance or a bank account that is none of the company's; an inactive bank account.
        assertEquals(
            listOf("advanceId" to "REFERENCE_NOT_FOUND"),
            a.record(a.body(UUID.randomUUID().toString(), 1)).refused(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            listOf("bankAccountId" to "REFERENCE_NOT_FOUND"),
            a.record(a.body(advance, 1, bank = UUID.randomUUID())).refused(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            listOf("bankAccountId" to "REFERENCE_INACTIVE"),
            a.record(a.body(advance, 1, bank = c.closedBank)).refused(400, "VALIDATION_FAILED").fieldErrors(),
        )
        // E9: never before the payment that paid the advance, never after today.
        assertEquals(
            listOf("refundDate" to "OUT_OF_RANGE"),
            a.record(a.body(advance, 1, date = c.today().minusDays(1))).refused(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            listOf("refundDate" to "OUT_OF_RANGE"),
            a.record(a.body(advance, 1, date = c.today().plusDays(1))).refused(400, "VALIDATION_FAILED").fieldErrors(),
        )
        // E10: a deposit reference another live document holds on the account (BR-TRE-018).
        a.refunded(advance, 10_000, reference = "DEP-1")
        a.record(a.body(advance, 10_000, reference = "dep-1")).refused(409, "TRE_REFERENCE_DUPLICATE")
        // E1: the permission; E7: a statement line needs bank.read and bank.reconcile.
        a.record(a.body(advance, 1), by = a.reader).refused(403, "AUTH_FORBIDDEN")
        a.record(a.body(advance, 1, line = UUID.randomUUID())).refused(403, "AUTH_FORBIDDEN").also {
            assertEquals("bank.read", it.read<String>("$.params.permission"))
        }
        // Another company's advance is none of this one's.
        val other = desk()
        val foreign = other.advance(10_000)
        assertEquals(
            listOf("advanceId" to "REFERENCE_NOT_FOUND"),
            a.record(a.body(foreign, 1)).refused(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(90_000L, a.balance(advance))
        assertEquals(
            1,
            c
                .query("SELECT count(*) AS n FROM advance_refund")
                .single()["n"]
                .long()
                ?.toInt(),
        )

        // E4: the advance's branch inactive, or the account it lives on (the entry's credit carries both).
        TestDimensions.setActive(c.tenant, "branch", c.b1, false)
        a.record(a.body(advance, 1)).refused(422, "PAY_ADVANCE_NOT_ALLOWED").also {
            assertEquals("BRANCH_INACTIVE", it.read<String>("$.params.reason"))
        }
        TestDimensions.setActive(c.tenant, "branch", c.b1, true)
        // The role still names the account, so its guard is set aside for the fixture (the advance keeps the account it was paid on).
        c.owner(
            "ALTER TABLE account DISABLE TRIGGER account_system_role_guard_tg",
            "ALTER TABLE account DISABLE TRIGGER account_status_guard_tg",
            "UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE id = '${c.account(ADVANCES_ACCOUNT)}'",
            "ALTER TABLE account ENABLE TRIGGER account_status_guard_tg",
            "ALTER TABLE account ENABLE TRIGGER account_system_role_guard_tg",
        )
        a.record(a.body(advance, 1)).refused(422, "PAY_ADVANCE_NOT_ALLOWED").also {
            assertEquals("ACCOUNT", it.read<String>("$.params.reason"))
            assertEquals(ADVANCES_ACCOUNT, it.read<String>("$.params.account"))
        }
        c.owner("UPDATE account SET status = 'ACTIVE', version = version + 1 WHERE id = '${c.account(ADVANCES_ACCOUNT)}'")
        a.refunded(advance, 1)
    }

    @Test
    fun `TC-PAY-033-03 a refund may return the ISR to recover, and then holds the invoice's void (UC-PAY-004 E18)`() {
        val a = desk()
        val c = a.c
        val supplier = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO", fiscalVerified = true)
        val advance = a.advance(10_000, supplier = supplier)
        // The invoice applies the 10 000 and withholds 50 000 of ISR, which stays on the advance to recover.
        val invoice =
            c.recorded(
                c.body(listOf(c.expense(1_120_000)), supplier = supplier, vatCredit = true, extra = """"advanceId":"$advance""""),
            )
        assertEquals(50_000L, a.balance(advance))
        val refund = a.record(a.body(advance, 50_000)).andExpect(status().isCreated)
        assertEquals(0L, a.balance(advance))
        c.void(invoice).refused(409, "PAY_ADVANCE_IN_USE").also {
            assertEquals(refund.read<String>("$.number"), it.read<String>("$.params.document"))
        }
        a.void(refund.read("$.id")).andExpect(status().isOk)
        c.voided(invoice)
        assertEquals(10_000L, a.balance(advance))
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-033-04 a refund recorded from a statement line is matched with it, and its void frees the line`() {
        val a = desk()
        val c = a.c
        val advance = a.advance(300_000)
        val today = c.today()
        val statement = a.statement(listOf(today to 120_000L, today to 999L))
        val line = a.lineOf(statement, 120_000)

        // E8: the line's amount is the refund's; a line of another bank account is refused.
        a.record(a.body(advance, 100_000, line = line), by = a.treasurer).refused(422, "TRE_LINE_AMOUNT_MISMATCH")
        a.record(a.body(advance, 120_000, bank = c.otherBank, line = line), by = a.treasurer).refused(409, "TRE_LINE_STATUS_INVALID").also {
            assertEquals("OTHER_ACCOUNT", it.read<String>("$.params.reason"))
        }

        val recorded = a.record(a.body(advance, 120_000, line = line), by = a.treasurer).andExpect(status().isCreated)
        val id = recorded.read<String>("$.id")
        assertEquals(line.toString(), recorded.read<String>("$.statementLineId"))
        assertEquals(today.toString(), recorded.read<String>("$.refundDate"))
        assertEquals("CONCILIADA", a.lineRow(line)["status"])
        assertNotNull(a.lineRow(line)["match_id"])
        val claim = c.query("SELECT status, document_type FROM bank_statement_line_claim WHERE document_id = ?::uuid", id).single()
        assertEquals(listOf("ACTIVA", "ADVANCE_REFUND"), claim.values.toList())
        // The line is taken: a second refund from it is refused.
        a.record(a.body(advance, 120_000, line = line), by = a.treasurer).refused(409, "TRE_LINE_STATUS_INVALID")

        // UC-TRE-021: the refund's book item shows its reference and the supplier; it is in no chain, nor is the payment (security
        // review of stage c: a refund recorded by hand is not backed by a bank credit, so it never joins its payment's chain).
        fun items(matched: Boolean): List<Map<String, Any?>> =
            a.treasurer
                .get("/api/v1/bank-statements/$statement/book-items", "size" to "200", "matched" to "$matched")
                .andExpect(status().isOk)
                .read("$.items")
        val item = items(true).single { (it["document"] as Map<*, *>?)?.get("id") == id }
        assertEquals(recorded.read<String>("$.reference"), item["bankReference"])
        assertEquals(recorded.read<String>("$.supplier.legalName"), item["party"])
        val payment = a.payment.getValue(advance)
        assertNull(item["chain"])
        val paid = items(false).single { (it["document"] as Map<*, *>?)?.get("id") == payment }
        assertNull(paid["chain"], "a refund gives its payment no chain")

        // The void releases the claim (BR-TRE-016); the match stays, its entry and the reversal both posted (UC-TRE-011 A2).
        a.void(id, by = a.treasurer).refused(422, "JRN_VOID_BY_AUTHOR")
        a.void(id).andExpect(status().isOk)
        assertEquals("LIBERADA", c.query("SELECT status FROM bank_statement_line_claim WHERE document_id = ?::uuid", id).single()["status"])
        assertNotNull(a.lineRow(line)["match_id"])
        assertEquals(300_000L, a.balance(advance))
    }

    @Test
    fun `TC-PAY-034-01 another person voids a refund, its entry reversed and its reference freed`() {
        val a = desk()
        val c = a.c
        val advance = a.advance(100_000)
        val id = a.refunded(advance, 40_000, reference = "DEP-9")
        assertEquals(60_000L, a.balance(advance))

        // E4: its recorder does not void it (BR-APR-007), whatever they hold.
        val both = a.d.person(ADV_READ, REFUND_CREATE, REFUND_VOID)
        val own = a.record(a.body(advance, 1_000), by = both).andExpect(status().isCreated).read<String>("$.id")
        a.void(own, by = both).refused(422, "JRN_VOID_BY_AUTHOR")
        a.void(own).andExpect(status().isOk)
        // E1: the permission; E5: a stale version.
        a.void(id, by = a.refunder).refused(403, "AUTH_FORBIDDEN")
        a.void(id, version = 7).refused(412, "VERSION_CONFLICT")

        val voided = a.void(id).andExpect(status().isOk)
        assertEquals("ANULADO", voided.read<String>("$.status"))
        assertEquals("VOIDED", voided.read<String>("$.entry.status"))
        assertNotNull(voided.read<String>("$.reversal.number"))
        assertEquals("Depósito equivocado", voided.read<String>("$.voidReason"))
        assertEquals(c.idOf(a.voider).toString(), voided.read<String>("$.voidedBy.id"))
        assertEquals(100_000L, a.balance(advance))
        assertEquals(
            0L,
            a.reader
                .get("$ADVANCES/$advance")
                .read<Number>("$.refunded")
                .toLong(),
        )
        assertEquals("CRITICAL", a.events(id, "advance_refund.void").single()["severity"])
        // E3: voided once.
        a.void(id).refused(409, "PAY_REFUND_STATUS_INVALID").also { assertEquals("ANULADO", it.read<String>("$.params.status")) }
        // BR-TRE-018: the void freed its deposit reference.
        a.refunded(advance, 1_000, reference = "DEP-9")
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-010-19 no void of the payment of an advance a live refund returns (E13)`() {
        val a = desk()
        val advance = a.advance(100_000)
        val refund = a.record(a.body(advance, 30_000)).andExpect(status().isCreated)
        val payment = a.payment.getValue(advance)
        a.d.void(payment).refused(409, "PAY_ADVANCE_IN_USE").also {
            assertEquals(refund.read<String>("$.number"), it.read<String>("$.params.document"))
        }
        assertEquals("CONTABILIZADO", a.d.status(payment))
        a.void(refund.read("$.id")).andExpect(status().isOk)
        a.d.void(payment).andExpect(status().isOk)
        assertEquals("PENDIENTE_PAGO", a.reader.get("$ADVANCES/$advance").read<String>("$.status"))
    }

    @Test
    fun `TC-PAY-031-01 the list, by date then number descending, with its filters`() {
        val a = desk()
        val first = a.advance(100_000)
        val second = a.advance(100_000)
        val r1 = a.refunded(first, 1_000)
        val r2 = a.refunded(second, 2_000)
        val r3 = a.refunded(first, 3_000)
        a.void(r2).andExpect(status().isOk)

        // Same date: the later number first (the tie broken by number, then id).
        assertEquals(
            listOf(r3, r2, r1),
            a.reader
                .get(REFUNDS)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id"),
        )
        assertEquals(listOf(r1, r3), a.reader.get(REFUNDS, "advanceId" to first, "sort" to "amount").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(r2), a.reader.get(REFUNDS, "status" to "ANULADO").read<List<String>>("$.items[*].id"))
        val number = a.get(r1).read<String>("$.number")
        assertEquals(listOf(r1), a.reader.get(REFUNDS, "q" to number.lowercase()).read<List<String>>("$.items[*].id"))
        a.reader.get(REFUNDS, "sort" to "reference").refused(400, "SORT_FIELD_INVALID")
        a.reader.get(REFUNDS, "status" to "VIVO").refused(400, "QUERY_PARAM_INVALID")
        // UC-PAY-032: one of another company is not found; the permission.
        desk().reader.get("$REFUNDS/$r1").refused(404, "RESOURCE_NOT_FOUND")
        a.d
            .person(PAY_READ)
            .get(REFUNDS)
            .refused(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-PAY-033-05 the database keeps the refund`() {
        val a = desk()
        val c = a.c
        val advance = a.advance(100_000)
        val refund = a.refunded(advance, 40_000)

        fun unguarded(
            vararg sql: String,
            tables: List<String> = listOf("advance_refund", "advance"),
        ): String? =
            c.ownerError(
                *tables.map { "ALTER TABLE $it DISABLE TRIGGER ${it}_guard_tg" }.toTypedArray(),
                *sql,
                "SET CONSTRAINTS ALL IMMEDIATE",
                *tables.map { "ALTER TABLE $it ENABLE TRIGGER ${it}_guard_tg" }.toTypedArray(),
            )

        // advance_refund_guard: frozen while posted; voided on its own columns only, by another person; never deleted.
        refusedWith(
            c.ownerError("UPDATE advance_refund SET amount = 1, version = version + 1 WHERE id = '$refund'"),
            "CONTABILIZADO to CONTABILIZADO is not a change of BR-PAY-031",
        )
        refusedWith(
            c.ownerError(
                "UPDATE advance_refund SET status = 'ANULADO', amount = 1, void_reason = 'x', voided_at = now(), updated_at = now(), " +
                    "voided_by = gen_random_uuid(), updated_by = voided_by, version = version + 1 WHERE id = '$refund'",
            ),
            "a void changes only its own columns",
        )
        refusedWith(
            c.ownerError(
                "UPDATE advance_refund SET status = 'ANULADO', void_reason = 'x', voided_at = now(), updated_at = now(), " +
                    "voided_by = created_by, updated_by = created_by, version = version + 1 WHERE id = '$refund'",
            ),
            "its recorder does not void it",
        )
        refusedWith(
            c.ownerError(
                "UPDATE advance_refund SET status = 'ANULADO', void_reason = 'x', voided_at = now(), updated_at = now(), " +
                    "voided_by = gen_random_uuid(), updated_by = gen_random_uuid(), version = version + 1 WHERE id = '$refund'",
            ),
            "a void is recorded for its updater, the version up by one",
        )
        // advance_refund_void_ck, behind the guard: a void names its voider, never the recorder.
        refusedWith(
            unguarded(
                "UPDATE advance_refund SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = created_by " +
                    "WHERE id = '$refund'",
            ),
            "advance_refund_void_ck",
        )
        refusedWith(c.ownerError("DELETE FROM advance_refund WHERE id = '$refund'"), "advance_refund: a row is never deleted")
        refusedWith(c.ownerError("TRUNCATE advance_refund"), "advance_refund: never truncated")
        // advance_refund_agrees: on the advance's own account, dated on or after it.
        refusedWith(
            unguarded("UPDATE advance_refund SET refund_date = refund_date - 1 WHERE id = '$refund'"),
            "on the account the advance lives on, dated on or after it",
        )
        // ... its entry of its amount.
        refusedWith(
            unguarded("UPDATE advance_refund SET amount = 39999 WHERE id = '$refund'"),
            "its entry must be its own, IN, of its date, amount and number",
        )
        // ... its entry's lines on the bank's ledger account and the advance's.
        refusedWith(
            unguarded(
                "UPDATE advance_refund SET bank_ledger_account_id = (SELECT ledger_account_id FROM bank_account " +
                    "WHERE id = '${c.otherBank}') WHERE id = '$refund'",
            ),
            "its entry debits the bank's ledger account on line 1",
        )
        // ... recorded without a line, it holds no claim.
        val statement = a.statement(listOf(c.today() to 40_000L))
        val line = a.lineOf(statement, 40_000)
        refusedWith(
            unguarded(
                "INSERT INTO bank_statement_line_claim " +
                    "(id, tenant_id, statement_line_id, document_type, document_id, entry_id, created_by) " +
                    "SELECT gen_random_uuid(), tenant_id, '$line', 'ADVANCE_REFUND', id, entry_id, created_by FROM advance_refund " +
                    "WHERE id = '$refund'",
                tables = listOf("advance_refund", "advance", "bank_statement_line_claim"),
            ),
            "it names an advance's refund recorded from its line",
        )
        // What holds at the record, broken on a refund deleted and inserted again as written (its entry kept; the insert's check
        // runs with the record's clauses): the posted payment that paid the advance, the marked GTQ bank account, the line's match.
        val second = a.refunded(advance, 1_000)

        fun reinserted(change: String): String? =
            c.ownerError(
                "ALTER TABLE advance_refund DISABLE TRIGGER advance_refund_no_delete_tg",
                "CREATE TEMP TABLE r2 ON COMMIT DROP AS SELECT * FROM advance_refund WHERE id = '$second'",
                "DELETE FROM advance_refund WHERE id = '$second'",
                "UPDATE r2 SET $change",
                "INSERT INTO advance_refund SELECT * FROM r2",
                "SET CONSTRAINTS ALL IMMEDIATE",
                "ALTER TABLE advance_refund ENABLE TRIGGER advance_refund_no_delete_tg",
            )
        assertNull(reinserted("reference = reference"), "the row as written passes")
        val other = a.advance(10_000)
        refusedWith(
            reinserted("payment_id = '${a.payment.getValue(other)}'"),
            "it names the posted payment that paid its advance, dated on or before it",
        )
        refusedWith(reinserted("bank_account_id = '${c.closedBank}'"), "its bank account is in quetzales, marked as having movements")
        refusedWith(
            reinserted("statement_line_id = '$line'"),
            "recorded from a statement line, it is matched with it when it is recorded",
        )
        // ... an insert dated or valued otherwise (the guard's insert clause).
        refusedWith(
            c.ownerError(
                "ALTER TABLE advance_refund DISABLE TRIGGER advance_refund_no_delete_tg",
                "CREATE TEMP TABLE r3 ON COMMIT DROP AS SELECT * FROM advance_refund WHERE id = '$second'",
                "DELETE FROM advance_refund WHERE id = '$second'",
                "UPDATE r3 SET version = 2",
                "INSERT INTO advance_refund SELECT * FROM r3",
                "ALTER TABLE advance_refund ENABLE TRIGGER advance_refund_no_delete_tg",
            ),
            "a refund is inserted CONTABILIZADO at version 1",
        )
        // advance_agrees: a live refund keeps the advance paid by the payment it names; the balance never below 0.
        refusedWith(
            // The advance's check queued first; the refund then names another advance's payment.
            unguarded(
                "UPDATE advance SET version = version + 1 WHERE id = '$advance'",
                "UPDATE advance_refund SET payment_id = '${a.payment.getValue(other)}' WHERE id = '$refund'",
            ),
            "a live refund keeps it paid by the posted payment the refund names",
        )
        refusedWith(
            // The advance's check queued first, so it answers before the refund's own.
            unguarded(
                "UPDATE advance SET version = version + 1 WHERE id = '$advance'",
                "UPDATE advance_refund SET amount = 200000 WHERE id = '$refund'",
            ),
            "its open balance is -101000",
        )
        // The journal's side: an entry of a refund is that refund's entry (its void alone is refused at commit).
        refusedWith(
            c.ownerError(
                "ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_void_only_tg",
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = id WHERE id ='${a.row(refund)["entry_id"]}'",
                "SET CONSTRAINTS ALL IMMEDIATE",
                "ALTER TABLE journal_entry ENABLE TRIGGER journal_entry_void_only_tg",
            ),
            "posted while posted and voided once annulled",
        )
        // ... and names it back: an entry of type ADVANCE_REFUND whose refund does not name it.
        val entryId = a.row(refund)["entry_id"]
        refusedWith(
            c.ownerError(
                "ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_void_only_tg",
                "UPDATE journal_entry SET document_id = gen_random_uuid(), status = 'VOIDED', void_reason = 'x', reversed_by = id " +
                    "WHERE id = '$entryId'",
                "SET CONSTRAINTS ALL IMMEDIATE",
                "ALTER TABLE journal_entry ENABLE TRIGGER journal_entry_void_only_tg",
            ),
            "an entry of an advance's refund is that refund's entry",
        )
        // The restated checks: the ledger's ADVANCE_REFUND is PURCHASING's IN; treasury's reference of a refund is a deposit.
        refusedWith(
            c.ownerError(
                "ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_void_only_tg",
                "UPDATE journal_entry SET type = 'EG' WHERE id = '$entryId'",
                "ALTER TABLE journal_entry ENABLE TRIGGER journal_entry_void_only_tg",
            ),
            "journal_entry_document_ck",
        )
        refusedWith(
            c.ownerError(
                "ALTER TABLE bank_reference DISABLE TRIGGER bank_reference_guard_tg",
                "UPDATE bank_reference SET voucher_kind = 'CHEQUE' WHERE document_id = '$refund'",
                "ALTER TABLE bank_reference ENABLE TRIGGER bank_reference_guard_tg",
            ),
            "bank_reference_document_kind_ck",
        )
        // advance_refund_agrees: a refund from a line holds its claim while posted (here released alone).
        val fromLine =
            a
                .record(a.body(advance, 40_000, line = line), by = a.treasurer)
                .andExpect(status().isCreated)
                .read<String>("$.id")
        refusedWith(
            unguarded(
                "UPDATE bank_statement_line_claim SET status = 'LIBERADA', released_at = now(), released_by = gen_random_uuid() " +
                    "WHERE document_id = '$fromLine'",
                tables = listOf("advance_refund", "advance", "bank_statement_line_claim"),
            ),
            "it holds the line's claim while posted and releases it once annulled",
        )
        assertEquals(19_000L, a.balance(advance))
        assertEquals("CONTABILIZADO", a.row(refund)["status"])
    }

    @Test
    fun `TC-PAY-032-01 a refund with its advance, payment, bank account and entry`() {
        val a = desk()
        val c = a.c
        val advance = a.advance(100_000)
        val id = a.refunded(advance, 25_000, reference = "DEP-32")
        val page = a.get(id)
        assertEquals(a.reader.get("$ADVANCES/$advance").read<String>("$.number"), page.read<String>("$.advance.number"))
        assertEquals("PROVEEDOR", page.read<String>("$.advance.kind"))
        assertEquals(75_000L, page.read<Number>("$.advance.balance").toLong())
        assertEquals(a.payment.getValue(advance), page.read<String>("$.payment.id"))
        assertEquals(c.bank.toString(), page.read<String>("$.bankAccount.id"))
        assertEquals("GTQ", page.read<String>("$.currency"))
        assertEquals(25_000L, page.read<Number>("$.amount").toLong())
        assertEquals("DEP-32", page.read<String>("$.reference"))
        assertEquals(c.idOf(a.refunder).toString(), page.read<String>("$.recordedBy.id"))
        assertEquals(1, page.read<Number>("$.version").toInt())
        assertEquals("\"1\"", page.andReturn().response.getHeader("ETag"))
        a.reader.get("$REFUNDS/${UUID.randomUUID()}").refused(404, "RESOURCE_NOT_FOUND")
        a.d
            .person(PAY_READ)
            .get("$REFUNDS/$id")
            .refused(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-PAY-033-06 a refund dated in a closed month posts today, keeping its date, and from a line is refused`() {
        val a = desk()
        val c = a.c
        val today = c.today()
        val earlier = today.minusMonths(1).withDayOfMonth(10)
        // The advance and its payment of last month, as they happened then; the bank's statement of that month.
        clock.setTo(earlier.atTime(12, 0).atZone(GUATEMALA).toInstant())
        val advance = a.advance(100_000)
        clock.reset()
        val statement = a.statement(listOf(earlier to 30_000L), month = earlier)
        val line = a.lineOf(statement, 30_000)
        c.closePeriod(earlier.year, earlier.monthValue)

        // By hand: BR-JRN-018, the entry today in the current month, the document's own date kept.
        val recorded = a.record(a.body(advance, 20_000, date = earlier.plusDays(1))).andExpect(status().isCreated)
        assertEquals(earlier.plusDays(1).toString(), recorded.read<String>("$.refundDate"))
        val entry =
            c.query("SELECT entry_date, document_date FROM journal_entry WHERE id = ?", a.row(recorded.read("$.id"))["entry_id"]).single()
        assertEquals(today, (entry["entry_date"] as java.sql.Date).toLocalDate())
        assertEquals(earlier.plusDays(1), (entry["document_date"] as java.sql.Date).toLocalDate())
        // From a line: matched in the line's month, so it posts on its own date or not at all (E12).
        a.record(a.body(advance, 30_000, line = line), by = a.treasurer).refused(409, "JRN_PERIOD_CLOSED")
        assertEquals(80_000L, a.balance(advance))
    }

    @Test
    fun `TC-PAY-034-02 no void of a refund matched in a closed reconciliation (E6)`() {
        val a = desk()
        val advance = a.advance(300_000)
        val statement = a.statement(listOf(a.c.today() to 120_000L))
        val line = a.lineOf(statement, 120_000)
        val id = a.record(a.body(advance, 120_000, line = line), by = a.treasurer).andExpect(status().isCreated).read<String>("$.id")
        val version =
            a.c
                .query("SELECT version FROM bank_statement WHERE id = ?", statement)
                .single()["version"]
                .long()
        a.treasurer
            .post("/api/v1/bank-statements/$statement/close", """{"closingBalance":120000}""", ifMatch(version!!))
            .andExpect(status().isOk)
        a.void(id).refused(409, "TRE_ENTRY_RECONCILED")
        assertEquals("CONTABILIZADO", a.row(id)["status"])
        assertEquals(180_000L, a.balance(advance))
    }

    @Test
    fun `TC-PAY-033-07 a payment and its advance's refund are not one chain, so matched alone they need bank approve`() {
        val a = desk()
        val c = a.c
        val advance = a.advance(100_000)
        val refund = a.refunded(advance, 100_000)
        val statement = a.statement(listOf(c.today() to 999L))
        val payment = a.payment.getValue(advance)
        val paymentLine =
            c
                .query(
                    "SELECT l.entry_id, l.line_no FROM journal_entry_line l JOIN journal_entry e ON e.id = l.entry_id " +
                        "WHERE e.document_type = 'SUPPLIER_PAYMENT' AND e.document_id = ?::uuid AND l.account_id = ?",
                    payment,
                    c.account(Codes.BANK),
                ).single()
        val body =
            """{"lineIds":[],"items":[{"entryId":"${paymentLine["entry_id"]}","lineNo":${paymentLine["line_no"]}},""" +
                """{"entryId":"${a.row(refund)["entry_id"]}","lineNo":1}]}"""
        // Without bank.approve: two chains (UC-TRE-011 A5, E1).
        a.treasurer
            .post("/api/v1/bank-statements/$statement/matches", body, key())
            .refused(403, "AUTH_FORBIDDEN")
        assertEquals(
            0,
            c
                .query("SELECT count(*) AS n FROM bank_match WHERE statement_id = ?::uuid", statement)
                .single()["n"]
                .long()
                ?.toInt(),
        )
        // With it, the approver matches them.
        val approver = a.d.person("bank.read", "bank.reconcile", "bank.approve")
        val match = approver.post("/api/v1/bank-statements/$statement/matches", body, key())
        check(match.andReturn().response.status in setOf(200, 201)) { match.body() }
        val matchId = match.read<String>("$.id")
        assertEquals(
            2,
            c
                .query("SELECT count(*) AS n FROM bank_match_item WHERE match_id = ?::uuid AND active", matchId)
                .single()["n"]
                .long()
                ?.toInt(),
        )
    }

    private fun refusedWith(
        error: String?,
        expected: String,
    ) {
        assertTrue(error != null && expected in error, "refused by '$expected', got: $error")
    }

    private companion object {
        val GUATEMALA: java.time.ZoneId = java.time.ZoneId.of("America/Guatemala")
        const val ADVANCES = "/api/v1/advances"
        const val REFUNDS = "/api/v1/advance-refunds"
        const val ADV_READ = "advance.read"
        const val ADV_CREATE = "advance.create"
        const val REFUND_CREATE = "advance_refund.create"
        const val REFUND_VOID = "advance_refund.void"

        /** V41's 112040105 "Cuentas por Liquidar", the role ADVANCES's in the seed (a-52 a). */
        const val ADVANCES_ACCOUNT = "112040105"
    }
}

private fun Any?.long(): Long? = (this as Number?)?.toLong()
