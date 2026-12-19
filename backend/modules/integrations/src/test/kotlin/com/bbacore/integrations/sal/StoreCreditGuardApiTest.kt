package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-SAL-056 A5 and UC-SAL-057 A5 (V270 build, track T-AR slice A2; BR-SAL-047, BR-SAL-048): what the database keeps whoever writes,
 * broken as the owner role. Each refusal names its guard. Every associate is invented.
 */
class StoreCreditGuardApiTest : StoreCreditBatchFixture() {
    private fun SalesCompany.refused(
        expect: String,
        vararg sql: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    @Test
    fun `TC-SAL-056-12 the database keeps the application`() {
        val c = twoYears()
        val credit = desk(c).sale(100_000)
        Fixture(c)
        val batch = c.emit()
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        val applier = UUID.randomUUID()

        // A batch leaves EMITIDA only with its reference, pay date, bank account, amount, who and when.
        c.refused(
            "store_credit_batch_applied_ck",
            "UPDATE store_credit_batch SET status = 'APLICADA', version = version + 1 WHERE id = '$batch'",
        )
        c.refused(
            "store_credit_batch_applied_ck",
            "UPDATE store_credit_batch SET status = 'APLICADA', reference = 'X-1', pay_date = current_date, received = 130000, " +
                "applied_by = '$applier', applied_at = now(), version = version + 1 WHERE id = '$batch'",
        )
        // Applied with nothing applied: the deferred agreement refuses at the commit (the applications total what was received).
        c.refused(
            "the applications total the amount received",
            "UPDATE store_credit_batch SET status = 'APLICADA', reference = 'X-1', pay_date = current_date, " +
                "bank_account_id = '${c.bank}', " +
                "received = 130000, applied_by = '$applier', applied_at = now(), version = version + 1 WHERE id = '$batch'",
        )
        // An application is written only for a receipt of the batch, of the line's associate.
        c.refused(
            "a receipt of the batch, of the line's associate",
            "INSERT INTO store_credit_application (tenant_id, batch_id, line_no, receipt_id, amount, created_by) " +
                "VALUES ('${c.tenant}', '$batch', 1, '${UUID.randomUUID()}', 1, '$applier')",
        )

        c.apply(batch, 130_000).andExpect(status().isOk)
        // An applied batch never changes.
        c.refused(
            "an applied batch never changes",
            "UPDATE store_credit_batch SET received = received + 1, version = version + 1 WHERE id = '$batch'",
        )
        c.refused(
            "an applied batch never changes",
            "UPDATE store_credit_batch SET status = 'EMITIDA', version = version + 1 WHERE id = '$batch'",
        )
        // An application is never changed or deleted, nor written after the application.
        c.refused("a row is never changed or deleted", "UPDATE store_credit_application SET amount = amount + 1 WHERE batch_id = '$batch'")
        c.refused("a row is never changed or deleted", "DELETE FROM store_credit_application WHERE batch_id = '$batch'")
        c.refused(
            "written while its batch is applied",
            "INSERT INTO store_credit_application (tenant_id, batch_id, line_no, receipt_id, amount, created_by) " +
                "SELECT tenant_id, batch_id, line_no, receipt_id, 1, created_by FROM store_credit_application WHERE batch_id = '$batch' LIMIT 1",
        )
        // The return of an applied batch is frozen.
        c.refused("the return changes only while its batch is EMITIDA", "DELETE FROM store_credit_return_row WHERE batch_id = '$batch'")
        // A receipt of the batch is written by its application: an ordinary receipt cannot be pointed at an applied batch afterwards.
        val d = desk(c)
        d.record(d.body(listOf(credit to 1_000L), form = "TRANSFERENCIA", bank = c.bank)).andExpect(status().isCreated)
        // An ordinary receipt cannot be pointed at the batch afterwards (the receipt's own guard).
        c.refused(
            "is not a change of BR-SAL-020",
            "UPDATE receipt SET store_credit_batch_id = '$batch' WHERE store_credit_batch_id IS NULL",
        )
        // A receipt cannot be written naming a batch that is no longer EMITIDA: a copy of the batch's own receipt, with a new id and number.
        val columns =
            c
                .query(
                    "SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'receipt' ORDER BY ordinal_position",
                ).map {
                    it["column_name"].toString()
                }
        val copied =
            columns.joinToString(", ") { column ->
                when (column) {
                    "id" -> "gen_random_uuid()"
                    "number" -> "'REC-9999-000001'"
                    else -> column
                }
            }
        c.refused(
            "written by its application, while the batch is EMITIDA",
            "INSERT INTO receipt (${columns.joinToString(
                ", ",
            )}) SELECT $copied FROM receipt WHERE store_credit_batch_id = '$batch' LIMIT 1",
        )
    }

    @Test
    fun `TC-SAL-057-07 the database keeps the reconciliation`() {
        val c = twoYears()
        val f = Fixture(c)
        val t = c.tenant

        fun insert(
            sale: String,
            kind: String,
            groceries: String = "NULL",
            souvenirs: String = "NULL",
            instalments: String = "NULL",
            reason: String = "'Pagó en caja'",
        ) = "INSERT INTO sale_store_credit_reconciliation (id, tenant_id, sale_id, kind, groceries_outside, souvenirs_outside, " +
            "instalments, " +
            "fingerprint, reason, created_by) VALUES (gen_random_uuid(), '$t', '$sale', '$kind', $groceries, $souvenirs, " +
            "$instalments, '', " +
            "$reason, '${UUID.randomUUID()}')"

        val ok = "OUTSIDE_PAYMENT"
        c.refused("sale_store_credit_reconciliation_kind_ck", insert(f.saleOne, "OTHER", "0", "0"))
        c.refused("sale_store_credit_reconciliation_groceries_ck", insert(f.saleOne, ok, "-1", "0"))
        c.refused("sale_store_credit_reconciliation_souvenirs_ck", insert(f.saleOne, ok, "0", "-1"))
        c.refused("sale_store_credit_reconciliation_instalments_ck", insert(f.saleOne, "THIRD_PURCHASE", instalments = "0"))
        c.refused("sale_store_credit_reconciliation_instalments_ck", insert(f.saleOne, "THIRD_PURCHASE", instalments = "121"))
        // The kind's fields only: amounts for an outside kind, instalments for the others.
        c.refused("sale_store_credit_reconciliation_shape_ck", insert(f.saleOne, ok, "0", "0", "3"))
        c.refused("sale_store_credit_reconciliation_shape_ck", insert(f.saleOne, ok, "0"))
        c.refused("sale_store_credit_reconciliation_shape_ck", insert(f.saleOne, "CHANGED"))
        c.refused("sale_store_credit_reconciliation_shape_ck", insert(f.saleOne, "OUT_OF_RANGE", "0", "0", "3"))
        c.refused("sale_store_credit_reconciliation_shape_ck", insert(f.saleOne, "THIRD_PURCHASE"))
        // The reason: 5 to 500 characters, trimmed.
        c.refused("sale_store_credit_reconciliation_reason_ck", insert(f.saleOne, ok, "0", "0", reason = "'abcd'"))
        c.refused("sale_store_credit_reconciliation_reason_ck", insert(f.saleOne, ok, "0", "0", reason = "'${"x".repeat(501)}'"))
        c.refused("sale_store_credit_reconciliation_reason_ck", insert(f.saleOne, ok, "0", "0", reason = "' Pagó en caja'"))
        // What was settled outside is at most the plan's group; instalments only for a plan with Souvenirs.
        c.refused("what was settled outside is at most the plan's group", insert(f.saleOne, ok, "100001", "0"))
        c.refused("what was settled outside is at most the plan's group", insert(f.saleOne, "CHANGED", "0", "40001"))
        c.refused("instalments only for a plan with Souvenirs", insert(f.saleTwo, "THIRD_PURCHASE", instalments = "3"))
        // A reconciliation names a plan.
        c.refused("sale_store_credit_reconciliation_plan_fk", insert(UUID.randomUUID().toString(), ok, "0", "0"))

        // A good one through the API, then never changed or deleted by anyone.
        c.reconcile(f.saleTwo, outsideBody(0, 0)).expectError(422, "SAL_STORE_CREDIT_HOLD_INVALID")
        c.ordinaryReceipt(f.saleTwo, f.two, 5_000)
        c.reconcile(f.saleTwo, outsideBody(5_000, 0)).andExpect(status().isOk)
        c.refused("a reconciliation is never changed or deleted", "UPDATE sale_store_credit_reconciliation SET reason = 'Otro motivo'")
        c.refused("a reconciliation is never changed or deleted", "DELETE FROM sale_store_credit_reconciliation")

        // The plan's instalments are set once, and its split never changes.
        c.refused(
            "the Souvenirs plan is set once",
            "UPDATE sale_store_credit SET instalments = 3, version = version + 1 WHERE sale_id = '${f.saleOne}'",
        )
        c.refused(
            "the split, the customer and the first month never change",
            "UPDATE sale_store_credit SET groceries = groceries + 1, version = version + 1 WHERE sale_id = '${f.saleOne}'",
        )
    }
}
