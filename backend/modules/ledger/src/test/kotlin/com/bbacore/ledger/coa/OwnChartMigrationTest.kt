package com.bbacore.ledger.coa

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.util.UUID

/**
 * The migration `V20261219040000__coa_own_chart` (T-ASOC S1 stage 1, V338:Q14), checked on the database itself: it changes how
 * `account.family` is computed, and `JournalService` and `YearClose` read it outside ASTRA's statements golden.
 */
class OwnChartMigrationTest {
    /** TC-COA-005-29: where no account names its family, `family` is what the first digit always gave, for the whole V41 chart. */
    @Test
    fun `TC-COA-005-29 family is the first digit's wherever chart_family is null, and no V41 account names either column`() {
        val codes = v41Codes()
        assertTrue(codes.size > 300, "the whole V41 catalogue is read: ${codes.size}")
        val codeSet = codes.toSet()
        val url = PostgresTestContainer.scratchDatabase("bba_coa_005_29_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val tenant = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$tenant', 'Empresa de prueba')")
            // By level, so a parent is there before its children: the longest proper prefix of its code that is an account.
            connection
                .prepareStatement(
                    "INSERT INTO account (tenant_id, code, name, role, parent_id) VALUES (?, ?, ?, ?, " +
                        "(SELECT id FROM account WHERE tenant_id = ? AND code = ?))",
                ).use { insert ->
                    codes.sortedWith(compareBy({ it.length }, { it })).forEach { code ->
                        insert.setObject(1, tenant)
                        insert.setString(2, code)
                        insert.setString(3, "Cuenta $code")
                        insert.setString(4, if (code.length == POSTING_LENGTH) "POSTING" else "GROUP")
                        insert.setObject(5, tenant)
                        insert.setString(6, (code.length - 1 downTo 1).map { code.take(it) }.firstOrNull { it in codeSet } ?: "")
                        insert.addBatch()
                    }
                    insert.executeBatch()
                }
            connection.commit()
        }
        val before = PostgresTestContainer.superuserConnection(url).use { it.families() }

        PostgresTestContainer.migrate(url, AFTER)

        PostgresTestContainer.superuserConnection(url).use { connection ->
            val after = connection.families()
            assertEquals(codes.size, after.size)
            assertEquals(before, after, "every account keeps the family it had")
            assertEquals(
                after.mapValues { (code, _) -> FAMILY.getValue(code.first()) },
                after,
                "and it is the one the first digit names (BR-COA-005)",
            )
            assertEquals(
                0,
                connection
                    .strings(
                        "SELECT count(*)::text FROM account WHERE chart_family IS NOT NULL OR result_section IS NOT NULL",
                    ).single()
                    .toInt(),
                "no account of the V41 catalogue names a family or a section",
            )
        }
    }

    /**
     * TC-COA-005-30: the application role holds no UPDATE on the columns the restated guard reads (`code`, `role`, `origin`,
     * `parent_id`), which is why `account_company_guard` runs on INSERT only; read from the migrated catalogue.
     */
    @Test
    fun `TC-COA-005-30 the application role cannot update the columns the sub-account guard reads`() {
        PostgresTestContainer.ownerConnection().use { connection ->
            val privileges =
                connection.strings(
                    "SELECT c.column_name || ' ' || has_column_privilege('bba_app', 'account', c.column_name, 'UPDATE') " +
                        "FROM information_schema.columns c WHERE c.table_name = 'account' AND c.table_schema = 'public' ORDER BY 1",
                )
            listOf("code", "role", "origin", "parent_id", "chart_family", "result_section", "family", "level").forEach { column ->
                assertTrue("$column false" in privileges, "bba_app holds no UPDATE on account.$column: $privileges")
            }
            assertEquals(
                "false",
                connection.strings("SELECT has_table_privilege('bba_app', 'account', 'UPDATE')::text").single(),
                "nor any UPDATE on the table as a whole",
            )
        }
    }

    private fun Connection.families(): Map<String, String> =
        createStatement().use { statement ->
            statement.executeQuery("SELECT code, family FROM account ORDER BY code").use { rows ->
                buildMap { while (rows.next()) put(rows.getString(1), rows.getString(2)) }
            }
        }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
        }

    /** The codes of the committed V41 catalogue (`db/seeds/data`, one of the three inputs ADR-0013 allows), unique. */
    private fun v41Codes(): List<String> =
        Files
            .readAllLines(Path.of("../db/seeds/data/chart_of_accounts_v41.csv"))
            .drop(1)
            .filter { it.isNotBlank() }
            .map { it.substringBefore(',') }
            .distinct()

    private companion object {
        const val BEFORE = "20261219030000"
        const val AFTER = "20261219040000"
        const val POSTING_LENGTH = 9
        val FAMILY =
            mapOf('1' to "ASSET", '2' to "LIABILITY", '3' to "EQUITY", '4' to "INCOME", '5' to "COST", '6' to "EXPENSE")
    }
}
