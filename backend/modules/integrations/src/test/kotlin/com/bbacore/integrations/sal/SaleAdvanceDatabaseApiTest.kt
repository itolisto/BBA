package com.bbacore.integrations.sal

import com.bbacore.integrations.pos.PosDesk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * Slice 14f stage 3 (BR-SAL-033, BR-SAL-034, BR-SAL-005 as widened; migration `V20261212035600__sal_customer_advance`): each check
 * and each raise the migration adds or restates for the advances is broken by the owner role, and the message names it.
 */
class SaleAdvanceDatabaseApiTest : SaleTestBase() {
    @Test
    fun `TC-SAL-003-81 the database keeps an advance, its applications and their entries together`() {
        val c =
            company().also {
                it.role("CUSTOMER_ADVANCES", ADVANCES)
                it.role("CARD_RECEIVABLES", PosDesk.CARD)
            }
        val t = c.tenant
        val year = c.today().year
        val advanceBody =
            c.body(
                listOf("""{"description":"Anticipo","amount":11200}"""),
                condition = "CONTADO",
                extra = """"kind":"ANTICIPO"""",
            )
        val advance = c.issued(advanceBody)
        val line = c.line(c.service, 1_000, 22_400)
        val applying = c.issued(c.body(listOf(line), extra = """"advanceApplications":[{"advanceSaleId":"$advance","amount":5000}]"""))
        val plain = c.issued(c.body(listOf(line)))
        // A mixed sale applying it: cash on line 1, card on line 2, the advances' debit on line 3.
        val mixed =
            c.issued(
                c.cash(
                    listOf(line),
                    customer = c.credit,
                    extra =
                        """"advanceApplications":[{"advanceSaleId":"$advance","amount":1000}],""" +
                            """"receivedIn":{"kind":"MIXED","cashAmount":10000,"cardAmount":11400,"reference":"VOU-81"}""",
                ),
            )
        val other = c.customer()
        val otherAdvance =
            c.issued(
                c.body(listOf("""{"description":"Anticipo","amount":11200}"""), other, "CONTADO", extra = """"kind":"ANTICIPO""""),
            )

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }

        fun columns(table: String): List<String> =
            c
                .query(
                    "SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = ? " +
                        "AND is_generated = 'NEVER' ORDER BY ordinal_position",
                    table,
                ).map { it["column_name"] as String }

        val saleColumns =
            columns("sale") -
                setOf(
                    "status",
                    "fel_status",
                    "fel_uuid",
                    "fel_series",
                    "fel_number",
                    "fel_certified_at",
                    "fel_reject_code",
                    "fel_cancel_refusal_code",
                    "fel_cancelled_at",
                    "void_reason",
                    "void_requested_at",
                    "void_requested_by",
                    "voided_at",
                    "voided_by",
                    "book_date",
                    "created_at",
                    "updated_at",
                    "version",
                    "cost_entry_id",
                )
        val lineColumns = columns("sale_line") - setOf("created_at")
        val entryColumns =
            columns("journal_entry") -
                setOf("reversal_of", "reversed_by", "void_reason", "counterpart_date", "version")
        val entryLineColumns = columns("journal_entry_line") - setOf("id", "created_at")

        /** The column list and its select list with [overrides] in place of the columns they name. */
        fun copy(
            names: List<String>,
            overrides: Map<String, String>,
        ) = names.joinToString(", ") to names.joinToString(", ") { overrides[it] ?: it }

        /** The main entry of [source] copied for the sale [sale] numbered [number]: [edits] by line number, [extra] lines added. */
        fun entry(
            source: String,
            sale: UUID,
            number: String,
            edits: Map<Int, Pair<Long, Long>> = emptyMap(),
            extra: List<Pair<Long, Long>> = emptyList(),
            totalDelta: Long = 0,
            nth: Int = 1,
        ): Pair<UUID, Array<String>> {
            val original = c.entries(source).single { it["document_purpose"] == "MAIN" }["id"]
            val id = UUID.randomUUID()
            val ve = (c.counter("VE") ?: 0) + nth
            val lineCount = c.entryLines(original).size
            val (headCols, headSel) =
                copy(
                    entryColumns,
                    mapOf(
                        "id" to "'$id'",
                        "number" to "'VE-$year-${"%06d".format(ve)}'",
                        "document_id" to "'$sale'",
                        "reference" to "'$number'",
                        "total" to "total + $totalDelta",
                        "line_count" to "line_count + ${extra.size}",
                    ),
                )
            val debitEdit = edits.entries.joinToString(" ") { (n, d) -> "WHEN $n THEN debit + ${d.first}" }
            val creditEdit = edits.entries.joinToString(" ") { (n, d) -> "WHEN $n THEN credit + ${d.second}" }
            val (lineCols, lineSel) =
                copy(
                    entryLineColumns,
                    mapOf(
                        "entry_id" to "'$id'",
                        "debit" to if (edits.isEmpty()) "debit" else "CASE line_no $debitEdit ELSE debit END",
                        "credit" to if (edits.isEmpty()) "credit" else "CASE line_no $creditEdit ELSE credit END",
                    ),
                )
            val extras =
                extra.mapIndexed { i, (debit, credit) ->
                    "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id) VALUES ('$t', " +
                        "'$id', ${lineCount + i + 1}, '${c.account(Codes.SALES_SIBLING)}', $debit, $credit, '${c.b1}')"
                }
            return id to
                (
                    arrayOf(
                        "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'VE' AND year = $year",
                        "INSERT INTO journal_entry ($headCols) SELECT $headSel FROM journal_entry WHERE id = '$original'",
                        "INSERT INTO journal_entry_line ($lineCols) SELECT $lineSel FROM journal_entry_line WHERE entry_id = '$original'",
                    ) + extras
                )
        }

        /**
         * A copy of [source] with its lines, applications and outbox row as a new sale, column expressions replaced; its entry a copy
         * of the source's own ([entryEdits], [extraLines], [totalDelta]) unless [entryId] names another.
         */
        fun forge(
            source: String,
            header: Map<String, String> = emptyMap(),
            line: Map<String, String> = emptyMap(),
            application: Map<String, String> = emptyMap(),
            entryId: UUID? = null,
            entryEdits: Map<Int, Pair<Long, Long>> = emptyMap(),
            extraLines: List<Pair<Long, Long>> = emptyList(),
            totalDelta: Long = 0,
            nth: Int = 1,
        ): Array<String> {
            val id = UUID.randomUUID()
            val number = "VTA-$year-9${(10_000..99_999).random()}"
            val (entry, entrySql) =
                if (entryId != null) entryId to emptyArray() else entry(source, id, number, entryEdits, extraLines, totalDelta, nth)
            val (saleCols, saleSel) = copy(saleColumns, header + mapOf("id" to "'$id'", "number" to "'$number'", "entry_id" to "'$entry'"))
            val (lineCols, lineSel) = copy(lineColumns, line + mapOf("sale_id" to "'$id'"))
            return entrySql +
                arrayOf(
                    "INSERT INTO sale ($saleCols) SELECT $saleSel FROM sale WHERE id = '$source'",
                    "INSERT INTO sale_line ($lineCols) SELECT $lineSel FROM sale_line WHERE sale_id = '$source'",
                    "INSERT INTO sale_advance_application (tenant_id, sale_id, line_no, advance_sale_id, amount, base, vat) " +
                        "SELECT tenant_id, '$id', ${application["line_no"] ?: "line_no"}, " +
                        "${application["advance_sale_id"] ?: "advance_sale_id"}, ${application["amount"] ?: "amount"}, " +
                        "${application["base"] ?: "base"}, ${application["vat"] ?: "vat"} " +
                        "FROM sale_advance_application WHERE sale_id = '$source'",
                    "INSERT INTO sale_fel_outbox (id, tenant_id, sale_id, action, next_attempt_at, created_at) " +
                        "VALUES ('${UUID.randomUUID()}', '$t', '$id', 'CERTIFY', now(), now())",
                )
        }

        // The control: an exact copy of each passes, so every refusal below is its own clause's.
        // (each run to its deferred checks and rolled back by a division by zero).
        for (source in listOf(advance, applying, mixed)) {
            val error = c.ownerError(*forge(source), "SET CONSTRAINTS ALL IMMEDIATE", "SELECT 1 / 0")
            assertTrue(error.orEmpty().contains("division by zero"), error)
        }
        val unclaimed = UUID.fromString(c.entries(plain).single()["id"].toString())

        // The sale's checks (immediate; a check constraint is tested in name order).
        refused(*forge(advance, header = mapOf("kind" to "'OTRO'")), expect = "sale_kind_ck")
        refused(*forge(applying, header = mapOf("advance_base" to "advance_applied + 1")), expect = "sale_advance_amounts_ck")
        refused(*forge(advance, header = mapOf("line_count" to "2")), expect = "sale_advance_kind_ck")
        refused(*forge(advance, header = mapOf("discount_kind" to "'MANUAL'")), expect = "sale_advance_kind_ck")
        refused(*forge(advance, header = mapOf("asset_sale" to "true")), expect = "sale_advance_kind_ck")
        val quote = UUID.randomUUID()
        refused(
            "INSERT INTO quote (id, tenant_id, number, quote_date, validity_days, customer_id, branch_id, vat_rate_bp, vat_exempt, " +
                "subtotal, discount, total, base_total, vat_total, line_count, created_by) " +
                "SELECT '$quote', tenant_id, 'COT-$year-000081', sale_date, 30, customer_id, branch_id, 1200, false, total, 0, total, " +
                "base_total, vat_total, 1, created_by FROM sale " +
                "WHERE id = '$advance'",
            *forge(advance, header = mapOf("quote_id" to "'$quote'")),
            expect = "sale_advance_kind_ck",
        )
        // Unreachable arms, kept as defence: an advance's `condition` (sale_insert_check refuses a credit sale without terms first),
        // its `advance_applied` (sale_advance_applied_ck sorts before it), and sale_advance_holds' kind (applications_agree first).
        refused(*forge(applying, header = mapOf("kind" to "'ANTICIPO'")), expect = "sale_advance_applied_ck")
        refused(*forge(applying, header = mapOf("asset_sale" to "true")), expect = "sale_advance_applied_ck")
        refused(*forge(applying, header = mapOf("total" to "total + 1")), expect = "sale_totals_ck")
        // The line's checks.
        refused(*forge(applying, line = mapOf("advance_base" to "advance_share + 1")), expect = "sale_line_advance_amounts_ck")
        refused(*forge(applying, line = mapOf("advance_share" to "advance_share + 1")), expect = "sale_line_split_ck")
        refused(*forge(applying, line = mapOf("product_kind" to "'OTRO'")), expect = "sale_line_product_kind_ck")
        refused(*forge(advance, line = mapOf("product_id" to "'${c.service}'")), expect = "sale_line_asset_ck")
        refused(*forge(advance, line = mapOf("quantity" to "2000")), expect = "sale_line_advance_ck")
        refused(*forge(advance, line = mapOf("advance_share" to "1")), expect = "sale_line_advance_ck")
        // sale_lines_agree: the advance sums, and the ANTICIPO line both ways.
        refused(*forge(applying, line = mapOf("advance_base" to "advance_base + 1")), expect = "its totals are not its lines' sums")
        refused(*forge(advance, header = mapOf("kind" to "'VENTA'")), expect = "an advance has one ANTICIPO line")
        refused(
            *forge(advance, line = mapOf("product_kind" to "'SERVICIO'", "product_id" to "'${c.service}'")),
            expect = "an advance has one ANTICIPO line",
        )
        // sale_insert_check: the line after the money's on the role's account.
        refused(*forge(advance, entryId = unclaimed), expect = "the account the CUSTOMER_ADVANCES role names after the money's lines")
        refused(*forge(applying, entryId = unclaimed), expect = "the account the CUSTOMER_ADVANCES role names after the money's lines")
        // sale_entry_agrees: the entry's total counts the applied base; the advances' line, each arm.
        refused(*forge(applying, extraLines = listOf(1L to 0L, 0L to 1L), totalDelta = 1), expect = "of its date and total")
        refused(
            *forge(applying, entryEdits = mapOf(2 to (-1L to 0L)), extraLines = listOf(1L to 0L)),
            expect = "its entry debits the base of the advances it applies",
        )
        refused(
            *forge(advance, entryEdits = mapOf(2 to (0L to -1L)), extraLines = listOf(0L to 1L)),
            expect = "or an advance credits its base",
        )
        // A mixed sale's advances line is its line 3.
        refused(
            *forge(mixed, entryEdits = mapOf(3 to (-1L to 0L)), extraLines = listOf(1L to 0L)),
            expect = "its entry debits the base of the advances it applies",
        )
        // The application's own checks.
        refused(*forge(applying, application = mapOf("vat" to "vat + 1")), expect = "sale_advance_application_split_ck")
        refused(*forge(applying, application = mapOf("line_no" to "11")), expect = "sale_advance_application_line_no_ck")
        refused(
            *forge(applying, application = mapOf("amount" to "0", "base" to "0", "vat" to "0")),
            expect = "sale_advance_application_amount_ck",
        )
        refused(
            *forge(applying, application = mapOf("base" to "-1", "vat" to "amount + 1")),
            expect = "sale_advance_application_base_ck",
        )
        refused(
            *forge(applying, application = mapOf("vat" to "-1", "base" to "amount + 1")),
            expect = "sale_advance_application_vat_ck",
        )
        refused(
            "INSERT INTO sale_advance_application (tenant_id, sale_id, line_no, advance_sale_id, amount, base, vat) " +
                "VALUES ('$t', '$applying', 2, '$applying', 1, 1, 0)",
            expect = "sale_advance_application_self_ck",
        )
        refused(
            "INSERT INTO sale_advance_application (tenant_id, sale_id, line_no, advance_sale_id, amount, base, vat) " +
                "VALUES ('$t', '$applying', 2, '$advance', 1, 1, 0)",
            expect = "sale_advance_application_advance_uq",
        )
        refused("UPDATE sale_advance_application SET amount = amount WHERE sale_id = '$applying'", expect = "written once with its sale")
        refused("DELETE FROM sale_advance_application WHERE sale_id = '$applying'", expect = "written once with its sale")
        refused("TRUNCATE sale_advance_application", expect = "never truncated")
        // sale_advance_applications_agree: numbered and summed as the header; an advance of its own customer, not later.
        refused(
            "INSERT INTO sale_advance_application (tenant_id, sale_id, line_no, advance_sale_id, amount, base, vat) " +
                "VALUES ('$t', '$applying', 2, '$otherAdvance', 1, 1, 0)",
            expect = "its advance applications, numbered up to",
        )
        refused(*forge(applying, application = mapOf("line_no" to "2")), expect = "its advance applications, numbered up to")
        refused(
            *forge(applying, application = mapOf("advance_sale_id" to "'$otherAdvance'")),
            expect = "it applies only advances of its own customer dated on or before it",
        )
        refused(
            *forge(applying, application = mapOf("advance_sale_id" to "'$plain'")),
            expect = "it applies only advances of its own customer dated on or before it",
        )
        // sale_advance_holds: a live application only of a certified advance; never above its total.
        refused(
            "UPDATE sale SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
                "void_requested_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$advance'",
            expect = "only a certified advance is, and it is not voided while applied",
        )
        refused(
            "UPDATE sale SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
                "void_requested_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$advance'",
            "UPDATE sale SET status = 'ANULADA', fel_status = 'ANULADO', fel_cancelled_at = now(), voided_at = now(), " +
                "voided_by = void_requested_by, version = version + 1 WHERE id = '$advance'",
            "SET CONSTRAINTS ALL IMMEDIATE",
            expect = "only a certified advance is, and it is not voided while applied",
        )
        refused(*(forge(applying) + forge(applying, nth = 2)), expect = "its live applications take")
        // Nothing changed.
        assertEquals("CERTIFICADO", c.felStatus(advance))
        assertEquals(5_200, c.sale(advance).read<Number>("$.advanceBalance").toInt())
        assertEquals(
            listOf(false, false),
            c
                .query(
                    "SELECT has_table_privilege('bba_app', 'sale_advance_application', 'UPDATE') AS u, " +
                        "has_table_privilege('bba_app', 'sale_advance_application', 'DELETE') AS d",
                ).single()
                .let { listOf(it["u"], it["d"]) },
        )
    }

    private companion object {
        const val ADVANCES = "211020101"
    }
}
