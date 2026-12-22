package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-INV-019..021: the opening loads, their list, page and record (slice 12f; BR-INV-021, BR-INV-015, ADR-0016 amendment 4). */
class StockOpeningApiTest : AbstractApiTest() {
    private fun company(inventoryRole: Boolean = true) =
        OpeningCompany({ tenant, permissions -> signedIn(tenant, *permissions) }, inventoryRole)

    @Test
    fun `TC-INV-021-01 record a load of two lines`() {
        val c = company()
        val node = c.node("AB", "113010101")
        val onNode = c.product(""""classId":"$node"""")
        val onRole = c.product()
        val cut = c.today.minusDays(5)
        val answer =
            c
                .record(
                    c.body(listOf(Triple(onNode, 10_000L, 125_000L), Triple(onRole, 2_500L, 30_001L)), cutDate = cut, source = "CSV"),
                ).andExpect(status().isCreated)
                .andExpect(jsonPath("$.number").value("INI-${cut.year}-000001"))
                .andExpect(jsonPath("$.status").value("CONTABILIZADA"))
                .andExpect(jsonPath("$.source").value("CSV"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.lineCount").value(2))
                .andExpect(jsonPath("$.total").value(155_001))
                .andExpect(jsonPath("$.counterAccount.code").value("311010101"))
                .andExpect(jsonPath("$.lines[0].product.id").value(onNode))
                .andExpect(jsonPath("$.lines[0].unitCost").value(12_500))
                .andExpect(jsonPath("$.lines[1].unitCost").value(12_000))
                .andExpect(jsonPath("$.entry.status").value("POSTED"))
        val id = answer.read<String>("$.id")
        assertEquals("/api/v1/stock-openings/$id", answer.andReturn().response.getHeader("Location"))
        assertEquals("\"1\"", answer.andReturn().response.getHeader("ETag"))

        // The entry: AP, origin INVENTORY, the cut date; line n debits line n's product's account, the last credits the counter.
        val entry = c.rows("SELECT * FROM journal_entry WHERE document_id = ?", UUID.fromString(id)).single()
        assertEquals("AP", entry["type"])
        assertEquals("INVENTORY", entry["origin"])
        assertEquals("STOCK_OPENING", entry["document_type"])
        assertEquals(cut.toString(), entry["entry_date"].toString())
        assertEquals("INI-${cut.year}-000001", entry["reference"])
        assertEquals(answer.read<String>("$.entry.number"), entry["number"])
        val lines =
            c.rows(
                "SELECT l.line_no, a.code, l.debit, l.credit, l.branch_id, l.cost_center_id, l.business_line_id " +
                    "FROM journal_entry_line l JOIN account a ON a.id = l.account_id WHERE l.entry_id = ? ORDER BY l.line_no",
                entry["id"],
            )
        assertEquals(listOf("113010101", "113010201", "311010101"), lines.map { it["code"] })
        assertEquals(listOf(125_000L, 30_001L, 0L), lines.map { (it["debit"] as Number).toLong() })
        assertEquals(listOf(0L, 0L, 155_001L), lines.map { (it["credit"] as Number).toLong() })
        assertEquals(listOf(c.b1, c.b1, c.b1), lines.map { it["branch_id"] })
        assertEquals(listOf(c.line, null, null), lines.map { it["business_line_id"] })

        // Two APERTURA of the load, the stock and its average, and the products' accounts fixed (BR-INV-015).
        val movements =
            c.rows(
                "SELECT product_id, kind, movement_date, quantity_in, value_in, document_number FROM stock_movement " +
                    "WHERE document_type = 'STOCK_OPENING' AND document_id = ? ORDER BY product_id",
                UUID.fromString(id),
            )
        assertEquals(listOf("APERTURA", "APERTURA"), movements.map { it["kind"] })
        assertTrue(movements.all { it["movement_date"].toString() == cut.toString() && it["document_number"] == "INI-${cut.year}-000001" })
        assertEquals(
            mapOf(onNode to 125_000L, onRole to 30_001L),
            movements.associate { it["product_id"].toString() to (it["value_in"] as Number).toLong() },
        )
        c.admin
            .get("/api/v1/products/$onNode")
            .andExpect(jsonPath("$.stock[0].quantity").value(10_000))
            .andExpect(jsonPath("$.stock[0].averageCost").value(12_500))
        assertEquals(
            listOf(c.account("113010101"), c.account("113010201")),
            listOf(onNode, onRole).map {
                c.rows("SELECT inventory_account_id FROM product WHERE id = ?", UUID.fromString(it)).single()["inventory_account_id"]
            },
        )

        val event = auditEvents(c.tenant, "stock_opening.create").single()
        assertEquals(UUID.fromString(id), event.entityId)
        assertEquals("INFO", event.severity)
        assertTrue(event.after!!.contains("\"total\": 155001"), event.after)
        assertTrue(event.after!!.contains("\"source\": \"CSV\""), event.after)

        // The page answers the same load.
        c.admin
            .get("$OPENINGS/$id")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.lines.length()").value(2))
            .andExpect(jsonPath("$.lines[1].product.id").value(onRole))
            .andExpect(jsonPath("$.createdBy.id").exists())
    }

    @Test
    fun `TC-INV-021-02 every field error in one answer`() {
        val c = company()
        val p = c.product()

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) {
            val answer = c.record(body).expectError(400, "VALIDATION_FAILED")
            assertEquals(expected.toSet(), answer.fieldNames().zip(answer.fieldCodes()).toSet())
        }
        refused(c.body(emptyList()), "lines" to "OUT_OF_RANGE")
        refused(c.body(List(500) { Triple(UUID.randomUUID().toString(), 1L, 1L) }), "lines" to "OUT_OF_RANGE")
        refused(
            c.body(listOf(Triple(p, 0L, 100L), Triple(p, 1_000L, -1L)), cutDate = c.today.plusDays(1), source = "X"),
            "lines[0].quantity" to "OUT_OF_RANGE",
            "lines[1].value" to "OUT_OF_RANGE",
            "lines[1].productId" to "NOT_UNIQUE",
            "cutDate" to "OUT_OF_RANGE",
            "source" to "NOT_ALLOWED_VALUE",
        )
        refused(
            """{"cutDate":"2026-13-01","counterAccountId":"x","lines":[{"productId":"$p","quantity":"1","value":1}],"extra":1}""",
            "branchId" to "REQUIRED",
            "cutDate" to "INVALID_FORMAT",
            "counterAccountId" to "INVALID_FORMAT",
            "lines[0].quantity" to "INVALID_FORMAT",
            "extra" to "UNKNOWN_FIELD",
        )
        assertEquals(0, c.count("SELECT count(*) FROM stock_opening"))
    }

    @Test
    fun `TC-INV-021-03 the branch, the cost centre and the products must be usable`() {
        val c = company()
        val good = c.product()
        val service = c.product(""""kind":"SERVICIO","category":"Servicios"""")
        val inactive = c.product()
        c.admin.patch("/api/v1/products/$inactive", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        val foreign = company().product()
        val closedBranch = TestDimensions.branch(c.tenant, TestDimensions.region(c.tenant, "02"), "0201")
        TestDimensions.setActive(c.tenant, "branch", closedBranch, false)
        val closedCentre = TestDimensions.costCenter(c.tenant, "02", active = false)

        c
            .record(c.body(listOf(Triple(good, 1_000L, 100L)), branch = closedBranch, costCenter = closedCentre))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("branchId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_INACTIVE"))
            .andExpect(jsonPath("$.fieldErrors[1].field").value("costCenterId"))
            .andExpect(jsonPath("$.fieldErrors[1].code").value("REFERENCE_INACTIVE"))
        c
            .record(c.body(listOf(Triple(good, 1_000L, 100L)), costCenter = UUID.randomUUID()))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("costCenterId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        val answer =
            c
                .record(
                    c.body(
                        listOf(
                            Triple(good, 1_000L, 100L),
                            Triple(service, 1_000L, 100L),
                            Triple(inactive, 1_000L, 100L),
                            Triple(foreign, 1_000L, 100L),
                        ),
                    ),
                ).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("lines[1].productId", "lines[2].productId", "lines[3].productId"), answer.fieldNames())
        assertEquals(listOf("REFERENCE_NOT_ALLOWED", "REFERENCE_INACTIVE", "REFERENCE_NOT_FOUND"), answer.fieldCodes())
        // Nothing was written, not even the good product's account.
        assertNull(c.rows("SELECT inventory_account_id FROM product WHERE id = ?", UUID.fromString(good)).single()["inventory_account_id"])

        // With an active cost centre the load carries it on every line.
        val id =
            c
                .record(c.body(listOf(Triple(good, 1_000L, 100L)), costCenter = c.costCenter))
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.costCenter.code").value("01"))
                .read<String>("$.entry.id")
        assertEquals(
            listOf(c.costCenter, c.costCenter),
            c.rows("SELECT cost_center_id FROM journal_entry_line WHERE entry_id = ? ORDER BY line_no", UUID.fromString(id)).map {
                it["cost_center_id"]
            },
        )
    }

    @Test
    fun `TC-INV-021-04 the counter account is an active equity posting account no role or bank names`() {
        val c = company()
        val p = c.product()
        c.role("CASH_DIFFERENCE", "311030102")
        c.owner("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE id = '${c.account("311050101")}'")
        c.owner(
            "INSERT INTO bank_account (tenant_id, name, bank_name, account_type, account_number, ledger_account_id) VALUES " +
                "('${c.tenant}', 'G&T', 'G&T Continental', 'MONETARIA', '1', '${c.account("111020104")}')",
        )

        fun refused(
            code: String,
            expected: String,
        ) = c
            .record(c.body(listOf(Triple(p, 1_000L, 100L)), counter = code))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("counterAccountId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value(expected))
        refused("3110101", "REFERENCE_NOT_ALLOWED") // a group account
        refused("113010101", "REFERENCE_NOT_ALLOWED") // an asset account
        refused("311030102", "REFERENCE_NOT_ALLOWED") // an equity account a system role names
        refused("111020104", "REFERENCE_NOT_ALLOWED") // a bank account's ledger account (an asset, refused by its family first)
        refused("311050101", "REFERENCE_INACTIVE")
        c
            .record("""{"branchId":"${c.b1}","cutDate":"${c.today}","counterAccountId":"${UUID.randomUUID()}","lines":[]}""")
            .expectError(400, "VALIDATION_FAILED")
        c
            .record(c.body(listOf(Triple(p, 1_000L, 100L))).replace(c.account("311010101").toString(), UUID.randomUUID().toString()))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        assertEquals(0, c.count("SELECT count(*) FROM stock_opening"))
    }

    @Test
    fun `TC-INV-021-05 a product with movements at the branch is refused`() {
        val c = company()
        val approver = signedIn(c.tenant, TRANSFER_READ, TRANSFER_APPROVE)
        val clean = c.product()
        val seeded = c.product()
        val moved = c.product()
        c.seeded(seeded, c.b1)
        c.seeded(moved, c.b2)
        val transfer =
            c.admin
                .post(
                    "/api/v1/stock-transfers",
                    """{"originBranchId":"${c.b2}","destinationBranchId":"${c.b1}","lines":[{"productId":"$moved","quantity":1000}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        approver.post("/api/v1/stock-transfers/$transfer/approve", null, ifMatch(1)).andExpect(status().isOk)

        c
            .record(c.body(listOf(Triple(clean, 1_000L, 100L), Triple(moved, 1_000L, 100L), Triple(seeded, 1_000L, 100L))))
            .expectError(409, "INV_OPENING_HAS_MOVEMENTS")
            .andExpect(jsonPath("$.params.line").value(2))
            .andExpect(
                jsonPath(
                    "$.params.product",
                ).value(c.rows("SELECT code FROM product WHERE id = ?", UUID.fromString(moved)).single()["code"]),
            )
        c
            .record(c.body(listOf(Triple(seeded, 1_000L, 100L))))
            .expectError(409, "INV_OPENING_HAS_MOVEMENTS")
            .andExpect(jsonPath("$.params.line").value(1))
        // Nothing written, no number used; another branch is free.
        assertEquals(0, c.count("SELECT count(*) FROM stock_opening"))
        assertEquals(0, c.count("SELECT count(*) FROM journal_entry"))
        val cut = c.today.minusDays(5)
        c
            .record(c.body(listOf(Triple(clean, 1_000L, 100L), Triple(seeded, 1_000L, 100L)), branch = c.b2))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.number").value("INI-${cut.year}-000001"))
    }

    @Test
    fun `TC-INV-021-07 a product with no inventory account anywhere is refused`() {
        val c = company(inventoryRole = false)
        val p = c.product()
        c
            .record(c.body(listOf(Triple(p, 1_000L, 100L))))
            .expectError(422, "INV_INVENTORY_ACCOUNT_MISSING")
            .andExpect(
                jsonPath("$.params.product").value(c.rows("SELECT code FROM product WHERE id = ?", UUID.fromString(p)).single()["code"]),
            )
        assertEquals(0, c.count("SELECT count(*) FROM stock_opening"))
    }

    @Test
    fun `TC-INV-021-08 the ledger's refusals pass through and nothing is written`() {
        val c = company()
        val p = c.product()
        val cut = c.today.minusDays(5)
        c.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE year = ${cut.year} AND month = ${cut.monthValue}",
        )
        c
            .record(c.body(listOf(Triple(p, 1_000L, 100L)), cutDate = cut))
            .expectError(409, "JRN_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.year").value(cut.year))
            .andExpect(jsonPath("$.params.month").value(cut.monthValue))
        assertEquals(0, c.count("SELECT count(*) FROM stock_opening"))
        assertNull(c.rows("SELECT inventory_account_id FROM product WHERE id = ?", UUID.fromString(p)).single()["inventory_account_id"])

        val d = company()
        val q = d.product()
        d.owner("UPDATE account SET require_project = true, version = version + 1 WHERE id = '${d.account("311010101")}'")
        d
            .record(d.body(listOf(Triple(q, 1_000L, 100L), Triple(d.product(), 1_000L, 100L)), cutDate = cut))
            .expectError(422, "JRN_LINE_DIMENSION_REQUIRED")
            .andExpect(jsonPath("$.params.line").value(3))
            .andExpect(jsonPath("$.params.dimension").value("PROJECT"))
        assertEquals(0, d.count("SELECT count(*) FROM stock_opening"))
        assertEquals(0, d.count("SELECT count(*) FROM stock_movement"))
        assertNull(d.rows("SELECT inventory_account_id FROM product WHERE id = ?", UUID.fromString(q)).single()["inventory_account_id"])
    }

    @Test
    fun `TC-INV-021-09 idempotency, permission and another company's branch`() {
        val c = company()
        val p = c.product()
        val headers = key()
        val body = c.body(listOf(Triple(p, 1_000L, 100L)))
        val first = c.record(body, headers = headers).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, c.record(body, headers = headers).andExpect(status().isCreated).read<String>("$.id"))
        c.record(c.body(listOf(Triple(p, 2_000L, 100L))), headers = headers).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1, c.count("SELECT count(*) FROM stock_opening"))

        val reader = signedIn(c.tenant, STOCK_COST_READ)
        c
            .record(body, by = reader)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("stock_opening.create"))
        val other = company()
        c
            .record(c.body(listOf(Triple(c.product(), 1_000L, 100L)), branch = other.b1))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("branchId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
    }

    @Test
    fun `TC-INV-021-10 the database refuses what the service would`() {
        val c = company()
        val loaded = c.product()
        val id = c.load(listOf(Triple(loaded, 1_000L, 100L)))
        val t = c.tenant
        val user = UUID.randomUUID()
        val cut = c.today.minusDays(5)

        /**
         * A load of one line of [product] written as the application writes it: its entry AP, the load, its line, its APERTURA.
         * [total] replaces the load's total, [entryDate] the entry's date, [extraLine] adds a second line to the load alone.
         */
        fun forge(
            product: String,
            total: Long = 500,
            entryDate: java.time.LocalDate = cut,
            extraLine: Boolean = false,
        ): Array<String> {
            val opening = UUID.randomUUID()
            val entry = UUID.randomUUID()
            val number = "INI-${cut.year}-9${(10_000..99_999).random()}"
            return listOfNotNull(
                "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'AP' AND year = ${cut.year}",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, created_at, created_by, updated_at, updated_by, document_type, document_id, " +
                    "document_purpose) " +
                    "VALUES ('$entry', '$t', 'AP-${entryDate.year}-' || lpad((SELECT last_value FROM number_sequence WHERE type = 'AP' " +
                    "AND year = ${cut.year})::text, 6, '0'), 'AP', 'INVENTORY', '$entryDate', " +
                    "(SELECT id FROM accounting_period WHERE year = ${entryDate.year} AND month = ${entryDate.monthValue}), 'POSTED', " +
                    "'GTQ', 500, 2, '$number', now(), '$user', now(), '$user', 'STOCK_OPENING', '$opening', 'MAIN')",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id) " +
                    "VALUES ('$t', '$entry', 1, '${c.account("113010201")}', 500, 0, '${c.b1}')",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id) " +
                    "VALUES ('$t', '$entry', 2, '${c.account("311010101")}', 0, 500, '${c.b1}')",
                "INSERT INTO stock_opening (id, tenant_id, number, branch_id, cut_date, counter_account_id, total, line_count, source, " +
                    "entry_id, created_by, updated_by) VALUES ('$opening', '$t', '$number', '${c.b1}', '$cut', " +
                    "'${c.account("311010101")}', $total, 1, 'MANUAL', '$entry', '$user', '$user')",
                "INSERT INTO stock_opening_line (tenant_id, opening_id, line_no, product_id, quantity, value) " +
                    "VALUES ('$t', '$opening', 1, '$product', 1000, 500)",
                if (extraLine) {
                    "INSERT INTO stock_opening_line (tenant_id, opening_id, line_no, product_id, quantity, value) " +
                        "VALUES ('$t', '$opening', 2, '${c.product()}', 1000, 1)"
                } else {
                    null
                },
                "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in, " +
                    "document_type, document_id, document_number) VALUES ('$t', '$product', '${c.b1}', '$cut', 'APERTURA', 1000, 500, " +
                    "'STOCK_OPENING', '$opening', '$number')",
                "SET CONSTRAINTS ALL IMMEDIATE",
            ).toTypedArray()
        }

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val error = TestTenants.ownerAttempt(t, *sql)
            assertTrue(error.orEmpty().contains(expect), "expected «$expect», got: $error")
        }

        // The forge is what the application writes: it passes.
        assertNull(TestTenants.ownerAttempt(t, *forge(c.product())))

        refused(*forge(c.product(), total = 501), expect = "sum to its total (BR-INV-021)")
        refused(*forge(c.product(), extraLine = true), expect = "sum to its total (BR-INV-021)")
        refused(*forge(c.product(), entryDate = cut.plusDays(1)), expect = "its entry must be its own AP entry")
        // A load's line where the product already moved: the stock trigger, before anything else.
        refused(*forge(loaded), expect = "needs a product with no movement at the branch (BR-INV-021)")
        // A load is never changed, its lines never, nor deleted.
        refused(
            "UPDATE stock_opening SET total = total + 1, version = version + 1 WHERE id = '$id'",
            expect = "only change is CONTABILIZADA to ANULADA",
        )
        refused("UPDATE stock_opening_line SET value = value + 1 WHERE opening_id = '$id'", expect = "written once with its load")
        refused("DELETE FROM stock_opening_line WHERE opening_id = '$id'", expect = "written once with its load")
        assertTrue(TestTenants.ownerAttempt(t, "DELETE FROM stock_opening WHERE id = '$id'") != null)
        refused(
            "UPDATE stock_opening SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = created_by, " +
                "updated_at = now(), updated_by = created_by, version = version + 1 WHERE id = '$id'",
            expect = "whoever recorded it cannot void it (BR-APR-007)",
        )
        // A recorded load's line or movement written alone, in a later transaction: each is checked on its own.
        refused(
            "INSERT INTO stock_opening_line (tenant_id, opening_id, line_no, product_id, quantity, value) " +
                "VALUES ('$t', '$id', 2, '${c.product()}', 1000, 1)",
            "SET CONSTRAINTS ALL IMMEDIATE",
            expect = "numbered 1 to line_count",
        )
        refused(
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in, " +
                "document_type, document_id, document_number) SELECT tenant_id, '${c.product()}', branch_id, cut_date, 'APERTURA', " +
                "1000, 1, 'STOCK_OPENING', id, number FROM stock_opening WHERE id = '$id'",
            "SET CONSTRAINTS ALL IMMEDIATE",
            expect = "each line enters as one APERTURA",
        )
        refused(
            "INSERT INTO stock_opening (id, tenant_id, number, branch_id, cut_date, counter_account_id, total, line_count, source, " +
                "entry_id, created_by, updated_by) SELECT '${UUID.randomUUID()}', tenant_id, number || '9', branch_id, cut_date, " +
                "counter_account_id, total, line_count, source, '${UUID.randomUUID()}', NULL, updated_by FROM stock_opening " +
                "WHERE id = '$id'",
            expect = "names who recorded it",
        )

        // The application role writes an APERTURA only with its load (the owner's seeds keep theirs undocumented).
        val error =
            PostgresTestContainer.appConnection().use { connection ->
                connection.autoCommit = false
                try {
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                        it.setString(1, t.toString())
                        it.execute()
                    }
                    runCatching {
                        connection.createStatement().use {
                            it.execute(
                                "INSERT INTO stock_movement (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_in, " +
                                    "value_in) VALUES ('${UUID.randomUUID()}', '$t', '${c.product()}', '${c.b1}', '$cut', 'APERTURA', 1000, 1)",
                            )
                        }
                    }.exceptionOrNull()?.message
                } finally {
                    connection.rollback()
                }
            }
        assertTrue(error.orEmpty().contains("the application writes an opening only with its load"), error)
    }

    @Test
    fun `TC-INV-021-11 two loads of one product at one branch at once, one is refused`() {
        val c = company()
        val p = c.product()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val answers =
                listOf(c.admin, c.other)
                    .map { by ->
                        pool.submit<Int> {
                            start.await()
                            c
                                .record(c.body(listOf(Triple(p, 1_000L, 100L))), by = by)
                                .andReturn()
                                .response.status
                        }
                    }.also { start.countDown() }
                    .map { it.get(60, TimeUnit.SECONDS) }
            assertEquals(listOf(201, 409), answers.sorted())
        } finally {
            pool.shutdownNow()
        }
        assertEquals(1, c.count("SELECT count(*) FROM stock_movement WHERE kind = 'APERTURA'"))
        assertEquals(1, c.count("SELECT count(*) FROM stock_opening"))
    }

    @Test
    fun `TC-INV-019-02 an invalid sort, no permission, another company's loads`() {
        val c = company()
        c.load(listOf(Triple(c.product(), 1_000L, 100L)))
        val other = company()
        other.load(listOf(Triple(other.product(), 1_000L, 100L)))
        c.admin.get(OPENINGS, "sort" to "total").expectError(400, "SORT_FIELD_INVALID")
        c.admin.get(OPENINGS, "status" to "X").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get(OPENINGS, "from" to "2026-12-02", "to" to "2026-12-01").expectError(400, "QUERY_PARAM_INVALID")
        signedIn(c.tenant, STOCK_READ)
            .get(OPENINGS)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("stock_cost.read"))
        c.admin
            .get(OPENINGS)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(1))
    }

    @Test
    fun `TC-INV-020-02 another company's load, no permission`() {
        val c = company()
        val other = company()
        val foreign = other.load(listOf(Triple(other.product(), 1_000L, 100L)))
        val own = c.load(listOf(Triple(c.product(), 1_000L, 100L)))
        c.admin.get("$OPENINGS/$foreign").expectError(404, "RESOURCE_NOT_FOUND")
        c.admin.get("$OPENINGS/not-an-id").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(c.tenant, STOCK_READ).get("$OPENINGS/$own").expectError(403, "AUTH_FORBIDDEN")
    }
}
