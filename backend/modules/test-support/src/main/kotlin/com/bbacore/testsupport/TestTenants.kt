package com.bbacore.testsupport

import java.sql.Connection
import java.util.UUID

/** Tenants for tests, written as the owner role: the application role cannot insert a tenant. */
object TestTenants {
    /** A new tenant with a unique id and name. */
    fun create(name: String = "Empresa ${UUID.randomUUID()}"): UUID {
        val id = UUID.randomUUID()
        asOwner(id) { connection ->
            connection.prepareStatement("INSERT INTO tenant (id, name) VALUES (?, ?)").use { statement ->
                statement.setObject(1, id)
                statement.setString(2, name)
                statement.executeUpdate()
            }
        }
        return id
    }

    /** Rows of [sql] read as the owner with [tenantId] bound: what that tenant, and only that tenant, holds. */
    fun query(
        tenantId: UUID,
        sql: String,
        vararg parameters: Any?,
    ): List<Map<String, Any?>> =
        asOwner(tenantId) { connection ->
            connection.prepareStatement(sql).use { statement ->
                parameters.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                statement.executeQuery().use { rows ->
                    val columns = (1..rows.metaData.columnCount).map { rows.metaData.getColumnLabel(it) }
                    buildList {
                        while (rows.next()) add(columns.associateWith { rows.getObject(it) })
                    }
                }
            }
        }

    /**
     * Runs [block] as the owner role in one transaction bound to [tenantId]. RLS is forced, so the owner too
     * writes a tenant's rows only with that tenant bound.
     */
    fun <T> asOwner(
        tenantId: UUID,
        block: (Connection) -> T,
    ): T =
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.autoCommit = false
            connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use { statement ->
                statement.setString(1, tenantId.toString())
                statement.execute()
            }
            val result = block(connection)
            connection.commit()
            result
        }

    /**
     * Runs [sql] as the owner role in one transaction bound to [tenantId] and rolls it back, so the deferred checks at commit never
     * run: answers the message of the first statement refused (a guard's BEFORE trigger), or null when every statement passed.
     */
    fun ownerAttempt(
        tenantId: UUID,
        vararg sql: String,
    ): String? =
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.autoCommit = false
            try {
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use { statement ->
                    statement.setString(1, tenantId.toString())
                    statement.execute()
                }
                runCatching { connection.createStatement().use { st -> sql.forEach { st.execute(it) } } }.exceptionOrNull()?.message
            } finally {
                connection.rollback()
            }
        }
}
