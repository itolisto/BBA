package com.bbacore.ledger.coa

import com.bbacore.testsupport.TestTenants
import java.io.File
import java.util.UUID

/**
 * The official V41 chart of accounts for tests: the same file the demo seed loads
 * (`db/seeds/data/chart_of_accounts_v41.csv`), so "Seeded V41 chart" in a test case means the real 364
 * accounts. Written as the owner role: the application cannot insert an account.
 */
object ChartFixture {
    data class Row(
        val code: String,
        val name: String,
        val role: String,
        val status: String,
        val parentCode: String?,
        val sourceType: String?,
        val sourceCostCenter: String?,
        val sourcePage: Int?,
        val sourceNote: String?,
    )

    /** The file has no quoted fields; the note is the last column and may hold anything but a line break. */
    val rows: List<Row> by lazy {
        File("../db/seeds/data/chart_of_accounts_v41.csv")
            .readLines()
            .drop(1)
            .filter { it.isNotBlank() }
            .map { line ->
                val cells = line.split(",", limit = 9)
                Row(
                    code = cells[0],
                    name = cells[1],
                    role = cells[2],
                    status = cells[3],
                    parentCode = cells[4].ifEmpty { null },
                    sourceType = cells[5].ifEmpty { null },
                    sourceCostCenter = cells[6].ifEmpty { null },
                    sourcePage = cells[7].toIntOrNull(),
                    sourceNote = cells[8].ifEmpty { null },
                )
            }
    }

    /** Loads [rows] into [tenantId] and returns the id of each account by its code. */
    fun load(
        tenantId: UUID,
        rows: List<Row> = this.rows,
    ): Map<String, UUID> {
        val ids = rows.associate { it.code to UUID.randomUUID() }
        TestTenants.asOwner(tenantId) { connection ->
            connection
                .prepareStatement(
                    """
                    INSERT INTO account
                      (id, tenant_id, code, name, parent_id, role, status, source_type, source_cost_center, source_page, source_note)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                ).use { statement ->
                    // Parents first: a shorter code is always an ancestor's or another branch's.
                    rows.sortedWith(compareBy({ it.code.length }, { it.code })).forEach { row ->
                        statement.setObject(1, ids.getValue(row.code))
                        statement.setObject(2, tenantId)
                        statement.setString(3, row.code)
                        statement.setString(4, row.name)
                        statement.setObject(5, row.parentCode?.let(ids::getValue))
                        statement.setString(6, row.role)
                        statement.setString(7, row.status)
                        statement.setString(8, row.sourceType)
                        statement.setString(9, row.sourceCostCenter)
                        statement.setObject(10, row.sourcePage)
                        statement.setString(11, row.sourceNote)
                        statement.addBatch()
                    }
                    statement.executeBatch()
                }
        }
        return ids
    }

    /** The first ten accounts of the chart, which are a closed branch of family 1. */
    fun loadSmall(tenantId: UUID): Map<String, UUID> = load(tenantId, rows.take(10))
}
