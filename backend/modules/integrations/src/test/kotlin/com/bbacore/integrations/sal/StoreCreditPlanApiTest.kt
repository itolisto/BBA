package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.YearMonth
import java.util.UUID

/**
 * UC-SAL-003 A20 and UC-SAL-047 (V270 build, track T-AR slice A1; BR-SAL-046): an associate's credit sale stamps its store-credit plan with
 * the matrix version in force, the plans are listed, and the database's guard on the plan, broken as the owner role. Every person is
 * invented. The matrix's own versions are `partners`' test (TC-CLI-026..030): here a version is approved through its endpoints.
 */
class StoreCreditPlanApiTest : SaleTestBase() {
    /** A company whose SOCIO discount is nil, so the lines' amounts are the plans' (TC-SAL-003-90 sets it back to 5 %). */
    private fun plansCompany(): SalesCompany = company().also { it.rates(socio = 0) }

    private fun SalesCompany.reader() = signedIn(tenant, "store_credit.read", "sale.read")

    private fun SalesCompany.klass(code: String): UUID {
        val id = UUID.randomUUID()
        owner(
            "INSERT INTO item_class (id, tenant_id, code, name, level, path) VALUES ('$id', '$tenant', '$code', 'Clase $code', 1, '$code')",
        )
        return id
    }

    /** A service of [price] (IVA included) in the class [klass]; with none, in no class. */
    private fun SalesCompany.item(
        price: Long,
        klass: UUID?,
    ): UUID {
        val id = product("SERVICIO", price)
        if (klass != null) owner("UPDATE product SET class_id = '$klass', version = version + 1 WHERE id = '$id'")
        return id
    }

    /** The version in force (UC-CLI-027..030): the example's ranges, drafted by one person and approved by another. */
    private fun SalesCompany.matrixInForce(ranges: String? = null): String {
        val preparer = signedIn(tenant, "store_credit.read", "store_credit_matrix.prepare")
        val approver = signedIn(tenant, "store_credit.read", "store_credit_matrix.approve")
        val path = "/api/v1/store-credit-matrices"
        val id = preparer.post(path, null, key()).andExpect(status().isCreated).read<String>("$.id")
        fun version() = query("SELECT version FROM store_credit_matrix WHERE id = ?::uuid", id).single()["version"]!!
        if (ranges != null) preparer.put("$path/$id/ranges", ranges, "\"${version()}\"").andExpect(status().isOk)
        preparer.post("$path/$id/submit", null, ifMatch(version())).andExpect(status().isOk)
        approver.post("$path/$id/approve", null, ifMatch(version())).andExpect(status().isOk)
        return id
    }

    private fun SalesCompany.plan(sale: String): Map<String, Any?>? =
        query(
            "SELECT groceries, souvenirs, other, turn, instalments, first_month, matrix_id, customer_id, carried, version " +
                "FROM sale_store_credit WHERE sale_id = ?::uuid",
            sale,
        ).singleOrNull()

    private fun SalesCompany.socioSale(
        customer: UUID,
        vararg lines: String,
        extra: String = "",
    ): String = issued(body(lines.toList(), customer = customer, extra = extra))

    private fun SalesCompany.refused(
        expect: String,
        vararg sql: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    // ---- UC-SAL-003 A20 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-003-87 a SOCIO's credit sale stamps its plan, any other sale none`() {
        val c = plansCompany()
        val matrix = c.matrixInForce()
        val ab = c.item(100_000, c.klass("AB"))
        val so = c.item(40_000, c.klass("SO"))
        val other = c.item(20_000, null)
        val socio = c.customer(associate = true)
        val sale = c.socioSale(socio, c.line(ab), c.line(so), c.line(other))

        val plan = c.plan(sale)!!
        val total = c.sale(sale).read<Number>("$.total").toLong()
        assertEquals(160_000L, total)
        assertEquals(100_000L, plan["groceries"].long())
        assertEquals(40_000L, plan["souvenirs"].long())
        assertEquals(20_000L, plan["other"].long())
        assertEquals(total, plan["groceries"].long() + plan["souvenirs"].long() + plan["other"].long())
        assertEquals(YearMonth.from(c.today()).plusMonths(1).atDay(1).toString(), plan["first_month"].toString())
        assertEquals(1, plan["turn"].long().toInt())
        assertEquals(4, plan["instalments"].long().toInt(), "the first range, first purchase")
        assertEquals(UUID.fromString(matrix), plan["matrix_id"])
        assertEquals(socio, plan["customer_id"])

        val institutional = c.issued(c.body(listOf(c.line(ab)), customer = c.customer()))
        assertNull(c.plan(institutional))
        val cash = c.issue(c.body(listOf(c.line(so)), customer = socio, condition = "CONTADO")).andExpect(status().isCreated).read<String>("$.id")
        assertNull(c.plan(cash))
    }

    @Test
    fun `TC-SAL-003-88 the turn, and Souvenirs left pending`() {
        val c = plansCompany()
        c.matrixInForce()
        val soClass = c.klass("SO")
        val so = c.item(40_000, soClass)
        val big = c.item(250_000, soClass)
        val ab = c.item(30_000, c.klass("AB"))
        val socio = c.customer(associate = true)

        val first = c.plan(c.socioSale(socio, c.line(so)))!!
        val second = c.plan(c.socioSale(socio, c.line(so)))!!
        assertEquals(1, first["turn"].long().toInt())
        assertEquals(4, first["instalments"].long().toInt())
        assertEquals(2, second["turn"].long().toInt())
        assertEquals(2, second["instalments"].long().toInt(), "the second purchase's column")
        val third = c.plan(c.socioSale(socio, c.line(so)))!!
        val above = c.plan(c.socioSale(socio, c.line(big)))!!
        for (pending in listOf(third, above)) {
            assertNull(pending["turn"])
            assertNull(pending["instalments"])
            assertNull(pending["matrix_id"])
        }
        val groceries = c.plan(c.socioSale(socio, c.line(ab)))!!
        assertEquals(0L, groceries["souvenirs"].long())
        assertEquals(30_000L, groceries["groceries"].long())
        assertNull(groceries["instalments"])
        val reader = c.reader()
        assertEquals(
            2,
            reader
                .get("/api/v1/store-credit/plans", "month" to YearMonth.from(c.today()).plusMonths(1).toString(), "state" to "SOUVENIRS_PENDIENTES")
                .read<Number>("$.summary.pending").toInt(),
        )
    }

    @Test
    fun `TC-SAL-003-89 no version in force leaves the plan pending, and a version approved later does not change it`() {
        val c = plansCompany()
        val so = c.item(40_000, c.klass("SO"))
        val socio = c.customer(associate = true)
        val sale = c.socioSale(socio, c.line(so))
        val before = c.plan(sale)!!
        assertNull(before["matrix_id"])
        assertNull(before["turn"])
        assertNull(before["instalments"])
        c.matrixInForce()
        assertEquals(before, c.plan(sale))
    }

    @Test
    fun `TC-SAL-003-90 the split follows the sale's discount, and the first month the sale's date`() {
        val c = plansCompany()
        c.matrixInForce()
        c.rates(socio = 500)
        val ab = c.item(100_000, c.klass("AB"))
        val so = c.item(40_000, c.klass("SO"))
        val socio = c.customer(associate = true)
        val sale = c.socioSale(socio, c.line(ab), c.line(so))
        val total = c.sale(sale).read<Number>("$.total").toLong()
        val plan = c.plan(sale)!!
        assertTrue(total < 140_000, "the segment's 5 % came off: $total")
        assertEquals(total, plan["groceries"].long() + plan["souvenirs"].long() + plan["other"].long())
        assertEquals(0L, plan["other"].long())
        assertTrue(plan["souvenirs"].long() < 40_000)
    }

    @Test
    fun `TC-SAL-003-91 the database guards the plan as the owner role`() {
        val c = plansCompany()
        c.matrixInForce()
        val ab = c.item(100_000, c.klass("AB"))
        val so = c.item(40_000, c.klass("SO"))
        val socio = c.customer(associate = true)
        val sale = c.socioSale(socio, c.line(ab), c.line(so))
        c.socioSale(socio, c.line(so)) // the second purchase
        val pendingSale = c.socioSale(socio, c.line(so)) // the third: pending
        val cash = c.issue(c.body(listOf(c.line(ab)), customer = socio, condition = "CONTADO")).andExpect(status().isCreated).read<String>("$.id")
        val other = c.customer()
        fun touch(set: String) = "UPDATE sale_store_credit SET $set, version = version + 1 WHERE sale_id = '$sale'"
        c.refused("never change", touch("groceries = groceries + 1"))
        c.refused("never change", touch("souvenirs = souvenirs - 1"))
        c.refused("never change", touch("other = other + 1"))
        c.refused("never change", touch("customer_id = '$other'"))
        c.refused("never change", touch("first_month = first_month + 31"))
        c.refused("set once", touch("turn = 2"))
        c.refused("set once", touch("instalments = 3"))
        c.refused("", "DELETE FROM sale_store_credit WHERE sale_id = '$sale'")
        // A row for a cash sale, a customer of another segment, a split off the total.
        c.refused(
            "live credit sale of a SOCIO",
            "INSERT INTO sale_store_credit (tenant_id, sale_id, customer_id, groceries, souvenirs, other, first_month) " +
                "SELECT tenant_id, id, customer_id, total, 0, 0, date_trunc('month', sale_date)::date + interval '1 month' " +
                "FROM sale WHERE id = '$cash'",
        )
        // Instalments on a plan with no Souvenirs; a pending plan set once, then never again.
        val groceriesOnly = c.socioSale(socio, c.line(ab))
        c.refused("set once", "UPDATE sale_store_credit SET turn = 1, instalments = 4, version = version + 1 WHERE sale_id = '$groceriesOnly'")
        c.refused("set once", "UPDATE sale_store_credit SET instalments = 3, version = version + 1 WHERE sale_id = '$sale'")
        val before = c.plan(pendingSale)!!
        assertNull(before["instalments"], "a pending plan")
        c.owner(
            "UPDATE sale_store_credit SET turn = 1, instalments = 4, matrix_id = (SELECT id FROM store_credit_matrix LIMIT 1), " +
                "version = version + 1 WHERE sale_id = '$pendingSale'",
        )
        c.refused("set once", "UPDATE sale_store_credit SET instalments = 6, version = version + 1 WHERE sale_id = '$pendingSale'")
    }

    @Test
    fun `TC-SAL-003-92 a voided sale's plan stays but is not counted in the next turn`() {
        val c = plansCompany()
        c.matrixInForce()
        val so = c.item(40_000, c.klass("SO"))
        val socio = c.customer(associate = true)
        val first = c.socioSale(socio, c.line(so))
        c.void(first).andExpect(status().isOk)
        assertNotNull(c.plan(first), "the voided sale's row stays")
        val next = c.plan(c.socioSale(socio, c.line(so)))!!
        assertEquals(1, next["turn"].long().toInt(), "a voided sale does not count")
        assertEquals(4, next["instalments"].long().toInt())
    }

    // ---- UC-SAL-047 -----------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-047-07 the plans and their schedule`() {
        val c = plansCompany()
        // One range up to Q2,000.00 with 3 instalments (the example's ranges would give 6 for Q1,000.01).
        c.matrixInForce("""{"ranges":[{"ceiling":200000,"firstPurchase":3,"secondPurchase":2}]}""")
        val ab = c.item(150_000, c.klass("AB"))
        val so = c.item(100_001, c.klass("SO"))
        val socio = c.customer(associate = true)
        val sale = c.socioSale(socio, c.line(ab), c.line(so))
        val first = YearMonth.from(c.today()).plusMonths(1)
        val answer = c.reader().get("/api/v1/store-credit/plans", "month" to first.plusMonths(1).toString()).andExpect(status().isOk)
        val plan = answer.read<List<Map<String, Any?>>>("$.items").single { (it["sale"] as Map<*, *>)["id"] == sale }
        assertEquals(150_000, (plan["groceries"] as Number).toInt())
        assertEquals(100_001, (plan["souvenirs"] as Number).toInt())
        assertEquals(0, (plan["other"] as Number).toInt())
        assertEquals(first.toString(), plan["firstMonth"])
        @Suppress("UNCHECKED_CAST")
        val schedule = plan["schedule"] as List<Map<String, Any?>>
        val n = (plan["instalments"] as Number).toInt()
        assertEquals(3, n)
        assertEquals(150_000L, schedule.single { it["group"] == "AB" }["amount"].long())
        val so6 = schedule.filter { it["group"] == "SO" }
        assertEquals(n, so6.size)
        assertEquals(100_001L, so6.sumOf { it["amount"].long() })
        assertEquals(listOf(33_334L, 33_334L, 33_333L), so6.map { it["amount"].long() })
        assertEquals(first.toString(), so6.first()["month"])
        assertEquals(so6.first { it["month"] == first.plusMonths(1).toString() }["amount"].long(), (plan["dueInMonth"] as Number).toLong())
    }

    @Test
    fun `TC-SAL-047-08 pending Souvenirs and the state filter`() {
        val c = plansCompany()
        val so = c.item(40_000, c.klass("SO"))
        val ab = c.item(30_000, c.klass("AB"))
        val socio = c.customer(associate = true)
        c.socioSale(socio, c.line(so))
        c.socioSale(c.customer(associate = true), c.line(ab))
        val month = YearMonth.from(c.today()).plusMonths(1).toString()
        val reader = c.reader()
        val all = reader.get("/api/v1/store-credit/plans", "month" to month).andExpect(status().isOk)
        assertEquals(2, all.read<List<Any>>("$.items").size)
        val item = all.read<List<Map<String, Any?>>>("$.items").single { it["state"] == "SOUVENIRS_PENDIENTES" }
        assertEquals("SOUVENIRS_PENDIENTES", item["state"])
        assertNull(item["turn"])
        assertNull(item["instalments"])
        assertNull(item["matrix"])
        assertEquals(1, all.read<Number>("$.summary.pending").toInt())
        assertEquals(1, reader.get("/api/v1/store-credit/plans", "month" to month, "state" to "SOUVENIRS_PENDIENTES").read<List<Any>>("$.items").size)
        assertEquals(1, reader.get("/api/v1/store-credit/plans", "month" to month, "state" to "PROGRAMADA").read<List<Any>>("$.items").size)
    }

    @Test
    fun `TC-SAL-047-09 the default month is the current one in Guatemala`() {
        val c = plansCompany()
        c.matrixInForce()
        val ab = c.item(30_000, c.klass("AB"))
        val socio = c.customer(associate = true)
        c.socioSale(socio, c.line(ab))
        val first = YearMonth.from(c.today()).plusMonths(1)
        // The sale's first month is next month: not yet listed this month, listed from then on.
        assertEquals(0, c.reader().get("/api/v1/store-credit/plans").read<List<Any>>("$.items").size)
        assertEquals(
            1,
            c.reader().get("/api/v1/store-credit/plans", "month" to first.toString()).read<List<Any>>("$.items").size,
        )
        // 2027-01-01T03:00Z is still 2026-12-31 in Guatemala.
        clock.setTo(Instant.parse("2027-01-01T03:00:00Z"))
        assertEquals("2026-12", c.reader().get("/api/v1/store-credit/plans").read<String>("$.month"))
    }

    @Test
    fun `TC-SAL-047-10 sort, page, parameters and permission`() {
        val c = plansCompany()
        c.matrixInForce()
        val ab = c.item(30_000, c.klass("AB"))
        val names = listOf("Zeta, S.A.", "Alfa, S.A.", "Mu, S.A.")
        val sales = names.map { c.socioSale(c.customer(associate = true, name = it), c.line(ab)) }
        val month = YearMonth.from(c.today()).plusMonths(1).toString()
        val reader = c.reader()

        fun names(vararg params: Pair<String, String>) =
            reader.get("/api/v1/store-credit/plans", "month" to month, *params).andExpect(status().isOk).read<List<String>>("$.items[*].customer.legalName")
        assertEquals(listOf("Alfa, S.A.", "Mu, S.A.", "Zeta, S.A."), names())
        assertEquals(sales.size, names("sort" to "saleDate").size)
        assertEquals(listOf("Zeta, S.A.", "Mu, S.A.", "Alfa, S.A."), names("sort" to "-customer"))
        val page = reader.get("/api/v1/store-credit/plans", "month" to month, "size" to "2").andExpect(status().isOk)
        assertTrue(page.read<Boolean>("$.page.hasNext"))
        assertEquals(2, page.read<List<Any>>("$.items").size)
        reader.get("/api/v1/store-credit/plans", "sort" to "balance").expectError(400, "SORT_FIELD_INVALID")
        reader.get("/api/v1/store-credit/plans", "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        for (bad in listOf("month" to "2027-13", "state" to "X", "customerId" to "x", "foo" to "1")) {
            reader.get("/api/v1/store-credit/plans", bad).expectError(400, "QUERY_PARAM_INVALID")
        }
        c.accountant.get("/api/v1/store-credit/plans").andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN")).andExpect(jsonPath("$.params.permission").value("store_credit.read"))
    }

    @Test
    fun `TC-SAL-047-11 the customer filter and tenant isolation`() {
        val a = plansCompany()
        a.matrixInForce()
        val ab = a.item(30_000, a.klass("AB"))
        val one = a.customer(associate = true)
        val two = a.customer(associate = true)
        a.socioSale(one, a.line(ab))
        a.socioSale(two, a.line(ab))
        val b = plansCompany()
        b.matrixInForce()
        val bab = b.item(30_000, b.klass("AB"))
        b.socioSale(b.customer(associate = true), b.line(bab))
        val month = YearMonth.from(a.today()).plusMonths(1).toString()

        assertEquals(2, a.reader().get("/api/v1/store-credit/plans", "month" to month).read<List<Any>>("$.items").size)
        val filtered = a.reader().get("/api/v1/store-credit/plans", "month" to month, "customerId" to one.toString())
        assertEquals(listOf(one.toString()), filtered.read<List<String>>("$.items[*].customer.id"))
        assertEquals(
            0,
            b.reader().get("/api/v1/store-credit/plans", "month" to month, "customerId" to one.toString()).read<List<Any>>("$.items").size,
        )
        assertEquals(1, b.reader().get("/api/v1/store-credit/plans", "month" to month).read<List<Any>>("$.items").size)
    }
}
