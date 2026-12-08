package com.bbacore.reporting.rep

import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestTenants
import java.time.LocalDate
import java.util.UUID

/**
 * The dashboards' volume (UseCase-REP.md, "Volume plan, measured at build", slice 11a-2), loaded on top of [RepVolume]'s busy tenant
 * (720 000 journal lines, 15 000 supplier invoices) in bulk as the owner role with the loaded tables' user triggers off (they are
 * tested elsewhere), then analysed:
 * - stock: [PRODUCTS] products at [STOCK_BRANCHES] branches ([PRODUCTS] x [STOCK_BRANCHES] pairs), [MOVEMENTS] movements spread over
 *   2026, every [LOW_EVERY]th product low at its first branch;
 * - sales: [SALES] cash sales over the [SALE_DAYS] days before [today] (50 000 a month), [REJECTED] of them rejected by the certifier
 *   within the last 30 days and as many 45 days ago, [FEL_PENDING] pending certification, [VOID_PENDING] with their cancellation
 *   pending; and [OLDER_SALES] certified ones over the [OLDER_DAYS] days before those (the year's history, 2026-01-01 being the
 *   first date a sale takes); each on its own entry of [RepVolume]'s load; since T-PRICE stage 3 each sale has its one line (a good
 *   of the [PRODUCTS], cycled; every [NO_COST_EVERY]th at no cost), for the margins per family and the ABC (UC-REP-020, UC-REP-021);
 * - approvals: [ROUNDS] open rounds, a fifth of each subject, a two-step subject's every other round validated;
 * - cash: [SESSIONS] closed sessions and [IN_REVIEW] in review;
 * - received DTEs: [DTE_BATCHES] batches imported in the last 20 days, [DTE_ROWS] rows `PENDIENTE` each (5 000 candidates), their
 *   issuers among [DTE_SUPPLIERS] active suppliers.
 */
internal object DashVolume {
    const val PRODUCTS = 1_000
    const val STOCK_BRANCHES = 3
    const val MOVEMENTS = 500_000
    const val LOW_EVERY = 10
    const val SALES = 100_000
    const val SALE_DAYS = 60

    /** Earlier sales, spread over the 260 days before the last [SALE_DAYS]: the history the 30 days' range is cut from. */
    const val OLDER_SALES = 200_000
    const val OLDER_DAYS = 260
    const val REJECTED = 20
    const val FEL_PENDING = 30
    const val VOID_PENDING = 5
    const val ROUNDS = 200
    const val SESSIONS = 20_000
    const val IN_REVIEW = 10
    const val DTE_BATCHES = 20
    const val DTE_ROWS = 250
    const val DTE_SUPPLIERS = 50
    const val NO_COST_EVERY = 50

    fun load(
        tenant: UUID,
        today: LocalDate,
    ) {
        val t = tenant
        val user = UUID.randomUUID()
        val branches =
            TestTenants.query(t, "SELECT id FROM branch ORDER BY code LIMIT $STOCK_BRANCHES").map { it["id"] as UUID }
        val cash = TestTenants.query(t, "SELECT id FROM account WHERE code = '111010101'").single()["id"] as UUID
        val branchArray = "ARRAY[${branches.joinToString(",") { "'$it'::uuid" }}]"
        val tables =
            listOf(
                "product",
                "stock_movement",
                "stock_balance",
                "approval_round",
                "approval_step",
                "customer",
                "sale",
                "sale_line",
                "cash_session",
                "supplier",
                "dte_import_batch",
                "dte_import_row",
            )
        // Sale n takes entry n of RepVolume's load (360 000 entries; the sale's foreign key only needs one entry per sale).
        val firstEntry = 0
        TestTenants.asOwner(t) { connection ->
            connection.createStatement().use { s ->
                tables.forEach { s.execute("ALTER TABLE $it DISABLE TRIGGER USER") }
                s.execute(
                    """
                    INSERT INTO product (id, tenant_id, code, name, kind, minimum, created_by, updated_by)
                    SELECT md5('$t' || 'p' || p)::uuid, '$t', 'P-' || lpad(p::text, 5, '0'), 'Producto ' || p, 'PRODUCTO',
                           CASE WHEN p % $LOW_EVERY = 0 THEN 1000000000 ELSE 1000 END, '$user', '$user'
                    FROM generate_series(1, $PRODUCTS) AS p
                    """.trimIndent(),
                )
                // Movement k of pair (p, b): an opening of one unit at 10.00, dated through 2026; its balance is k units.
                val perPair = MOVEMENTS / (PRODUCTS * STOCK_BRANCHES)
                s.execute(
                    """
                    INSERT INTO stock_movement (tenant_id, product_id, branch_id, sequence, movement_date, kind, quantity_in, value_in,
                      balance_quantity, balance_value, created_by)
                    SELECT '$t', md5('$t' || 'p' || p)::uuid, ($branchArray)[b], k, DATE '2026-01-01' + (k * 300 / $perPair), 'APERTURA',
                           1000, 1000, k * 1000, k * 1000, '$user'
                    FROM generate_series(1, $PRODUCTS) AS p, generate_series(1, $STOCK_BRANCHES) AS b, generate_series(1, $perPair) AS k
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO stock_balance (tenant_id, product_id, branch_id, quantity, value, last_sequence, last_date)
                    SELECT '$t', md5('$t' || 'p' || p)::uuid, ($branchArray)[b], $perPair * 1000, $perPair * 1000, $perPair,
                           DATE '2026-01-01' + 300
                    FROM generate_series(1, $PRODUCTS) AS p, generate_series(1, $STOCK_BRANCHES) AS b
                    """.trimIndent(),
                )
                // One customer, active through its own round.
                s.execute(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, status, closed_at, " +
                        "step_count) " +
                        "VALUES (md5('$t' || 'cr')::uuid, '$t', 'CUSTOMER', md5('$t' || 'cu')::uuid, 1, now(), 'APPROVED', now(), 2)",
                )
                s.execute(
                    "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, customer_type, " +
                        "fiscal_verified, segment, " +
                        "created_by, updated_by) VALUES (md5('$t' || 'cu')::uuid, '$t', 'CLI-2026-000001', 'ACTIVO', " +
                        "md5('$t' || 'cr')::uuid, 'Cliente de volumen, S.A.', '5600001', 'EMPRESA', true, 'INSTITUCIONAL', '$user', " +
                        "'$user')",
                )
                // Sale n: a cash sale dated n % SALE_DAYS days before today, certified but for the rejected, pending and voiding ones.
                s.execute(
                    """
                    INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, due_date, stock_date, branch_id,
                      condition, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, total, base_total, vat_total, goods_base,
                      services_base, line_count, status, fel_status, fel_uuid, fel_series, fel_number, fel_certified_at, book_date, fel_reject_code,
                      void_reason, void_requested_at, void_requested_by, voided_at, entry_id, received_in, created_by, updated_by)
                    SELECT md5('$t' || 's' || n)::uuid, '$t', 'VTA-' || extract(year FROM d)::int || '-' || lpad(n::text, 6, '0'),
                           md5('$t' || 'cu')::uuid, '5600001', 'NIT', 'Cliente', d, d, d, ($branchArray)[1], 'CONTADO', '$cash', false, 1200, 11200,
                           0, 11200, 10000, 1200, 0, 10000, 1,
                           CASE WHEN f = 'RECHAZADO' THEN 'ANULADA' ELSE 'EMITIDA' END, f,
                           CASE WHEN f IN ('CERTIFICADO', 'ANULACION_PENDIENTE') THEN md5('$t' || 'f' || n)::uuid END,
                           CASE WHEN f IN ('CERTIFICADO', 'ANULACION_PENDIENTE') THEN 'SIM' END,
                           CASE WHEN f IN ('CERTIFICADO', 'ANULACION_PENDIENTE') THEN 'N' || n END,
                           CASE WHEN f IN ('CERTIFICADO', 'ANULACION_PENDIENTE') THEN now() END,
                           CASE WHEN f IN ('CERTIFICADO', 'ANULACION_PENDIENTE') THEN d END,
                           CASE WHEN f = 'RECHAZADO' THEN 'E1' END,
                           CASE WHEN f = 'ANULACION_PENDIENTE' THEN 'Error' END, CASE WHEN f = 'ANULACION_PENDIENTE' THEN now() END,
                           CASE WHEN f = 'ANULACION_PENDIENTE' THEN '$user'::uuid END, CASE WHEN f = 'RECHAZADO' THEN now() END,
                           md5('$t' || ($firstEntry + n))::uuid, 'CASH', '$user', '$user'
                    FROM generate_series(1, $SALES + $OLDER_SALES) AS n
                    CROSS JOIN LATERAL (SELECT CASE WHEN n <= $SALES THEN DATE '$today' - (n % $SALE_DAYS)
                        ELSE DATE '$today' - $SALE_DAYS - (n % $OLDER_DAYS) END AS d) AS day
                    CROSS JOIN LATERAL (SELECT CASE
                        WHEN n % $SALE_DAYS IN (1, 45) AND n <= $SALE_DAYS * $REJECTED THEN 'RECHAZADO'
                        WHEN n % 991 = 0 AND n <= 991 * $FEL_PENDING THEN 'PENDIENTE'
                        WHEN n % 983 = 0 AND n <= 983 * $VOID_PENDING THEN 'ANULACION_PENDIENTE'
                        ELSE 'CERTIFICADO' END AS f) AS fel
                    """.trimIndent(),
                )
                // T-PRICE stage 3: sale n's one line, product n cycled over the products, at its header's amounts.
                s.execute(
                    """
                    INSERT INTO sale_line (tenant_id, sale_id, line_no, product_id, product_kind, quantity, list_price, unit_price, discount,
                      base, vat, cost)
                    SELECT '$t', md5('$t' || 's' || n)::uuid, 1, md5('$t' || 'p' || (n % $PRODUCTS + 1))::uuid, 'PRODUCTO', 1000, 11200,
                           11200, 0, 10000, 1200, CASE WHEN n % $NO_COST_EVERY = 0 THEN 0 ELSE 7000 END
                    FROM generate_series(1, $SALES + $OLDER_SALES) AS n
                    """.trimIndent(),
                )
                // ROUNDS open rounds, a fifth of each subject; a two-step subject's every other round validated.
                s.execute(
                    """
                    INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, status, step_count)
                    SELECT md5('$t' || 'r' || n)::uuid, '$t', (ARRAY['SUPPLIER', 'CUSTOMER', 'PURCHASE_ORDER', 'PAYMENT', 'STOCK_TRANSFER'])[1 + n % 5],
                           md5('$t' || 'o' || n)::uuid, 1, now() - (n || ' hours')::interval, 'OPEN',
                           CASE WHEN n % 5 IN (0, 1) THEN 2 ELSE 1 END
                    FROM generate_series(1, $ROUNDS) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at)
                    SELECT '$t', md5('$t' || 'r' || n)::uuid, 'SUBMIT', md5('$t' || 'a' || (n % 7))::uuid, now() - (n || ' hours')::interval
                    FROM generate_series(1, $ROUNDS) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at)
                    SELECT '$t', md5('$t' || 'r' || n)::uuid, 'VALIDATE', md5('$t' || 'v' || (n % 5))::uuid, now() - (n || ' hours')::interval
                      + interval '1 minute'
                    FROM generate_series(1, $ROUNDS) AS n WHERE n % 5 IN (0, 1) AND n % 2 = 0
                    """.trimIndent(),
                )
                // Sessions: closed with no difference, the last IN_REVIEW in review.
                s.execute(
                    """
                    INSERT INTO cash_session (id, tenant_id, number, branch_id, cashier_id, opening_date, opened_at, opening_float, status,
                      cash_sales, cash_receipts, card_sales, deposits, expected_cash, counted_cash, difference, close_notes, closed_at, closed_by,
                      close_date, created_by, updated_by)
                    SELECT md5('$t' || 'cs' || n)::uuid, '$t', 'CAJ-2026-' || lpad(n::text, 6, '0'), ($branchArray)[1 + n % $STOCK_BRANCHES],
                           md5('$t' || 'ca' || (n % 40))::uuid, DATE '2026-01-01' + (n % 300), now(), 0,
                           CASE WHEN n > $SESSIONS - $IN_REVIEW THEN 'EN_REVISION' ELSE 'CERRADA' END,
                           10000, 0, 0, 0, 10000, CASE WHEN n > $SESSIONS - $IN_REVIEW THEN 0 ELSE 10000 END,
                           CASE WHEN n > $SESSIONS - $IN_REVIEW THEN -10000 ELSE 0 END,
                           CASE WHEN n > $SESSIONS - $IN_REVIEW THEN 'Faltante' END, now(), md5('$t' || 'ca' || (n % 40))::uuid,
                           DATE '2026-01-01' + (n % 300), md5('$t' || 'ca' || (n % 40))::uuid, md5('$t' || 'ca' || (n % 40))::uuid
                    FROM generate_series(1, $SESSIONS) AS n
                    """.trimIndent(),
                )
                // The DTEs' issuers, each active through its own round, and the window's batches of pending rows.
                s.execute(
                    """
                    INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, status, closed_at, step_count)
                    SELECT md5('$t' || 'sr' || n)::uuid, '$t', 'SUPPLIER', md5('$t' || 'sp' || n)::uuid, 1, now(), 'APPROVED', now(), 2
                    FROM generate_series(1, $DTE_SUPPLIERS) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime,
                      isr_withholding_mode, isr_paid_directly, usual_purchase_type, currency, payment_method, bank_account_type,
                      credit_limit, credit_days, fiscal_verified, legal_docs_reviewed, due_diligence_done, conflict_of_interest_reviewed,
                      created_by, updated_by)
                    SELECT md5('$t' || 'sp' || n)::uuid, '$t', 'PRV-2025-' || lpad(n::text, 6, '0'), 'ACTIVO', md5('$t' || 'sr' || n)::uuid,
                           'Emisor ' || n || ', S.A.', (9000000 + n)::text, 'UTILIDADES', 'GENERAL_12', 'NO_APLICA', false, 'GASTO',
                           'GTQ', 'CHEQUE', 'MONETARIA', 0, 30, true, true, true, true, '$user', '$user'
                    FROM generate_series(1, $DTE_SUPPLIERS) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO dte_import_batch (id, tenant_id, source, file_name, row_count, skipped_count, omitted_count, annulled_count,
                      date_from, date_to, total, created_at, created_by, updated_at, updated_by)
                    SELECT md5('$t' || 'b' || b)::uuid, '$t', 'CSV', 'DTE-' || b || '.csv', $DTE_ROWS, 0, 0, 0, DATE '2026-01-01',
                           DATE '2026-10-31', $DTE_ROWS::bigint * 112000, now() - (b || ' days')::interval, '$user', now(), '$user'
                    FROM generate_series(1, $DTE_BATCHES) AS b
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO dte_import_row (id, tenant_id, batch_id, position, issuer_nit, issuer_name, dte_type, series, number,
                      dte_authorization, issue_date, sat_status, currency, total, vat, status, created_by, updated_by)
                    SELECT md5('$t' || 'dr' || n)::uuid, '$t', md5('$t' || 'b' || (1 + (n - 1) / $DTE_ROWS))::uuid, 1 + (n - 1) % $DTE_ROWS,
                           (9000001 + n % $DTE_SUPPLIERS)::text, 'Emisor', 'FACT', 'D' || (n % 7), 'N' || n,
                           CASE WHEN n % 2 = 0 THEN md5('$t' || 'au' || n)::uuid END, DATE '2026-01-01' + (n % 300), 'VIGENTE', 'GTQ',
                           112000, 12000, 'PENDIENTE', '$user', '$user'
                    FROM generate_series(1, $DTE_BATCHES * $DTE_ROWS) AS n
                    """.trimIndent(),
                )
                tables.forEach { s.execute("ALTER TABLE $it ENABLE TRIGGER USER") }
            }
            connection.commit()
        }
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.createStatement().use { statement -> tables.forEach { statement.execute("VACUUM ANALYZE $it") } }
        }
    }
}
