package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.YearMonth
import java.util.UUID

/**
 * UC-SAL-050..056 (V270 build, track T-AR slice A2; BR-SAL-047, BR-SAL-048): the preview, the emission, RR.HH.'s return and its
 * application, with the database's guards broken as the owner role. Every associate is invented (`DEMO-T001`, `DEMO-T002`).
 */
class StoreCreditBatchApiTest : StoreCreditBatchFixture() {
    // ---- UC-SAL-050, UC-SAL-053 ---------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-050-01 the month's figures per associate, then TC-SAL-053-02 the emission keeps them`() {
        val c = twoYears()
        val f = Fixture(c)
        val preview = c.preparer().get("$batches/preview", "month" to c.month()).andExpect(status().isOk)
        preview.andExpect(jsonPath("$.canEmit").value(true))
        // DEMO-T001: Abarrotes 100000 and the first Souvenirs instalment (10000 of 4); DEMO-T002: Abarrotes 20000.
        preview.andExpect(jsonPath("$.associates[0].employeeCode").value("DEMO-T001"))
        preview.andExpect(jsonPath("$.associates[0].groceries").value(100_000))
        preview.andExpect(jsonPath("$.associates[0].souvenirs").value(10_000))
        preview.andExpect(jsonPath("$.associates[1].total").value(20_000))
        preview.andExpect(jsonPath("$.totals.total").value(130_000))

        val batch = c.emit()
        val response = c.preparer().get("$batches/$batch").andExpect(status().isOk)
        response.andExpect(jsonPath("$.status").value("EMITIDA"))
        response.andExpect(jsonPath("$.total").value(130_000))
        response.andExpect(jsonPath("$.lineCount").value(3))
        response.andExpect(jsonPath("$.associateCount").value(2))
        // The pending Souvenirs of the plan were resolved once, by the version in force (B3).
        val plan = c.query("SELECT turn, instalments, matrix_id FROM sale_store_credit WHERE sale_id = ?::uuid", f.saleOne).single()
        assertEquals(1, plan["turn"].long().toInt())
        assertEquals(4, plan["instalments"].long().toInt())
        assertNotNull(plan["matrix_id"])
        // The preview now shows the batch and no emission.
        c.preparer().get("$batches/preview", "month" to c.month()).andExpect(jsonPath("$.canEmit").value(false))
        c
            .preparer()
            .get(batches)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[0].id").value(batch))
    }

    @Test
    fun `TC-SAL-053-04 a batch is waiting, TC-SAL-053-06 nothing due, TC-SAL-053-10 permission and body`() {
        val c = twoYears()
        Fixture(c)
        c.preparer().post(batches, """{"month":"${c.month()}"}""", key()).andExpect(status().isCreated)
        c.preparer().post(batches, """{"month":"${c.month()}"}""", key()).expectError(409, "SAL_STORE_CREDIT_BATCH_PENDING")
        c.preparer().post(batches, """{"month":"2026-13"}""", key()).andExpect(status().isBadRequest)
        c.preparer().post(batches, """{"month":"${c.month()}","x":1}""", key()).andExpect(status().isBadRequest)
        c.applier().post(batches, """{"month":"${c.month()}"}""", key()).expectError(403, "AUTH_FORBIDDEN")
        val empty = twoYears()
        empty.preparer().post(batches, """{"month":"${empty.month()}"}""", key()).expectError(422, "SAL_STORE_CREDIT_NOTHING_DUE")
        assertEquals(0L, empty.query("SELECT count(*) AS n FROM store_credit_batch").single()["n"].long())
    }

    @Test
    fun `TC-SAL-053-05 a month that does not follow the last one, or is after the current one, is refused`() {
        val c = twoYears()
        Fixture(c)
        val batch = c.emit()
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        c.apply(batch, 130_000).andExpect(status().isOk)
        val current = YearMonth.from(c.today())
        for (month in listOf(current, current.minusMonths(1), current.plusMonths(1))) {
            c
                .preparer()
                .post(batches, """{"month":"$month"}""", key())
                .expectError(422, "SAL_STORE_CREDIT_MONTH_INVALID")
        }
        c.preparer().post(batches, """{"month":"$current"}""", key()).andExpect(jsonPath("$.params.last").value(current.toString()))
    }

    @Test
    fun `TC-SAL-053-08 the pending Souvenirs are resolved once by the version in force at the emission`() {
        val c = twoYears()
        c.rates(socio = 0)
        val so = c.item(40_000, c.klass("SO"))
        val socio = c.associate("DEMO-T004")
        val sale = c.sold(socio, c.line(so))
        c.withoutPayrollPlans(sale)
        assertEquals(null, c.query("SELECT instalments FROM sale_store_credit WHERE sale_id = ?::uuid", sale).single()["instalments"])
        c.matrixInForce()
        moveToMidMonth(1)
        c.preparer().get("$batches/preview", "month" to c.month()).andExpect(jsonPath("$.associates[0].souvenirs").value(10_000))
        c.emit()
        val plan = c.query("SELECT turn, instalments, matrix_id FROM sale_store_credit WHERE sale_id = ?::uuid", sale).single()
        assertEquals(1, plan["turn"].long().toInt())
        assertEquals(4, plan["instalments"].long().toInt())
        assertNotNull(plan["matrix_id"])
    }

    @Test
    fun `TC-SAL-051-01 the list and its default order, a shortfall carried to the next batch (arrears)`() {
        val c = twoYears()
        val f = Fixture(c)
        val first = c.emit()
        c.load(first, rows(Triple("DEMO-T001", 100_000, 5_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        c.apply(first, 125_000).andExpect(status().isOk)

        // The next month: the Souvenirs' shortfall of 5000 is arrears, with the second instalment of 10000.
        moveToMidMonth(1)
        val preview = c.preparer().get("$batches/preview", "month" to c.month()).andExpect(status().isOk)
        preview.andExpect(jsonPath("$.associates.length()").value(1))
        preview.andExpect(jsonPath("$.associates[0].employeeCode").value("DEMO-T001"))
        preview.andExpect(jsonPath("$.associates[0].groceries").value(0))
        preview.andExpect(jsonPath("$.associates[0].souvenirs").value(15_000))
        preview.andExpect(jsonPath("$.associates[0].arrears").value(5_000))
        val second = c.emit()
        c.load(second, rows(Triple("DEMO-T001", 0, 15_000))).andExpect(status().isOk)
        c.apply(second, 15_000, reference = "RRHH-2").andExpect(status().isOk)
        assertEquals(
            20_000L,
            c
                .query(
                    "SELECT sum(a.amount) AS n FROM store_credit_application a JOIN store_credit_batch_line l ON l.tenant_id = a.tenant_id AND l.batch_id = a.batch_id AND l.line_no = a.line_no WHERE l.customer_id = ?::uuid AND l.grp = 'SO'",
                    f.one.toString(),
                ).single()["n"]
                .long(),
        )

        val list = c.preparer().get(batches).andExpect(status().isOk)
        list.andExpect(jsonPath("$.items.length()").value(2))
        list.andExpect(jsonPath("$.items[0].id").value(second))
        list.andExpect(jsonPath("$.items[1].id").value(first))
        c.preparer().get(batches, "status" to "EMITIDA").andExpect(jsonPath("$.items.length()").value(0))
        c.preparer().get(batches, "status" to "APLICADA").andExpect(jsonPath("$.items.length()").value(2))
    }

    @Test
    fun `TC-SAL-051-02 an invalid sort, status or page size and TC-SAL-052-04 tenant isolation`() {
        val c = twoYears()
        Fixture(c)
        val batch = c.emit()
        c.preparer().get(batches, "sort" to "received").expectError(400, "SORT_FIELD_INVALID")
        c.preparer().get(batches, "status" to "X").expectError(400, "QUERY_PARAM_INVALID")
        c.preparer().get(batches, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        c.preparer().get(batches, "sort" to "total").andExpect(status().isOk)
        signedIn(c.tenant, "sale.read").get(batches).expectError(403, "AUTH_FORBIDDEN")
        val other = twoYears()
        other
            .preparer()
            .get(batches)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(0))
        other.preparer().get("$batches/$batch").expectError(404, "RESOURCE_NOT_FOUND")
        c.preparer().get("$batches/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
        c
            .preparer()
            .get("$batches/$batch")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("EMITIDA"))
    }

    // ---- UC-SAL-054 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-054-02 the workbook is byte identical every time`() {
        val c = twoYears()
        Fixture(c)
        val batch = c.emit()
        val first =
            c
                .preparer()
                .get("$batches/$batch/file")
                .andExpect(status().isOk)
                .andReturn()
                .response
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", first.contentType)
        val bytes = first.contentAsByteArray
        assertTrue(bytes.size > 100 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte())
        val second =
            c
                .preparer()
                .get("$batches/$batch/file")
                .andReturn()
                .response.contentAsByteArray
        assertTrue(bytes.contentEquals(second))
        c.applier().get("$batches/$batch/file").andExpect(status().isOk)
        signedIn(c.tenant, "sale.read").get("$batches/$batch/file").expectError(403, "AUTH_FORBIDDEN")
    }

    // ---- UC-SAL-055, UC-SAL-056 ---------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-055-01 the return and TC-SAL-056-03 the application, one receipt per associate`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        // DEMO-T001 returned short by 5000 in Souvenirs.
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 5_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        assertEquals(2L, c.batchVersion(batch))
        c.apply(batch, 125_000).andExpect(status().isOk).andExpect(jsonPath("$.status").value("APLICADA"))

        val receipts =
            c.query(
                "SELECT customer_id, amount, status, form FROM receipt WHERE store_credit_batch_id = ?::uuid ORDER BY amount",
                batch,
            )
        assertEquals(listOf(20_000L, 105_000L), receipts.map { it["amount"].long() })
        assertTrue(receipts.all { it["status"] == "CONTABILIZADO" && it["form"] == "TRANSFERENCIA" })
        // The oldest Souvenirs instalment is paid, the next stays arrears: the shortfall is not paid by anything else.
        val paid =
            c.query(
                "SELECT l.grp, l.instalment, a.amount FROM store_credit_application a JOIN store_credit_batch_line l " +
                    "ON l.tenant_id = a.tenant_id AND l.batch_id = a.batch_id AND l.line_no = a.line_no " +
                    "WHERE a.batch_id = ?::uuid AND l.customer_id = ?::uuid ORDER BY l.grp, l.instalment",
                batch,
                f.one.toString(),
            )
        assertEquals(listOf("AB" to 100_000L, "SO" to 5_000L), paid.map { it["grp"] as String to it["amount"].long() })
        assertEquals(35_000L, c.balance(f.one))
        assertEquals(0L, c.balance(f.two))
        // The batch claimed the reference once; the receipts claim nothing.
        assertEquals(
            1L,
            c.query("SELECT count(*) AS n FROM bank_reference WHERE document_type = 'STORE_CREDIT_BATCH'").single()["n"].long(),
        )
        // No second apply, no second return.
        c.apply(batch, 125_000).expectError(409, "SAL_STORE_CREDIT_STATUS_INVALID")
        c.load(batch, rows(Triple("DEMO-T001", 1, 0))).expectError(409, "SAL_STORE_CREDIT_STATUS_INVALID")
        // The next month's emission sees the paid first instalment gone and the arrears kept.
        val next = YearMonth.from(c.today()).plusMonths(1)
        c.preparer().get("$batches/preview", "month" to next.toString()).andExpect(status().isOk)
    }

    @Test
    fun `TC-SAL-055-03 every reason of a refused return`() {
        val c = twoYears()
        Fixture(c)
        val batch = c.emit()

        fun reason(
            body: String,
            reason: String,
        ) = c.load(batch, body).expectError(422, "SAL_STORE_CREDIT_RETURN_INVALID").andExpect(jsonPath("$.params.reason").value(reason))
        reason(rows(Triple("DEMO-T001", 100_001, 0)), "ABOVE_SENT")
        reason(rows(Triple("DEMO-T001", 1, 10_001)), "ABOVE_SENT")
        reason(rows(Triple("DEMO-9999", 1, 0)), "UNKNOWN")
        reason(rows(Triple("DEMO-T001", 1, 0), Triple("DEMO-T001", 1, 0)), "REPEATED")
        reason(rows(Triple("DEMO-T001", -1, 0)), "NOT_CENTS")
        c
            .load(batch, """{"batch":"${UUID.randomUUID()}","rows":[{"sap":"DEMO-T001","groceries":1,"souvenirs":0}]}""")
            .expectError(422, "SAL_STORE_CREDIT_RETURN_INVALID")
            .andExpect(jsonPath("$.params.reason").value("BATCH"))
        c
            .load(batch, """{"period":"2020-01","rows":[{"sap":"DEMO-T001","groceries":1,"souvenirs":0}]}""")
            .expectError(422, "SAL_STORE_CREDIT_RETURN_INVALID")
            .andExpect(jsonPath("$.params.reason").value("PERIOD"))
        c.load(batch, rows(Triple("DEMO-T001", 1, 0)), version = 99).expectError(412, "VERSION_CONFLICT")
        c.load(batch, rows(Triple("DEMO-T001", 1, 0)), by = c.applier()).expectError(403, "AUTH_FORBIDDEN")
        // A second return replaces the first.
        c.load(batch, rows(Triple("DEMO-T001", 5, 0))).andExpect(status().isOk)
        c.load(batch, rows(Triple("DEMO-T002", 7, 0))).andExpect(status().isOk)
        val left = c.query("SELECT groceries FROM store_credit_return_row WHERE batch_id = ?::uuid", batch)
        assertEquals(listOf(7L), left.map { it["groceries"].long() })
    }

    @Test
    fun `TC-SAL-056-05 the emitter cannot apply, whatever it holds`() {
        val c = twoYears()
        Fixture(c)
        val both = signedIn(c.tenant, "store_credit.read", "store_credit.prepare", "store_credit.post", "bank.read", "sale.read")
        val batch = c.emit(both)
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0)), by = both).andExpect(status().isOk)
        c.apply(batch, 130_000, by = both).expectError(403, "SAL_STORE_CREDIT_EMITTER_NOT_APPLY")
        assertEquals(
            0L,
            c.query("SELECT count(*) AS n FROM receipt WHERE store_credit_batch_id = ?::uuid", batch).single()["n"].long(),
        )
        // The database says the same to the owner role (R-36).
        val message =
            c.ownerError(
                "UPDATE store_credit_batch SET status = 'APLICADA', reference = 'X-1', pay_date = current_date, " +
                    "bank_account_id = '${c.bank}', received = 130000, applied_by = emitted_by, applied_at = now(), " +
                    "version = version + 1 WHERE id = '$batch'",
            )
        assertNotNull(message)
        assertTrue(message!!.contains("store_credit_batch_segregation_ck"), message)
    }

    @Test
    fun `TC-SAL-056-06 the total, TC-SAL-056-07 the pay date and the reference`() {
        val c = twoYears()
        Fixture(c)
        val batch = c.emit()
        c.apply(batch, 1).expectError(422, "SAL_STORE_CREDIT_TOTAL_MISMATCH")
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        c.apply(batch, 129_999).expectError(422, "SAL_STORE_CREDIT_TOTAL_MISMATCH").andExpect(jsonPath("$.params.file").value(130_000))
        c.apply(batch, 130_001).expectError(422, "SAL_STORE_CREDIT_TOTAL_MISMATCH")
        c.apply(batch, 130_000, date = c.today().plusDays(1)).expectError(422, "SAL_STORE_CREDIT_PAY_DATE_INVALID")
        c.apply(batch, 130_000, date = c.today().minusMonths(3)).expectError(422, "SAL_STORE_CREDIT_PAY_DATE_INVALID")
        c.apply(batch, 130_000, by = c.preparer()).expectError(403, "AUTH_FORBIDDEN")
        c.apply(batch, 130_000, reference = "T-88").andExpect(status().isOk)
        assertEquals(0L, c.query("SELECT count(*) AS n FROM store_credit_batch WHERE status = 'EMITIDA'").single()["n"].long())
    }

    @Test
    fun `TC-SAL-056-10 an invoice changed since the load, TC-SAL-050-02 the holds`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        c.load(batch, rows(Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        // An ordinary receipt on the second associate's sale after the batch was sent.
        val d = desk(c)
        d.record(d.body(listOf(f.saleTwo to 5_000L), customer = f.two, form = "TRANSFERENCIA", bank = c.bank)).andExpect(status().isCreated)
        c.load(batch, rows(Triple("DEMO-T002", 20_000, 0))).expectError(409, "SAL_STORE_CREDIT_INVOICE_CHANGED")
        // The application reads the holds again, as the load does.
        c.apply(batch, 20_000).expectError(409, "SAL_STORE_CREDIT_INVOICE_CHANGED")
        // The sale is held now (UC-SAL-050): outside money it cannot tell from the batch's.
        val preview = c.preparer().get("$batches/preview", "month" to c.month()).andExpect(status().isOk)
        assertTrue(preview.body().contains("OUTSIDE_PAYMENT"))
    }

    @Test
    fun `TC-SAL-053-09 an invoice slice 20f deducts is left out`() {
        val c = twoYears()
        Fixture(c, payroll = 2)
        val preview = c.preparer().get("$batches/preview", "month" to c.month()).andExpect(status().isOk)
        preview.andExpect(jsonPath("$.associates.length()").value(1))
        preview.andExpect(jsonPath("$.associates[0].employeeCode").value("DEMO-T001"))
    }

    @Test
    fun `TC-SAL-053-07 the database keeps the batch`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()

        fun refused(
            expect: String,
            vararg sql: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }
        refused(
            "store_credit_batch_open_uq",
            "INSERT INTO store_credit_batch (id, tenant_id, month, total, line_count, associate_count, emitted_by, emitted_at, " +
                "created_by, updated_by) " +
                "VALUES (gen_random_uuid(), '${c.tenant}', (('${c.month()}-01')::date + interval '1 month')::date, 1, 1, 1, " +
                "'${UUID.randomUUID()}', now(), '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        refused("store_credit_batch_line", "UPDATE store_credit_batch_line SET amount = amount - 1 WHERE batch_id = '$batch'")
        refused("store_credit_batch_line", "DELETE FROM store_credit_batch_line WHERE batch_id = '$batch'")
        refused("store_credit_batch", "UPDATE store_credit_batch SET total = total + 1 WHERE id = '$batch'")
        refused("store_credit_batch", "DELETE FROM store_credit_batch WHERE id = '$batch'")
        // A return row above what was sent.
        refused(
            "store_credit_return_row",
            "INSERT INTO store_credit_return_row (tenant_id, batch_id, customer_id, groceries, souvenirs, created_by) " +
                "VALUES ('${c.tenant}', '$batch', '${f.two}', 20001, 0, '${UUID.randomUUID()}')",
        )
        // A line added to a batch already sent (a later transaction), and a receipt pointing at it, are refused (db-reviewer, A2).
        refused(
            "lines are written with their batch",
            "INSERT INTO store_credit_batch_line (tenant_id, batch_id, line_no, sale_id, customer_id, grp, instalment, of_instalments, " +
                "due_month, scheduled, amount, created_by) VALUES ('${c.tenant}', '$batch', 999, '${f.saleOne}', '${f.one}', 'SO', 3, 4, " +
                "('${c.month()}-01')::date, 1, 1, '${UUID.randomUUID()}')",
        )
    }
}
