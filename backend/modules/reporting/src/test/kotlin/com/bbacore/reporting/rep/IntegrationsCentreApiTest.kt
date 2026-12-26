package com.bbacore.reporting.rep

import com.bbacore.integrations.api.SimulatedCertifier
import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.sales.api.FelOutboxJob
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-INT-015 (the state of each connection) and UC-INT-016 (the FEL queue), slice 23c, BR-INT-011. */
class IntegrationsCentreApiTest : AbstractApiTest() {
    @Autowired
    private lateinit var certifier: SimulatedCertifier

    @Autowired
    private lateinit var worker: FelOutboxJob

    @BeforeEach
    @AfterEach
    fun resetCertifier() {
        certifier.reset()
    }

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    /** A company that sells services to one credit customer (the sales book test's fixture, in short). */
    private inner class Shop {
        val tenant: UUID = TestTenants.create()
        private val region = TestDimensions.region(tenant, "01")
        private val branch: UUID = TestDimensions.branch(tenant, region, "0101")
        private val accounts = LedgerSeed.chart(tenant)
        private var n = 100
        private var banks = 0

        init {
            (today().minusDays(40).year..today().year).forEach { LedgerSeed.openYear(tenant, it) }
            listOf(
                "CASH" to "111010101",
                "RECEIVABLES" to "112010102",
                "SALES" to "411010201",
                "VAT_DEBIT" to "211020201",
                "COST_OF_SALES" to "511010101",
                "INVENTORY" to "113010201",
            ).forEach { (role, code) ->
                owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${accounts.getValue(code)}')")
            }
        }

        /** Signed in at each use: a test moves the clock by days, past the 15 minutes of an access token. */
        private val seller: TestClient get() = signedIn(tenant, "sale.read", "sale.create")
        private val finance: TestClient get() = signedIn(tenant, "sale.read", "sale.void")

        private val customer: UUID by lazy {
            val id = UUID.randomUUID()
            val round = UUID.randomUUID()

            fun step(kind: String) =
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$tenant', '$round', '$kind', " +
                    "'${UUID.randomUUID()}', now())"
            owner(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) VALUES ('$round', '$tenant', " +
                    "'CUSTOMER', '$id', 1, now())",
                step("SUBMIT"),
                "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, id_kind, customer_type, " +
                    "fiscal_verified, credit_enabled, credit_limit, credit_days, vat_exempt, segment, created_by, updated_by) " +
                    "VALUES ('$id', '$tenant', 'CLI-2026-000001', 'PENDIENTE_VALIDACION', '$round', 'Cliente de prueba, S.A.', " +
                    "'5700001', 'NIT', 'EMPRESA', true, true, 99999999999, 30, false, 'INSTITUCIONAL', " +
                    "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
                step("VALIDATE"),
                "UPDATE customer SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
                step("APPROVE"),
                "UPDATE customer SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
            )
            id
        }

        private val priced = mutableMapOf<Long, UUID>()

        private fun service(price: Long): String {
            val id =
                priced.getOrPut(price) {
                    UUID.randomUUID().also {
                        owner(
                            "INSERT INTO product (id, tenant_id, code, name, kind) VALUES ('$it', '$tenant', 'P-${++n}', 'Servicio $n', 'SERVICIO')",
                            "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$it', 0, $price)",
                        )
                    }
                }
            return """{"productId":"$id","quantity":1000,"unitPrice":$price}"""
        }

        /** A sale of one service at [price]. */
        fun sale(price: Long): String =
            seller
                .post(
                    "/api/v1/sales",
                    """{"customerId":"$customer","saleDate":"${today()}","branchId":"$branch","condition":"CREDITO","lines":[${service(
                        price,
                    )}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")

        fun void(id: String): ResultActions {
            val page = finance.get("/api/v1/sales/$id")
            val version = page.read<Number>("$.version")
            val goods = if (page.read("$.voidReturnsGoods")) ",\"goodsOutcome\":\"NO_SALIO\"" else "" // UC-SAL-004 E23
            return finance.post("/api/v1/sales/$id/void", """{"reason":"Error"$goods}""", mapOf("If-Match" to "\"$version\"") + key())
        }

        fun owner(vararg sql: String) {
            TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { st -> sql.forEach { st.execute(it) } } }
        }

        /** A bank account on the next of the accounts 111020101..04, one ledger account for each. */
        fun bankAccount(
            name: String,
            active: Boolean = true,
        ): UUID {
            val id = UUID.randomUUID()
            val ledger = accounts.getValue("11102010${++banks}")
            owner(
                "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, active) " +
                    "VALUES ('$id', '$tenant', '$name', 'Banco', 'MONETARIA', '${++n}0', '$ledger', $active)",
            )
            return id
        }

        /** A statement of [bank] for a month, written as the owner role with the guards off (the import's own tests cover them). */
        fun statement(
            bank: UUID,
            year: Int,
            month: Int,
            status: String,
        ) = owner(
            "ALTER TABLE bank_statement DISABLE TRIGGER USER",
            "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, status, is_first, opening_balance, " +
                "closing_balance, " +
                "book_balance, outstanding_book_debits, outstanding_book_credits, outstanding_bank_credits, outstanding_bank_debits, " +
                "discarded_at, discarded_by) " +
                "VALUES ('${UUID.randomUUID()}', '$tenant', '$bank', $year, $month, '$status', false, NULL, " +
                (if (status == "CERRADO") "0, 0, 0, 0, 0, 0" else "NULL, NULL, NULL, NULL, NULL, NULL") +
                (if (status == "DESCARTADO") ", now(), '${UUID.randomUUID()}')" else ", NULL, NULL)"),
            "ALTER TABLE bank_statement ENABLE TRIGGER USER",
        )

        fun batch(
            name: String,
            at: String,
        ) = owner(
            "ALTER TABLE dte_import_batch DISABLE TRIGGER USER",
            "INSERT INTO dte_import_batch (id, tenant_id, source, file_name, line_count, row_count, skipped_count, omitted_count, " +
                "annulled_count, total, created_at) VALUES ('${UUID.randomUUID()}', '$tenant', 'CSV', '$name', 0, 0, 1, 0, 0, 0, '$at')",
            "ALTER TABLE dte_import_batch ENABLE TRIGGER USER",
        )
    }

    private val statusPath = "/api/v1/integrations/status"
    private val queue = "/api/v1/integrations/fel-queue"

    /** One certified sale, one rejected (certifier answered a day later), one waiting, one in cancellation; their ids by name. */
    private fun Shop.scenario(): Map<String, String> {
        certifier.mode = SimulatedMode.SUCCEED
        val certified = sale(5_600)
        val cancelling = sale(22_400)
        certifier.mode = SimulatedMode.UNREACHABLE
        val doomed = sale(33_600)
        clock.advance(Duration.ofDays(1))
        certifier.mode = SimulatedMode.REJECT
        worker.runFor(tenant)
        certifier.mode = SimulatedMode.UNREACHABLE
        void(cancelling).andExpect(status().isOk)
        val waiting = sale(11_200)
        certifier.mode = SimulatedMode.SUCCEED
        return mapOf("certified" to certified, "cancelling" to cancelling, "doomed" to doomed, "waiting" to waiting)
    }

    @Test
    fun `TC-INT-015-01 the figures of each card for the codes that read it, and tenants apart`() {
        clock.setTo(Instant.parse("2026-12-10T18:00:00Z"))
        val shop = Shop()
        val other = Shop()
        shop.scenario()

        val card = signedIn(shop.tenant, "sale.read").get(statusPath).andExpect(status().isOk)
        assertEquals("SIMULATED", card.read<String>("$.fel.connection"))
        assertEquals(30, card.read<Int>("$.fel.rejectedDays"))
        assertEquals(listOf(1, 1, 1), listOf("pending", "cancellationPending", "rejected").map { card.read<Int>("$.fel.$it") })
        card.andExpect(jsonPath("$.dte").doesNotExist()).andExpect(jsonPath("$.statements").doesNotExist())
        card.andExpect(jsonPath("$.banguat.latest").doesNotExist()).andExpect(jsonPath("$.banguat.lastFetch").doesNotExist())

        val second = signedIn(shop.tenant, "bank.read", "dte_import.read").get(statusPath).andExpect(status().isOk)
        second.andExpect(jsonPath("$.fel").doesNotExist())
        assertEquals(0, second.read<List<Any>>("$.dte.latestBatches").size)
        assertEquals(0, second.read<Int>("$.dte.alertBatchCount"))
        assertEquals(0, second.read<List<Any>>("$.statements.accounts").size)

        val none = signedIn(other.tenant, "sale.read").get(statusPath).andExpect(status().isOk)
        assertEquals(listOf(0, 0, 0), listOf("pending", "cancellationPending", "rejected").map { none.read<Int>("$.fel.$it") })
        // Any session reads the Banguat card; with no permission the other three are absent.
        signedIn(shop.tenant).get(statusPath).andExpect(status().isOk).andExpect(jsonPath("$.fel").doesNotExist())
        client().get(statusPath).andExpect(status().isUnauthorized)
    }

    @Test
    fun `TC-INT-015-02 the Banguat card shows the latest rate of the lookup's window, the card of the statements the latest per account`() {
        clock.setTo(Instant.parse("2026-12-10T18:00:00Z"))
        val shop = Shop()
        shop.owner(
            "INSERT INTO exchange_rate (id, tenant_id, currency, rate_date, rate, source, created_by, updated_by) " +
                "VALUES ('${UUID.randomUUID()}', '${shop.tenant}', 'USD', '2026-12-08', 7.626350, 'BANGUAT', '${UUID.randomUUID()}', NULL)",
        )
        val card = signedIn(shop.tenant).get(statusPath).andExpect(status().isOk)
        assertEquals("2026-12-08", card.read<String>("$.banguat.latest.rateDate"))
        assertEquals("7.626350", card.read<String>("$.banguat.latest.rate"))
        assertEquals("BANGUAT", card.read<String>("$.banguat.latest.source"))
        clock.setTo(Instant.parse("2026-12-20T18:00:00Z"))
        signedIn(shop.tenant).get(statusPath).andExpect(status().isOk).andExpect(jsonPath("$.banguat.latest").doesNotExist())
    }

    @Test
    fun `TC-INT-015-04 the statements card shows the newest live statement of each active account, the DTE card the latest batches`() {
        clock.setTo(Instant.parse("2026-12-10T18:00:00Z"))
        val shop = Shop()
        val first = shop.bankAccount("Cuenta A")
        shop.bankAccount("Cuenta B")
        val inactive = shop.bankAccount("Cuenta C", active = false)
        shop.statement(first, 2026, 10, "CERRADO")
        shop.statement(first, 2026, 11, "ABIERTO")
        shop.statement(first, 2026, 12, "DESCARTADO")
        shop.statement(inactive, 2026, 11, "ABIERTO")
        shop.batch("viejo.csv", "2026-12-01T12:00:00Z")
        shop.batch("nuevo.csv", "2026-12-09T12:00:00Z")

        val card = signedIn(shop.tenant, "bank.read", "dte_import.read").get(statusPath).andExpect(status().isOk)
        assertEquals(listOf("Cuenta A", "Cuenta B"), card.read<List<String>>("$.statements.accounts[*].name"))
        assertEquals(listOf(11), card.read<List<Int>>("$.statements.accounts[?(@.name == 'Cuenta A')].month"))
        assertEquals(listOf("ABIERTO"), card.read<List<String>>("$.statements.accounts[?(@.name == 'Cuenta A')].status"))
        assertEquals(listOf("nuevo.csv", "viejo.csv"), card.read<List<String>>("$.dte.latestBatches[*].fileName"))
        // The other company sees neither.
        val none = signedIn(Shop().tenant, "bank.read", "dte_import.read").get(statusPath).andExpect(status().isOk)
        assertEquals(0, none.read<List<Any>>("$.statements.accounts").size)
        assertEquals(0, none.read<List<Any>>("$.dte.latestBatches").size)
    }

    @Test
    fun `TC-INT-016-01 the queue lists the three states with attempts, filters, sorts and pages`() {
        clock.setTo(Instant.parse("2026-12-10T18:00:00Z"))
        val shop = Shop()
        val ids = shop.scenario()
        val reader = signedIn(shop.tenant, "sale.read")
        val all = reader.get(queue).andExpect(status().isOk)
        assertEquals(
            setOf(ids.getValue("waiting"), ids.getValue("cancelling"), ids.getValue("doomed")),
            all.read<List<String>>("$.items[*].saleId").toSet(),
        )

        fun state(id: String) = all.read<List<String>>("$.items[?(@.saleId == '$id')].state").single()
        assertEquals("PENDIENTE", state(ids.getValue("waiting")))
        assertEquals("ANULACION_PENDIENTE", state(ids.getValue("cancelling")))
        assertEquals("RECHAZADO", state(ids.getValue("doomed")))
        val waitingRow = "$.items[?(@.saleId == '${ids.getValue("waiting")}')]"
        assertEquals(1, all.read<List<Int>>("$waitingRow.attempts").single())
        assertEquals("UNREACHABLE", all.read<List<String>>("$waitingRow.lastError").single())
        assertEquals(1, all.read<List<Any>>("$waitingRow.nextAttemptAt").size)
        val doomedRow = "$.items[?(@.saleId == '${ids.getValue("doomed")}')]"
        assertEquals(1, all.read<List<Any>>("$doomedRow.rejectCode").size)
        assertNull(all.read<List<Any?>>("$doomedRow.nextAttemptAt").single(), "a rejected sale has no next attempt")

        val rejected = reader.get(queue, "state" to "RECHAZADO").andExpect(status().isOk)
        assertEquals(listOf(ids.getValue("doomed")), rejected.read<List<String>>("$.items[*].saleId"))
        val byAttempts = reader.get(queue, "sort" to "-attempts", "size" to "1").andExpect(status().isOk)
        byAttempts.andExpect(jsonPath("$.page.hasNext").value(true))
        reader
            .get(queue, "size" to "1", "page" to "3")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.page.hasNext").value(false))

        reader.get(queue, "state" to "OTRO").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
        reader.get(queue, "sort" to "total").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("SORT_FIELD_INVALID"))
        reader.get(queue, "size" to "201").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("PAGE_SIZE_INVALID"))
        reader.get(queue, "foo" to "1").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
    }

    @Test
    fun `TC-INT-016-02 a rejection leaves the queue after 30 days, another company never appears, the code is required`() {
        clock.setTo(Instant.parse("2026-12-10T18:00:00Z"))
        val shop = Shop()
        val other = Shop()
        shop.scenario()
        val reader = signedIn(shop.tenant, "sale.read")
        reader.get(queue, "state" to "RECHAZADO").andExpect(status().isOk).andExpect(jsonPath("$.items.length()").value(1))
        assertEquals(
            0,
            signedIn(other.tenant, "sale.read")
                .get(queue)
                .andExpect(status().isOk)
                .read<List<Any>>("$.items")
                .size,
        )
        clock.advance(Duration.ofDays(31))
        val later = signedIn(shop.tenant, "sale.read")
        later.get(queue, "state" to "RECHAZADO").andExpect(status().isOk).andExpect(jsonPath("$.items.length()").value(0))
        assertEquals(0, later.get(statusPath).andExpect(status().isOk).read<Int>("$.fel.rejected"))
        signedIn(shop.tenant, "bank.read").get(queue).andExpect(status().isForbidden)
        client().get(queue).andExpect(status().isUnauthorized)
    }
}
