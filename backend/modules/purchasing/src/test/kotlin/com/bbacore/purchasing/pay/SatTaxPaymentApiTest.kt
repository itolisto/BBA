package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 14h: other taxes paid to SAT, the kind `IMPUESTO` of a payment to SAT (BR-PAY-030, BR-TAX-026; UC-PAY-018..023 as revised,
 * UC-PAY-026), on the seven tax roles' V41 accounts the demo names (provisional on N-9).
 */
class SatTaxPaymentApiTest : AbstractApiTest() {
    private val sat = "/api/v1/sat-payments"
    private val types = "/api/v1/sat-payment-types"

    /** The tax roles and their accounts (V231 `taxOptions152`). */
    private val taxRoles =
        mapOf(
            "VAT_DEBIT" to VAT_DEBIT,
            "ISR_PAYABLE" to ISR_PAYABLE,
            "ISR_ANNUAL_PAYABLE" to "211020205",
            "ISR_PREPAYMENT" to "112020103",
            "ISO_PAYABLE" to ISO_PAYABLE,
            "VAT_SPECIAL_WITHHELD" to "211020206",
            "ISR_SALARIES_WITHHELD" to "211020203",
        )

    private fun desk(roles: Boolean = true): PaymentDesk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        val d = PaymentDesk(PayCompany(clock, signer), signer)
        if (roles) taxRoles.forEach { (role, code) -> d.c.role(role, code) }
        return d
    }

    private fun PaymentDesk.taxBody(
        taxType: String = "IVA",
        amount: Long = 1_250_000,
        month: String = c.today().toString().take(MONTH_TEXT),
        date: LocalDate = c.today(),
        account: String? = null,
        extra: String = "",
    ) = """{"kind":"IMPUESTO","taxType":"$taxType","month":"$month","bankAccountId":"${c.otherBank}","paymentDate":"$date",""" +
        """"amount":$amount,"method":"BANCASAT"""" + (account?.let { ""","accountId":"${c.account(it)}"""" } ?: "") + "$extra}"

    private fun PaymentDesk.taxPrepare(
        body: String,
        by: TestClient = treasurer,
    ): ResultActions = by.post(sat, body, key())

    private fun PaymentDesk.taxPrepared(body: String = taxBody()): String = taxPrepare(body).andExpect(status().isCreated).read("$.id")

    private fun PaymentDesk.versionOf(id: String): Long = reader.get("$sat/$id").read<Number>("$.version").toLong()

    private fun PaymentDesk.approveSat(
        id: String,
        by: TestClient = manager,
    ): ResultActions = by.post("$sat/$id/approve", null, ifMatch(versionOf(id)))

    private fun PaymentDesk.voidSat(
        id: String,
        by: TestClient = manager,
    ): ResultActions = by.post("$sat/$id/void", """{"reason":"Monto equivocado"}""", ifMatch(versionOf(id)))

    private fun PaymentDesk.lines(id: String): List<Map<String, Any?>> =
        c.query(
            "SELECT l.line_no, l.debit, l.credit, a.code FROM journal_entry_line l JOIN journal_entry e ON e.id = l.entry_id " +
                "JOIN account a ON a.id = l.account_id WHERE e.document_type = 'SAT_PAYMENT' AND e.document_id = ?::uuid " +
                "AND e.reversal_of IS NULL ORDER BY l.line_no",
            id,
        )

    private fun PaymentDesk.payments(): Long =
        c.query("SELECT count(*) AS n FROM sat_payment WHERE tenant_id = ?", c.tenant).single()["n"].long()!!

    private fun PaymentDesk.after(
        id: String,
        action: String,
        field: String,
    ): String? =
        c
            .query(
                "SELECT after ->> '$field' AS v FROM audit_event WHERE tenant_id = ? AND action = '$action' AND entity_id = ?::uuid",
                c.tenant,
                id,
            ).single()["v"] as String?

    // ---- UC-PAY-026 ----------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-026-01 the kinds and the tax types of a date, each with its account`() {
        val d = desk()
        d.c.role("ISO_PAYABLE", null)
        val list = d.reader.get(types, "date" to d.c.today().toString()).andExpect(status().isOk)
        assertEquals(
            listOf("ISR_RETENCIONES") + List(7) { "IMPUESTO" },
            list.read<List<String>>("$.items[*].kind"),
        )
        assertEquals(
            listOf(null, "IVA", "ISR_PAGAR", "ISR_ANUAL", "ISR_TRIMESTRAL", "ISO", "IVA_FACTURAS_ESPECIALES", "ISR_ASALARIADOS"),
            list.read<List<String?>>("$.items[*].taxType"),
        )
        assertEquals(
            listOf("ISR_WITHHELD") + taxRoles.keys,
            list.read<List<String>>("$.items[*].role"),
        )
        assertEquals(Codes.ISR_WITHHELD, list.read<String>("$.items[0].account.code"))
        assertEquals(VAT_DEBIT, list.read<String>("$.items[1].account.code"))
        assertEquals(listOf(null), list.read<List<Any?>>("$.items[?(@.taxType=='ISO')].account"), "the role names none")
        // Today when no date is sent.
        assertEquals(
            8,
            d.reader
                .get(types)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-PAY-026-02 before the first type, and the invalid parameters`() {
        val d = desk()
        assertEquals(
            listOf("ISR_RETENCIONES"),
            d.reader
                .get(types, "date" to "2025-12-31")
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].kind"),
        )
        listOf("date" to "2026-02-30", "date" to "11/12/2026", "sort" to "role", "page" to "1").forEach {
            assertEquals(
                it.first,
                d.reader
                    .get(types, it)
                    .refused(400, "QUERY_PARAM_INVALID")
                    .read<String>("$.params.param"),
            )
        }
        d.reader.get(types, "date" to "2026-01-01", "date" to "2026-01-02").refused(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-PAY-026-03 permission`() {
        val d = desk()
        d.person("supplier.read").get(types).andExpect(status().isForbidden)
    }

    @Test
    fun `TC-PAY-026-04 the tax list, the database's types and the roles agree`() {
        val d = desk()
        val list = d.reader.get(types).andExpect(status().isOk)
        val codes = list.read<List<String?>>("$.items[*].taxType").filterNotNull()
        val roles = list.read<List<String>>("$.items[?(@.kind=='IMPUESTO')].role")

        fun quoted(text: String) = Regex("'([A-Z_]+)'").findAll(text).map { it.groupValues[1] }.toSet()
        val typeCheck =
            d.c
                .query("SELECT pg_get_constraintdef(oid) AS d FROM pg_constraint WHERE conname = 'sat_payment_tax_type_ck'")
                .single()["d"] as String
        assertEquals(codes.toSet(), quoted(typeCheck), "sat_payment_tax_type_ck lists the types of tax.api.TaxPaymentTypes")
        val function =
            d.c
                .query("SELECT prosrc AS d FROM pg_proc WHERE proname = 'sat_payment_tax_line_agrees'")
                .single()["d"] as String
        assertEquals(roles.toSet(), quoted(function.substringAfter("s.role IN")), "sat_payment_tax_line_agrees names their roles")
        val roleCheck =
            d.c
                .query("SELECT pg_get_constraintdef(oid) AS d FROM pg_constraint WHERE conname = 'system_account_role_ck'")
                .single()["d"] as String
        assertTrue(quoted(roleCheck).containsAll(roles), "every role is one the ledger accepts (BR-COA-007)")
    }

    // ---- UC-PAY-020 A1 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-020-06 another tax prepared, on its role's account or another tax role's`() {
        val d = desk()
        val withholdings =
            d.c
                .query("SELECT count(*) AS n FROM isr_withholding WHERE tenant_id = ?", d.c.tenant)
                .single()["n"]
                .long()
        val iva = d.taxPrepare(d.taxBody()).andExpect(status().isCreated)
        assertEquals("IMPUESTO", iva.read<String>("$.kind"))
        assertEquals("IVA", iva.read<String>("$.taxType"))
        assertEquals("PENDIENTE_APROBACION", iva.read<String>("$.status"))
        assertEquals(1_250_000L, iva.read<Any>("$.total").long())
        assertEquals(1, iva.read<Int>("$.lineCount"))
        assertEquals(listOf("IMPUESTO"), iva.read<List<String>>("$.lines[*].lineKind"))
        assertEquals(listOf(VAT_DEBIT), iva.read<List<String>>("$.lines[*].account.code"))
        assertEquals(listOf(null), iva.read<List<Any?>>("$.lines[*].withholding"))
        val ivaId = iva.read<String>("$.id")
        assertEquals("false", d.after(ivaId, "sat_payment.prepare", "accountChosen"))
        assertEquals("IMPUESTO", d.after(ivaId, "sat_payment.prepare", "kind"))
        assertEquals(VAT_DEBIT, d.after(ivaId, "sat_payment.prepare", "account"))

        val iso = d.taxPrepared(d.taxBody("ISO", 75_000, account = ISR_PAYABLE))
        assertEquals(
            listOf(ISR_PAYABLE),
            d.reader
                .get("$sat/$iso")
                .read<List<String>>("$.lines[*].account.code"),
        )
        assertEquals("true", d.after(iso, "sat_payment.prepare", "accountChosen"))
        // The type's own account sent explicitly is not a choice.
        val own = d.taxPrepared(d.taxBody("ISO", 10_000, account = ISO_PAYABLE))
        assertEquals("false", d.after(own, "sat_payment.prepare", "accountChosen"))
        // A complementary payment of the same type and month is allowed; no entry while pending; no withholding touched.
        d.taxPrepared(d.taxBody("IVA", 100))
        assertEquals(0, d.c.query("SELECT 1 FROM journal_entry WHERE document_type = 'SAT_PAYMENT' AND tenant_id = ?", d.c.tenant).size)
        assertEquals(
            withholdings,
            d.c
                .query("SELECT count(*) AS n FROM isr_withholding WHERE tenant_id = ?", d.c.tenant)
                .single()["n"]
                .long(),
        )
    }

    @Test
    fun `TC-PAY-020-07 another tax refused`() {
        val d = desk()
        d.c.role("ISO_PAYABLE", null)
        val counter = d.c.counter("PSA")

        fun invalid(
            body: String,
            field: String,
            code: String,
        ) {
            val errors = d.taxPrepare(body).refused(400, "VALIDATION_FAILED").fieldErrors()
            assertTrue(errors.contains(field to code), "$field $code in $errors")
        }
        val unknown = d.taxPrepare(d.taxBody("IVA_X")).refused(422, "PAY_SAT_TAX_TYPE_UNKNOWN")
        assertEquals("IVA_X", unknown.read<String>("$.params.taxType"))
        d.taxPrepare(d.taxBody("iva")).refused(422, "PAY_SAT_TAX_TYPE_UNKNOWN")
        d.taxPrepare(d.taxBody("ISR_EMPLEADOS")).refused(422, "PAY_SAT_TAX_TYPE_UNKNOWN")
        val missing = d.taxPrepare(d.taxBody("ISO")).refused(422, "PAY_SYSTEM_ACCOUNT_MISSING")
        assertEquals("ISO_PAYABLE", missing.read<String>("$.params.role"))
        listOf(Codes.ISR_WITHHELD, Codes.OTHER_BANK, Codes.EXPENSE).forEach {
            d.taxPrepare(d.taxBody(account = it)).refused(422, "PAY_SAT_ACCOUNT_NOT_ALLOWED")
        }
        d
            .taxPrepare(d.taxBody().replace(""""amount":1250000""", """"amount":1250000,"accountId":"${UUID.randomUUID()}""""))
            .refused(422, "PAY_SAT_ACCOUNT_NOT_ALLOWED")
        invalid(d.taxBody(extra = ""","total":1"""), "total", "UNKNOWN_FIELD")
        invalid(d.taxBody(extra = ""","count":1"""), "count", "UNKNOWN_FIELD")
        val month =
            d.c
                .today()
                .toString()
                .take(MONTH_TEXT)
        invalid(
            """{"month":"$month","bankAccountId":"${d.c.otherBank}","paymentDate":"${d.c.today()}","total":1,"count":1,"amount":5}""",
            "amount",
            "UNKNOWN_FIELD",
        )
        invalid(
            """{"kind":"ISR_RETENCIONES","month":"$month","bankAccountId":"${d.c.otherBank}","paymentDate":"${d.c.today()}",""" +
                """"total":1,"count":1,"taxType":"IVA"}""",
            "taxType",
            "UNKNOWN_FIELD",
        )
        invalid(d.taxBody().replace(""""kind":"IMPUESTO"""", """"kind":"IVA""""), "kind", "NOT_ALLOWED_VALUE")
        invalid(
            d.taxBody(
                month =
                    d.c
                        .today()
                        .plusMonths(1)
                        .toString()
                        .take(MONTH_TEXT),
            ),
            "month",
            "OUT_OF_RANGE",
        )
        invalid(d.taxBody(amount = 0), "amount", "OUT_OF_RANGE")
        invalid(d.taxBody().replace(""""taxType":"IVA",""", ""), "taxType", "REQUIRED")
        invalid(d.taxBody().replace(""""amount":1250000,""", ""), "amount", "REQUIRED")
        invalid(d.taxBody().replace(d.c.otherBank.toString(), d.c.closedBank.toString()), "bankAccountId", "REFERENCE_INACTIVE")
        d.taxPrepare(d.taxBody(), by = d.manager).andExpect(status().isForbidden)
        assertEquals(0L, d.payments(), "nothing saved")
        assertEquals(counter, d.c.counter("PSA"), "no number taken")
    }

    // ---- UC-PAY-021 A1, UC-PAY-022, UC-PAY-023 A1 ---------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-021-10 another tax approved and posted`() {
        val d = desk()
        val id = d.taxPrepared(d.taxBody("ISO", 75_000))
        d.approveSat(id, by = d.treasurer).andExpect(status().isForbidden)
        val posted = d.approveSat(id).andExpect(status().isOk)
        assertEquals("CONTABILIZADO", posted.read<String>("$.status"))
        assertNotNull(posted.read<String>("$.entry.number"))
        assertEquals(
            listOf(
                listOf(ISO_PAYABLE, 75_000L, 0L),
                listOf(Codes.OTHER_BANK, 0L, 75_000L),
            ),
            d.lines(id).map { listOf(it["code"], it["debit"].long(), it["credit"].long()) },
        )
        val entry =
            d.c
                .query("SELECT entry_date, concept FROM journal_entry WHERE document_type = 'SAT_PAYMENT' AND document_id = ?::uuid", id)
                .single()
        assertEquals(d.c.today().toString(), entry["entry_date"].toString())
        assertTrue((entry["concept"] as String).contains("ISO"), entry["concept"] as String)
        assertTrue(d.hasMovements(d.c.otherBank))
        assertNull(d.c.ownerError("SELECT public.sat_payment_entry_agrees('${d.c.tenant}', '$id')"))
    }

    @Test
    fun `TC-PAY-021-11 a role changed after the preparation neither moves nor blocks the payment`() {
        val d = desk()
        val id = d.taxPrepared()
        d.c.role("VAT_DEBIT", null)
        d.approveSat(id).andExpect(status().isOk)
        assertEquals(VAT_DEBIT, d.lines(id).first()["code"])
        d
            .voidSat(id)
            .andExpect(status().isOk)
            .also { assertEquals("ANULADO", it.read<String>("$.status")) }
    }

    @Test
    fun `TC-PAY-021-12 the database keeps a tax payment's shape`() {
        val d = desk()
        val c = d.c
        val t = c.tenant
        val id = d.taxPrepared(d.taxBody("ISO", 75_000)).also { d.approveSat(it).andExpect(status().isOk) }
        val iso = c.account(ISO_PAYABLE)
        val expense = c.account(Codes.EXPENSE)
        val oneLine = "the one line of a payment of another tax"
        assertTrue(
            c
                .ownerError(
                    "INSERT INTO sat_payment_line (tenant_id, payment_id, line_no, line_kind, account_id, amount) " +
                        "VALUES ('$t', '$id', 2, 'IMPUESTO', '$iso', 1)",
                ).orEmpty()
                .contains(oneLine),
            "a second line",
        )
        assertTrue(
            c
                .ownerError(
                    "INSERT INTO sat_payment_line (tenant_id, payment_id, line_no, line_kind, withholding_id, account_id, amount) " +
                        "VALUES ('$t', '$id', 2, 'IMPUESTO', gen_random_uuid(), '$iso', 1)",
                ).orEmpty()
                .contains("sat_payment_line_shape_ck"),
            "a line with a withholding and an account",
        )
        val expenseLine =
            c.ownerError(
                "ALTER TABLE sat_payment_line DISABLE TRIGGER sat_payment_line_guard_tg",
                "DELETE FROM sat_payment_line WHERE payment_id = '$id'",
                "INSERT INTO sat_payment_line (tenant_id, payment_id, line_no, line_kind, account_id, amount) " +
                    "VALUES ('$t', '$id', 1, 'IMPUESTO', '$expense', 75000)",
                "SET CONSTRAINTS ALL IMMEDIATE",
                "ALTER TABLE sat_payment_line ENABLE TRIGGER sat_payment_line_guard_tg",
            )
        assertTrue(expenseLine.orEmpty().contains("one of the tax roles names"), "an expense account no tax role names: $expenseLine")
        val guardOff = "ALTER TABLE sat_payment DISABLE TRIGGER sat_payment_guard_tg"
        assertTrue(
            c.ownerError(guardOff, "UPDATE sat_payment SET tax_type = NULL WHERE id = '$id'").orEmpty().contains("sat_payment_kind_tax_ck"),
        )
        assertTrue(
            c
                .ownerError(
                    guardOff,
                    "UPDATE sat_payment SET tax_type = 'DAI' WHERE id = '$id'",
                ).orEmpty()
                .contains("sat_payment_tax_type_ck"),
        )
        assertTrue(
            c
                .ownerError(guardOff, "UPDATE sat_payment SET line_count = 2 WHERE id = '$id'")
                .orEmpty()
                .contains("sat_payment_kind_tax_ck"),
        )
        assertNotNull(c.ownerError("UPDATE sat_payment SET tax_type = 'IVA', version = version + 1 WHERE id = '$id'"), "frozen")
        assertEquals("42501", c.asApp("UPDATE sat_payment SET tax_type = 'IVA' WHERE id = '$id'"))
        // A withholdings' payment with a tax type, and an IMPUESTO line on one.
        val withholder = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO", fiscalVerified = true)
        val invoice = c.recorded(c.body(listOf(c.expense(1_120_000)), supplier = withholder))
        d.posted(
            """{"supplierId":"$withholder","bankAccountId":"${c.bank}","method":"CHEQUE","reference":"${reference()}",""" +
                """"paymentDate":"${c.today()}","lines":[{"invoiceId":"$invoice","amount":1120000}]}""",
        )
        val retentions =
            d.treasurer
                .post(
                    sat,
                    """{"month":"${c.today().toString().take(MONTH_TEXT)}","bankAccountId":"${c.otherBank}",""" +
                        """"paymentDate":"${c.today()}","total":50000,"count":1}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        assertTrue(
            c
                .ownerError(guardOff, "UPDATE sat_payment SET tax_type = 'IVA' WHERE id = '$retentions'")
                .orEmpty()
                .contains("sat_payment_kind_tax_ck"),
        )
        assertTrue(
            c
                .ownerError(
                    "INSERT INTO sat_payment_line (tenant_id, payment_id, line_no, line_kind, account_id, amount) " +
                        "VALUES ('$t', '$retentions', 2, 'IMPUESTO', '$iso', 1)",
                ).orEmpty()
                .contains(oneLine),
            "an IMPUESTO line on a payment of withholdings",
        )
        // The entry's debit is the line's own account.
        val entry = c.query("SELECT id FROM journal_entry WHERE document_type = 'SAT_PAYMENT' AND document_id = ?::uuid", id).single()["id"]
        val message =
            c.ownerError(
                "ALTER TABLE journal_entry_line DISABLE TRIGGER USER",
                "UPDATE journal_entry_line SET account_id = '${c.account(ISR_PAYABLE)}' WHERE entry_id = '$entry' AND line_no = 1",
                "ALTER TABLE journal_entry_line ENABLE TRIGGER USER",
                "SELECT public.sat_payment_entry_agrees('$t', '$id')",
            )
        assertTrue(message.orEmpty().contains("each debit of its entry"), message)
    }

    @Test
    fun `TC-PAY-022-04 another tax rejected`() {
        val d = desk()
        val id = d.taxPrepared()
        val rejected =
            d.manager
                .post("$sat/$id/reject", """{"reason":"Monto del mes anterior"}""", ifMatch(d.versionOf(id)))
                .andExpect(status().isOk)
        assertEquals("RECHAZADO", rejected.read<String>("$.status"))
        assertEquals(0, d.lines(id).size, "no entry")
    }

    @Test
    fun `TC-PAY-023-07 another tax voided, never by its preparer`() {
        val d = desk()
        val id = d.taxPrepared(d.taxBody(extra = ""","reference":"BS-IVA-1""""))
        d.approveSat(id).andExpect(status().isOk)
        val voided = d.voidSat(id).andExpect(status().isOk)
        assertEquals("ANULADO", voided.read<String>("$.status"))
        assertNotNull(voided.read<String>("$.reversal.number"))
        // The reference is free again, and the preparer of another may not void it.
        val second = d.taxPrepared(d.taxBody(extra = ""","reference":"BS-IVA-1""""))
        d.approveSat(second).andExpect(status().isOk)
        val both = d.person(PAY_READ, PAY_PREPARE, PAY_VOID)
        val own = both.post(sat, d.taxBody(amount = 500), key()).andExpect(status().isCreated).read<String>("$.id")
        d.approveSat(own).andExpect(status().isOk)
        d.voidSat(own, by = both).refused(422, "JRN_VOID_BY_AUTHOR")
    }

    // ---- UC-PAY-018, UC-PAY-019 ----------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-018-05 the kind and the tax type filters`() {
        val d = desk()
        val iva = d.taxPrepared()
        val iso = d.taxPrepared(d.taxBody("ISO", 75_000))

        fun ids(vararg query: Pair<String, String>) =
            d.reader
                .get(sat, *query)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
        assertEquals(setOf(iva, iso), ids("kind" to "IMPUESTO").toSet())
        assertEquals(listOf(iso), ids("taxType" to "ISO"))
        assertEquals(emptyList<String>(), ids("kind" to "ISR_RETENCIONES"))
        assertEquals("IVA", d.reader.get(sat, "taxType" to "IVA").read<String>("$.items[0].taxType"))
        listOf("taxType" to "IVA_X", "taxType" to "iva", "kind" to "DUCAS").forEach {
            assertEquals(
                it.first,
                d.reader
                    .get(sat, it)
                    .refused(400, "QUERY_PARAM_INVALID")
                    .read<String>("$.params.param"),
            )
        }
    }

    @Test
    fun `TC-PAY-019-04 a tax payment's body`() {
        val d = desk()
        val id =
            d.taxPrepared(
                d.taxBody(
                    "ISR_TRIMESTRAL",
                    300_000,
                    month =
                        d.c
                            .today()
                            .toString()
                            .take(MONTH_TEXT),
                ),
            )
        val one = d.reader.get("$sat/$id").andExpect(status().isOk)
        assertEquals("ISR_TRIMESTRAL", one.read<String>("$.taxType"))
        assertEquals(1, one.read<List<Any>>("$.lines").size)
        assertEquals("IMPUESTO", one.read<String>("$.lines[0].lineKind"))
        assertEquals("112020103", one.read<String>("$.lines[0].account.code"))
        assertNull(one.read<Any?>("$.lines[0].withholding"))
    }

    private companion object {
        const val MONTH_TEXT = 7
        const val VAT_DEBIT = "211020201"
        const val ISR_PAYABLE = "211020202"
        const val ISO_PAYABLE = "211020209"
    }
}
