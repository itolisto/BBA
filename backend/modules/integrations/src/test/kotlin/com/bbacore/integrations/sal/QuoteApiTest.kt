package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.integrations.dte.concurrently
import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.Connection
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

internal const val QUOTES = "/api/v1/quotes"

private const val RACES = 3

/** UC-SAL-020..024 (quotes, BR-SAL-030) and UC-SAL-003's revision 15a (a sale converts a quote, BR-SAL-031). */
class QuoteApiTest : SaleTestBase() {
    private fun SalesCompany.quoteBody(
        lines: List<String> = listOf(line()),
        party: String = """"customerId":"$credit"""",
        date: LocalDate = today(),
        extra: String = "",
    ) = """{"quoteDate":"$date","branchId":"$b1",$party,""" + (if (extra.isEmpty()) "" else "$extra,") +
        """"lines":[${lines.joinToString(",")}]}"""

    private fun SalesCompany.createQuote(body: String = quoteBody()): ResultActions = seller.post(QUOTES, body, key())

    private fun SalesCompany.quoted(body: String = quoteBody()): String = createQuote(body).andExpect(status().isCreated).read("$.id")

    private fun SalesCompany.quote(id: String): ResultActions = auditor.get("$QUOTES/$id").andExpect(status().isOk)

    private fun SalesCompany.quoteVersion(id: String): Long = quote(id).read<Number>("$.version").toLong()

    private fun SalesCompany.cancelQuote(
        id: String,
        version: Long = quoteVersion(id),
    ): ResultActions = seller.post("$QUOTES/$id/cancel", """{"reason":"El cliente desistió"}""", ifMatch(version))

    private fun SalesCompany.convert(
        quote: String,
        customer: UUID = credit,
    ): ResultActions = issue(body(customer = customer, extra = """"quoteId":"$quote""""))

    // ---- UC-SAL-022 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-022-01 a customer's quote is created ABIERTA, numbered COT, priced at the list price, valid 15 days, audited`() {
        val c = company()
        val answer =
            c.createQuote(
                // The service itself at a price of its own (the fixture's `line` would sell another service at its list price, 12d).
                c.quoteBody(
                    listOf(c.line(c.goods, 2_000), """{"productId":"${c.service}","quantity":1000,"unitPrice":600000}"""),
                    extra = """"discount":1000""",
                ),
            )
        answer.andExpect(status().isCreated)
        val id = answer.read<String>("$.id")
        assertEquals("$QUOTES/$id", answer.andReturn().response.getHeader("Location"))
        assertEquals("\"1\"", answer.andReturn().response.getHeader("ETag"))
        assertEquals("COT-${c.today().year}-000001", answer.read("$.number"))
        assertEquals("ABIERTA", answer.read("$.status"))
        assertEquals(15, answer.read<Int>("$.validityDays"))
        assertEquals(c.today().plusDays(15).toString(), answer.read("$.validUntil"))
        assertEquals(c.credit.toString(), answer.read("$.customer.id"))
        assertNull(answer.read<Any?>("$.prospect"))
        // The goods at their list price, the tier (5 000 a unit, two units), the service at the price sent: 10 000 + 600 000, less 1 000.
        assertEquals(listOf(5_000, 600_000), answer.read<List<Int>>("$.lines[*].unitPrice"))
        assertEquals(listOf(5_000, 520_000), answer.read<List<Int>>("$.lines[*].listPrice"))
        assertEquals(610_000, answer.read<Int>("$.subtotal"))
        assertEquals(1_000, answer.read<Int>("$.discount"))
        assertEquals(609_000, answer.read<Int>("$.total"))
        assertEquals(609_000, answer.read<Int>("$.base") + answer.read<Int>("$.vat"))
        assertEquals(1_000, answer.read<List<Int>>("$.lines[*].discount").sum())
        assertEquals(emptyList<Any>(), answer.read<List<Any>>("$.sales"))
        assertNull(answer.read<Any?>("$.sale"))
        val event = auditEvents(c.tenant, "quote.create").single()
        assertEquals(UUID.fromString(id), event.entityId)
        assertTrue(event.after!!.contains("COT-${c.today().year}-000001"))
        // It moves nothing: no entry, no stock, no balance.
        assertEquals(0, c.balance())
    }

    @Test
    fun `TC-SAL-022-14 a line without a price takes the list price at the quote's branch, the branch's own price first`() {
        val c = company()
        // Slice 12d (UC-INV-024, BR-INV-024): the good has its own price at the first branch; the second keeps the tier (5 000).
        signedIn(c.tenant, "sale_price.update", "product.read", "stock_cost.read")
            .put("/api/v1/products/${c.goods}/branch-prices/${c.b1}", """{"unitPrice":4800,"reason":"Precio de la zona"}""", "\"0\"")
            .andExpect(status().isOk)
        val atBranch = c.createQuote(c.quoteBody(listOf(c.line(c.goods, 2_000)))).andExpect(status().isCreated)
        assertEquals(listOf(4_800), atBranch.read<List<Int>>("$.lines[*].unitPrice"))
        assertEquals(listOf(4_800), atBranch.read<List<Int>>("$.lines[*].listPrice"))
        val other =
            c
                .createQuote(c.quoteBody(listOf(c.line(c.goods, 2_000))).replace(c.b1.toString(), c.b2.toString()))
                .andExpect(status().isCreated)
        assertEquals(listOf(5_000), other.read<List<Int>>("$.lines[*].listPrice"))
        // Converted at the first branch at that price, the sale is at its list price: no supervisor.
        c
            .issue(c.body(listOf(c.line(c.goods, 2_000, 4_800)), extra = """"quoteId":"${atBranch.read<String>("$.id")}""""))
            .andExpect(status().isCreated)
    }

    @Test
    fun `TC-SAL-022-02 a prospect's quote keeps a normalised NIT and a contact, and never an exemption`() {
        val c = company()
        val answer =
            c.createQuote(
                c.quoteBody(party = """"prospect":{"name":"  Seguridad Ñandú, S.A. ","nit":"0123456-k","contact":"Ana, 5555-1234"}"""),
            )
        answer.andExpect(status().isCreated)
        assertEquals("Seguridad Ñandú, S.A.", answer.read("$.prospect.name"))
        assertEquals("123456K", answer.read("$.prospect.nit"))
        assertEquals("Ana, 5555-1234", answer.read("$.prospect.contact"))
        assertNull(answer.read<Any?>("$.customer"))
        assertEquals(false, answer.read<Boolean>("$.vatExempt"))
    }

    @Test
    fun `TC-SAL-022-03 the body's errors come back together`() {
        val c = company()
        val neither = c.seller.post(QUOTES, """{"quoteDate":"${c.today()}","branchId":"${c.b1}","lines":[]}""", key())
        neither.expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("customerId" to "REQUIRED", "lines" to "OUT_OF_RANGE"), neither.fieldErrors())
        val both =
            c.createQuote(
                c.quoteBody(
                    party = """"customerId":"${c.credit}","prospect":{"name":"X","nit":"12-A4"}""",
                    date = c.today().plusDays(1),
                    extra = """"validityDays":0,"color":"azul"""",
                ),
            )
        both.expectError(400, "VALIDATION_FAILED")
        assertEquals(
            setOf(
                "prospect" to "NOT_ALLOWED_VALUE",
                "prospect.nit" to "INVALID_FORMAT",
                "quoteDate" to "OUT_OF_RANGE",
                "validityDays" to "OUT_OF_RANGE",
                "color" to "UNKNOWN_FIELD",
            ),
            both.fieldErrors(),
        )
        c.createQuote(c.quoteBody(date = LocalDate.of(2025, 12, 31))).expectError(400, "VALIDATION_FAILED")
        assertEquals(0L, c.query("SELECT count(*) AS n FROM quote").single()["n"])
    }

    @Test
    fun `TC-SAL-022-04 a customer that is not ACTIVO is quoted only as a prospect`() {
        val c = company()
        val pending = c.customer(status = "BLOQUEADO")
        c
            .createQuote(c.quoteBody(party = """"customerId":"$pending""""))
            .expectError(422, "SAL_CUSTOMER_NOT_ACTIVE")
            .also { assertEquals("BLOQUEADO", it.read("$.params.status")) }
        c.createQuote(c.quoteBody(party = """"customerId":"${UUID.randomUUID()}"""")).expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-SAL-022-05 a quote line names only an active product for sale (BR-INV-017)`() {
        val c = company()
        val other = c.product("PRODUCTO", 5_000)
        c.owner("UPDATE product SET sellable = false, version = version + 1 WHERE id = '$other'")
        c
            .createQuote(c.quoteBody(listOf(c.line(c.goods), c.line(other))))
            .expectError(422, "INV_PRODUCT_NOT_FOR_SALE")
        val inactive = c.product("PRODUCTO", 5_000, active = false)
        val answer = c.createQuote(c.quoteBody(listOf(c.line(inactive)))).expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("lines[0].productId" to "REFERENCE_INACTIVE"), answer.fieldErrors())
    }

    @Test
    fun `TC-SAL-022-06 a customer's exemption valid on the quote date takes no IVA, an ended one is taxed`() {
        val c = company()
        val exempt = c.customer(validUntil = c.today())
        val ended = c.customer(validUntil = c.today().minusDays(1))
        val free = c.createQuote(c.quoteBody(party = """"customerId":"$exempt"""")).andExpect(status().isCreated)
        assertEquals(true, free.read<Boolean>("$.vatExempt"))
        assertEquals(0, free.read<Int>("$.vat"))
        val taxed = c.createQuote(c.quoteBody(party = """"customerId":"$ended"""")).andExpect(status().isCreated)
        assertEquals(false, taxed.read<Boolean>("$.vatExempt"))
        assertTrue(taxed.read<Int>("$.vat") > 0)
    }

    @Test
    fun `TC-SAL-022-07 a replay answers the stored quote and creates nothing more`() {
        val c = company()
        val sent = key()
        val first =
            c.seller
                .post(QUOTES, c.quoteBody(), sent)
                .andExpect(status().isCreated)
                .read<String>("$.id")
        val again =
            c.seller
                .post(QUOTES, c.quoteBody(), sent)
                .andExpect(status().isCreated)
                .read<String>("$.id")
        assertEquals(first, again)
        assertEquals(1L, c.query("SELECT count(*) AS n FROM quote").single()["n"])
    }

    @Test
    fun `TC-SAL-022-08 writing a quote needs sale-create, reading it sale-read`() {
        val c = company()
        c.auditor.post(QUOTES, c.quoteBody(), key()).expectError(403, "AUTH_FORBIDDEN")
        val id = c.quoted()
        signedIn(c.tenant, "customer.read").get("$QUOTES/$id").expectError(403, "AUTH_FORBIDDEN")
        c.auditor.post("$QUOTES/$id/cancel", """{"reason":"x"}""", ifMatch(1)).expectError(403, "AUTH_FORBIDDEN")
    }

    /** [sql] as the owner role is refused, with a message naming [fragment]. */
    private fun SalesCompany.refused(
        fragment: String,
        vararg sql: String,
    ) {
        val error = ownerError(*sql)
        assertNotNull(error, sql.joinToString())
        assertTrue(error!!.contains(fragment), error)
    }

    /** An owner's insert of a copy of [sale] (a new id, `EMITIDA`, `PENDIENTE`, version 1, and [extra]) naming [quote]. */
    private fun copyNaming(
        sale: String,
        quote: String,
        extra: String = "",
    ) = "INSERT INTO sale SELECT (jsonb_populate_record(NULL::sale, to_jsonb(s) || jsonb_build_object('id', '${UUID.randomUUID()}', " +
        "'status', 'EMITIDA', 'fel_status', 'PENDIENTE', 'version', 1, $extra'quote_id', '$quote'))).* FROM sale s WHERE s.id = '$sale'"

    /** The message of [sql] run as the application role in a REPEATABLE READ transaction of the company, rolled back. */
    private fun repeatableRead(
        c: SalesCompany,
        sql: String,
    ): String =
        PostgresTestContainer.appConnection().use { connection ->
            connection.autoCommit = false
            connection.transactionIsolation = Connection.TRANSACTION_REPEATABLE_READ
            try {
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, c.tenant.toString())
                    it.execute()
                }
                runCatching { connection.createStatement().use { it.execute(sql) } }.exceptionOrNull()?.message ?: "accepted"
            } finally {
                connection.rollback()
            }
        }

    @Test
    fun `TC-SAL-022-09 the database keeps the rules of a quote for the owner role too`() {
        val c = company()
        val id = c.quoted()
        // Inserted ABIERTA at version 1 only.
        c.refused(
            "inserted ABIERTA at version 1",
            "INSERT INTO quote (id, tenant_id, number, quote_date, validity_days, customer_id, branch_id, vat_rate_bp, vat_exempt, " +
                "subtotal, discount, total, base_total, vat_total, line_count, status, cancel_reason, cancelled_at, cancelled_by, " +
                "created_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'COT-${c.today().year}-000099', '${c.today()}', 15, " +
                "'${c.credit}', '${c.b1}', 1200, false, 5000, 0, 5000, 4464, 536, 1, 'ANULADA', 'x', now(), '${UUID.randomUUID()}', " +
                "'${UUID.randomUUID()}')",
        )
        // The number never changes; a version goes up by one; a line is never updated; the totals are the lines' sums (at commit).
        c.refused("never change", "UPDATE quote SET number = 'COT-${c.today().year}-000077', version = version + 1 WHERE id = '$id'")
        c.refused("version goes up by one", "UPDATE quote SET notes = 'x' WHERE id = '$id'")
        c.refused("a line is never changed", "UPDATE quote_line SET description = 'x' WHERE quote_id = '$id'")
        c.refused(
            "line_count is",
            "INSERT INTO quote_line (tenant_id, quote_id, line_no, product_id, product_kind, quantity, list_price, unit_price, " +
                "discount, base, vat) VALUES ('${c.tenant}', '$id', 2, '${c.goods}', 'PRODUCTO', 1000, 5000, 5000, 0, 4464, 536)",
        )
        c.refused("line_count is", "DELETE FROM quote_line WHERE quote_id = '$id'")
        c.refused(
            "not its lines' sums",
            "UPDATE quote SET discount = 1, total = total - 1, base_total = base_total - 1, version = version + 1 WHERE id = '$id'",
        )
        // No delete; a prospect and a customer never together.
        c.refused("never deleted", "DELETE FROM quote WHERE id = '$id'")
        c.refused("quote_party_ck", "UPDATE quote SET prospect_name = 'X', version = version + 1 WHERE id = '$id'")
        // The guards refuse to run outside READ COMMITTED (their read of the live sale needs a fresh snapshot).
        assertTrue(repeatableRead(c, "UPDATE quote SET notes = 'x', version = version + 1 WHERE id = '$id'").contains("READ COMMITTED"))
        assertTrue(repeatableRead(c, "DELETE FROM quote_line WHERE quote_id = '$id'").contains("READ COMMITTED"))
        // A sale names only an ABIERTA quote of its own customer (sale_quote_check_tg).
        val sale = c.issued(c.body())
        val other = c.customer()
        val theirs = c.quoted(c.quoteBody(party = """"customerId":"$other""""))
        c.refused("is for another customer (BR-SAL-031)", copyNaming(sale, theirs))
        // A cancel changes only its own columns; then nothing changes, and no sale names it.
        c.refused(
            "a cancel changes only its own columns",
            "UPDATE quote SET status = 'ANULADA', cancel_reason = 'x', cancelled_at = now(), cancelled_by = created_by, " +
                "notes = 'x', version = version + 1 WHERE id = '$id'",
        )
        c.owner(
            "UPDATE quote SET status = 'ANULADA', cancel_reason = 'x', cancelled_at = now(), cancelled_by = created_by, " +
                "version = version + 1 WHERE id = '$id'",
        )
        c.refused(
            "a cancelled quote never changes",
            "UPDATE quote SET status = 'ABIERTA', cancel_reason = NULL, cancelled_at = NULL, cancelled_by = NULL, " +
                "version = version + 1 WHERE id = '$id'",
        )
        c.refused("not ABIERTA (BR-SAL-031)", copyNaming(sale, id))
        // A sale's quote is frozen once inserted (sale_guard).
        c.refused("BR-SAL-010", "UPDATE sale SET quote_id = '$theirs' WHERE id = '$sale'")
        // The application role cannot update a line nor delete a quote at all.
        assertEquals("42501", c.asApp("DELETE FROM quote WHERE id = '$theirs'"))
        assertEquals("42501", c.asApp("UPDATE quote_line SET quantity = 2 WHERE quote_id = '$theirs'"))
    }

    @Test
    fun `TC-SAL-022-10 a converted quote is frozen in the database, and has one live sale only`() {
        val c = company()
        val id = c.quoted()
        val sale = c.convert(id).andExpect(status().isCreated).read<String>("$.id")
        c.refused("a live sale names it", "UPDATE quote SET notes = 'x', version = version + 1 WHERE id = '$id'")
        c.refused("not converted", "DELETE FROM quote_line WHERE quote_id = '$id'")
        c.refused(
            "a live sale names it",
            "UPDATE quote SET status = 'ANULADA', cancel_reason = 'x', cancelled_at = now(), cancelled_by = created_by, " +
                "version = version + 1 WHERE id = '$id'",
        )
        // One live sale per quote: a partial unique index (a copy of the sale collides on its entry first, so its definition is read).
        assertEquals(
            "CREATE UNIQUE INDEX sale_quote_live_key ON public.sale USING btree (tenant_id, quote_id) " +
                "WHERE ((quote_id IS NOT NULL) AND (status = 'EMITIDA'::text))",
            c.query("SELECT indexdef FROM pg_indexes WHERE indexname = 'sale_quote_live_key'").single()["indexdef"],
        )
        assertEquals(1L, c.query("SELECT count(*) AS n FROM sale WHERE quote_id = ?", UUID.fromString(id)).single()["n"])
        c.refused("BR-SAL-010", "UPDATE sale SET quote_id = NULL WHERE id = '$sale'")
    }

    @Test
    fun `TC-SAL-022-13 two conversions at once, and a conversion against a cancel, answer one success and one 409`() {
        repeat(RACES) {
            val c = company()
            listOf(c.accountant, c.seller).forEach { it.hashCode() }
            val id = c.quoted()
            val answers =
                concurrently(
                    { c.issue(c.body(extra = """"quoteId":"$id""""), by = c.accountant) },
                    { c.issue(c.body(extra = """"quoteId":"$id""""), by = c.seller) },
                )
            assertEquals(listOf(201, 409), answers.map { it.httpStatus() }.sorted(), answers.joinToString { it.body() })
            assertEquals("SAL_QUOTE_STATUS_INVALID", answers.single { it.httpStatus() == 409 }.read<String>("$.code"))
            val other = c.quoted()
            val version = c.quoteVersion(other)
            val (sold, cancelled) =
                concurrently(
                    { c.convert(other) },
                    { c.cancelQuote(other, version) },
                )
            if (sold.httpStatus() == 201) {
                assertEquals(409, cancelled.httpStatus(), cancelled.body())
                assertEquals("CONVERTIDA", c.quote(other).read("$.status"))
            } else {
                assertEquals(200, cancelled.httpStatus(), cancelled.body())
                assertEquals("SAL_QUOTE_STATUS_INVALID", sold.read<String>("$.code"))
                assertEquals("ANULADA", c.quote(other).read("$.status"))
            }
        }
    }

    @Test
    fun `TC-SAL-022-11 another company's quote is not found`() {
        val c = company()
        val d = company()
        val id = d.quoted()
        c.auditor.get("$QUOTES/$id").expectError(404, "RESOURCE_NOT_FOUND")
        c.seller.post("$QUOTES/$id/cancel", """{"reason":"x"}""", ifMatch(1)).expectError(404, "RESOURCE_NOT_FOUND")
        c.convert(id).expectError(400, "VALIDATION_FAILED")
        c.auditor.get("$QUOTES/not-a-uuid").expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-SAL-020, UC-SAL-021 ---------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-020-01 the list's default order is the quote date then the number, newest first, and the states as read`() {
        val c = company()
        val old = c.quoted(c.quoteBody(date = c.today().minusDays(20)))
        val a = c.quoted()
        val b = c.quoted()
        val cancelled = c.quoted()
        c.cancelQuote(cancelled).andExpect(status().isOk)
        val converted = c.quoted()
        c.convert(converted).andExpect(status().isCreated)
        val list = c.auditor.get(QUOTES).andExpect(status().isOk)
        assertEquals(listOf(converted, cancelled, b, a, old), list.read<List<String>>("$.items[*].id"))
        assertEquals(listOf("CONVERTIDA", "ANULADA", "ABIERTA", "ABIERTA", "VENCIDA"), list.read<List<String>>("$.items[*].status"))
        assertTrue(list.read<List<Any?>>("$.items[*].lines").isEmpty())
        assertEquals(listOf(old), c.auditor.get(QUOTES, "status" to "VENCIDA").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(converted), c.auditor.get(QUOTES, "status" to "CONVERTIDA").read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(cancelled, old),
            c.auditor.get(QUOTES, "status" to "ANULADA", "status" to "VENCIDA").read<List<String>>("$.items[*].id"),
        )
        val byNumber = c.auditor.get(QUOTES, "sort" to "number", "size" to "2").andExpect(status().isOk)
        assertEquals(listOf(old, a), byNumber.read<List<String>>("$.items[*].id"))
        assertEquals(true, byNumber.read<Boolean>("$.page.hasNext"))
    }

    @Test
    fun `TC-SAL-020-02 filters by customer, dates and text, and refuses a bad sort or filter`() {
        val c = company()
        val other = c.customer()
        val mine = c.quoted()
        val theirs = c.quoted(c.quoteBody(party = """"customerId":"$other""""))
        val prospect = c.quoted(c.quoteBody(party = """"prospect":{"name":"Constructora Peñón","nit":"4455667"}"""))
        assertEquals(listOf(theirs), c.auditor.get(QUOTES, "customerId" to "$other").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(prospect), c.auditor.get(QUOTES, "q" to "penon").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(prospect), c.auditor.get(QUOTES, "q" to "445566").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(mine), c.auditor.get(QUOTES, "q" to "-000001").read<List<String>>("$.items[*].id"))
        assertEquals(
            emptyList<String>(),
            c.auditor.get(QUOTES, "to" to c.today().minusDays(1).toString()).read<List<String>>("$.items[*].id"),
        )
        c.auditor.get(QUOTES, "sort" to "customer").expectError(400, "SORT_FIELD_INVALID")
        c.auditor.get(QUOTES, "status" to "CERRADA").expectError(400, "QUERY_PARAM_INVALID")
        c.auditor.get(QUOTES, "from" to "2026-13-01").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-SAL-021-01 a quote's page carries its lines in order and every sale that named it`() {
        val c = company()
        val id = c.quoted(c.quoteBody(listOf(c.line(c.service, 1_000, 600_000, "Instalación"), c.line(c.goods, 3_000))))
        mode(SimulatedMode.REJECT)
        val rejected = c.convert(id).andExpect(status().isCreated).read<String>("$.id")
        mode(SimulatedMode.SUCCEED)
        val live = c.convert(id).andExpect(status().isCreated).read<String>("$.id")
        val page = c.quote(id)
        assertEquals(listOf(1, 2), page.read<List<Int>>("$.lines[*].lineNo"))
        assertEquals("Instalación", page.read("$.lines[0].description"))
        assertEquals("SERVICIO", page.read("$.lines[0].product.kind"))
        assertEquals("CONVERTIDA", page.read("$.status"))
        assertEquals(live, page.read("$.sale.id"))
        assertEquals(setOf(live, rejected), page.read<List<String>>("$.sales[*].id").toSet())
        c.auditor.get("$QUOTES/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-SAL-023 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-023-01 a change replaces the lines whole, prices them again and goes up one version`() {
        val c = company()
        val id = c.quoted()
        val changed =
            c.seller
                .patch(
                    "$QUOTES/$id",
                    """{"validityDays":30,"discount":500,"notes":"Precio especial","lines":[${c.line(
                        c.goods,
                        4_000,
                    )},${c.line(c.service)}]}""",
                    "\"1\"",
                ).andExpect(status().isOk)
        assertEquals(2, changed.read<Int>("$.version"))
        assertEquals("\"2\"", changed.andReturn().response.getHeader("ETag"))
        assertEquals(c.today().plusDays(30).toString(), changed.read("$.validUntil"))
        assertEquals(2, changed.read<Int>("$.lineCount"))
        assertEquals(20_000 + 520_000 - 500, changed.read<Int>("$.total"))
        assertEquals("Precio especial", changed.read("$.notes"))
        // A header-only change keeps the lines; a prospect takes the customer's place.
        val party =
            c.seller
                .patch("$QUOTES/$id", """{"prospect":{"name":"Otro"},"notes":null}""", "\"2\"")
                .andExpect(status().isOk)
        assertNull(party.read<Any?>("$.customer"))
        assertNull(party.read<Any?>("$.notes"))
        assertEquals(2, party.read<Int>("$.lineCount"))
        assertEquals(2, auditEvents(c.tenant, "quote.update").size)
    }

    @Test
    fun `TC-SAL-023-02 a stale or missing If-Match is refused`() {
        val c = company()
        val id = c.quoted()
        c.seller.patch("$QUOTES/$id", """{"notes":"x"}""", "\"7\"").expectError(412, "VERSION_CONFLICT")
        c.seller.patch("$QUOTES/$id", """{"notes":"x"}""").expectError(428, "VERSION_REQUIRED")
        c.seller.patch("$QUOTES/$id", """{"discount":null}""", "\"1\"").expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-SAL-023-03 a converted or cancelled quote is not changed`() {
        val c = company()
        val converted = c.quoted()
        val number = c.convert(converted).andExpect(status().isCreated).read<String>("$.number")
        c.seller
            .patch("$QUOTES/$converted", """{"notes":"x"}""", "\"1\"")
            .expectError(409, "SAL_QUOTE_STATUS_INVALID")
            .andExpect { assertTrue(it.response.contentAsString.contains(number)) }
        val cancelled = c.quoted()
        c.cancelQuote(cancelled).andExpect(status().isOk)
        c.seller.patch("$QUOTES/$cancelled", """{"notes":"x"}""", "\"2\"").expectError(409, "SAL_QUOTE_STATUS_INVALID")
    }

    @Test
    fun `TC-SAL-023-05 a change keeps the quote's date in its number's year`() {
        val c = company(years = listOf(2026, 2027))
        clock.setTo(Instant.parse("2027-01-05T18:00:00Z"))
        val id = c.quoted(c.quoteBody(date = LocalDate.of(2027, 1, 5)))
        assertTrue(c.quote(id).read<String>("$.number").startsWith("COT-2027-"))
        c.seller
            .patch("$QUOTES/$id", """{"quoteDate":"2026-12-30"}""", "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect { assertTrue(it.response.contentAsString.contains("2027-01-01"), it.response.contentAsString) }
        c.seller.patch("$QUOTES/$id", """{"quoteDate":"2027-01-04"}""", "\"1\"").andExpect(status().isOk)
    }

    // ---- UC-SAL-024 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-024-01 a cancel keeps the reason, who and when, and is audited, a second one is refused`() {
        val c = company()
        val id = c.quoted()
        val answer = c.cancelQuote(id).andExpect(status().isOk)
        assertEquals("ANULADA", answer.read("$.status"))
        assertEquals("El cliente desistió", answer.read("$.cancelReason"))
        assertEquals(c.idOf(c.seller).toString(), answer.read("$.cancelledBy.id"))
        assertNotNull(answer.read<String>("$.cancelledAt"))
        assertTrue(auditEvents(c.tenant, "quote.cancel").single().after!!.contains("El cliente desistió"))
        c.cancelQuote(id, 2).expectError(409, "SAL_QUOTE_STATUS_INVALID")
        c.seller.post("$QUOTES/$id/cancel", """{}""", ifMatch(2)).expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-SAL-024-02 a converted quote is not cancelled, a void of its sale frees it`() {
        val c = company()
        val id = c.quoted()
        val sale = c.convert(id).andExpect(status().isCreated).read<String>("$.id")
        c.cancelQuote(id).expectError(409, "SAL_QUOTE_STATUS_INVALID")
        c.void(sale).andExpect(status().isOk)
        assertEquals("ABIERTA", c.quote(id).read("$.status"))
        c.cancelQuote(id).andExpect(status().isOk)
    }

    // ---- UC-SAL-003 (revision 15a) ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-SAL-003-42 a sale converts an open quote, names it, and the quote reads CONVERTIDA`() {
        val c = company()
        val id = c.quoted()
        val number = c.quote(id).read<String>("$.number")
        val sale = c.convert(id).andExpect(status().isCreated)
        assertEquals(id, sale.read("$.quote.id"))
        assertEquals(number, sale.read("$.quote.number"))
        assertEquals("CONVERTIDA", c.quote(id).read("$.status"))
        assertTrue(auditEvents(c.tenant, "sale.issue").single().after!!.contains(id))
        assertEquals(listOf(sale.read<String>("$.id")), c.auditor.get(SALES, "quoteId" to id).read<List<String>>("$.items[*].id"))
    }

    @Test
    fun `TC-SAL-003-43 a quote with a live sale is not converted again`() {
        val c = company()
        val id = c.quoted()
        val first = c.convert(id).andExpect(status().isCreated).read<String>("$.number")
        c
            .convert(id)
            .expectError(409, "SAL_QUOTE_STATUS_INVALID")
            .andExpect { assertTrue(it.response.contentAsString.contains(first)) }
        assertEquals(1L, c.saleCount())
    }

    @Test
    fun `TC-SAL-003-44 a customer quote converts only to that customer, a prospect quote to any`() {
        val c = company()
        val id = c.quoted()
        val other = c.customer()
        c.convert(id, other).expectError(422, "SAL_QUOTE_CUSTOMER_MISMATCH")
        val prospect = c.quoted(c.quoteBody(party = """"prospect":{"name":"Prospecto"}"""))
        c.convert(prospect, other).andExpect(status().isCreated)
    }

    @Test
    fun `TC-SAL-003-45 a sale the certifier rejects frees the quote`() {
        val c = company()
        val id = c.quoted()
        mode(SimulatedMode.REJECT)
        c.convert(id).andExpect(status().isCreated)
        assertEquals("ABIERTA", c.quote(id).read("$.status"))
    }

    @Test
    fun `TC-SAL-003-46 a cancelled quote or an unknown one is not converted`() {
        val c = company()
        val id = c.quoted()
        c.cancelQuote(id).andExpect(status().isOk)
        c.convert(id).expectError(409, "SAL_QUOTE_STATUS_INVALID")
        val unknown = c.convert(UUID.randomUUID().toString()).expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("quoteId" to "REFERENCE_NOT_FOUND"), unknown.fieldErrors())
        assertEquals(0L, c.saleCount())
    }

    @Test
    fun `TC-SAL-003-47 an ABIERTA quote whose validity ended still converts`() {
        val c = company()
        val id = c.quoted(c.quoteBody(date = c.today().minusDays(20)))
        assertEquals("VENCIDA", c.quote(id).read("$.status"))
        c.convert(id).andExpect(status().isCreated)
        assertEquals("CONVERTIDA", c.quote(id).read("$.status"))
    }

    // ---- UC-SAL-003 A13 with slice 12d (the 15a list's decision 3: a quoted price off the list asks the supervisor) ---------------

    private fun SalesCompany.convertLines(
        quote: String,
        lines: List<String>,
        discount: Long? = null,
        discountProof: String? = null,
    ): ResultActions = issue(body(lines, discount = discount, discountProof = discountProof, extra = """"quoteId":"$quote""""))

    private fun SalesCompany.proofsUsedBy(sale: String): List<Any?> =
        query("SELECT used_line FROM co_signature WHERE used_document_id = '$sale' ORDER BY used_line").map { it["used_line"] }

    @Test
    fun `TC-SAL-003-48 a conversion at the list price needs no co-signature`() {
        val c = company()
        // Quoted at the list price (none sent: 5 000 at the branch), no discount; converted at that price, sent as the page sends it.
        val id = c.quoted(c.quoteBody(listOf(c.line(c.goods, 2_000))))
        assertEquals(listOf(5_000), c.quote(id).read<List<Int>>("$.lines[*].unitPrice"))
        val sale = c.convertLines(id, listOf(c.line(c.goods, 2_000, 5_000))).andExpect(status().isCreated)
        val saleId = sale.read<String>("$.id")
        assertEquals(id, sale.read("$.quote.id"))
        assertEquals("NONE", sale.read("$.discountKind"))
        assertNull(c.sale(saleId).read<Any?>("$.lines[0].priceAuthorization"))
        assertEquals(0L, c.query("SELECT count(*) AS n FROM co_signature").single()["n"])
        assertEquals("CONVERTIDA", c.quote(id).read("$.status"))
    }

    @Test
    fun `TC-SAL-003-49 a quoted price off the list is refused without a supervisor's proof and issued with one`() {
        val c = company()
        val id = c.quoted(c.quoteBody(listOf(c.line(c.goods, 2_000, 4_500))))
        assertEquals(listOf(5_000), c.quote(id).read<List<Int>>("$.lines[*].listPrice"))
        c
            .convertLines(id, listOf(c.line(c.goods, 2_000, 4_500)))
            .expectError(422, "SAL_PRICE_COSIGNATURE_REQUIRED")
            .also {
                assertEquals(1, it.read<Int>("$.params.lineNo"))
                assertEquals(5_000, it.read<Number>("$.params.listPrice").toInt())
            }
        assertEquals(0L, c.saleCount())
        assertEquals("ABIERTA", c.quote(id).read("$.status"))
        val proof = c.priceProof(c.goods, 2_000, 4_500)
        val sale = c.convertLines(id, listOf(c.line(c.goods, 2_000, 4_500, proof = proof))).andExpect(status().isCreated)
        val saleId = sale.read<String>("$.id")
        assertEquals(id, sale.read("$.quote.id"))
        assertEquals(listOf(5_000), sale.read<List<Number>>("$.lines[*].listPrice").map { it.toInt() })
        assertEquals(listOf(4_500), sale.read<List<Number>>("$.lines[*].unitPrice").map { it.toInt() })
        assertEquals(listOf<Any?>(1), c.proofsUsedBy(saleId))
        assertEquals("Autorizado por la gerencia", c.sale(saleId).read<String>("$.lines[0].priceAuthorization.reason"))
        assertEquals("CONVERTIDA", c.quote(id).read("$.status"))
    }

    @Test
    fun `TC-SAL-003-50 a quote at the list price of its day asks the supervisor once the list price moved`() {
        val c = company()
        val id = c.quoted(c.quoteBody(listOf(c.line(c.goods, 1_000))))
        // The list price rises after the quote (the owner's tier change, as TC-SAL-003-36); the quote keeps 5 000 as its list price.
        c.owner("UPDATE product_price_tier SET unit_price = 5500 WHERE product_id = '${c.goods}' AND from_quantity = 0")
        assertEquals(listOf(5_000), c.quote(id).read<List<Int>>("$.lines[*].listPrice"))
        c
            .convertLines(id, listOf(c.line(c.goods, 1_000, 5_000)))
            .expectError(422, "SAL_PRICE_COSIGNATURE_REQUIRED")
            .also { assertEquals(5_500, it.read<Number>("$.params.listPrice").toInt()) }
        val proof = c.priceProof(c.goods, 1_000, 5_000)
        val sale = c.convertLines(id, listOf(c.line(c.goods, 1_000, 5_000, proof = proof))).andExpect(status().isCreated)
        assertEquals(listOf<Any?>(1), c.proofsUsedBy(sale.read("$.id")))
        assertEquals("CONVERTIDA", c.quote(id).read("$.status"))
    }

    @Test
    fun `TC-SAL-003-51 a quote's discount carried to the sale is a manual discount and asks the supervisor`() {
        val c = company()
        val id = c.quoted(c.quoteBody(listOf(c.line(c.goods, 2_000)), extra = """"discount":1000"""))
        c
            .convertLines(id, listOf(c.line(c.goods, 2_000, 5_000)), discount = 1_000)
            .expectError(422, "SAL_PRICE_COSIGNATURE_REQUIRED")
            .also { assertEquals("discount", it.read<String>("$.params.field")) }
        val proof = c.discountProof(10_000, 1_000)
        val sale =
            c
                .convertLines(id, listOf(c.line(c.goods, 2_000, 5_000)), discount = 1_000, discountProof = proof)
                .andExpect(status().isCreated)
        assertEquals("MANUAL", sale.read("$.discountKind"))
        assertEquals(listOf<Any?>(0), c.proofsUsedBy(sale.read("$.id")))
        assertEquals("CONVERTIDA", c.quote(id).read("$.status"))
    }
}
