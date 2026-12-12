package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-PAY-008, UC-PAY-009 (slice 14b-5): a payment's adjustment lines (BR-PAY-043) and the destination bank (BR-PAY-042); UC-PAY-038 and
 * UC-PAY-039: the payment settings.
 */
class SupplierPaymentAdjustmentApiTest : AbstractApiTest() {
    private fun desk(): PaymentDesk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        return PaymentDesk(PayCompany(clock, signer), signer)
    }

    private fun PaymentDesk.adjustment(
        code: String,
        side: String,
        amount: Long,
        description: String = "Ajuste de tesorería",
    ): String = """{"accountId":"${c.account(code)}","side":"$side","description":"$description","amount":$amount}"""

    private fun PaymentDesk.withAdjustments(
        vararg adjustments: String,
        cents: Long = 10_000,
        method: String = "CHEQUE",
        supplier: UUID = c.supplier,
        bank: UUID = c.bank,
    ): String =
        body(
            listOf(invoiceOf(50_000, supplier = supplier) to cents),
            supplier = supplier,
            bank = bank,
            method = method,
            extra = """"adjustments":[${adjustments.joinToString(",")}]""",
        )

    @Test
    fun `TC-PAY-008-30 a debit and a credit adjustment post in order and move the bank amount`() {
        val d = desk()
        val c = d.c
        val id =
            d.prepared(d.withAdjustments(d.adjustment(Codes.OTHER_EXPENSE, "CREDITO", 500), d.adjustment(Codes.EXPENSE, "DEBITO", 2_000)))
        val page = d.reader.get("$PAYMENTS/$id")
        assertEquals(3, page.read<Number>("$.lineCount").toInt())
        assertEquals(10_000, page.read<Number>("$.total").toLong())
        assertEquals(11_500, page.read<Number>("$.bankAmount").toLong())
        assertEquals(listOf("APLICACION", "AJUSTE", "AJUSTE"), page.read<List<String>>("$.lines[*].kind"))
        assertEquals(listOf("DEBITO", "CREDITO"), page.read<List<String>>("$.lines[1:3].adjustment.side"))
        d.approved(id)
        val lines =
            c.query(
                "SELECT line_no, debit, credit FROM journal_entry_line WHERE entry_id = ? ORDER BY line_no",
                d.entryOf(id)["id"],
            )
        assertEquals(
            listOf(10_000L to 0L, 2_000L to 0L, 0L to 500L, 0L to 11_500L),
            lines.map { (it["debit"] as Number).toLong() to (it["credit"] as Number).toLong() },
        )
        d.void(id).andExpect(status().isOk)
    }

    @Test
    fun `TC-PAY-008-31 an adjustment account that cannot take it`() {
        val d = desk()
        val c = d.c
        // A bank account's ledger account (held), a system role's account, a group the settings exclude, a header account.
        listOf(
            Codes.CLOSED_BANK to "HELD",
            Codes.BANK to "SYSTEM_ROLE",
            Codes.ISR_WITHHELD to "SYSTEM_ROLE",
            Codes.GROUP to "NOT_POSTING",
        ).forEach { (code, reason) ->
            d
                .prepare(d.withAdjustments(d.adjustment(code, "DEBITO", 1_000)))
                .refused(422, "PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED")
                .also {
                    assertEquals(reason, it.read<String>("$.params.reason"), code)
                    assertEquals(1, it.read<Number>("$.params.line").toInt())
                }
        }
        // A group the company's settings exclude (BR-PAY-043), here the 612 expenses.
        c.owner(
            "INSERT INTO payment_setting (id, tenant_id, excluded_prefixes, created_by) " +
                "VALUES (gen_random_uuid(), '${c.tenant}', ARRAY['612'], gen_random_uuid())",
        )
        d.prepare(d.withAdjustments(d.adjustment(Codes.EXPENSE, "DEBITO", 1_000))).refused(422, "PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED").also {
            assertEquals("GROUP", it.read<String>("$.params.reason"))
        }
        assertEquals(0L, c.appCount("SELECT count(*) FROM supplier_payment"))
    }

    @Test
    fun `TC-PAY-008-32 the bank is paid more than nothing`() {
        val d = desk()
        d
            .prepare(d.withAdjustments(d.adjustment(Codes.EXPENSE, "CREDITO", 10_000)))
            .refused(422, "PAY_BANK_AMOUNT_NOT_POSITIVE")
        d.prepare(d.withAdjustments(d.adjustment(Codes.EXPENSE, "CREDITO", 9_999))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PAY-008-33 the destination bank fits the method`() {
        val d = desk()
        val c = d.c
        val same = c.supplier(method = "ACH", bankVerified = true, bankCode = "BI")
        val other = c.supplier(method = "ACH", bankVerified = true, bankCode = "BAC")
        val unknown = c.supplier(method = "ACH", bankVerified = true, bankCode = null)
        // ACH to the paying account's own bank is refused; to another bank it passes.
        d.prepare(d.withAdjustments(method = "ACH", supplier = same)).refused(422, "PAY_DESTINATION_BANK").also {
            assertEquals("SAME", it.read<String>("$.params.reason"))
            assertEquals("ACH", it.read<String>("$.params.method"))
        }
        d.prepare(d.withAdjustments(method = "ACH", supplier = other)).andExpect(status().isCreated)
        // An electronic payment to another bank is refused; to the same bank it passes.
        d.prepare(d.withAdjustments(method = "ELECTRONICO", supplier = other)).refused(422, "PAY_DESTINATION_BANK").also {
            assertEquals("DIFFERENT", it.read<String>("$.params.reason"))
        }
        d.prepare(d.withAdjustments(method = "ELECTRONICO", supplier = same)).andExpect(status().isCreated)
        // A bank with no code fits neither; a cheque has no destination.
        d.prepare(d.withAdjustments(method = "ACH", supplier = unknown)).refused(422, "PAY_DESTINATION_BANK").also {
            assertEquals("UNKNOWN", it.read<String>("$.params.reason"))
        }
        d.prepare(d.withAdjustments(method = "ELECTRONICO", supplier = other, bank = c.otherBank)).andExpect(status().isCreated)
        d.prepare(d.withAdjustments(supplier = unknown)).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PAY-009-30 the destination bank is checked again at the approval`() {
        val d = desk()
        val c = d.c
        val supplier = c.supplier(method = "ACH", bankVerified = true, bankCode = "BAC")
        val id = d.prepared(d.withAdjustments(method = "ACH", supplier = supplier))
        c.owner("UPDATE bank_account SET bank_code = 'BAC', version = version + 1 WHERE id = '${c.bank}'")
        d.approve(id).refused(422, "PAY_DESTINATION_BANK").also { assertEquals("SAME", it.read<String>("$.params.reason")) }
        assertEquals("PENDIENTE_APROBACION", d.status(id))
    }

    @Test
    fun `TC-PAY-009-31 an adjustment account closed after the preparation is refused at the approval`() {
        val d = desk()
        val c = d.c
        val id = d.prepared(d.withAdjustments(d.adjustment(Codes.EXPENSE, "DEBITO", 1_000)))
        c.owner("UPDATE account SET status = 'INACTIVE' WHERE id = '${c.account(Codes.EXPENSE)}'")
        d
            .approve(
                id,
            ).refused(422, "PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED")
            .also { assertEquals("INACTIVE", it.read<String>("$.params.reason")) }
    }

    @Test
    fun `TC-PAY-008-34 the body's limits and the retired method`() {
        val d = desk()
        d.prepare(d.body(listOf(d.invoiceOf(50_000) to 1_000L), method = "TRANSFERENCIA")).andExpect(status().isBadRequest).also {
            assertEquals(listOf("method" to "NOT_ALLOWED_VALUE"), it.fieldErrors())
        }
        val tooMany = (1..31).map { d.adjustment(Codes.EXPENSE, "DEBITO", 100) }.toTypedArray()
        d.prepare(d.withAdjustments(*tooMany)).andExpect(status().isBadRequest).also {
            assertEquals(listOf("adjustments" to "OUT_OF_RANGE"), it.fieldErrors())
        }
        d
            .prepare(
                d.withAdjustments(d.adjustment(Codes.EXPENSE, "DEBITO", 100, description = "abc")),
            ).andExpect(status().isBadRequest)
            .also {
                assertEquals(listOf("adjustments[0].description" to "TOO_SHORT"), it.fieldErrors())
            }
        d
            .prepare(
                d.body(
                    listOf(d.invoiceOf(50_000) to 1_000L),
                    extra = """"adjustments":[{"accountId":"${d.c.account(
                        Codes.EXPENSE,
                    )}","side":"X","description":"Ajuste uno","amount":1}]""",
                ),
            ).andExpect(status().isBadRequest)
            .also { assertEquals(listOf("adjustments[0].side" to "NOT_ALLOWED_VALUE"), it.fieldErrors()) }
        val thirty = (1..30).map { d.adjustment(Codes.EXPENSE, if (it % 2 == 0) "DEBITO" else "CREDITO", 100) }.toTypedArray()
        d.prepare(d.withAdjustments(*thirty)).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PAY-038-01 the default and the saved settings`() {
        val d = desk()
        val reader = d.reader
        val accountant = d.person(PAY_READ, "payment_setting.update")
        val first = reader.get(SETTINGS)
        assertEquals(listOf("111", "112", "113", "211", "221", "231"), first.read<List<String>>("$.excludedPrefixes"))
        assertEquals(0, first.read<Number>("$.version").toInt())
        assertNull(first.read<Any?>("$.updatedAt"))
        accountant.put(SETTINGS, """{"excludedPrefixes":["111","612"]}""", "\"0\"").andExpect(status().isOk)
        val saved = reader.get(SETTINGS)
        assertEquals(listOf("111", "612"), saved.read<List<String>>("$.excludedPrefixes"))
        assertEquals(1, saved.read<Number>("$.version").toInt())
        // The prefix just excluded now refuses an adjustment on an account of its group.
        d.prepare(d.withAdjustments(d.adjustment(Codes.EXPENSE, "DEBITO", 1_000))).refused(422, "PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED").also {
            assertEquals("GROUP", it.read<String>("$.params.reason"))
        }
    }

    @Test
    fun `TC-PAY-038-02 permission and parameters`() {
        val d = desk()
        d.person("supplier.read").get(SETTINGS).andExpect(status().isForbidden)
        d.reader.get("$SETTINGS?x=1").andExpect(status().isBadRequest)
    }

    @Test
    fun `TC-PAY-039-01 save, change and the same list`() {
        val d = desk()
        val accountant = d.person(PAY_READ, "payment_setting.update")
        accountant.put(SETTINGS, """{"excludedPrefixes":["111"]}""", "\"3\"").andExpect(status().isPreconditionFailed)
        accountant.put(SETTINGS, """{"excludedPrefixes":["111"]}""", "\"0\"").andExpect(status().isOk)
        accountant.put(SETTINGS, """{"excludedPrefixes":["111"]}""", "\"1\"").andExpect(status().isOk).also {
            assertEquals(1, it.read<Number>("$.version").toInt())
        }
        accountant.put(SETTINGS, """{"excludedPrefixes":[]}""", "\"1\"").andExpect(status().isOk).also {
            assertEquals(2, it.read<Number>("$.version").toInt())
        }
        assertEquals(2L, d.c.appCount("SELECT count(*) FROM audit_event WHERE action = 'payment_setting.update'"))
    }

    @Test
    fun `TC-PAY-039-02 invalid bodies and permission`() {
        val d = desk()
        val accountant = d.person(PAY_READ, "payment_setting.update")
        accountant.put(SETTINGS, "{}", "\"0\"").andExpect(status().isBadRequest).also {
            assertEquals(listOf("excludedPrefixes" to "REQUIRED"), it.fieldErrors())
        }
        accountant.put(SETTINGS, """{"excludedPrefixes":["12a","111","111"]}""", "\"0\"").andExpect(status().isBadRequest).also {
            assertEquals(listOf("excludedPrefixes[0]" to "INVALID_FORMAT", "excludedPrefixes[2]" to "NOT_UNIQUE"), it.fieldErrors())
        }
        val many = (100..120).joinToString(",") { "\"$it\"" }
        accountant.put(SETTINGS, """{"excludedPrefixes":[$many]}""", "\"0\"").andExpect(status().isBadRequest)
        d.reader.put(SETTINGS, """{"excludedPrefixes":[]}""", "\"0\"").andExpect(status().isForbidden)
        d.person("supplier.read").get(SETTINGS).andExpect(status().isForbidden)
    }

    private companion object {
        const val SETTINGS = "/api/v1/payment-settings"
    }
}
