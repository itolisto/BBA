package com.bbacore.audit

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import java.io.File
import java.util.UUID

/**
 * The plans UC-AUD-001's list gets at three years of a busy company (db/CLAUDE.md, "Indexes"): 600 000 events, 0.5% WARNING and
 * 0.05% CRITICAL, 40 users and the system, 20 000 records, next to 20 small companies. Parallel workers are off, as under load.
 * The plans are asserted, so an index that stops serving its filter fails here; they and their times go to
 * `build/audit-index-plans.txt` for the use case's evidence. A volume test: it runs with `-PvolumeTests` (`verify.sh --full`).
 */
@Tag("volume")
class AuditIndexPlanTest : AbstractApiTest() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    /** [count] events for [tenant] over three years, written as the owner in one statement. */
    private fun load(
        tenant: UUID,
        count: Int,
        actors: List<UUID>,
    ) {
        TestTenants.asOwner(tenant) { connection ->
            connection
                .prepareStatement(
                    """
                    INSERT INTO audit_event (tenant_id, occurred_at, severity, actor_type, actor_id, action, entity_type, entity_id)
                    SELECT ?, timestamptz '2024-01-01' + (g * interval '3 years') / ?,
                           CASE WHEN g % 2000 = 0 THEN 'CRITICAL' WHEN g % 200 = 0 THEN 'WARNING' ELSE 'INFO' END,
                           CASE WHEN g % 5 = 0 THEN 'SYSTEM' ELSE 'USER' END,
                           CASE WHEN g % 5 = 0 THEN NULL ELSE (?::uuid[])[1 + g % cardinality(?::uuid[])] END,
                           (ARRAY['journal.post','journal.void','account.update','auth.sign_in','auth.sign_out','user.update',
                                  'auth.sign_in_failed','account.create'])[1 + g % 8],
                           (ARRAY['journal_entry','account','auth_session','app_user'])[1 + g % 4],
                           (md5((g % 20000)::text))::uuid
                    FROM generate_series(1, ?) g
                    """.trimIndent(),
                ).use {
                    val array = connection.createArrayOf("uuid", actors.toTypedArray())
                    it.setObject(1, tenant)
                    it.setInt(2, count)
                    it.setArray(3, array)
                    it.setArray(4, array)
                    it.setInt(5, count)
                    it.executeUpdate()
                }
            // A rare action: 36 period closes over the three years.
            connection
                .prepareStatement(
                    "INSERT INTO audit_event (tenant_id, occurred_at, severity, actor_type, action, entity_type, entity_id) " +
                        "SELECT ?, timestamptz '2024-01-31' + g * interval '1 month', 'CRITICAL', 'SYSTEM', 'period.close', " +
                        "'accounting_period', gen_random_uuid() FROM generate_series(0, 35) g",
                ).use {
                    it.setObject(1, tenant)
                    it.executeUpdate()
                }
        }
    }

    private fun plan(
        tenant: UUID,
        title: String,
        where: String,
        report: StringBuilder,
        vararg parameters: Pair<String, Any?>,
        direction: String = "DESC",
        limit: Int = 51,
    ): Pair<String, Double> {
        val sql =
            "SELECT e.id, e.occurred_at, e.severity, e.actor_type, e.actor_id, e.action, e.entity_type, e.entity_id, " +
                "e.before::text, e.after::text FROM audit_event e WHERE e.tenant_id = :tenant $where " +
                "ORDER BY e.occurred_at $direction, e.id $direction LIMIT $limit"
        val text =
            tenantTransaction.execute(tenant) {
                jdbc.sql("SET LOCAL max_parallel_workers_per_gather = 0").update()
                repeat(2) {
                    var warm = jdbc.sql("EXPLAIN (ANALYZE) $sql").param("tenant", tenant)
                    parameters.forEach { (name, value) -> warm = warm.param(name, value) }
                    warm.query(String::class.java).list()
                }
                var statement = jdbc.sql("EXPLAIN (ANALYZE, BUFFERS) $sql").param("tenant", tenant)
                parameters.forEach { (name, value) -> statement = statement.param(name, value) }
                statement.query(String::class.java).list().joinToString("\n")
            }
        val ms = Regex("Execution Time: ([0-9.]+) ms").find(text)!!.groupValues[1].toDouble()
        report.append("-- $title: $ms ms\n-- $sql\n").append(text.lines().joinToString("\n") { "--   $it" }).append("\n\n")
        return text to ms
    }

    @Test
    fun `each filter of the audit log is served by its index at three years of a busy company`() {
        val busy = TestTenants.create()
        val actors = (1..40).map { UUID.randomUUID() }
        load(busy, EVENTS, actors)
        repeat(20) { load(TestTenants.create(), SMALL, actors.take(5)) }
        PostgresTestContainer.ownerConnection().use { it.createStatement().use { s -> s.execute("ANALYZE audit_event") } }
        val report = StringBuilder("-- AuditIndexPlanTest: $EVENTS events in the busy company, 20 x $SMALL beside it\n\n")

        val (first, firstMs) = plan(busy, "newest first, no filter", "", report)
        assertTrue("audit_event_tenant_occurred_idx" in first && "Seq Scan" !in first, first)
        val (critical, criticalMs) =
            plan(busy, "severity CRITICAL", "AND e.severity <> 'INFO' AND e.severity IN (:sev)", report, "sev" to listOf("CRITICAL"))
        assertTrue("audit_event_tenant_notable_idx" in critical && "Seq Scan" !in critical, critical)
        val (actor, actorMs) = plan(busy, "one user", "AND e.actor_id = :actor", report, "actor" to actors[7])
        assertTrue("audit_event_tenant_actor_idx" in actor && "Seq Scan" !in actor, actor)
        val (entity, entityMs) =
            plan(
                busy,
                "one record",
                "AND e.entity_type = :type AND e.entity_id = :entity",
                report,
                "type" to "account",
                "entity" to
                    tenantTransaction.execute(busy) {
                        jdbc
                            .sql(
                                "SELECT entity_id FROM audit_event WHERE tenant_id = :t AND entity_type = 'account' LIMIT 1",
                            ).param("t", busy)
                            .query(UUID::class.java)
                            .single()
                    },
            )
        assertTrue("audit_event_tenant_entity_idx" in entity && "Seq Scan" !in entity, entity)
        val (action, actionMs) =
            plan(
                busy,
                "a rare action",
                "AND e.action IN (:actions)",
                report,
                "actions" to listOf("period.close"),
            )
        assertTrue("audit_event_tenant_action_idx" in action && "Seq Scan" !in action, action)

        // Pages after the first, both directions: the keyset must be an index condition, not a filter.
        val middle =
            tenantTransaction.execute(busy) {
                jdbc
                    .sql(
                        "SELECT occurred_at, id FROM audit_event WHERE tenant_id = :t ORDER BY occurred_at DESC, id DESC OFFSET 300000 LIMIT 1",
                    ).param("t", busy)
                    .query { r, _ ->
                        r.getObject("occurred_at", java.time.OffsetDateTime::class.java) to
                            r.getObject("id", UUID::class.java)
                    }.single()
            }
        val keysetDesc = "AND (e.occurred_at, e.id) < (:at, :id)"
        val keysetAsc = "AND (e.occurred_at, e.id) > (:at, :id)"
        val (pageDesc, pageDescMs) = plan(busy, "page 2 newest first", keysetDesc, report, "at" to middle.first, "id" to middle.second)
        assertTrue(Regex("Index Cond: .*occurred_at").containsMatchIn(pageDesc) && "Seq Scan" !in pageDesc, pageDesc)
        val (pageAsc, pageAscMs) =
            plan(busy, "page 2 oldest first", keysetAsc, report, "at" to middle.first, "id" to middle.second, direction = "ASC")
        assertTrue(Regex("Index Cond: .*occurred_at").containsMatchIn(pageAsc) && "Seq Scan" !in pageAsc, pageAsc)
        val (_, actorPage2Ms) =
            plan(
                busy,
                "one user, page 2",
                "AND e.actor_id = :actor $keysetDesc",
                report,
                "actor" to actors[7],
                "at" to middle.first,
                "id" to middle.second,
            )

        // Combinations, the riskiest being one that matches nothing: a user who never did the action.
        val (_, neverMs) =
            plan(
                busy,
                "a user and an action they never did",
                "AND e.actor_id = :actor AND e.action IN (:actions)",
                report,
                "actor" to actors[7],
                "actions" to listOf("period.close"),
            )
        // In the load, user 7 only ever does the eighth action, so a common action finds nothing for them.
        val (neverCommon, neverCommonMs) =
            plan(
                busy,
                "a user and a common action they never did",
                "AND e.actor_id = :actor AND e.action IN (:actions)",
                report,
                "actor" to actors[7],
                "actions" to listOf("journal.post"),
            )
        assertTrue(neverCommonMs < BUDGET_MS, "a user and a common action they never did took $neverCommonMs ms:\n$neverCommon")
        val (_, actorCriticalMs) =
            plan(
                busy,
                "a user and CRITICAL",
                "AND e.severity <> 'INFO' AND e.severity IN (:sev) AND e.actor_id = :actor",
                report,
                "sev" to listOf("CRITICAL"),
                "actor" to actors[7],
            )
        val (_, twoRareMs) =
            plan(
                busy,
                "two rare actions",
                "AND e.action IN (:actions)",
                report,
                "actions" to listOf("period.close", "period.reopen"),
            )
        val (_, twoCommonMs) =
            plan(
                busy,
                "two common actions",
                "AND e.action IN (:actions)",
                report,
                "actions" to listOf("journal.post", "journal.void"),
            )
        val (_, typeMs) = plan(busy, "a record type alone", "AND e.entity_type = :type", report, "type" to "account")
        val range = "AND e.occurred_at >= :from AND e.occurred_at < :to"
        val from = java.time.OffsetDateTime.parse("2025-03-01T06:00:00Z")
        val to = java.time.OffsetDateTime.parse("2025-04-01T06:00:00Z")
        val (_, rangeActorMs) =
            plan(
                busy,
                "a month and a user",
                "$range AND e.actor_id = :actor",
                report,
                "from" to from,
                "to" to to,
                "actor" to actors[7],
            )
        val (_, rangeActionMs) =
            plan(
                busy,
                "a month and a rare action",
                "$range AND e.action IN (:actions)",
                report,
                "from" to from,
                "to" to to,
                "actions" to listOf("period.close"),
            )
        val (_, rangeCriticalMs) =
            plan(
                busy,
                "a month and CRITICAL",
                "$range AND e.severity <> 'INFO' AND e.severity IN (:sev)",
                report,
                "from" to from,
                "to" to to,
                "sev" to listOf("CRITICAL"),
            )

        // UC-AUD-003: the export reads a year to its bound (50 000 events and one more), with no other filter: the busy company's
        // worst file. It walks the same index and stops at the bound; its time is recorded and held to a loose budget.
        val yearFrom = java.time.OffsetDateTime.parse("2025-01-01T06:00:00Z")
        val yearTo = java.time.OffsetDateTime.parse("2026-01-01T06:00:00Z")
        val (export, exportMs) =
            plan(busy, "export: a year to the bound, no filter", range, report, "from" to yearFrom, "to" to yearTo, limit = 50_001)
        assertTrue("audit_event_tenant_occurred_idx" in export && "Seq Scan" !in export && "Sort Method" !in export, export)
        assertTrue(exportMs < EXPORT_BUDGET_MS, "the export's read took $exportMs ms:\n$export")
        println("audit export read: $exportMs ms")

        File("build/audit-index-plans.txt").writeText(report.toString())
        println(
            "audit combos: neverCommon=$neverCommonMs pageDesc=$pageDescMs pageAsc=$pageAscMs actorPage2=$actorPage2Ms never=$neverMs " +
                "actorCritical=$actorCriticalMs twoRare=$twoRareMs twoCommon=$twoCommonMs type=$typeMs rangeActor=$rangeActorMs rangeAction=$rangeActionMs rangeCritical=$rangeCriticalMs",
        )
        val times = listOf("first" to firstMs, "critical" to criticalMs, "actor" to actorMs, "entity" to entityMs, "action" to actionMs)
        for ((name, ms) in times) {
            assertTrue(ms < BUDGET_MS, "$name took $ms ms")
        }
        println("audit plans: first=$firstMs critical=$criticalMs actor=$actorMs entity=$entityMs rare-action=$actionMs")
    }

    private companion object {
        const val EVENTS = 600_000
        const val SMALL = 2_000

        /** A fifth of the 60 ms budget (db/CLAUDE.md, "Counters", rule 3, used here for a page). */
        const val BUDGET_MS = 12.0

        /** The export's read of 50 001 rows (UC-AUD-003): a file a person asks for now and then, not a page. */
        const val EXPORT_BUDGET_MS = 1000.0
    }
}
