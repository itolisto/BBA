package com.bbacore.integrations.sal

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import java.io.File
import java.time.LocalDate
import java.util.UUID

/**
 * The plans of a customer's statement of account (UC-SAL-025, slice 15a; db/CLAUDE.md, "Indexes") at a year of a busy company, the
 * load of ReceiptReturnIndexPlanTest: 6 000 certified credit sales of 40 customers (150 each), each collected by a cheque receipt of
 * one application, and 600 returns (one in three of those voided), loaded in bulk with the user triggers off, then analysed. Run as
 * the application role, tenant bound, parallel workers off. Written to `build/account-statement-plans.txt` for the use case's
 * evidence; the movements' query is a copy of `CustomerStatementService.MOVEMENTS` (internal to `sales`), the open documents' of
 * `ReceivablesService.openSales`. A volume test (`-PvolumeTests`).
 */
@Tag("volume")
class AccountStatementPlanTest : SaleTestBase() {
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
        val time = Regex("Execution Time: ([0-9.]+) ms").find(text)?.groupValues?.get(1)
        report.append("-- $title: $time ms\n-- $sql\n").append(text.lines().joinToString("\n") { "--   $it" }).append("\n\n")
        return text
    }

    private fun ms(plan: String): Double = Regex("Execution Time: ([0-9.]+) ms").find(plan)!!.groupValues[1].toDouble()

    @Test
    fun `TC-SAL-025-05 a customer's statement over a year reads its customer's index`() {
        val c = company()
        val t = c.tenant
        val customers = (1..CUSTOMERS).map { c.customer() }
        val customerArray = customers.joinToString(",", "ARRAY[", "]::uuid[]") { "'$it'" }
        val receivables = c.account(Codes.RECEIVABLES)
        val bankLedger = c.account(Codes.BANK)
        val user = UUID.randomUUID()
        val tables = listOf("journal_entry", "sale", "receipt", "receipt_application", "receipt_return")
        TestTenants.asOwner(t) { connection ->
            connection.createStatement().use { s ->
                tables.forEach { s.execute("ALTER TABLE $it DISABLE TRIGGER USER") }
                // Entry n of a sale (VE), of its receipt (IN) and, for one receipt in ten, of its return (EG).
                for ((prefix, type, document, from, step) in listOf(
                    Entries("ve", "VE", "SALE", 1, 1),
                    Entries("in", "IN", "RECEIPT", 1, 1),
                    Entries("eg", "EG", "RECEIPT_RETURN", 10, 10),
                )) {
                    s.execute(
                        """
                        INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, total,
                          line_count, created_at, created_by, updated_at, updated_by, posting_seq, document_type, document_id, document_purpose, document_date)
                        SELECT md5('$prefix' || n)::uuid, '$t', '$type-2026-' || lpad(n::text, 6, '0'), '$type', 'SALES',
                               make_date(2026, 1, 1) + (n % 320), p.id, 'Carga', 'POSTED', 'GTQ', 100000, 2, now(), '$user', now(), '$user',
                               nextval('journal_entry_posting_seq'), '$document', md5('${prefix.first()}d' || n)::uuid, 'MAIN',
                               make_date(2026, 1, 1) + (n % 320)
                        FROM generate_series($from, $SALES, $step) AS n
                        JOIN accounting_period p ON p.tenant_id = '$t' AND p.year = 2026
                         AND p.month = extract(month FROM make_date(2026, 1, 1) + (n % 320))::int
                        """.trimIndent(),
                    )
                }
                s.execute(
                    """
                    INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, due_date, stock_date, branch_id,
                      condition, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, total, base_total, vat_total, goods_base,
                      services_base, line_count, status, fel_status, fel_uuid, fel_series, fel_number, fel_certified_at, book_date, entry_id, created_by,
                      updated_by)
                    SELECT md5('vd' || n)::uuid, '$t', 'VTA-2026-' || lpad(n::text, 6, '0'), ($customerArray)[1 + n % $CUSTOMERS], '1234567', 'NIT',
                           'Cliente', make_date(2026, 1, 1) + (n % 320), make_date(2026, 1, 1) + (n % 320) + 30,
                           make_date(2026, 1, 1) + (n % 320), '${c.b1}', 'CREDITO', '$receivables', false, 1200, 100000, 0, 100000, 89286,
                           10714, 0, 89286, 1, 'EMITIDA', 'CERTIFICADO', md5('fel' || n)::uuid, 'SIM', 'N' || n, now(), make_date(2026, 1, 1) + (n % 320), md5('ve' || n)::uuid,
                           '$user', '$user'
                    FROM generate_series(1, $SALES) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO receipt (id, tenant_id, number, customer_id, receipt_date, form, bank_account_id, debit_account_id, reference,
                      amount, application_count, entry_id, status, created_by, updated_by)
                    SELECT md5('id' || n)::uuid, '$t', 'REC-2026-' || lpad(n::text, 6, '0'), ($customerArray)[1 + n % $CUSTOMERS],
                           make_date(2026, 1, 1) + (n % 320), 'CHEQUE', '${c.bank}', '$bankLedger', 'CHQ-' || n, 100000, 1, md5('in' || n)::uuid,
                           CASE WHEN n % 10 = 0 AND n % 30 <> 0 THEN 'DEVUELTO' ELSE 'CONTABILIZADO' END, '$user', '$user'
                    FROM generate_series(1, $SALES) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO receipt_application (tenant_id, receipt_id, line_no, sale_id, amount)
                    SELECT '$t', md5('id' || n)::uuid, 1, md5('vd' || n)::uuid, 100000 FROM generate_series(1, $SALES) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO receipt_return (id, tenant_id, receipt_id, return_date, amount, credit_account_id, reason, entry_id, status,
                      void_reason, voided_at, voided_by, created_by, updated_by)
                    SELECT md5('ed' || n)::uuid, '$t', md5('id' || n)::uuid, make_date(2026, 1, 1) + (n % 320) + 3, 100000, '$bankLedger',
                           'Devuelto', md5('eg' || n)::uuid, CASE WHEN n % 30 = 0 THEN 'ANULADA' ELSE 'REGISTRADA' END,
                           CASE WHEN n % 30 = 0 THEN 'Error' END, CASE WHEN n % 30 = 0 THEN now() END,
                           CASE WHEN n % 30 = 0 THEN gen_random_uuid() END, '$user', '$user'
                    FROM generate_series(10, $SALES, 10) AS n
                    """.trimIndent(),
                )
                tables.forEach {
                    s.execute("ALTER TABLE $it ENABLE TRIGGER USER")
                    s.execute("ANALYZE $it")
                }
            }
        }
        val report = StringBuilder()
        // A customer with returned cheques (receipt n is the array's element 1 + n % 40, the list's n % 40, and only n % 10 = 0 are
        // returned), so the change-day branch of the returns runs its probes and the open documents hold the returned receipts' sales.
        val customer = customers[0]
        val gt = "AT TIME ZONE 'America/Guatemala')::date"

        fun returned(day: String) =
            "EXISTS (SELECT 1 FROM receipt_return u WHERE u.tenant_id = r.tenant_id AND u.receipt_id = r.id AND u.return_date <= $day " +
                "AND (u.status = 'REGISTRADA' OR (u.voided_at $gt > $day))"
        val movements =
            "SELECT day, at, kind, document_type, document_id, number, reference, due_date, charge, credit FROM (" +
                "SELECT s.sale_date AS day, s.created_at AS at, 'SALE' AS kind, 'SALE' AS document_type, s.id AS document_id, " +
                "s.number, NULL::text AS reference, s.due_date, s.total AS charge, 0::bigint AS credit FROM sale s " +
                "WHERE s.tenant_id = :tenant AND s.customer_id = :customer AND s.condition = 'CREDITO' AND s.fel_status <> 'RECHAZADO' " +
                "AND s.sale_date BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT (s.voided_at $gt, s.voided_at, 'SALE_VOID', 'SALE', s.id, s.number, NULL, s.due_date, 0, s.total FROM sale s " +
                "WHERE s.tenant_id = :tenant AND s.customer_id = :customer AND s.condition = 'CREDITO' AND s.fel_status <> 'RECHAZADO' " +
                "AND s.status = 'ANULADA' AND (s.voided_at $gt BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT r.receipt_date, r.created_at, 'RECEIPT', 'RECEIPT', r.id, r.number, r.reference, NULL, 0, r.amount " +
                "FROM receipt r " +
                "WHERE r.tenant_id = :tenant AND r.customer_id = :customer AND r.receipt_date BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT (r.voided_at $gt, r.voided_at, 'RECEIPT_VOID', 'RECEIPT', r.id, r.number, r.reference, NULL, r.amount, 0 " +
                "FROM receipt r WHERE r.tenant_id = :tenant AND r.customer_id = :customer AND r.status = 'ANULADO' " +
                "AND (r.voided_at $gt BETWEEN :from AND :to " +
                "UNION ALL " +
                "SELECT x.day, x.at, CASE WHEN x.now_returned THEN 'CHEQUE_RETURN' ELSE 'CHEQUE_RETURN_VOID' END, 'RECEIPT', r.id, " +
                "r.number, r.reference, NULL, CASE WHEN x.now_returned THEN r.amount ELSE 0 END, " +
                "CASE WHEN x.now_returned THEN 0 ELSE r.amount END " +
                "FROM receipt r CROSS JOIN LATERAL (" +
                "SELECT e.day, max(e.at) AS at, ${returned("e.day")} AS now_returned, ${returned("e.day - 1")} AS was_returned FROM (" +
                "SELECT t.return_date AS day, t.created_at AS at FROM receipt_return t " +
                "WHERE t.tenant_id = r.tenant_id AND t.receipt_id = r.id " +
                "UNION ALL " +
                "SELECT (t.voided_at $gt, t.voided_at FROM receipt_return t " +
                "WHERE t.tenant_id = r.tenant_id AND t.receipt_id = r.id AND t.status = 'ANULADA'" +
                ") e WHERE e.day BETWEEN :from AND :to GROUP BY e.day" +
                ") x WHERE r.tenant_id = :tenant AND r.customer_id = :customer AND x.now_returned <> x.was_returned" +
                ") m ORDER BY day, at, document_id, kind"
        val year =
            plan(
                t,
                "UC-SAL-025: a customer's movements over 2026 (CustomerStatementService.MOVEMENTS)",
                movements,
                report,
                "customer" to customer,
                "from" to LocalDate.of(2026, 1, 1),
                "to" to LocalDate.of(2026, 12, 31),
            )
        val saleTotal =
            "CASE WHEN s.status = 'EMITIDA' OR (s.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf THEN s.total ELSE 0 END"
        val open =
            plan(
                t,
                "UC-SAL-025: a customer's open documents at a date (ReceivablesService.openSales)",
                "WITH paid AS (" +
                    "SELECT x.sale_id, sum(x.amount) AS amount FROM receipt_application x " +
                    "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                    "WHERE x.tenant_id = :tenant AND r.receipt_date <= :asOf AND r.customer_id = :customer " +
                    "AND (r.status IN ('CONTABILIZADO', 'DEVUELTO') " +
                    "OR (r.status = 'ANULADO' AND (r.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf)) " +
                    "AND NOT EXISTS (SELECT 1 FROM receipt_return t WHERE t.tenant_id = r.tenant_id AND t.receipt_id = r.id " +
                    "AND t.return_date <= :asOf " +
                    "AND (t.status = 'REGISTRADA' OR (t.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf)) " +
                    "GROUP BY x.sale_id" +
                    "), open AS (" +
                    "SELECT s.id, s.number, s.sale_date, s.due_date, s.total, s.customer_id, " +
                    "$saleTotal - coalesce(pd.amount, 0) AS balance, " +
                    ":asOf - s.due_date AS days FROM sale s LEFT JOIN paid pd ON pd.sale_id = s.id " +
                    "WHERE s.tenant_id = :tenant AND s.condition = 'CREDITO' AND s.sale_date <= :asOf AND s.fel_status <> 'RECHAZADO' " +
                    "AND $saleTotal - coalesce(pd.amount, 0) > 0 AND s.customer_id = :customer " +
                    ") SELECT id, number, sale_date, due_date, total, balance, days FROM open ORDER BY due_date, number, id",
                report,
                "customer" to customer,
                "asOf" to LocalDate.of(2026, 11, 30),
            )
        File("build").mkdirs()
        File("build/account-statement-plans.txt").writeText(report.toString())

        fun bySale(plan: String) = plan.contains("sale_credit_customer_idx") || plan.contains("sale_customer_idx")
        assertTrue(bySale(year) && year.contains("receipt_customer_idx") && ms(year) < STATEMENT_MS, year)
        assertTrue(bySale(open) && ms(open) < STATEMENT_MS, open)
    }

    private data class Entries(
        val prefix: String,
        val type: String,
        val document: String,
        val from: Int,
        val step: Int,
    )

    private companion object {
        const val CUSTOMERS = 40
        const val SALES = 6_000

        /** Rule 3 of db/CLAUDE.md, "Counters": 20% of the 60 ms budget per read. */
        const val STATEMENT_MS = 12.0
    }
}
