package com.bbacore.reporting.rep

import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import java.util.UUID

/**
 * The busy tenant of UseCase-REP.md, "Volume plan, measured at build", loaded in bulk as the owner role with the user triggers of
 * the loaded tables off (they are tested elsewhere), then analysed. Journal: [perYear] two-line entries a year over [years]; line 1
 * on a posting account of families 4 to 6 with its dimensions (every one on a branch, three in four on a cost centre and a business
 * line, one in ten on a project), line 2 on one of families 1 and 2 with none; the stored balances filled from the lines. Purchases:
 * [invoices] live supplier invoices of one supplier, two GASTO lines each, one in twenty without IVA credit, one in fifty voided,
 * every one dated in 2026 (the table's check refuses earlier dates), each on its own entry of the load.
 */
internal object RepVolume {
    class Loaded(
        val lines: Int,
        val invoices: Int,
    )

    fun load(
        tenant: UUID,
        years: List<Int>,
        perYear: Int,
        invoices: Int,
    ): Loaded {
        val entries = perYear * years.size
        val firstYear = years.first()
        val chart = LedgerSeed.chart(tenant)
        years.forEach { LedgerSeed.openYear(tenant, it) }
        val posting = chart.filterKeys { it.length == POSTING_CODE }
        val result =
            posting
                .filterKeys { it[0] in "456" }
                .toSortedMap()
                .values
                .toList()
        val balance =
            posting
                .filterKeys { it[0] in "12" }
                .toSortedMap()
                .values
                .toList()
        val regions = (1..REGIONS).map { TestDimensions.region(tenant, "%02d".format(it)) }
        val branches =
            (0 until BRANCHES).map {
                TestDimensions.branch(
                    tenant,
                    regions[it % REGIONS],
                    "%02d%02d".format(
                        it % REGIONS + 1,
                        it + 1,
                    ),
                )
            }
        val costCenters = (1..COST_CENTERS).map { TestDimensions.costCenter(tenant, "%02d".format(it)) }
        val businessLines = (1..BUSINESS_LINES).map { TestDimensions.businessLine(tenant, "%02d".format(it)) }
        val projects = (1..PROJECTS).map { TestDimensions.project(tenant, "%03d".format(it)) }
        val supplier = supplier(tenant)
        val expense = chart.getValue("612010109")

        fun array(ids: List<UUID>) = "array[${ids.joinToString(",") { "'$it'" }}]::uuid[]"
        TestTenants.asOwner(tenant) { connection ->
            connection.autoCommit = false
            connection.createStatement().use { statement ->
                listOf("journal_entry", "journal_entry_line", "supplier_invoice", "supplier_invoice_line").forEach {
                    statement.execute("ALTER TABLE $it DISABLE TRIGGER USER")
                }
                statement.execute(
                    """
                    INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency,
                      total, line_count, created_at, created_by, updated_at, updated_by, posting_seq)
                    SELECT md5('$tenant' || n)::uuid, '$tenant', 'DI-' || y || '-' || lpad(n::text, 6, '0'), 'DI', 'MANUAL',
                           make_date(y, 1, 1) + (n % 365), p.id, 'Concepto ' || n, 'POSTED', 'GTQ', 1000, 2,
                           now(), gen_random_uuid(), now(), gen_random_uuid(), nextval('journal_entry_posting_seq')
                    FROM generate_series(1, $entries) AS n
                    CROSS JOIN LATERAL (SELECT $firstYear + (n - 1) / $perYear AS y) AS year
                    JOIN accounting_period p ON p.tenant_id = '$tenant' AND p.year = y
                      AND p.month = extract(month FROM make_date(y, 1, 1) + (n % 365))::int
                    """.trimIndent(),
                )
                statement.execute(
                    """
                    WITH d AS (SELECT ${array(result)} AS result, ${array(balance)} AS balance, ${array(branches)} AS branches,
                                      ${array(costCenters)} AS cost_centers, ${array(businessLines)} AS business_lines,
                                      ${array(projects)} AS projects)
                    INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, entry_date, period_id,
                      entry_number, posting_seq, branch_id, cost_center_id, business_line_id, project_id)
                    SELECT e.tenant_id, e.id, l.n,
                           CASE WHEN l.n = 1 THEN d.result[1 + s.n % ${result.size}] ELSE d.balance[1 + s.n % ${balance.size}] END,
                           CASE WHEN l.n = 1 THEN 1000 ELSE 0 END, CASE WHEN l.n = 1 THEN 0 ELSE 1000 END,
                           e.entry_date, e.period_id, e.number, e.posting_seq,
                           CASE WHEN l.n = 1 THEN d.branches[1 + s.n % $BRANCHES] END,
                           CASE WHEN l.n = 1 AND s.n % 4 <> 0 THEN d.cost_centers[1 + s.n % $COST_CENTERS] END,
                           CASE WHEN l.n = 1 AND s.n % 4 <> 1 THEN d.business_lines[1 + s.n % $BUSINESS_LINES] END,
                           CASE WHEN l.n = 1 AND s.n % 10 = 0 THEN d.projects[1 + (s.n / 10) % $PROJECTS] END
                    FROM generate_series(1, $entries) AS s(n)
                    JOIN journal_entry e ON e.tenant_id = '$tenant' AND e.id = md5('$tenant' || s.n)::uuid
                    CROSS JOIN d CROSS JOIN LATERAL generate_series(1, 2) AS l(n)
                    """.trimIndent(),
                )
                statement.execute(
                    """
                    INSERT INTO account_period_balance (tenant_id, period_id, account_id, debit, credit, line_count)
                    SELECT tenant_id, period_id, account_id, sum(debit), sum(credit), count(*)
                    FROM journal_entry_line WHERE tenant_id = '$tenant' GROUP BY tenant_id, period_id, account_id
                    """.trimIndent(),
                )
                // Invoice i: one in 20 without credit (every other of those an FPEQ), one in 50 voided; entry i of the load.
                statement.execute(
                    """
                    INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, dte_series, dte_number, invoice_date, due_date,
                      stock_date, branch_id, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, entry_id, created_by,
                      dte_type, supplier_nit, supplier_name, status, void_reason, voided_at, voided_by, posted_at, posted_by)
                    SELECT md5('$tenant' || 'invoice' || i)::uuid, '$tenant', 'CMP-2026-' || lpad(i::text, 6, '0'), '$supplier', 'A',
                           i::text, date '2026-01-01' + (i % 365), date '2026-01-01' + (i % 365) + 30, date '2026-01-01' + (i % 365),
                           '${branches.first()}', i % 20 <> 0, 1200, 11200, CASE WHEN i % 20 <> 0 THEN 10000 ELSE 11200 END,
                           CASE WHEN i % 20 <> 0 THEN 1200 ELSE 0 END, 2, md5('$tenant' || i)::uuid, gen_random_uuid(),
                           CASE WHEN i % 40 = 0 THEN 'FPEQ' ELSE 'FACT' END, '7000001', 'Proveedor de volumen, S.A.',
                           CASE WHEN i % 50 = 0 THEN 'ANULADA' ELSE 'CONTABILIZADA' END,
                           CASE WHEN i % 50 = 0 THEN 'prueba' END, CASE WHEN i % 50 = 0 THEN now() END,
                           CASE WHEN i % 50 = 0 THEN gen_random_uuid() END, now(), gen_random_uuid()
                    FROM generate_series(1, $invoices) AS i
                    """.trimIndent(),
                )
                statement.execute(
                    """
                    INSERT INTO supplier_invoice_line (tenant_id, invoice_id, line_no, kind, description, account_id, quantity, unit_price,
                      base, vat)
                    SELECT '$tenant', md5('$tenant' || 'invoice' || i)::uuid, n, 'GASTO', 'Servicio', '$expense', 1000, 5600,
                           CASE WHEN i % 20 <> 0 THEN 5000 ELSE 5600 END, CASE WHEN i % 20 <> 0 THEN 600 ELSE 0 END
                    FROM generate_series(1, $invoices) AS i CROSS JOIN generate_series(1, 2) AS n
                    """.trimIndent(),
                )
                listOf("journal_entry", "journal_entry_line", "supplier_invoice", "supplier_invoice_line").forEach {
                    statement.execute("ALTER TABLE $it ENABLE TRIGGER USER")
                }
            }
            connection.commit()
        }
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.createStatement().use { statement ->
                listOf(
                    "journal_entry",
                    "journal_entry_line",
                    "account",
                    "account_period_balance",
                    "accounting_period",
                    "supplier_invoice",
                    "supplier_invoice_line",
                    "region",
                    "branch",
                    "cost_center",
                    "business_line",
                    "project",
                ).forEach { statement.execute("VACUUM ANALYZE $it") }
            }
        }
        return Loaded(lines = entries * 2, invoices = invoices)
    }

    /** One active supplier, taken through its approval round as the purchasing tests write one. */
    private fun supplier(tenant: UUID): UUID {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()

        fun step(kind: String) =
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$tenant', '$round', '$kind', " +
                "'${UUID.randomUUID()}', now())"
        TestTenants.asOwner(tenant) { connection ->
            connection.createStatement().use { s ->
                s.execute(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                        "VALUES ('$round', '$tenant', 'SUPPLIER', '$id', 1, now())",
                )
                s.execute(step("SUBMIT"))
                s.execute(
                    "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
                        "isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type) VALUES ('$id', " +
                        "'$tenant', 'PRV-2026-000001', 'PENDIENTE_VALIDACION', '$round', 'Proveedor de volumen, S.A.', '7000001', " +
                        "'UTILIDADES', 'GENERAL_12', 'NO_APLICA', 'GASTO', 'GTQ', 'CHEQUE', 'MONETARIA')",
                )
                s.execute(step("VALIDATE"))
                s.execute("UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'")
                s.execute(step("APPROVE"))
                s.execute("UPDATE supplier SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'")
            }
        }
        return id
    }

    private const val POSTING_CODE = 9
    private const val REGIONS = 4
    private const val BRANCHES = 9
    private const val COST_CENTERS = 6
    private const val BUSINESS_LINES = 7
    private const val PROJECTS = 20
}
