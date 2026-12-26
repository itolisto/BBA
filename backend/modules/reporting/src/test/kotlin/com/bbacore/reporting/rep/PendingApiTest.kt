package com.bbacore.reporting.rep

import com.bbacore.integrations.api.SimulatedCertifier
import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * UC-REP-004, the work waiting for a person (BR-REP-009, BR-REP-008): each line's count against what the endpoints that do the work
 * accept from that person (the engine's read, `approval.api.Approvals.open`, and `purchasing.api.PurchaseOrderApprovals`, each tested
 * per subject in its own module with stage 1), and against the lists the lines open. The clock is fixed at 2026-11-17.
 */
class PendingApiTest : AbstractApiTest() {
    @Autowired private lateinit var certifier: SimulatedCertifier

    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    @BeforeEach
    @AfterEach
    fun resetCertifier() {
        certifier.reset()
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun company() = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today) { clock.instant().minusSeconds(60) }

    private fun TestClient.lines(): List<Map<String, Any?>> = JsonPath.read(get(PATH).json(), "$.lines")

    private fun TestClient.line(kind: String): Map<String, Any?> = lines().single { it["kind"] == kind }

    private fun TestClient.count(kind: String): Pair<Long, Long?> =
        line(kind).let { (it["count"] as Number).toLong() to (it["waiting"] as Number?)?.toLong() }

    private fun TestClient.kinds(): List<String> = lines().map { it["kind"] as String }

    /**
     * A payroll run of the period ending [end] at [status], written as the owner with the run's triggers off (their agreement is
     * payroll's test): the people who prepared, reviewed, approved and closed it; a closed one holds an entry. An [advance] is an
     * `ANTICIPO` run of the `MENSUAL_ANTICIPO` frequency: no validator and never closed (T-PRL P2).
     */
    private fun Dash.payrollRun(
        end: String,
        status: String,
        prepared: UUID,
        reviewed: UUID,
        approved: UUID,
        closed: UUID?,
        advance: Boolean = false,
    ) {
        val run = UUID.randomUUID()
        val round = UUID.randomUUID()
        val date = LocalDate.parse(end)
        val kind = if (date.dayOfMonth == 15) "Q1" else "Q2"
        val month = date.withDayOfMonth(1)
        val entry = if (closed != null) "'${post(end, Dash.SALARIES, Dash.CASH, 100)}'" else "NULL"
        val closing = if (closed != null) "'$closed', now()" else "NULL, NULL"
        owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', 'PAYROLL', '$run', 1, now())",
            "ALTER TABLE payroll_period DISABLE TRIGGER USER",
            "ALTER TABLE payroll_run DISABLE TRIGGER USER",
            "INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status, validated_by, " +
                "validated_at, created_by) VALUES ('${UUID.randomUUID()}', '$tenant', '$kind', '$month', " +
                "'${if (kind == "Q1") month else month.plusDays(15)}', '$end', 'VALIDADO', '$prepared', now(), '$prepared')",
            "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, validated_by, " +
                "validated_at, submitted_by, round_id, reviewed_by, reviewed_at, approved_by, approved_at, closed_by, closed_at, " +
                "entry_id, gross, deductions, net, employer_cost, provisions, employee_count, line_count, created_by) " +
                "SELECT '$run', '$tenant', 'NOM-${date.year}-${"%06d".format(date.dayOfYear)}', id, '$end', " +
                "'${if (advance) "ANTICIPO" else "ORDINARIA"}', '${if (advance) "MENSUAL_ANTICIPO" else "QUINCENAL"}', " +
                "'$status', '$prepared', ${if (advance) "NULL, NULL" else "'$prepared', now()"}, " +
                "'$prepared', '$round', '$reviewed', now(), " +
                "'$approved', now(), $closing, " +
                "$entry, 100, 0, 100, 0, 0, 1, 1, '$prepared' FROM payroll_period WHERE tenant_id = '$tenant' AND kind = '$kind' " +
                "AND period_month = '$month'",
            "ALTER TABLE payroll_run ENABLE TRIGGER USER",
            "ALTER TABLE payroll_period ENABLE TRIGGER USER",
        )
    }

    private fun version(
        client: TestClient,
        path: String,
    ): Number = JsonPath.read(client.get(path).json(), "$.version")

    /**
     * A certified credit sale of 11,200 cents paid by [receipts] and then lowered by an authorised credit note of [noted] cents, so the
     * company owes the customer that much (BR-SAL-050). The receipts are answered beside the sale's id.
     */
    private fun Dash.owedSale(
        noted: Long,
        receipts: (String) -> List<String>,
    ): Pair<String, List<String>> {
        for ((role, code) in listOf("SALES_RETURNS" to Dash.DISCOUNT, "CUSTOMER_REFUNDS_PAYABLE" to "211020110")) {
            owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${id(code)}')")
        }
        val sale = sale(11_200)
        val paid = receipts(sale)
        val note: String =
            JsonPath.read(
                client("sale.read", "sale_note.create")
                    .post(
                        "/api/v1/sale-notes/credit",
                        """{"saleId":"$sale","reasonKind":"DESCUENTO","reason":"Descuento pactado","noteDate":"${today()}",""" +
                            """"refundForm":"SALDO","lines":[{"saleLineNo":1,"amount":$noted}]}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            )
        val noteVersion = query("SELECT version FROM sale_note WHERE id = ?::uuid", note).single().getValue("version")!!
        client("sale.read", "sale_note.authorize")
            .post("/api/v1/sale-notes/$note/authorize", "{}", ifMatch(noteVersion))
            .andExpect(status().isOk)
        return sale to paid
    }

    private fun Dash.refund(
        sale: String,
        cents: Long,
        by: TestClient,
        reference: String,
    ): String =
        JsonPath.read(
            by
                .post(
                    "/api/v1/customer-refunds",
                    """{"saleId":"$sale","amount":$cents,"refundDate":"${today()}","method":"TRANSFERENCIA",""" +
                        """"bankAccountId":"$bank","reference":"$reference"}""",
                    key(),
                ).andExpect(status().isCreated)
                .andReturn()
                .response.contentAsString,
            "$.id",
        )

    private fun Dash.refundStep(
        refund: String,
        step: String,
        by: TestClient,
        body: String? = null,
    ) {
        val version = query("SELECT version FROM customer_refund WHERE id = ?::uuid", refund).single().getValue("version")!!
        by.post("/api/v1/customer-refunds/$refund/$step", body, ifMatch(version)).andExpect(status().isOk)
    }

    private fun Dash.receiptStep(
        receipt: String,
        step: String,
        by: TestClient,
        body: String,
    ) {
        val version = query("SELECT version FROM receipt WHERE id = ?::uuid", receipt).single().getValue("version")!!
        by.post("/api/v1/receipts/$receipt/$step", body, ifMatch(version) + key()).andExpect(status().isOk)
    }

    /** How many pending refunds the list (UC-SAL-060) leaves unmarked for this person, whose `barred` is BR-APR-008's. */
    private fun TestClient.unbarredRefunds(): Long =
        JsonPath
            .read<List<Map<String, Any?>>>(get("/api/v1/customer-refunds", "status" to "PENDIENTE").json(), "$.items")
            .count { it["barred"] == null }
            .toLong()

    @Test
    fun `TC-REP-004-36 the refunds line bars the preparer and whoever confirmed a counted cheque, as the list does`() {
        val c = company()
        val approve = arrayOf("customer_refund.read", "customer_refund.approve", "sale.read")
        val confirm = arrayOf(*approve, "receipt.read", "receipt.confirm_cheque", "bank.read")
        val preparer = c.client(*approve, "customer_refund.prepare", "bank.read")
        val first = c.client(*confirm)
        val second = c.client(*confirm)
        val approver = c.client(*approve)
        val funds = """{"fundsReleasedOn":"${today()}"}"""
        assertEquals(0L to 0L, approver.count("CUSTOMER_REFUND_APPROVAL"), "nothing pending")

        // Two cheques: the first confirmed before the refund is prepared, so counted in it, the second still waiting.
        val (sale, cheques) =
            c.owedSale(8_000) { sale ->
                listOf(6_000L to "CHQ-1", 5_200L to "CHQ-2").map { (cents, number) ->
                    JsonPath.read(
                        c.treasurer
                            .post(
                                "/api/v1/receipts",
                                """{"customerId":"${c.customer}","receiptDate":"${today()}","form":"CHEQUE",""" +
                                    """"bankAccountId":"${c.bank}","reference":"$number","amount":$cents,""" +
                                    """"applications":[{"saleId":"$sale","amount":$cents}]}""",
                                key(),
                            ).andExpect(status().isCreated)
                            .andReturn()
                            .response.contentAsString,
                        "$.id",
                    )
                }
            }
        c.receiptStep(cheques[0], "confirm-cheque", first, funds)
        c.refund(sale, 2_000, preparer, "TRF-RCL-1")

        fun counts() =
            listOf(preparer, first, second, approver).map { person ->
                val line = person.count("CUSTOMER_REFUND_APPROVAL")
                assertEquals(person.unbarredRefunds(), line.first, "as the list marks them")
                line
            }
        val barred = 0L to 1L
        val free = 1L to 1L
        assertEquals(listOf(barred, barred, free, free), counts(), "the preparer and the counted cheque's confirmer")
        assertEquals(today().toString(), approver.line("CUSTOMER_REFUND_APPROVAL")["oldest"])
        assertNull(first.line("CUSTOMER_REFUND_APPROVAL")["oldest"], "nothing counted")
        assertEquals(1, JsonPath.read<Int>(approver.get(PATH).json(), "$.total"), "work to decide, in the badge")

        // Confirmed after the preparation: the second person confirmed a cheque counted in it now.
        c.receiptStep(cheques[1], "confirm-cheque", second, funds)
        assertEquals(listOf(barred, barred, barred, free), counts(), "the confirmer now")

        // The first cheque comes back: its confirmer is barred by what the refund kept at its preparation.
        val teller = c.client("receipt.read", "receipt.return", "sale.read", "bank.read")
        c.receiptStep(cheques[0], "return", teller, """{"reason":"El banco devolvió el cheque"}""")
        assertEquals(listOf(barred, barred, barred, free), counts(), "the confirmer at the preparation")
    }

    @Test
    fun `TC-REP-004-37 the refunds line needs both codes, is the company's own and empties on each decision`() {
        val c = company()
        val preparer = c.client("customer_refund.read", "customer_refund.prepare", "bank.read", "sale.read")
        val approver = c.client("customer_refund.read", "customer_refund.approve", "sale.read")
        val (sale) = c.owedSale(3_000) { listOf(c.receipt(it, 11_200)) }
        val refunds = (1..3).map { c.refund(sale, 1_000, preparer, "TRF-RCL-$it") }
        assertEquals(3L to 3L, approver.count("CUSTOMER_REFUND_APPROVAL"))
        for (codes in listOf(listOf("customer_refund.read"), listOf("customer_refund.approve"), listOf("customer_refund.prepare"))) {
            val without = c.client(*codes.toTypedArray()).kinds()
            assertEquals(emptyList<String>(), without.filter { it == "CUSTOMER_REFUND_APPROVAL" }, "$codes")
        }
        val stranger = company().client("customer_refund.read", "customer_refund.approve")
        assertEquals(0L to 0L, stranger.count("CUSTOMER_REFUND_APPROVAL"), "another company's refunds never count")

        c.refundStep(refunds[0], "approve", approver)
        assertEquals(2L to 2L, approver.count("CUSTOMER_REFUND_APPROVAL"), "approved")
        c.refundStep(refunds[1], "reject", approver, """{"reason":"No corresponde"}""")
        assertEquals(1L to 1L, approver.count("CUSTOMER_REFUND_APPROVAL"), "rejected")
        c.refundStep(refunds[2], "withdraw", preparer)
        assertEquals(0L to 0L, approver.count("CUSTOMER_REFUND_APPROVAL"), "withdrawn")
    }

    @Test
    fun `TC-REP-004-02 supplier and customer approvals respect segregation of duties`() {
        val c = company()
        for ((type, path, read, review, approve) in listOf(
            Subject("SUPPLIER", "/api/v1/suppliers", "supplier.read", "supplier.review", "supplier.approve"),
            Subject("CUSTOMER", "/api/v1/customers", "customer.read", "customer.review", "customer.approve"),
        )) {
            val u = c.client(read, review)
            val v = c.client(read, review)
            val w = c.client(read, review, approve)
            val x = c.client(read, approve)
            val (uId, vId) = c.userId(u) to c.userId(v)
            // Submitted by U and changed during its round by V, as the owner (the subject's own endpoints write the same steps).
            val id = UUID.randomUUID()
            val round = UUID.randomUUID()
            val k = c.nextCode()
            c.owner(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$round', '${c.tenant}', '$type', '$id', 1, '${clock.instant().minusSeconds(60)}')",
                c.step(round, "SUBMIT", uId),
                if (type == "SUPPLIER") {
                    c.supplierInsert(id, round, k, "${4_100_000 + k}", "PENDIENTE_VALIDACION")
                } else {
                    "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, customer_type, " +
                        "fiscal_verified, segment, " +
                        "created_by, updated_by) VALUES ('$id', '${c.tenant}', 'CLI-2026-${"%06d".format(k)}', 'PENDIENTE_VALIDACION', " +
                        "'$round', 'Cliente $k, S.A.', '${5_800_000 + k}', 'EMPRESA', true, 'INSTITUCIONAL', '$uId', '$uId')"
                },
                c.step(round, "EDIT", vId),
            )
            val validation = "${type}_VALIDATION"
            val approval = "${type}_APPROVAL"
            assertEquals(0L to 1L, u.count(validation), "$type: the submitter")
            assertEquals(0L to 1L, v.count(validation), "$type: the editor")
            assertEquals(1L to 1L, w.count(validation), "$type: W")
            w.post("$path/$id/validate", null, ifMatch(version(w, "$path/$id"))).andExpect(status().isOk)
            assertEquals(0L to 1L, w.count(approval), "$type: the validator")
            assertEquals(1L to 1L, x.count(approval), "$type: X")
            w
                .post("$path/$id/approve", null, ifMatch(version(w, "$path/$id")))
                .andExpect(status().`is`(422))
                .andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
                .andExpect(jsonPath("$.params.role").value("VALIDATOR"))
            x.post("$path/$id/approve", null, ifMatch(version(x, "$path/$id"))).andExpect(status().isOk)
            assertEquals(0L to 0L, x.count(approval), "$type: approved")
        }
    }

    private data class Subject(
        val type: String,
        val path: String,
        val read: String,
        val review: String,
        val approve: String,
    )

    @Test
    fun `TC-REP-004-03 purchase orders by level`() {
        val c = company()
        val all =
            arrayOf("purchase_order.read", "purchase_order.create", "purchase_order.review", "purchase_order.approve", "supplier.read")
        val s = c.client(*all, "purchase_order.approve_unlimited")
        val r = c.client("purchase_order.read", "purchase_order.review")
        val a = c.client("purchase_order.read", "purchase_order.approve")
        val b = c.client("purchase_order.read", "purchase_order.approve", "purchase_order.approve_unlimited")
        val path = "/api/v1/purchase-orders"

        fun order(total: Long): String {
            val body =
                """{"orderDate":"${today()}","requiredDate":"${today()}","supplierId":"${c.supplier}","branchId":"${c.branch}",""" +
                    """"quoteReference":"COT-1","lines":[{"kind":"GASTO","description":"Servicio","accountId":"${c.accounts.getValue(
                        "612010109",
                    )}",""" +
                    """"quantity":1000,"unitPrice":$total}]}"""
            val id: String = JsonPath.read(s.post(path, body, key()).andExpect(status().isCreated).json(201), "$.id")
            s.post("$path/$id/submit", null, ifMatch(version(s, "$path/$id"))).andExpect(status().isOk)
            return id
        }
        order(10_000)
        val big = order(3_000_000)
        assertEquals(2L to 2L, r.count("PURCHASE_ORDER_REVIEW"))
        assertEquals(0L to 2L, s.count("PURCHASE_ORDER_REVIEW"), "the submitter")
        r.post("$path/$big/review", null, ifMatch(version(r, "$path/$big"))).andExpect(status().isOk)
        assertEquals(1L to 1L, r.count("PURCHASE_ORDER_REVIEW"), "the level-1 order")
        assertEquals(0L to 1L, a.count("PURCHASE_ORDER_AUTHORIZATION"), "level 3 needs approve_unlimited")
        assertEquals(1L to 1L, b.count("PURCHASE_ORDER_AUTHORIZATION"))
        assertEquals(0L to 1L, s.count("PURCHASE_ORDER_AUTHORIZATION"), "the submitter, though unlimited")
        a.post("$path/$big/approve", null, ifMatch(version(a, "$path/$big"))).andExpect(status().`is`(403))
        b.post("$path/$big/approve", null, ifMatch(version(b, "$path/$big"))).andExpect(status().isOk)
    }

    @Test
    fun `TC-REP-004-04 payments, payments to SAT, transfers and stock adjustments`() {
        val c = company()
        val p = c.client("payment.read", "payment.approve")
        val q = c.client("payment.read", "payment.approve")
        val l = c.client("stock_transfer.read", "stock_transfer.approve")
        val m = c.client("stock_transfer.read", "stock_transfer.approve")
        val r = c.client("stock_adjustment.read", "stock_adjustment.approve")
        val s = c.client("stock_adjustment.read", "stock_adjustment.approve")
        // The rounds as their subjects open them, written as the owner: each endpoint's agreement with the count is stage 1's test
        // (SupplierPaymentApproveApiTest, TransferApiTest, StockAdjustmentApprovalApiTest).
        c.openRound("PAYMENT", c.userId(p))
        c.openRound("SAT_PAYMENT", c.userId(p))
        val i = c.client("import_file.read", "import_file.approve")
        val j = c.client("import_file.read", "import_file.approve")
        c.openRound("IMPORT_CLOSE", c.userId(i))
        c.openRound("STOCK_TRANSFER", c.userId(l))
        c.openRound("STOCK_ADJUSTMENT", c.userId(r))
        // Slice 14c-2: an expense report's round, seen by a holder of its approval and of advance.read, never by its submitter.
        val e = c.client("expense_report.approve", "advance.read")
        val f = c.client("expense_report.approve", "advance.read")
        val noRead = c.client("expense_report.approve")
        c.openRound("EXPENSE_REPORT", c.userId(e))
        assertEquals(0L to 1L, p.count("PAYMENT_APPROVAL"))
        assertEquals(1L to 1L, q.count("PAYMENT_APPROVAL"))
        assertEquals(0L to 1L, p.count("SAT_PAYMENT_APPROVAL"), "the preparer of the payment to SAT")
        assertEquals(1L to 1L, q.count("SAT_PAYMENT_APPROVAL"))
        assertEquals(0L to 1L, i.count("IMPORT_CLOSE_APPROVAL"), "the requester of the close")
        assertEquals(1L to 1L, j.count("IMPORT_CLOSE_APPROVAL"))
        assertEquals(0L to 1L, l.count("STOCK_TRANSFER_APPROVAL"))
        assertEquals(1L to 1L, m.count("STOCK_TRANSFER_APPROVAL"))
        assertEquals(0L to 1L, r.count("STOCK_ADJUSTMENT_APPROVAL"), "the requester")
        assertEquals(1L to 1L, s.count("STOCK_ADJUSTMENT_APPROVAL"))
        assertEquals(0L to 1L, e.count("EXPENSE_REPORT_APPROVAL"), "the submitter of the report")
        assertEquals(1L to 1L, f.count("EXPENSE_REPORT_APPROVAL"))
        assertEquals(emptyList<Any>(), noRead.lines().filter { it["kind"] == "EXPENSE_REPORT_APPROVAL" }, "without advance.read")
    }

    @Test
    fun `TC-REP-004-14 the assets' movements`() {
        val c = company()
        val u = c.client("fixed_asset.read", "fixed_asset.move")
        val v = c.client("fixed_asset.read", "fixed_asset.move")
        val reader = c.client("fixed_asset.read")
        // Slice 19b (BR-AST-016): a movement's round as UC-AST-011 opens it, written as the owner; the endpoints' agreement with the
        // round is AssetMovementApiTest's.
        c.openRound("FIXED_ASSET_MOVEMENT", c.userId(u))
        assertEquals(0L to 1L, u.count("FIXED_ASSET_MOVEMENT_APPROVAL"), "the requester does not decide")
        assertEquals(1L to 1L, v.count("FIXED_ASSET_MOVEMENT_APPROVAL"))
        assertEquals(emptyList<String>(), reader.kinds().filter { it.startsWith("FIXED_ASSET") })
    }

    /**
     * A pre-invoice in draft (slice 21a) of a rental of an institutional contract, generated by [generatedBy] and changed by
     * [changedBy], written as the owner in one transaction (its line needs its bill written by the same transaction).
     */
    private var projects = 0

    private fun draftBill(
        c: Dash,
        generatedBy: UUID,
        changedBy: UUID? = null,
    ) {
        val (customer, round, contract, line, product) = List(5) { UUID.randomUUID() }
        val (batch, bill) = UUID.randomUUID() to UUID.randomUUID()
        val t = c.tenant
        val nit = (5_800_000..5_899_999).random()
        c.owner(
            // The customer's status does not matter to the line: left at its round's first step.
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$t', 'CUSTOMER', '$customer', 1, now())",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "VALUES ('$t', '$round', 'SUBMIT', '${UUID.randomUUID()}', now())",
            "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, customer_type, fiscal_verified, " +
                "segment, created_by, updated_by) VALUES ('$customer', '$t', 'CLI-2026-${"%06d".format(nit % 1_000_000)}', " +
                "'PENDIENTE_VALIDACION', " +
                "'$round', 'Cliente institucional, S.A.', '$nit', 'EMPRESA', true, 'INSTITUCIONAL', '$generatedBy', '$generatedBy')",
            "INSERT INTO product (id, tenant_id, code, name, kind, purchasable, consumable) VALUES ('$product', '$t', " +
                "'SEG-${product.toString().take(6).uppercase()}', 'Servicio de seguridad', 'SERVICIO', false, false)",
            "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$t', '$product', 0, 4500)",
            "INSERT INTO customer_contract (id, tenant_id, customer_id, reference, unit, frequency, branch_id, project_id) VALUES " +
                "('$contract', '$t', '$customer', 'CT-${contract.toString().take(6)}', 'Sede', 'QUINCENAL', '${c.branch}', " +
                "'${TestDimensions.project(t, "%03d".format(++projects))}')",
            "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, description, quantity) VALUES " +
                "('$line', '$t', '$contract', 1, 'RENTA', '$product', 'Renta', 1000)",
        )
        c.owner(
            "INSERT INTO billing_batch (id, tenant_id, number, frequency, period_start, period_end, created_by) VALUES ('$batch', '$t', " +
                "'FM-2026-${"%06d".format((1..999_999).random())}', 'QUINCENAL', '2026-11-01', '2026-11-15', '$generatedBy')",
            "INSERT INTO billing_bill (id, tenant_id, batch_id, contract_id, customer_id, period_start, period_end, invoice_date, " +
                "description, total, generated_by, created_by, updated_by) VALUES ('$bill', '$t', '$batch', '$contract', '$customer', " +
                "'2026-11-01', '2026-11-15', '2026-11-15', 'Servicios de seguridad', 45000, '$generatedBy', '$generatedBy', '$generatedBy')",
            "INSERT INTO billing_bill_line (id, tenant_id, bill_id, line_no, contract_line_id, kind, billable_hours, rate, amount, base, " +
                "vat) VALUES ('${UUID.randomUUID()}', '$t', '$bill', 1, '$line', 'RENTA', 1000, 45000, 45000, 40179, 4821)",
        )
        changedBy?.let {
            c.owner(
                "UPDATE billing_bill SET changed_by = changed_by || '$it'::uuid, updated_by = '$it', version = version + 1 WHERE id = '$bill'",
            )
        }
    }

    @Test
    fun `TC-REP-004-16 pre-invoices to review (slice 21a)`() {
        val c = company()
        val g = c.client("billing.read", "billing.review")
        val k = c.client("billing.read", "billing.review")
        val r = c.client("billing.read", "billing.review")
        val reader = c.client("billing.read")
        val (gId, kId) = c.userId(g) to c.userId(k)
        draftBill(c, generatedBy = gId)
        draftBill(c, generatedBy = gId, changedBy = kId)
        assertEquals(0L to 2L, g.count("BILLING_TO_REVIEW"), "the generator of both")
        assertEquals(1L to 2L, k.count("BILLING_TO_REVIEW"), "the corrector of one")
        assertEquals(2L to 2L, r.count("BILLING_TO_REVIEW"))
        assertEquals(emptyList<String>(), reader.kinds())
        assertEquals(0L to 0L, company().client("billing.read", "billing.review").count("BILLING_TO_REVIEW"), "another company's none")
    }

    @Test
    fun `TC-REP-004-05 cash closes in review`() {
        val c = company()
        val cashierC = c.client("cash.read", "cash.operate")
        val s = c.client("cash.read", "cash.operate")
        val t = c.client("cash.read", "cash.operate")
        val only = c.client("cash.operate")
        val (cId, sId) = c.userId(cashierC) to c.userId(s)
        c.sessionInReview(cashier = cId, closedBy = cId)
        c.sessionInReview(cashier = UUID.randomUUID(), closedBy = sId)
        assertEquals(1L to 2L, cashierC.count("CASH_CLOSE_REVIEW"), "D's only")
        assertEquals(1L to 2L, s.count("CASH_CLOSE_REVIEW"), "C's only")
        assertEquals(2L to 2L, t.count("CASH_CLOSE_REVIEW"))
        assertEquals(emptyList<String>(), only.kinds())
    }

    @Test
    fun `TC-REP-004-06 sales, received DTEs' alerts and low stock`() {
        val c = company()
        val today = today()
        // A sale rejected 31 days ago, issued then (the certifier takes a sale of the last few days only).
        clock.setTo(Instant.parse("2026-10-17T18:00:00Z"))
        certifier.mode = SimulatedMode.REJECT
        c.sale(date = LocalDate.parse("2026-10-17"), by = c.client("sale.read", "sale.create"))
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
        c.sale(date = today.minusDays(1))
        certifier.mode = SimulatedMode.UNREACHABLE
        c.sale()
        certifier.mode = SimulatedMode.SUCCEED
        val voiding = c.sale()
        certifier.mode = SimulatedMode.UNREACHABLE
        c.voidSale(voiding).andExpect(status().isOk)
        certifier.mode = SimulatedMode.SUCCEED

        // Received DTEs: two batches with an alert (a duplicate whose live invoice differs, DUPLICADA_DIFIERE), one without, and one
        // with an alert imported 91 days ago.
        val nit = c.nitOf(c.supplier)
        val date = today.minusDays(1)
        listOf("D3", "D4", "D5").forEach { c.invoice(11_200, date = date, series = it, number = "1", dteType = "FCAM") }
        val first = c.dteBatch(listOf(c.dteRow(nit, "D3", "1", date), c.dteRow(nit, "P1", "1", date)))
        val second = c.dteBatch(listOf(c.dteRow(nit, "D4", "1", date)))
        val clean = c.dteBatch(listOf(c.dteRow(nit, "P2", "1", date)))
        val old = c.dteBatch(listOf(c.dteRow(nit, "D5", "1", date)))
        c.importedAt(old, clock.instant().minusSeconds(91L * 24 * 3600))

        // Low stock: three products low at one branch, one at both, one low at one branch though its total is above its minimum, one
        // with a minimum and no stock record, one above its minimum.
        repeat(3) { c.opening(c.product(minimum = 5_000), 1_000, 1_000, today) }
        c.product(minimum = 5_000).also {
            c.opening(it, 1_000, 1_000, today)
            c.opening(it, 2_000, 2_000, today, c.branch2)
        }
        c.product(minimum = 5_000).also {
            c.opening(it, 1_000, 1_000, today)
            c.opening(it, 9_000, 9_000, today, c.branch2)
        }
        c.product(minimum = 5_000)
        c.opening(c.product(minimum = 1_000), 5_000, 5_000, today)
        // And one low at a branch but inactive: no alert (BR-INV-004, user 2026-12-08), though the stock list still shows it.
        c.product(minimum = 5_000).also {
            c.opening(it, 1_000, 1_000, today)
            c.deactivate(it)
        }

        val contador = c.client(*Profiles.CONTADOR)
        assertEquals(1L, contador.count("SALE_FEL_PENDING").first)
        assertEquals(1L, contador.count("SALE_FEL_REJECTED").first, "the 31-day-old rejection is not counted")
        assertEquals("${today.minusDays(30)}", contador.line("SALE_FEL_REJECTED")["since"])
        val dte = contador.line("DTE_ALERTS")
        assertEquals(2L, (dte["count"] as Number).toLong())
        assertEquals("${today.minusDays(90)}", dte["since"])
        @Suppress("UNCHECKED_CAST")
        val batches = dte["batches"] as List<Map<String, Any?>>
        assertEquals(listOf(second, first), batches.map { it["id"] }, "newest first; the clean and the 91-day-old batch absent")
        batches.forEach { assertEquals(c.alertCount(it["id"] as String), (it["alerts"] as Number).toInt()) }
        assertEquals(1, c.alertCount(old), "the old batch has its alert, out of the window")
        assertEquals(0, c.alertCount(clean))
        listOf("SALE_FEL_PENDING", "DTE_ALERTS").forEach {
            assertNull(contador.line(it)["waiting"])
            assertNull(contador.line(it)[if (it == "DTE_ALERTS") "waiting" else "batches"])
        }

        assertEquals(1L, c.client(*Profiles.FIN_GER).count("SALE_VOID_PENDING").first)
        val buyer = c.client(*Profiles.COMPRAS_AUX)
        val stockList: Number =
            JsonPath.read(
                c.client("stock.read", "product.read").get("/api/v1/stock", "low" to "true").json(),
                "$.page.total",
            )
        assertEquals(5L, buyer.count("LOW_STOCK").first)
        // UC-INV-006's total with low=true: the inactive product is in neither (user 2026-12-09).
        assertEquals(stockList.toLong(), buyer.count("LOW_STOCK").first)
    }

    @Test
    fun `TC-REP-004-33 the total counts the work to decide and leaves the alert lines out`() {
        val c = company()
        val today = today()
        val reviewer = c.client("supplier.read", "supplier.review", "stock.read", "purchase_order.create")
        val submitter = UUID.randomUUID()
        repeat(2) { c.openRound("SUPPLIER", submitter) }
        // Two products low: the LOW_STOCK line says 2, an alert, not work to decide.
        repeat(2) { c.opening(c.product(minimum = 5_000), 1_000, 1_000, today) }
        val body = JsonPath.parse(reviewer.get(PATH).json())
        assertEquals(2L, body.read<List<Number>>("$.lines[?(@.kind=='LOW_STOCK')].count").single().toLong())
        assertEquals(2L, body.read<List<Number>>("$.lines[?(@.kind=='SUPPLIER_VALIDATION')].count").single().toLong())
        assertEquals(2L, body.read<Number>("$.total").toLong(), "the two supplier rounds; the low-stock line is not work to decide")
        // Whoever has nothing waiting: a total of 0, and the line present with its zero.
        val idle = company().client("supplier.read", "supplier.review")
        assertEquals(0L, JsonPath.read<Number>(idle.get(PATH).json(), "$.total").toLong())
        assertEquals(0L, idle.count("SUPPLIER_VALIDATION").first)
        // No line at all: still a total.
        assertEquals(0L, JsonPath.read<Number>(c.client("journal.read").get(PATH).json(), "$.total").toLong())
    }

    @Test
    fun `TC-REP-004-34 oldest is the date the oldest counted item has waited since`() {
        val c = company()
        val reviewer = c.client("supplier.read", "supplier.review", "supplier.approve", "stock.read", "purchase_order.create")
        val starter = c.client("supplier.read", "supplier.review")
        val other = c.client("supplier.read", "supplier.review")
        // Two supplier rounds: the first opened late on the 14th in Guatemala (already the 15th in UTC) and submitted by the starter,
        // the second on the 18th and submitted by someone else.
        val first = c.openRound("SUPPLIER", c.userId(starter))
        val second = c.openRound("SUPPLIER", UUID.randomUUID())
        c.owner(
            "ALTER TABLE approval_round DISABLE TRIGGER USER",
            "UPDATE approval_round SET opened_at = '2026-12-15T04:00:00Z' WHERE id = '$first'",
            "UPDATE approval_round SET opened_at = '2026-12-18T15:00:00Z' WHERE id = '$second'",
            "ALTER TABLE approval_round ENABLE TRIGGER USER",
        )
        assertEquals("2026-12-14", reviewer.line("SUPPLIER_VALIDATION")["oldest"], "the company's date, not UTC's")
        assertEquals("2026-12-14", other.line("SUPPLIER_VALIDATION")["oldest"])
        // The starter is barred from the older round: only the newer one is counted, and it is the one they wait for.
        assertEquals(1L to 2L, starter.count("SUPPLIER_VALIDATION"))
        assertEquals("2026-12-18", starter.line("SUPPLIER_VALIDATION")["oldest"])
        // A line with nothing counted, and one that is no wait, carry no date.
        assertNull(reviewer.line("SUPPLIER_APPROVAL")["oldest"])
        assertNull(reviewer.line("LOW_STOCK")["oldest"])
    }

    @Test
    fun `TC-REP-004-07 lines only for who can act on them`() {
        val c = company()
        val expected =
            mapOf(
                "VENTAS_AUX" to (Profiles.VENTAS_AUX to listOf("SALE_FEL_PENDING", "SALE_FEL_REJECTED")),
                "CAJERO" to (Profiles.CAJERO to listOf("SALE_FEL_PENDING", "SALE_FEL_REJECTED")),
                "COMPRAS_AUX" to (Profiles.COMPRAS_AUX to listOf("LOW_STOCK")),
                "COMPRAS_REV" to
                    (
                        Profiles.COMPRAS_REV to
                            listOf("SUPPLIER_VALIDATION", "PURCHASE_ORDER_REVIEW", "PURCHASE_ORDER_REVISION", "STOCK_ADJUSTMENT_APPROVAL")
                    ),
                "LOG_GER" to
                    (
                        Profiles.LOG_GER to
                            listOf(
                                "SUPPLIER_APPROVAL",
                                "PURCHASE_ORDER_AUTHORIZATION",
                                "PURCHASE_ORDER_REVISION",
                                "SUPPLIER_INVOICE_AUTHORIZATION",
                                "STOCK_TRANSFER_APPROVAL",
                                "STOCK_ADJUSTMENT_APPROVAL",
                                "LOW_STOCK",
                            )
                    ),
                "CONTADOR" to
                    (
                        Profiles.CONTADOR to
                            listOf(
                                "FIXED_ASSET_MOVEMENT_APPROVAL",
                                "CASH_CLOSE_REVIEW",
                                "SALE_FEL_PENDING",
                                "SALE_FEL_REJECTED",
                                "DTE_ALERTS",
                            )
                    ),
                "TESORERIA" to (Profiles.TESORERIA to listOf("CASH_CLOSE_REVIEW")),
                "FIN_GER" to
                    (
                        Profiles.FIN_GER to
                            listOf(
                                "PAYMENT_APPROVAL",
                                "SAT_PAYMENT_APPROVAL",
                                "CUSTOMER_REFUND_APPROVAL",
                                "IMPORT_CLOSE_APPROVAL",
                                "SUPPLIER_REGULARISATION_APPROVAL",
                                "EXPENSE_REPORT_APPROVAL",
                                "BUDGET_APPROVAL",
                                "BUDGET_SEGMENT_APPROVAL",
                                "FIXED_ASSET_MOVEMENT_APPROVAL",
                                "STOCK_ADJUSTMENT_APPROVAL",
                                "PERIOD_CLOSE_DUE",
                                "PERIOD_REOPEN_APPROVAL",
                                "SALE_VOID_PENDING",
                            )
                    ),
                "AUDITOR" to (Profiles.AUDITOR to emptyList()),
                "ADMIN" to (Profiles.ADMIN to ALL_LINES),
                "none" to (emptyArray<String>() to emptyList()),
            )
        expected.forEach { (profile, pair) ->
            val (codes, lines) = pair
            val answer = c.client(*codes).lines()
            assertEquals(lines, answer.map { it["kind"] }, profile)
            answer.forEach { assertEquals(0L, (it["count"] as Number).toLong(), "$profile ${it["kind"]}: zero counts included") }
        }
    }

    @Test
    fun `TC-PRL-017-04 the payroll lines, novedades to validate and runs to approve`() {
        val c = company()
        val validator = c.client("payroll.validate", "payroll.read")
        val importer = c.client("payroll.validate", "payroll.read")
        val importerId = c.userId(importer)
        val period = UUID.randomUUID()
        c.owner(
            "INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status, " +
                "created_by, updated_by) VALUES ('$period', '${c.tenant}', 'Q1', '2026-11-01', '2026-11-01', '2026-11-15', 'ABIERTO', " +
                "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            "UPDATE payroll_period SET contributors = ARRAY['$importerId'::uuid], version = version + 1 WHERE id = '$period'",
        )
        // The import's row count is proved at commit against its rows (a labour file's attendance, which this module cannot build):
        // the fixture names none, so the proof is off for this one insert and on again whatever happens.
        c.owner("ALTER TABLE attendance_import DISABLE TRIGGER attendance_import_count_tg")
        try {
            c.owner(
                "INSERT INTO attendance_import (id, tenant_id, period_id, file_name, file_sha256, row_count, created_by) " +
                    "VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$period', 'asistencia.csv', '${"c".repeat(64)}', 1, '$importerId')",
            )
        } finally {
            c.owner("ALTER TABLE attendance_import ENABLE TRIGGER attendance_import_count_tg")
        }
        // The validator is none of the period's contributors, the person who imported is: only the first may act (BR-PRL-023).
        assertEquals(1L to 1L, validator.count("PAYROLL_NOVELTIES_TO_VALIDATE"))
        assertEquals(0L to 1L, importer.count("PAYROLL_NOVELTIES_TO_VALIDATE"))
        // A run sent for approval: its preparer is the submitter and its period's validator an editor of the round, both barred.
        val preparer = c.client("payroll.prepare", "payroll.approve", "payroll.read")
        val approver = c.client("payroll.approve", "payroll.read")
        val periodValidator = c.client("payroll.approve", "payroll.read")
        val round = c.openRound("PAYROLL", c.userId(preparer), "EDIT" to c.userId(periodValidator))
        // The two-step plan (T-PRL P1): the approval is pending only once the accountant has reviewed the run.
        assertEquals(0L to 0L, approver.count("PAYROLL_RUN_APPROVAL"), "waiting for its review")
        c.owner(c.step(round, "VALIDATE", UUID.randomUUID()))
        assertEquals(0L to 1L, preparer.count("PAYROLL_RUN_APPROVAL"), "the preparer")
        assertEquals(0L to 1L, periodValidator.count("PAYROLL_RUN_APPROVAL"), "the period's validator, an editor of the round")
        assertEquals(1L to 1L, approver.count("PAYROLL_RUN_APPROVAL"))
    }

    @Test
    fun `TC-REP-004-17 the payroll run lines follow the run's flow, each for the person who may take the step`() {
        val c = company()
        val steps = arrayOf("payroll.review", "payroll.approve", "payroll.pay", "payroll.read")
        val preparer = c.client(*steps)
        val periodValidator = c.client(*steps)
        val reviewer = c.client(*steps)
        val approver = c.client(*steps)
        val reader = c.client("payroll.read")
        val p = c.userId(preparer)
        val v = c.userId(periodValidator)
        val r = c.userId(reviewer)

        // A run sent for review: the engine bars its preparer and the editor of its round (the period's validator).
        val round = c.openRound("PAYROLL", p, "EDIT" to v)
        assertEquals(0L to 1L, preparer.count("PAYROLL_RUN_REVIEW"))
        assertEquals(0L to 1L, periodValidator.count("PAYROLL_RUN_REVIEW"))
        assertEquals(1L to 1L, reviewer.count("PAYROLL_RUN_REVIEW"))
        assertEquals(0L to 0L, reviewer.count("PAYROLL_RUN_APPROVAL"), "waiting for its review")
        c.owner(c.step(round, "VALIDATE", r))
        assertEquals(0L to 0L, reviewer.count("PAYROLL_RUN_REVIEW"))
        assertEquals(0L to 1L, reviewer.count("PAYROLL_RUN_APPROVAL"), "the reviewer does not approve")
        assertEquals(1L to 1L, approver.count("PAYROLL_RUN_APPROVAL"))
        // The run's close and pay lines are retired (V338:Q5): a run is paid by lots (TC-REP-004-19).
        assertEquals(emptyList<String>(), approver.kinds().filter { it == "PAYROLL_RUN_TO_CLOSE" || it == "PAYROLL_RUN_TO_PAY" })
        // Whoever holds only `payroll.read` sees none of the lines.
        assertEquals(emptyList<String>(), reader.kinds().filter { it.startsWith("PAYROLL_RUN") })
    }

    @Test
    fun `TC-REP-004-18 the pay change line counts the open pay change rounds the person did not propose`() {
        val c = company()
        val proposer = c.client("payroll_change.approve", "payroll.read")
        val approver = c.client("payroll_change.approve", "payroll.read")
        assertEquals(0L to 0L, approver.count("PAYROLL_CHANGE_APPROVAL"), "nothing pending")
        c.openRound("PAYROLL_CHANGE", c.userId(proposer))
        assertEquals(0L to 1L, proposer.count("PAYROLL_CHANGE_APPROVAL"), "the proposer is barred")
        assertEquals(1L to 1L, approver.count("PAYROLL_CHANGE_APPROVAL"))
        assertEquals(emptyList<String>(), c.client("payroll_change.approve").kinds().filter { it == "PAYROLL_CHANGE_APPROVAL" })
        assertEquals(emptyList<String>(), c.client("payroll.read").kinds().filter { it == "PAYROLL_CHANGE_APPROVAL" })
    }

    @Test
    fun `TC-REP-004-24 the payroll change line also counts the open file-change rounds the person did not propose`() {
        val c = company()
        val proposer = c.client("payroll_change.approve", "payroll.read")
        val approver = c.client("payroll_change.approve", "payroll.read")
        c.openRound("PAYROLL_CHANGE", c.userId(proposer))
        c.openRound("PAYROLL_FILE_CHANGE", c.userId(proposer))
        c.openRound("PAYROLL_FILE_CHANGE", c.userId(approver))
        assertEquals(1L to 3L, proposer.count("PAYROLL_CHANGE_APPROVAL"), "the proposer is barred from their own rounds")
        assertEquals(2L to 3L, approver.count("PAYROLL_CHANGE_APPROVAL"), "the pay change and the file change of the other person")
        assertEquals(emptyList<String>(), c.client("payroll.read").kinds().filter { it == "PAYROLL_CHANGE_APPROVAL" })
    }

    @Test
    fun `TC-REP-004-12 the period lines`() {
        val c = company()
        val period = arrayOf("period.close", "period.reopen", "period.read")
        // The 19th of November (Guatemala): October open, not due yet.
        clock.setTo(Instant.parse("2026-11-19T18:00:00Z"))
        assertEquals(0L to null, c.client(*period).count("PERIOD_CLOSE_DUE"))

        clock.setTo(Instant.parse("2026-11-20T18:00:00Z"))
        val u = c.client(*period)
        val v = c.client(*period)
        val w = c.client("period.read")
        val september = c.periods.getValue(2026).getValue(9)
        c.owner(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '$september'",
        )
        val request: String =
            JsonPath.read(
                u
                    .post("/api/v1/periods/$september/reopen-requests", """{"reason":"Ajuste de septiembre"}""", key())
                    .andExpect(status().isCreated)
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            )

        assertEquals(1L to null, u.count("PERIOD_CLOSE_DUE"))
        assertEquals("2026-10-01", u.line("PERIOD_CLOSE_DUE")["since"])
        assertEquals(0L to 1L, u.count("PERIOD_REOPEN_APPROVAL"), "the requester does not decide")
        assertEquals(1L to 1L, v.count("PERIOD_REOPEN_APPROVAL"))
        assertEquals(emptyList<String>(), w.kinds().filter { it.startsWith("PERIOD_") })

        u
            .post("/api/v1/period-reopen-requests/$request/approve", null, ifMatch(1))
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
        v.post("/api/v1/period-reopen-requests/$request/approve", null, ifMatch(1)).andExpect(status().isOk)
        assertEquals(0L to 0L, v.count("PERIOD_REOPEN_APPROVAL"))

        val october = c.periods.getValue(2026).getValue(10)
        val version = c.query("SELECT version FROM accounting_period WHERE id = ?", october).single()["version"] as Number
        v.post("/api/v1/periods/$october/close", null, ifMatch(version)).andExpect(status().isOk)
        assertEquals(0L to null, v.count("PERIOD_CLOSE_DUE"))
        assertNull(v.line("PERIOD_CLOSE_DUE")["since"])
    }

    /**
     * T-ASOC S5: each association line is shown to the holders of its codes alone (a holder of one code of an `anyOf` set, or of all of
     * an `all` set, and no one with less), and a lot's cancellation counts what the engine counts: not for its requester. The counts
     * of the loans' lines against the real flow are `AssociationPendingWorkApiTest`'s (TC-REP-004-26..31).
     */
    @Test
    fun `TC-REP-004-25 the association lines show to the holders of their codes`() {
        val c = company()
        val codes =
            mapOf(
                "ASOC_CREDIT_APPROVAL" to listOf("association_credit.approve"),
                "ASOC_RELEASE_SIGNATURE" to listOf("association_release.sign_treasury"),
                "ASOC_DISBURSEMENT_TO_RECORD" to listOf("association_disbursement.create", "association_disbursement.read"),
                "ASOC_LOT_TO_APPLY" to listOf("association_lot.create", "association_lot.read"),
                "ASOC_LOT_CANCEL_APPROVAL" to listOf("association_lot.approve", "association_lot.read"),
                "ASOC_EXCEPTION_APPROVAL" to listOf("association_exception.approve_unlimited", "association_loan.read"),
            )
        for ((kind, held) in codes) {
            val holder = c.client(*held.toTypedArray())
            assertEquals(0L, holder.count(kind).first, "$kind: shown to its holder")
            assertEquals(listOf(kind), holder.kinds().filter { it.startsWith("ASOC_") }, "$kind: the only association line")
            // One code short of the set: nothing (an `anyOf` set is the exception: its one code is all it needs).
            if (held.size > 1) {
                val short = c.client(held.first())
                assertEquals(emptyList<String>(), short.kinds().filter { it.startsWith("ASOC_") }, "$kind: one code short")
            }
        }
        assertEquals(emptyList<String>(), c.client("payment.read").kinds().filter { it.startsWith("ASOC_") })
        val requester = c.client("association_lot.approve", "association_lot.read")
        val decider = c.client("association_lot.approve", "association_lot.read")
        c.openRound("ASOC_LOT_CANCEL", c.userId(requester))
        assertEquals(0L to 1L, requester.count("ASOC_LOT_CANCEL_APPROVAL"), "the requester of the cancellation")
        assertEquals(1L to 1L, decider.count("ASOC_LOT_CANCEL_APPROVAL"))
        assertEquals(emptyList<Any>(), c.client("association_lot.read").lines(), "the reader alone sees no line")
    }

    /**
     * T-ASOC S5: with association work waiting (credit, release and lot-cancellation rounds open in the company), a person with no
     * association code gets no association line, and one with only read codes gets none of the six lines that ask to act. The gate is
     * `Part`'s, applied on the server; the loan-based counts against the real flow are `AssociationPendingWorkApiTest`'s.
     */
    @Test
    fun `TC-REP-004-32 no association line for no code or for read codes alone`() {
        val c = company()
        val worker = c.client("association_lot.approve", "association_lot.read")
        c.openRound("ASOC_CREDIT", c.userId(worker))
        c.openRound("ASOC_RELEASE", c.userId(worker))
        c.openRound("ASOC_LOT_CANCEL", c.userId(worker))
        val other = c.client("association_lot.approve", "association_lot.read")
        assertEquals(1L to 1L, other.count("ASOC_LOT_CANCEL_APPROVAL"), "the work exists for a holder of the code")
        val association = { client: TestClient -> client.kinds().filter { it.startsWith("ASOC_") } }
        assertEquals(emptyList<String>(), association(c.client()), "no code at all")
        assertEquals(emptyList<String>(), association(c.client("payment.read", "supplier.read")), "codes of other modules")
        val reads =
            c.client(
                "association_loan.read",
                "association_lot.read",
                "association_disbursement.read",
                "association_member.read",
                "association_member.bank_read",
            )
        assertEquals(emptyList<String>(), association(reads), "read codes alone")
        assertEquals(listOf("ASOC_LOT_CANCEL_APPROVAL"), association(worker), "the one line its codes open")
    }

    @Test
    fun `TC-REP-004-08 tenant isolation and parameters`() {
        val a = company()
        val b = company()
        a.openRound("SUPPLIER", UUID.randomUUID())
        a.openRound("SUPPLIER", UUID.randomUUID())
        b.openRound("SUPPLIER", UUID.randomUUID())
        val date = today().minusDays(1)
        a.invoice(11_200, date = date, series = "D9", number = "1", dteType = "FCAM")
        a.dteBatch(listOf(a.dteRow(a.nitOf(a.supplier), "D9", "1", date)))
        val reader = b.client(*Profiles.ADMIN)
        assertEquals(1L to 1L, reader.count("SUPPLIER_VALIDATION"))
        assertEquals(0L, reader.count("DTE_ALERTS").first)
        assertEquals(emptyList<Any>(), reader.line("DTE_ALERTS")["batches"], "A's batches never appear")
        reader
            .get(PATH, "x" to "1")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
            .andExpect(jsonPath("$.params.param").value("x"))
        client().get(PATH).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"))
    }

    private companion object {
        const val PATH = "/api/v1/reports/pending"

        /** The company's `ADMIN` holds no association code (those profiles are the association's, TC-REP-004-25). */
        val ALL_LINES = PendingKind.entries.map { it.name }.filterNot { it.startsWith("ASOC_") }
    }
}

private fun org.springframework.test.web.servlet.ResultActions.json(expected: Int): String = andReturn().response.contentAsString
