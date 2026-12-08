package com.bbacore.purchasing.pur

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-PUR-005-09: R3's migration (`V20261207234000__pur_order_one_step_r3`; ADR-0017, amendment 5) changes the count of the rounds
 * opened after it only. A level-2 order submitted before it, with its two-step round, is still validated and then authorised through
 * the guards; a level-2 draft submitted after it gets a one-step round. On a scratch database migrated to the version before.
 */
class PurchaseOrderR3MigrationTest {
    @Test
    fun `TC-PUR-005-09 a round opened before R3 keeps its two steps`() {
        val url = PostgresTestContainer.scratchDatabase("bba_pur_005_09_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        val (old, draft) = UUID.randomUUID() to UUID.randomUUID()
        val oldRound = UUID.randomUUID()
        val (buyer, reviewer, manager) = Triple(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
        val (region, branch, supplier) = Triple(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The rows as the schema before R3 held them: a level-2 order pending review with a two-step round.
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            // The supplier and the branch the orders name: a later UPDATE of an order checks its foreign keys again.
            connection.run(
                "INSERT INTO region (id, tenant_id, code, name, active) VALUES ('$region', '$tenant', '01', 'Región', true)",
            )
            connection.run(
                "INSERT INTO branch (id, tenant_id, region_id, region_code, code, name, active) " +
                    "VALUES ('$branch', '$tenant', '$region', '01', '0101', 'Sucursal', true)",
            )
            connection.run(
                "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
                    "isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type, created_by, updated_by) " +
                    "VALUES ('$supplier', '$tenant', 'PRV-2026-000001', 'ACTIVO', '${UUID.randomUUID()}', 'Proveedor, S.A.', '1001', " +
                    "'UTILIDADES', 'GENERAL_12', 'NO_APLICA', 'INVENTARIO', 'GTQ', 'CHEQUE', 'MONETARIA', '$buyer', '$buyer')",
            )
            connection.order(tenant, old, "OC-2026-000001", "PENDIENTE_REVISION", oldRound, buyer, supplier, branch)
            connection.order(tenant, draft, "OC-2026-000002", "BORRADOR", null, buyer, supplier, branch)
            connection.run(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                    "VALUES ('$oldRound', '$tenant', 'PURCHASE_ORDER', '$old', 1, now(), 2)",
            )
            connection.step(tenant, oldRound, "SUBMIT", buyer)
            connection.commit()
        }

        PostgresTestContainer.migrate(url)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            // The old round, through every guard: validated, then authorised.
            connection.step(tenant, oldRound, "VALIDATE", reviewer)
            connection.run("UPDATE purchase_order SET status = 'PENDIENTE_AUTORIZACION', version = version + 1 WHERE id = '$old'")
            connection.step(tenant, oldRound, "APPROVE", manager)
            connection.run("UPDATE purchase_order SET status = 'APROBADA', version = version + 1 WHERE id = '$old'")
            // A level-2 draft submitted now: the purchasing trigger gives its round one step.
            connection.run(
                "INSERT INTO approval_round (tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$tenant', 'PURCHASE_ORDER', '$draft', 1, now())",
            )
            connection.commit()
            assertEquals(
                listOf("APROBADA:2:APPROVED", "BORRADOR:1:OPEN"),
                connection.strings(
                    "SELECT o.status || ':' || r.step_count || ':' || r.status FROM purchase_order o " +
                        "JOIN approval_round r ON r.subject_id = o.id ORDER BY o.number",
                ),
            )
        }
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
        }

    private fun Connection.order(
        tenant: UUID,
        id: UUID,
        number: String,
        status: String,
        round: UUID?,
        creator: UUID,
        supplier: UUID,
        branch: UUID,
    ) {
        run(
            "INSERT INTO purchase_order (id, tenant_id, number, order_date, required_date, supplier_id, branch_id, status, total, " +
                "line_count, current_round_id, created_by, updated_by) VALUES ('$id', '$tenant', '$number', '2026-12-01', " +
                "'2026-12-01', '$supplier', '$branch', '$status', 1000000, 1, " +
                (round?.let { "'$it'" } ?: "NULL") + ", '$creator', '$creator')",
        )
        run(
            "INSERT INTO purchase_order_line (tenant_id, order_id, line_no, kind, description, quantity, unit_price) " +
                "VALUES ('$tenant', '$id', 1, 'GASTO', 'Servicio', 1000, 1000000)",
        )
    }

    private fun Connection.step(
        tenant: UUID,
        round: UUID,
        kind: String,
        actor: UUID,
    ) = run(
        "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$tenant', '$round', '$kind', '$actor', now())",
    )

    private companion object {
        const val BEFORE = "20261207233000"
    }
}
