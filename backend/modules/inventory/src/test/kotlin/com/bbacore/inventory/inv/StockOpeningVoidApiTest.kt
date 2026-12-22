package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-INV-022, the void of an opening load (slice 12f stage 3; BR-INV-022, BR-APR-007, BR-JRN-014), and the cases of UC-INV-019,
 * UC-INV-020 and UC-INV-021 that need a voided load.
 */
class StockOpeningVoidApiTest : AbstractApiTest() {
    private fun company() = OpeningCompany({ tenant, permissions -> signedIn(tenant, *permissions) })

    private fun OpeningCompany.void(
        id: String,
        reason: String = "Conteo equivocado",
        by: TestClient = other,
        version: Any = 1,
    ) = by.post("$OPENINGS/$id/void", """{"reason":"$reason"}""", ifMatch(version))

    private fun OpeningCompany.code(product: String): String =
        rows("SELECT code FROM product WHERE id = ?", UUID.fromString(product)).single()["code"] as String

    @Test
    fun `TC-INV-022-01 another person voids a load`() {
        val c = company()
        val p1 = c.product()
        val p2 = c.product()
        val cut = c.today.minusDays(5)
        val id = c.load(listOf(Triple(p1, 10_000L, 125_000L), Triple(p2, 2_500L, 30_001L)), cutDate = cut)
        val answer =
            c
                .void(id)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("ANULADA"))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.voidReason").value("Conteo equivocado"))
                .andExpect(jsonPath("$.voidedBy.id").exists())
                .andExpect(jsonPath("$.voidedAt").exists())
                .andExpect(jsonPath("$.entry.status").value("VOIDED"))
        assertEquals("\"2\"", answer.andReturn().response.getHeader("ETag"))
        val reversal = answer.read<String>("$.entry.reversalNumber")
        assertTrue(reversal.startsWith("RV-${cut.year}-"), reversal)
        val entry = c.rows("SELECT entry_date FROM journal_entry WHERE number = ?", reversal).single()
        assertEquals(cut.toString(), entry["entry_date"].toString())

        // Two exits dated the cut date at the lines' values; the stock back to nothing.
        val exits =
            c.rows(
                "SELECT product_id, movement_date, quantity_out, value_out, balance_quantity, balance_value FROM stock_movement " +
                    "WHERE kind = 'ANULACION_APERTURA' AND document_id = ? ORDER BY product_id",
                UUID.fromString(id),
            )
        assertEquals(2, exits.size)
        assertTrue(exits.all { it["movement_date"].toString() == cut.toString() })
        assertEquals(
            mapOf(p1 to 125_000L, p2 to 30_001L),
            exits.associate { it["product_id"].toString() to (it["value_out"] as Number).toLong() },
        )
        assertTrue(exits.all { (it["balance_quantity"] as Number).toLong() == 0L && (it["balance_value"] as Number).toLong() == 0L })

        // The kardex names the load on both movements (UC-INV-003); the entry names its document (UC-JRN-003).
        val kardex = c.admin.get("/api/v1/products/$p1/movements", "branchId" to c.b1.toString()).andExpect(status().isOk)
        assertEquals(setOf("APERTURA", "ANULACION_APERTURA"), kardex.read<List<String>>("$.items[*].kind").toSet())
        assertEquals(listOf("STOCK_OPENING", "STOCK_OPENING"), kardex.read<List<String>>("$.items[*].documentType"))
        val number = c.admin.get("$OPENINGS/$id").read<String>("$.number")
        assertEquals(listOf(number, number), kardex.read<List<String>>("$.items[*].documentNumber"))
        val entryId = c.admin.get("$OPENINGS/$id").read<String>("$.entry.id")
        c.admin
            .get("/api/v1/journal-entries/$entryId")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.document.type").value("STOCK_OPENING"))
            .andExpect(jsonPath("$.document.id").value(id))
            .andExpect(jsonPath("$.status").value("VOIDED"))

        val event = auditEvents(c.tenant, "stock_opening.void").single()
        assertEquals(UUID.fromString(id), event.entityId)
        assertTrue(event.after!!.contains(reversal), event.after)
        assertTrue(event.after!!.contains("Conteo equivocado"), event.after)
    }

    @Test
    fun `TC-INV-022-02 the recorder cannot void it, nor anyone twice`() {
        val c = company()
        val id = c.load(listOf(Triple(c.product(), 1_000L, 100L)))
        c
            .void(id, by = c.admin)
            .expectError(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("STOCK_OPENING"))
        c.void(id).andExpect(status().isOk)
        c
            .void(id, version = 2)
            .expectError(409, "INV_OPENING_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("ANULADA"))
    }

    @Test
    fun `TC-INV-022-03 a load whose stock moved is not voided`() {
        val c = company()
        val approver = signedIn(c.tenant, TRANSFER_READ, TRANSFER_APPROVE)
        val still = c.product()
        val moved = c.product()
        val id = c.load(listOf(Triple(still, 1_000L, 100L), Triple(moved, 2_000L, 200L)))
        val transfer =
            c.admin
                .post(
                    "/api/v1/stock-transfers",
                    """{"originBranchId":"${c.b1}","destinationBranchId":"${c.b2}","lines":[{"productId":"$moved","quantity":1000}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        approver.post("/api/v1/stock-transfers/$transfer/approve", null, ifMatch(1)).andExpect(status().isOk)
        val counters = c.rows("SELECT type, last_value FROM number_sequence ORDER BY type")

        c
            .void(id)
            .expectError(409, "INV_OPENING_MOVED")
            .andExpect(jsonPath("$.params.product").value(c.code(moved)))
        // Nothing written, no reversal number used.
        assertEquals(counters, c.rows("SELECT type, last_value FROM number_sequence ORDER BY type"))
        assertEquals(0, c.count("SELECT count(*) FROM stock_movement WHERE kind = 'ANULACION_APERTURA'"))
        c.admin.get("$OPENINGS/$id").andExpect(jsonPath("$.status").value("CONTABILIZADA"))
    }

    @Test
    fun `TC-INV-022-04 the reason, the version, another company, the permission`() {
        val c = company()
        val id = c.load(listOf(Triple(c.product(), 1_000L, 100L)))
        c.other
            .post("$OPENINGS/$id/void", """{"reason":"   "}""", ifMatch(1))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        // One line: the database's check refuses a control character (stock_opening_void_ck).
        c.other
            .post("$OPENINGS/$id/void", """{"reason":"Conteo\nequivocado"}""", ifMatch(1))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        c
            .void(id, reason = "x".repeat(501))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
        c
            .void(id, version = 7)
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(1))
        c.other.post("$OPENINGS/$id/void", """{"reason":"x"}""").expectError(428, "VERSION_REQUIRED")
        val other = company()
        val foreign = other.load(listOf(Triple(other.product(), 1_000L, 100L)))
        c.void(foreign).expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(c.tenant, STOCK_COST_READ, OPENING_CREATE)
            .post("$OPENINGS/$id/void", """{"reason":"x"}""", ifMatch(1))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("stock_opening.void"))
        c.admin.get("$OPENINGS/$id").andExpect(jsonPath("$.status").value("CONTABILIZADA"))
    }

    @Test
    fun `TC-INV-022-05 the database refuses what the service would`() {
        val c = company()
        val t = c.tenant
        val cut = c.today.minusDays(5)
        val live = c.load(listOf(Triple(c.product(), 1_000L, 100L)))
        val liveProduct =
            c
                .rows(
                    "SELECT product_id FROM stock_opening_line WHERE opening_id = ?",
                    UUID.fromString(live),
                ).single()["product_id"]
        val entry = c.rows("SELECT entry_id FROM stock_opening WHERE id = ?", UUID.fromString(live)).single()["entry_id"]
        val recorder = c.rows("SELECT created_by FROM stock_opening WHERE id = ?", UUID.fromString(live)).single()["created_by"]
        val someone = UUID.randomUUID()

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val error = TestTenants.ownerAttempt(t, *sql)
            assertTrue(error.orEmpty().contains(expect), "expected «$expect», got: $error")
        }

        fun annulled(by: Any?) =
            "UPDATE stock_opening SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$by', updated_at = now(), " +
                "updated_by = '$by', version = version + 1 WHERE id = '$live'"

        /** The load's entry voided by hand, with its reversal, as the ledger writes a void. */
        fun voidedEntry(): Array<String> {
            val reversal = UUID.randomUUID()
            return arrayOf(
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$t', 'RV', ${cut.year}, 1) " +
                    "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', tenant_id, " +
                    "'RV-${cut.year}-' || lpad((SELECT last_value FROM number_sequence WHERE type = 'RV' AND year = ${cut.year})::text, " +
                    "6, '0'), 'RV', 'REVERSAL', entry_date, period_id, 'POSTED', 'GTQ', total, line_count, number, id, now(), " +
                    "'$someone', now(), '$someone' FROM journal_entry WHERE id = '$entry'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, cost_center_id, " +
                    "business_line_id, project_id) SELECT tenant_id, '$reversal', line_no, account_id, credit, debit, branch_id, " +
                    "cost_center_id, business_line_id, project_id FROM journal_entry_line WHERE entry_id = '$entry'",
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', updated_by = '$someone', " +
                    "version = version + 1 WHERE id = '$entry'",
            )
        }

        // The recorder voids it (the guard, BR-APR-007).
        refused(annulled(recorder), expect = "whoever recorded it cannot void it (BR-APR-007)")
        // An exit of a live load (the agreement at commit).
        refused(
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_out, document_type, " +
                "document_id, document_number) SELECT tenant_id, '$liveProduct', branch_id, cut_date, 'ANULACION_APERTURA', 1000, " +
                "'STOCK_OPENING', id, number FROM stock_opening WHERE id = '$live'",
            "SET CONSTRAINTS ALL IMMEDIATE",
            expect = "a voided load, and only a voided one",
        )
        // An exit that does not mirror its APERTURA (the trigger).
        refused(
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_out, document_type, " +
                "document_id, document_number) SELECT tenant_id, '$liveProduct', branch_id, cut_date, 'ANULACION_APERTURA', 500, " +
                "'STOCK_OPENING', id, number FROM stock_opening WHERE id = '$live'",
            expect = "mirrors its load's APERTURA",
        )
        // A load set ANULADA while its entry stays posted; one whose entry is voided but whose stock stays.
        refused(annulled(someone), "SET CONSTRAINTS ALL IMMEDIATE", expect = "posted while live and voided once annulled")
        refused(*voidedEntry(), annulled(someone), "SET CONSTRAINTS ALL IMMEDIATE", expect = "a voided load, and only a voided one")
        // The load's entry voided alone (BR-JRN-014).
        refused(*voidedEntry(), "SET CONSTRAINTS ALL IMMEDIATE", expect = "posted while live and voided once annulled")
    }

    @Test
    fun `TC-INV-022-07 across a closed month a load is refused and its void is reversed today`() {
        // Slice 13b (ADR-0023 amendment 1, points 1 and 2, the user 2026-12-08): a load stays in its month and is refused once it
        // closes (BR-INV-021); a load's void whose month is closed is reversed today (BR-JRN-019), its stock leaving on its cut date.
        val c = company()
        val p1 = c.product()
        val cut = c.today.minusMonths(1).withDayOfMonth(10)
        val id = c.load(listOf(Triple(p1, 1_000L, 100L)), cutDate = cut)
        c.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE year = ${cut.year} AND month = ${cut.monthValue}",
        )
        c
            .record(c.body(listOf(Triple(c.product(), 1_000L, 100L)), cutDate = cut))
            .expectError(409, "JRN_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.month").value(cut.monthValue))
        assertEquals(1, c.count("SELECT count(*) FROM stock_opening"))

        val reversal = c.void(id).andExpect(status().isOk).read<String>("$.entry.reversalNumber")
        assertEquals(
            c.today.toString(),
            c.rows("SELECT entry_date FROM journal_entry WHERE number = ?", reversal).single()["entry_date"].toString(),
        )
        val original =
            c.rows(
                "SELECT entry_date, status FROM journal_entry WHERE document_id = ? AND origin = 'INVENTORY'",
                UUID.fromString(id),
            )
        assertEquals(listOf(cut.toString(), "VOIDED"), original.single().let { listOf(it["entry_date"].toString(), it["status"]) })
        val exit =
            c.rows("SELECT movement_date FROM stock_movement WHERE kind = 'ANULACION_APERTURA' AND document_id = ?", UUID.fromString(id))
        assertEquals(cut.toString(), exit.single()["movement_date"].toString())
    }

    @Test
    fun `TC-INV-021-06 a reload after a void is dated on or after the voided load`() {
        val c = company()
        val p = c.product()
        val fifth = c.today.minusDays(3)
        val id = c.load(listOf(Triple(p, 1_000L, 100L)), cutDate = fifth)
        c.void(id).andExpect(status().isOk)
        c
            .record(c.body(listOf(Triple(p, 2_000L, 300L)), cutDate = fifth.minusDays(2)))
            .expectError(409, "INV_MOVEMENT_BEFORE_LAST")
            .andExpect(jsonPath("$.params.product").value(c.code(p)))
            .andExpect(jsonPath("$.params.lastDate").value(fifth.toString()))
        c.record(c.body(listOf(Triple(p, 2_000L, 300L)), cutDate = fifth)).andExpect(status().isCreated)
        c.admin
            .get("/api/v1/products/$p")
            .andExpect(jsonPath("$.stock[0].quantity").value(2_000))
            .andExpect(jsonPath("$.stock[0].averageCost").value(150))
    }

    @Test
    fun `TC-INV-019-01 the default order with a tie, and each filter`() {
        val c = company()
        val day = c.today.minusDays(4)
        val older = c.today.minusDays(9)
        val a = c.load(listOf(Triple(c.product(), 1_000L, 100L)), cutDate = day)
        val b = c.load(listOf(Triple(c.product(), 1_000L, 100L)), cutDate = day, branch = c.b2)
        val v = c.load(listOf(Triple(c.product(), 1_000L, 100L)), cutDate = older)
        c.void(v).andExpect(status().isOk)
        // Cut date descending, then number descending: b (000002) before a (000001) on the same day.
        assertEquals(listOf(b, a, v), c.admin.get(OPENINGS).read<List<String>>("$.items[*].id"))

        fun ids(vararg query: Pair<String, String>): List<String> = c.admin.get(OPENINGS, *query).read("$.items[*].id")
        assertEquals(listOf(v, a, b), ids("sort" to "cutDate,number"))
        assertEquals(listOf(v), ids("status" to "ANULADA"))
        assertEquals(listOf(b, a), ids("status" to "CONTABILIZADA"))
        assertEquals(listOf(b), ids("branchId" to c.b2.toString()))
        assertEquals(listOf(v), ids("to" to older.toString()))
        assertEquals(listOf(b, a), ids("from" to day.toString(), "to" to day.toString()))
        c.admin
            .get(OPENINGS, "size" to "1")
            .andExpect(jsonPath("$.page.hasNext").value(true))
            .andExpect(jsonPath("$.items[0].branch.code").value("0102"))
            .andExpect(jsonPath("$.items[0].counterAccount.code").value("311010101"))
            .andExpect(jsonPath("$.items[0].status").value("CONTABILIZADA"))
            .andExpect(jsonPath("$.items[0].createdBy.id").exists())
    }

    @Test
    fun `TC-INV-020-01 a load and a voided one`() {
        val c = company()
        val p1 = c.product()
        val p2 = c.product()
        val id = c.load(listOf(Triple(p1, 3_000L, 1_000L), Triple(p2, 1_000L, 250L)))
        c.admin
            .get("$OPENINGS/$id")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.lines[0].lineNo").value(1))
            .andExpect(jsonPath("$.lines[0].product.code").value(c.code(p1)))
            .andExpect(jsonPath("$.lines[0].unitCost").value(333))
            .andExpect(jsonPath("$.lines[1].unitCost").value(250))
            .andExpect(jsonPath("$.entry.number").exists())
            .andExpect(jsonPath("$.entry.reversalNumber").doesNotExist())
            .andExpect(jsonPath("$.voidReason").doesNotExist())
        c.void(id, reason = "Duplicada").andExpect(status().isOk)
        c.admin
            .get("$OPENINGS/$id")
            .andExpect(jsonPath("$.status").value("ANULADA"))
            .andExpect(jsonPath("$.voidReason").value("Duplicada"))
            .andExpect(jsonPath("$.voidedBy.id").exists())
            .andExpect(jsonPath("$.entry.reversalNumber").exists())
    }
}
