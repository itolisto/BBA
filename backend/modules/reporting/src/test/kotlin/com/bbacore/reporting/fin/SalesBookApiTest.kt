package com.bbacore.reporting.fin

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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-SAL-005 (the sales book, served here with the other books) and UC-INV-007 with the sales of UC-SAL-003 and UC-SAL-004. */
class SalesBookApiTest : AbstractApiTest() {
    @Autowired
    private lateinit var certifier: SimulatedCertifier

    @Autowired
    private lateinit var worker: FelOutboxJob

    @BeforeEach
    @AfterEach
    fun resetCertifier() {
        certifier.reset()
    }

    private val book = "/api/v1/reports/sales-book"

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.refused(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    /** A company that sells, written as the owner role (the sales tests' fixture, `integrations.sal.SalesCompany`, in short). */
    private inner class Shop {
        val tenant: UUID = TestTenants.create()
        private val region = TestDimensions.region(tenant, "01")
        val branch: UUID = TestDimensions.branch(tenant, region, "0101")
        private val accounts = LedgerSeed.chart(tenant)
        private var n = 100

        init {
            (today().minusDays(40).year..today().year).forEach { LedgerSeed.openYear(tenant, it) }
            listOf(
                "CASH" to "111010101",
                "RECEIVABLES" to "112010102",
                "SALES" to "411010201",
                "VAT_DEBIT" to "211020201",
                "COST_OF_SALES" to "511010101",
                "INVENTORY" to "113010201",
                "SALES_RETURNS" to "411010501",
            ).forEach { (role, code) ->
                owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${accounts.getValue(code)}')")
            }
        }

        val goods: UUID = product("PRODUCTO", 5_000)
        val service: UUID = product("SERVICIO", 10_000)
        val seller: TestClient = signedIn(tenant, "sale.read", "sale.create")
        val finance: TestClient = signedIn(tenant, "sale.read", "sale.void")
        val reader: TestClient = signedIn(tenant, "report.read", "sale.read", "product.read", "stock.read")
        val noteRequester: TestClient = signedIn(tenant, "sale.read", "sale_note.create")
        val noteAuthoriser: TestClient = signedIn(tenant, "sale.read", "sale_note.authorize")
        val noteVoider: TestClient = signedIn(tenant, "sale.read", "sale.void")

        /** A credit note on [sale]'s line 1 for [amount] cents, requested, authorised (and cancelled when [cancel]); its id. */
        fun note(
            sale: String,
            amount: Long,
            cancel: Boolean = false,
        ): String {
            val id =
                noteRequester
                    .post(
                        "/api/v1/sale-notes/credit",
                        """{"saleId":"$sale","reasonKind":"DESCUENTO","reason":"Descuento","noteDate":"${today()}",""" +
                            """"refundForm":"SALDO",""" +
                            """"lines":[{"saleLineNo":1,"amount":$amount}]}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")

            fun version() = noteAuthoriser.get("/api/v1/sale-notes/$id").read<Number>("$.version")
            noteAuthoriser
                .post("/api/v1/sale-notes/$id/authorize", "{}", mapOf("If-Match" to "\"${version()}\""))
                .andExpect(status().isOk)
            if (cancel) {
                noteVoider
                    .post("/api/v1/sale-notes/$id/void", """{"reason":"Error"}""", mapOf("If-Match" to "\"${version()}\""))
                    .andExpect(status().isOk)
            }
            return id
        }

        fun product(
            kind: String,
            price: Long,
        ): UUID {
            val id = UUID.randomUUID()
            owner(
                "INSERT INTO product (id, tenant_id, code, name, kind) VALUES ('$id', '$tenant', 'P-${++n}', 'Producto $n', '$kind')",
                "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$id', 0, $price)",
            )
            return id
        }

        fun opening(
            quantity: Long,
            value: Long,
            date: LocalDate,
        ) = owner(
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) " +
                "VALUES ('$tenant', '$goods', '$branch', '$date', 'APERTURA', $quantity, $value)",
        )

        /** An active credit customer, exempt when [exempt], named [name]. */
        fun customer(
            exempt: Boolean = false,
            name: String = "Cliente $n, S.A.",
            cui: String? = null,
        ): UUID {
            val id = UUID.randomUUID()
            val round = UUID.randomUUID()
            val k = ++n

            fun step(kind: String) =
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$tenant', '$round', '$kind', " +
                    "'${UUID.randomUUID()}', now())"
            owner(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) VALUES ('$round', '$tenant', " +
                    "'CUSTOMER', '$id', 1, now())",
                step("SUBMIT"),
                "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, id_kind, customer_type, " +
                    "fiscal_verified, " +
                    "credit_enabled, credit_limit, credit_days, vat_exempt, " +
                    "exemption_document, exemption_valid_until, segment, created_by, updated_by) " +
                    "VALUES ('$id', '$tenant', 'CLI-2026-${"%06d".format(
                        k,
                    )}', 'PENDIENTE_VALIDACION', '$round', '$name', " +
                    (if (cui == null) "'${5_700_000 + k}', 'NIT', 'EMPRESA'" else "'$cui', 'CUI', 'PERSONA'") +
                    ", true, true, 99999999999, 30, $exempt, ${if (exempt) {
                        "'EXE-$k', '${today().plusYears(
                            1,
                        )}'"
                    } else {
                        "NULL, NULL"
                    }}, 'INSTITUCIONAL', " +
                    "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
                step("VALIDATE"),
                "UPDATE customer SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
                step("APPROVE"),
                "UPDATE customer SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
            )
            return id
        }

        val customer: UUID by lazy { customer() }

        fun sale(
            lines: String,
            date: LocalDate = today(),
            customer: UUID = this.customer,
        ): String =
            seller
                .post(
                    "/api/v1/sales",
                    """{"customerId":"$customer","saleDate":"$date","branchId":"$branch","condition":"CREDITO","lines":[$lines]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")

        /** Slice 12d: a service per price sold, so each line is at its list price (BR-SAL-023: another needs a supervisor). */
        private val priced = mutableMapOf<Long, UUID>()

        fun service(price: Long = 11_200) =
            """{"productId":"${priced.getOrPut(price) { product("SERVICIO", price) }}","quantity":1000,"unitPrice":$price}"""

        fun goods(quantity: Long) = """{"productId":"$goods","quantity":$quantity}"""

        fun void(id: String): ResultActions {
            val page = finance.get("/api/v1/sales/$id")
            val version = page.read<Number>("$.version")
            // UC-SAL-004 E23: a void of goods says what happened to them.
            val goods = if (page.read("$.voidReturnsGoods")) ",\"goodsOutcome\":\"NO_SALIO\"" else ""
            return finance.post(
                "/api/v1/sales/$id/void",
                """{"reason":"Error de facturación"$goods}""",
                mapOf("If-Match" to "\"$version\"") + key(),
            )
        }

        fun owner(vararg sql: String) {
            TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { st -> sql.forEach { st.execute(it) } } }
        }
    }

    @Test
    fun `TC-SAL-005-05 a closed month's book never changes, a late certification, a cancellation and a rejection after the close`() {
        clock.setTo(Instant.parse("2026-10-20T18:00:00Z"))
        val shop = Shop()
        val other = Shop()
        val live = shop.sale(shop.service(11_200))
        val within = shop.sale(shop.service(5_600)).also { shop.void(it).andExpect(status().isOk) }
        val asked = shop.sale(shop.service(33_600))
        certifier.mode = SimulatedMode.UNREACHABLE
        shop.void(asked).andExpect(status().isOk).also { assertEquals("ANULACION_PENDIENTE", it.read<String>("$.felStatus")) }
        val certifiedLater = shop.sale(shop.service(22_400))
        val rejectedLater = other.sale(other.service(44_800))
        certifier.mode = SimulatedMode.SUCCEED
        val october = arrayOf("year" to "2026", "month" to "10")
        val declared = shop.reader.get(book, *october).andExpect(status().isOk)
        assertEquals(setOf(live, within, asked), declared.read<List<String>>("$.items[*].saleId").toSet())
        val otherDeclared =
            other.reader
                .get(book, *october)
                .andExpect(status().isOk)
                .body()

        // October closed by force on 1 December with both sales pending (UC-PER-003 A3 writes it so); the certifier then answers.
        listOf(shop, other).forEach {
            it.owner(
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = '2026-12-01T06:30:00Z', closed_by = NULL, forced = true, " +
                    "closed_with_pending = true, pending_snapshot = '[]', version = version + 1 WHERE year = 2026 AND month = 10",
            )
        }
        clock.setTo(Instant.parse("2026-12-01T15:00:00Z"))
        worker.runFor(shop.tenant)
        certifier.mode = SimulatedMode.REJECT
        worker.runFor(other.tenant)
        certifier.mode = SimulatedMode.SUCCEED

        fun fel(
            company: Shop,
            id: String,
        ) = TestTenants.query(company.tenant, "SELECT fel_status FROM sale WHERE id = ?::uuid", id).single()["fel_status"]
        assertEquals(
            listOf("ANULADO", "CERTIFICADO", "RECHAZADO"),
            listOf(fel(shop, asked), fel(shop, certifiedLater), fel(other, rejectedLater)),
        )

        val reader = signedIn(shop.tenant, "report.read", "sale.read")
        assertEquals(declared.body(), reader.get(book, *october).andExpect(status().isOk).body(), "October's book as declared")
        val otherReader = signedIn(other.tenant, "report.read", "sale.read")
        assertEquals(otherDeclared, otherReader.get(book, *october).andExpect(status().isOk).body())
        val december = reader.get(book, "year" to "2026", "month" to "12").andExpect(status().isOk)
        assertEquals(setOf(certifiedLater, asked), december.read<List<String>>("$.items[*].saleId").toSet())

        fun row(
            id: String,
            field: String,
        ) = december.read<List<Any>>("$.items[?(@.saleId == '$id')].$field").single()
        assertEquals(
            listOf("2026-10-20", "2026-12-01", false, 22_400),
            listOf("saleDate", "bookedOn", "reversal", "total").map { row(certifiedLater, it) },
            "certified after October closed: booked the day it was certified",
        )
        assertEquals(
            listOf("2026-10-20", "2026-12-01", true, false, -33_600),
            listOf("saleDate", "bookedOn", "reversal", "cancelled", "total").map { row(asked, it) },
            "its cancellation, a reversal row",
        )
        assertEquals(
            listOf(1, 0, 1, 22_400 - 33_600),
            listOf("validCount", "cancelledCount", "reversalCount", "total").map { december.read<Number>("$.summary.$it").toInt() },
        )
        val november = reader.get(book, "year" to "2026", "month" to "11").andExpect(status().isOk)
        assertEquals(0, november.read<List<Any>>("$.items").size)
        val otherDecember = otherReader.get(book, "year" to "2026", "month" to "12").andExpect(status().isOk)
        assertEquals(0, otherDecember.read<List<Any>>("$.items").size, "a rejected sale has no DTE, so no row and no reversal")

        // December closed, then October reopened and closed again (BR-PER-009): neither closed book changes (db-reviewer B1).
        val declaredDecember = december.body()
        shop.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = '2026-12-01T20:00:00Z', closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE year = 2026 AND month = 12",
        )
        shop.owner(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, forced = false, " +
                "closed_with_pending = false, pending_snapshot = NULL, version = version + 1 WHERE year = 2026 AND month = 10",
        )
        shop.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = '2026-12-01T21:00:00Z', closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE year = 2026 AND month = 10",
        )
        assertEquals(declaredDecember, reader.get(book, "year" to "2026", "month" to "12").andExpect(status().isOk).body())
        assertEquals(declared.body(), reader.get(book, *october).andExpect(status().isOk).body())
    }

    @Test
    fun `TC-SAL-005-07 a sale voided in the following month is a row at zero in its own month, which then closes`() {
        clock.setTo(Instant.parse("2026-10-20T18:00:00Z"))
        val shop = Shop()
        shop.opening(100_000, 300_000, today().withDayOfMonth(1))
        val sold = shop.sale(shop.goods(10_000) + "," + shop.service(11_200))
        clock.setTo(Instant.parse("2026-11-12T18:00:00Z"))
        val finance = signedIn(shop.tenant, "sale.read", "sale.void")
        val version = finance.get("/api/v1/sales/$sold").read<Number>("$.version")
        finance
            .post(
                "/api/v1/sales/$sold/void",
                """{"reason":"Error de facturación","goodsOutcome":"NO_SALIO"}""",
                mapOf("If-Match" to "\"$version\"") + key(),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.felStatus").value("ANULADO"))
        val reader = signedIn(shop.tenant, "report.read", "sale.read")
        val october = reader.get(book, "year" to "2026", "month" to "10").andExpect(status().isOk)
        assertEquals(listOf(sold), october.read<List<String>>("$.items[*].saleId"))
        assertEquals(
            listOf<Any>(true, false, 0),
            listOf("cancelled", "reversal", "total").map { october.read<Any>("$.items[0].$it") },
        )
        assertEquals(
            listOf(0, 1, 0, 0),
            listOf("validCount", "cancelledCount", "reversalCount", "total").map { october.read<Number>("$.summary.$it").toInt() },
        )
        val november = reader.get(book, "year" to "2026", "month" to "11").andExpect(status().isOk)
        assertEquals(0, november.read<List<Any>>("$.items").size)

        // October passes every check of its close, the goods having come back in November, and closes.
        val period =
            TestTenants.query(shop.tenant, "SELECT id, version FROM accounting_period WHERE year = 2026 AND month = 10").single()
        val closer =
            signedIn(shop.tenant, "period.read", "period.close", "sale.read", "cash.read", "bank.read", "stock.read", "journal.read")
        val checks = closer.get("/api/v1/periods/${period["id"]}/checks").andExpect(status().isOk)
        val codes = checks.read<List<String>>("$.items[*].code")
        assertTrue(codes.containsAll(listOf("SAL_SALES_FEL_WAITING", "JRN_BALANCE_DIFFERENCES", "TRE_RECONCILIATIONS_OPEN")), "$codes")
        assertEquals(emptyList<String>(), checks.read<List<String>>("$.items[?(@.passed == false)].code"))
        closer
            .post("/api/v1/periods/${period["id"]}/close", null, mapOf("If-Match" to "\"${period["version"]}\""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("CLOSED"))
    }

    @Test
    fun `TC-SAL-005-02 which sales and their columns`() {
        // The 2nd of the month: last month's last day is within the certifier's tolerance, so a sale can be dated there.
        val now = today()
        clock.setTo(
            now
                .withDayOfMonth(2)
                .atTime(12, 0)
                .atZone(ZoneId.of("America/Guatemala"))
                .toInstant(),
        )
        val shop = Shop()
        shop.opening(100_000, 300_000, today().minusMonths(1).withDayOfMonth(1))
        val taxed = shop.sale(shop.goods(10_000) + "," + shop.service(112_000))
        val exempt = shop.sale(shop.service(56_000), customer = shop.customer(exempt = true))
        certifier.mode = SimulatedMode.UNREACHABLE
        val pending = shop.sale(shop.service())
        certifier.mode = SimulatedMode.REJECT
        val rejected = shop.sale(shop.service())
        certifier.mode = SimulatedMode.SUCCEED
        val voided = shop.sale(shop.service(22_400))
        shop.void(voided).andExpect(status().isOk)
        val asked = shop.sale(shop.service(33_600))
        certifier.mode = SimulatedMode.UNREACHABLE
        shop.void(asked).andExpect(status().isOk).also { assertEquals("ANULACION_PENDIENTE", it.read<String>("$.felStatus")) }
        certifier.mode = SimulatedMode.SUCCEED
        val lastMonth = shop.sale(shop.service(), date = today().minusDays(2))
        // T-AR: a person identified by a CUI (provisional, N-22).
        val person = shop.sale(shop.service(11_200), customer = shop.customer(name = "Persona Ejemplo", cui = "0101234567890"))

        val answer =
            shop.reader.get(book, "year" to today().year.toString(), "month" to today().monthValue.toString()).andExpect(status().isOk)
        val ids = answer.read<List<String>>("$.items[*].saleId")
        assertEquals(setOf(taxed, exempt, voided, asked, person), ids.toSet())
        listOf(pending, rejected, lastMonth).forEach { assertFalse(it in ids) }

        fun row(id: String) = "$.items[?(@.saleId == '$id')]"
        val taxedGoods = answer.read<List<Number>>("${row(taxed)}.goodsBase").single().toLong()
        val taxedServices = answer.read<List<Number>>("${row(taxed)}.servicesBase").single().toLong()
        assertEquals(100_000L, taxedServices) // 112 000 IVA included
        assertTrue(taxedGoods > 0)
        assertEquals("FACT", answer.read<List<String>>("${row(taxed)}.dteType").single())
        assertEquals("NIT", answer.read<List<String>>("${row(taxed)}.receiverIdKind").single())
        assertEquals("CUI", answer.read<List<String>>("${row(person)}.receiverIdKind").single())
        assertEquals("0101234567890", answer.read<List<String>>("${row(person)}.receiverNit").single())
        assertEquals(56_000, answer.read<List<Number>>("${row(exempt)}.exempt").single().toInt())
        assertEquals(0, answer.read<List<Number>>("${row(exempt)}.servicesBase").single().toInt())
        assertEquals(true, answer.read<List<Boolean>>("${row(voided)}.cancelled").single())
        assertEquals(0, answer.read<List<Number>>("${row(voided)}.total").single().toInt())
        assertEquals(false, answer.read<List<Boolean>>("${row(asked)}.cancelled").single())
        assertEquals(33_600, answer.read<List<Number>>("${row(asked)}.total").single().toInt())
        // Chronological, then the DTE's series and number.
        val numbers = answer.read<List<String>>("$.items[*].dteNumber")
        assertEquals(numbers.sorted(), numbers)
        assertEquals(4, answer.read<Number>("$.summary.validCount").toInt())
        assertEquals(1, answer.read<Number>("$.summary.cancelledCount").toInt())
        val taxedTotal = answer.read<List<Number>>("${row(taxed)}.total").single().toLong()
        assertEquals(taxedTotal + 56_000 + 33_600 + 11_200, answer.read<Number>("$.summary.total").toLong())
        assertEquals(56_000, answer.read<Number>("$.summary.exempt").toInt())
        assertEquals(0, answer.read<Number>("$.summary.exports").toInt())
    }

    @Test
    fun `TC-SAL-005-06 a credit note is a negative NCRE row of its month`() {
        val shop = Shop()
        val sale = shop.sale(shop.service(112_000))
        val exemptSale = shop.sale(shop.service(56_000), customer = shop.customer(exempt = true))
        val note = shop.note(sale, 56_000)
        val cancelled = shop.note(sale, 11_200, cancel = true)
        val exemptNote = shop.note(exemptSale, 5_600)
        val answer =
            shop.reader.get(book, "year" to today().year.toString(), "month" to today().monthValue.toString()).andExpect(status().isOk)

        fun row(id: String) = "$.items[?(@.saleId == '$id')]"
        assertEquals(listOf("NCRE"), answer.read<List<String>>("${row(note)}.dteType"))
        assertEquals(-56_000L, answer.read<List<Number>>("${row(note)}.total").single().toLong())
        assertEquals(-50_000L, answer.read<List<Number>>("${row(note)}.servicesBase").single().toLong())
        assertEquals(0L, answer.read<List<Number>>("${row(note)}.exempt").single().toLong())
        assertEquals(listOf(true), answer.read<List<Boolean>>("${row(cancelled)}.cancelled"))
        assertEquals(0L, answer.read<List<Number>>("${row(cancelled)}.total").single().toLong())
        // A note on an exempt sale is all exempt, whatever the sale's own exempt figure.
        assertEquals(-5_600L, answer.read<List<Number>>("${row(exemptNote)}.exempt").single().toLong())
        assertEquals(0L, answer.read<List<Number>>("${row(exemptNote)}.servicesBase").single().toLong())
        // The summary subtracts the notes: 112 000 + 56 000 - 56 000 (the cancelled one is 0) - 5 600.
        assertEquals(112_000L + 56_000L - 56_000L - 5_600L, answer.read<Number>("$.summary.total").toLong())
        assertEquals(1, answer.read<Number>("$.summary.cancelledCount").toInt())
    }

    @Test
    fun `TC-SAL-005-03 paging, CSV and parameters`() {
        val shop = Shop()
        val formula = shop.customer(name = "=Cliente fórmula, S.A.")
        shop.sale(shop.service(), customer = formula)
        repeat(119) { shop.sale(shop.service()) }
        val year = today().year.toString()
        val month = today().monthValue.toString()
        val pages =
            (1..3).map { page ->
                shop.reader.get(book, "year" to year, "month" to month, "size" to "50", "page" to page.toString()).andExpect(status().isOk)
            }
        assertEquals(listOf(50, 50, 20), pages.map { it.read<List<Any>>("$.items").size })
        assertEquals(setOf(120), pages.map { it.read<Number>("$.summary.validCount").toInt() }.toSet())
        assertEquals(listOf(true, true, false), pages.map { it.read<Boolean>("$.page.hasNext") })
        val csv =
            shop.reader
                .getWith(book, mapOf("Accept" to "text/csv"), "year" to year, "month" to month)
                .andExpect(status().isOk)
                .andReturn()
                .response
        assertTrue(csv.getHeader("Content-Disposition")!!.contains("libro-de-ventas-$year-${"%02d".format(today().monthValue)}.csv"))
        val lines = csv.getContentAsString(Charsets.UTF_8).trim().lines()
        assertEquals(1 + 120 + 1, lines.size)
        assertTrue(lines.any { it.contains("\"'=Cliente fórmula, S.A.\"") }, "a formula is prefixed")
        assertTrue(lines.last().contains("120 vigentes · 0 anuladas") && lines.last().contains("13440.00"), lines.last())
        assertTrue(lines[1].contains("112.00"), lines[1])
        assertTrue(lines[0].contains("\"Interno\",\"Registrada\",\"Reversión\",\"Documento\",\"NIT o CUI\",\"Cliente\""), lines[0])
        assertTrue(lines[1].contains("\"NIT\""), lines[1])
        assertEquals(1, auditEvents(shop.tenant, "report.export").size)
        listOf(
            arrayOf("year" to year),
            arrayOf("year" to year, "month" to "13"),
            arrayOf("year" to "2025", "month" to "12"),
            arrayOf("year" to today().plusMonths(1).year.toString(), "month" to today().plusMonths(1).monthValue.toString()),
            arrayOf("year" to year, "month" to month, "sort" to "total"),
        ).forEach { shop.reader.get(book, *it).refused(400, "QUERY_PARAM_INVALID") }
        shop.reader.get(book, "year" to year, "month" to month, "size" to "201").refused(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-SAL-005-04 tenant isolation and no permission`() {
        val a = Shop()
        val b = Shop()
        a.sale(a.service())
        val mine = b.sale(b.service(22_400))
        val year = today().year.toString()
        val month = today().monthValue.toString()
        val answer = b.reader.get(book, "year" to year, "month" to month).andExpect(status().isOk)
        assertEquals(listOf(mine), answer.read<List<String>>("$.items[*].saleId"))
        assertEquals(22_400, answer.read<Number>("$.summary.total").toInt())
        b.seller.get(book, "year" to year, "month" to month).refused(403, "AUTH_FORBIDDEN").also {
            assertEquals("report.read", it.read<String>("$.params.permission"))
        }
        b.seller.getWith(book, mapOf("Accept" to "text/csv"), "year" to year, "month" to month).andExpect(status().isForbidden)
    }

    @Test
    fun `TC-SAL-003-26 the inventory book counts sales at their stock date (UC-INV-007)`() {
        val shop = Shop()
        val yesterday = today().minusDays(1)
        shop.opening(10_000, 100_000, today().minusMonths(1))

        fun valueAt(date: LocalDate): Long =
            shop.reader
                .get(
                    "/api/v1/inventory-book",
                    "date" to date.toString(),
                ).andExpect(status().isOk)
                .read<Number>("$.totalValue")
                .toLong()
        val sale = shop.sale(shop.goods(4_000), date = yesterday)
        assertEquals(100_000, valueAt(yesterday))
        assertEquals(60_000, valueAt(today()))
        shop.void(sale).andExpect(status().isOk)
        assertEquals(100_000, valueAt(today()))
        assertEquals(100_000, valueAt(yesterday))
    }
}
