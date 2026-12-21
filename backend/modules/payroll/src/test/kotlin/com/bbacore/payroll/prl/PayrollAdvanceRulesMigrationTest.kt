package com.bbacore.payroll.prl

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-PRL-029-16: T-PRL-RUN RUN-2's migration `V20261219060700__prl_advance_rules_v338` restates the payroll guards and the carried-balance
 * functions. A paid advance and its paid settlement, as the schema of `V20261219060600` held them (no cut, no seal, no revision), are
 * migrated; the settlement's payment is voided, then the settlement, then the advance's payment: every guard answers with success or a
 * code, never an internal error. Voided in the other order, the settlement still netting the advance is refused with the guard's message.
 * On a scratch database migrated to the version before, with the rows as that schema held them.
 */
class PayrollAdvanceRulesMigrationTest {
    @Test
    fun `TC-PRL-029-16 a run paid before the migration is voided after it, the settlement first and then the advance, no internal error`() {
        val url = PostgresTestContainer.scratchDatabase("bba_prl_029_16_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        val advance = UUID.randomUUID()
        val settlement = UUID.randomUUID()
        val employee = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the schema before held them; the guards, the foreign keys and the deferred checks are not under test here.
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            val q1 = period(connection, tenant, "Q1", "2026-11-01", "2026-11-15")
            val month = period(connection, tenant, "MES", "2026-11-01", "2026-11-30")
            val rounds = listOf(advance, settlement).associateWith { UUID.randomUUID() }
            rounds.forEach { (run, round) ->
                connection.run(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, status, opened_at, closed_at, " +
                        "step_count) VALUES " +
                        "('$round', '$tenant', 'PAYROLL', '$run', 1, 'APPROVED', now(), now(), 2)",
                )
            }
            connection.run(run(tenant, advance, 1, q1, "ANTICIPO", null, rounds.getValue(advance)))
            connection.run(run(tenant, settlement, 2, month, "ORDINARIA", advance, rounds.getValue(settlement)))
            connection.run(line(tenant, advance, "ANTICIPO", 100_000, employee))
            connection.run(line(tenant, settlement, "ANTICIPO_APLICADO", 100_000, employee))
            // The lots are seeded with the new shape of their number (NUM stage 2, BR-NUM-002): the schema before still holds the check of the
            // derived one, so the seed swaps it for the new shape, which the migration of the number's check then restates.
            connection.run("ALTER TABLE payroll_lot DROP CONSTRAINT payroll_lot_number_ck")
            connection.run("ALTER TABLE payroll_lot ADD CONSTRAINT payroll_lot_number_ck CHECK (number ~ '^LOT-[0-9]{4}-[0-9]{6,7}$')")
            listOf(advance to 100_000, settlement to 250_000).forEachIndexed { i, (run, amount) ->
                connection.run(lot(tenant, run, i + 1, amount))
                connection.run(payment(tenant, run, amount))
            }
            connection.commit()
        }
        PostgresTestContainer.migrate(url)
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The advance's payment cannot be voided while the settlement nets it: a code, at the run's guard.
            val early = attempt(connection, *voidPayment(advance).toTypedArray())
            assertTrue(early != null && early.contains("a live settlement nets the advance"), "refused with the guard's message: $early")
            // The settlement's payment, the settlement, then the advance's payment: the guards of every move answer, none throws.
            val steps = voidPayment(settlement) + voidRun(settlement) + voidPayment(advance)
            assertNull(attempt(connection, *steps.toTypedArray()), "every statement of the voids is let through")
        }
    }

    private fun attempt(
        connection: Connection,
        vararg sql: String,
    ): String? =
        try {
            connection.createStatement().use { st -> sql.forEach { st.execute(it) } }
            null
        } catch (e: java.sql.SQLException) {
            // An internal error is not a code: only a check violation (23514) or a raise of the guards' own is an answer.
            assertTrue(e.sqlState in setOf("23514", "P0001"), "a code, not an internal error: ${e.sqlState} ${e.message}")
            e.message
        } finally {
            connection.rollback()
        }

    private fun voidPayment(run: UUID) =
        listOf(
            "UPDATE payroll_payment SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE run_id = '$run'",
            "UPDATE payroll_lot SET status = 'POR_PAGAR', bank_account_id = NULL, version = version + 1 WHERE run_id = '$run'",
            "UPDATE payroll_run SET status = 'APROBADA', version = version + 1 WHERE id = '$run'",
        )

    private fun voidRun(run: UUID) =
        listOf(
            "UPDATE payroll_lot SET status = 'ANULADO', version = version + 1 WHERE run_id = '$run'",
            "UPDATE payroll_run SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '$run'",
        )

    private fun period(
        connection: Connection,
        tenant: UUID,
        kind: String,
        start: String,
        end: String,
    ): UUID {
        val id = UUID.randomUUID()
        connection.run(
            "INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status, validated_by, " +
                "validated_at) VALUES ('$id', '$tenant', '$kind', DATE '2026-11-01', DATE '$start', DATE '$end', 'VALIDADO', " +
                "'${UUID.randomUUID()}', now())",
        )
        return id
    }

    /** A run PAGADA by one lot, as the schema before held it; the settlement names [advance]. */
    private fun run(
        tenant: UUID,
        id: UUID,
        n: Int,
        period: UUID,
        kind: String,
        advance: UUID?,
        round: UUID,
    ): String {
        val user = UUID.randomUUID()
        val isAdvance = kind == "ANTICIPO"
        val end = if (isAdvance) "2026-11-15" else "2026-11-30"
        val validated = if (isAdvance) "NULL, NULL" else "'$user', now()"
        return "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, " +
            "validated_by, validated_at, submitted_by, round_id, reviewed_by, reviewed_at, approved_by, approved_at, advance_run_id, " +
            "gross, deductions, net, employer_cost, provisions, employee_count, line_count, created_by) VALUES " +
            "('$id', '$tenant', 'NOM-2026-${"%06d".format(n)}', '$period', DATE '$end', '$kind', 'MENSUAL_ANTICIPO', 'PAGADA', '$user', " +
            "$validated, '$user', '$round', '${UUID.randomUUID()}', now(), '${UUID.randomUUID()}', now(), " +
            "${advance?.let { "'$it'" } ?: "NULL"}, 100, 0, 100, 0, 0, 1, 1, '$user')"
    }

    private fun line(
        tenant: UUID,
        run: UUID,
        concept: String,
        amount: Long,
        employee: UUID,
    ) = "INSERT INTO payroll_run_line (tenant_id, run_id, line_no, payroll_employee_id, concept, amount, branch_id) VALUES " +
        "('$tenant', '$run', 1, '$employee', '$concept', $amount, '${UUID.randomUUID()}')"

    private fun lot(
        tenant: UUID,
        run: UUID,
        n: Int,
        amount: Int,
    ) = "INSERT INTO payroll_lot (id, tenant_id, run_id, number, sequence, status, amount, bank_account_id, created_by, " +
        "updated_by) VALUES " +
        "('${UUID.randomUUID()}', '$tenant', '$run', 'LOT-2026-00000$n', 0, 'PAGADO', $amount, " +
        "'${UUID.randomUUID()}', '${UUID.randomUUID()}', '${UUID.randomUUID()}')"

    private fun payment(
        tenant: UUID,
        run: UUID,
        amount: Int,
    ): String {
        val reference = "TRF-" + run.toString().take(8)
        return "INSERT INTO payroll_payment (id, tenant_id, run_id, bank_account_id, payment_date, amount, transfer_amount, " +
            "transfer_reference, status, entry_id, created_by) VALUES " +
            "('${UUID.randomUUID()}', '$tenant', '$run', '${UUID.randomUUID()}', DATE '2026-12-01', $amount, $amount, '$reference', " +
            "'PAGADO', '${UUID.randomUUID()}', '${UUID.randomUUID()}')"
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private companion object {
        /** The migration before RUN-2's: `V20261219060600__prl_run_computed_at`, the last of main when it was written. */
        const val BEFORE = "20261219060600"
    }
}
