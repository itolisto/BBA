package com.bbacore.inventory.inv

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.AccountRef
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** UC-INV-012's filters. */
internal class ItemClassFilter(
    val text: String?,
    val levels: Set<Int> = emptySet(),
    val parentId: UUID? = null,
    val active: Boolean? = null,
)

/** The fields of a create (every one the body had) or of a change (only those sent); an id patch may clear the field. */
internal class ItemClassValues(
    val code: String? = null,
    val name: String? = null,
    val parentId: UUID? = null,
    val inventoryAccountId: Patch<UUID>? = null,
    val salesAccountId: Patch<UUID>? = null,
    val costAccountId: Patch<UUID>? = null,
    val businessLineId: Patch<UUID>? = null,
    val active: Boolean? = null,
) {
    /** True when the body names an account or the business line (a create) or sends one (a change). */
    val namesAccounts: Boolean get() = listOf(inventoryAccountId, salesAccountId, costAccountId, businessLineId).any { it != null }
}

/**
 * UC-INV-012..014: the item catalogue (BR-INV-014) and the accounts its nodes name (BR-INV-015). Plain SQL over `item_class`
 * (`V20261201140000__inv_item_class.sql`): the database sets a node's level and path and refuses what BR-INV-014 refuses, so this
 * class gives the answers with codes first. Lock order: a node under a parent locks the parent `FOR SHARE`; a change locks its
 * own row `FOR NO KEY UPDATE`, then (reactivation) the parent `FOR SHARE`; the accounts are locked shared in id order.
 */
@Service
internal class ItemClassService(
    private val jdbc: JdbcClient,
    private val rules: ItemAccountRules,
    private val accounts: Accounts,
    private val systemAccounts: SystemAccounts,
    private val dimensions: Dimensions,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val code: String,
        val name: String,
        val level: Int,
        val parentId: UUID?,
        val path: String,
        val active: Boolean,
        val own: Names,
        val parent: Names,
        val grandparent: Names,
        val childCount: Int,
        val productCount: Long,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID?,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    /** The four references a node holds. */
    private class Names(
        val inventory: UUID?,
        val sales: UUID?,
        val cost: UUID?,
        val businessLine: UUID?,
    ) {
        fun ids(): List<UUID> = listOfNotNull(inventory, sales, cost)
    }

    /** UC-INV-012: the nodes in path order with their own and effective accounts. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: ItemClassFilter,
    ): ListResponse<ItemClassResponse> {
        val (where, params) = where(filter)
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "path" -> "c.path"
                        "name" -> "c.name"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", c.id"
        val rows =
            jdbc
                .sql("SELECT $COLUMNS FROM item_class c $JOINS WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM item_class c WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val page = rows.take(request.size)
        return ListResponse(responses(page), PageInfo(size = request.size, hasNext = rows.size > request.size, total = total))
    }

    /** UC-INV-013. */
    @Transactional
    fun create(
        values: ItemClassValues,
        session: CurrentSession,
    ): ItemClassResponse {
        val code = checkNotNull(values.code)
        requireAccountPermission(values.namesAccounts, session)
        val errors = mutableListOf<FieldError>()
        var parentPath: String? = null
        if (values.parentId != null) {
            val parent = lockParent(values.parentId)
            when {
                parent == null -> errors += FieldError(PARENT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
                !parent.active -> errors += FieldError(PARENT_ID, FieldErrorCode.REFERENCE_INACTIVE)
                parent.level >= MAX_LEVEL -> errors += FieldError(PARENT_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
                else -> parentPath = parent.path
            }
        }
        if (errors.isEmpty() && pathTaken(if (parentPath == null) code else "$parentPath/$code")) {
            errors += FieldError(CODE, FieldErrorCode.NOT_UNIQUE)
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        rules.check(
            namesOf(
                values.inventoryAccountId?.value,
                values.salesAccountId?.value,
                values.costAccountId?.value,
                values.businessLineId?.value,
            ),
        )

        val now = clock.instant()
        val id = UuidV7.generate(now)
        try {
            jdbc
                .sql(
                    "INSERT INTO item_class (id, tenant_id, code, name, parent_id, inventory_account_id, sales_account_id, " +
                        "cost_account_id, business_line_id, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :code, " +
                        ":name, :parent, :inventory, :sales, :cost, :line, :now, :user, :now, :user)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("code", code)
                .param("name", values.name)
                .param("parent", values.parentId)
                .param("inventory", values.inventoryAccountId?.value)
                .param("sales", values.salesAccountId?.value)
                .param("cost", values.costAccountId?.value)
                .param("line", values.businessLineId?.value)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            // Two requests at once with one code: the unique (tenant_id, path) decides.
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(CODE, FieldErrorCode.NOT_UNIQUE)))
        }
        val created = checkNotNull(find(id, lock = false))
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "item_class.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "code" to code,
                        "name" to values.name,
                        "level" to created.level,
                        "parentId" to values.parentId,
                        "inventoryAccountId" to values.inventoryAccountId?.value,
                        "salesAccountId" to values.salesAccountId?.value,
                        "costAccountId" to values.costAccountId?.value,
                        "businessLineId" to values.businessLineId?.value,
                    ),
            ),
        )
        return checkNotNull(response(created))
    }

    /** UC-INV-014. [values] holds the fields the body sent. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        values: ItemClassValues,
        session: CurrentSession,
    ): ItemClassResponse {
        val row = find(id, lock = true) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        val before = mutableMapOf<String, Any?>()
        val after = mutableMapOf<String, Any?>()
        val sets = mutableListOf<String>()
        val params = mutableMapOf<String, Any?>()

        fun change(
            field: String,
            column: String,
            old: Any?,
            new: Any?,
        ) {
            if (old == new) return
            before[field] = old
            after[field] = new
            sets += "$column = :$column"
            params[column] = new
        }
        values.name?.let { change(NAME, "name", row.name, it) }
        values.active?.let { change(ACTIVE, "active", row.active, it) }
        val accountsBefore = accountChanges(values, row)
        accountsBefore.forEach { (field, c) -> change(field, c.column, c.old, c.new) }
        if (sets.isEmpty()) return checkNotNull(response(row)) // A1: nothing changes

        requireAccountPermission(accountsBefore.isNotEmpty(), session)
        if (values.active == false && row.active) {
            val children = activeChildren(row.id)
            if (children > 0) throw ApiException(InvErrorCode.INV_CLASS_HAS_ACTIVE_CHILDREN, mapOf("count" to children))
        }
        if (values.active == true && !row.active && row.parentId != null && lockParent(row.parentId)?.active != true) {
            throw ApiException(InvErrorCode.INV_CLASS_PARENT_INACTIVE)
        }
        if (accountsBefore.values.any { it.new != null }) {
            rules.check(
                namesOf(
                    accountsBefore[INVENTORY_ACCOUNT]?.new,
                    accountsBefore[SALES_ACCOUNT]?.new,
                    accountsBefore[COST_ACCOUNT]?.new,
                    accountsBefore[BUSINESS_LINE]?.new,
                ),
            )
        }
        val updated =
            jdbc
                .sql(
                    "UPDATE item_class SET ${(sets + listOf("updated_at = :updatedAt", "updated_by = :updatedBy", "version = version + 1"))
                        .joinToString()} WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(
                    params +
                        mapOf(
                            "updatedAt" to clock.instant().toSqlTimestamp(),
                            "updatedBy" to session.userId,
                            "tenant" to TenantContext.require(),
                            "id" to id,
                            "version" to row.version,
                        ),
                ).update()
        check(updated == 1) { "the node was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "item_class.update",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("code" to row.code) + before,
                after = mapOf("code" to row.code) + after,
            ),
        )
        return checkNotNull(response(checkNotNull(find(id, lock = false))))
    }

    // ---- reads ---------------------------------------------------------------------------------------------------------------

    private class AccountChange(
        val column: String,
        val old: UUID?,
        val new: UUID?,
    )

    /** The accounts and the business line the body changes: only a field sent whose value differs from the stored one. */
    private fun accountChanges(
        values: ItemClassValues,
        row: Row,
    ): Map<String, AccountChange> {
        val changes = linkedMapOf<String, AccountChange>()

        fun add(
            field: String,
            column: String,
            patch: Patch<UUID>?,
            old: UUID?,
        ) {
            if (patch != null && patch.value != old) changes[field] = AccountChange(column, old, patch.value)
        }
        add(INVENTORY_ACCOUNT, "inventory_account_id", values.inventoryAccountId, row.own.inventory)
        add(SALES_ACCOUNT, "sales_account_id", values.salesAccountId, row.own.sales)
        add(COST_ACCOUNT, "cost_account_id", values.costAccountId, row.own.cost)
        add(BUSINESS_LINE, "business_line_id", values.businessLineId, row.own.businessLine)
        return changes
    }

    private fun namesOf(
        inventory: UUID?,
        sales: UUID?,
        cost: UUID?,
        businessLine: UUID?,
    ) = ItemAccountNames(
        accounts =
            listOfNotNull(
                inventory?.let { ItemAccountKind.INVENTORY to it },
                sales?.let { ItemAccountKind.SALES to it },
                cost?.let { ItemAccountKind.COST to it },
            ).toMap(),
        businessLineId = businessLine,
    )

    private fun requireAccountPermission(
        needed: Boolean,
        session: CurrentSession,
    ) {
        if (needed && InvPermissions.ITEM_ACCOUNT_UPDATE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to InvPermissions.ITEM_ACCOUNT_UPDATE))
        }
    }

    private class Parent(
        val level: Int,
        val path: String,
        val active: Boolean,
    )

    /** The parent node, locked `FOR SHARE` until the end of the transaction (it cannot be deactivated meanwhile), or null. */
    private fun lockParent(id: UUID): Parent? =
        jdbc
            .sql("SELECT level, path, active FROM item_class WHERE tenant_id = :tenant AND id = :id FOR SHARE")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> Parent(rs.getInt("level"), rs.getString("path"), rs.getBoolean("active")) }
            .optional()
            .orElse(null)

    private fun pathTaken(path: String): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM item_class WHERE tenant_id = :tenant AND path = :path)")
            .param("tenant", TenantContext.require())
            .param("path", path)
            .query(Boolean::class.java)
            .single()

    private fun activeChildren(id: UUID): Int =
        jdbc
            .sql("SELECT count(*) FROM item_class WHERE tenant_id = :tenant AND parent_id = :id AND active")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(Int::class.java)
            .single()

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM item_class c $JOINS WHERE c.tenant_id = :tenant AND c.id = :id" +
                    if (lock) " FOR NO KEY UPDATE OF c" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun where(filter: ItemClassFilter): Pair<String, Map<String, Any?>> {
        val conditions = mutableListOf("c.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.levels.isNotEmpty()) {
            conditions += "c.level IN (:levels)"
            params["levels"] = filter.levels.toList()
        }
        filter.parentId?.let {
            conditions += "c.parent_id = :parent"
            params["parent"] = it
        }
        filter.active?.let {
            conditions += "c.active = :active"
            params["active"] = it
        }
        filter.text?.let {
            conditions +=
                "(" + listOf("c.code", "c.name").joinToString(" OR ") { c -> "${ProductService.folded(c)} LIKE :q ESCAPE '\\'" } + ")"
            params["q"] = ProductService.like(ProductService.fold(it))
        }
        return conditions.joinToString(" AND ") to params
    }

    private fun row(rs: ResultSet): Row {
        fun names(prefix: String) =
            Names(
                rs.getObject("${prefix}inventory_account_id", UUID::class.java),
                rs.getObject("${prefix}sales_account_id", UUID::class.java),
                rs.getObject("${prefix}cost_account_id", UUID::class.java),
                rs.getObject("${prefix}business_line_id", UUID::class.java),
            )
        return Row(
            id = rs.getObject("id", UUID::class.java),
            code = rs.getString("code"),
            name = rs.getString("name"),
            level = rs.getInt("level"),
            parentId = rs.getObject("parent_id", UUID::class.java),
            path = rs.getString("path"),
            active = rs.getBoolean("active"),
            own = names(""),
            parent = names("p1_"),
            grandparent = names("p2_"),
            childCount = rs.getInt("child_count"),
            productCount = rs.getLong("product_count"),
            version = rs.getLong("version"),
            createdAt = rs.getTimestamp("created_at").toInstant(),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = rs.getTimestamp("updated_at").toInstant(),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )
    }

    private fun response(row: Row): ItemClassResponse? = responses(listOf(row)).singleOrNull()

    /** The answers for [rows], naming every account and business line in one read each. */
    private fun responses(rows: List<Row>): List<ItemClassResponse> {
        if (rows.isEmpty()) return emptyList()
        val roleAccounts = ItemAccountKind.entries.associateWith { systemAccounts.accountFor(it.role) }
        val accountIds =
            (rows.flatMap { it.own.ids() + it.parent.ids() + it.grandparent.ids() } + roleAccounts.values.filterNotNull())
                .toSet()
        val named: Map<UUID, AccountRef> = if (accountIds.isEmpty()) emptyMap() else accounts.find(accountIds)
        val lineIds =
            rows.flatMap { listOf(it.own.businessLine, it.parent.businessLine, it.grandparent.businessLine) }.filterNotNull().toSet()
        val lines: Map<UUID, DimensionRef> =
            if (lineIds.isEmpty()) emptyMap() else dimensions.find(DimensionKind.BUSINESS_LINE, lineIds)

        fun account(id: UUID?): NamedRef? = id?.let { named[it] }?.let { NamedRef(it.id, it.code, it.name) }

        fun line(id: UUID?): NamedRef? = id?.let { lines[it] }?.let { NamedRef(it.id, it.code, it.name) }

        fun effectiveAccount(
            kind: ItemAccountKind,
            row: Row,
        ): EffectiveRef? {
            fun pick(names: Names) =
                when (kind) {
                    ItemAccountKind.INVENTORY -> names.inventory
                    ItemAccountKind.SALES -> names.sales
                    ItemAccountKind.COST -> names.cost
                }
            val (id, source) =
                pick(row.own)?.let { it to "NODE" }
                    ?: pick(row.parent)?.let { it to "ANCESTOR" }
                    ?: pick(row.grandparent)?.let { it to "ANCESTOR" }
                    ?: roleAccounts[kind]?.let { it to "ROLE" }
                    ?: return null
            return named[id]?.let { EffectiveRef(it.id, it.code, it.name, source) }
        }

        fun effectiveLine(row: Row): EffectiveRef? {
            val (id, source) =
                row.own.businessLine?.let { it to "NODE" }
                    ?: row.parent.businessLine?.let { it to "ANCESTOR" }
                    ?: row.grandparent.businessLine?.let { it to "ANCESTOR" }
                    ?: return null
            return lines[id]?.let { EffectiveRef(it.id, it.code, it.name, source) }
        }
        return rows.map { row ->
            ItemClassResponse(
                id = row.id,
                code = row.code,
                name = row.name,
                level = row.level,
                parentId = row.parentId,
                path = row.path,
                active = row.active,
                inventoryAccount = account(row.own.inventory),
                salesAccount = account(row.own.sales),
                costAccount = account(row.own.cost),
                businessLine = line(row.own.businessLine),
                effective =
                    EffectiveAccounts(
                        inventoryAccount = effectiveAccount(ItemAccountKind.INVENTORY, row),
                        salesAccount = effectiveAccount(ItemAccountKind.SALES, row),
                        costAccount = effectiveAccount(ItemAccountKind.COST, row),
                        businessLine = effectiveLine(row),
                    ),
                childCount = row.childCount,
                productCount = row.productCount,
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    private companion object {
        const val ENTITY = "item_class"
        const val CODE = "code"
        const val NAME = "name"
        const val ACTIVE = "active"
        const val PARENT_ID = "parentId"
        const val INVENTORY_ACCOUNT = "inventoryAccountId"
        const val SALES_ACCOUNT = "salesAccountId"
        const val COST_ACCOUNT = "costAccountId"
        const val BUSINESS_LINE = "businessLineId"
        const val MAX_LEVEL = 3

        const val COLUMNS =
            "c.id, c.code, c.name, c.level, c.parent_id, c.path, c.active, " +
                "c.inventory_account_id, c.sales_account_id, c.cost_account_id, c.business_line_id, " +
                "p1.inventory_account_id AS p1_inventory_account_id, p1.sales_account_id AS p1_sales_account_id, " +
                "p1.cost_account_id AS p1_cost_account_id, p1.business_line_id AS p1_business_line_id, " +
                "p2.inventory_account_id AS p2_inventory_account_id, p2.sales_account_id AS p2_sales_account_id, " +
                "p2.cost_account_id AS p2_cost_account_id, p2.business_line_id AS p2_business_line_id, " +
                "(SELECT count(*) FROM item_class k WHERE k.tenant_id = c.tenant_id AND k.parent_id = c.id AND k.active) AS child_count, " +
                "(SELECT count(*) FROM product pr WHERE pr.tenant_id = c.tenant_id AND pr.class_id = c.id) AS product_count, " +
                "c.version, c.created_at, c.created_by, c.updated_at, c.updated_by"
        const val JOINS =
            "LEFT JOIN item_class p1 ON p1.tenant_id = c.tenant_id AND p1.id = c.parent_id " +
                "LEFT JOIN item_class p2 ON p2.tenant_id = c.tenant_id AND p2.id = p1.parent_id"
    }
}
