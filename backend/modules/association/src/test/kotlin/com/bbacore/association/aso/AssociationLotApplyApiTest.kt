package com.bbacore.association.aso

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * UC-ASO-066 (apply a lot's last clean return: one payment per loan) (T-ASOC S5 stage B; BR-ASO-026). The lock order is the lot, the loans
 * in id order, the numbering, the payments (`MODULE_API.md`); the concurrent and the timing tests below hold it.
 */
internal class AssociationLotApplyApiTest : AssociationLotApiBase() {
    private val create = AsoPermissions.LOT_CREATE

    private fun Org.loans(
        count: Int,
        daysAgo: Long = 40,
    ) = List(count) { live(daysAgo = daysAgo) }

    @Test
    fun `TC-ASO-066-01 a lot applied`() {
        val org = Org()
        val loans = org.loans(3)
        val short = loans[1]
        val zero = loans[2]
        val id = org.sent(monthOf(loans[0]))
        val what =
            mapOf(
                short.number to Deducted(short.plan[0].payment - 20_000, "Descuento parcial en planilla"),
                zero.number to Deducted(0, "Sin descuento en la planilla"),
            )
        val (returnId, total) = org.returned(id, what, reference = "POL-100")
        val before = loans.map { org.loanRow(it) }
        val answer = org.apply(id, total).ok()
        assertEquals("APLICADO", answer.read<String>("$.status"))
        assertEquals(returnId, answer.read<String>("$.appliedReturnId"))
        assertEquals(org.lotOp.id, answer.read<String>("$.appliedBy"))
        val payments = org.query("SELECT * FROM association_loan_payment WHERE lot_id = ?::uuid ORDER BY number", id)
        assertEquals(3, payments.size)
        assertTrue(payments.all { it["kind"] == "LOTE" && it["reference"] == "POL-100" && it["paid_on"].toString() == today.toString() })
        assertTrue(payments.all { (it["number"] as String).startsWith("CB-") })
        assertEquals(total, payments.sumOf { it["amount"] as Long })
        assertEquals(total, payments.sumOf { (it["interest"] as Long) + (it["capital"] as Long) })
        assertTrue(payments.all { it["entry_id"] == null })
        val numbers = payments.map { (it["number"] as String).substringAfterLast('-').toLong() }.sorted()
        assertEquals(numbers, (numbers.first()..numbers.last()).toList())
        loans.forEachIndexed { index, loan ->
            val after = org.loanRow(loan)
            assertEquals((before[index]["payments_applied"] as Number).toLong() + 1, (after["payments_applied"] as Number).toLong())
            assertEquals((before[index]["instalments_taken"] as Number).toLong() + 1, (after["instalments_taken"] as Number).toLong())
        }
        val zeroPayment = payments.single { it["loan_id"].toString() == zero.id }
        assertEquals(0L, zeroPayment["amount"])
        assertEquals("Sin descuento en la planilla", zeroPayment["reason"])
        assertEquals(1, auditEvents(org.tenant, "association_lot.apply").size)
        assertEquals(1, org.logs("association_lot.apply").size)
        assertEquals(3, org.logs("association_payment.create").size)
    }

    @Test
    fun `TC-ASO-066-01 the lot's numbers are consecutive and the next payment goes on`() {
        val org = Org()
        val loans = org.loans(5)
        val id = org.sent(monthOf(loans[0]))
        val (_, total) = org.returned(id)
        val before = org.count("SELECT coalesce(max(substring(number FROM 9)::bigint), 0) FROM association_loan_payment")
        org.apply(id, total).ok()
        val numbers =
            org
                .query("SELECT substring(number FROM 9)::bigint AS n FROM association_loan_payment WHERE lot_id = ?::uuid ORDER BY 1", id)
                .map { it["n"] as Long }
        assertEquals((before + 1..before + 5).toList(), numbers)
        val next = org.pay(loans[0], org.operator, org.paymentBody("ABONO_CAPITAL", 1_000)).created().read<String>("$.number")
        assertEquals("CB-$NUM_YEAR-" + (before + 6).toString().padStart(6, '0'), next)
    }

    @Test
    fun `TC-ASO-066-06 two lots with the same file applied together apply one`() {
        repeat(3) {
            val org = Org()
            val one = org.sent(monthOf(org.live(daysAgo = 40)))
            val two = org.sent(monthOf(org.live(daysAgo = 75)))
            val (_, oneTotal) = org.returned(one)
            val (_, twoTotal) = org.returned(two)
            // The same bytes under both returns: the second lot's copy is the first's and its return records the first's hash.
            val oneKey =
                org.text(
                    "SELECT f.object_key FROM stored_file f JOIN association_lot_return r ON r.file_id = f.id WHERE r.lot_id = '$one'",
                )
            val twoKey =
                org.text(
                    "SELECT f.object_key FROM stored_file f JOIN association_lot_return r ON r.file_id = f.id WHERE r.lot_id = '$two'",
                )
            overwrite(twoKey, objectBytes(oneKey))
            val hash = org.text("SELECT sha256 FROM association_lot_return WHERE lot_id = '$one'")
            org.execEach(
                "ALTER TABLE association_lot_return DISABLE TRIGGER association_lot_return_guard_tg",
                "UPDATE association_lot_return SET sha256 = '$hash' WHERE lot_id = '$two'",
                "ALTER TABLE association_lot_return ENABLE TRIGGER association_lot_return_guard_tg",
            )
            val first = CompletableFuture.supplyAsync { org.apply(one, oneTotal).andReturn().response }
            val second = CompletableFuture.supplyAsync { org.apply(two, twoTotal).andReturn().response }
            val answers = listOf(first.get(), second.get())
            assertEquals(listOf(200, 409), answers.map { it.status }.sorted(), answers.map { it.contentAsString }.toString())
            assertTrue(answers.single { it.status == 409 }.contentAsString.contains("ASO_LOT_FILE_ALREADY_APPLIED"))
            assertEquals(1L, org.count("SELECT count(*) FROM association_lot WHERE status = 'APLICADO'"))
            assertEquals(1L, org.count("SELECT count(DISTINCT lot_id) FROM association_loan_payment WHERE kind = 'LOTE'"))
        }
    }

    @Test
    fun `TC-ASO-066-02 interest first, oldest first`() {
        val org = Org()
        // The first instalment is paid short (its interest, then part of its capital); the second falls due this month.
        val loan = org.live(daysAgo = 75)
        org.record(loan, org.operator, 50_000, reason = "Pago parcial")
        val month =
            loan.plan[1]
                .dueOn
                .toString()
                .take(7)
        val owed = org.loanRow(loan)
        val id = org.sent(month)
        val interest = loan.plan[1].interest
        val (_, total) = org.returned(id, mapOf(loan.number to Deducted(1_000, "Descuento parcial en planilla")))
        org.apply(id, total).ok()
        val after = org.loanRow(loan)
        assertEquals(owed["balance"], after["balance"], "no capital was paid")
        assertEquals(interest - 1_000, after["interest_due"])
        assertEquals((owed["arrears"] as Long) + loan.plan[1].payment - 1_000, after["arrears"])
        assertEquals(2L, (after["instalments_taken"] as Number).toLong())
        val payment =
            org
                .query(
                    "SELECT interest, capital, taken_interest, taken_capital FROM association_loan_payment WHERE lot_id = ?::uuid",
                    id,
                ).single()
        assertEquals(1_000L, payment["interest"])
        assertEquals(0L, payment["capital"])
        assertEquals(interest, payment["taken_interest"])
    }

    @Test
    fun `TC-ASO-066-03 a loan settled`() {
        val org = Org()
        val loan = org.live(daysAgo = 75, term = 2)
        org.record(loan, org.operator, loan.plan[0].payment)
        val id =
            org.sent(
                loan.plan[1]
                    .dueOn
                    .toString()
                    .take(7),
            )
        val (_, total) = org.returned(id)
        assertEquals(loan.plan[1].payment, total)
        org.apply(id, total).ok()
        val after = org.loanRow(loan)
        assertEquals("PAGADO", after["status"])
        assertEquals(0L, after["balance"])
        assertEquals(0L, after["interest_due"])
        val payment =
            org
                .query(
                    "SELECT balance_after, interest_due_after, arrears_after FROM association_loan_payment WHERE lot_id = ?::uuid",
                    id,
                ).single()
        assertEquals(listOf(0L, 0L, 0L), payment.values.toList())
    }

    @Test
    fun `TC-ASO-066-04 only a clean last return`() {
        val org = Org()
        val loan = org.live()
        val month = monthOf(loan)
        val none = org.sent(month)
        org
            .apply(none, 1)
            .code(409, "ASO_LOT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.action").value("APPLY"))
            .andExpect(jsonPath("$.params.reason").value("NO_CLEAN_RETURN"))
        // A clean return, then an unclean one: only the last counts.
        val (_, total) = org.returned(none)
        val broken = org.sendFile(none, org.returnBytes(none) { it.set("B6", "OTRO") })
        org.confirm(none, org.confirmBody(broken, 1)).code(422, "ASO_LOT_RETURN_INVALID")
        org.apply(none, total).code(409, "ASO_LOT_STATUS_INVALID").andExpect(jsonPath("$.params.reason").value("NO_CLEAN_RETURN"))
        val other = Org()
        val issued = other.issued(monthOf(other.live()))
        other.apply(issued, 1).code(409, "ASO_LOT_NOT_SENT")
        assertEquals(0L, org.count("SELECT count(*) FROM association_loan_payment WHERE kind = 'LOTE'"))
        assertEquals("ENVIADO", org.lotStatus(none))
    }

    @Test
    fun `TC-ASO-066-14 a month closed since the return refuses the apply`() {
        val org = Org()
        val loan = org.live()
        val id = org.sent(monthOf(loan))
        val (_, total) = org.returned(id)
        org.closeMonth(today)
        org
            .apply(id, total)
            .code(409, "JRN_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.month").value(today.monthValue))
        assertEquals("ENVIADO", org.lotStatus(id))
        assertEquals(0L, org.count("SELECT count(*) FROM association_loan_payment WHERE kind = 'LOTE'"))
    }

    @Test
    fun `TC-ASO-066-05 the total is retyped`() {
        val org = Org()
        val loans = org.loans(2)
        val id = org.sent(monthOf(loans[0]))
        val (_, total) = org.returned(id)
        org
            .apply(id, total + 1)
            .code(422, "ASO_LOT_TOTAL_MISMATCH")
            .andExpect(jsonPath("$.params.expected").value(total))
            .andExpect(jsonPath("$.params.actual").value(total + 1))
        assertEquals(0L, org.count("SELECT count(*) FROM association_loan_payment WHERE kind = 'LOTE'"))
        assertEquals("ENVIADO", org.lotStatus(id))
        org.apply(id, total).ok()
        assertEquals(2L, org.count("SELECT count(*) FROM association_loan_payment WHERE kind = 'LOTE'"))
    }

    @Test
    fun `TC-ASO-066-06 a file is applied once`() {
        val org = Org()
        val first = org.live(daysAgo = 40)
        val second = org.live(daysAgo = 75)
        val one = org.sent(monthOf(first))
        val (_, oneTotal) = org.returned(one)
        org.apply(one, oneTotal).ok()
        val two = org.sent(monthOf(second))
        val (twoReturn, twoTotal) = org.returned(two)
        val hash = org.text("SELECT sha256 FROM association_lot_return WHERE id = '$twoReturn'")
        org.execEach(
            "ALTER TABLE association_lot DISABLE TRIGGER association_lot_guard_tg",
            "UPDATE association_lot SET applied_sha256 = '$hash' WHERE id = '$one'",
            "ALTER TABLE association_lot ENABLE TRIGGER association_lot_guard_tg",
        )
        org
            .apply(two, twoTotal)
            .code(409, "ASO_LOT_FILE_ALREADY_APPLIED")
            .andExpect(jsonPath("$.params.lot").value(org.text("SELECT number FROM association_lot WHERE id = '$one'")))
        assertEquals(0L, org.count("SELECT count(*) FROM association_loan_payment WHERE lot_id = '$two'"))
        assertEquals("ENVIADO", org.lotStatus(two))
    }

    @Test
    fun `TC-ASO-066-07 a cancellation waits, a stale version, a replay`() {
        val org = Org()
        val loans = org.loans(2)
        val id = org.sent(monthOf(loans[0]))
        val (_, total) = org.returned(id)
        org.requestCancel(id).ok()
        org.apply(id, total).code(409, "ASO_LOT_STATUS_INVALID").andExpect(jsonPath("$.params.reason").value("CANCEL_PENDING"))
        org.rejectCancel(id).ok()
        org.apply(id, total, version = 1).code(412, "VERSION_CONFLICT")
        val key = UUID.randomUUID().toString()
        val first = org.apply(id, total, key = key).ok()
        val replay = org.apply(id, total, version = 1, key = key).ok()
        assertEquals(first.read<String>("$.appliedReturnId"), replay.read<String>("$.appliedReturnId"))
        assertEquals(2L, org.count("SELECT count(*) FROM association_loan_payment WHERE kind = 'LOTE'"))
        org.apply(id, total + 1, key = key).code(422, "IDEMPOTENCY_KEY_REUSED")
        org.apply(id, total).code(409, "ASO_LOT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("APLICADO"))
        assertEquals(2L, org.count("SELECT count(*) FROM association_loan_payment WHERE kind = 'LOTE'"))
    }

    @Test
    fun `TC-ASO-066-08 the copy changed`() {
        val org = Org()
        val loan = org.live()
        val id = org.sent(monthOf(loan))
        val (_, total) = org.returned(id)
        val key = org.text("SELECT object_key FROM stored_file WHERE part = 'retorno-copia'")
        overwrite(key, "contenido cambiado".toByteArray())
        org
            .apply(id, total)
            .code(422, "ASO_LOT_RETURN_INVALID")
            .andExpect(jsonPath("$.params.cells[0].code").value("FILE_CHANGED"))
            .andExpect(jsonPath("$.params.cells[0].cell").doesNotExist())
        assertEquals(0L, org.count("SELECT count(*) FROM association_loan_payment WHERE kind = 'LOTE'"))
        assertEquals("ENVIADO", org.lotStatus(id))
    }

    @Test
    fun `TC-ASO-066-09 permission, gate and tenant`() {
        val org = Org()
        val loan = org.live()
        val id = org.sent(monthOf(loan))
        val (_, total) = org.returned(id)
        forbidden(org.apply(id, total, by = org.lotReader), create)
        Org(enabled = false).let { it.apply(id, total, version = 1).code(409, "ASO_NOT_ENABLED") }
        Org().let { it.apply(id, total, version = 1).code(404, "RESOURCE_NOT_FOUND") }
        org.lotOp.client
            .post("$lots/$id/apply", """{"confirmTotal":$total}""", etag(org.lotVersion(id)))
            .expect(400)
        assertEquals("ENVIADO", org.lotStatus(id))
    }

    /** The apply holds its lock order against a manual payment on a loan of the lot: no deadlock, no lost update, no payment in the lot. */
    @Test
    fun `TC-ASO-066-07 an apply and a manual payment together`() {
        repeat(3) {
            val org = Org()
            val loans = org.loans(3)
            val id = org.sent(monthOf(loans[0]))
            val (_, total) = org.returned(id)
            val applying =
                CompletableFuture.supplyAsync {
                    org
                        .apply(id, total)
                        .andReturn()
                        .response.status
                }
            val paying =
                CompletableFuture.supplyAsync {
                    List(15) { index ->
                        val answer =
                            org
                                .pay(loans[0], org.operator, org.paymentBody("ABONO_CAPITAL", 1_000, reference = "REC-C$index"))
                                .andReturn()
                                .response
                        answer.status to answer.contentAsString
                    }
                }
            assertEquals(200, applying.get())
            val answers = paying.get()
            for ((status, body) in answers) {
                assertTrue(status == 201 || (status == 409 && body.contains("ASO_LOAN_IN_OPEN_LOT")), "$status $body")
            }
            assertEquals("APLICADO", org.lotStatus(id))
            // No lost update: each loan's balance is its amount less the capital of its live payments.
            for (loan in loans) {
                val row = org.loanRow(loan)
                val paid =
                    org
                        .query(
                            "SELECT coalesce(sum(capital), 0)::bigint AS c FROM association_loan_payment WHERE loan_id = ?::uuid AND status = 'REGISTRADO'",
                            loan.id,
                        ).single()["c"] as Long
                assertEquals(loan.amount - paid, row["balance"])
            }
            val lot = org.count("SELECT count(*) FROM association_loan_payment WHERE lot_id = '$id'")
            assertEquals(3L, lot)
        }
    }

    @Test
    fun `TC-ASO-066-11 a lot of four hundred loans`() {
        val org = Org()
        val loans = org.loans(LOANS)
        val id = org.sent(monthOf(loans[0]))
        val (_, total) = org.returned(id)
        val started = System.nanoTime()
        val answer = org.apply(id, total).ok()
        val millis = (System.nanoTime() - started) / 1_000_000
        println("TC-ASO-066-11: applying a lot of $LOANS loans took $millis ms")
        assertEquals("APLICADO", answer.read<String>("$.status"))
        assertEquals(LOANS.toLong(), org.count("SELECT count(*) FROM association_loan_payment WHERE lot_id = '$id'"))
        assertTrue(millis < LIMIT_MILLIS, "applied in $millis ms")
        assertNotNull(answer.read<String>("$.appliedAt"))
        assertFalse(org.count("SELECT count(*) FROM association_loan WHERE status = 'VIGENTE' AND instalments_taken <> 1") > 0)
    }

    private companion object {
        const val LOANS = 400
        const val LIMIT_MILLIS = 2_000
    }

    @Test
    fun `TC-ASO-054-16 a lot applied stops the void of the disbursement`() {
        val org = Org()
        val loans = org.loans(2)
        val id = org.sent(monthOf(loans[0]))
        val (_, total) = org.returned(id)
        org.apply(id, total).ok()
        org.voidDisbursement(loans[1]).code(409, "ASO_DISBURSEMENT_HAS_PAYMENTS")
        org.assertVoidRefused(loans[1])
    }
}
