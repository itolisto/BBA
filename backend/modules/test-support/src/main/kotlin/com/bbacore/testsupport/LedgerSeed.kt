package com.bbacore.testsupport

import java.io.File
import java.util.UUID

/**
 * Chart and period fixtures written as the owner role, for the tests of `ledger` and of the modules above it. This is data only (the
 * tables of the migrations and the seeded V41 chart): no code of a feature module is used, so `test-support` stays below them.
 */
object LedgerSeed {
    class AccountRow(
        val code: String,
        val name: String,
        val role: String,
        val status: String,
        val parentCode: String?,
        val sourceType: String?,
        val sourceCostCenter: String?,
        val sourcePage: Int?,
        val sourceNote: String?,
    )

    /** The official V41 chart. The file has no quoted fields; the note is the last column and may hold anything but a line break. */
    val chartRows: List<AccountRow> by lazy {
        File("../db/seeds/data/chart_of_accounts_v41.csv")
            .readLines()
            .drop(1)
            .filter { it.isNotBlank() }
            .map { line ->
                val cells = line.split(",", limit = 9)
                AccountRow(
                    code = cells[0],
                    name = cells[1],
                    role = cells[2],
                    status = cells[3],
                    parentCode = cells[4].ifEmpty { null },
                    sourceType = cells[5].ifEmpty { null },
                    sourceCostCenter = cells[6].ifEmpty { null },
                    sourcePage = cells[7].toIntOrNull(),
                    sourceNote = cells[8].ifEmpty { null },
                )
            }
    }

    /** Loads [rows] into [tenantId] as the official catalogue's accounts (`origin` `OFFICIAL`) and returns the id of each by its code. */
    fun chart(
        tenantId: UUID,
        rows: List<AccountRow> = chartRows,
    ): Map<String, UUID> {
        val ids = rows.associate { it.code to UUID.randomUUID() }
        TestTenants.asOwner(tenantId) { connection ->
            connection
                .prepareStatement(
                    """
                    INSERT INTO account
                      (id, tenant_id, code, name, parent_id, role, status, origin, source_type, source_cost_center, source_page, source_note)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'OFFICIAL', ?, ?, ?, ?)
                    """.trimIndent(),
                ).use { statement ->
                    // Parents first: a shorter code is always an ancestor's or another branch's.
                    rows.sortedWith(compareBy({ it.code.length }, { it.code })).forEach { row ->
                        statement.setObject(1, ids.getValue(row.code))
                        statement.setObject(2, tenantId)
                        statement.setString(3, row.code)
                        statement.setString(4, row.name)
                        statement.setObject(5, row.parentCode?.let(ids::getValue))
                        statement.setString(6, row.role)
                        statement.setString(7, row.status)
                        statement.setString(8, row.sourceType)
                        statement.setString(9, row.sourceCostCenter)
                        statement.setObject(10, row.sourcePage)
                        statement.setString(11, row.sourceNote)
                        statement.addBatch()
                    }
                    statement.executeBatch()
                }
        }
        return ids
    }

    /**
     * A small own chart for tests (V338:Q14, ADR-0030): the shape of the association's, with synthetic names. Codes of 1, 2, 3, 5 and
     * 7 digits, posting accounts at levels 3 to 5, family 5 EXPENSE with 511 and its children COST, and a `result_section` on every
     * result account. Code, name, role, parent, chart family and section ("" for none).
     */
    val ownChartRows: List<List<String>> =
        listOf(
            listOf("1", "Activo propio", "GROUP", "", "", ""),
            listOf("11", "Disponible propio", "GROUP", "1", "", ""),
            listOf("111", "Bancos propios", "GROUP", "11", "", ""),
            listOf("11101", "Banco A propio", "GROUP", "111", "", ""),
            listOf("1110101", "Cuenta monetaria propia", "POSTING", "11101", "", ""),
            listOf("112", "Cuentas por cobrar propias", "POSTING", "11", "", ""),
            listOf("2", "Pasivo propio", "GROUP", "", "", ""),
            listOf("21", "Cuentas por pagar propias", "POSTING", "2", "", ""),
            listOf("3", "Patrimonio propio", "GROUP", "", "", ""),
            listOf("31", "Aportes propios", "POSTING", "3", "", ""),
            listOf("4", "Ingresos propios", "GROUP", "", "", ""),
            listOf("41", "Ingresos por servicios propios", "GROUP", "4", "", ""),
            listOf("411", "Servicios propios", "GROUP", "41", "", ""),
            listOf("41101", "Servicio uno propio", "GROUP", "411", "INCOME", "GROSS_SALES"),
            listOf("41102", "Servicio dos propio", "POSTING", "411", "INCOME", "GROSS_SALES"),
            listOf("4110101", "Servicio uno detalle propio", "POSTING", "41101", "INCOME", "GROSS_SALES"),
            listOf("42", "Productos financieros propios", "POSTING", "4", "INCOME", "FINANCIAL_INCOME"),
            listOf("43", "Otros ingresos propios", "POSTING", "4", "INCOME", "OTHER_INCOME"),
            listOf("5", "Gastos propios", "GROUP", "", "EXPENSE", ""),
            listOf("51", "Gastos de operación propios", "GROUP", "5", "EXPENSE", ""),
            listOf("511", "Costos propios", "GROUP", "51", "COST", "COST_OF_SALES"),
            listOf("51101", "Costo uno propio", "POSTING", "511", "COST", "COST_OF_SALES"),
            listOf("512", "Gastos administrativos propios", "GROUP", "51", "EXPENSE", "OPERATING_EXPENSES"),
            listOf("51201", "Gasto uno propio", "POSTING", "512", "EXPENSE", "OPERATING_EXPENSES"),
            listOf("51202", "Gasto dos propio", "POSTING", "512", "EXPENSE", "OPERATING_EXPENSES"),
            listOf("52", "Gastos financieros propios", "POSTING", "5", "EXPENSE", "FINANCIAL_EXPENSES"),
        )

    /**
     * Loads [ownChartRows] into [tenantId] as the company's own chart (`origin` `OFFICIAL`), marks the tenant's scheme `OWN` and writes
     * each account's own family and section, as the owner. The id of each account by its code.
     */
    fun ownChart(tenantId: UUID): Map<String, UUID> {
        val rows =
            ownChartRows.map { (code, name, role, parent) ->
                AccountRow(code, name, role, "ACTIVE", parent.ifEmpty { null }, null, null, null, null)
            }
        val ids = chart(tenantId, rows)
        TestTenants.asOwner(tenantId) { connection ->
            connection.prepareStatement("INSERT INTO ledger_chart_setting (tenant_id, chart_scheme) VALUES (?, 'OWN')").use {
                it.setObject(1, tenantId)
                it.executeUpdate()
            }
            connection
                .prepareStatement(
                    "UPDATE account SET chart_family = nullif(?, ''), result_section = nullif(?, '') WHERE tenant_id = ? AND code = ?",
                ).use { statement ->
                    ownChartRows.forEach { row ->
                        statement.setString(1, row[4])
                        statement.setString(2, row[5])
                        statement.setObject(3, tenantId)
                        statement.setString(4, row[0])
                        statement.addBatch()
                    }
                    statement.executeBatch()
                }
        }
        return ids
    }

    /** Opens [year] for [tenantId]: twelve open periods. The id of each by month. */
    fun openYear(
        tenantId: UUID,
        year: Int,
    ): Map<Int, UUID> =
        TestTenants.asOwner(tenantId) { connection ->
            (1..MONTHS).associateWith { month ->
                val id = UUID.randomUUID()
                connection
                    .prepareStatement("INSERT INTO accounting_period (id, tenant_id, year, month) VALUES (?, ?, ?, ?)")
                    .use { statement ->
                        statement.setObject(1, id)
                        statement.setObject(2, tenantId)
                        statement.setInt(3, year)
                        statement.setInt(4, month)
                        statement.executeUpdate()
                    }
                id
            }
        }

    /** The accounts of [volume] by how often its lines use them. */
    class VolumeAccounts(
        /** On every entry. */
        val frequent: UUID,
        /** On one entry in `common`. */
        val sometimes: UUID,
        /** On one entry in 1 000. */
        val rare: UUID,
        val posting: List<UUID>,
    )

    /**
     * The dimension values [volume] puts on its lines (ADR-0015): every line on [branch] and [businessLine], six lines in ten on
     * the first of [costCenters] and the rest spread over the others.
     */
    class VolumeDimensions(
        val branch: UUID,
        val costCenters: List<UUID>,
        val businessLine: UUID,
    )

    /**
     * A busy tenant for the plan tests: the chart, [years] opened, [perYear] two-line entries a year spread over its days, every
     * 100th voided by the next one (its reversal, type RV). Line 1 debits one of [common] accounts (every 1 000th entry the rare
     * one), line 2 credits the frequent one. Loaded in bulk with the user triggers off, then the stored balances are filled from the
     * lines and the tables analysed. [frequentCode] names the account line 2 credits instead of the first posting account by id (the
     * cash-flow statement's plan test credits a till on every entry).
     */
    fun volume(
        tenant: UUID,
        years: List<Int>,
        perYear: Int,
        common: Int,
        dimensions: VolumeDimensions? = null,
        frequentCode: String? = null,
    ): VolumeAccounts {
        val entries = perYear * years.size
        val firstYear = years.first()
        val chart = chart(tenant)
        years.forEach { openYear(tenant, it) }
        val posting = chart.filterKeys { it.length == 9 }.values.sorted()
        val accounts =
            VolumeAccounts(
                frequent = frequentCode?.let { chart.getValue(it) } ?: posting[0],
                sometimes = posting[1],
                rare =
                    posting[
                        common +
                            1,
                    ],
                posting = posting,
            )
        val commonIds = posting.take(common).joinToString(",") { "'$it'" }
        TestTenants.asOwner(tenant) { connection ->
            connection.autoCommit = false
            connection.createStatement().use { statement ->
                // Bulk load with the user triggers off (they are tested elsewhere); the DDL is transactional.
                statement.execute("ALTER TABLE journal_entry DISABLE TRIGGER USER")
                statement.execute("ALTER TABLE journal_entry_line DISABLE TRIGGER USER")
                // Entry n of year y: every 100th is voided by entry n+1, its reversal (type RV), each with the other's date as its
                // counterpart_date (V20261207150300). Ids are derived from n.
                statement.execute(
                    """
                    INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency,
                      total, line_count, reference, reversal_of, reversed_by, void_reason, counterpart_date, created_at, created_by,
                      updated_at, updated_by, posting_seq)
                    SELECT md5('$tenant' || n)::uuid, '$tenant',
                           CASE WHEN n % 100 = 1 AND n > 1 THEN 'RV' ELSE 'DI' END || '-' || y || '-' || lpad(n::text, 6, '0'),
                           CASE WHEN n % 100 = 1 AND n > 1 THEN 'RV' ELSE 'DI' END,
                           CASE WHEN n % 100 = 1 AND n > 1 THEN 'REVERSAL' ELSE 'MANUAL' END,
                           make_date(y, 1, 1) + (n % 365), p.id,
                           CASE WHEN n % 100 = 1 AND n > 1 THEN NULL WHEN n % 500 = 0 THEN 'Compra de papelería ' || n ELSE 'Concepto ' || n END,
                           CASE WHEN n % 100 = 0 AND n < $entries THEN 'VOIDED' ELSE 'POSTED' END, 'GTQ', 1000, 2,
                           CASE WHEN n % 100 = 1 AND n > 1 THEN 'DI-' || ($firstYear + (n - 2) / $perYear) || '-' || lpad((n - 1)::text, 6, '0') END,
                           CASE WHEN n % 100 = 1 AND n > 1 THEN md5('$tenant' || (n - 1))::uuid END,
                           CASE WHEN n % 100 = 0 AND n < $entries THEN md5('$tenant' || (n + 1))::uuid END,
                           CASE WHEN n % 100 = 0 AND n < $entries THEN 'prueba' END,
                           CASE WHEN n % 100 = 0 AND n < $entries THEN make_date($firstYear + n / $perYear, 1, 1) + ((n + 1) % 365)
                                WHEN n % 100 = 1 AND n > 1 THEN make_date($firstYear + (n - 2) / $perYear, 1, 1) + ((n - 1) % 365) END,
                           now(), gen_random_uuid(), now(), gen_random_uuid(), nextval('journal_entry_posting_seq')
                    FROM generate_series(1, $entries) AS n
                    CROSS JOIN LATERAL (SELECT $firstYear + (n - 1) / $perYear AS y) AS year
                    JOIN accounting_period p ON p.tenant_id = '$tenant' AND p.year = y
                      AND p.month = extract(month FROM make_date(y, 1, 1) + (n % 365))::int
                    """.trimIndent(),
                )
                // Line 1 on a common account (one in $common), every 1 000th on the rare one; line 2 on the frequent one.
                val others = dimensions?.costCenters?.drop(1)?.joinToString(",") { "'$it'" }
                val dimensionColumns = if (dimensions == null) "" else ", branch_id, cost_center_id, business_line_id"
                val dimensionValues =
                    if (dimensions == null) {
                        ""
                    } else {
                        ", '${dimensions.branch}'::uuid, CASE WHEN (right(e.number, 6)::int * 2 + l.n) % 10 < 6 " +
                            "THEN '${dimensions.costCenters.first()}'::uuid " +
                            "ELSE (array[$others]::uuid[])[1 + (right(e.number, 6)::int + l.n) % " +
                            "${dimensions.costCenters.size - 1}] END, " +
                            "'${dimensions.businessLine}'::uuid"
                    }
                statement.execute(
                    """
                    WITH acc AS (SELECT array[$commonIds]::uuid[] AS ids)
                    INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, entry_date, period_id, entry_number,
                      posting_seq$dimensionColumns)
                    SELECT e.tenant_id, e.id, l.n,
                           CASE WHEN l.n = 2 THEN '${accounts.frequent}'::uuid
                                WHEN right(e.number, 6)::int % 1000 = 0 THEN '${accounts.rare}'::uuid
                                ELSE acc.ids[1 + right(e.number, 6)::int % $common] END,
                           CASE WHEN l.n = 1 THEN 1000 ELSE 0 END, CASE WHEN l.n = 1 THEN 0 ELSE 1000 END,
                           e.entry_date, e.period_id, e.number, e.posting_seq$dimensionValues
                    FROM journal_entry e CROSS JOIN acc CROSS JOIN LATERAL generate_series(1, 2) AS l(n)
                    WHERE e.tenant_id = '$tenant'
                    """.trimIndent(),
                )
                // The balances and counts of lines the switched-off trigger would have kept (db/COUNTERS.md, C-001 and C-002).
                statement.execute(
                    """
                    INSERT INTO account_period_balance (tenant_id, period_id, account_id, debit, credit, line_count)
                    SELECT tenant_id, period_id, account_id, sum(debit), sum(credit), count(*)
                    FROM journal_entry_line WHERE tenant_id = '$tenant' GROUP BY tenant_id, period_id, account_id
                    """.trimIndent(),
                )
                statement.execute("ALTER TABLE journal_entry ENABLE TRIGGER USER")
                statement.execute("ALTER TABLE journal_entry_line ENABLE TRIGGER USER")
            }
            connection.commit()
        }
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.createStatement().use {
                it.execute("VACUUM ANALYZE journal_entry")
                it.execute("VACUUM ANALYZE journal_entry_line")
                it.execute("VACUUM ANALYZE account")
                it.execute("VACUUM ANALYZE account_period_balance")
                it.execute("VACUUM ANALYZE accounting_period")
            }
        }
        return accounts
    }

    /**
     * Adds [entries] two-line entries on one [date] to a tenant loaded by [volume]: line 1 debits [debit], line 2 credits [credit].
     * Numbers continue the DI series from [firstNumber]. For the plans of an account with thousands of lines on one day.
     */
    fun heavyDay(
        tenant: UUID,
        date: String,
        entries: Int,
        firstNumber: Int,
        debit: UUID,
        credit: UUID,
    ) {
        TestTenants.asOwner(tenant) { connection ->
            connection.autoCommit = false
            connection.createStatement().use { statement ->
                statement.execute("ALTER TABLE journal_entry DISABLE TRIGGER USER")
                statement.execute("ALTER TABLE journal_entry_line DISABLE TRIGGER USER")
                statement.execute(
                    """
                    INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency,
                      total, line_count, created_at, created_by, updated_at, updated_by, posting_seq)
                    SELECT md5('$tenant' || 'heavy' || n)::uuid, '$tenant', 'DI-' || left('$date', 4) || '-' || lpad(n::text, 6, '0'),
                           'DI', 'MANUAL', '$date'::date, p.id, 'Venta ' || n, 'POSTED', 'GTQ', 1000, 2,
                           now(), gen_random_uuid(), now(), gen_random_uuid(), nextval('journal_entry_posting_seq')
                    FROM generate_series($firstNumber, ${firstNumber + entries - 1}) AS n
                    JOIN accounting_period p ON p.tenant_id = '$tenant' AND '$date'::date BETWEEN p.starts_on AND p.ends_on
                    """.trimIndent(),
                )
                statement.execute(
                    """
                    INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, entry_date, period_id, entry_number,
                      posting_seq)
                    SELECT e.tenant_id, e.id, l.n, CASE WHEN l.n = 1 THEN '$debit'::uuid ELSE '$credit'::uuid END,
                           CASE WHEN l.n = 1 THEN 1000 ELSE 0 END, CASE WHEN l.n = 1 THEN 0 ELSE 1000 END,
                           e.entry_date, e.period_id, e.number, e.posting_seq
                    FROM journal_entry e CROSS JOIN LATERAL generate_series(1, 2) AS l(n)
                    WHERE e.tenant_id = '$tenant' AND right(e.number, 6)::int >= $firstNumber
                    """.trimIndent(),
                )
                statement.execute(
                    """
                    INSERT INTO account_period_balance (tenant_id, period_id, account_id, debit, credit, line_count)
                    SELECT l.tenant_id, l.period_id, l.account_id, sum(l.debit), sum(l.credit), count(*)
                    FROM journal_entry_line l
                    WHERE l.tenant_id = '$tenant' AND right(l.entry_number, 6)::int >= $firstNumber
                    GROUP BY l.tenant_id, l.period_id, l.account_id
                    ON CONFLICT (tenant_id, period_id, account_id)
                    DO UPDATE SET debit = account_period_balance.debit + EXCLUDED.debit, credit = account_period_balance.credit + EXCLUDED.credit,
                      line_count = account_period_balance.line_count + EXCLUDED.line_count
                    """.trimIndent(),
                )
                statement.execute("ALTER TABLE journal_entry ENABLE TRIGGER USER")
                statement.execute("ALTER TABLE journal_entry_line ENABLE TRIGGER USER")
            }
            connection.commit()
        }
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.createStatement().use {
                it.execute("VACUUM ANALYZE journal_entry")
                it.execute("VACUUM ANALYZE journal_entry_line")
                it.execute("VACUUM ANALYZE account_period_balance")
            }
        }
    }

    private const val MONTHS = 12
}
