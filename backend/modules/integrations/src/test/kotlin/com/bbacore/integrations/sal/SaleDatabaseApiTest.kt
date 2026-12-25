package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-SAL-003 TC-24: the database keeps the sale, its entries, its stock, its outbox and its balance together (migration sal_sale). */
class SaleDatabaseApiTest : SaleTestBase() {
    @Test
    fun `TC-SAL-003-24 the database keeps the sale, its entries, its stock and its balance together`() {
        val c = company()
        val t = c.tenant
        val year = c.today().year
        val direct = c.issued(c.body(listOf(c.line(c.goods, 10_000), c.line(c.service))))
        mode(SimulatedMode.REJECT)
        val rejected = c.issued(c.body(listOf(c.line(c.service))))
        mode(SimulatedMode.UNREACHABLE)
        val pending = c.issued(c.body(listOf(c.line(c.service))))
        mode(SimulatedMode.SUCCEED)
        val unclaimed = c.entries(rejected).single()["reversed_by"] as UUID // a reversal: an entry no sale names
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

        /** A copy of [source] and its lines as a new sale, with column expressions replaced. */
        fun forge(
            source: String,
            id: UUID = UUID.randomUUID(),
            entry: Any = unclaimed,
            header: Map<String, String> = emptyMap(),
            line: Map<String, String> = emptyMap(),
            costEntry: String = "NULL",
            number: String = "VTA-$year-9${(10_000..99_999).random()}",
        ): Array<String> {
            val h = { column: String -> header[column] ?: column }
            val l = { column: String -> line[column] ?: column }
            return arrayOf(
                "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, " +
                    "receiver_id_kind, receiver_name, sale_date, due_date, stock_date, " +
                    "branch_id, condition, debit_account_id, vat_exempt, exemption_document, vat_rate_bp, subtotal, discount, total, " +
                    "base_total, vat_total, goods_base, services_base, line_count, entry_id, cost_entry_id, created_by) " +
                    "SELECT '$id', tenant_id, '$number', customer_id, receiver_nit, receiver_id_kind, receiver_name, " +
                    "sale_date, due_date, stock_date, branch_id, condition, debit_account_id, ${h("vat_exempt")}, " +
                    "${h("exemption_document")}, vat_rate_bp, ${h("subtotal")}, discount, ${h("total")}, ${h("base_total")}, " +
                    "${h("vat_total")}, ${h("goods_base")}, services_base, line_count, '$entry', $costEntry, created_by " +
                    "FROM sale WHERE id = '$source'",
                "INSERT INTO sale_line (tenant_id, sale_id, line_no, product_id, " +
                    "product_kind, quantity, list_price, unit_price, discount, " +
                    "base, vat, cost) SELECT tenant_id, '$id', line_no, product_id, " +
                    "product_kind, quantity, list_price, unit_price, discount, " +
                    "${l("base")}, ${l("vat")}, cost FROM sale_line WHERE sale_id = '$source'",
                "INSERT INTO sale_fel_outbox (id, tenant_id, sale_id, action, " +
                    "next_attempt_at, created_at) VALUES ('${UUID.randomUUID()}', " +
                    "'$t', '$id', 'CERTIFY', now(), now())",
            )
        }

        // Lines and totals.
        refused(
            *forge(
                direct,
                header =
                    mapOf(
                        "subtotal" to "subtotal + 1",
                        "total" to "total + 1",
                        "base_total" to "base_total + 1",
                        "goods_base" to "goods_base + 1",
                    ),
            ),
            expect = "its lines' sums",
        )
        refused(
            *forge(
                direct,
                header = mapOf("base_total" to "base_total + 1", "vat_total" to "vat_total - 1", "goods_base" to "goods_base + 1"),
                line =
                    mapOf(
                        "base" to "base + CASE WHEN line_no = 1 THEN 1 ELSE 0 END",
                        "vat" to "vat - CASE WHEN line_no = 1 THEN 1 ELSE 0 END",
                    ),
            ),
            expect = "stored rate",
        )
        refused(*forge(direct, header = mapOf("vat_exempt" to "true", "exemption_document" to "'EXE-1'")), expect = "sale_vat_ck")
        refused(
            "INSERT INTO sale_line (tenant_id, sale_id, line_no, product_id, " +
                "product_kind, quantity, list_price, unit_price, discount, base, " +
                "vat) VALUES ('$t', '$direct', 3, '${c.service}', 'SERVICIO', 1000, 100, 100, 101, 0, 0)",
            expect = "sale_line_split_ck",
        )
        refused(
            "INSERT INTO sale_line (tenant_id, sale_id, line_no, product_id, " +
                "product_kind, quantity, list_price, unit_price, discount, base, " +
                "vat) VALUES ('$t', '$direct', 3, '${c.service}', 'SERVICIO', 1000, 112, 112, 0, 100, 12)",
            expect = "line_count",
        )
        // The sale and its entries.
        refused(*forge(direct, entry = UUID.randomUUID()), expect = "sale_entry_fk")
        refused(*forge(direct), expect = "its entry must be its own")
        val main = c.entries(direct).single { it["document_purpose"] == "MAIN" }
        val aj = (c.counter("RV") ?: 0) + 1
        val reversal = UUID.randomUUID()
        refused(
            "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'RV' AND year = $year",
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                "'RV-$year-${"%06d".format(
                    aj,
                )}', 'RV', 'REVERSAL', entry_date, period_id, 'POSTED', 'GTQ', total, line_count, number, id, " +
                "now(), '$user', now(), '$user' FROM journal_entry WHERE id = '${main["id"]}'",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id) SELECT tenant_id, " +
                "'$reversal', line_no, account_id, credit, debit, branch_id FROM journal_entry_line WHERE entry_id = '${main["id"]}'",
            "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', version = version + 1 " +
                "WHERE id = '${main["id"]}'",
            expect = "posted while it is issued",
        )

        /** A copy of [source] (an entry of a sale) naming [document] with [purpose]. */
        fun stray(
            source: Map<String, Any?>,
            document: Any,
            purpose: String,
            reference: String = "reference",
        ): Array<String> {
            val orphan = UUID.randomUUID()
            val ve = (c.counter("VE") ?: 0) + 1
            return arrayOf(
                "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'VE' AND year = $year",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, " +
                    "entry_date, period_id, status, currency, total, line_count, " +
                    "reference, created_at, created_by, updated_at, updated_by, document_type, document_id, document_purpose) SELECT " +
                    "'$orphan', tenant_id, 'VE-$year-${"%06d".format(
                        ve,
                    )}', 'VE', 'SALES', entry_date, period_id, 'POSTED', 'GTQ', total, " +
                    "line_count, $reference, now(), '$user', now(), '$user', 'SALE', '$document', '$purpose' FROM journal_entry " +
                    "WHERE id = '${source["id"]}'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id) SELECT tenant_id, " +
                    "'$orphan', line_no, account_id, debit, credit, branch_id FROM journal_entry_line WHERE entry_id = '${source["id"]}'",
            )
        }
        refused(*stray(main, rejected, "MAIN"), expect = "is that sale's entry of its purpose")
        refused(*stray(main, direct, "MAIN"), expect = "journal_entry_document_uq")
        // A sale whose cost entry is missing while a line has a cost: its own sale entry, no cost entry.
        val forged = UUID.randomUUID()
        val forgedNumber = "VTA-$year-988888"
        refused(
            *stray(main, forged, "MAIN", reference = "'$forgedNumber'").let { entry ->
                val id = Regex("SELECT '([0-9a-f-]{36})'").find(entry[1])!!.groupValues[1]
                entry + forge(direct, id = forged, entry = id, number = forgedNumber)
            },
            expect = "cost entry exists exactly",
        )
        // The FEL state machine and the frozen columns; no delete.
        refused(
            "UPDATE sale SET status = 'ANULADA', fel_status = 'ANULADO', " +
                "fel_cancelled_at = now(), voided_at = now(), voided_by = '$user', " +
                "void_reason = 'x', void_requested_at = now(), void_requested_by = '$user', version = version + 1 WHERE id = '$pending'",
            expect = "is not a change of BR-SAL-010",
        )
        refused(
            "UPDATE sale SET status = 'ANULADA', voided_at = now(), voided_by = '$user', version = version + 1 WHERE id = '$direct'",
            expect = "is not a change of BR-SAL-010",
        )
        refused("UPDATE sale SET notes = 'x', version = version + 1 WHERE id = '$rejected'", expect = "is not a change of BR-SAL-010")
        // T-AR: the receiver's kind is frozen with the receiver (the guard runs before the kind's check).
        listOf("total = total + 1", "customer_id = '${c.finalConsumer}'", "notes = 'x'", "receiver_id_kind = 'CUI'").forEach {
            refused(
                "UPDATE sale SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
                    "void_requested_by = '$user', $GOODS_SAID$it, version = version + 1 WHERE id = '$direct'",
                expect = "changes only its own columns",
            )
        }
        refused("UPDATE sale_line SET description = 'x' WHERE sale_id = '$direct'", expect = "written once")
        refused("DELETE FROM sale_line WHERE sale_id = '$direct'", expect = "written once")
        refused("DELETE FROM sale WHERE id = '$direct'")
        // The sale and its stock.
        val number = c.sale(direct).read<String>("$.number")

        fun movement(
            kind: String,
            quantity: Long,
            date: String = c.today().toString(),
        ): String {
            val q = if (kind == "VENTA") "quantity_out" else "quantity_in, value_in"
            val v = if (kind == "VENTA") "$quantity" else "$quantity, 999"
            return "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, $q, document_type, document_id, " +
                "document_number) VALUES ('$t', '${c.goods}', '${c.b1}', '$date', '$kind', $v, 'SALE', '$direct', '$number')"
        }
        refused(movement("VENTA", 1), expect = "has its VENTA")
        refused(movement("VENTA", 10_000), expect = "has its VENTA")
        refused(movement("VENTA", 10_000, c.today().plusDays(1).toString()), expect = "has its VENTA")
        refused(movement("ANULACION_VENTA", 10_000), expect = "BR-INV-013")
        refused(movement("ANULACION_VENTA", 5_000), expect = "mirrors its sale's latest VENTA")
        // No other kind names a sale, and each kind keeps its direction (the inventory's checks of inv_sale_kinds).
        refused(
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in, document_type, " +
                "document_id, document_number) VALUES ('$t', '${c.goods}', '${c.b1}', '${c.today()}', 'COMPRA', 1000, 100, 'SALE', " +
                "'$direct', '$number')",
            expect = "stock_movement_document_kind_ck",
        )
        refused(
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in, document_type, " +
                "document_id, document_number) VALUES ('$t', '${c.goods}', '${c.b1}', '${c.today()}', 'VENTA', 1000, 100, 'SALE', " +
                "'$direct', '$number')",
            expect = "stock_movement_kind_direction_ck",
        )

        // The journal's checks of jrn_sales_types: SALES posts VE only, for SALE with MAIN or COST only.
        fun salesEntry(
            type: String,
            purpose: String,
        ): Array<String> {
            val last = c.counter(type)
            val next = (last ?: 0) + 1
            return arrayOf(
                if (last == null) {
                    "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', '$type', $year, 1)"
                } else {
                    "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = '$type' AND year = $year"
                },
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, created_at, created_by, updated_at, updated_by, document_type, document_id, " +
                    "document_purpose) " +
                    "SELECT '${UUID.randomUUID()}', tenant_id, '$type-$year-${"%06d".format(next)}', '$type', 'SALES', entry_date, " +
                    "period_id, 'POSTED', 'GTQ', total, line_count, reference, now(), '$user', now(), '$user', 'SALE', '$direct', " +
                    "'$purpose' FROM journal_entry WHERE id = '${main["id"]}'",
            )
        }
        refused(*salesEntry("CO", "MAIN"), expect = "violates check constraint \"journal_entry_") // origin_type_ck or document_ck
        refused(*salesEntry("VE", "OTHER"), expect = "journal_entry_document_ck")
        // The outbox: a pending sale keeps its open CERTIFY row; a done row is frozen; an open one is never deleted.
        refused("UPDATE sale_fel_outbox SET done_at = now(), claimed_until = NULL WHERE sale_id = '$pending'", expect = "open CERTIFY row")
        refused("UPDATE sale_fel_outbox SET attempts = 9 WHERE sale_id = '$direct'", expect = "a done row is frozen")
        refused("DELETE FROM sale_fel_outbox WHERE sale_id = '$pending'", expect = "done 90 days ago")
        refused("DELETE FROM sale_fel_outbox WHERE sale_id = '$direct'", expect = "done 90 days ago")
        // The balance is the definer trigger's: the application role may only read it.
        assertEquals("42501", c.asApp("UPDATE customer_balance SET balance = 0"))
        assertEquals("42501", c.asApp("INSERT INTO customer_balance (tenant_id, customer_id, balance) VALUES ('$t', '${c.credit}', 1)"))
        // Nothing changed, and the application role has no way to change a line or a figure, or remove anything.
        assertEquals("CERTIFICADO", c.felStatus(direct))
        assertEquals(listOf("POSTED", "POSTED"), c.entries(direct).map { it["status"] })
        assertEquals(1, c.movements(direct).size)
        assertEquals(c.sale(direct).read<Number>("$.total").toLong() + c.sale(pending).read<Number>("$.total").toLong(), c.balance())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        c.sale(direct).andExpect(status().isOk)
        val privileges =
            c
                .query(
                    "SELECT has_table_privilege('bba_app', 'sale_line', 'UPDATE') AS " +
                        "u, has_table_privilege('bba_app', 'sale_line', 'DELETE') AS d, " +
                        "has_table_privilege('bba_app', 'sale', 'DELETE') AS s, " +
                        "has_column_privilege('bba_app', 'sale', 'total', 'UPDATE') AS t, " +
                        "has_table_privilege('bba_app', 'customer_balance', 'UPDATE') AS b",
                ).single()
        assertEquals(
            listOf(false, false, false, false, false),
            listOf(privileges["u"], privileges["d"], privileges["s"], privileges["t"], privileges["b"]),
        )
    }

    @Test
    fun `the worker purges the outbox rows done 90 days ago, and only those (ADR-0018)`() {
        val c = company()
        val old = c.issued(c.body(listOf(c.line(c.service))))
        val recent = c.issued(c.body(listOf(c.line(c.service))))
        // As the owner: the guard's age is the database's clock, so the old row is made old there.
        c.owner(
            "ALTER TABLE sale_fel_outbox DISABLE TRIGGER sale_fel_outbox_guard_tg",
            "UPDATE sale_fel_outbox SET done_at = now() - interval '91 days' WHERE sale_id = '$old'",
            "SET CONSTRAINTS ALL IMMEDIATE",
            "ALTER TABLE sale_fel_outbox ENABLE TRIGGER sale_fel_outbox_guard_tg",
        )
        assertTrue(worker.purge() >= 1)
        assertEquals(0, c.outbox(old).size)
        assertEquals(1, c.outbox(recent).size)
    }
}
