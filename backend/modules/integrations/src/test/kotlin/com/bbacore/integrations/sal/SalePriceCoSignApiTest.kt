package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.util.UUID

/**
 * Slice 12d stage 3: a sale line off its list price and a manual discount, each with a supervisor's co-signature (UC-SAL-003 as
 * revised, BR-SAL-023, BR-AUTH-011), the associate discount at the till (BR-SAL-024), who authorised what on the sale (UC-SAL-002)
 * and the price changes at sale (UC-SAL-013).
 */
class SalePriceCoSignApiTest : SaleTestBase() {
    private fun SalesCompany.cosignRaw(
        purpose: String,
        subject: String,
        by: TestClient = accountant,
        email: String = supervisor.email,
    ): ResultActions =
        by.post(
            "/api/v1/auth/co-signatures",
            """{"purpose":"$purpose","subject":$subject,"reason":"Autorizado por la gerencia","email":"$email",""" +
                """"password":"${TestUsers.PASSWORD}"}""",
        )

    @Test
    fun `TC-SAL-003-34 a price off the list or a manual discount needs a co-signature`() {
        val c = company()
        // Up or down, a good or a service (the list's decision 4): the first line without one.
        c
            .issue(c.body(listOf(c.line(c.goods, 1_000), c.line(c.goods, 1_000, 4_000))))
            .expectError(422, "SAL_PRICE_COSIGNATURE_REQUIRED")
            .also {
                assertEquals(2, it.read<Int>("$.params.lineNo"))
                assertEquals(5_000, it.read<Number>("$.params.listPrice").toInt())
            }
        c
            .issue(c.body(listOf("""{"productId":"${c.service}","quantity":1000,"unitPrice":530000}""")))
            .expectError(422, "SAL_PRICE_COSIGNATURE_REQUIRED")
            .also { assertEquals(SERVICE_PRICE.toInt(), it.read<Number>("$.params.listPrice").toInt()) }
        c
            .issue(c.body(discount = 100))
            .expectError(422, "SAL_PRICE_COSIGNATURE_REQUIRED")
            .also { assertEquals("discount", it.read<String>("$.params.field")) }
        // A proof where none is due.
        val proof = c.priceProof(c.goods, 1_000, 4_000)
        c
            .issue(c.body(listOf(c.line(c.goods, 1_000, 5_000, proof = proof))))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("lines[0].priceCosignatureId" to "NOT_ALLOWED_VALUE"), it.fieldErrors()) }
        c
            .issue(c.body(listOf(c.line(c.goods, 1_000, proof = proof))))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("lines[0].priceCosignatureId" to "NOT_ALLOWED_VALUE"), it.fieldErrors()) }
        c
            .issue(c.body(discountProof = proof))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("discountCosignatureId" to "NOT_ALLOWED_VALUE"), it.fieldErrors()) }
        assertEquals(0L, c.saleCount())
        assertEquals(1, c.query("SELECT 1 FROM co_signature WHERE used_at IS NULL").size, "the proof is still unused")
    }

    @Test
    fun `TC-SAL-003-35 lines off the list and a discount, each co-signed, TC-SAL-002-06 who authorised them, TC-SAL-013-01 the list`() {
        val c = company()
        val up = c.priceProof(c.goods, 2_000, 6_000)
        val down = c.priceProof(c.service, 1_000, 500_000)
        val off = c.discountProof(512_000, 2_000)
        val sale =
            c
                .issue(
                    c.body(
                        listOf(c.line(c.goods, 2_000, 6_000, proof = up), c.line(c.service, 1_000, 500_000, proof = down)),
                        discount = 2_000,
                        discountProof = off,
                    ),
                ).andExpect(status().isCreated)
        val id = sale.read<String>("$.id")
        assertEquals("MANUAL", sale.read("$.discountKind"))
        assertNull(sale.read<Any?>("$.associateRate"))
        assertEquals(listOf(5_000, 520_000), sale.read<List<Number>>("$.lines[*].listPrice").map { it.toInt() })
        assertEquals(listOf(6_000, 500_000), sale.read<List<Number>>("$.lines[*].unitPrice").map { it.toInt() })
        val page = c.sale(id).andExpect(status().isOk)
        listOf("$.lines[0].priceAuthorization", "$.lines[1].priceAuthorization", "$.discountAuthorization").forEach {
            assertEquals("Autorizado por la gerencia", page.read<String>("$it.reason"))
            assertNotNull(page.read<String>("$it.cosigner.id"))
            assertNotNull(page.read<String>("$it.authorizedAt"))
        }
        val seller = c.idOf(c.accountant).toString()
        assertTrue(page.read<String>("$.lines[0].priceAuthorization.cosigner.id") != seller)
        // Each proof used once, by this sale, for its line (0: the discount).
        val used = c.query("SELECT used_document_type, used_document_id, used_line FROM co_signature ORDER BY used_line")
        assertEquals(listOf(0, 1, 2), used.map { it["used_line"] })
        assertTrue(used.all { it["used_document_type"] == "SALE" && it["used_document_id"].toString() == id })
        val issue = auditEvents(c.tenant, "sale.issue").single()
        assertTrue(issue.after!!.contains("\"discountKind\": \"MANUAL\""), issue.after)
        assertTrue(issue.after!!.contains("\"cosignedLines\": 2"), issue.after)

        // UC-SAL-013: the discount first, then the lines in order; for price_override.read only.
        val reader = signedIn(c.tenant, "price_override.read")
        val list = reader.get("/api/v1/sale-price-changes").andExpect(status().isOk)
        assertEquals(listOf("DISCOUNT", "LINE_PRICE", "LINE_PRICE"), list.read<List<String>>("$.items[*].kind"))
        assertEquals(listOf(0, 1, 2), list.read<List<Int>>("$.items[*].lineNo"))
        assertEquals(listOf(5_000, 520_000), list.read<List<Number>>("$.items[1:].listPrice").map { it.toInt() })
        assertEquals(listOf(6_000, 500_000), list.read<List<Number>>("$.items[1:].unitPrice").map { it.toInt() })
        assertEquals(2_000, list.read<Number>("$.items[0].discount").toInt())
        assertEquals(512_000, list.read<Number>("$.items[0].subtotal").toInt())
        assertEquals(listOf(seller, seller, seller), list.read<List<String>>("$.items[*].seller.id"))
        assertTrue(list.read<List<String>>("$.items[*].reason").all { it == "Autorizado por la gerencia" })
        assertEquals(1, reader.get("/api/v1/sale-price-changes", "kind" to "DISCOUNT").read<List<Any>>("$.items").size)
        assertEquals(2, reader.get("/api/v1/sale-price-changes", "kind" to "LINE_PRICE").read<List<Any>>("$.items").size)
        assertEquals(3, reader.get("/api/v1/sale-price-changes", "sellerId" to seller).read<List<Any>>("$.items").size)
        assertEquals(0, reader.get("/api/v1/sale-price-changes", "branchId" to c.b2.toString()).read<List<Any>>("$.items").size)
        assertEquals(
            0,
            reader.get("/api/v1/sale-price-changes", "from" to c.today().plusDays(1).toString()).read<List<Any>>("$.items").size,
        )
        reader.get("/api/v1/sale-price-changes", "sort" to "total").expectError(400, "SORT_FIELD_INVALID")
        reader.get("/api/v1/sale-price-changes", "kind" to "OTRO").expectError(400, "QUERY_PARAM_INVALID")
        c.accountant.get("/api/v1/sale-price-changes").expectError(403, "AUTH_FORBIDDEN")
        // Another company sees none of them.
        val other = company()
        assertEquals(
            0,
            signedIn(other.tenant, "price_override.read").get("/api/v1/sale-price-changes").read<List<Any>>("$.items").size,
        )
    }

    @Test
    fun `TC-SAL-003-36 a proof used, for other values, of another user, after the list price moved, rolled back, expired`() {
        val c = company()
        val proof = c.priceProof(c.goods, 1_000, 6_000)
        c.issued(c.body(listOf(c.line(c.goods, 1_000, 6_000, proof = proof))))
        c
            .issue(c.body(listOf(c.line(c.goods, 1_000, 6_000, proof = proof))))
            .expectError(422, "SAL_COSIGNATURE_INVALID")
            .also {
                assertEquals("USED", it.read<String>("$.params.reason"))
                assertEquals(1, it.read<Int>("$.params.lineNo"))
            }
        // Given for 1 unit to the credit customer: not for 2, nor for another customer.
        val one = c.priceProof(c.goods, 1_000, 6_000)
        c
            .issue(c.body(listOf(c.line(c.goods, 2_000, 6_000, proof = one))))
            .expectError(422, "SAL_COSIGNATURE_INVALID")
            .also { assertEquals("MISMATCH", it.read<String>("$.params.reason")) }
        c
            .issue(c.body(listOf(c.line(c.goods, 1_000, 6_000, proof = one)), customer = c.customer()))
            .expectError(422, "SAL_COSIGNATURE_INVALID")
            .also { assertEquals("MISMATCH", it.read<String>("$.params.reason")) }
        // A discount's proof on a line, and a line's on the discount.
        c
            .issue(c.body(listOf(c.line(c.goods, 1_000, 6_000, proof = c.discountProof(5_000, 100)))))
            .expectError(422, "SAL_COSIGNATURE_INVALID")
        // Another user's proof, or none at all, answers as not found.
        val sellers = c.priceProof(c.goods, 1_000, 6_000, by = c.seller)
        listOf(sellers, UUID.randomUUID().toString()).forEach {
            c
                .issue(c.body(listOf(c.line(c.goods, 1_000, 6_000, proof = it))))
                .expectError(400, "VALIDATION_FAILED")
                .also { answer -> assertEquals(setOf("lines[0].priceCosignatureId" to "REFERENCE_NOT_FOUND"), answer.fieldErrors()) }
        }
        // The list price moved since the co-signature (the owner's tier change): the page asks again.
        c.owner("UPDATE product_price_tier SET unit_price = 5500 WHERE product_id = '${c.goods}' AND from_quantity = 0")
        c
            .issue(c.body(listOf(c.line(c.goods, 1_000, 6_000, proof = one))))
            .expectError(409, "SAL_LIST_PRICE_CHANGED")
            .also {
                assertEquals(1, it.read<Int>("$.params.lineNo"))
                assertEquals(5_500, it.read<Number>("$.params.listPrice").toInt())
            }
        // A proof whose sale failed after using it (stock short at step 10) is given back and works later.
        val p = c.product()
        c.opening(p, quantity = 1_000, value = 1_000)
        val short = c.priceProof(p, 2_000, 4_000)
        c.issue(c.body(listOf(c.line(p, 2_000, 4_000, proof = short)))).expectError(422, "INV_INSUFFICIENT_STOCK")
        c.opening(p, quantity = 1_000, value = 1_000)
        c.issued(c.body(listOf(c.line(p, 2_000, 4_000, proof = short))))
        // Five minutes later a proof has expired.
        val late = c.priceProof(c.goods, 1_000, 6_000)
        clock.advance(Duration.ofMinutes(5))
        c
            .issue(c.body(listOf(c.line(c.goods, 1_000, 6_000, proof = late))))
            .expectError(422, "SAL_COSIGNATURE_INVALID")
            .also { assertEquals("EXPIRED", it.read<String>("$.params.reason")) }
        assertEquals(2L, c.saleCount())
    }

    @Test
    fun `TC-SAL-003-37 the sale's purposes - the subject, the requester, the co-signer`() {
        val c = company()

        fun line(
            unitPrice: Long,
            product: UUID = c.goods,
            branch: UUID = c.b1,
            customer: UUID = c.credit,
        ) = """{"branchId":"$branch","customerId":"$customer","productId":"$product","quantity":1000,"unitPrice":$unitPrice}"""
        val answer = c.cosignRaw("PRICE_OVERRIDE", line(6_000)).andExpect(status().isCreated)
        assertEquals(5_000, answer.read<Number>("$.bound.listPrice").toInt())
        assertEquals(6_000, answer.read<Number>("$.bound.unitPrice").toInt())
        // The list price itself needs no co-signature: refused, uncounted.
        c
            .cosignRaw("PRICE_OVERRIDE", line(5_000))
            .expectError(400, "VALIDATION_FAILED")
            .also {
                assertEquals(setOf("subject.unitPrice" to "NOT_ALLOWED_VALUE"), it.fieldErrors())
                assertEquals(5_000, it.read<Number>("$.fieldErrors[0].params.listPrice").toInt())
            }
        c
            .cosignRaw("PRICE_OVERRIDE", line(6_000, product = UUID.randomUUID(), branch = UUID.randomUUID(), customer = UUID.randomUUID()))
            .expectError(400, "VALIDATION_FAILED")
            .also {
                assertEquals(
                    setOf(
                        "subject.branchId" to "REFERENCE_NOT_FOUND",
                        "subject.customerId" to "REFERENCE_NOT_FOUND",
                        "subject.productId" to "REFERENCE_NOT_FOUND",
                    ),
                    it.fieldErrors(),
                )
            }
        c
            .cosignRaw("SALE_DISCOUNT", """{"branchId":"${c.b1}","customerId":"${c.credit}","subtotal":5000,"discount":5000}""")
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("subject.discount" to "OUT_OF_RANGE"), it.fieldErrors()) }
        // The requester needs sale.create.
        c.cosignRaw("PRICE_OVERRIDE", line(6_000), by = c.finance).expectError(403, "AUTH_FORBIDDEN")
        // The co-signer needs price_override.approve: the identical refusal.
        val clerk = TestUsers.createUser(c.tenant, "sale.read")
        c.cosignRaw("PRICE_OVERRIDE", line(6_000), email = clerk.email).expectError(422, "AUTH_COSIGN_REFUSED")
        assertEquals(1, c.query("SELECT 1 FROM co_signature").size)
    }

    @Test
    fun `TC-SAL-003-38 the segment discount at the till`() {
        val c = company()
        val member = c.customer(limit = 0, associate = true)
        // 10 010 at 5 % is 500.5: 501, half up (the default rates are 500, 0 and 0).
        val sale = c.issue(c.cash(listOf(c.line(c.service, 1_000, 10_010)), customer = member)).andExpect(status().isCreated)
        assertEquals("SEGMENT", sale.read("$.discountKind"))
        assertEquals("SOCIO", sale.read("$.discountSegment"))
        assertEquals(500, sale.read<Int>("$.segmentRate"))
        assertNull(sale.read<Any?>("$.associateRate"))
        assertEquals(501, sale.read<Number>("$.discount").toInt())
        assertEquals(9_509, sale.read<Number>("$.total").toInt())
        assertNull(sale.read<Any?>("$.discountAuthorization"))
        // The rate in force (UC-INV-028), stored on the sale.
        c.rates(socio = 1_000)
        val tenPercent = c.issue(c.cash(listOf(c.line(c.service, 1_000, 10_010)), customer = member)).andExpect(status().isCreated)
        assertEquals(1_000, tenPercent.read<Int>("$.segmentRate"))
        assertEquals(1_001, tenPercent.read<Number>("$.discount").toInt())
        // No manual discount on top (the list's decision 3).
        c
            .issue(c.cash(listOf(c.line(c.service, 1_000, 10_010)), customer = member, extra = """"discount":100"""))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("discount" to "NOT_ALLOWED_VALUE"), it.fieldErrors()) }
        // A cash sale to anyone else takes none; the consumer final is PUBLICO.
        assertEquals("NONE", c.issue(c.cash()).andExpect(status().isCreated).read<String>("$.discountKind"))
        val stored =
            c.query(
                "SELECT discount_kind, discount_segment, segment_rate_bp FROM sale WHERE id = ?",
                UUID.fromString(sale.read("$.id")),
            )
        assertEquals("SEGMENT", stored.single()["discount_kind"])
        assertEquals("SOCIO", stored.single()["discount_segment"])
        val issue = auditEvents(c.tenant, "sale.issue").first()
        assertTrue(issue.after!!.contains("\"discountKind\": \"SEGMENT\""), issue.after)
        assertTrue(issue.after!!.contains("\"discountSegment\": \"SOCIO\""), issue.after)
    }

    @Test
    fun `TC-SAL-003-58 a SOCIO's credit sale is counted in the cashier's session and takes the discount`() {
        val c = company()
        val credited = c.customer(associate = true)
        val line = c.line(c.service, 1_000, 10_010)
        val sale = c.issue(c.body(listOf(line), customer = credited)).andExpect(status().isCreated)
        assertEquals("SEGMENT", sale.read("$.discountKind"))
        assertEquals(501, sale.read<Number>("$.discount").toInt())
        assertEquals(9_509, sale.read<Number>("$.total").toInt())
        val id = UUID.fromString(sale.read("$.id"))
        val row = c.query("SELECT cash_session_id, received_in, condition FROM sale WHERE id = ?", id).single()
        assertEquals(c.openSessionOf(c.accountant)!!["id"], row["cash_session_id"]?.toString())
        assertEquals(row["cash_session_id"]?.toString(), sale.read<String>("$.cashSession.id"))
        assertNull(row["received_in"])
        // It is the customer's debt, not cash in the session: no figure of the session moves, and the session lists it.
        assertEquals(9_509L, c.balance(credited))
        val reader = signedIn(c.tenant, "cash.read", "sale.read")
        val session = reader.get("$CASH_SESSIONS/${c.openSessionOf(c.accountant)!!["id"]}")
        assertEquals(0, session.read<Number>("$.cashSales").toInt())
        assertEquals(0, session.read<Number>("$.cardSales").toInt())
        assertEquals("CREDIT", session.read<List<String>>("$.sales[?(@.id=='$id')].receivedIn").single())
        // A rate of 0 takes no discount, yet the sale still goes through the session.
        c.rates(socio = 0)
        val none = c.issue(c.body(listOf(line), customer = credited)).andExpect(status().isCreated)
        assertEquals("NONE", none.read("$.discountKind"))
        assertNotNull(
            c.query("SELECT cash_session_id FROM sale WHERE id = ?", UUID.fromString(none.read("$.id"))).single()["cash_session_id"],
        )
        // Its void, by another person, reverses it as any credit sale's: while the session is open, and after it is closed.
        val certified = c.issued(c.body(listOf(line), customer = credited))
        c.void(certified).andExpect(status().isOk)
        val late = c.issued(c.body(listOf(line), customer = credited))
        val sessionId = c.openSessionOf(c.accountant)!!["id"] as String
        val version = reader.get("$CASH_SESSIONS/$sessionId").read<Number>("$.version").toLong()
        c.accountant
            .post("$CASH_SESSIONS/$sessionId/close", """{"countedCash":0,"expectedCash":0}""", ifMatch(version) + key())
            .andExpect(status().isOk)
        c.void(late).andExpect(status().isOk)
        val closed = reader.get("$CASH_SESSIONS/$sessionId")
        assertEquals(0, closed.read<Number>("$.cashSales").toInt())
        assertEquals(0, closed.read<Number>("$.expectedCash").toInt())
        assertEquals(listOf(true), closed.read<List<Boolean>>("$.sales[?(@.id=='$late')].voidedAfterClose"))
        assertEquals(listOf(false), closed.read<List<Boolean>>("$.sales[?(@.id=='${sale.read<String>("$.id")}')].voidedAfterClose"))
    }

    @Test
    fun `TC-SAL-003-59 a SOCIO's credit sale without its issuer's open session is refused`() {
        val c = company()
        val credited = c.customer(associate = true)
        c.autoSession = false
        c
            .issue(c.body(listOf(c.line(c.service, 1_000, 10_010)), customer = credited))
            .expectError(409, "POS_SESSION_REQUIRED")
        assertEquals(0L, c.saleCount())
        // Another segment on credit needs none: the institutional customer of every other test.
        c.issue(c.body(listOf(c.line(c.service, 1_000, 10_010)))).andExpect(status().isCreated)
        // Without cash.operate: AUTH_FORBIDDEN, as a sale in Caja.
        val noCash = signedIn(c.tenant, "sale.create", "sale.read", "customer.read", "product.read", "stock.read")
        c
            .issue(c.body(listOf(c.line(c.service, 1_000, 10_010)), customer = credited), by = noCash)
            .expectError(403, "AUTH_FORBIDDEN")
            .also { assertEquals("cash.operate", it.read<String>("$.params.permission")) }
    }

    @Test
    fun `TC-SAL-003-60 the EMPLEADO's discount at the till and the INSTITUCIONAL's on any sale`() {
        val c = company()
        c.rates(socio = 500, empleado = 1_500, institucional = 2_000)
        val employee = c.customer(limit = 0, segment = "EMPLEADO")
        val line = c.line(c.service, 1_000, 10_000)
        val inTill = c.issue(c.cash(listOf(line), customer = employee)).andExpect(status().isCreated)
        assertEquals("EMPLEADO", inTill.read("$.discountSegment"))
        assertEquals(1_500, inTill.read<Int>("$.segmentRate"))
        assertEquals(1_500, inTill.read<Number>("$.discount").toInt())
        // On a bank account the till's discount does not apply to the employee; a manual one needs its supervisor.
        val onBank =
            c.issue(
                c.cash(
                    listOf(line),
                    customer = employee,
                    extra = """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${c.bank}","reference":"TRF-15B"}""",
                ),
            )
        onBank.andExpect(status().isCreated)
        assertEquals("NONE", onBank.read("$.discountKind"))
        // The institutional customer: on credit with no session, in Caja with one, and on a bank account.
        val company = c.customer()
        val credit = c.issue(c.body(listOf(line), customer = company)).andExpect(status().isCreated)
        assertEquals("INSTITUCIONAL", credit.read("$.discountSegment"))
        assertEquals(2_000, credit.read<Int>("$.discount"))
        assertNull(
            c.query("SELECT cash_session_id FROM sale WHERE id = ?", UUID.fromString(credit.read("$.id"))).single()["cash_session_id"],
        )
        val cash = c.issue(c.cash(listOf(line), customer = company)).andExpect(status().isCreated)
        assertEquals("SEGMENT", cash.read("$.discountKind"))
        assertEquals(2_000, cash.read<Int>("$.discount"))
        c
            .issue(c.body(listOf(line), customer = company, discount = 100))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("discount" to "NOT_ALLOWED_VALUE"), it.fieldErrors()) }
    }

    @Test
    fun `TC-SAL-003-61 a rate of 0 takes no discount and the database keeps the segment discount`() {
        val c = company()
        c.rates(socio = 0, empleado = 0, institucional = 0)
        val company = c.customer()
        assertEquals("NONE", c.issue(c.body(customer = company)).andExpect(status().isCreated).read<String>("$.discountKind"))
        // The database: the segment and rate come together, the discount is computed from them, SOCIO and EMPLEADO need a
        // session, and the segment is the customer's.
        val sale = c.issued(c.body(customer = company))
        val t = c.tenant

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }

        fun copy(set: String): Array<String> {
            val id = UUID.randomUUID()
            return arrayOf(
                "ALTER TABLE sale DISABLE TRIGGER sale_check_tg",
                "ALTER TABLE sale_line DISABLE TRIGGER sale_line_check_tg",
                "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, " +
                    "due_date, stock_date, branch_id, condition, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, " +
                    "discount_kind, discount_segment, segment_rate_bp, total, base_total, vat_total, goods_base, services_base, " +
                    "line_count, entry_id, created_by) SELECT '$id', tenant_id, 'VTA-${c.today().year}-97${(1_000..9_999).random()}', " +
                    "customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, due_date, stock_date, branch_id, condition, " +
                    "debit_account_id, vat_exempt, vat_rate_bp, subtotal, $set, total, base_total, vat_total, goods_base, " +
                    "services_base, line_count, entry_id, created_by FROM sale WHERE id = '$sale'",
            )
        }
        // The segment is the customer's own (INSTITUCIONAL here): a SOCIO's discount on it is refused.
        refused(*copy("(subtotal * 1000 + 5000) / 10000, 'SEGMENT', 'SOCIO', 1000"), expect = "its customer's segment")
        refused(*copy("discount, 'SEGMENT', 'INSTITUCIONAL', NULL"), expect = "sale_discount_shape_ck")
        refused(*copy("subtotal / 3, 'SEGMENT', 'INSTITUCIONAL', 1000"), expect = "sale_discount_shape_ck")
        refused(*copy("discount, 'NONE', 'INSTITUCIONAL', 1000"), expect = "sale_discount_shape_ck")
        refused(*copy("discount, 'SEGMENT', 'PUBLICO', 1000"), expect = "its customer's segment")
        refused(*copy("(subtotal * 5001 + 5000) / 10000, 'SEGMENT', 'INSTITUCIONAL', 5001"), expect = "sale_segment_rate_ck")
        // A SOCIO's sale on credit with no session, and a SOCIO's or an EMPLEADO's segment discount with none (the owner role).
        val socio = c.customer(associate = true)
        val socioSale = c.issued(c.body(customer = socio))
        refused(
            "ALTER TABLE sale DISABLE TRIGGER sale_check_tg",
            "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, due_date, " +
                "stock_date, branch_id, condition, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, total, base_total, " +
                "vat_total, goods_base, services_base, line_count, entry_id, created_by) SELECT '${UUID.randomUUID()}', tenant_id, " +
                "'VTA-${c.today().year}-96${(1_000..9_999).random()}', customer_id, receiver_nit, receiver_id_kind, receiver_name, " +
                "sale_date, due_date, stock_date, branch_id, condition, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, " +
                "total, base_total, vat_total, goods_base, services_base, line_count, entry_id, created_by FROM sale WHERE id = '$socioSale'",
            expect = "a credit sale to a SOCIO names",
        )
        for (segment in listOf("SOCIO", "EMPLEADO")) {
            val who = c.customer(limit = 0, segment = segment)
            val cashSale = c.issued(c.cash(listOf(c.line(c.service, 1_000, 10_000)), customer = who))
            refused(
                "ALTER TABLE sale DISABLE TRIGGER sale_check_tg",
                "ALTER TABLE sale DISABLE TRIGGER sale_insert_check_tg",
                "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, " +
                    "due_date, stock_date, branch_id, condition, received_in, debit_account_id, vat_exempt, vat_rate_bp, " +
                    "subtotal, discount, discount_kind, discount_segment, segment_rate_bp, total, base_total, vat_total, goods_base, " +
                    "services_base, " +
                    "line_count, entry_id, created_by) SELECT '${UUID.randomUUID()}', tenant_id, " +
                    "'VTA-${c.today().year}-95${(1_000..9_999).random()}', customer_id, receiver_nit, receiver_id_kind, receiver_name, " +
                    "sale_date, due_date, stock_date, branch_id, condition, received_in, debit_account_id, vat_exempt, vat_rate_bp, " +
                    "subtotal, discount, 'SEGMENT', '$segment', segment_rate_bp, total, base_total, vat_total, goods_base, " +
                    "services_base, line_count, entry_id, created_by FROM sale WHERE id = '$cashSale'",
                expect = "sale_discount_shape_ck",
            )
        }
        // The ledger of the segment's discount is the sale's own: the proof that the figures agree still holds.
        c.owner("SELECT sale_cosignatures_agree('$t', '$sale')")
    }

    @Test
    fun `TC-SAL-003-39 the database keeps each price and discount with its co-signature`() {
        val c = company()
        val year = c.today().year
        val t = c.tenant
        val proof = c.priceProof(c.service, 1_000, 500_000)
        val signed = c.issued(c.body(listOf(c.line(c.service, 1_000, 500_000, proof = proof))))
        mode(SimulatedMode.REJECT)
        val rejected = c.issued(c.body(listOf(c.line(c.service))))
        mode(SimulatedMode.SUCCEED)
        val unclaimed = c.entries(rejected).single()["reversed_by"] as UUID // an entry no sale names
        c.owner("SELECT sale_cosignatures_agree('$t', '$signed')")

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }

        /**
         * A copy of the co-signed sale and its line, the lines' and the header's own checks switched off for the transaction (it
         * rolls back), so the co-signature's guard answers.
         */
        fun forge(
            line: String = "price_cosignature_id",
            kind: String = "discount_kind",
            discount: String = "discount",
            rate: String = "associate_rate_bp",
        ): Array<String> {
            val id = UUID.randomUUID()
            return arrayOf(
                "ALTER TABLE sale DISABLE TRIGGER sale_check_tg",
                "ALTER TABLE sale_line DISABLE TRIGGER sale_line_check_tg",
                "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, " +
                    "receiver_id_kind, receiver_name, sale_date, due_date, stock_date, " +
                    "branch_id, condition, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, discount_kind, " +
                    "associate_rate_bp, total, base_total, vat_total, goods_base, services_base, line_count, entry_id, created_by) " +
                    "SELECT '$id', tenant_id, 'VTA-$year-98${(1_000..9_999).random()}', customer_id, receiver_nit, " +
                    "receiver_id_kind, receiver_name, " +
                    "sale_date, due_date, stock_date, branch_id, condition, debit_account_id, vat_exempt, vat_rate_bp, subtotal, " +
                    "$discount, $kind, $rate, total, base_total, vat_total, goods_base, services_base, line_count, '$unclaimed', " +
                    "created_by FROM sale WHERE id = '$signed'",
                "INSERT INTO sale_line (tenant_id, sale_id, line_no, product_id, product_kind, quantity, list_price, unit_price, " +
                    "price_cosignature_id, discount, base, vat) SELECT tenant_id, '$id', line_no, product_id, product_kind, quantity, " +
                    "list_price, unit_price, $line, discount, base, vat FROM sale_line WHERE sale_id = '$signed'",
            )
        }

        refused(*forge(line = "NULL"), expect = "names a co-signature")
        refused(*forge(), expect = "sale_line_price_cosignature_uq")
        val unused = c.priceProof(c.service, 1_000, 500_000)
        refused(*forge(line = "'$unused'"), expect = "PRICE_OVERRIDE this sale used")
        refused(*forge(kind = "'MANUAL'"), expect = "sale_discount_shape_ck")
        refused(*forge(kind = "'ASSOCIATE'", rate = "500"), expect = "sale_discount_shape_ck")
        refused(*forge(kind = "NULL", rate = "500"), expect = "sale_discount_shape_ck")
        refused(
            "INSERT INTO sale_line (tenant_id, sale_id, line_no, product_id, product_kind, quantity, list_price, unit_price, " +
                "price_cosignature_id, discount, base, vat) VALUES ('$t', '$signed', 2, '${c.service}', 'SERVICIO', 1000, 100, 100, " +
                "'$unused', 0, 89, 11)",
            expect = "sale_line_price_cosignature_ck",
        )
        // The application role cannot write the proof's use itself back to unused.
        assertEquals(
            "23514",
            c.asApp("UPDATE co_signature SET used_at = NULL, used_document_type = NULL, used_document_id = NULL, used_line = NULL"),
        )
    }
}
