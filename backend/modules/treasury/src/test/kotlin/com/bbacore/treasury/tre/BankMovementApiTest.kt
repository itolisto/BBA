package com.bbacore.treasury.tre

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * UC-TRE-005..008: the bank's own movements, posted through `ledger.api.Postings` (BR-TRE-004..006, BR-JRN-014); UC-TRE-004 E6
 * (BR-TRE-002 revised); and the journal's side of a module's entry (UC-JRN-002..004).
 */
class BankMovementApiTest : AbstractApiTest() {
    private val path = "/api/v1/bank-movements"

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val accounts: Map<String, UUID> = LedgerSeed.chart(tenant)
        val periods: Map<Int, UUID> = LedgerSeed.openYear(tenant, YEAR)
        val treasurer = signedIn(tenant, "bank.read", "bank_movement.create", "account.read", "dimension.read")
        val manager = signedIn(tenant, "bank.read", "bank_movement.create", "bank_movement.void", "bank_account.update")
        val reader = signedIn(tenant, "bank.read")
        val bi: UUID = bankAccount("111020101", "BI Monetaria", "Banco Industrial", "000-1")
        val bac: UUID = bankAccount("111020102", "BAC Monetaria", "BAC Credomatic", "000-2")

        fun account(code: String) = accounts.getValue(code)

        private var references = 0

        /** "BOL-1" first, then a reference of its own per body (BR-TRE-018: one live movement per reference and kind on an account). */
        fun nextReference(): String = if (references++ == 0) "BOL-1" else "BOL-X$references"

        fun bankAccount(
            ledger: String,
            name: String,
            bank: String,
            number: String,
            active: Boolean = true,
        ): UUID {
            val id = UUID.randomUUID()
            owner(
                "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, active) " +
                    "VALUES ('$id', '$tenant', '$name', '$bank', 'MONETARIA', '$number', '${account(ledger)}', $active)",
            )
            return id
        }

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().use { s -> s.execute(sql) } }

        fun rows(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun role(
            role: String,
            code: String,
        ) = owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${account(code)}')")

        fun body(
            kind: String = "DEPOSITO",
            bank: UUID = bi,
            other: String? = "111020115",
            destination: UUID? = null,
            amount: Long = 500_000,
            date: String = "$YEAR-03-10",
            reference: String = nextReference(),
            extra: String = "",
        ): String =
            buildString {
                append("""{"kind":"$kind","bankAccountId":"$bank","date":"$date","amount":$amount,"bankReference":"$reference",""")
                append(""""concept":"Movimiento de prueba"""")
                other?.let { append(""","counterpartAccountId":"${account(it)}"""") }
                destination?.let { append(""","destinationBankAccountId":"$it"""") }
                append(extra)
                append("}")
            }

        fun record(
            body: String = body(),
            by: TestClient = treasurer,
            key: String = UUID.randomUUID().toString(),
        ): ResultActions = by.post(path, body, mapOf("Idempotency-Key" to key))

        fun recorded(body: String = body()): String = record(body).andExpect(status().isCreated).read("$.id")

        fun void(
            id: String,
            reason: String = "Error de registro",
            version: String = "\"1\"",
            by: TestClient = manager,
        ): ResultActions = by.post("$path/$id/void", """{"reason":"$reason"}""", mapOf("If-Match" to version))

        fun entryOf(id: String): Map<String, Any?> = rows("SELECT * FROM journal_entry WHERE document_id = ?::uuid", id).single()

        fun lines(entry: Any?): List<Map<String, Any?>> =
            rows(
                "SELECT l.line_no, a.code, l.debit, l.credit FROM journal_entry_line l JOIN account a ON a.id = l.account_id " +
                    "WHERE l.entry_id = ? ORDER BY l.line_no",
                entry,
            )
    }

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.fieldErrors(): List<Pair<String, String>> {
        val fields: List<String> = JsonPath.read(body(), "$.fieldErrors[*].field")
        val codes: List<String> = JsonPath.read(body(), "$.fieldErrors[*].code")
        return fields.zip(codes)
    }

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    // ---- UC-TRE-007 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-007-02 a deposit posts its entry`() {
        val c = Company()
        val created =
            c
                .record()
                .andExpect(status().isCreated)
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals("REGISTRADO", created.read<String>("$.status"))
        assertEquals("POSTED", created.read<String>("$.entry.status"))
        val id = created.read<String>("$.id")
        val entry = c.entryOf(id)
        assertEquals("IN", entry["type"])
        assertEquals("TREASURY", entry["origin"])
        assertEquals("BANK_MOVEMENT", entry["document_type"])
        assertEquals("MAIN", entry["document_purpose"])
        assertEquals("BOL-1", entry["reference"])
        assertEquals("IN-$YEAR-000001", entry["number"])
        assertEquals("IN-$YEAR-000001", created.read<String>("$.entry.number"))
        assertEquals(
            listOf(listOf("111020101", 500_000L, 0L), listOf("111020115", 0L, 500_000L)),
            c.lines(entry["id"]).map { listOf(it["code"], it["debit"], it["credit"]) },
        )
        assertEquals(true, c.reader.get("/api/v1/bank-accounts/${c.bi}").read<Boolean>("$.hasMovements"))
        assertEquals(1, auditEvents(c.tenant, "bank_movement.create").size)
        assertTrue(auditEvents(c.tenant, "journal_entry.post").single().after!!.contains("BANK_MOVEMENT"))
    }

    @Test
    fun `TC-TRE-007-03 each kind's sides and type`() {
        val c = Company()
        val credit = c.recorded(c.body("NOTA_CREDITO_BANCARIA", other = "613010201"))
        val debit = c.recorded(c.body("NOTA_DEBITO_BANCARIA", other = "613010102", amount = 4_500))
        val transfer = c.recorded(c.body("TRANSFERENCIA", other = null, destination = c.bac, amount = 100_000))

        fun sides(id: String): Pair<Any?, List<List<Any?>>> {
            val entry = c.entryOf(id)
            return entry["type"] to c.lines(entry["id"]).map { listOf(it["code"], it["debit"], it["credit"]) }
        }
        assertEquals("IN" to listOf(listOf("111020101", 500_000L, 0L), listOf("613010201", 0L, 500_000L)), sides(credit))
        assertEquals("EG" to listOf(listOf("111020101", 0L, 4_500L), listOf("613010102", 4_500L, 0L)), sides(debit))
        assertEquals("TB" to listOf(listOf("111020101", 0L, 100_000L), listOf("111020102", 100_000L, 0L)), sides(transfer))
        assertEquals(listOf(true, true), c.rows("SELECT has_movements FROM bank_account ORDER BY name").map { it["has_movements"] })
    }

    @Test
    fun `TC-TRE-007-04 validation`() {
        val c = Company()

        fun errors(body: String) = c.record(body).expectError(400, "VALIDATION_FAILED").fieldErrors()
        assertEquals(
            setOf(
                "kind" to "REQUIRED",
                "bankAccountId" to "REQUIRED",
                "date" to "REQUIRED",
                "amount" to "REQUIRED",
                "bankReference" to "REQUIRED",
                "concept" to "REQUIRED",
            ),
            errors("{}").toSet(),
        )
        assertEquals(listOf("amount" to "OUT_OF_RANGE"), errors(c.body(amount = 0)))
        assertEquals(listOf("amount" to "OUT_OF_RANGE"), errors(c.body(amount = 1_000_000_000_001)))
        assertEquals(listOf("kind" to "NOT_ALLOWED_VALUE"), errors(c.body("RETIRO")))
        assertEquals(listOf("bankReference" to "TOO_LONG"), errors(c.body(reference = "x".repeat(31))))
        assertEquals(listOf("counterpartAccountId" to "REQUIRED"), errors(c.body(other = null)))
        assertEquals(
            listOf("counterpartAccountId" to "UNKNOWN_FIELD"),
            errors(c.body("TRANSFERENCIA", destination = c.bac)),
        )
        assertEquals(listOf("destinationBankAccountId" to "UNKNOWN_FIELD"), errors(c.body(destination = c.bac)))
        assertEquals(listOf("status" to "UNKNOWN_FIELD"), errors(c.body(extra = ""","status":"ANULADO"""")))
        assertEquals(0, c.rows("SELECT 1 FROM bank_movement").size)
    }

    @Test
    fun `TC-TRE-007-05 bank accounts that cannot be used`() {
        val c = Company()
        val closed = c.bankAccount("111020103", "BAC dólares", "BAC Credomatic", "000-3", active = false)
        val foreign = Company().bi
        assertEquals(
            listOf("bankAccountId" to "REFERENCE_INACTIVE"),
            c.record(c.body(bank = closed)).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            listOf("bankAccountId" to "REFERENCE_NOT_FOUND"),
            c.record(c.body(bank = foreign)).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            listOf("destinationBankAccountId" to "NOT_ALLOWED_VALUE"),
            c.record(c.body("TRANSFERENCIA", other = null, destination = c.bi)).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(0, c.rows("SELECT 1 FROM bank_movement").size)
    }

    @Test
    fun `TC-TRE-007-06 the other account`() {
        val c = Company()
        mapOf(
            "RECEIVABLES" to "112010102",
            "SUPPLIERS" to "211010101",
            "VAT_CREDIT" to "112020101",
            "INVENTORY" to "113010201",
            "SALES" to "411010101",
            "CASH" to "111010101",
        ).forEach { (role, code) -> c.role(role, code) }
        c.bankAccount("111020103", "BAC dólares", "BAC Credomatic", "000-3", active = false)
        // The role accounts, the bank accounts' ledger accounts, a group, and the siblings of the subledger roles' accounts.
        listOf(
            "112010102",
            "211010101",
            "112020101",
            "113010201",
            "411010101",
            "111020102",
            "111020103",
            "11102",
            "112010103",
            "211010102",
            // 7d (BR-TRE-005 as revised 2026-11-26, UC-TRE-007 E4): the cash account too; TC-POS-004-11 is the case's own test.
            "111010101",
        ).forEach { code ->
            assertEquals(
                listOf("counterpartAccountId" to "REFERENCE_NOT_ALLOWED"),
                c.record(c.body(other = code)).expectError(400, "VALIDATION_FAILED").fieldErrors(),
                code,
            )
        }
        c.owner("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE code = '613010102'")
        assertEquals(
            listOf("counterpartAccountId" to "REFERENCE_INACTIVE"),
            c.record(c.body(other = "613010102")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            listOf("costCenterId" to "REFERENCE_NOT_FOUND"),
            c.record(c.body(extra = ""","costCenterId":"${UUID.randomUUID()}"""")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(0, c.rows("SELECT 1 FROM bank_movement").size)
        // Beside a bank or a tax account is allowed: deposits in transit, the other side of a deposit of cash sent before.
        c.record(c.body(other = "111020115", reference = "BOL-T")).andExpect(status().isCreated)
    }

    @Test
    fun `TC-TRE-007-14 the tax roles' accounts are closed to a bank movement (slice 14h, BR-TRE-005 as widened by N-9 b1)`() {
        val c = Company()
        val roles =
            mapOf(
                "VAT_DEBIT" to "211020201",
                "ISR_PAYABLE" to "211020202",
                "ISR_ANNUAL_PAYABLE" to "211020205",
                "ISR_PREPAYMENT" to "112020103",
                "ISO_PAYABLE" to "211020209",
                "VAT_SPECIAL_WITHHELD" to "211020206",
            )
        // Before a role names it, the account is open to a bank note, as BR-TRE-005 had it.
        c.record(c.body("NOTA_DEBITO_BANCARIA", other = "211020209", reference = "ND-ISO")).andExpect(status().isCreated)
        roles.forEach { (role, code) -> c.role(role, code) }
        roles.values.forEach { code ->
            assertEquals(
                listOf("counterpartAccountId" to "REFERENCE_NOT_ALLOWED"),
                c.record(c.body("NOTA_DEBITO_BANCARIA", other = code)).expectError(400, "VALIDATION_FAILED").fieldErrors(),
                code,
            )
        }
        // Beside a tax account is allowed: ISR on salaries has no role until payroll (slice 20g).
        c.record(c.body("NOTA_DEBITO_BANCARIA", other = "211020203", reference = "ND-ISR-EMP")).andExpect(status().isCreated)
        assertEquals(2, c.rows("SELECT 1 FROM bank_movement").size)
    }

    @Test
    fun `TC-TRE-007-07 the ledger refuses`() {
        // Since slice 13b a movement of a closed month posts late (BR-JRN-018): refused only while the current month is closed too.
        clock.setTo(Instant.parse("$YEAR-06-15T18:00:00Z"))
        val c = Company()
        TestTenants.asOwner(c.tenant) {
            it.createStatement().use { s ->
                s.execute(
                    "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                        "version = version + 1 WHERE id IN ('${c.periods.getValue(4)}', '${c.periods.getValue(6)}')",
                )
            }
        }
        c.record(c.body(date = "$YEAR-04-10")).expectError(409, "JRN_PERIOD_CLOSED").andExpect(jsonPath("$.params.month").value(6))
        c.owner(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 " +
                "WHERE id = '${c.periods.getValue(6)}'",
        )
        c.record(c.body(date = "${YEAR + 1}-01-10")).expectError(409, "JRN_PERIOD_MISSING")
        c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE code = '613010102'")
        c
            .record(c.body("NOTA_DEBITO_BANCARIA", other = "613010102"))
            .expectError(422, "JRN_LINE_DIMENSION_REQUIRED")
            .andExpect(jsonPath("$.params.line").value(2))
        val center = TestDimensions.costCenter(c.tenant, "09", active = false)
        c
            .record(c.body("NOTA_DEBITO_BANCARIA", other = "613010102", extra = ""","costCenterId":"$center""""))
            .expectError(422, "JRN_LINE_DIMENSION_INACTIVE")
        assertEquals(0, c.rows("SELECT 1 FROM bank_movement").size)
        assertEquals(0, c.rows("SELECT 1 FROM journal_entry").size)
        c.recorded()
        assertEquals("IN-$YEAR-000001", c.rows("SELECT number FROM journal_entry").single()["number"], "no number was taken by a refusal")
    }

    @Test
    fun `TC-TRE-007-08 idempotent replay`() {
        val c = Company()
        val key = UUID.randomUUID().toString()
        val body = c.body()
        val first = c.record(body, key = key).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, c.record(body, key = key).andExpect(status().isCreated).read<String>("$.id"))
        c.record(c.body(amount = 1), key = key).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1, c.rows("SELECT 1 FROM bank_movement").size)
        assertEquals(1, c.rows("SELECT 1 FROM journal_entry").size)
    }

    @Test
    fun `TC-TRE-007-09 tenant isolation and no permission`() {
        val a = Company()
        val b = Company()
        val body =
            """{"kind":"DEPOSITO","bankAccountId":"${a.bi}","date":"$YEAR-03-10","amount":1,"bankReference":"X","concept":"X",""" +
                """"counterpartAccountId":"${a.account("111020115")}"}"""
        assertEquals(
            setOf("bankAccountId" to "REFERENCE_NOT_FOUND", "counterpartAccountId" to "REFERENCE_NOT_FOUND"),
            b
                .record(body)
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors()
                .toSet(),
        )
        a
            .record(by = a.reader)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank_movement.create"))
        assertEquals(0, a.rows("SELECT 1 FROM bank_movement").size)
    }

    @Test
    fun `TC-TRE-007-10 the database keeps the movement and its entry together`() {
        val c = Company()
        val id = c.recorded()
        val entry = c.entryOf(id)["id"]
        val other = c.recorded(c.body(reference = "BOL-2"))
        val otherEntry = c.entryOf(other)["id"]

        fun refused(sql: String) = assertThrows(SQLException::class.java, { c.owner(sql) }, sql).message.orEmpty()

        // A movement whose entry is another movement's (and the unique entry), one with no such entry, one voided while its entry is posted.
        refused(
            "INSERT INTO bank_movement (id, tenant_id, kind, bank_account_id, counterpart_account_id, movement_date, amount, " +
                "bank_reference, " +
                "concept, entry_id) VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'DEPOSITO', '${c.bi}', '${c.account("111020115")}', " +
                "'$YEAR-03-10', 500000, 'X', 'X', '${UUID.randomUUID()}')",
        )
        assertTrue(
            refused(
                "BEGIN; SET CONSTRAINTS ALL IMMEDIATE; UPDATE bank_movement SET status = 'ANULADO', void_reason = 'x', " +
                    "voided_at = now(), " +
                    "voided_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$id'",
            ).contains("BR-TRE-006"),
        )
        listOf("amount = 1", "kind = 'NOTA_CREDITO_BANCARIA'", "bank_account_id = '${c.bac}'", "entry_id = '$otherEntry'").forEach {
            refused("UPDATE bank_movement SET $it, version = version + 1 WHERE id = '$id'")
        }
        refused("DELETE FROM bank_movement WHERE id = '$id'")
        // The journal's side: the movement's entry voided by SQL alone, with a proper reversal, is refused at commit.
        val reversal = UUID.randomUUID()
        val user = UUID.randomUUID()
        val alone =
            refused(
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${c.tenant}', 'RV', $YEAR, 1); " +
                    "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                    "'RV-$YEAR-000001', 'RV', 'REVERSAL', entry_date, period_id, 'POSTED', 'GTQ', total, line_count, number, id, now(), " +
                    "'$user', now(), '$user' FROM journal_entry WHERE id = '$entry'; " +
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) SELECT tenant_id, " +
                    "'$reversal', line_no, account_id, credit, debit FROM journal_entry_line WHERE entry_id = '$entry'; " +
                    "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', version = version + 1 " +
                    "WHERE id = '$entry'",
            )
        assertTrue(alone.contains("BR-TRE-006"), alone)
        // TC-JRN-004-31 (ADR-0021): only a manual entry's reversal may take a later date; a document's keeps its entry's date.
        val later =
            refused(
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${c.tenant}', 'RV', $YEAR, 1); " +
                    "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                    "'RV-$YEAR-000001', 'RV', 'REVERSAL', entry_date + 1, period_id, 'POSTED', 'GTQ', total, line_count, number, id, " +
                    "now(), '$user', now(), '$user' FROM journal_entry WHERE id = '$entry'",
            )
        assertTrue(later.contains("reverses one posted entry"), later)

        // An entry inserted with a bank movement's document that is not that movement's entry is refused at commit (security
        // review 2026-11-23, L1): here a movement that does not exist.
        fun stray(document: String): String {
            val orphan = UUID.randomUUID()
            return refused(
                "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'IN' AND year = $YEAR; " +
                    "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, created_at, created_by, updated_at, updated_by, document_type, document_id, " +
                    "document_purpose) SELECT '$orphan', tenant_id, 'IN-$YEAR-000003', 'IN', 'TREASURY', entry_date, period_id, " +
                    "'POSTED', 'GTQ', total, line_count, reference, now(), '$user', now(), '$user', 'BANK_MOVEMENT', " +
                    "'$document', 'MAIN' FROM journal_entry WHERE id = '$entry'; " +
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) SELECT tenant_id, " +
                    "'$orphan', line_no, account_id, debit, credit FROM journal_entry_line WHERE entry_id = '$entry'",
            )
        }
        stray(UUID.randomUUID().toString()).let { assertTrue(it.contains("BR-TRE-006"), it) }
        // A voided movement no longer holds the one live entry of its document; a new entry naming it is still refused.
        c.void(other).andExpect(status().isOk)
        stray(other).let { assertTrue(it.contains("is that movement's entry"), it) }
        assertEquals("POSTED", c.entryOf(id)["status"])
        assertEquals(entry, c.entryOf(id)["id"])
        assertTrue(
            TestTenants
                .query(c.tenant, "SELECT has_table_privilege('bba_app', 'bank_movement', 'DELETE') AS d")
                .single()["d"] == false,
        )
    }

    @Test
    fun `TC-TRE-007-12 a reference once per bank account and kind`() {
        val c = Company()
        val first = c.recorded(c.body(reference = "B-100"))
        // A receipt by deposit of another module holding B-101 on the account (BR-TRE-018).
        c.owner(
            "INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, document_id, " +
                "created_by) VALUES (gen_random_uuid(), '${c.tenant}', '${c.bi}', 'DEPOSITO', 'B-101', 'RECEIPT', gen_random_uuid(), " +
                "gen_random_uuid())",
        )
        c
            .record(c.body(reference = "b-1 00"))
            .expectError(409, "TRE_REFERENCE_DUPLICATE")
            .also {
                assertEquals("BANK_MOVEMENT", it.read<String>("$.params.documentType"))
                assertEquals(first, it.read<String>("$.params.documentId"))
            }
        c.record(c.body(reference = "B-101")).expectError(409, "TRE_REFERENCE_DUPLICATE").also {
            assertEquals("RECEIPT", it.read<String>("$.params.documentType"))
        }
        c.record(c.body("NOTA_CREDITO_BANCARIA", reference = "B-100")).andExpect(status().isCreated)
        c.record(c.body(bank = c.bac, reference = "B-100")).andExpect(status().isCreated)
        // A transfer claims on both accounts: the second, from the first one's destination, is refused there.
        c.record(c.body("TRANSFERENCIA", bank = c.bac, other = null, destination = c.bi, reference = "TR-5")).andExpect(status().isCreated)
        c
            .record(c.body("TRANSFERENCIA", other = null, destination = c.bac, reference = "TR-5"))
            .expectError(409, "TRE_REFERENCE_DUPLICATE")
        assertEquals(
            listOf("BAC:TR-5", "BI:TR-5"),
            c
                .rows(
                    "SELECT b.name, r.reference_key FROM bank_reference r JOIN bank_account b ON b.id = r.bank_account_id " +
                        "WHERE r.voucher_kind = 'TRANSFERENCIA' AND r.released_at IS NULL ORDER BY b.name",
                ).map { "${(it["name"] as String).substringBefore(' ').uppercase()}:${it["reference_key"]}" },
        )
        // The void frees it (UC-TRE-008).
        c.void(first).andExpect(status().isOk)
        c.record(c.body(reference = "B-100")).andExpect(status().isCreated)
    }

    // ---- UC-TRE-005, UC-TRE-006 ------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-005-02 default order, tie and pages`() {
        val c = Company()
        listOf("03-01", "03-05", "03-05", "03-09", "03-12").forEachIndexed { index, day ->
            c.recorded(c.body(date = "$YEAR-$day", reference = "$day-$index"))
        }
        val all = c.reader.get(path).read<List<String>>("$.items[*].date")
        assertEquals(listOf("03-12", "03-09", "03-05", "03-05", "03-01").map { "$YEAR-$it" }, all)
        val ids = c.reader.get(path).read<List<String>>("$.items[*].id")
        assertEquals(ids[3], ids.subList(2, 4).minOrNull(), "inside a day, the id descending")
        val pages =
            (1..3).map { c.reader.get(path, "size" to "2", "page" to "$it") }
        assertEquals(ids, pages.flatMap { it.read<List<String>>("$.items[*].id") })
        assertEquals(listOf(true, true, false), pages.map { it.read<Boolean>("$.page.hasNext") })
    }

    @Test
    fun `TC-TRE-005-03 filters`() {
        val c = Company()
        c.recorded()
        c.recorded(c.body("NOTA_DEBITO_BANCARIA", other = "613010102", amount = 4_500, date = "$YEAR-03-11"))
        val transfer = c.recorded(c.body("TRANSFERENCIA", other = null, destination = c.bac, amount = 100_000, date = "$YEAR-03-12"))
        val voided = c.recorded(c.body(bank = c.bac, amount = 7_000, date = "$YEAR-03-13"))
        c.void(voided).andExpect(status().isOk)

        fun ids(vararg params: Pair<String, String>) = c.reader.get(path, *params).read<List<String>>("$.items[*].id")
        assertEquals(listOf(voided, transfer), ids("bankAccountId" to c.bac.toString()))
        assertEquals(listOf(transfer), ids("kind" to "TRANSFERENCIA"))
        assertEquals(listOf(voided), ids("status" to "ANULADO"))
        assertEquals(listOf(transfer), ids("from" to "$YEAR-03-12", "to" to "$YEAR-03-12"))
        assertEquals(listOf(transfer), ids("bankAccountId" to c.bac.toString(), "status" to "REGISTRADO"))
        assertEquals(listOf(4_500, 7_000, 100_000, 500_000), c.reader.get(path, "sort" to "amount").read<List<Int>>("$.items[*].amount"))
        assertEquals(listOf(500_000, 100_000, 7_000, 4_500), c.reader.get(path, "sort" to "-amount").read<List<Int>>("$.items[*].amount"))
    }

    @Test
    fun `TC-TRE-005-04 invalid parameters`() {
        val c = Company()
        listOf(
            "bankAccountId" to "abc",
            "from" to "$YEAR-13-01",
            "kind" to "RETIRO",
            "status" to "OTHER",
            "foo" to "1",
        ).forEach { c.reader.get(path, it).expectError(400, "QUERY_PARAM_INVALID") }
        c.reader.get(path, "from" to "$YEAR-03-02", "to" to "$YEAR-03-01").expectError(400, "QUERY_PARAM_INVALID")
        c.reader
            .get(path, "sort" to "concept")
            .expectError(400, "SORT_FIELD_INVALID")
            .andExpect(jsonPath("$.params.allowed[0]").exists())
        c.reader.get(path, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-TRE-005-05 tenant isolation, TC-TRE-005-06 no permission`() {
        val a = Company()
        val b = Company()
        a.recorded()
        assertEquals(
            0,
            b.reader
                .get(path)
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            0,
            b.reader
                .get(path, "bankAccountId" to a.bi.toString())
                .read<List<Any>>("$.items")
                .size,
        )
        signedIn(a.tenant, "account.read")
            .get(path)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.read"))
    }

    @Test
    fun `TC-TRE-006-02 body, not found and tenant isolation`() {
        val c = Company()
        val region = TestDimensions.region(c.tenant, "01")
        val branch = TestDimensions.branch(c.tenant, region, "0101")
        val id = c.recorded(c.body(extra = ""","branchId":"$branch""""))
        val page =
            c.reader
                .get("$path/$id")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals("0101", page.read<String>("$.branch.code"))
        assertEquals("111020115", page.read<String>("$.counterpartAccount.code"))
        assertEquals("BI Monetaria", page.read<String>("$.bankAccount.name"))
        assertNull(page.read<Any?>("$.reversal"))
        assertNull(page.read<Any?>("$.destinationBankAccount"))
        assertEquals("IN-$YEAR-000001", page.read<String>("$.entry.number"))
        Company().reader.get("$path/$id").expectError(404, "RESOURCE_NOT_FOUND")
        c.reader.get("$path/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
        c.reader.get("$path/abc").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(c.tenant, "account.read").get("$path/$id").expectError(403, "AUTH_FORBIDDEN")
    }

    // ---- UC-TRE-008 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-008-02 void and its reversal`() {
        val c = Company()
        val id = c.recorded()
        val voided = c.void(id).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertEquals("ANULADO", voided.read<String>("$.status"))
        assertEquals("Error de registro", voided.read<String>("$.voidReason"))
        assertTrue(voided.read<String>("$.voidedByName").isNotBlank())
        assertEquals("VOIDED", voided.read<String>("$.entry.status"))
        assertEquals("RV-$YEAR-000001", voided.read<String>("$.reversal.number"))
        val entry = c.entryOf(id)
        val reversal = c.rows("SELECT * FROM journal_entry WHERE reversal_of = ?", entry["id"]).single()
        assertEquals(entry["entry_date"], reversal["entry_date"])
        assertNull(reversal["document_type"])
        assertEquals(1, auditEvents(c.tenant, "bank_movement.void").size)
        assertEquals(1, auditEvents(c.tenant, "journal_entry.void").size)
        assertEquals(true, c.reader.get("/api/v1/bank-accounts/${c.bi}").read<Boolean>("$.hasMovements"))
    }

    @Test
    fun `TC-TRE-008-03 closed period, already voided, two at once`() {
        clock.setTo(Instant.parse("$YEAR-06-15T18:00:00Z"))
        val c = Company()
        val april = c.recorded(c.body(date = "$YEAR-04-10"))
        c.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 " +
                "WHERE id = '${c.periods.getValue(4)}'",
        )
        // Since slice 13b (BR-JRN-019): refused only while the current month (June) is closed too; then reversed today in June.
        c.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '${c.periods.getValue(6)}'",
        )
        c.void(april).expectError(409, "JRN_PERIOD_CLOSED").andExpect(jsonPath("$.params.month").value(6))
        assertEquals("REGISTRADO", c.rows("SELECT status FROM bank_movement WHERE id = ?::uuid", april).single()["status"])
        assertEquals(0, c.rows("SELECT 1 FROM journal_entry WHERE type = 'RV'").size)
        c.owner(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 " +
                "WHERE id = '${c.periods.getValue(6)}'",
        )
        c.void(april).andExpect(status().isOk)
        assertEquals("$YEAR-06-15", c.rows("SELECT entry_date::text AS d FROM journal_entry WHERE type = 'RV'").single()["d"])

        val once = c.recorded(c.body(reference = "BOL-2"))
        c.void(once).andExpect(status().isOk)
        c
            .void(
                once,
                version = "\"2\"",
            ).expectError(409, "TRE_MOVEMENT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("ANULADO"))

        val twice = c.recorded(c.body(reference = "BOL-3"))
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val statuses =
            try {
                val results =
                    (1..2).map {
                        val browser = signedIn(c.tenant, "bank.read", "bank_movement.void")
                        pool.submit<Int> {
                            start.await()
                            c
                                .void(twice, by = browser)
                                .andReturn()
                                .response.status
                        }
                    }
                start.countDown()
                results.map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }
        assertEquals(1, statuses.count { it == 200 }, statuses.toString())
        assertTrue(statuses.all { it == 200 || it == 409 || it == 412 }, statuses.toString())
        assertEquals(1, c.rows("SELECT 1 FROM journal_entry WHERE reversal_of = ?", c.entryOf(twice)["id"]).size)
    }

    @Test
    fun `TC-TRE-008-04 a void and a close at the same moment`() {
        val c = Company()
        val id = c.recorded()
        // BR-PER-008 check 2 (slice 13a): a bank account with book items in the month holds its close until its statement of the
        // month is closed. March's statement of BI (one line of its own: an empty one is refused) is closed first, the deposit
        // outstanding, so the close may pass whichever side wins; a book item not matched does not hold its void (BR-TRE-013), so the
        // race stays the void's against the close.
        val reconciler = signedIn(c.tenant, "bank.read", "bank.reconcile")
        val statement =
            reconciler
                .post(
                    "/api/v1/bank-accounts/${c.bi}/statements",
                    """{"year":$YEAR,"month":3,"source":"MANUAL","openingBalance":0,"lines":[{"date":"$YEAR-03-31","amount":100}]}""",
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val statementVersion = c.rows("SELECT version FROM bank_statement WHERE id = ?::uuid", statement).single()["version"]
        reconciler
            .post("/api/v1/bank-statements/$statement/close", """{"closingBalance":100}""", mapOf("If-Match" to "\"$statementVersion\""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.outstanding.bookDebits").value(500_000))
        val closer = signedIn(c.tenant, "period.close")
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val (closing, voiding) =
            try {
                val close =
                    pool.submit<Pair<Int, String>> {
                        start.await()
                        closer
                            .post("/api/v1/periods/${c.periods.getValue(3)}/close", null, mapOf("If-Match" to "\"1\""))
                            .andReturn()
                            .response
                            .let { it.status to it.contentAsString }
                    }
                val void =
                    pool.submit<Pair<Int, String>> {
                        start.await()
                        c
                            .void(id)
                            .andReturn()
                            .response
                            .let { it.status to it.contentAsString }
                    }
                start.countDown()
                close.get(60, TimeUnit.SECONDS) to void.get(60, TimeUnit.SECONDS)
            } finally {
                pool.shutdownNow()
            }
        // They queue on the period's row. March's statement is closed with the deposit outstanding, so the close passes either way
        // (main, ec8a8579). The void first: reversed on the movement's date in open March. The close first: since slice 13b the void
        // of a document whose month is closed is dated today (BR-JRN-019), so the void always succeeds.
        assertEquals(200, closing.first, closing.second)
        assertEquals(200, voiding.first, voiding.second)
        assertEquals("ANULADO", c.rows("SELECT status FROM bank_movement WHERE id = ?::uuid", id).single()["status"])
        assertEquals("VOIDED", c.entryOf(id)["status"])
        val reversed = c.rows("SELECT entry_date::text AS d FROM journal_entry WHERE reversal_of = ?", c.entryOf(id)["id"]).single()["d"]
        assertTrue(
            reversed == "$YEAR-03-10" || (reversed as String) > "$YEAR-03-31",
            "the movement's date, or today after March: $reversed",
        )
    }

    @Test
    fun `TC-TRE-008-05 body and versions`() {
        val c = Company()
        val id = c.recorded()
        mapOf(
            "{}" to "REQUIRED",
            """{"reason":"   "}""" to "REQUIRED",
            """{"reason":"${"x".repeat(201)}"}""" to "TOO_LONG",
            """{"reason":"ok","extra":1}""" to "UNKNOWN_FIELD",
        ).forEach { (body, code) ->
            c.manager
                .post("$path/$id/void", body, mapOf("If-Match" to "\"1\""))
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].code").value(code))
        }
        c.void(id, version = "\"2\"").expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        c.manager.post("$path/$id/void", """{"reason":"x"}""").expectError(428, "VERSION_REQUIRED")
        assertEquals("REGISTRADO", c.rows("SELECT status FROM bank_movement").single()["status"])
    }

    @Test
    fun `TC-TRE-008-06 tenant isolation and no permission`() {
        val a = Company()
        val b = Company()
        val id = a.recorded()
        b.void(id).expectError(404, "RESOURCE_NOT_FOUND")
        a
            .void(id, by = a.treasurer)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank_movement.void"))
        assertEquals("REGISTRADO", a.rows("SELECT status FROM bank_movement").single()["status"])
    }

    @Test
    fun `TC-TRE-008-07 whoever recorded the movement cannot void it, another person can`() {
        val c = Company()
        // The finance manager holds both bank_movement.create and bank_movement.void (FIN_GER): its own movement is barred.
        val id = c.record(by = c.manager).andExpect(status().isCreated).read<String>("$.id")
        c
            .void(id)
            .expectError(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("BANK_MOVEMENT"))
        assertEquals(listOf("REGISTRADO" to 1L), c.rows("SELECT status, version FROM bank_movement").map { it["status"] to it["version"] })
        assertEquals("POSTED", c.entryOf(id)["status"])
        assertTrue(auditEvents(c.tenant, "bank_movement.void").isEmpty())

        val other = signedIn(c.tenant, "bank.read", "bank_movement.void")
        c.void(id, by = other).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ANULADO"))
    }

    @Test
    fun `TC-TRE-008-08 the database refuses the void of a movement by whoever recorded it`() {
        val c = Company()
        val id = c.recorded()

        fun void(voider: String) =
            TestTenants.ownerAttempt(
                c.tenant,
                "UPDATE bank_movement SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = $voider, " +
                    "updated_at = now(), updated_by = $voider, version = version + 1 WHERE id = '$id'",
            )

        val refused = void("created_by")
        assertTrue(refused?.contains("whoever recorded a movement cannot void it (BR-APR-007)") == true, refused)
        assertNull(void("gen_random_uuid()"), "another person's identical void passes the guard")
        assertEquals("REGISTRADO", c.rows("SELECT status FROM bank_movement").single()["status"])
    }

    // ---- UC-TRE-004 E6 ---------------------------------------------------------------------------------------------------

    @Test
    fun `TC-TRE-004-06 a bank account with movements`() {
        val c = Company()
        c.recorded()
        c.manager
            .patch("/api/v1/bank-accounts/${c.bi}", """{"active":false}""", "\"2\"")
            .andExpect(status().isOk)
        c.manager
            .patch("/api/v1/bank-accounts/${c.bi}", """{"ledgerAccountId":"${c.account("111020103")}"}""", "\"3\"")
            .expectError(409, "TRE_BANK_ACCOUNT_HAS_MOVEMENTS")
        c.manager
            .patch("/api/v1/bank-accounts/${c.bi}", """{"name":"BI cerrada"}""", "\"3\"")
            .andExpect(status().isOk)
        val admin = signedIn(c.tenant, "bank.read", "bank_account.create")
        admin
            .post(
                "/api/v1/bank-accounts",
                """{"name":"Otra","bankName":"Otro","accountType":"MONETARIA","accountNumber":"9","ledgerAccountId":"${c.account(
                    "111020101",
                )}"}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("ledgerAccountId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_UNIQUE"))
        assertThrows(SQLException::class.java) {
            c.owner("UPDATE bank_account SET ledger_account_id = '${c.account("111020103")}', version = version + 1 WHERE id = '${c.bi}'")
        }
        assertThrows(SQLException::class.java) {
            c.owner("UPDATE bank_account SET has_movements = false, version = version + 1 WHERE id = '${c.bi}'")
        }
        // An inactive bank account without movements cannot take it either (security review 2026-11-23, L2).
        val closed = c.bankAccount("111020103", "Cerrada", "Otro", "000-3", active = false)
        c.manager
            .patch("/api/v1/bank-accounts/$closed", """{"ledgerAccountId":"${c.account("111020101")}"}""", "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_UNIQUE"))
    }

    // ---- the journal's side (UC-JRN-002..004) ----------------------------------------------------------------------------

    @Test
    fun `TC-JRN-002-15 a module's entry in the register`() {
        val c = Company()
        c.recorded()
        c.recorded(c.body("TRANSFERENCIA", other = null, destination = c.bac, amount = 10))
        val journal = signedIn(c.tenant, "journal.read")
        val register = journal.get("/api/v1/journal-entries", "from" to "$YEAR-01-01", "to" to "$YEAR-12-31", "type" to "IN")
        assertEquals(listOf("TREASURY"), register.read<List<String>>("$.items[*].origin"))
        assertEquals(listOf("BANK_MOVEMENT"), register.read<List<String>>("$.items[*].document.type"))
        assertEquals(listOf("MAIN"), register.read<List<String>>("$.items[*].document.purpose"))
        assertEquals(listOf("BOL-1"), register.read<List<String>>("$.items[*].reference"))
        assertEquals(
            listOf("TB"),
            journal
                .get(
                    "/api/v1/journal-entries",
                    "from" to "$YEAR-01-01",
                    "to" to "$YEAR-12-31",
                    "type" to "TB",
                ).read<List<String>>("$.items[*].type"),
        )
    }

    @Test
    fun `TC-JRN-003-07 a module's entry`() {
        val c = Company()
        val id = c.recorded()
        c.void(id).andExpect(status().isOk)
        val entry = c.entryOf(id)
        val journal = signedIn(c.tenant, "journal.read")
        val read = journal.get("/api/v1/journal-entries/${entry["id"]}").andExpect(status().isOk)
        assertEquals(id, read.read<String>("$.document.id"))
        assertEquals("TREASURY", read.read<String>("$.origin"))
        assertEquals("111020101", read.read<String>("$.lines[0].account.code"))
        val reversal = c.rows("SELECT id FROM journal_entry WHERE reversal_of = ?", entry["id"]).single()["id"]
        val back = journal.get("/api/v1/journal-entries/$reversal").andExpect(status().isOk)
        assertNull(back.read<Any?>("$.document"))
        assertEquals("REVERSAL", back.read<String>("$.origin"))
        assertEquals(entry["number"], back.read<String>("$.reference"))
    }

    @Test
    fun `TC-JRN-004-21 a module's entry is voided from its document`() {
        val c = Company()
        val id = c.recorded()
        val entry = c.entryOf(id)
        signedIn(c.tenant, "journal.void")
            .post("/api/v1/journal-entries/${entry["id"]}/void", """{"reason":"x"}""", mapOf("If-Match" to "\"1\""))
            .expectError(409, "JRN_ENTRY_BELONGS_TO_DOCUMENT")
            .andExpect(jsonPath("$.params.documentType").value("BANK_MOVEMENT"))
            .andExpect(jsonPath("$.params.documentId").value(id))
        assertEquals("POSTED", c.entryOf(id)["status"])
        assertEquals(0, c.rows("SELECT 1 FROM journal_entry WHERE type = 'RV'").size)
    }

    @Test
    fun `TC-JRN-004-22 the database keeps one live entry per document`() {
        val c = Company()
        val id = c.recorded()
        val entry = c.entryOf(id)

        fun refused(sql: String): String = assertThrows(SQLException::class.java, { c.owner(sql) }, sql).message.orEmpty()

        // An entry inserted by hand with the next counter value, so the number guard passes and the document's rules are reached.
        fun entry(documentColumns: String): String =
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'IN' AND year = $YEAR; " +
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                "line_count, document_type, document_id, document_purpose, created_at, updated_at, created_by, updated_by) VALUES " +
                "('${UUID.randomUUID()}', '${c.tenant}', 'IN-$YEAR-000002', 'IN', 'TREASURY', '$YEAR-03-10', " +
                "'${c.periods.getValue(3)}', 'POSTED', 'GTQ', 1, 2, $documentColumns, now(), now(), '${UUID.randomUUID()}', " +
                "'${UUID.randomUUID()}')"
        // A second posted entry for the same document and purpose; a module's entry with a type and no id.
        refused(entry("'BANK_MOVEMENT', '$id', 'MAIN'")).let { assertTrue(it.contains("journal_entry_document_uq"), it) }
        refused(entry("'BANK_MOVEMENT', NULL, 'MAIN'")).let { assertTrue(it.contains("journal_entry_document_ck"), it) }
        refused(entry("NULL, NULL, NULL")).let { assertTrue(it.contains("journal_entry_document_ck"), it) }
        // A posted entry's document never changes (the void guard).
        refused("UPDATE journal_entry SET document_id = NULL WHERE id = '${entry["id"]}'")
        refused("UPDATE journal_entry SET document_purpose = 'OTHER', version = version + 1 WHERE id = '${entry["id"]}'")
        assertEquals("MAIN", c.entryOf(id)["document_purpose"])
    }

    private companion object {
        const val YEAR = 2026
    }
}
