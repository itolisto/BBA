package com.bbacore.sales.sal

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.util.UUID

/**
 * TC-SAL-003-94 (V270 build, track T-AR slice A1, decision B4): the migration `sal_sale_store_credit` writes a plan for every live
 * credit sale of a SOCIO that exists before it, split by its lines' top-level item class, and for no other sale; it restores FORCE
 * ROW LEVEL SECURITY on the five tables it lifts it from and leaves the new table's guard enabled. On a scratch database migrated to
 * the version before; the rows are written with the triggers off, so only the columns' own checks stand.
 */
class StoreCreditPlanMigrationTest {
    @Test
    fun `TC-SAL-003-94 the backfill of the plans of the credit sales that exist`() {
        val url = PostgresTestContainer.scratchDatabase("bba_sal_003_94_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        val user = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { c ->
            c.autoCommit = false
            c.run("SET LOCAL session_replication_role = replica")
            c.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Uno')")
            val socio = customer(c, tenant, "SOCIO")
            val institutional = customer(c, tenant, "INSTITUCIONAL")
            val ab = itemClass(c, tenant, "AB")
            val so = itemClass(c, tenant, "SO")
            val abProduct = product(c, tenant, ab)
            val soProduct = product(c, tenant, so)
            val otherProduct = product(c, tenant, null)
            // 1: a SOCIO credit sale of Abarrotes Q100.00, Souvenirs Q40.00 and other Q20.00; 2: a voided one; 3: a cash one;
            // 4: an institutional credit sale; 5: a SOCIO credit sale on the last day of a month.
            val first = sale(c, tenant, 1, socio, "CREDITO", "EMITIDA", "2026-12-20", 16_000)
            line(c, tenant, first, 1, abProduct, 10_000)
            line(c, tenant, first, 2, soProduct, 4_000)
            line(c, tenant, first, 3, otherProduct, 2_000)
            line(c, tenant, sale(c, tenant, 2, socio, "CREDITO", "ANULADA", "2026-12-20", 1_000), 1, abProduct, 1_000)
            line(c, tenant, sale(c, tenant, 3, socio, "CONTADO", "EMITIDA", "2026-12-20", 1_000), 1, abProduct, 1_000)
            line(c, tenant, sale(c, tenant, 4, institutional, "CREDITO", "EMITIDA", "2026-12-20", 1_000), 1, abProduct, 1_000)
            line(c, tenant, sale(c, tenant, 5, socio, "CREDITO", "EMITIDA", "2026-12-31", 3_000), 1, soProduct, 3_000)
            c.commit()
        }

        PostgresTestContainer.migrate(url)

        PostgresTestContainer.superuserConnection(url).use { c ->
            assertEquals(
                listOf("VTA-2026-000001:10000:4000:2000:2027-01-01", "VTA-2026-000005:0:3000:0:2027-01-01"),
                c.strings(
                    "SELECT s.number || ':' || q.groceries || ':' || q.souvenirs || ':' || q.other || ':' || q.first_month " +
                        "FROM sale_store_credit q JOIN sale s ON s.id = q.sale_id ORDER BY s.number",
                ),
            )
            assertEquals(
                listOf("t:t:t:t:t:t"),
                c
                    .strings(
                        "SELECT string_agg(relforcerowsecurity::text, ':' ORDER BY relname) FROM pg_class " +
                            "WHERE relname IN ('sale', 'sale_line', 'customer', 'product', 'item_class', 'sale_store_credit')",
                    ).map { it.replace("true", "t") },
                "FORCE restored on the five tables and on the new one",
            )
            assertEquals(
                listOf("O"),
                c.strings("SELECT tgenabled::text FROM pg_trigger WHERE tgname = 'sale_store_credit_guard_tg'"),
                "the guard enabled",
            )
            assertEquals(
                listOf("0"),
                c.strings(
                    "SELECT count(*)::text FROM sale_store_credit WHERE matrix_id IS NOT NULL OR instalments IS NOT NULL OR turn IS NOT NULL",
                ),
                "every backfilled plan is pending",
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

    /** A row of [table]: every column that is NOT NULL, has no default and is not generated gets [values] or a dummy of its type. */
    private fun Connection.insert(
        table: String,
        values: Map<String, String>,
    ): UUID {
        val columns =
            createStatement().use { st ->
                st
                    .executeQuery(
                        "SELECT column_name, data_type FROM information_schema.columns WHERE table_name = '$table' " +
                            "AND is_generated = 'NEVER' AND (is_nullable = 'NO' AND column_default IS NULL) ORDER BY ordinal_position",
                    ).use { rows -> buildList { while (rows.next()) add(rows.getString(1) to rows.getString(2)) } }
            }
        val all = linkedMapOf<String, String>()
        for ((name, type) in columns) {
            all[name] =
                values[name] ?: when (type) {
                    "uuid" -> "'${UUID.randomUUID()}'"
                    "text" -> "'x'"
                    "boolean" -> "false"
                    "date" -> "DATE '2026-12-01'"
                    "timestamp with time zone" -> "now()"
                    else -> "1"
                }
        }
        for ((name, value) in values) all.putIfAbsent(name, value)
        run("INSERT INTO $table (${all.keys.joinToString()}) VALUES (${all.values.joinToString()})")
        return UUID.fromString(all["id"]?.trim('\'') ?: ZERO)
    }

    private fun customer(
        c: Connection,
        tenant: UUID,
        segment: String,
    ): UUID {
        val id = UUID.randomUUID()
        c.insert(
            "customer",
            mapOf(
                "id" to "'$id'",
                "tenant_id" to "'$tenant'",
                "segment" to "'$segment'",
                "code" to "'CLI-2026-${(100000..999999).random()}'",
                "nit" to "'${(100000..999999).random()}'",
                "customer_type" to "'EMPRESA'",
                "status" to "'ACTIVO'",
                "current_round_id" to "'${UUID.randomUUID()}'",
            ),
        )
        return id
    }

    private fun itemClass(
        c: Connection,
        tenant: UUID,
        code: String,
    ): UUID {
        val id = UUID.randomUUID()
        c.insert("item_class", mapOf("id" to "'$id'", "tenant_id" to "'$tenant'", "code" to "'$code'", "level" to "1", "path" to "'$code'"))
        return id
    }

    private fun product(
        c: Connection,
        tenant: UUID,
        klass: UUID?,
    ): UUID {
        val id = UUID.randomUUID()
        c.insert(
            "product",
            mapOf(
                "id" to "'$id'",
                "tenant_id" to "'$tenant'",
                "code" to "'P-${(100000..999999).random()}'",
                "kind" to "'SERVICIO'",
                "purchasable" to "false",
                "consumable" to "false",
            ) +
                (klass?.let { mapOf("class_id" to "'$it'") } ?: emptyMap()),
        )
        return id
    }

    private fun sale(
        c: Connection,
        tenant: UUID,
        n: Int,
        customer: UUID,
        condition: String,
        status: String,
        date: String,
        total: Long,
    ): UUID {
        val id = UUID.randomUUID()
        c.insert(
            "sale",
            mapOf(
                "id" to "'$id'",
                "tenant_id" to "'$tenant'",
                "number" to "'VTA-2026-${"%06d".format(n)}'",
                "customer_id" to "'$customer'",
                "receiver_nit" to "'1234567'",
                "receiver_id_kind" to "'NIT'",
                "sale_date" to "DATE '$date'",
                "due_date" to "DATE '$date'",
                "stock_date" to "DATE '$date'",
                "condition" to "'$condition'",
                "status" to "'$status'",
                "total" to "$total",
                "subtotal" to "$total",
                "discount" to "0",
                "base_total" to "$total",
                "vat_total" to "0",
                "goods_base" to "0",
                "services_base" to "$total",
                "line_count" to "1",
            ) +
                (if (condition == "CONTADO") mapOf("received_in" to "'CASH'") else emptyMap()) +
                // A void: the worker's rejection, which needs no person.
                (
                    if (status ==
                        "ANULADA"
                    ) {
                        mapOf("fel_status" to "'RECHAZADO'", "fel_reject_code" to "'X'", "voided_at" to "now()")
                    } else {
                        emptyMap()
                    }
                ),
        )
        return id
    }

    private fun line(
        c: Connection,
        tenant: UUID,
        sale: UUID,
        no: Int,
        product: UUID,
        amount: Long,
    ) {
        c.insert(
            "sale_line",
            mapOf(
                "tenant_id" to "'$tenant'",
                "sale_id" to "'$sale'",
                "line_no" to "$no",
                "product_id" to "'$product'",
                "product_kind" to "'SERVICIO'",
                "quantity" to "1000",
                "list_price" to "$amount",
                "unit_price" to "$amount",
                "discount" to "0",
                "base" to "${amount * 100 / 112}",
                "vat" to "${amount - amount * 100 / 112}",
            ),
        )
    }

    private companion object {
        const val BEFORE = "20261214400000"
        const val ZERO = "00000000-0000-0000-0000-000000000000"
    }
}
