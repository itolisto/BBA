package com.bbacore.integrations.sal

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import java.io.File
import java.time.LocalDate
import java.util.UUID

/**
 * The plans of the queries on `customer_refund_movement` and of the sales list's `open` and `creditable` filters (BR-SAL-050, T-REF
 * stage 4; db/CLAUDE.md, "Indexes") at the worst case of the two filters: 20 000 certified credit sales of 40 customers, every one
 * collected in full by a receipt and all but 20 credited in full too, so each owes its total back (a `NOTA` movement), one in twenty
 * with a transfer besides. Loaded in bulk with the user triggers off, then analysed. Run as the application role, tenant bound,
 * parallel workers off. Written to `build/sale-refund-plans.txt` for the use cases' evidence. A volume test (`-PvolumeTests`).
 *
 * The same sales then take one refund to a customer each (UC-SAL-060..064, stage 5b): most posted, some pending or withdrawn, and the
 * queries of `customer_refund` are read the same way.
 */
@Tag("volume")
class SaleRefundPayablePlanTest : SaleTestBase() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private fun plan(
        tenant: UUID,
        title: String,
        sql: String,
        report: StringBuilder,
        vararg parameters: Pair<String, Any?>,
    ): String {
        val text =
            tenantTransaction.execute(tenant) {
                jdbc.sql("SET LOCAL max_parallel_workers_per_gather = 0").update()
                var warm = jdbc.sql("EXPLAIN (ANALYZE) $sql").param("tenant", tenant)
                parameters.forEach { (name, value) -> warm = warm.param(name, value) }
                warm.query(String::class.java).list()
                var statement = jdbc.sql("EXPLAIN (ANALYZE, BUFFERS) $sql").param("tenant", tenant)
                parameters.forEach { (name, value) -> statement = statement.param(name, value) }
                statement.query(String::class.java).list().joinToString("\n")
            }
        report.append("-- $title: ${ms(text)} ms\n-- $sql\n").append(text.lines().joinToString("\n") { "--   $it" }).append("\n\n")
        return text
    }

    private fun ms(plan: String): Double = Regex("Execution Time: ([0-9.]+) ms").find(plan)!!.groupValues[1].toDouble()

    @Test
    fun `the refund movements' queries and the sales filters use their indexes at volume`() {
        val c = company()
        val t = c.tenant
        val customers = (1..CUSTOMERS).map { c.customer() }
        load(c, customers)
        val report = StringBuilder()
        val page = SqlArrayValue("uuid", *(1..50).map { md5(t, "s${it * 100}") }.toTypedArray())
        val one = md5(t, "s100")
        val customer = customers[7]
        val figures =
            plan(
                t,
                "UC-SAL-001 / UC-SAL-002: a page's movements (SaleCollections.refundFigures)",
                "SELECT m.sale_id, coalesce(sum(m.amount) FILTER (WHERE m.kind IN $MOVED), 0) AS moved, coalesce(sum(m.amount), 0) " +
                    "AS owed FROM customer_refund_movement m WHERE m.tenant_id = :tenant AND m.sale_id = ANY(:ids) " +
                    "GROUP BY m.sale_id ORDER BY m.sale_id",
                report,
                "ids" to page,
            )
        val history =
            plan(
                t,
                "UC-SAL-010..012, 033, 041: the movements of the sales an event touches (SaleRefundPayables.history)",
                "SELECT sale_id, amount, event_date, entry_id FROM customer_refund_movement " +
                    "WHERE tenant_id = :tenant AND sale_id = ANY(:ids) ORDER BY sale_id, created_at, id",
                report,
                "ids" to SqlArrayValue("uuid", one),
            )
        val account =
            plan(
                t,
                "UC-SAL-038: the sale's fixed payable account (SaleRefundPayables.accountFor, and the movement's guard)",
                "SELECT account_id FROM customer_refund_movement WHERE tenant_id = :tenant AND sale_id = :sale " +
                    "ORDER BY created_at, id LIMIT 1",
                report,
                "sale" to one,
            )
        val ofNote =
            plan(
                t,
                "sale_note_entry_agrees: a note's movement",
                "SELECT count(*) FROM customer_refund_movement m WHERE m.tenant_id = :tenant AND m.document_type = 'SALE_NOTE' " +
                    "AND m.document_id = :note AND m.kind = 'NOTA'",
                report,
                "note" to md5(t, "n100"),
            )
        val owed =
            plan(
                t,
                "UC-CLI-002: what is owed to one customer (SaleHolds.refundsOwed)",
                "SELECT coalesce(sum(amount), 0) FROM customer_refund_movement WHERE tenant_id = :tenant AND customer_id = :customer",
                report,
                "customer" to customer,
            )
        val statement =
            plan(
                t,
                "UC-SAL-025: the statement's transfers of one customer over a month",
                "SELECT m.event_date, m.created_at, s.number, greatest(m.amount, 0), greatest(-m.amount, 0), m.id " +
                    "FROM customer_refund_movement m JOIN sale s ON s.tenant_id = m.tenant_id AND s.id = m.sale_id " +
                    "WHERE m.tenant_id = :tenant AND m.customer_id = :customer AND m.kind IN $MOVED " +
                    "AND m.event_date BETWEEN :from AND :to ORDER BY m.event_date, m.created_at, m.id",
                report,
                "customer" to customer,
                "from" to LocalDate.of(2026, 3, 1),
                "to" to LocalDate.of(2026, 3, 31),
            )
        val aging =
            plan(
                t,
                "UC-SAL-006: the aging's movements at a date, every customer (no index: it reads the tenant's movements)",
                "SELECT m.sale_id, sum(-m.amount) FROM customer_refund_movement m WHERE m.tenant_id = :tenant " +
                    "AND m.event_date <= :asOf AND m.kind IN $MOVED GROUP BY m.sale_id",
                report,
                "asOf" to LocalDate.of(2026, 11, 26),
            )

        fun list(
            title: String,
            condition: String,
            vararg parameters: Pair<String, Any?>,
        ) = plan(
            t,
            title,
            "SELECT id, number, total FROM sale WHERE tenant_id = :tenant AND $condition " +
                "ORDER BY sale_date DESC, number DESC, id DESC LIMIT 51",
            report,
            *parameters,
        )
        val creditable = list("UC-SAL-001 A3, creditable=true, nearly every sale fully credited: the whole company", CREDITABLE)
        val creditableOne =
            list(
                "UC-SAL-001 A3 as the note's form asks it: one customer",
                "customer_id = :customer AND $CREDITABLE",
                "customer" to customer,
            )
        val open = list("UC-SAL-001 A2, open=true with every credit sale paid: the whole company", OPEN)
        val openOne = list("UC-SAL-001 A2, open=true: one customer", "customer_id = :customer AND $OPEN", "customer" to customer)

        val refundPlans = refunds(c, customer, report)

        File("build").mkdirs()
        File("build/sale-refund-plans.txt").writeText(report.toString())
        listOf(figures, history, account).forEach {
            assertTrue(it.contains("customer_refund_movement_sale_idx") && ms(it) < LOOKUP_MS, it)
        }
        assertTrue(ofNote.contains("customer_refund_movement_note_uq") && ms(ofNote) < LOOKUP_MS, ofNote)
        assertTrue(owed.contains("customer_refund_movement_customer_idx") && ms(owed) < AGGREGATE_MS, owed)
        assertTrue(statement.contains("customer_refund_movement_customer_idx") && ms(statement) < AGGREGATE_MS, statement)
        assertTrue(ms(aging) < AGGREGATE_MS * 4, aging)
        listOf(creditable, open).forEach { assertTrue(ms(it) < FULL_SCAN_MS, it) }
        listOf(creditableOne, openOne).forEach { assertTrue(ms(it) < AGGREGATE_MS * 4, it) }
        refundPlans()
    }

    /** Loads the refunds, plans their queries into [report] and answers the assertions on those plans. */
    private fun refunds(
        c: SalesCompany,
        customer: UUID,
        report: StringBuilder,
    ): () -> Unit {
        val t = c.tenant
        loadRefunds(c)
        val sale = md5(t, "s103")
        val page = SqlArrayValue("uuid", *(1..50).map { md5(t, "s${it * 100 + 3}") }.toTypedArray())

        fun list(
            title: String,
            condition: String,
            order: String,
            vararg parameters: Pair<String, Any?>,
        ) = plan(
            t,
            title,
            "SELECT * FROM customer_refund WHERE tenant_id = :tenant$condition ORDER BY $order LIMIT 51",
            report,
            *parameters,
        )
        val byDate = "refund_date DESC, number DESC, id DESC"
        val all = list("UC-SAL-060: the default page", "", byDate)
        val month =
            list(
                "UC-SAL-060: a month",
                " AND refund_date >= :from AND refund_date <= :to",
                byDate,
                "from" to LocalDate.of(2026, 3, 1),
                "to" to LocalDate.of(2026, 3, 31),
            )
        val pending = list("UC-SAL-060: the pending ones", " AND status = 'PENDIENTE'", byDate)
        val posted =
            list(
                "UC-SAL-060: by other statuses",
                " AND status = ANY(:statuses)",
                byDate,
                "statuses" to SqlArrayValue("text", "RETIRADO"),
            )
        val byCustomer = list("UC-SAL-060: one customer", " AND customer_id = :customer", byDate, "customer" to customer)
        val bySale = list("UC-SAL-060: one sale", " AND sale_id = :sale", byDate, "sale" to sale)
        val byNumber = list("UC-SAL-060: sorted by number", "", "number DESC, id DESC")
        val byAmount = list("UC-SAL-060: sorted by amount (no index: a sort of the company's)", "", "amount DESC, id DESC")
        val search =
            list(
                "UC-SAL-060: a search by number or reference (no index: a scan of the company's)",
                " AND (number ILIKE :q OR reference ILIKE :q)",
                byDate,
                "q" to "%00777%",
            )
        val live =
            plan(
                t,
                "UC-SAL-062: the live refunds of a page's sales (CustomerRefundReads.live)",
                "SELECT sale_id, coalesce(sum(amount) FILTER (WHERE status = 'PENDIENTE'), 0), " +
                    "coalesce(sum(amount) FILTER (WHERE status = 'CONTABILIZADO'), 0) FROM customer_refund " +
                    "WHERE tenant_id = :tenant AND sale_id = ANY(:ids) AND status IN ('PENDIENTE', 'CONTABILIZADO') " +
                    "GROUP BY sale_id ORDER BY sale_id",
                report,
                "ids" to page,
            )
        val holds =
            plan(
                t,
                "BR-SAL-052: the holds of a sale (CustomerRefundHolds.requireNone and customer_refund_hold)",
                "SELECT number FROM customer_refund WHERE tenant_id = :tenant AND sale_id = ANY(:ids) " +
                    "AND status IN ('PENDIENTE', 'CONTABILIZADO') ORDER BY number, id",
                report,
                "ids" to SqlArrayValue("uuid", sale),
            )
        val ceiling =
            plan(
                t,
                "BR-SAL-053: the ceiling of a sale (customer_refund_ceiling's query)",
                CEILING,
                report,
                "sale" to sale,
            )
        val claim =
            plan(
                t,
                "customer_refund_agrees: a refund's live bank reference",
                "SELECT count(*) FROM bank_reference WHERE tenant_id = :tenant AND document_type = 'CUSTOMER_REFUND' " +
                    "AND document_id = :id AND released_at IS NULL",
                report,
                "id" to md5(t, "f103"),
            )

        fun payables(
            title: String,
            condition: String,
            vararg parameters: Pair<String, Any?>,
        ) = plan(
            t,
            title,
            "SELECT s.id FROM customer_refund_movement m JOIN sale s ON s.tenant_id = m.tenant_id AND s.id = m.sale_id " +
                "WHERE m.tenant_id = :tenant$condition GROUP BY s.id HAVING sum(m.amount) > 0 " +
                "ORDER BY s.sale_date ASC, s.number ASC, s.id ASC LIMIT 51",
            report,
            *parameters,
        )
        val owedPage = payables("UC-SAL-062: what is owed, the whole company (it reads every movement)", "")
        val owedByCustomer = payables("UC-SAL-062: what is owed to one customer", " AND s.customer_id = :customer", "customer" to customer)
        val owedBySale = payables("UC-SAL-062: what is owed on one sale", " AND s.id = :sale", "sale" to sale)

        return {
            listOf(bySale, holds).forEach {
                assertTrue(it.contains("customer_refund_sale_idx") && ms(it) < LOOKUP_MS, it)
            }
            assertTrue(live.contains("customer_refund_sale_idx") && ms(live) < LOOKUP_MS, live)
            assertTrue(claim.contains("bank_reference_document_idx") && ms(claim) < LOOKUP_MS, claim)
            assertTrue(ms(ceiling) < LOOKUP_MS, ceiling)
            assertTrue(ms(owedBySale) < LOOKUP_MS, owedBySale)
            listOf(all, month).forEach { assertTrue(it.contains("customer_refund_date_idx") && ms(it) < AGGREGATE_MS, it) }
            assertTrue(pending.contains("customer_refund_pending_idx") && ms(pending) < AGGREGATE_MS, pending)
            listOf(posted, byCustomer, byNumber).forEach { assertTrue(ms(it) < AGGREGATE_MS * 2, it) }
            listOf(byAmount, search, owedByCustomer).forEach { assertTrue(ms(it) < AGGREGATE_MS * 4, it) }
            assertTrue(ms(owedPage) < FULL_SCAN_MS, owedPage)
        }
    }

    /** One refund for every sale, its round, its entry and movement when posted, its claim while live. */
    private fun loadRefunds(c: SalesCompany) {
        val t = c.tenant
        val payable = c.account(Codes.REFUNDS_PAYABLE)
        val bankLedger = c.account(Codes.BANK)
        val user = UUID.randomUUID()
        val tables = listOf("journal_entry", "approval_round", "customer_refund", "customer_refund_movement", "bank_reference")
        // Every 50th waits for approval, every 25th after it was withdrawn; the rest are posted, a hundredth of them for half.
        val status =
            "CASE WHEN n % $PENDING_EVERY = 0 THEN 'PENDIENTE' WHEN n % $WITHDRAWN_EVERY = 1 THEN 'RETIRADO' ELSE 'CONTABILIZADO' END"
        val posted = "n % $PENDING_EVERY <> 0 AND n % $WITHDRAWN_EVERY <> 1"
        val amount = "CASE WHEN n % 100 = 3 THEN 50000 WHEN n % 20 = 0 THEN 99000 ELSE 100000 END"
        TestTenants.asOwner(t) { connection ->
            connection.createStatement().use { s ->
                tables.forEach { s.execute("ALTER TABLE $it DISABLE TRIGGER USER") }
                s.execute(
                    """
                    INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency,
                      total, line_count, created_at, created_by, updated_at, updated_by, posting_seq, document_type, document_id,
                      document_purpose, document_date)
                    SELECT md5('rfeg' || n)::uuid, '$t', 'EG-2026-' || lpad(n::text, 6, '0'), 'EG', 'SALES',
                           make_date(2026, 1, 1) + (n % 320), p.id, 'Carga', 'POSTED', 'GTQ', $amount, 2, now(), '$user', now(), '$user',
                           nextval('journal_entry_posting_seq'), 'CUSTOMER_REFUND', md5('rff' || n)::uuid, 'MAIN',
                           make_date(2026, 1, 1) + (n % 320)
                    FROM generate_series(1, $SALES) AS n
                    JOIN accounting_period p ON p.tenant_id = '$t' AND p.year = 2026
                     AND p.month = extract(month FROM make_date(2026, 1, 1) + (n % 320))::int
                    WHERE $posted
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, status, step_count)
                    SELECT md5('rfb' || n)::uuid, '$t', 'CUSTOMER_REFUND', md5('rff' || n)::uuid, 1, now(), 'OPEN', 1
                    FROM generate_series(1, $SALES) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO customer_refund (id, tenant_id, number, customer_id, sale_id, amount, refund_date, method, bank_account_id,
                      bank_ledger_account_id, reference, payable_account_id, payee_name, status, current_round_id, approved_by, approved_at,
                      entry_id, created_by, updated_by)
                    SELECT md5('rff' || n)::uuid, '$t', 'RCL-2026-' || lpad(n::text, 6, '0'), x.customer_id, x.id, $amount,
                           make_date(2026, 1, 1) + (n % 320), 'TRANSFERENCIA', '${c.bank}', '$bankLedger', 'TRF-' || n, '$payable',
                           'Cliente', $status, md5('rfb' || n)::uuid, CASE WHEN $posted THEN '$user'::uuid END,
                           CASE WHEN $posted THEN now() END, CASE WHEN $posted THEN md5('rfeg' || n)::uuid END, '$user', '$user'
                    FROM generate_series(1, $SALES) AS n
                    JOIN sale x ON x.tenant_id = '$t' AND x.id = md5('rfs' || n)::uuid
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO customer_refund_movement (id, tenant_id, sale_id, customer_id, kind, amount, account_id, document_type,
                      document_id, entry_id, event_date, created_by)
                    SELECT md5('rffm' || n)::uuid, '$t', f.sale_id, f.customer_id, 'REEMBOLSO', -f.amount, '$payable', 'CUSTOMER_REFUND',
                           f.id, f.entry_id, f.refund_date, '$user'
                    FROM generate_series(1, $SALES) AS n
                    JOIN customer_refund f ON f.tenant_id = '$t' AND f.id = md5('rff' || n)::uuid AND f.entry_id IS NOT NULL
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, document_id)
                    SELECT md5('rffb' || n)::uuid, '$t', '${c.bank}', 'TRANSFERENCIA', 'TRF-' || n, 'CUSTOMER_REFUND', md5('rff' || n)::uuid
                    FROM generate_series(1, $SALES) AS n WHERE n % $PENDING_EVERY = 0 OR ($posted)
                    """.trimIndent(),
                )
                tables.forEach { s.execute("ALTER TABLE $it ENABLE TRIGGER USER") }
            }
        }
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.createStatement().use { s -> tables.forEach { s.execute("VACUUM ANALYZE $it") } }
        }
    }

    /** The bulk load, as the owner with the user triggers off: see the class. */
    private fun load(
        c: SalesCompany,
        customers: List<UUID>,
    ) {
        val t = c.tenant
        val customerArray = customers.joinToString(",", "ARRAY[", "]::uuid[]") { "'$it'" }
        val receivables = c.account(Codes.RECEIVABLES)
        val payable = c.account(Codes.REFUNDS_PAYABLE)
        val bankLedger = c.account(Codes.BANK)
        val user = UUID.randomUUID()
        val tables = listOf("journal_entry", "sale", "receipt", "receipt_application", "approval_round", "sale_note")
        TestTenants.asOwner(t) { connection ->
            connection.createStatement().use { s ->
                (tables + "customer_refund_movement").forEach { s.execute("ALTER TABLE $it DISABLE TRIGGER USER") }
                // Entry n of a sale (VE), its receipt (IN), its note (VE) and, for one sale in twenty, its transfer (AJ).
                listOf(
                    listOf("ve", "VE", "SALE", "v", "1"),
                    listOf("in", "IN", "RECEIPT", "r", "1"),
                    listOf("nv", "VE", "SALE_NOTE", "n", "1"),
                    listOf("aj", "AJ", "CUSTOMER_REFUND_TRANSFER", "m", "20"),
                ).forEach { (prefix, type, document, of, step) ->
                    s.execute(
                        """
                        INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency,
                          total, line_count, created_at, created_by, updated_at, updated_by, posting_seq, document_type, document_id,
                          document_purpose, document_date)
                        SELECT md5('rf$prefix' || n)::uuid, '$t', '$type-2026-' || lpad((n + ${offset(prefix)})::text, 6, '0'), '$type',
                               'SALES', make_date(2026, 1, 1) + (n % 320), p.id, 'Carga', 'POSTED', 'GTQ', 100000, 2, now(), '$user', now(),
                               '$user', nextval('journal_entry_posting_seq'), '$document', md5('rf$of' || n)::uuid, 'MAIN',
                               make_date(2026, 1, 1) + (n % 320)
                        FROM generate_series($step, $SALES, $step) AS n
                        JOIN accounting_period p ON p.tenant_id = '$t' AND p.year = 2026
                         AND p.month = extract(month FROM make_date(2026, 1, 1) + (n % 320))::int
                        """.trimIndent(),
                    )
                }
                s.execute(
                    """
                    INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, due_date,
                      stock_date, branch_id, condition, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, total, base_total,
                      vat_total, goods_base, services_base, line_count, status, fel_status, fel_uuid, fel_series, fel_number,
                      fel_certified_at, book_date, entry_id, created_by, updated_by)
                    SELECT md5('rfs' || n)::uuid, '$t', 'VTA-2026-' || lpad(n::text, 6, '0'), ($customerArray)[1 + n % $CUSTOMERS],
                           '1234567', 'NIT', 'Cliente', make_date(2026, 1, 1) + (n % 320), make_date(2026, 1, 1) + (n % 320) + 30,
                           make_date(2026, 1, 1) + (n % 320), '${c.b1}', 'CREDITO', '$receivables', false, 1200, 100000, 0, 100000, 89286,
                           10714, 0, 89286, 1, 'EMITIDA', 'CERTIFICADO', md5('rffel' || n)::uuid, 'SIM', 'N' || n, now(),
                           make_date(2026, 1, 1) + (n % 320), md5('rfve' || n)::uuid, '$user', '$user'
                    FROM generate_series(1, $SALES) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO receipt (id, tenant_id, number, customer_id, receipt_date, form, bank_account_id, debit_account_id,
                      reference, amount, application_count, entry_id, status, created_by, updated_by)
                    SELECT md5('rfr' || n)::uuid, '$t', 'REC-2026-' || lpad(n::text, 6, '0'), ($customerArray)[1 + n % $CUSTOMERS],
                           make_date(2026, 1, 1) + (n % 320), 'CHEQUE', '${c.bank}', '$bankLedger', 'CHQ-' || n, 100000, 1,
                           md5('rfin' || n)::uuid, 'CONTABILIZADO', '$user', '$user'
                    FROM generate_series(1, $SALES) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO receipt_application (tenant_id, receipt_id, line_no, sale_id, amount)
                    SELECT '$t', md5('rfr' || n)::uuid, 1, md5('rfs' || n)::uuid, 100000 FROM generate_series(1, $SALES) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, status, step_count)
                    SELECT md5('rfa' || n)::uuid, '$t', 'SALE_NOTE', md5('rfn' || n)::uuid, 1, now(), 'OPEN', 1
                    FROM generate_series(1, $SALES) AS n WHERE n % $UNCREDITED <> 0
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO sale_note (id, tenant_id, number, type, sale_id, customer_id, receiver_nit, receiver_id_kind, receiver_name,
                      reason_kind, reason, note_date, branch_id, base, vat, total, refund_form, line_count, status, current_round_id,
                      created_by, authorised_by, authorised_at, returns_account_id, vat_account_id, receivable_account_id, entry_id,
                      fel_status, refund_payable_amount, refund_payable_account_id)
                    SELECT md5('rfn' || n)::uuid, '$t', 'NCV-2026-' || lpad(n::text, 6, '0'), 'NCV', md5('rfs' || n)::uuid,
                           ($customerArray)[1 + n % $CUSTOMERS], '1234567', 'NIT', 'Cliente', 'DESCUENTO', 'Volumen',
                           make_date(2026, 1, 1) + (n % 320), '${c.b1}', 89286, 10714, 100000, 'SALDO', 1, 'AUTORIZADA',
                           md5('rfa' || n)::uuid, '$user', '$user', now(), '$receivables', '$receivables', '$receivables',
                           md5('rfnv' || n)::uuid, 'PENDIENTE', 100000, '$payable'
                    FROM generate_series(1, $SALES) AS n WHERE n % $UNCREDITED <> 0
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO customer_refund_movement (id, tenant_id, sale_id, customer_id, kind, amount, account_id, document_type,
                      document_id, entry_id, event_date, created_by)
                    SELECT md5('rfmn' || n)::uuid, '$t', md5('rfs' || n)::uuid, ($customerArray)[1 + n % $CUSTOMERS], 'NOTA', 100000,
                           '$payable', 'SALE_NOTE', md5('rfn' || n)::uuid, md5('rfnv' || n)::uuid, make_date(2026, 1, 1) + (n % 320),
                           '$user'
                    FROM generate_series(1, $SALES) AS n WHERE n % $UNCREDITED <> 0
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO customer_refund_movement (id, tenant_id, sale_id, customer_id, kind, amount, account_id, document_type,
                      document_id, entry_id, event_date, created_by)
                    SELECT md5('rfm' || n)::uuid, '$t', md5('rfs' || n)::uuid, ($customerArray)[1 + n % $CUSTOMERS], 'TRASLADO', -1000,
                           '$payable', 'RECEIPT', md5('rfr' || n)::uuid, md5('rfaj' || n)::uuid, make_date(2026, 1, 1) + (n % 320),
                           '$user'
                    FROM generate_series(20, $SALES, 20) AS n
                    """.trimIndent(),
                )
                (tables + "customer_refund_movement").forEach { s.execute("ALTER TABLE $it ENABLE TRIGGER USER") }
            }
        }
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.createStatement().use { s ->
                (tables + "customer_refund_movement" + "customer_note" + "customer_note_application").forEach {
                    s.execute("VACUUM ANALYZE $it")
                }
            }
        }
    }

    /** The entries' numbers are one series per type: the note's `VE` come after the sales'. */
    private fun offset(prefix: String): Int = if (prefix == "nv") SALES else 0

    private fun md5(
        tenant: UUID,
        seed: String,
    ): UUID =
        tenantTransaction.execute(tenant) {
            jdbc
                .sql("SELECT md5(:seed)::uuid")
                .param("seed", "rf$seed")
                .query(UUID::class.java)
                .single()
        }

    private companion object {
        const val CUSTOMERS = 40
        const val SALES = 20_000
        const val UNCREDITED = 1_000
        const val PENDING_EVERY = 50
        const val WITHDRAWN_EVERY = 25

        /** `customer_refund_ceiling`'s query (migration `sal_customer_refund`). */
        const val CEILING =
            "SELECT greatest(coalesce((SELECT sum(x.amount - CASE WHEN r.form = 'CHEQUE' AND r.funds_released_on IS NULL " +
                "THEN x.amount - x.vat_withheld ELSE 0 END) FROM receipt_application x " +
                "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id WHERE x.tenant_id = :tenant AND x.sale_id = :sale " +
                "AND r.status = 'CONTABILIZADO'), 0) " +
                "+ coalesce((SELECT sum(a.amount) FROM customer_note_application a " +
                "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id WHERE a.tenant_id = :tenant " +
                "AND a.sale_id = :sale AND n.status = 'CONTABILIZADA'), 0) " +
                "+ coalesce((SELECT sum(t.total) FROM sale_note t WHERE t.tenant_id = :tenant AND t.sale_id = :sale AND t.type = 'NCV' " +
                "AND t.refund_form = 'SALDO' AND t.status = 'AUTORIZADA'), 0) " +
                "- (SELECT CASE WHEN s.status = 'ANULADA' THEN 0 ELSE s.total END FROM sale s " +
                "WHERE s.tenant_id = :tenant AND s.id = :sale), 0)"
        const val LOOKUP_MS = 5.0

        /** Rule 3 of db/CLAUDE.md, "Counters": 20% of the 60 ms budget per aggregate. */
        const val AGGREGATE_MS = 12.0

        /** The list's worst case, a scan of every sale of the company: recorded, and kept under a quarter of a second. */
        const val FULL_SCAN_MS = 250.0

        const val MOVED = "('NOTA', 'NOTA_ANULADA', 'TRASLADO')"

        /** `SaleCollections.OPEN`, as the list's query holds it. */
        const val OPEN =
            "(condition = 'CREDITO' AND (status = 'EMITIDA' OR fel_status = 'ANULADO') " +
                "AND CASE WHEN status = 'EMITIDA' THEN total ELSE 0 END > coalesce((SELECT sum(x.amount) FROM receipt_application x " +
                "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id WHERE x.tenant_id = sale.tenant_id " +
                "AND x.sale_id = sale.id AND r.status = 'CONTABILIZADO'), 0) " +
                "+ coalesce((SELECT sum(a.amount) FROM customer_note_application a " +
                "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id WHERE a.tenant_id = sale.tenant_id " +
                "AND a.sale_id = sale.id AND n.status = 'CONTABILIZADA'), 0) " +
                "+ coalesce((SELECT sum(t.total) FROM sale_note t WHERE t.tenant_id = sale.tenant_id AND t.sale_id = sale.id " +
                "AND t.status = 'AUTORIZADA' AND t.type = 'NCV' AND t.refund_form = 'SALDO'), 0) " +
                "- coalesce((SELECT sum(m.amount) FROM customer_refund_movement m WHERE m.tenant_id = sale.tenant_id " +
                "AND m.sale_id = sale.id AND m.kind IN ('NOTA', 'NOTA_ANULADA', 'TRASLADO')), 0))"

        /** `SaleCollections.CREDITABLE`, as the list's query holds it. */
        const val CREDITABLE =
            "(condition = 'CREDITO' AND status = 'EMITIDA' AND fel_status = 'CERTIFICADO' " +
                "AND total > coalesce((SELECT sum(t.total) FROM sale_note t WHERE t.tenant_id = sale.tenant_id AND t.sale_id = sale.id " +
                "AND t.status IN ('AUTORIZADA', 'PENDIENTE') AND t.type = 'NCV' AND t.refund_form = 'SALDO'), 0) " +
                "+ coalesce((SELECT sum(x.vat_withheld) FROM receipt_application x " +
                "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id WHERE x.tenant_id = sale.tenant_id " +
                "AND x.sale_id = sale.id AND r.status = 'CONTABILIZADO'), 0) " +
                "+ coalesce((SELECT sum(a.amount) FROM customer_note_application a " +
                "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id WHERE a.tenant_id = sale.tenant_id " +
                "AND a.sale_id = sale.id AND n.status = 'CONTABILIZADA'), 0))"
    }
}
