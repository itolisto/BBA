package com.bbacore.ledger.fx

import com.bbacore.auth.api.TenantDirectory
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import javax.sql.DataSource

/** UC-INT-010 A2 and BR-INT-015 (slice 16e, ADR-0027): the Banguat fetch, with a stub of the port and no network. */
class BanguatRateJobTest : AbstractApiTest() {
    @Autowired private lateinit var dataSource: DataSource

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var service: ExchangeRateService

    private class Stub(
        var answer: BanguatRate?,
    ) : BanguatRates {
        var calls = 0

        override fun today(): BanguatRate? {
            calls++
            return answer
        }
    }

    private fun job(
        stub: Stub?,
        vararg tenants: UUID,
    ): BanguatRateJob =
        BanguatRateJob(
            dataSource,
            object : ObjectProvider<BanguatRates> {
                override fun getObject(): BanguatRates = stub ?: throw NoSuchElementException()

                override fun getObject(vararg args: Any?): BanguatRates = getObject()

                override fun getIfAvailable(): BanguatRates? = stub

                override fun getIfUnique(): BanguatRates? = stub
            },
            object : TenantDirectory {
                override fun tenantsWithUsers(): List<UUID> = tenants.toList()
            },
            tenantTransaction,
            service,
            clock,
            true,
        )

    private fun rows(tenant: UUID): List<Map<String, Any?>> =
        TestTenants.query(tenant, "SELECT rate_date, rate, source, source_note, created_by, status FROM exchange_rate ORDER BY rate_date")

    private fun today(): LocalDate = BusinessDate.today(clock)

    @Test
    fun `TC-INT-010-06 a fetched rate is stored for each company as BANGUAT by the system`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        val stub = Stub(BanguatRate(today(), BigDecimal("7.62635")))
        val pass = checkNotNull(job(stub, a, b).run())
        assertEquals(1, stub.calls, "one outbound call for every company")
        assertEquals(listOf(a, b), pass.stored)
        for (t in listOf(a, b)) {
            val row = rows(t).single()
            assertEquals("BANGUAT", row["source"])
            assertNull(row["created_by"])
            assertEquals(0, BigDecimal("7.626350").compareTo(row["rate"] as BigDecimal))
        }
        val audit =
            TestTenants.query(a, "SELECT actor_id FROM audit_event WHERE action = 'exchange_rate.create' AND entity_type = 'exchange_rate'")
        assertEquals(1, audit.size)
    }

    @Test
    fun `TC-INT-010-07 a date that already has a rate, typed or voided, is left alone`() {
        val a = TestTenants.create()
        TestTenants.asOwner(a) { c ->
            c.createStatement().use {
                it.execute(
                    "INSERT INTO exchange_rate (id, tenant_id, currency, rate_date, rate, source, source_note, created_by, updated_by) " +
                        "VALUES (uuidv7(), app_current_tenant(), 'USD', DATE '${today()}', 7.7, 'MANUAL', 'Banguat home page', " +
                        "uuidv7(), uuidv7())",
                )
            }
        }
        val pass = checkNotNull(job(Stub(BanguatRate(today(), BigDecimal("7.62635"))), a).run())
        assertTrue(pass.stored.isEmpty())
        assertEquals("MANUAL", rows(a).single()["source"])
        val second = checkNotNull(job(Stub(BanguatRate(today(), BigDecimal("7.62635"))), a).run())
        assertTrue(second.stored.isEmpty())
    }

    @Test
    fun `TC-INT-010-08 a failed fetch or a reply that is not a rate writes nothing`() {
        val a = TestTenants.create()
        assertNull(checkNotNull(job(Stub(null), a).run()).rate)
        val refused =
            listOf(
                BanguatRate(today(), BigDecimal("0")),
                BanguatRate(today(), BigDecimal("1000")),
                BanguatRate(today(), BigDecimal("7.1234567")),
                BanguatRate(today().plusDays(1), BigDecimal("7.6")),
                BanguatRate(today().minusDays(8), BigDecimal("7.6")),
            )
        for (reply in refused) assertNull(checkNotNull(job(Stub(reply), a).run()).rate, reply.toString())
        assertTrue(rows(a).isEmpty())
        // Without the client bean (the stack keeps it off) nothing is fetched at all.
        assertNull(checkNotNull(job(null, a).run()).rate)
    }

    @Test
    fun `TC-INT-010-09 Banguat's reply is read, and a doctype or a malformed reply is not`() {
        val reply =
            """<?xml version="1.0" encoding="utf-8"?><soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/"><soap:Body>
            <TipoCambioDiaResponse xmlns="http://www.banguat.gob.gt/variables/ws/"><TipoCambioDiaResult><CambioDolar><VarDolar>
            <fecha>12/12/2026</fecha><referencia>7.62635</referencia></VarDolar></CambioDolar></TipoCambioDiaResult>
            </TipoCambioDiaResponse></soap:Body></soap:Envelope>"""
        assertEquals(
            BanguatRate(LocalDate.of(2026, 12, 12), BigDecimal("7.62635")),
            HttpBanguatRates.parse(reply.toByteArray()),
        )
        assertNull(HttpBanguatRates.parse("<a/>".toByteArray()))
        assertNull(HttpBanguatRates.parse("no xml".toByteArray()))
        assertNull(HttpBanguatRates.parse("""<!DOCTYPE x [<!ENTITY e "y">]><x>&e;</x>""".toByteArray()))
        assertNull(HttpBanguatRates.parse(reply.replace("7.62635", "abc").toByteArray()))
    }

    @Test
    fun `TC-INT-010-10 the stored rate serves a document of its date`() {
        val a = TestTenants.create()
        checkNotNull(job(Stub(BanguatRate(today(), BigDecimal("7.5"))), a).run())
        val found = tenantTransaction.execute(a) { service.on(today(), "USD") }
        assertEquals("BANGUAT", found?.source)
    }
}
