package com.bbacore.association.aso

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.time.LocalDate
import java.util.UUID

/**
 * UC-ASO-083 (a member's statement at a date) and UC-ASO-084 (its self-contained HTML copy) (T-ASOC S6 stage 2; BR-ASO-030,
 * BR-ASO-034). Every person and member is invented ("Asociado demo N", `example.test`).
 */
internal class AssociationStatementApiTest : AssociationCollectionsApiBase() {
    private val read = AsoPermissions.MEMBER_READ

    private fun Org.statement(
        member: String,
        by: Person,
        query: String = "",
    ): ResultActions = by.client.get("$base/members/$member/statement$query")

    private fun Org.copy(
        member: String,
        by: Person,
        query: String = "",
    ): ResultActions = by.client.get("$base/members/$member/statement/copy$query")

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    /** A deposit or a withdrawal recorded through the endpoint by a holder of `association_saving.create`; the record's id. */
    private fun Org.saving(
        member: String,
        by: Person,
        kind: String,
        date: LocalDate,
        ordinary: Long = 0,
        extraordinary: Long = 0,
    ): String =
        by.client
            .post(
                "$base/members/$member/savings/movements",
                """{"kind":"$kind","channel":"CAJA","date":"$date","reference":"Mov $kind","ordinary":$ordinary,"extraordinary":$extraordinary}""",
                key(),
            ).created()
            .read("$.id")

    private fun money(cents: Any?): Long = (cents as Number).toLong()

    @Test
    fun `TC-ASO-083-01 today's statement`() {
        val org = Org()
        val member = org.member()
        val loan = org.live(daysAgo = 75, member = member)
        val saver = org.person(AsoPermissions.SAVING_CREATE)
        org.saving(member.id, saver, "DEPOSITO", today.minusDays(60), ordinary = 500_000)
        org.saving(member.id, saver, "DEPOSITO", today.minusDays(30), extraordinary = 100_000)
        org.saving(member.id, saver, "RETIRO", today.minusDays(3), ordinary = 100_000)
        org.record(loan, org.operator, loan.plan[0].payment, paidOn = today.minusDays(20))
        org.record(loan, org.operator, loan.plan[1].payment, paidOn = today.minusDays(5))
        val viewer = org.person(read)
        val answer = org.statement(member.id, viewer).ok()
        assertEquals(today.toString(), answer.read<String>("$.asOf"))
        assertEquals(member.name, answer.read<String>("$.member.name"))
        assertEquals(member.code, answer.read<String>("$.member.employerCode"))
        // The savings are UC-ASO-022's live records with the same balances.
        val items = answer.read<List<Map<String, Any>>>("$.savings.items")
        assertEquals(3, items.size)
        assertEquals(listOf("DEPOSITO", "DEPOSITO", "RETIRO"), items.map { it["kind"] })
        assertEquals(400_000L, answer.read<Number>("$.savings.balances.ordinary").toLong())
        assertEquals(100_000L, answer.read<Number>("$.savings.balances.extraordinary").toLong())
        assertEquals(500_000L, answer.read<Number>("$.savings.balances.own").toLong())
        val ledger =
            org
                .person(AsoPermissions.MEMBER_READ)
                .client
                .get("$base/members/${member.id}/savings")
                .ok()
        assertEquals(
            ledger.read<List<Map<String, Any>>>("$.items").map { (it["balance"] as Map<*, *>)["total"] },
            items.map { (it["balance"] as Map<*, *>)["total"] },
        )
        val byKind = answer.read<List<Map<String, Any>>>("$.savings.byKind")
        assertEquals(listOf("DEPOSITO", "RETIRO"), byKind.map { it["kind"] })
        assertEquals(2, byKind[0]["records"])
        // The loan: the standing the loan stores, its payments, the instalments to come.
        val loans = answer.read<List<Map<String, Any>>>("$.loans")
        assertEquals(1, loans.size)
        val row = org.loanRow(loan)
        val statement = loans.single()
        assertEquals(loan.number, statement["loanNumber"])
        assertEquals("VIGENTE", statement["status"])
        val standing = statement["standing"] as Map<*, *>
        assertEquals(row["balance"], money(standing["balance"]))
        assertEquals(row["interest_due"], money(standing["interestDue"]))
        assertEquals(row["arrears"], money(standing["arrears"]))
        assertEquals(2, standing["paymentsApplied"])
        assertEquals(2, standing["instalmentsTaken"])
        val payments = statement["payments"] as List<*>
        assertEquals(2, payments.size)
        assertEquals(loan.plan[0].payment, money((payments[0] as Map<*, *>)["amount"]))
        val next = statement["nextInstalments"] as List<*>
        assertEquals(loan.plan.size - 2, next.size)
        assertEquals(3, (next[0] as Map<*, *>)["number"])
        assertEquals("ORIGINAL", statement["planSource"])
        assertEquals(
            loan.disbursement.let {
                org.text("SELECT number FROM association_disbursement WHERE id = '$it'")
            },
            (statement["disbursement"] as Map<*, *>)["number"],
        )
        val totals = answer.read<Map<String, Any>>("$.totals")
        assertEquals(row["balance"], money(totals["loanBalance"]))
        assertEquals(500_000L, money(totals["savingsOwn"]))
        assertEquals(500_000L, money(totals["savingsTotal"]))
    }

    @Test
    fun `TC-ASO-083-02 as at a past date`() {
        val org = Org()
        val member = org.member()
        val loan = org.live(daysAgo = 75, member = member)
        val saver = org.person(AsoPermissions.SAVING_CREATE)
        org.saving(member.id, saver, "DEPOSITO", today.minusDays(60), ordinary = 500_000)
        org.saving(member.id, saver, "DEPOSITO", today.minusDays(3), ordinary = 70_000)
        org.record(loan, org.operator, loan.plan[0].payment, paidOn = today.minusDays(20))
        org.record(loan, org.operator, loan.plan[1].payment, paidOn = today.minusDays(5))
        val viewer = org.person(read)
        val afterFirst = org.statement(member.id, viewer, "?date=${today.minusDays(10)}").ok()
        assertEquals(today.minusDays(10).toString(), afterFirst.read<String>("$.asOf"))
        assertEquals(1, afterFirst.read<List<Any>>("$.savings.items").size)
        assertEquals(500_000L, afterFirst.read<Number>("$.savings.balances.own").toLong())
        val loanAt = afterFirst.read<List<Map<String, Any>>>("$.loans").single()
        val standing = loanAt["standing"] as Map<*, *>
        assertEquals(1, standing["paymentsApplied"])
        assertEquals(1, standing["instalmentsTaken"])
        // What the first payment stored: the plan's closing after the first instalment.
        assertEquals(loan.plan[0].closing, money(standing["balance"]))
        assertEquals(1, (loanAt["payments"] as List<*>).size)
        assertEquals(2, ((loanAt["nextInstalments"] as List<*>)[0] as Map<*, *>)["number"])
        // Before the first payment, the loan stands at its amount; before the disbursement there is none.
        val beforePayments = org.statement(member.id, viewer, "?date=${today.minusDays(30)}").ok()
        val atDisbursement = beforePayments.read<List<Map<String, Any>>>("$.loans").single()["standing"] as Map<*, *>
        assertEquals(loan.amount, money(atDisbursement["balance"]))
        assertEquals(0, atDisbursement["instalmentsTaken"])
        val none = org.statement(member.id, viewer, "?date=${today.minusDays(80)}").ok()
        assertEquals(emptyList<Any>(), none.read<List<Any>>("$.loans"))
        assertEquals(0L, none.read<Number>("$.savings.balances.total").toLong())
        assertEquals(emptyList<Any>(), none.read<List<Any>>("$.savings.items"))
    }

    @Test
    fun `TC-ASO-083-03 voided records, quotes and undisbursed loans are not there`() {
        val org = Org()
        val member = org.member()
        val loan = org.live(daysAgo = 75, member = member)
        val saver = org.person(AsoPermissions.SAVING_CREATE)
        val voider = org.person(AsoPermissions.SAVING_VOID)
        org.saving(member.id, saver, "DEPOSITO", today.minusDays(60), ordinary = 500_000)
        val wrong = org.saving(member.id, saver, "DEPOSITO", today.minusDays(30), ordinary = 90_000)
        voider.client.post("$base/savings/$wrong/void", """{"reason":"Error de captura"}""", mapOf("If-Match" to "\"1\"")).ok()
        org.record(loan, org.operator, loan.plan[0].payment, paidOn = today.minusDays(20))
        val wrongPayment = org.record(loan, org.operator, loan.plan[1].payment, paidOn = today.minusDays(5))
        org.voidPayment(wrongPayment, org.accountant).ok()
        val viewer = org.person(read)
        val answer = org.statement(member.id, viewer).ok()
        assertEquals(1, answer.read<List<Any>>("$.savings.items").size)
        assertEquals(500_000L, answer.read<Number>("$.savings.balances.own").toLong())
        val statement = answer.read<List<Map<String, Any>>>("$.loans").single()
        assertEquals(1, (statement["payments"] as List<*>).size)
        assertEquals(1, (statement["standing"] as Map<*, *>)["instalmentsTaken"])
        // An authorised loan not yet disbursed, and a quote, are not the member's loans yet.
        val authorised = org.authorisedLoan()
        assertEquals(emptyList<Any>(), org.statement(authorised.member.id, viewer).ok().read<List<Any>>("$.loans"))
        val quote = org.loanAt("EN_APROBACION")
        assertEquals(emptyList<Any>(), org.statement(quote.member.id, viewer).ok().read<List<Any>>("$.loans"))
    }

    @Test
    fun `TC-ASO-083-04 a plan revised by an extra payment`() {
        val org = Org()
        val member = org.member()
        val loan = org.live(daysAgo = 75, member = member)
        org.record(loan, org.operator, loan.plan[0].payment, paidOn = today.minusDays(20))
        org.record(loan, org.operator, loan.plan[1].payment, paidOn = today.minusDays(10))
        val extra = org.record(loan, org.operator, 300_000, kind = "ABONO_CAPITAL", paidOn = today.minusDays(2))
        val viewer = org.person(read)
        val before =
            org
                .statement(member.id, viewer, "?date=${today.minusDays(5)}")
                .ok()
                .read<List<Map<String, Any>>>("$.loans")
                .single()
        assertEquals("ORIGINAL", before["planSource"])
        assertEquals(loan.plan.size - 2, (before["nextInstalments"] as List<*>).size)
        val after =
            org
                .statement(member.id, viewer)
                .ok()
                .read<List<Map<String, Any>>>("$.loans")
                .single()
        assertEquals("REVISED", after["planSource"])
        val next = after["nextInstalments"] as List<*>
        assertTrue(next.size < loan.plan.size - 2, "fewer instalments to come")
        assertEquals(0L, money((next.last() as Map<*, *>)["closing"]))
        assertEquals(3, ((after["payments"] as List<*>).size))
        org.voidPayment(extra, org.accountant).ok()
        val back =
            org
                .statement(member.id, viewer)
                .ok()
                .read<List<Map<String, Any>>>("$.loans")
                .single()
        assertEquals("ORIGINAL", back["planSource"])
        assertEquals(loan.plan.size - 2, (back["nextInstalments"] as List<*>).size)
    }

    @Test
    fun `TC-ASO-083-05 arrears and a settled loan`() {
        val org = Org()
        val member = org.member()
        val owing = org.live(daysAgo = 75, member = member)
        org.record(owing, org.operator, 50_000, reason = "Pago parcial", paidOn = today.minusDays(20))
        val viewer = org.person(read)
        val statement =
            org
                .statement(member.id, viewer)
                .ok()
                .read<List<Map<String, Any>>>("$.loans")
                .single()
        val standing = statement["standing"] as Map<*, *>
        val owed = statement["owed"] as List<Map<String, Any>>
        assertEquals(listOf(1), owed.map { it["instalment"] })
        assertEquals(owed.sumOf { money(it["interest"]) + money(it["capital"]) }, money(standing["arrears"]))
        assertEquals(org.loanRow(owing)["arrears"], money(standing["arrears"]))
        assertEquals(money(standing["arrears"]), money(org.statement(member.id, viewer).ok().read<Number>("$.totals.arrears")))
        // A loan paid off: PAGADO now, VIGENTE at a date before its last payment.
        val paidMember = org.member()
        val paid = org.live(daysAgo = 75, term = 1, member = paidMember)
        org.record(paid, org.operator, paid.plan[0].payment, paidOn = today.minusDays(5))
        assertEquals("PAGADO", org.loanRow(paid)["status"])
        val settled =
            org
                .statement(paidMember.id, viewer)
                .ok()
                .read<List<Map<String, Any>>>("$.loans")
                .single()
        assertEquals("PAGADO", settled["status"])
        assertEquals(0L, money((settled["standing"] as Map<*, *>)["balance"]))
        val earlier =
            org
                .statement(
                    paidMember.id,
                    viewer,
                    "?date=${today.minusDays(10)}",
                ).ok()
                .read<List<Map<String, Any>>>("$.loans")
                .single()
        assertEquals("VIGENTE", earlier["status"])
        assertEquals(paid.amount, money((earlier["standing"] as Map<*, *>)["balance"]))
    }

    @Test
    fun `TC-ASO-083-06 the member block holds no bank data`() {
        val org = Org()
        val member = org.member()
        org.exec(
            "UPDATE association_member SET phone = '5555-0101', work_email = 'asociado1@example.test', address = 'Calle de prueba 1', " +
                "bank_code = 'BI', bank_name = 'Banco de prueba', bank_account_type = 'MONETARIA', bank_account_number = '9988776655' " +
                "WHERE id = '${member.id}'",
        )
        org.live(daysAgo = 75, member = member)
        val body = org.statement(member.id, org.person(read)).ok().body()
        for (secret in listOf("5555-0101", "asociado1@example.test", "Calle de prueba", "9988776655", "bank", "Banco de prueba")) {
            assertFalse(body.contains(secret), secret)
        }
        val keys =
            org
                .statement(member.id, org.person(read))
                .ok()
                .read<Map<String, Any>>("$.member")
                .keys
        assertEquals(setOf("id", "number", "employerCode", "name", "position", "area", "status", "affiliatedOn", "leftOn"), keys)
    }

    @Test
    fun `TC-ASO-083-07 bad parameters`() {
        val org = Org()
        val member = org.member()
        val viewer = org.person(read)
        for (
        query in
        listOf(
            "?date=2026-13-40",
            "?date=${today.plusDays(1)}",
            "?date=1999-12-31",
            "?date=a&date=b",
            "?format=pdf",
            "?foo=1",
        )
        ) {
            org.statement(member.id, viewer, query).code(400, "QUERY_PARAM_INVALID")
        }
        org.statement(member.id, viewer, "?format=pdf").andExpect(jsonPath("$.params.param").value("format"))
        org.statement(member.id, viewer, "?date=$today").ok()
        org.statement(member.id, viewer, "?date=2000-01-01").ok()
    }

    @Test
    fun `TC-ASO-083-08 permission, gate and tenant`() {
        val org = Org()
        val member = org.member()
        forbidden(org.statement(member.id, org.person(AsoPermissions.LOAN_READ)), read)
        val other = Org()
        org.statement(other.member().id, org.person(read)).code(404, "RESOURCE_NOT_FOUND")
        org.statement(UUID.randomUUID().toString(), org.person(read)).code(404, "RESOURCE_NOT_FOUND")
        org.statement("no-uuid", org.person(read)).code(404, "RESOURCE_NOT_FOUND")
        val plain = Org(enabled = false)
        plain.statement(UUID.randomUUID().toString(), plain.person(read)).code(409, "ASO_NOT_ENABLED")
        client().get("$base/members/${member.id}/statement").code(401, "AUTH_UNAUTHENTICATED")
    }

    @Test
    fun `TC-ASO-084-01 the copy`() {
        val org = Org()
        val member = org.member()
        val loan = org.live(daysAgo = 75, member = member)
        val saver = org.person(AsoPermissions.SAVING_CREATE)
        org.saving(member.id, saver, "DEPOSITO", today.minusDays(60), ordinary = 123_456)
        val payment = org.record(loan, org.operator, loan.plan[0].payment, paidOn = today.minusDays(5))
        assertNotNull(payment)
        val viewer = org.person(read)
        val before = org.count("SELECT count(*) FROM association_log WHERE event = 'association_statement.copy'")
        val answer = org.copy(member.id, viewer).ok()
        val response = answer.andReturn().response
        assertTrue(response.contentType!!.startsWith("text/html"))
        assertTrue(response.getHeader("Content-Disposition")!!.contains("attachment"))
        assertTrue(response.getHeader("Content-Disposition")!!.contains("estado-de-cuenta-ASO-"))
        val html = response.contentAsString
        assertTrue(html.contains(member.name))
        assertTrue(html.contains(loan.number))
        assertTrue(html.contains("Q1,234.56"), "the deposit as Q1,234.56")
        assertTrue(html.contains("REC-"), "a payment's reference")
        assertTrue(html.contains("Saldos al"))
        assertTrue(html.contains("<title>Estado de cuenta individual</title>"), "V338's title")
        assertTrue(html.contains("Ahorros y aporte patronal") && html.contains("Aplicación de pagos"), "V338's section titles")
        assertEquals(before + 1, org.count("SELECT count(*) FROM association_log WHERE event = 'association_statement.copy'"))
        val row =
            org
                .query(
                    "SELECT actor, subject_id::text AS subject, flag FROM association_log WHERE event = 'association_statement.copy'",
                ).single()
        assertEquals(viewer.id, row["actor"].toString())
        assertEquals(member.id, row["subject"])
        assertEquals(1, auditEvents(org.tenant, "association_statement.copy").size)
    }

    @Test
    fun `TC-ASO-084-02 self-contained and safe`() {
        val org = Org()
        val member = org.member()
        val loan = org.live(daysAgo = 75, member = member)
        org
            .pay(
                loan,
                org.operator,
                org.paymentBody(amount = loan.plan[0].payment, paidOn = today.minusDays(5), reference = "REC <b>1</b> & \\\"x\\\""),
            ).created()
        org.exec("UPDATE association_member SET name = 'Asociado <script>alert(1)</script> \"demo\"' WHERE id = '${member.id}'")
        org.exec(
            "UPDATE association_member SET phone = '5555-0102', work_email = 'asociado2@example.test', bank_code = 'BI', " +
                "bank_name = 'Banco de prueba', bank_account_type = 'MONETARIA', bank_account_number = '1122334455' WHERE id = '${member.id}'",
        )
        val html = org.copy(member.id, org.person(read)).ok().body()
        assertFalse(html.contains("<script"), "no script")
        assertFalse(html.contains("src="), "no external resource")
        assertFalse(html.contains("http:") || html.contains("https:"), "no link")
        assertTrue(html.contains("&lt;script&gt;"), "the name is escaped")
        assertTrue(html.contains("&quot;demo&quot;"))
        assertTrue(html.contains("REC &lt;b&gt;1&lt;/b&gt; &amp; &quot;x&quot;"), "the reference is escaped")
        assertTrue(html.contains("Content-Security-Policy"))
        for (secret in listOf("5555-0102", "asociado2@example.test", "1122334455", "Banco de prueba")) {
            assertFalse(html.contains(secret), secret)
        }
    }

    @Test
    fun `TC-ASO-084-03 the copy as at a date`() {
        val org = Org()
        val member = org.member()
        val loan = org.live(daysAgo = 75, member = member)
        org.record(loan, org.operator, loan.plan[0].payment, paidOn = today.minusDays(20))
        org.record(loan, org.operator, loan.plan[1].payment, paidOn = today.minusDays(5))
        val viewer = org.person(read)
        val html = org.copy(member.id, viewer, "?date=${today.minusDays(10)}").ok().body()
        val full = org.copy(member.id, viewer).ok().body()
        assertEquals(
            1,
            Regex("CB-[0-9]{4}-[0-9]{6}")
                .findAll(html)
                .map { it.value }
                .toSet()
                .size,
        )
        assertEquals(
            2,
            Regex("CB-[0-9]{4}-[0-9]{6}")
                .findAll(full)
                .map { it.value }
                .toSet()
                .size,
        )
        assertTrue(
            html.contains(
                String.format("%02d/%02d/%04d", today.minusDays(10).dayOfMonth, today.minusDays(10).monthValue, today.minusDays(10).year),
            ),
        )
    }

    @Test
    fun `TC-ASO-084-04 refusals write nothing`() {
        val org = Org()
        val member = org.member()
        val viewer = org.person(read)
        org.copy(member.id, viewer, "?date=1999-01-01").code(400, "QUERY_PARAM_INVALID")
        org.copy(member.id, viewer, "?format=pdf").code(400, "QUERY_PARAM_INVALID")
        org.copy(Org().member().id, viewer).code(404, "RESOURCE_NOT_FOUND")
        forbidden(org.copy(member.id, org.person(AsoPermissions.LOAN_READ)), read)
        val plain = Org(enabled = false)
        plain.copy(UUID.randomUUID().toString(), plain.person(read)).code(409, "ASO_NOT_ENABLED")
        assertEquals(0L, org.count("SELECT count(*) FROM association_log WHERE event = 'association_statement.copy'"))
        assertEquals(0, auditEvents(org.tenant, "association_statement.copy").size)
    }
}
