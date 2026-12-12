package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * TC-PAY-054-20: the database keeps a supplier's regularisation note, its entry and its offsets together for every writer: each break
 * below is written as the owner role and refused (migration `pay_supplier_regularisation`).
 */
class SupplierRegularisationDatabaseApiTest : AbstractApiTest() {
    private fun PayCompany.refused(
        vararg sql: String,
        expect: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    @Test
    fun `TC-PAY-054-20 the database keeps the note, its round, its entry and what holds it`() {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        val d = PaymentDesk(PayCompany(clock, signer), signer)
        val c = d.c
        c.role("SUPPLIER_DEBIT_BALANCES", "112040110")
        val requester = signer(c.tenant, arrayOf(INV_READ, SupplierRegularisationApiTest.REQUEST))
        val approver = signer(c.tenant, arrayOf(INV_READ, SupplierRegularisationApiTest.APPROVE, SupplierRegularisationApiTest.VOID))
        val notes = SupplierRegularisationApiTest.NOTES

        fun requested(
            kind: String,
            amount: Long,
        ): String =
            requester
                .post(
                    notes,
                    """{"supplierId":"${c.supplier}","kind":"$kind","noteDate":"${c.today()}","branchId":"${c.b1}",""" +
                        """"accountId":"${c.account(Codes.EXPENSE)}","amount":$amount,"reason":"Regularización del saldo"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")

        val pending = requested("ABONO", 5_000)
        val posted = requested("ABONO", 4_000)
        val version = c.query("SELECT version FROM supplier_regularisation WHERE id = ?::uuid", posted).single()["version"] as Number
        approver
            .post(
                "$notes/$posted/approve",
                null,
                com.bbacore.purchasing.pur
                    .ifMatch(version.toLong()),
            ).andExpect(status().isOk)
        val trace = "updated_at = now(), updated_by = created_by, version = version + 1"

        // The row: nothing changes but the status and what the posting writes, no delete, the version goes up by one.
        c.refused("UPDATE supplier_regularisation SET reason = 'otro' WHERE id = '$pending'", expect = "only the status, its entry")
        c.refused(
            "UPDATE supplier_regularisation SET amount = amount + 1, $trace WHERE id = '$pending'",
            expect = "only the status, its entry",
        )
        c.refused(
            "UPDATE supplier_regularisation SET supplier_id = gen_random_uuid() WHERE id = '$pending'",
            expect = "only the status, its entry",
        )
        c.refused("UPDATE supplier_regularisation SET updated_at = now() WHERE id = '$pending'", expect = "version goes up by one")
        c.refused("DELETE FROM supplier_regularisation WHERE id = '$pending'", expect = "a row is never deleted")

        // A forged insert: a note whose round is not its own, or whose round was never submitted for it.
        c.refused(
            "INSERT INTO supplier_regularisation (id, tenant_id, number, supplier_id, kind, note_date, branch_id, account_id, amount, " +
                "reason, current_round_id, created_by) SELECT gen_random_uuid(), tenant_id, 'REG-2026-999999', supplier_id, kind, " +
                "note_date, branch_id, account_id, amount, reason, current_round_id, created_by " +
                "FROM supplier_regularisation WHERE id = '$pending'",
            expect = "the round is not this note's",
        )

        // The approval: only with its round approved, and by another person than the requester.
        c.refused(
            "UPDATE supplier_regularisation SET status = 'CONTABILIZADA', $trace WHERE id = '$pending'",
            expect = "CONTABILIZADA only with its round approved",
        )
        // A rejection only with its round rejected.
        c.refused(
            "UPDATE supplier_regularisation SET status = 'RECHAZADA', $trace WHERE id = '$pending'",
            expect = "RECHAZADA only with its round rejected",
        )

        // A posted note: no way back to pending, its void keeps its entry and is recorded for its updater, never by its requester.
        c.refused(
            "UPDATE supplier_regularisation SET status = 'PENDIENTE_APROBACION', $trace WHERE id = '$posted'",
            expect = "is not a change of BR-PAY-051",
        )
        val approverId = "(SELECT actor_id FROM approval_step WHERE round_id = n.current_round_id AND kind = 'APPROVE')"
        c.refused(
            "UPDATE supplier_regularisation n SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = created_by, " +
                "updated_at = now(), updated_by = created_by, version = version + 1 WHERE id = '$posted'",
            expect = "whoever requested a note cannot void it",
        )
        c.refused(
            "UPDATE supplier_regularisation n SET status = 'ANULADA', void_reason = 'x', voided_at = now() - interval '1 day', " +
                "voided_by = $approverId, updated_at = now(), updated_by = $approverId, version = version + 1 WHERE id = '$posted'",
            expect = "a void is recorded for its updater",
        )
        c.refused(
            "UPDATE supplier_regularisation n SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = $approverId, " +
                "updated_at = now(), updated_by = $approverId, version = version + 1, side_account_id = gen_random_uuid() WHERE id = '$posted'",
            expect = "a void keeps its entry",
        )

        // The entry: a void of the note leaves its entry live, a note's entry is changed by nobody else.
        c.refused(
            "UPDATE supplier_regularisation n SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = $approverId, " +
                "updated_at = now(), updated_by = $approverId, version = version + 1 WHERE id = '$posted'",
            expect = "its entry must be its own",
        )

        // Nothing broke: the posted note still agrees with its entry and the balance.
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        assertEquals("CONTABILIZADA", c.query("SELECT status FROM supplier_regularisation WHERE id = ?::uuid", posted).single()["status"])
        assertEquals(
            "PENDIENTE_APROBACION",
            c.query("SELECT status FROM supplier_regularisation WHERE id = ?::uuid", pending).single()["status"],
        )
    }
}
