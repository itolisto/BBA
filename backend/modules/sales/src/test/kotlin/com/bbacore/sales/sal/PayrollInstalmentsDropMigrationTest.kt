package com.bbacore.sales.sal

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID

/**
 * TC-SAL-047-90 (V270 build, track T-AR slice A3): the migration `sal_drop_payroll_instalments` removes slice 20f and fails closed.
 * On a scratch database migrated to the version before (A2), as the owner role, with the rows written under
 * `session_replication_role = replica` (no trigger, no foreign key; the columns' own checks stand):
 * (a) a `sale_payroll_plan` row, (b) a RELEASED `sale_payroll_deduction` row (a count of live ones only would miss it), and (c) a
 * `payroll_run_line` with the concept DESCUENTO_TIENDA each make the migration fail, name the count, roll back whole and leave the
 * schema as it was (the tables exist, FORCE ROW LEVEL SECURITY stays on, the migration is not recorded). The tables are under forced
 * RLS and the migration has no tenant bound: the case proves the precondition counts them anyway. (d) With none of the three, the
 * migration succeeds: the 20f tables, triggers and functions are gone, no function, constraint, trigger, policy or view of the schema
 * still names a dropped object or the retired concept, every restated function keeps its owner, security, search path and grants,
 * the concept check rejects DESCUENTO_TIENDA and accepts the others, and `payroll_run_line` keeps RLS enabled and forced with the
 * same policy.
 */
class PayrollInstalmentsDropMigrationTest {
    @Test
    fun `TC-SAL-047-90 the drop fails closed on any row of 20f and otherwise removes it whole`() {
        val url = PostgresTestContainer.scratchDatabase("bba_sal_047_90_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        val user = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { c ->
            c.autoCommit = false
            c.run("SET LOCAL session_replication_role = replica")
            c.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            c.commit()
        }
        val policyBefore = PostgresTestContainer.superuserConnection(url).use { c -> c.strings(POLICY_SQL) }
        assertEquals(1, policyBefore.size, "payroll_run_line has its one isolation policy")
        val functionsBefore = PostgresTestContainer.superuserConnection(url).use { c -> c.strings(FUNCTIONS_SQL) }
        assertEquals(RESTATED.size, functionsBefore.size, "every restated function exists before")

        // (a) a plan row.
        withFixture(
            url,
            "INSERT INTO sale_payroll_plan (tenant_id, sale_id, instalments, first_period_end, set_by, created_by, updated_by) " +
                "VALUES ('$tenant', '${UUID.randomUUID()}', 5, DATE '2026-12-31', '$user', '$user', '$user')",
            "DELETE FROM sale_payroll_plan",
        ) { message ->
            assertTrue("sale_payroll_plan holds 1 row(s)" in message && "sale_payroll_deduction 0" in message, message)
        }
        // (b) a released deduction: neither live nor counted by a filter on released_at.
        withFixture(
            url,
            "INSERT INTO sale_payroll_deduction (id, tenant_id, sale_id, payroll_run_id, period_end, amount, applied_at, applied_by, " +
                "released_at, released_by, created_by) VALUES ('${UUID.randomUUID()}', '$tenant', '${UUID.randomUUID()}', " +
                "'${UUID.randomUUID()}', DATE '2026-12-31', 1000, now(), '$user', now(), '$user', '$user')",
            "DELETE FROM sale_payroll_deduction",
        ) { message ->
            assertTrue("sale_payroll_plan holds 0 row(s)" in message && "sale_payroll_deduction 1 (live or released)" in message, message)
        }
        // (c) a payroll line of the retired concept.
        withFixture(
            url,
            "INSERT INTO payroll_run_line (tenant_id, run_id, line_no, payroll_employee_id, concept, amount, branch_id) " +
                "VALUES ('$tenant', '${UUID.randomUUID()}', 1, '${UUID.randomUUID()}', 'DESCUENTO_TIENDA', 1000, '${UUID.randomUUID()}')",
            "DELETE FROM payroll_run_line",
        ) { message ->
            assertTrue("payroll_run_line 1 DESCUENTO_TIENDA line(s)" in message, message)
        }

        // (d) none of the three: it succeeds.
        PostgresTestContainer.migrate(url)

        PostgresTestContainer.superuserConnection(url).use { c ->
            assertEquals(listOf("20261214570000"), c.strings("SELECT version FROM flyway_schema_history WHERE version = '20261214570000'"))
            // The 20f objects are gone.
            assertEquals(
                listOf<String?>(null, null),
                listOf("sale_payroll_plan", "sale_payroll_deduction").map { c.regclass(it) },
                "both tables dropped",
            )
            assertEquals(
                emptyList<String>(),
                c.strings(
                    "SELECT proname FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace WHERE n.nspname = 'public' " +
                        "AND proname IN ('sale_payroll_plan_guard', 'sale_payroll_deduction_guard', 'sale_payroll_deduction_agrees', " +
                        "'sale_payroll_deduction_row_check', 'payroll_receivable_copy')",
                ),
                "the 20f functions are dropped",
            )
            assertEquals(
                emptyList<String>(),
                c.strings("SELECT tgname FROM pg_trigger WHERE tgname LIKE 'sale_payroll\\_%' AND NOT tgisinternal"),
                "the 20f triggers are dropped",
            )
            assertEquals(
                emptyList<String>(),
                c.strings("SELECT policyname FROM pg_policies WHERE policyname LIKE 'sale_payroll\\_%'"),
                "the 20f policies are dropped",
            )
            // Nothing that survives names a dropped object or the retired concept (a plpgsql body is not checked when it is created).
            val stale = "sale_payroll_|payroll_receivable_copy|DESCUENTO_TIENDA"
            assertEquals(
                emptyList<String>(),
                c.strings(
                    "SELECT 'function ' || proname FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace " +
                        "WHERE n.nspname = 'public' AND p.prosrc ~ '$stale' " +
                        "UNION ALL SELECT 'constraint ' || conname FROM pg_constraint WHERE pg_get_constraintdef(oid) ~ '$stale' " +
                        "UNION ALL SELECT 'trigger ' || tgname FROM pg_trigger " +
                        "WHERE NOT tgisinternal AND pg_get_triggerdef(oid) ~ '$stale' " +
                        "UNION ALL SELECT 'policy ' || policyname FROM pg_policies " +
                        "WHERE coalesce(qual, '') || coalesce(with_check, '') ~ '$stale' " +
                        "UNION ALL SELECT 'view ' || viewname FROM pg_views WHERE schemaname = 'public' AND definition ~ '$stale' " +
                        "UNION ALL SELECT 'index ' || indexname FROM pg_indexes WHERE schemaname = 'public' AND indexdef ~ '$stale' " +
                        "ORDER BY 1",
                ),
                "nothing still names the 20f objects or DESCUENTO_TIENDA",
            )
            // The restated functions keep owner, security, search path and execute grants.
            assertEquals(
                functionsBefore,
                c.strings(FUNCTIONS_SQL),
                "owner, security, search path, volatility and grants of the restated functions",
            )
            assertEquals(listOf("true"), c.strings("SELECT prosecdef::text FROM pg_proc WHERE proname = 'customer_balance_write'"))
            // The concept check: rebuilt, validated, the advance's index intact.
            val concept =
                c
                    .strings(
                        "SELECT convalidated::text || ' ' || pg_get_constraintdef(oid) FROM pg_constraint " +
                            "WHERE conname = 'payroll_run_line_concept_ck' AND conrelid = 'payroll_run_line'::regclass",
                    ).single()
            assertTrue(concept.startsWith("true "), concept)
            assertFalse("DESCUENTO_TIENDA" in concept, concept)
            for (kept in CONCEPTS) assertTrue("'$kept'" in concept, "the concept check keeps $kept: $concept")
            assertEquals(
                listOf("payroll_run_line_advance_uq"),
                c.strings("SELECT indexname FROM pg_indexes WHERE indexname = 'payroll_run_line_advance_uq'"),
            )
            // RLS of payroll_run_line: as it began, enabled, forced, one policy of the same text.
            assertEquals(
                listOf("true:true"),
                c.strings(
                    "SELECT relrowsecurity::text || ':' || relforcerowsecurity::text FROM pg_class WHERE relname = 'payroll_run_line'",
                ),
            )
            assertEquals(policyBefore, c.strings(POLICY_SQL), "the policy of payroll_run_line is unchanged")
            // The check at work: the retired concept is refused, the others accepted (the superuser's replica mode leaves the checks on).
            c.autoCommit = false
            c.run("SET LOCAL session_replication_role = replica")
            val refused = assertThrows<SQLException> { c.run(lineInsert(tenant, "DESCUENTO_TIENDA")) }
            assertEquals("23514", refused.sqlState, "check_violation on DESCUENTO_TIENDA")
            c.rollback()
            c.run("SET LOCAL session_replication_role = replica")
            for ((i, concept) in CONCEPTS.withIndex()) {
                if (concept == "AUSENCIA") continue // negative amount by its own check, not this one
                c.run(lineInsert(tenant, concept, lineNo = i + 1, adjust = concept == "AJUSTE"))
            }
            c.rollback()
        }

        // The file's own shape: every statement ends, and it deletes, truncates and cascades nothing.
        val sql = Files.readString(Path.of("../db/migrations/V20261214570000__sal_drop_payroll_instalments.sql"))
        val code = sql.lines().filterNot { it.trim().startsWith("--") }.joinToString("\n")
        assertTrue(code.trimEnd().endsWith(";"), "the last statement is terminated")
        assertFalse(Regex("\\bCASCADE\\b|\\bTRUNCATE\\b|\\bDELETE\\s+FROM\\b").containsMatchIn(code), "no CASCADE, TRUNCATE or DELETE FROM")
        assertNotNull(Regex("NO FORCE ROW LEVEL SECURITY").find(code), "the precondition lifts FORCE before it counts")
    }

    /**
     * Writes [insert] as the superuser (replica mode), runs the migration expecting it to fail with a message [check] reads, asserts the
     * database is as it was, and removes the row with [cleanup] for the next case.
     */
    private fun withFixture(
        url: String,
        insert: String,
        cleanup: String,
        check: (String) -> Unit,
    ) {
        PostgresTestContainer.superuserConnection(url).use { c ->
            c.autoCommit = false
            c.run("SET LOCAL session_replication_role = replica")
            c.run(insert)
            c.commit()
        }
        val failure = assertThrows<Exception> { PostgresTestContainer.migrate(url) }
        var cause: Throwable? = failure
        val text = StringBuilder()
        while (cause != null) {
            text.append(cause.message).append('\n')
            cause = cause.cause
        }
        val message = text.toString()
        assertTrue("slice A3 refuses to drop the payroll instalments" in message, message)
        check(message)
        PostgresTestContainer.superuserConnection(url).use { c ->
            assertEquals(
                listOf("sale_payroll_plan", "sale_payroll_deduction"),
                listOf("sale_payroll_plan", "sale_payroll_deduction").filter { c.regclass(it) == it },
                "the failure rolled back: both tables still exist",
            )
            assertEquals(
                listOf("payroll_run_line:true", "sale_payroll_deduction:true", "sale_payroll_plan:true"),
                c.strings(
                    "SELECT relname || ':' || relforcerowsecurity::text FROM pg_class " +
                        "WHERE relname IN ('sale_payroll_plan', 'sale_payroll_deduction', 'payroll_run_line') ORDER BY relname",
                ),
                "FORCE ROW LEVEL SECURITY is back on the three tables",
            )
            assertEquals(
                emptyList<String>(),
                c.strings("SELECT version FROM flyway_schema_history WHERE version = '20261214570000'"),
                "the migration is not recorded",
            )
            assertEquals(
                listOf("1"),
                c.strings("SELECT count(*)::text FROM pg_proc WHERE proname = 'sale_payroll_deduction_agrees'"),
                "the 20f functions are still there",
            )
            c.autoCommit = false
            c.run("SET LOCAL session_replication_role = replica")
            c.run(cleanup)
            c.commit()
        }
    }

    private fun lineInsert(
        tenant: UUID,
        concept: String,
        lineNo: Int = 1,
        adjust: Boolean = false,
    ): String =
        "INSERT INTO payroll_run_line (tenant_id, run_id, line_no, payroll_employee_id, concept, amount, branch_id, adjust_reason) " +
            "VALUES ('$tenant', '${UUID.randomUUID()}', $lineNo, '${UUID.randomUUID()}', '$concept', 1000, '${UUID.randomUUID()}', " +
            (if (adjust) "'x'" else "NULL") + ")"

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    /** The name of the table when it exists, else null. */
    private fun Connection.regclass(table: String): String? =
        createStatement().use { statement ->
            statement.executeQuery("SELECT to_regclass('public.$table')::text").use { rows ->
                rows.next()
                rows.getString(1)
            }
        }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
        }

    private companion object {
        const val BEFORE = "20261214540000"

        /** The functions the migration restates. */
        val RESTATED =
            listOf(
                "sale_receipts_hold",
                "customer_balance_write",
                "customer_balance_drift",
                "journal_entry_line_account_guard",
                "payroll_run_entry_agrees",
                "payroll_payment_cheques_agree",
                "payroll_payment_agrees",
                "payroll_run_totals_agree",
                "store_credit_batch_line_guard",
            )

        /** The concepts the check keeps (the retired one is not among them). */
        val CONCEPTS =
            listOf(
                "SALARIO",
                "AUSENCIA",
                "RELEVO_ORDINARIO",
                "HORAS_EXTRA",
                "HORAS_DOBLES",
                "VACACION",
                "BONIFICACION",
                "IGSS_LABORAL",
                "ISR",
                "IGSS_PATRONAL",
                "INTECAP",
                "IRTRA",
                "PROVISION_AGUINALDO",
                "PROVISION_BONO14",
                "PROVISION_SEVERANCE",
                "PROVISION_VACATION",
                "AGUINALDO_PAGO",
                "BONO14_PAGO",
                "AJUSTE",
                "ANTICIPO",
                "ANTICIPO_APLICADO",
            )

        val FUNCTIONS_SQL =
            "SELECT p.proname || ':' || pg_get_userbyid(p.proowner) || ':' || p.prosecdef::text || ':' || p.provolatile::text || ':' || " +
                "coalesce(p.proconfig::text, '') || ':' || coalesce(p.proacl::text, '') || ':' || " +
                "has_function_privilege('bba_app', p.oid, 'EXECUTE')::text FROM pg_proc p " +
                "JOIN pg_namespace n ON n.oid = p.pronamespace WHERE n.nspname = 'public' AND p.proname IN (" +
                RESTATED.joinToString { "'$it'" } + ") ORDER BY p.proname"

        const val POLICY_SQL =
            "SELECT policyname || ':' || cmd || ':' || coalesce(qual, '') || ':' || coalesce(with_check, '') FROM pg_policies " +
                "WHERE tablename = 'payroll_run_line' ORDER BY policyname"
    }
}
