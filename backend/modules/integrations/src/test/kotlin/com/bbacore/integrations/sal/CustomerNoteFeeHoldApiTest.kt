package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * BR-SAL-037: a returned cheque's fee note holds its return and its bank movement. While it is live neither is voided (service and
 * database: TC-SAL-012-14, TC-TRE-008-09), and its approval reads both again (TC-SAL-030-16).
 */
class CustomerNoteFeeHoldApiTest : SaleTestBase() {
    private class Fee(
        val receipt: String,
        val movement: String,
        val note: String,
    )

    private fun notes(c: SalesCompany): NoteDesk = NoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun returns(c: SalesCompany): Returns = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }

    /** A returned cheque, the bank's debit note for its fee, and the fee note requested (pending). */
    private fun fee(
        c: SalesCompany,
        n: NoteDesk,
        r: Returns,
        amount: Long = 12_500,
    ): Fee {
        val receipt = r.cheque(listOf(r.sale(100_000) to 100_000L))
        r.returned(receipt)
        val returnId = r.returnsOf(receipt).single()["id"].toString()
        val movement =
            r.treasurer
                .post(
                    "/api/v1/bank-movements",
                    """{"kind":"NOTA_DEBITO_BANCARIA","bankAccountId":"${c.bank}","date":"${c.today()}","amount":$amount,""" +
                        """"bankReference":"ND-${(100_000..999_999).random()}","concept":"Comisión por cheque devuelto",""" +
                        """"counterpartAccountId":"${n.counter}"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val body =
            """{"receiptReturnId":"$returnId","bankMovementId":"$movement","noteDate":"${c.today()}",""" +
                """"branchId":"${c.b1}","reason":"Comisión del banco"}"""
        return Fee(receipt, movement, n.requested(body))
    }

    private fun voidMovement(
        c: SalesCompany,
        movement: String,
    ) = signedIn(c.tenant, "bank_movement.void", "bank.read").post(
        "/api/v1/bank-movements/$movement/void",
        """{"reason":"El banco lo reversó"}""",
        ifMatch(c.query("SELECT version FROM bank_movement WHERE id = ?::uuid", movement).single()["version"].long()),
    )

    private fun SalesCompany.refused(
        expect: String,
        vararg sql: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    @Test
    fun `TC-SAL-012-14 a fee note names the return, so its void is refused`() {
        val c = company()
        val n = notes(c)
        val r = returns(c)
        val fee = fee(c, n, r)
        val number = c.query("SELECT number FROM customer_note WHERE id = ?::uuid", fee.note).single()["number"]
        // Pending: the service refuses with the note's number and status.
        r.voidReturn(fee.receipt).expectError(409, "SAL_CUSTOMER_NOTE_FEE_HELD").also {
            assertEquals(number, it.read<String>("$.params.note"), it.body())
            assertEquals("PENDIENTE", it.read<String>("$.params.status"))
        }
        // The database refuses it too, as whoever writes the return (owner role, the trigger's own text).
        c.refused(
            "a live customer note (the returned cheque's fee) names it",
            "UPDATE receipt_return SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE receipt_id = '${fee.receipt}'",
        )
        // Posted: still refused. Once the note is voided, the return voids.
        n.approved(fee.note)
        r.voidReturn(fee.receipt).expectError(409, "SAL_CUSTOMER_NOTE_FEE_HELD").also {
            assertEquals("CONTABILIZADA", it.read<String>("$.params.status"), it.body())
        }
        assertEquals("DEVUELTO", r.status(fee.receipt))
        n.void(fee.note).andExpect(status().isOk)
        r.voidReturn(fee.receipt).andExpect(status().isOk)
        assertEquals("CONTABILIZADO", r.status(fee.receipt))
    }

    @Test
    fun `TC-TRE-008-09 a fee note names the movement, so its void is refused`() {
        val c = company()
        val n = notes(c)
        val r = returns(c)
        val fee = fee(c, n, r)
        val number = c.query("SELECT number FROM customer_note WHERE id = ?::uuid", fee.note).single()["number"]
        voidMovement(c, fee.movement).expectError(409, "SAL_CUSTOMER_NOTE_FEE_HELD").also {
            assertEquals(number, it.read<String>("$.params.note"), it.body())
            assertEquals("PENDIENTE", it.read<String>("$.params.status"))
        }
        c.refused(
            "a live customer note (the returned cheque's fee) names it",
            "UPDATE bank_movement SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '${fee.movement}'",
        )
        n.approved(fee.note)
        voidMovement(c, fee.movement).expectError(409, "SAL_CUSTOMER_NOTE_FEE_HELD").also {
            assertEquals("CONTABILIZADA", it.read<String>("$.params.status"), it.body())
        }
        assertEquals("REGISTRADO", c.query("SELECT status FROM bank_movement WHERE id = ?::uuid", fee.movement).single()["status"])
        // A withdrawn or voided note no longer holds it.
        n.void(fee.note).andExpect(status().isOk)
        voidMovement(c, fee.movement).andExpect(status().isOk)
    }

    @Test
    fun `TC-SAL-030-16 the approval reads the fee's return and movement again`() {
        val c = company()
        val n = notes(c)
        val r = returns(c)

        // The two guards above refuse the voids, so the stale state is written as the owner role with the triggers off.
        fun stale(
            table: String,
            sql: String,
        ) = c.owner(
            "DO ${'$'}${'$'} BEGIN ALTER TABLE $table DISABLE TRIGGER USER; $sql; ALTER TABLE $table ENABLE TRIGGER USER; END ${'$'}${'$'}",
        )

        val user = UUID.randomUUID()
        val voidedMovement = fee(c, n, r)
        stale(
            "bank_movement",
            "UPDATE bank_movement SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '$user', " +
                "version = version + 1 WHERE id = '${voidedMovement.movement}'",
        )
        n.approve(voidedMovement.note).expectError(422, "SAL_FEE_MOVEMENT_INVALID").also {
            assertEquals("VOIDED", it.read<String>("$.params.reason"), it.body())
        }
        val voidedReturn = fee(c, n, r)
        stale(
            "receipt_return",
            "UPDATE receipt_return SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$user', " +
                "version = version + 1 WHERE receipt_id = '${voidedReturn.receipt}'",
        )
        n.approve(voidedReturn.note).expectError(422, "SAL_FEE_MOVEMENT_INVALID").also {
            assertEquals("RETURN_VOIDED", it.read<String>("$.params.reason"), it.body())
        }
        val changed = fee(c, n, r)
        stale("bank_movement", "UPDATE bank_movement SET amount = amount + 1, version = version + 1 WHERE id = '${changed.movement}'")
        n.approve(changed.note).expectError(422, "SAL_FEE_MOVEMENT_INVALID").also {
            assertEquals("CHANGED", it.read<String>("$.params.reason"), it.body())
        }
        listOf(voidedMovement, voidedReturn, changed).forEach {
            assertEquals("PENDIENTE", n.status(it.note))
            assertEquals(null, n.entry(it.note))
        }
        // The control: an untouched fee approves.
        val fine = fee(c, n, r)
        n.approve(fine.note).andExpect(status().isOk)
        assertEquals("CONTABILIZADA", n.status(fine.note))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }
}
