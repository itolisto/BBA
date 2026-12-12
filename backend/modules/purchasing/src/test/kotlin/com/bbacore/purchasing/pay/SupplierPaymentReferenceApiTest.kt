package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 14b stage 1: an ACH or electronic supplier payment prepared without its reference and completed after posting with the bank's
 * lot (UC-PAY-008 A6, UC-PAY-025, BR-PAY-029), and the bank reference registry the payments claim in (BR-TRE-018).
 */
class SupplierPaymentReferenceApiTest : AbstractApiTest() {
    private fun desk(): PaymentDesk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        return PaymentDesk(PayCompany(clock, signer), signer)
    }

    private fun PaymentDesk.electronicSupplier(): UUID = c.supplier(method = "ELECTRONICO", bankVerified = true, bankCode = "BAC")

    /** A preparation's body by [method]; with [reference] null the body names none. */
    private fun PaymentDesk.electronic(
        supplier: UUID,
        method: String = "ACH",
        reference: String? = null,
        bank: UUID = if (method == "ELECTRONICO") c.otherBank else c.bank,
        cents: Long = 10_000,
    ): String {
        val body = body(listOf(invoiceOf(cents, supplier = supplier) to cents), supplier = supplier, method = method, bank = bank)
        val given = Regex(""""reference":"[^"]*",""")
        return if (reference == null) body.replace(given, "") else body.replace(given, """"reference":"$reference",""")
    }

    private fun PaymentDesk.completer(): TestClient = person(PAY_READ, "payment_reference.update")

    private fun PaymentDesk.complete(
        id: String,
        reference: String,
        lot: String? = null,
        by: TestClient = completer(),
        version: Long = version(id),
    ): ResultActions =
        by.patch(
            "$PAYMENTS/$id/bank-reference",
            """{"reference":"$reference"""" + (lot?.let { ""","lot":"$it"""" } ?: "") + "}",
            "\"$version\"",
        )

    private fun PaymentDesk.registry(id: String): List<Map<String, Any?>> =
        c.query(
            "SELECT voucher_kind, reference_key, released_at, released_by FROM bank_reference WHERE document_id = ?::uuid " +
                "ORDER BY created_at, id",
            id,
        )

    private fun PaymentDesk.live(id: String): List<String> =
        registry(id)
            .filter {
                it["released_at"] == null
            }.map { "${it["voucher_kind"]}:${it["reference_key"]}" }

    private fun PaymentDesk.events(action: String): Long =
        c
            .query("SELECT count(*) AS n FROM audit_event WHERE tenant_id = ? AND action = ?", c.tenant, action)
            .single()["n"]
            .long()!!

    /** A statement of [bank] for this month, so its book items can be read (UC-TRE-021). */
    private fun PaymentDesk.statement(bank: UUID): UUID {
        val statement = UUID.randomUUID()
        val today = c.today()
        c.owner(
            "ALTER TABLE bank_statement DISABLE TRIGGER USER",
            "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, is_first, opening_balance) " +
                "VALUES ('$statement', '${c.tenant}', '$bank', ${today.year}, ${today.monthValue}, true, 0)",
            "ALTER TABLE bank_statement ENABLE TRIGGER USER",
        )
        return statement
    }

    // ---- UC-PAY-008 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-008-22 an ACH or electronic payment without its reference`() {
        val d = desk()
        val supplier = d.electronicSupplier()
        listOf("ACH", "ELECTRONICO").forEach { method ->
            val created = d.prepare(d.electronic(supplier, method)).andExpect(status().isCreated)
            assertNull(created.read<Any?>("$.reference"))
            val id = created.read<String>("$.id")
            assertTrue(d.registry(id).isEmpty(), "nothing claimed")
            d.approved(id)
            val line =
                d.c.query(
                    "SELECT description FROM journal_entry_line WHERE entry_id = ? ORDER BY line_no DESC LIMIT 1",
                    d.entryOf(id)["id"],
                )
            assertEquals(method, line.single()["description"])
        }
        listOf("CHEQUE").forEach { method ->
            d
                .prepare(d.electronic(supplier, method))
                .andExpect(status().isBadRequest)
                .also { assertEquals(listOf("reference" to "REQUIRED"), it.fieldErrors()) }
        }
    }

    @Test
    fun `TC-PAY-008-23 a reference once per bank account and kind`() {
        val d = desk()
        val c = d.c
        val supplier = d.electronicSupplier()
        val first = d.prepared(d.electronic(supplier, reference = "ACH-7781"))
        assertEquals(listOf("ACH:ACH-7781"), d.live(first))
        // Another module's document holding the same key as another kind (a bank movement's transfer).
        c.owner(
            "INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, document_id, " +
                "created_by) VALUES (gen_random_uuid(), '${c.tenant}', '${c.bank}', 'TRANSFERENCIA', 'ACH7781', 'BANK_MOVEMENT', " +
                "gen_random_uuid(), gen_random_uuid())",
        )
        // Another key (the dash kept); the bank movement's same key is another kind.
        d.prepare(d.electronic(supplier, reference = "ach7781")).andExpect(status().isCreated)
        val counter = c.counter("PAG")
        d
            .prepare(d.electronic(supplier, reference = "ach -7781"))
            .refused(409, "TRE_REFERENCE_DUPLICATE")
            .also {
                assertEquals("SUPPLIER_PAYMENT", it.read<String>("$.params.documentType"))
                assertEquals(first, it.read<String>("$.params.documentId"))
            }
        assertEquals(counter, c.counter("PAG"), "no number taken")
        d.prepare(d.electronic(supplier, "ELECTRONICO", reference = "ACH-7781")).andExpect(status().isCreated)
        // ACH to another bank than the paying account's: a supplier of the first bank, paid from the second.
        val firstBank = c.supplier(method = "ACH", bankVerified = true, bankCode = "BI")
        d.prepare(d.electronic(firstBank, reference = "ACH-7781", bank = c.otherBank)).andExpect(status().isCreated)
        val message =
            c.ownerError(
                "INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, document_id, " +
                    "created_by) VALUES (gen_random_uuid(), '${c.tenant}', '${c.bank}', 'ACH', 'ACH7781', 'SUPPLIER_PAYMENT', " +
                    "gen_random_uuid(), gen_random_uuid())",
            )
        assertTrue(message.orEmpty().contains("bank_reference_live_uq"), message)
    }

    // ---- UC-PAY-010, UC-PAY-011 ---------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-010-15 the void frees an electronic reference, not a cheque's number`() {
        val d = desk()
        val supplier = d.electronicSupplier()
        val ach = d.posted(d.electronic(supplier, reference = "ACH-55"))
        val chequeNumber = reference()
        val cheque = d.posted(d.electronic(supplier, "CHEQUE", reference = chequeNumber))
        d.void(ach).andExpect(status().isOk)
        d.void(cheque).andExpect(status().isOk)
        assertTrue(d.live(ach).isEmpty())
        assertEquals(d.c.idOf(d.manager), d.registry(ach).single()["released_by"])
        assertEquals(1, d.live(cheque).size, "a voided cheque keeps its number")
        d.prepare(d.electronic(supplier, reference = "ACH-55")).andExpect(status().isCreated)
        d.prepare(d.electronic(supplier, "CHEQUE", reference = chequeNumber)).refused(409, "PAY_CHEQUE_DUPLICATE")
    }

    @Test
    fun `TC-PAY-011-04 the rejection frees the reference`() {
        val d = desk()
        val supplier = d.electronicSupplier()
        val id = d.prepared(d.electronic(supplier, "ELECTRONICO", reference = "E-1"))
        d.reject(id).andExpect(status().isOk)
        assertTrue(d.live(id).isEmpty())
        d.prepare(d.electronic(supplier, "ELECTRONICO", reference = "E-1")).andExpect(status().isCreated)
    }

    // ---- UC-PAY-025 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-025-02 set and change`() {
        val d = desk()
        val id = d.posted(d.electronic(d.electronicSupplier()))
        val completer = d.completer()
        val before = d.version(id)
        val set = d.complete(id, "R-1", "L-1", completer).andExpect(status().isOk)
        set.andExpect(header().string("ETag", "\"${before + 1}\""))
        assertEquals("R-1", set.read<String>("$.reference"))
        assertEquals("L-1", set.read<String>("$.bankLot"))
        assertEquals(d.c.idOf(completer).toString(), set.read<String>("$.referenceSetBy.id"))
        assertNotNull(set.read<Any?>("$.referenceSetAt"))
        assertEquals(listOf("ACH:R-1"), d.live(id))
        val changed = d.complete(id, "R 2", by = completer).andExpect(status().isOk)
        assertEquals("R 2", changed.read<String>("$.reference"))
        assertNull(changed.read<Any?>("$.bankLot"))
        assertEquals("CONTABILIZADO", changed.read<String>("$.status"))
        assertEquals(listOf("ACH:R2"), d.live(id))
        assertEquals(2, d.registry(id).size)
        // A1: the same reference again keeps the registry's row and changes the lot.
        d.complete(id, "r2", "L-9", completer).andExpect(status().isOk)
        assertEquals(2, d.registry(id).size)
        assertEquals(3L, d.events("supplier_payment.reference"))
        assertEquals(d.paymentRow(id)["number"], d.entryOf(id)["reference"], "the entry keeps what it posted")
    }

    @Test
    fun `TC-PAY-025-03 unique per bank account and kind`() {
        val d = desk()
        val supplier = d.electronicSupplier()
        val holder = d.prepared(d.electronic(supplier, reference = "R-77"))
        val id = d.posted(d.electronic(supplier))
        d
            .complete(id, "r-7 7")
            .refused(409, "TRE_REFERENCE_DUPLICATE")
            .also { assertEquals(holder, it.read<String>("$.params.documentId")) }
        assertNull(d.paymentRow(id)["reference"])
        val elsewhere = d.posted(d.electronic(d.c.supplier(method = "ACH", bankVerified = true, bankCode = "BI"), bank = d.c.otherBank))
        d.complete(elsewhere, "R-77").andExpect(status().isOk)
    }

    @Test
    fun `TC-PAY-025-04 frozen once matched`() {
        val d = desk()
        val c = d.c
        val id = d.posted(d.electronic(d.electronicSupplier(), "ELECTRONICO", reference = "R-9"))
        val entry = d.entryOf(id)["id"]
        val statement = d.statement(c.bank)
        val match = UUID.randomUUID()
        c.owner(
            "ALTER TABLE bank_match DISABLE TRIGGER USER",
            "ALTER TABLE bank_match_item DISABLE TRIGGER USER",
            "INSERT INTO bank_match (id, tenant_id, statement_id, total, line_count, item_count, created_by, updated_by) " +
                "VALUES ('$match', '${c.tenant}', '$statement', -10000, 1, 1, gen_random_uuid(), gen_random_uuid())",
            "INSERT INTO bank_match_item (id, tenant_id, match_id, entry_id, line_no, amount, entry_date) " +
                "VALUES (gen_random_uuid(), '${c.tenant}', '$match', '$entry', 2, -10000, '${c.today()}')",
            "ALTER TABLE bank_match ENABLE TRIGGER USER",
            "ALTER TABLE bank_match_item ENABLE TRIGGER USER",
        )
        val before = d.version(id)
        d.complete(id, "R-10").refused(409, "PAY_REFERENCE_FROZEN")
        assertEquals("R-9", d.paymentRow(id)["reference"])
        assertEquals(before, d.version(id))
        assertEquals(listOf("ELECTRONICO:R-9"), d.live(id))
    }

    @Test
    fun `TC-PAY-025-05 refusals`() {
        val d = desk()
        val other = desk()
        val supplier = d.electronicSupplier()
        val pending = d.prepared(d.electronic(supplier))
        d.complete(pending, "R-5").refused(409, "PAY_PAYMENT_STATUS_INVALID")
        val voided = d.posted(d.electronic(supplier)).also { d.void(it).andExpect(status().isOk) }
        d.complete(voided, "R-5").refused(409, "PAY_PAYMENT_STATUS_INVALID")
        val cheque = d.posted(d.electronic(supplier, "CHEQUE", reference = reference()))
        d
            .complete(cheque, "R-5")
            .refused(422, "PAY_REFERENCE_METHOD")
            .also { assertEquals("CHEQUE", it.read<String>("$.params.method")) }
        val posted = d.posted(d.electronic(supplier))
        val completer = d.completer()
        listOf(
            "{}",
            """{"reference":""}""",
            """{"reference":"${"R".repeat(41)}"}""",
            """{"reference":"A_B"}""",
            """{"reference":"R-5","lot":"L_1"}""",
            """{"reference":"R-5","status":"X"}""",
        ).forEach { completer.patch("$PAYMENTS/$posted/bank-reference", it, "\"${d.version(posted)}\"").andExpect(status().isBadRequest) }
        d.complete(posted, "R-5", by = d.manager).andExpect(status().isForbidden)
        d.person("payment_reference.update").patch("$PAYMENTS/$posted/bank-reference", "{}").andExpect(status().isForbidden)
        d.complete(posted, "R-5", by = completer, version = 0).andExpect(status().`is`(412))
        completer.patch("$PAYMENTS/$posted/bank-reference", """{"reference":"R-5"}""").andExpect(status().`is`(428))
        other.complete(posted, "R-5", by = other.completer(), version = 1).andExpect(status().isNotFound)
        assertNull(d.paymentRow(posted)["reference"])
        assertEquals(0L, d.events("supplier_payment.reference"))
    }

    @Test
    fun `TC-PAY-025-06 the reconciliation's book item shows the late reference and its lot`() {
        val d = desk()
        val c = d.c
        val id = d.posted(d.electronic(d.electronicSupplier()))
        val statement = d.statement(c.bank)
        val reader = d.person(PAY_READ, "bank.read")

        fun item(): Map<String, Any?> =
            reader
                .get("/api/v1/bank-statements/$statement/book-items", "size" to "50")
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.items")
                .single { (it["document"] as Map<*, *>?)?.get("id") == id }
        assertNull(item()["bankReference"])
        assertNull(item()["lot"])
        d.complete(id, "ACH-1", "L-118").andExpect(status().isOk)
        assertEquals("ACH-1", item()["bankReference"])
        assertEquals("L-118", item()["lot"])
    }

    @Test
    fun `TC-PAY-025-07 the database's guard`() {
        val d = desk()
        val c = d.c
        val supplier = d.electronicSupplier()
        val cheque = d.posted(d.electronic(supplier, "CHEQUE", reference = reference()))
        val ach = d.posted(d.electronic(supplier))
        val pending = d.prepared(d.electronic(supplier))

        fun refused(sql: String) = assertEquals(CHECK_VIOLATION, c.asApp(sql), sql)
        refused(
            "UPDATE supplier_payment SET reference = '999', reference_set_at = now(), reference_set_by = created_by, " +
                "version = version + 1 WHERE id = '$cheque'",
        )
        refused("UPDATE supplier_payment SET reference = 'X-1', version = version + 1 WHERE id = '$ach'")
        refused(
            "UPDATE supplier_payment SET bank_lot = 'L-1', reference = 'X-1', reference_set_at = now(), " +
                "reference_set_by = created_by, version = version + 1 WHERE id = '$pending'",
        )
        refused(
            "INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, document_id, " +
                "created_by) VALUES (gen_random_uuid(), '${c.tenant}', '${c.bank}', 'DEPOSITO', 'X', 'SUPPLIER_PAYMENT', " +
                "'$ach', gen_random_uuid())",
        )
        // The same claim, of a kind the document may hold, as the application role: allowed (rolled back).
        assertNull(
            c.asApp(
                "INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, " +
                    "document_id, created_by) VALUES (gen_random_uuid(), '${c.tenant}', '${c.bank}', 'ACH', 'X', 'SUPPLIER_PAYMENT', " +
                    "'$ach', gen_random_uuid())",
            ),
        )
    }

    private companion object {
        const val CHECK_VIOLATION = "23514"
    }
}
