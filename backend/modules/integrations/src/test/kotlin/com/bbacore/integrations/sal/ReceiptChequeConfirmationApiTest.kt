package com.bbacore.integrations.sal

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationContext
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

private const val CONFIRM = "receipt.confirm_cheque"

/**
 * UC-SAL-068 and UC-SAL-069 (V344 T-REF part 5a, BR-SAL-053): a cheque's funds confirmed by hand, with what that changes in
 * UC-SAL-007, UC-SAL-010, UC-SAL-011 and UC-SAL-012. The clock is noon of 2026-11-26 in Guatemala unless a test moves it; the
 * cheques are into the company's BI account.
 */
class ReceiptChequeConfirmationApiTest : SaleTestBase() {
    @Autowired
    private lateinit var context: ApplicationContext

    @Autowired
    private lateinit var tenants: TenantTransaction

    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private fun returns(c: SalesCompany): Returns = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }

    /** TESORERIA, as far as these use cases go: confirms and removes. */
    private fun confirmer(c: SalesCompany): TestClient = signedIn(c.tenant, RECEIPT_READ, CONFIRM, "bank.read", SALE_READ)

    private fun at(day: LocalDate) = clock.setTo(day.atTime(12, 0).atZone(ZoneId.of("America/Guatemala")).toInstant())

    private fun day(n: Int): LocalDate = LocalDate.of(2026, 11, n)

    private fun Returns.confirm(
        id: String,
        by: TestClient,
        fundsOn: LocalDate = c.today(),
        version: Long? = version(id),
        body: String = """{"fundsReleasedOn":"$fundsOn"}""",
    ): ResultActions = by.post("$RECEIPTS/$id/confirm-cheque", body, version?.let { ifMatch(it) } ?: emptyMap())

    private fun Returns.unconfirm(
        id: String,
        by: TestClient,
        version: Long? = version(id),
        body: String? = null,
    ): ResultActions = by.post("$RECEIPTS/$id/unconfirm-cheque", body, version?.let { ifMatch(it) } ?: emptyMap())

    private fun Returns.stored(id: String): List<Any?> =
        c
            .query("SELECT funds_released_on, funds_confirmed_at, funds_confirmed_by, version FROM receipt WHERE id = ?::uuid", id)
            .single()
            .values
            .toList()

    private fun entryCount(c: SalesCompany): Long = c.query("SELECT count(*) AS n FROM journal_entry").single()["n"].long()

    /**
     * [com.bbacore.sales] keeps the reader of a sale's money internal (part 5b reads it from inside the module), and only here are
     * there certified sales to collect: it is called by reflection, in the tenant's transaction.
     */
    private fun money(
        tenant: UUID,
        sale: String,
    ): Map<String, Any?>? {
        val reader = context.getBean("saleMoneyReceived")
        val of = reader.javaClass.getMethod("of", Collection::class.java)
        val found = tenants.execute(tenant) { of.invoke(reader, listOf(UUID.fromString(sale))) as Map<*, *> }
        val money = found.values.singleOrNull() ?: return null

        fun get(
            target: Any,
            name: String,
        ): Any? = target.javaClass.getMethod("get" + name.replaceFirstChar { it.uppercase() }).invoke(target)
        return listOf("received", "confirmed", "withheld", "latestFundsReleasedOn", "confirmedBy").associateWith { get(money, it) } +
            ("waiting" to (get(money, "waiting") as List<*>).map { get(it!!, "number") })
    }

    private fun number(
        c: SalesCompany,
        receipt: String,
    ): String = c.query("SELECT number FROM receipt WHERE id = ?::uuid", receipt).single()["number"] as String

    @Test
    fun `TC-SAL-068-02 treasury confirms a cheque and nothing is posted`() {
        val c = company()
        val r = returns(c)
        val treasury = confirmer(c)
        val sale = r.sale(500_000)
        val id = r.cheque(listOf(sale to 200_000L), cheque = "CHQ-000123")
        r.desk.receipt(id).andExpect(jsonPath("$.chequeConfirmation").value(null as Any?))
        val entries = entryCount(c)
        val balance = c.balance()

        r
            .confirm(id, treasury)
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.status").value("CONTABILIZADO"))
            .andExpect(jsonPath("$.chequeConfirmation.fundsReleasedOn").value("2026-11-26"))
            .andExpect(jsonPath("$.chequeConfirmation.confirmedAt").value(startsWith("2026-11-26T18:00:0")))
            .andExpect(jsonPath("$.chequeConfirmation.confirmedBy.id").value(c.idOf(treasury).toString()))
            .andExpect(jsonPath("$.chequeConfirmation.confirmedBy.name").isString)

        r.desk.receipt(id).andExpect(jsonPath("$.chequeConfirmation.fundsReleasedOn").value("2026-11-26"))
        assertEquals(entries, entryCount(c), "no entry")
        assertEquals(balance, c.balance(), "no balance moves")
        assertEquals(300_000L, r.saleBalance(sale))
        val event = auditEvents(c.tenant, "receipt.confirm_cheque").single()
        assertEquals("INFO", event.severity)
        assertEquals("receipt", event.entityType)
        assertEquals(number(c, id), JsonPath.read<String>(event.after, "$.number"))
        assertEquals("CHQ-000123", JsonPath.read<String>(event.after, "$.cheque"))
        assertEquals(200_000, JsonPath.read<Int>(event.after, "$.amount"))
        assertEquals("2026-11-26", JsonPath.read<String>(event.after, "$.fundsReleasedOn"))
        assertEquals(1, JsonPath.read<List<Any>>(event.after, "$.applications").size)
    }

    @Test
    fun `TC-SAL-068-03 only a posted unconfirmed cheque (E3, E4, E5)`() {
        val c = company()
        val r = returns(c)
        val treasury = confirmer(c)
        val d = r.desk
        val sale = r.sale(500_000)
        val transfer = d.recorded(d.body(listOf(sale to 10_000L), form = "TRANSFERENCIA", bank = c.bank))
        val voided = r.cheque(listOf(sale to 10_000L))
        d.void(voided).andExpect(status().isOk)
        val returned = r.cheque(listOf(sale to 10_000L))
        r.returned(returned)
        val confirmed = r.cheque(listOf(sale to 10_000L))
        r.confirm(confirmed, treasury).andExpect(status().isOk)
        val before = listOf(transfer, voided, returned, confirmed).map { r.stored(it) }

        r
            .confirm(transfer, treasury)
            .expectError(422, "SAL_RECEIPT_NOT_CHEQUE")
            .andExpect(jsonPath("$.params.form").value("TRANSFERENCIA"))
        r.confirm(voided, treasury).expectError(409, "SAL_RECEIPT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("ANULADO"))
        r
            .confirm(returned, treasury)
            .expectError(409, "SAL_RECEIPT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("DEVUELTO"))
        r.confirm(confirmed, treasury).expectError(409, "SAL_CHEQUE_ALREADY_CONFIRMED")

        assertEquals(before, listOf(transfer, voided, returned, confirmed).map { r.stored(it) })
        assertEquals(1, auditEvents(c.tenant, "receipt.confirm_cheque").size)
    }

    @Test
    fun `TC-SAL-068-04 the date is from the receipt's to today (E6)`() {
        val c = company()
        at(day(24))
        val id = returns(c).let { it.cheque(listOf(it.sale(500_000, date = day(24)) to 10_000L), date = day(24)) }
        at(day(26))
        val r = returns(c)
        val treasury = confirmer(c)
        for (date in listOf(day(23), day(27))) {
            r
                .confirm(id, treasury, date)
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].params.min").value("2026-11-24"))
                .andExpect(jsonPath("$.fieldErrors[0].params.max").value("2026-11-26"))
                .also { assertEquals(setOf("fundsReleasedOn" to "OUT_OF_RANGE"), it.fieldErrors()) }
        }
        val bodies =
            listOf(
                "{}" to ("fundsReleasedOn" to "REQUIRED"),
                """{"fundsReleasedOn":"26/11/2026"}""" to ("fundsReleasedOn" to "INVALID_FORMAT"),
                """{"fundsReleasedOn":"2026-11-26","note":"x"}""" to ("note" to "UNKNOWN_FIELD"),
            )
        for ((body, error) in bodies) {
            r.confirm(id, treasury, body = body).expectError(400, "VALIDATION_FAILED").also {
                assertEquals(setOf(error), it.fieldErrors())
            }
        }
        assertEquals(1L, r.version(id), "nothing changed")
        for (date in listOf(day(24), day(26))) {
            r.confirm(id, treasury, date).andExpect(status().isOk)
            r.unconfirm(id, treasury).andExpect(status().isOk)
        }
    }

    @Test
    fun `TC-SAL-068-05 a stale or missing version (E7)`() {
        val c = company()
        val r = returns(c)
        val treasury = confirmer(c)
        val id = r.cheque(listOf(r.sale(500_000) to 10_000L))
        r.confirm(id, treasury, version = 0).expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        r.confirm(id, treasury, version = null).expectError(428, "VERSION_REQUIRED")
        assertEquals(1L, r.version(id))
        assertNull(r.stored(id).first())
    }

    @Test
    fun `TC-SAL-068-06 permissions, bank read and tenant isolation (E1, E2)`() {
        val c = company()
        val r = returns(c)
        val id = r.cheque(listOf(r.sale(500_000) to 10_000L))
        val other = company()
        val stranger = confirmer(other)
        val noBank = signedIn(c.tenant, RECEIPT_READ, CONFIRM)
        for (action in listOf("confirm-cheque", "unconfirm-cheque")) {
            val body = if (action == "confirm-cheque") """{"fundsReleasedOn":"2026-11-26"}""" else null

            fun call(
                by: TestClient,
                receipt: String = id,
            ) = by.post("$RECEIPTS/$receipt/$action", body, ifMatch(1))
            call(r.finance).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(CONFIRM))
            call(noBank).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("bank.read"))
            call(stranger).expectError(404, "RESOURCE_NOT_FOUND")
            call(confirmer(c), "abc").expectError(404, "RESOURCE_NOT_FOUND")
        }
        assertEquals(1L, r.version(id))
        assertNull(r.stored(id).first())
    }

    @Test
    fun `TC-SAL-068-07 two confirmations at once (E5)`() {
        val c = company()
        val r = returns(c)
        val first = confirmer(c)
        val second = confirmer(c)
        val sale = r.sale(500_000)
        repeat(3) {
            val id = r.cheque(listOf(sale to 10_000L))
            val answers = r.desk.concurrently({ r.confirm(id, first, version = 1) }, { r.confirm(id, second, version = 1) })
            assertEquals(listOf(200, 409), answers.map { it.httpStatus() }.sorted())
            answers.single { it.httpStatus() == 409 }.expectError(409, "SAL_CHEQUE_ALREADY_CONFIRMED")
            assertEquals(2L, r.version(id))
        }
        assertEquals(3, auditEvents(c.tenant, "receipt.confirm_cheque").size)
    }

    @Test
    fun `TC-SAL-068-08 the database refuses hand-made rows (BR-SAL-053)`() {
        val c = company()
        val r = returns(c)
        val treasury = confirmer(c)
        val sale = r.sale(500_000)
        val transfer = r.desk.recorded(r.desk.body(listOf(sale to 10_000L), form = "TRANSFERENCIA", bank = c.bank))
        val posted = r.cheque(listOf(sale to 10_000L))
        val confirmed = r.cheque(listOf(sale to 10_000L))
        r.confirm(confirmed, treasury).andExpect(status().isOk)
        val voided = r.cheque(listOf(sale to 10_000L))
        r.desk.void(voided).andExpect(status().isOk)
        val returned = r.cheque(listOf(sale to 10_000L))
        r.confirm(returned, treasury).andExpect(status().isOk)
        r.returned(returned)
        val person = UUID.randomUUID()
        val at = "'2026-11-26T18:00:00Z'"

        fun confirmation(
            day: String = "'2026-11-26'",
            time: String = at,
            by: String = "'$person'",
            writer: String = "'$person'",
            extra: String = "",
            written: String = time,
        ) = "funds_released_on = $day, funds_confirmed_at = $time, funds_confirmed_by = $by, updated_by = $writer, " +
            "updated_at = coalesce($written, updated_at)$extra"

        fun refused(
            receipt: String,
            set: String,
            by: String,
        ) {
            val before = r.stored(receipt)
            val error = c.ownerError("UPDATE receipt SET $set, version = version + 1 WHERE id = '$receipt'")
            assertNotNull(error, set)
            assertTrue(error!!.contains(by), "$set: $error")
            assertEquals(before, r.stored(receipt))
        }
        refused(transfer, confirmation(), "receipt_funds_confirmation_ck")
        refused(posted, confirmation(time = "NULL", by = "NULL"), "receipt_funds_confirmation_ck")
        refused(posted, confirmation(day = "'2026-11-25'"), "receipt_funds_released_on_ck")
        refused(posted, confirmation(day = "'2026-11-27'"), "receipt_funds_released_on_ck")
        // 05:00 UTC of the 27th is still the 26th in Guatemala.
        refused(posted, confirmation(day = "'2026-11-27'", time = "'2026-11-27T05:00:00Z'"), "receipt_funds_released_on_ck")
        refused(posted, confirmation(writer = "'${UUID.randomUUID()}'"), "made by the person who writes it")
        // A time that is not the update's: a confirmation cannot be dated ahead by hand.
        refused(posted, confirmation(time = "'2099-01-01T18:00:00Z'", written = at), "when it is written")
        refused(posted, confirmation(extra = ", amount = amount + 1"), "changes only its own columns")
        refused(confirmed, confirmation(), "never changed")
        refused(voided, confirmation(), "is not a change of BR-SAL-020")
        refused(returned, "funds_released_on = NULL, funds_confirmed_at = NULL, funds_confirmed_by = NULL", "BR-SAL-020")
        refused(returned, "status = 'CONTABILIZADO'", "leaves the cheque unconfirmed")
        val inserted =
            c.ownerError(
                "INSERT INTO receipt SELECT (jsonb_populate_record(r, jsonb_build_object('id', '${UUID.randomUUID()}', " +
                    "'number', 'REC-2026-999999', 'funds_released_on', '2026-11-26', 'funds_confirmed_at', $at, " +
                    "'funds_confirmed_by', '$person'))).* FROM receipt r WHERE id = '$posted'",
            )
        assertTrue(inserted!!.contains("inserted with its cheque unconfirmed"), inserted)
    }

    @Test
    fun `TC-SAL-068-09 the money of a sale with its cheques confirmed or not (BR-SAL-053)`() {
        val c = company()
        val r = returns(c)
        val treasury = confirmer(c)
        val d = r.desk
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val customer = c.customer()
        c.owner("UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '$customer'")
        val sale = r.sale(600_000, customer)
        assertNull(money(c.tenant, sale), "nothing collected")
        val withholding =
            """"vatWithheld":{"amount":4000,"certificateNumber":"CR-1","certificateDate":"2026-11-26"}"""
        d
            .record(
                """{"customerId":"$customer","receiptDate":"2026-11-26","form":"TRANSFERENCIA","bankAccountId":"${c.bank}",""" +
                    """"reference":"TRF-1","amount":296000,"applications":[{"saleId":"$sale","amount":300000,$withholding}]}""",
            ).andExpect(status().isCreated)
        val first = r.cheque(listOf(sale to 100_000L), customer)
        val second = r.cheque(listOf(sale to 50_000L), customer)
        r.confirm(first, treasury).andExpect(status().isOk)

        fun expected(
            received: Long,
            confirmed: Long,
            latest: LocalDate?,
            by: Set<UUID>,
            waiting: List<String>,
        ) = mapOf(
            "received" to received,
            "confirmed" to confirmed,
            "withheld" to 4_000L,
            "latestFundsReleasedOn" to latest,
            "confirmedBy" to by,
            "waiting" to waiting,
        )
        val who = setOf(c.idOf(treasury))
        assertEquals(expected(446_000, 396_000, day(26), who, listOf(number(c, second))), money(c.tenant, sale))
        r.confirm(second, treasury).andExpect(status().isOk)
        assertEquals(expected(446_000, 446_000, day(26), who, emptyList()), money(c.tenant, sale))
        d.void(first).andExpect(status().isOk)
        assertEquals(expected(346_000, 346_000, day(26), who, emptyList()), money(c.tenant, sale))
        r.returned(second)
        assertEquals(expected(296_000, 296_000, null, emptySet(), emptyList()), money(c.tenant, sale))
        assertNull(money(company().tenant, sale), "another tenant reads nothing")
    }

    @Test
    fun `TC-SAL-069-01 the confirmation is removed and made again`() {
        val c = company()
        at(day(24))
        val id = returns(c).let { it.cheque(listOf(it.sale(500_000, date = day(24)) to 10_000L), date = day(24)) }
        at(day(26))
        val r = returns(c)
        val treasury = confirmer(c)
        r.confirm(id, treasury, day(24)).andExpect(status().isOk)
        val entries = entryCount(c)
        val balance = c.balance()
        r
            .unconfirm(id, treasury)
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"3\""))
            .andExpect(jsonPath("$.chequeConfirmation").value(null as Any?))
        assertEquals(listOf(null, null, null, 3L), r.stored(id))
        assertEquals(entries, entryCount(c))
        assertEquals(balance, c.balance())
        val event = auditEvents(c.tenant, "receipt.unconfirm_cheque").single()
        assertEquals("INFO", event.severity)
        assertEquals("2026-11-24", JsonPath.read<String>(event.before, "$.fundsReleasedOn"))
        assertEquals(c.idOf(treasury).toString(), JsonPath.read<String>(event.before, "$.confirmedBy"))
        r
            .confirm(id, treasury, day(25))
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"4\""))
            .andExpect(jsonPath("$.chequeConfirmation.fundsReleasedOn").value("2026-11-25"))
    }

    @Test
    fun `TC-SAL-069-02 what has no confirmation to remove (E3, E4, E5)`() {
        val c = company()
        val r = returns(c)
        val treasury = confirmer(c)
        val sale = r.sale(500_000)
        val unconfirmed = r.cheque(listOf(sale to 10_000L))
        val transfer = r.desk.recorded(r.desk.body(listOf(sale to 10_000L), form = "TRANSFERENCIA", bank = c.bank))
        val voided = r.cheque(listOf(sale to 10_000L))
        r.confirm(voided, treasury).andExpect(status().isOk)
        r.desk.void(voided).andExpect(status().isOk)
        val returned = r.cheque(listOf(sale to 10_000L))
        r.confirm(returned, treasury).andExpect(status().isOk)
        r.returned(returned)
        val confirmed = r.cheque(listOf(sale to 10_000L))
        r.confirm(confirmed, treasury).andExpect(status().isOk)
        val all = listOf(unconfirmed, transfer, voided, returned, confirmed)
        val before = all.map { r.stored(it) }

        r.unconfirm(unconfirmed, treasury).expectError(409, "SAL_CHEQUE_NOT_CONFIRMED")
        r.unconfirm(transfer, treasury).expectError(422, "SAL_RECEIPT_NOT_CHEQUE")
        r.unconfirm(voided, treasury).expectError(409, "SAL_RECEIPT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("ANULADO"))
        r
            .unconfirm(returned, treasury)
            .expectError(409, "SAL_RECEIPT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("DEVUELTO"))
        r.unconfirm(confirmed, treasury, version = 1).expectError(412, "VERSION_CONFLICT")
        r.unconfirm(confirmed, treasury, version = null).expectError(428, "VERSION_REQUIRED")
        r.unconfirm(confirmed, treasury, body = """{"reason":"x"}""").expectError(400, "VALIDATION_FAILED").also {
            assertEquals(setOf("reason" to "UNKNOWN_FIELD"), it.fieldErrors())
        }
        assertEquals(before, all.map { r.stored(it) })
        assertTrue(auditEvents(c.tenant, "receipt.unconfirm_cheque").isEmpty())
    }

    @Test
    fun `TC-SAL-069-03 removal needs the permissions and the tenant (E1, E2)`() {
        val c = company()
        val r = returns(c)
        val treasury = confirmer(c)
        val id = r.cheque(listOf(r.sale(500_000) to 10_000L))
        r.confirm(id, treasury).andExpect(status().isOk)
        r
            .unconfirm(id, r.accountant)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(CONFIRM))
        r
            .unconfirm(id, signedIn(c.tenant, RECEIPT_READ, CONFIRM))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("bank.read"))
        r.unconfirm(id, confirmer(company()), version = 2).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(2L, r.version(id))
        assertNotNull(r.stored(id).first())
    }

    @Test
    fun `TC-SAL-007-08 the list of cheques waiting for confirmation (A2)`() {
        val c = company()
        val r = returns(c)
        val treasury = confirmer(c)
        val d = r.desk
        val sale = r.sale(500_000)
        val unconfirmed = r.cheque(listOf(sale to 10_000L))
        val confirmed = r.cheque(listOf(sale to 20_000L))
        r.confirm(confirmed, treasury).andExpect(status().isOk)
        val voided = r.cheque(listOf(sale to 30_000L))
        d.void(voided).andExpect(status().isOk)
        val transfer = d.recorded(d.body(listOf(sale to 40_000L), form = "TRANSFERENCIA", bank = c.bank))

        fun ids(vararg query: Pair<String, String>): List<String> =
            treasury.get(RECEIPTS, *query).andExpect(status().isOk).read("$.items[*].id")
        assertEquals(listOf(unconfirmed), ids("awaitingConfirmation" to "true"))
        assertEquals(listOf(confirmed, voided, transfer), ids("awaitingConfirmation" to "false", "sort" to "amount"))
        assertEquals(listOf(unconfirmed), ids("awaitingConfirmation" to "true", "customerId" to c.credit.toString(), "form" to "CHEQUE"))
        assertEquals(emptyList<String>(), ids("awaitingConfirmation" to "true", "form" to "TRANSFERENCIA"))
        treasury
            .get(RECEIPTS, "sort" to "amount")
            .andExpect(jsonPath("$.items[0].chequeConfirmation").value(null as Any?))
            .andExpect(jsonPath("$.items[1].chequeConfirmation.fundsReleasedOn").value("2026-11-26"))
        treasury
            .get(RECEIPTS, "awaitingConfirmation" to "yes")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("awaitingConfirmation"))
    }

    @Test
    fun `TC-SAL-010-16 a voided receipt keeps its confirmation (A5)`() {
        val c = company()
        val r = returns(c)
        val treasury = confirmer(c)
        val sale = r.sale(500_000)
        val id = r.cheque(listOf(sale to 10_000L))
        r.confirm(id, treasury).andExpect(status().isOk)
        r.desk
            .void(id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ANULADO"))
            .andExpect(jsonPath("$.chequeConfirmation.fundsReleasedOn").value("2026-11-26"))
        treasury.get(RECEIPTS, "awaitingConfirmation" to "true").andExpect(jsonPath("$.items.length()").value(0))
        assertNull(money(c.tenant, sale))
    }

    @Test
    fun `TC-SAL-011-23 a confirmed cheque is returned all the same (A6)`() {
        val c = company()
        val r = returns(c)
        val treasury = confirmer(c)
        val sale = r.sale(500_000)
        val id = r.cheque(listOf(sale to 10_000L))
        r.confirm(id, treasury).andExpect(status().isOk)
        r
            .returned(id)
            .andExpect(jsonPath("$.status").value("DEVUELTO"))
            .andExpect(jsonPath("$.chequeConfirmation.fundsReleasedOn").value("2026-11-26"))
        assertEquals(500_000L, r.saleBalance(sale))
        assertNull(money(c.tenant, sale))
    }

    @Test
    fun `TC-SAL-012-15 a voided return leaves the cheque to confirm again (A3)`() {
        val c = company()
        val r = returns(c)
        val treasury = confirmer(c)
        val sale = r.sale(500_000)
        val id = r.cheque(listOf(sale to 10_000L))
        r.confirm(id, treasury).andExpect(status().isOk)
        r.returned(id)
        r
            .voidReturn(id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("CONTABILIZADO"))
            .andExpect(jsonPath("$.chequeConfirmation").value(null as Any?))
        treasury.get(RECEIPTS, "awaitingConfirmation" to "true").andExpect(jsonPath("$.items[0].id").value(id))
        val before = auditEvents(c.tenant, "receipt.return_void").single().before
        assertEquals("2026-11-26", JsonPath.read<String>(before, "$.fundsReleasedOn"))
        assertEquals(c.idOf(treasury).toString(), JsonPath.read<String>(before, "$.confirmedBy"))
        r.confirm(id, treasury).andExpect(status().isOk)
    }
}
