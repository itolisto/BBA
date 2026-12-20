package com.bbacore.association.aso

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * UC-ASO-030 and UC-ASO-032 (T-ASOC S3 stage 2, ADR-0030): the loan simulator and the loan products. Read-only: nothing is stored.
 * Rate agreements are written as the owner at dates fixed in 2026, and every amount is invented.
 */
class AssociationLoanApiTest : AbstractApiTest() {
    private val base = "/api/v1/association"

    /** An association whose rates are those the test writes; `reader` holds only `association_member.read`. */
    private inner class Org(
        enabled: Boolean = true,
        val tenant: UUID = TestTenants.create(),
    ) {
        val reader = signedIn(tenant, READ)

        init {
            if (enabled) {
                TestTenants.asOwner(tenant) { c ->
                    c.prepareStatement("INSERT INTO association_settings (tenant_id) VALUES (?)").use {
                        it.setObject(1, tenant)
                        it.executeUpdate()
                    }
                }
            }
        }

        fun agree(
            band: String,
            bps: Int?,
            on: String,
        ) = TestTenants.asOwner(tenant) { c ->
            c
                .prepareStatement(
                    "INSERT INTO association_rate_agreement (tenant_id, band, rate_bps, effective_on, act_reference, reason) " +
                        "VALUES (?, ?, ?, ?::date, 'Acta ' || ?, 'Prueba')",
                ).use {
                    it.setObject(1, tenant)
                    it.setString(2, band)
                    it.setObject(3, bps)
                    it.setString(4, on)
                    it.setString(5, on)
                    it.executeUpdate()
                }
        }

        fun simulate(
            json: String,
            by: TestClient = reader,
        ): ResultActions = by.post("$base/loan-simulations", json)

        fun logged(): Int = TestTenants.query(tenant, "SELECT 1 FROM association_log").size
    }

    /** The agreements most tests read: the first and third band, the vehicle band, in force from 2026-01-01. */
    private fun rated(): Org =
        Org().also {
            it.agree("HASTA_100K", 1450, "2026-01-01")
            it.agree("MAYOR_101K", 1600, "2026-03-01")
            it.agree("VEHICULO", 900, "2026-01-01")
        }

    private fun request(
        product: String = "FINANCIAMIENTO",
        amount: Long = 1_000_000,
        on: String = "2026-06-01",
        policy: String = "TARIFARIO",
        extra: String = "",
    ): String =
        """{"product":"$product","amount":$amount,"disbursedOn":"$on","policy":"$policy"${if (extra.isEmpty()) "" else ",$extra"}}"""

    /** A 24-month financing of Q10,000.00 by [method] with [extra] fields. */
    private fun financing(
        method: String,
        extra: String = "",
        term: Int = 24,
    ) = request(extra = """"termMonths":$term,"method":"$method"${if (extra.isEmpty()) "" else ",$extra"}""")

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.code(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.ok(): ResultActions = andExpect(status().isOk)

    private fun ResultActions.longs(path: String): List<Long> = read<List<Number>>(path).map { it.toLong() }

    // UC-ASO-030

    @Test
    fun `TC-ASO-030-09 permission, session and gate`() {
        val org = rated()
        signedIn(org.tenant, "account.read")
            .post("$base/loan-simulations", request(extra = """"termMonths":24,"method":"VENCIDA""""))
            .code(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(READ))
        val bare = Org(enabled = false)
        bare.simulate(request(extra = """"termMonths":24,"method":"VENCIDA"""")).code(409, "ASO_NOT_ENABLED")
        assertEquals(0, org.logged())
    }

    @Test
    fun `TC-ASO-030-10 the band follows the amount, at the rate in force at the disbursement date`() {
        val org = rated()
        val sim = {
            amount: Long,
            on: String,
            ->
            org.simulate(request(amount = amount, on = on, extra = """"termMonths":24,"method":"VENCIDA""""))
        }
        val first = sim(10_000_000, "2026-06-01").ok()
        assertEquals("HASTA_100K", first.read<String>("$.band"))
        assertEquals(1450, first.read<Int>("$.rateBps"))
        assertEquals("AGREEMENT", first.read<String>("$.rateSource"))
        assertTrue(first.read<Boolean>("$.formalisable"))
        sim(10_000_001, "2026-06-01").code(422, "ASO_RATE_UNDEFINED").andExpect(jsonPath("$.params.band").value("TRAMO_100K_101K"))
        sim(10_100_000, "2026-06-01").code(422, "ASO_RATE_UNDEFINED").andExpect(jsonPath("$.params.band").value("TRAMO_100K_101K"))
        val third = sim(10_100_001, "2026-06-01").ok()
        assertEquals("MAYOR_101K", third.read<String>("$.band"))
        assertEquals(1600, third.read<Int>("$.rateBps"))
        // The third band's agreement starts on 2026-03-01, the first band's on 2026-01-01.
        sim(10_100_001, "2026-02-28").code(422, "ASO_RATE_UNDEFINED").andExpect(jsonPath("$.params.band").value("MAYOR_101K"))
        sim(10_000_000, "2025-12-31").code(422, "ASO_RATE_UNDEFINED").andExpect(jsonPath("$.params.band").value("HASTA_100K"))
        assertEquals(1450, sim(10_000_000, "2026-01-01").ok().read<Int>("$.rateBps"))
    }

    @Test
    fun `TC-ASO-030-11 a vehicle loan needs a note`() {
        val org = rated()
        val vehicle = { note: String? ->
            val given = if (note == null) "" else ""","vehicleNote":"$note""""
            org.simulate(request(amount = 20_000_000, policy = "VEHICULO", extra = """"termMonths":24,"method":"VENCIDA"$given"""))
        }
        vehicle(null).code(422, "ASO_VEHICLE_NOTE_REQUIRED")
        vehicle("   ").code(422, "ASO_VEHICLE_NOTE_REQUIRED")
        val answer = vehicle("Toyota Hilux 2024, factura 123").ok()
        assertEquals("VEHICULO", answer.read<String>("$.band"))
        assertEquals(900, answer.read<Int>("$.rateBps"))
        assertEquals("AGREEMENT", answer.read<String>("$.rateSource"))
        assertEquals(
            900,
            org
                .simulate(
                    request(amount = 1_000_000, policy = "VEHICULO", extra = """"termMonths":24,"method":"VENCIDA","vehicleNote":"x""""),
                ).ok()
                .read<Int>("$.rateBps"),
        )
    }

    @Test
    fun `TC-ASO-030-12 a band with no rate cannot be formalised but a free rate simulates`() {
        val org = rated()
        val middle = { policy: String, extra: String -> org.simulate(request(amount = 10_050_000, policy = policy, extra = extra)) }
        val plan = """"termMonths":24,"method":"VENCIDA""""
        middle("TARIFARIO", plan).code(422, "ASO_RATE_UNDEFINED").andExpect(jsonPath("$.params.band").value("TRAMO_100K_101K"))
        val free = middle("LIBRE", """$plan,"freeRateBps":1200""").ok()
        assertEquals("FREE", free.read<String>("$.rateSource"))
        assertNull(free.read<String?>("$.band"))
        assertFalse(free.read<Boolean>("$.formalisable"))
        assertEquals(1200, free.read<Int>("$.rateBps"))
        val zero = middle("LIBRE", """$plan,"freeRateBps":0""").ok()
        assertEquals(listOf(0L), zero.longs("$.instalments[*].interest").distinct())
        assertEquals(10_050_000L, zero.read<Number>("$.totals.payments").toLong())
        middle("LIBRE", """$plan,"freeRateBps":10001""").code(400, "VALIDATION_FAILED")
        middle("LIBRE", plan).code(400, "VALIDATION_FAILED")
        middle("TARIFARIO", """$plan,"freeRateBps":1200""").code(400, "VALIDATION_FAILED")
        // An unset rate is "Por definir": the latest agreement of the band without a rate says so.
        org.agree("TRAMO_100K_101K", null, "2026-04-01")
        org.agree("HASTA_100K", null, "2026-09-01")
        org.simulate(request(on = "2026-10-01", extra = """"termMonths":24,"method":"VENCIDA"""")).code(422, "ASO_RATE_UNDEFINED")
        assertEquals(
            1450,
            org.simulate(request(on = "2026-08-31", extra = """"termMonths":24,"method":"VENCIDA"""")).ok().read<Int>("$.rateBps"),
        )
    }

    @Test
    fun `TC-ASO-030-13 the term's range, per product`() {
        val org = rated()
        val term = { product: String, months: Int ->
            org.simulate(request(product = product, extra = """"termMonths":$months,"method":"VENCIDA""""))
        }
        for ((product, months) in listOf(
            "FINANCIAMIENTO" to 12,
            "FINANCIAMIENTO" to 61,
            "EXTRAFINANCIAMIENTO" to 0,
            "EXTRAFINANCIAMIENTO" to 13,
        )) {
            val range = if (product == "FINANCIAMIENTO") 13 to 60 else 1 to 12
            term(product, months)
                .code(422, "ASO_TERM_OUT_OF_RANGE")
                .andExpect(jsonPath("$.params.product").value(product))
                .andExpect(jsonPath("$.params.min").value(range.first))
                .andExpect(jsonPath("$.params.max").value(range.second))
        }
        for ((product, months) in listOf(
            "FINANCIAMIENTO" to 13,
            "FINANCIAMIENTO" to 60,
            "EXTRAFINANCIAMIENTO" to 1,
            "EXTRAFINANCIAMIENTO" to 12,
        )) {
            val plan = term(product, months).ok()
            assertEquals(months, plan.read<Int>("$.termMonths"))
            assertEquals(months, plan.read<List<Any>>("$.instalments").size)
        }
        // A term the product lacks, a method it does not take and a term missing are shape errors, not range ones.
        org.simulate(request(extra = """"method":"VENCIDA"""")).code(400, "VALIDATION_FAILED")
        org.simulate(request(extra = """"termMonths":24,"method":"UNICO"""")).code(400, "VALIDATION_FAILED")
        org.simulate(request(extra = """"termMonths":24""")).code(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-ASO-030-14 the single payments' season and maturity`() {
        val org = rated()
        val single = { product: String, on: String, extra: String ->
            org.simulate(request(product = product, on = on, extra = extra))
        }
        single("BONO14", "2026-08-15", "")
            .code(422, "ASO_SEASON_INVALID")
            .andExpect(jsonPath("$.params.product").value("BONO14"))
            .andExpect(jsonPath("$.params.month").value(8))
        single("AGUINALDO", "2026-03-10", "").code(422, "ASO_SEASON_INVALID").andExpect(jsonPath("$.params.month").value(3))
        val december = single("BONO14", "2026-12-01", "").ok()
        assertEquals("2027-07-14", december.read<String>("$.maturity"))
        assertEquals("UNICO", december.read<String>("$.method"))
        assertNull(december.read<Int?>("$.termMonths"))
        assertEquals(365, december.read<Int>("$.dayBase"))
        assertEquals(1, december.read<List<Any>>("$.instalments").size)
        assertEquals(1_000_000L, december.read<Number>("$.instalments[0].capital").toLong())
        assertEquals("2026-07-14", single("BONO14", "2026-02-02", "").ok().read<String>("$.maturity"))
        val july = single("AGUINALDO", "2026-07-01", "").ok()
        assertEquals("2026-12-15", july.read<String>("$.maturity"))
        // The interest is half-up(capital x bps x days / (base x 10 000)), the base 365 by default or 360.
        val days = ChronoUnit.DAYS.between(LocalDate.of(2026, 12, 1), LocalDate.of(2027, 7, 14))
        val expected = { base: Int ->
            BigDecimal(1_000_000L * 1450 * days).divide(BigDecimal(base * 10_000L), 0, RoundingMode.HALF_UP).toLong()
        }
        val b365 = single("BONO14", "2026-12-01", """"dayBase":365""").ok()
        val b360 = single("BONO14", "2026-12-01", """"dayBase":360""").ok()
        assertEquals(expected(365), b365.read<Number>("$.instalments[0].interest").toLong())
        assertEquals(expected(360), b360.read<Number>("$.instalments[0].interest").toLong())
        assertEquals(expected(365), december.read<Number>("$.instalments[0].interest").toLong())
        assertNotEquals(expected(365), expected(360))
        assertEquals(360, b360.read<Int>("$.dayBase"))
        // A given maturity, and the shapes refused.
        assertEquals("2027-09-30", single("BONO14", "2026-12-01", """"maturity":"2027-09-30"""").ok().read<String>("$.maturity"))
        single("BONO14", "2026-12-01", """"maturity":"2026-12-01"""").code(400, "VALIDATION_FAILED")
        single("BONO14", "2026-12-01", """"maturity":"2026-11-30"""").code(400, "VALIDATION_FAILED")
        single("BONO14", "2026-12-01", """"dayBase":300""").code(400, "VALIDATION_FAILED")
        single("BONO14", "2026-12-01", """"termMonths":13""").code(400, "VALIDATION_FAILED")
        single("BONO14", "2026-12-01", """"fee":1000""").code(400, "VALIDATION_FAILED")
        single("BONO14", "2026-12-01", """"customInstalments":[{"number":1,"payment":1000}]""").code(400, "VALIDATION_FAILED")
        single("BONO14", "2026-12-01", """"method":"VENCIDA"""").code(400, "VALIDATION_FAILED")
        single(
            "FINANCIAMIENTO",
            "2026-12-01",
            """"termMonths":24,"method":"VENCIDA","maturity":"2027-09-30"""",
        ).code(400, "VALIDATION_FAILED")
        single("FINANCIAMIENTO", "2026-12-01", """"termMonths":24,"method":"VENCIDA","dayBase":365""").code(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-ASO-030-15 a custom instalment below its interest`() {
        val org = rated()
        val override =
            org
                .simulate(financing("VENCIDA", """"customInstalments":[{"number":2,"payment":10000}]"""))
                .code(422, "ASO_INSTALMENT_BELOW_INTEREST")
                .andExpect(jsonPath("$.params.instalment").value(2))
        assertTrue(override.read<Number>("$.params.interest").toLong() > 10_000)
        // The first instalment's interest of Q10,000.00 at 1450 bps is half-up(1 000 000 x 1450 / 120 000) = 12 083.
        org
            .simulate(financing("PLAN_VARIABLE", """"fee":5000"""))
            .code(422, "ASO_INSTALMENT_BELOW_INTEREST")
            .andExpect(jsonPath("$.params.instalment").value(1))
            .andExpect(jsonPath("$.params.interest").value(12_083))
    }

    @Test
    fun `TC-ASO-030-16 a plan that settles early, an amount under the term`() {
        val org = rated()
        org
            .simulate(financing("VENCIDA", """"customInstalments":[{"number":3,"payment":1000000}]"""))
            .code(422, "ASO_PLAN_SETTLES_EARLY")
            .andExpect(jsonPath("$.params.instalment").value(3))
        org
            .simulate(request(amount = 12, extra = """"termMonths":13,"method":"CAPITAL_UNIFORME""""))
            .code(422, "ASO_AMOUNT_BELOW_TERM")
            .andExpect(jsonPath("$.params.amount").value(12))
            .andExpect(jsonPath("$.params.instalments").value(13))
    }

    @Test
    fun `TC-ASO-030-17 an override in every method, and the last instalment absorbs`() {
        val org = rated()
        for (method in listOf("ANTICIPADA", "VENCIDA", "CAPITAL_UNIFORME", "PLAN_VARIABLE")) {
            val fee = if (method == "PLAN_VARIABLE") """"fee":45000,""" else ""
            val plan = org.simulate(financing(method, """$fee"customInstalments":[{"number":5,"payment":60000}]""")).ok()
            val instalments = plan.read<List<Any>>("$.instalments")
            assertEquals(24, instalments.size)
            assertEquals(method, plan.read<String>("$.method"))
            assertEquals(60_000L, plan.read<Number>("$.instalments[4].payment").toLong())
            val last = plan.read<Number>("$.instalments[23].opening").toLong() + plan.read<Number>("$.instalments[23].interest").toLong()
            assertEquals(last, plan.read<Number>("$.instalments[23].payment").toLong())
            assertEquals(0L, plan.read<Number>("$.instalments[23].closing").toLong())
            assertEquals(1_000_000L, plan.longs("$.instalments[*].capital").sum())
            assertEquals(1_000_000L, plan.read<Number>("$.totals.capital").toLong())
            assertEquals(plan.longs("$.instalments[*].interest").sum(), plan.read<Number>("$.totals.interest").toLong())
            assertEquals(plan.longs("$.instalments[*].payment").sum(), plan.read<Number>("$.totals.payments").toLong())
        }
        // The overrides are bounded by the term (the last instalment is never given), each number once, a payment above 0.
        org.simulate(financing("VENCIDA", """"customInstalments":[{"number":24,"payment":60000}]""")).code(400, "VALIDATION_FAILED")
        org.simulate(financing("VENCIDA", """"customInstalments":[{"number":0,"payment":60000}]""")).code(400, "VALIDATION_FAILED")
        org.simulate(financing("VENCIDA", """"customInstalments":[{"number":3,"payment":0}]""")).code(400, "VALIDATION_FAILED")
        org
            .simulate(financing("VENCIDA", """"customInstalments":[{"number":3,"payment":60000},{"number":3,"payment":61000}]"""))
            .code(400, "VALIDATION_FAILED")
        org.simulate(financing("VENCIDA", """"fee":45000""")).code(400, "VALIDATION_FAILED")
        org.simulate(financing("PLAN_VARIABLE")).code(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-ASO-030-18 the body, the year, the tenant`() {
        val org = rated()
        val plan = """"termMonths":24,"method":"VENCIDA""""
        org.simulate(request(extra = """$plan,"surprise":1""")).code(400, "VALIDATION_FAILED")
        org.reader.post("$base/loan-simulations").andExpect(status().isBadRequest)
        org.simulate(request(on = "1999-12-31", extra = plan)).code(400, "VALIDATION_FAILED")
        org.simulate(request(on = "2101-01-01", extra = plan)).code(400, "VALIDATION_FAILED")
        org.simulate("""{"product":"NOPE","amount":0,"disbursedOn":"01/02/2026","policy":"X"}""").code(400, "VALIDATION_FAILED")
        org.simulate(request(amount = 0, extra = plan)).code(400, "VALIDATION_FAILED")
        // Another company has its own agreements, and sees none of this company's.
        val other = Org()
        other.agree("HASTA_100K", 1000, "2026-01-01")
        assertEquals(1000, other.simulate(request(extra = plan)).ok().read<Int>("$.rateBps"))
        assertEquals(1450, org.simulate(request(extra = plan)).ok().read<Int>("$.rateBps"))
        val bare = Org()
        bare.simulate(request(extra = plan)).code(422, "ASO_RATE_UNDEFINED")
        assertEquals(0, org.logged() + other.logged())
    }

    // UC-ASO-032

    @Test
    fun `TC-ASO-032-01 the four products`() {
        val org = Org()
        val answer = org.reader.get("$base/loan-products").ok()
        assertEquals(
            listOf("FINANCIAMIENTO", "EXTRAFINANCIAMIENTO", "BONO14", "AGUINALDO"),
            answer.read<List<String>>("$.items[*].product"),
        )
        val instalment = listOf("ANTICIPADA", "VENCIDA", "CAPITAL_UNIFORME", "PLAN_VARIABLE")
        val item = { index: Int, field: String -> answer.read<Any?>("$.items[$index].$field") }
        assertEquals("INSTALMENTS", item(0, "repayment"))
        assertEquals(13, item(0, "minTermMonths"))
        assertEquals(60, item(0, "maxTermMonths"))
        assertEquals(instalment, item(0, "methods"))
        assertNull(item(0, "seasonMonths"))
        assertNull(item(0, "defaultMaturity"))
        assertNull(item(0, "dayBases"))
        assertEquals(1, item(1, "minTermMonths"))
        assertEquals(12, item(1, "maxTermMonths"))
        assertEquals(instalment, item(1, "methods"))
        assertEquals("SINGLE_PAYMENT", item(2, "repayment"))
        assertNull(item(2, "minTermMonths"))
        assertNull(item(2, "maxTermMonths"))
        assertEquals(listOf("UNICO"), item(2, "methods"))
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 12), item(2, "seasonMonths"))
        assertEquals(mapOf("month" to 7, "day" to 14), item(2, "defaultMaturity"))
        assertEquals(listOf(365, 360), item(2, "dayBases"))
        assertEquals("SINGLE_PAYMENT", item(3, "repayment"))
        assertEquals(listOf(7, 8, 9, 10, 11), item(3, "seasonMonths"))
        assertEquals(mapOf("month" to 12, "day" to 15), item(3, "defaultMaturity"))
        assertEquals(listOf(365, 360), item(3, "dayBases"))
    }

    @Test
    fun `TC-ASO-032-02 permission and gate`() {
        val org = Org()
        signedIn(org.tenant, "account.read")
            .get("$base/loan-products")
            .code(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(READ))
        Org(enabled = false).reader.get("$base/loan-products").code(409, "ASO_NOT_ENABLED")
    }

    private companion object {
        const val READ = "association_member.read"
    }
}
