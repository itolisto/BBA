package com.bbacore.testsupport

import java.util.UUID

/**
 * Dimension values for tests (UC-DIM, migration `dim_dimension_values`), written as the owner role with the tenant bound, as
 * fixtures are. Each function returns the new value's id.
 */
object TestDimensions {
    fun region(
        tenant: UUID,
        code: String,
        name: String = "Región $code",
        active: Boolean = true,
    ): UUID = insert(tenant, "INSERT INTO region (id, tenant_id, code, name, active) VALUES (?, ?, ?, ?, ?)", code, name, active)

    fun branch(
        tenant: UUID,
        region: UUID,
        code: String,
        name: String = "Sucursal $code",
        active: Boolean = true,
        department: String? = null,
    ): UUID {
        val id = UUID.randomUUID()
        TestTenants.asOwner(tenant) { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO branch (id, tenant_id, region_id, region_code, code, name, active, department) " +
                        "SELECT ?, ?, r.id, r.code, ?, ?, ?, ? FROM region r WHERE r.id = ?",
                ).use {
                    it.setObject(1, id)
                    it.setObject(2, tenant)
                    it.setString(3, code)
                    it.setString(4, name)
                    it.setBoolean(5, active)
                    it.setString(6, department)
                    it.setObject(7, region)
                    check(it.executeUpdate() == 1) { "no region $region" }
                }
        }
        return id
    }

    fun costCenter(
        tenant: UUID,
        code: String,
        name: String = "Centro $code",
        active: Boolean = true,
    ): UUID = insert(tenant, "INSERT INTO cost_center (id, tenant_id, code, name, active) VALUES (?, ?, ?, ?, ?)", code, name, active)

    fun businessLine(
        tenant: UUID,
        code: String,
        name: String = "Línea $code",
        active: Boolean = true,
    ): UUID = insert(tenant, "INSERT INTO business_line (id, tenant_id, code, name, active) VALUES (?, ?, ?, ?, ?)", code, name, active)

    fun project(
        tenant: UUID,
        code: String,
        name: String = "Proyecto $code",
        active: Boolean = true,
    ): UUID = insert(tenant, "INSERT INTO project (id, tenant_id, code, name, active) VALUES (?, ?, ?, ?, ?)", code, name, active)

    /** Sets a value's active flag directly, as a fixture (the use case is UC-DIM-003). */
    fun setActive(
        tenant: UUID,
        table: String,
        id: UUID,
        active: Boolean,
    ) {
        require(table in TABLES) { "not a dimension table: $table" }
        TestTenants.asOwner(tenant) { connection ->
            connection.prepareStatement("UPDATE $table SET active = ?, version = version + 1 WHERE id = ?").use {
                it.setBoolean(1, active)
                it.setObject(2, id)
                it.executeUpdate()
            }
        }
    }

    private fun insert(
        tenant: UUID,
        sql: String,
        code: String,
        name: String,
        active: Boolean,
    ): UUID {
        val id = UUID.randomUUID()
        TestTenants.asOwner(tenant) { connection ->
            connection.prepareStatement(sql).use {
                it.setObject(1, id)
                it.setObject(2, tenant)
                it.setString(3, code)
                it.setString(4, name)
                it.setBoolean(5, active)
                it.executeUpdate()
            }
        }
        return id
    }

    private val TABLES = setOf("region", "branch", "cost_center", "business_line", "project")
}
