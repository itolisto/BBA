package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * TC-PAY-003-23: the database keeps an invoice, its lines, its entry, its stock and its order together, and the order's status
 * guard (L1, L2), for every writer: each break below is written as the owner role and refused (migrations `pay_supplier_invoice`,
 * `inv_purchase_void_undone` and `pay_invoice_order_supplier`).
 */
class SupplierInvoiceDatabaseApiTest : AbstractApiTest() {
    @Test
    fun `TC-PAY-003-23 the database keeps the invoice, its entry, its stock and its order together`() {
        val c = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })
        val t = c.tenant
        val year = c.today().year
        val order = c.approvedOrder(listOf(c.po.inventory(c.p1, 2000, 1120), c.po.expense(10_000)))
        val billing =
            c.recorded(
                c.body(listOf(c.inventory(c.p1, 2000, 1120, orderLine = 1), c.expense(10_000, orderLine = 2)), order = order),
            )
        assertEquals("FACTURADA", c.orderStatus(order))
        val direct = c.recorded(c.body(listOf(c.expense(11_200))))
        val voided = c.recorded(c.body(listOf(c.expense(5600)))).also { c.voided(it) }
        val unclaimed = c.entryOf(voided)["reversed_by"] as UUID // a reversal: an entry no invoice names
        val user = UUID.randomUUID()

        fun refused(
            vararg sql: String,
            expect: String? = null,
        ): String {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            expect?.let { assertTrue(message!!.contains(it), "'$it' in: $message") }
            return message!!
        }

        /** A copy of [source] and its lines as a new invoice, with column expressions replaced. */
        fun forge(
            source: String,
            entry: Any = unclaimed,
            header: Map<String, String> = emptyMap(),
            line: Map<String, String> = emptyMap(),
        ): Array<String> {
            val id = UUID.randomUUID()
            val h = { column: String -> header[column] ?: column }
            val l = { column: String -> line[column] ?: column }
            return arrayOf(
                "INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, dte_series, dte_number, invoice_date, due_date, " +
                    "stock_date, " +
                    "branch_id, purchase_order_id, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, entry_id, " +
                    "created_by, dte_type, dte_type_inferred, supplier_nit, supplier_name, posted_at, posted_by) " +
                    "SELECT '$id', tenant_id, 'CMP-$year-9${(10_000..99_999).random()}', ${h(
                        "supplier_id",
                    )}, dte_series, 'F${id.toString().take(
                        8,
                    )}', " +
                    "invoice_date, due_date, stock_date, branch_id, purchase_order_id, ${h("vat_credit")}, vat_rate_bp, ${h("total")}, " +
                    "${h("base_total")}, ${h("vat_total")}, line_count, '$entry', created_by, ${h("dte_type")}, " +
                    "${h(
                        "dte_type_inferred",
                    )}, supplier_nit, supplier_name, posted_at, created_by FROM supplier_invoice WHERE id = '$source'",
                "INSERT INTO supplier_invoice_line (tenant_id, invoice_id, line_no, kind, purchase_order_id, order_line_no, product_id, " +
                    "description, account_id, quantity, unit_price, base, vat) SELECT tenant_id, '$id', line_no, kind, " +
                    "purchase_order_id, " +
                    "order_line_no, product_id, description, account_id, quantity, unit_price, ${l("base")}, ${l("vat")} " +
                    "FROM supplier_invoice_line WHERE invoice_id = '$source'",
            )
        }

        // Lines and totals.
        refused(*forge(direct, header = mapOf("total" to "total + 1", "base_total" to "base_total + 1")), expect = "its lines' sums")
        refused(
            *forge(
                direct,
                header = mapOf("base_total" to "base_total + 1", "vat_total" to "vat_total - 1"),
                line =
                    mapOf(
                        "base" to "base + 1",
                        "vat" to "vat - 1",
                    ),
            ),
            expect = "stored rate",
        )
        refused(*forge(direct, header = mapOf("vat_credit" to "false")), expect = "supplier_invoice_vat_ck")
        refused(
            "INSERT INTO supplier_invoice_line (tenant_id, invoice_id, line_no, kind, description, account_id, quantity, " +
                "unit_price, base, vat) " +
                "SELECT tenant_id, invoice_id, 2, kind, description, account_id, quantity, unit_price, base, vat FROM " +
                "supplier_invoice_line " +
                "WHERE invoice_id = '$direct'",
            expect = "line_count",
        )
        // The invoice and its entry.
        refused(*forge(direct, entry = UUID.randomUUID()), expect = "supplier_invoice_entry_fk")
        refused(*forge(direct), expect = "its entry must be its own")
        val entry = c.entryOf(direct)
        val aj = (c.counter("RV") ?: 0) + 1
        val reversal = UUID.randomUUID()
        refused(
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'RV' AND year = $year",
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                "'RV-$year-${"%06d".format(
                    aj,
                )}', 'RV', 'REVERSAL', entry_date, period_id, 'POSTED', 'GTQ', total, line_count, number, id, " +
                "now(), '$user', now(), '$user' FROM journal_entry WHERE id = '${entry["id"]}'",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id) SELECT tenant_id, " +
                "'$reversal', line_no, account_id, credit, debit, branch_id FROM journal_entry_line WHERE entry_id = '${entry["id"]}'",
            "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', version = version + 1 " +
                "WHERE id = '${entry["id"]}'",
            expect = "posted while it is recorded",
        )

        fun stray(document: String): Array<String> {
            val orphan = UUID.randomUUID()
            val co = (c.counter("CO") ?: 0) + 1
            return arrayOf(
                "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'CO' AND year = $year",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, " +
                    "reference, created_at, created_by, updated_at, updated_by, document_type, document_id, document_purpose) SELECT " +
                    "'$orphan', tenant_id, 'CO-$year-${"%06d".format(co)}', 'CO', 'PURCHASING', entry_date, period_id, 'POSTED', 'GTQ', " +
                    "total, line_count, reference, now(), '$user', now(), '$user', 'SUPPLIER_INVOICE', '$document', 'MAIN' " +
                    "FROM journal_entry WHERE id = '${entry["id"]}'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id) SELECT tenant_id, " +
                    "'$orphan', line_no, account_id, debit, credit, branch_id FROM journal_entry_line WHERE entry_id = '${entry["id"]}'",
            )
        }
        refused(*stray(voided), expect = "is that invoice's entry")
        refused(*stray(direct), expect = "journal_entry_document_uq")
        // A change of an invoice or a line; a delete.
        listOf("total = total + 1", "supplier_id = '${c.supplier()}'", "notes = 'x'").forEach {
            refused("UPDATE supplier_invoice SET $it, version = version + 1 WHERE id = '$direct'", expect = "is not a change of BR-PAY-011")
        }
        refused(
            "UPDATE supplier_invoice SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$user', total = " +
                "total + 1, " +
                "base_total = base_total + 1, version = version + 1 WHERE id = '$direct'",
            expect = "to ANULADA changes only its own columns",
        )
        refused("UPDATE supplier_invoice_line SET description = 'x' WHERE invoice_id = '$direct'", expect = "written once")
        refused("DELETE FROM supplier_invoice_line WHERE invoice_id = '$direct'", expect = "written once")
        refused("DELETE FROM supplier_invoice WHERE id = '$direct'")
        // The invoice and its stock.
        val number = c.reader.get("$INVOICES/$billing").read<String>("$.number")

        fun movement(
            kind: String,
            quantity: Long,
            date: String = c.today().toString(),
        ): String {
            val (q, side) = if (kind == "COMPRA") "quantity_in, value_in" to "$quantity, 2000" else "quantity_out" to "$quantity"
            return "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, $q, document_type, document_id, " +
                "document_number) VALUES ('$t', '${c.p1}', '${c.b1}', '$date', '$kind', $side, 'SUPPLIER_INVOICE', '$billing', '$number')"
        }
        refused(movement("COMPRA", 1), expect = "has its COMPRA")
        refused(movement("COMPRA", 2000), expect = "has its COMPRA")
        refused(movement("COMPRA", 2000, c.today().plusDays(1).toString()), expect = "has its COMPRA")
        refused(movement("ANULACION_COMPRA", 2000), expect = "BR-INV-01")
        refused(
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) " +
                "VALUES ('$t', '${c.p1}', '${c.b1}', '${c.today()}', 'APERTURA', 5, 5)",
            movement("ANULACION_COMPRA", 2000),
            expect = "the stock moved since the purchase",
        )
        // BR-INV-012 as revised (user, 2026-11-23): a later purchase whose stock is all taken out no longer blocks the trigger (the
        // write is refused at commit by the purchasing check instead, since the invoice is not voided); a live one still does.
        c.voided(c.recorded(c.body(listOf(c.inventory(c.p1, 1000, 1120)))))
        refused(movement("ANULACION_COMPRA", 2000), expect = "has its COMPRA")
        c.recorded(c.body(listOf(c.inventory(c.p1, 1000, 1120))))
        refused(movement("ANULACION_COMPRA", 2000), expect = "the stock moved since the purchase")
        // The order and its invoices.
        refused(
            "UPDATE purchase_order SET status = 'APROBADA', version = version + 1 WHERE id = '$order'",
            expect = "while its posted invoices make it",
        )
        refused(*forge(billing), expect = "billed above its quantity")
        // L1 of the review of 6c-1 (BR-PUR-005): an invoice of one supplier billing another's order.
        refused(*forge(billing, header = mapOf("supplier_id" to "'${c.supplier()}'")), expect = "its order is not its supplier's")
        refused(
            "UPDATE purchase_order SET status = 'CANCELADA', cancel_reason = 'x', cancelled_at = now(), cancelled_by = '$user', " +
                "version = version + 1 WHERE id = '$order'",
            expect = "set only by cancelling",
        )
        refused(
            "UPDATE purchase_order SET status = 'APROBADA', version = version + 1 WHERE id = '$order'",
            "UPDATE purchase_order SET status = 'CANCELADA', cancel_reason = 'x', cancelled_at = now(), cancelled_by = '$user', " +
                "version = version + 1 WHERE id = '$order'",
            expect = "with a live or waiting invoice is not cancelled",
        )
        // L1: at authorisation, the round's validator rejects.
        val authorising = c.po.reviewed(2_500_001)
        val round = c.po.roundOf(authorising)["id"]
        refused(
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at, reason) " +
                "VALUES ('$t', '$round', 'REJECT', '${c.po.idOf(c.po.reviewer)}', now(), 'Caro')",
            "UPDATE approval_round SET status = 'REJECTED', closed_at = now() WHERE id = '$round'",
            "UPDATE purchase_order SET status = 'RECHAZADA', version = version + 1 WHERE id = '$authorising'",
            expect = "validator does not reject",
        )
        // L2: above Q5,000.00 with no quote reference.
        val draft = c.po.draft(total = 600_000, quote = null)
        val creator = c.po.idOf(c.po.buyer)
        val newRound = UUID.randomUUID()
        refused(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$newRound', '$t', 'PURCHASE_ORDER', '$draft', 1, now())",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$t', '$newRound', 'SUBMIT', " +
                "'$creator', now())",
            "UPDATE purchase_order SET status = 'PENDIENTE_REVISION', current_round_id = '$newRound', updated_by = created_by, " +
                "version = version + 1 WHERE id = '$draft'",
            expect = "with a quote reference",
        )
        // Nothing changed, and the application role has no way to change a line or remove anything.
        assertEquals("FACTURADA", c.orderStatus(order))
        assertEquals("POSTED", c.entryOf(direct)["status"])
        assertEquals(1, c.movements(billing).size, "one COMPRA, as recorded")
        c.reader.get("$INVOICES/$direct").andExpect(status().isOk)
        val privileges =
            c
                .query(
                    "SELECT has_table_privilege('bba_app', 'supplier_invoice_line', 'UPDATE') AS u, " +
                        "has_table_privilege('bba_app', 'supplier_invoice_line', 'DELETE') AS d, " +
                        "has_table_privilege('bba_app', 'supplier_invoice', 'DELETE') AS i, " +
                        "has_column_privilege('bba_app', 'supplier_invoice', 'total', 'UPDATE') AS t",
                ).single()
        assertEquals(listOf(false, false, false, false), listOf(privileges["u"], privileges["d"], privileges["i"], privileges["t"]))
    }
}
