package com.bbacore.inventory.inv

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** The company's light rules, read once (BR-INV-027): resolve an item's rule from its node chain, and the band of a margin. */
internal class LightRules(
    private val root: LightBands?,
    private val byNode: Map<UUID, LightBands>,
) {
    /** The rule of the nearest node in [chain] (the item's node first, then its ancestors) with a rule, else the root's, else 2 000/3 000. */
    fun ruleFor(chain: List<UUID?>): EffectiveLightRule {
        chain.filterNotNull().forEach { node ->
            byNode[node]?.let { return EffectiveLightRule(it.startBp, it.endBp, LightRuleSource.NODE, node) }
        }
        return root?.let { EffectiveLightRule(it.startBp, it.endBp, LightRuleSource.ROOT, null) } ?: DEFAULT_RULE
    }

    companion object {
        val DEFAULT_RULE = EffectiveLightRule(2000, 3000, LightRuleSource.DEFAULT, null)

        /** Red below the start, yellow from the start to below the end, green from the end (BR-INV-027). */
        fun light(
            marginBp: Long,
            rule: EffectiveLightRule,
        ): MarginLight =
            when {
                marginBp < rule.startBp -> MarginLight.RED
                marginBp < rule.endBp -> MarginLight.YELLOW
                else -> MarginLight.GREEN
            }
    }
}

/**
 * UC-INV-029, UC-INV-040 and UC-INV-043 (BR-INV-027): the margin-light rules of the company and of the catalogue's nodes, and their history.
 * Plain SQL with a lock and a conditional update, as the price settings: the rule's row `FOR UPDATE`, a first rule inserted
 * `ON CONFLICT DO NOTHING` (a lost race answers 412), and each change writes its history row in the same transaction.
 */
@Service
internal class MarginLightService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val actors: ActorDirectory,
    private val clock: Clock,
) {
    private class Stored(
        val id: UUID,
        val bands: LightBands,
        val version: Long,
    )

    /** Every rule of the company, for the price list and the batches. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun rules(): LightRules {
        var root: LightBands? = null
        val nodes = mutableMapOf<UUID, LightBands>()
        jdbc
            .sql("SELECT node_id, start_bp, end_bp FROM margin_light_rule WHERE tenant_id = :tenant ORDER BY node_id NULLS FIRST")
            .param("tenant", TenantContext.require())
            .query { rs, _ ->
                val bands = LightBands(rs.getInt("start_bp"), rs.getInt("end_bp"))
                val node = rs.getObject("node_id", UUID::class.java)
                if (node == null) root = bands else nodes[node] = bands
            }.list()
        return LightRules(root, nodes)
    }

    // ---- UC-INV-029 ------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(): LightRulesResponse {
        val tenant = TenantContext.require()

        class OwnRow(
            val node: UUID?,
            val startBp: Int,
            val endBp: Int,
            val version: Long,
            val updatedAt: java.time.Instant,
            val updatedBy: UUID,
        )
        val own =
            jdbc
                .sql(
                    "SELECT node_id, start_bp, end_bp, version, updated_at, updated_by FROM margin_light_rule " +
                        "WHERE tenant_id = :tenant ORDER BY node_id NULLS FIRST",
                ).param("tenant", tenant)
                .query { rs, _ ->
                    OwnRow(
                        rs.getObject("node_id", UUID::class.java),
                        rs.getInt("start_bp"),
                        rs.getInt("end_bp"),
                        rs.getLong("version"),
                        checkNotNull(rs.instantOrNull("updated_at")),
                        rs.getObject("updated_by", UUID::class.java),
                    )
                }.list()
        val nodes =
            jdbc
                .sql(
                    "SELECT id, code, name, path, level, parent_id, active FROM item_class WHERE tenant_id = :tenant ORDER BY path, id",
                ).param("tenant", tenant)
                .query { rs, _ ->
                    LightRuleNode(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("path"),
                        rs.getInt("level"),
                        rs.getObject("parent_id", UUID::class.java),
                        rs.getBoolean("active"),
                    )
                }.list()

        class ChangeRow(
            val change: LightRuleChange,
            val nodeId: UUID?,
        )
        val changes =
            jdbc
                .sql(
                    "SELECT id, node_id, before_start_bp, before_end_bp, after_start_bp, after_end_bp, reason, changed_by, changed_at " +
                        "FROM margin_light_rule_change WHERE tenant_id = :tenant ORDER BY changed_at DESC, id DESC LIMIT :limit",
                ).param("tenant", tenant)
                .param("limit", HISTORY)
                .query { rs, _ ->
                    fun bands(prefix: String): LightBands? =
                        (rs.getObject("${prefix}_start_bp") as Number?)?.let {
                            LightBands(it.toInt(), rs.getInt("${prefix}_end_bp"))
                        }
                    ChangeRow(
                        LightRuleChange(
                            id = rs.getObject("id", UUID::class.java),
                            node = null,
                            before = bands("before"),
                            after = bands("after"),
                            reason = rs.getString("reason"),
                            changedBy = PersonRef(rs.getObject("changed_by", UUID::class.java), null),
                            changedAt = checkNotNull(rs.instantOrNull("changed_at")),
                        ),
                        rs.getObject("node_id", UUID::class.java),
                    )
                }.list()
        val names = actors.namesOf((own.map { it.updatedBy } + changes.map { it.change.changedBy.id }).distinct())

        fun person(id: UUID) = PersonRef(id, names[id])

        val ownByNode = own.filter { it.node != null }.associateBy { checkNotNull(it.node) }
        val rootRow = own.firstOrNull { it.node == null }
        val rules =
            LightRules(
                rootRow?.let { LightBands(it.startBp, it.endBp) },
                ownByNode.mapValues { LightBands(it.value.startBp, it.value.endBp) },
            )
        val byId = nodes.associateBy { it.id }

        fun chain(node: LightRuleNode): List<UUID> {
            val ids = mutableListOf(node.id)
            var parent = node.parentId
            while (parent != null) {
                ids += parent
                parent = byId[parent]?.parentId
            }
            return ids
        }

        fun ownRule(row: OwnRow?) = row?.let { OwnLightRule(it.startBp, it.endBp, it.version, it.updatedAt, person(it.updatedBy)) }
        return LightRulesResponse(
            root = ownRule(rootRow),
            rootEffective = rules.ruleFor(emptyList()),
            nodes = nodes.map { LightRuleNodeItem(it, ownRule(ownByNode[it.id]), rules.ruleFor(chain(it))) },
            history =
                changes.map { row ->
                    row.change.copy(node = row.nodeId?.let { byId[it] }, changedBy = person(row.change.changedBy.id))
                },
        )
    }

    // ---- UC-INV-040 ------------------------------------------------------------------------------------------------------------

    /** Sets the rule of [nodeId] (null: the company's) to [bands]; `If-Match` [expectedVersion], 0 when it has none. */
    @Transactional
    fun set(
        nodeId: UUID?,
        expectedVersion: Long,
        bands: LightBands,
        reason: String,
        session: CurrentSession,
    ): LightRuleResponse {
        val node = nodeId?.let { node(it) ?: throw notFound() } // E1
        val stored = lock(nodeId)
        val version = stored?.version ?: 0
        if (version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to version)) // E3
        if (stored?.bands == bands) return LightRuleResponse(nodeId, bands.startBp, bands.endBp, version) // A1
        val now = clock.instant()
        val tenant = TenantContext.require()
        if (stored == null) {
            val inserted =
                jdbc
                    .sql(
                        "INSERT INTO margin_light_rule (id, tenant_id, node_id, start_bp, end_bp, created_at, created_by, updated_at, " +
                            "updated_by) VALUES (:id, :tenant, :node, :start, :end, :now, :user, :now, :user) ON CONFLICT DO NOTHING",
                    ).param("id", UuidV7.generate(now))
                    .param("tenant", tenant)
                    .param("node", nodeId)
                    .param("start", bands.startBp)
                    .param("end", bands.endBp)
                    .param("now", now.toSqlTimestamp())
                    .param("user", session.userId)
                    .update()
            if (inserted == 0) {
                throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to (read(nodeId)?.version ?: 0)))
            }
        } else {
            jdbc
                .sql(
                    "UPDATE margin_light_rule SET start_bp = :start, end_bp = :end, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("start", bands.startBp)
                .param("end", bands.endBp)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", stored.id)
                .param("version", stored.version)
                .update()
                .also { check(it == 1) { "the row was locked, so the conditional update must find it" } }
        }
        record(nodeId, stored?.bands, bands, reason, session, now)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "margin_light_rule.update",
                entityType = ENTITY,
                entityId = nodeId ?: tenant,
                before = mapOf("node" to node?.path, "rule" to stored?.bands?.asMap()),
                after = mapOf("node" to node?.path, "rule" to bands.asMap(), "reason" to reason),
            ),
        )
        val after = checkNotNull(read(nodeId))
        return LightRuleResponse(nodeId, after.bands.startBp, after.bands.endBp, after.version)
    }

    /** UC-INV-043: clears the rule of [nodeId] (null: the company's): its items follow the rule above ("Usar regla superior"). */
    @Transactional
    fun clear(
        nodeId: UUID?,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ) {
        val node = nodeId?.let { node(it) ?: throw notFound() } // E1
        val stored = lock(nodeId)
        val version = stored?.version ?: 0
        if (version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to version)) // E3
        if (stored == null) return // A2: nothing to clear
        val now = clock.instant()
        val tenant = TenantContext.require()
        jdbc
            .sql("DELETE FROM margin_light_rule WHERE tenant_id = :tenant AND id = :id AND version = :version")
            .param("tenant", tenant)
            .param("id", stored.id)
            .param("version", stored.version)
            .update()
            .also { check(it == 1) { "the row was locked, so the conditional delete must find it" } }
        record(nodeId, stored.bands, null, reason, session, now)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "margin_light_rule.clear",
                entityType = ENTITY,
                entityId = nodeId ?: tenant,
                before = mapOf("node" to node?.path, "rule" to stored.bands.asMap()),
                after = mapOf("node" to node?.path, "rule" to null, "reason" to reason),
            ),
        )
    }

    private fun record(
        nodeId: UUID?,
        before: LightBands?,
        after: LightBands?,
        reason: String,
        session: CurrentSession,
        now: java.time.Instant,
    ) {
        jdbc
            .sql(
                "INSERT INTO margin_light_rule_change (id, tenant_id, node_id, before_start_bp, before_end_bp, after_start_bp, " +
                    "after_end_bp, reason, changed_by, changed_at) VALUES (:id, :tenant, :node, :bs, :be, :as, :ae, :reason, :user, :now)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("node", nodeId)
            .param("bs", before?.startBp)
            .param("be", before?.endBp)
            .param("as", after?.startBp)
            .param("ae", after?.endBp)
            .param("reason", reason)
            .param("user", session.userId)
            .param("now", now.toSqlTimestamp())
            .update()
    }

    private fun node(id: UUID): LightRuleNode? =
        jdbc
            .sql("SELECT id, code, name, path, level, parent_id, active FROM item_class WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                LightRuleNode(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("path"),
                    rs.getInt("level"),
                    rs.getObject("parent_id", UUID::class.java),
                    rs.getBoolean("active"),
                )
            }.optional()
            .orElse(null)

    private fun lock(nodeId: UUID?): Stored? = read(nodeId, " FOR UPDATE")

    private fun read(
        nodeId: UUID?,
        lock: String = "",
    ): Stored? =
        jdbc
            .sql(
                "SELECT id, start_bp, end_bp, version FROM margin_light_rule WHERE tenant_id = :tenant AND " +
                    (if (nodeId == null) "node_id IS NULL" else "node_id = :node") + lock,
            ).param("tenant", TenantContext.require())
            .apply { if (nodeId != null) param("node", nodeId) }
            .query {
                rs,
                _,
                ->
                Stored(rs.getObject("id", UUID::class.java), LightBands(rs.getInt("start_bp"), rs.getInt("end_bp")), rs.getLong("version"))
            }.optional()
            .orElse(null)

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun LightBands.asMap() = mapOf("startBp" to startBp, "endBp" to endBp)

    companion object {
        const val ENTITY = "margin_light_rule"
        const val HISTORY = 100
    }
}
