package com.bbacore.app.architecture

import com.bbacore.app.BbaApplication
import com.bbacore.platform.api.export.CompanyExporter
import com.bbacore.testsupport.AbstractIntegrationTest
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * ADR-0026, UC-ORG-005: the company's data export covers the live schema. Every table that carries `tenant_id` is claimed by one
 * module's `ExportPart` as exported or never exported with a reason, so a new table cannot be forgotten; the engine itself refuses a
 * table without forced row-level security, without a primary key or with a column named like a secret; and one company's file holds
 * nothing of another's.
 */
@SpringBootTest(classes = [BbaApplication::class])
class ExportCoverageTest : AbstractIntegrationTest() {
    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var exporter: CompanyExporter

    private fun tenantTables(): Set<String> =
        jdbc
            .queryForList(
                "SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace " +
                    "JOIN pg_attribute a ON a.attrelid = c.oid " +
                    "WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p') AND a.attname = 'tenant_id' AND NOT a.attisdropped",
                String::class.java,
            ).filterNotNull()
            .toSet()

    @Test
    fun `TC-ORG-005-04 every table of the schema with a tenant is exported or named as never exported`() {
        val claims = exporter.claims()
        val claimed = claims.exported.keys + claims.neverExported.keys
        val unclaimed = tenantTables() - claimed
        assertTrue(
            unclaimed.isEmpty(),
            "tables with tenant_id that no ExportPart claims (export them or list them never exported): $unclaimed",
        )
        val missing = claimed - tenantTables()
        assertTrue(missing.isEmpty(), "tables an ExportPart claims that are not tenant tables of the schema: $missing")
    }

    @Test
    fun `TC-ORG-005-05 a whole export of two companies holds only the asked company's rows and no secret`() {
        val tenant = TestTenants.create("Empresa Uno")
        val other = TestTenants.create("Empresa Dos")
        val region = TestDimensions.region(tenant, "01")
        TestDimensions.branch(tenant, region, "0101", "Sucursal Uno")
        // A text cell a spreadsheet would run as a formula (the security review of 2026-12-11).
        TestDimensions.branch(tenant, region, "0102", "=HYPERLINK(\"http://x\")")
        TestDimensions.branch(other, TestDimensions.region(other, "02"), "0201", "Sucursal Dos")
        // An Alta's draft holds typed values, the whole bank account number among them: the export must carry none of it (HR-1).
        val draftAccount = "99887766554433"
        TestTenants.asOwner(tenant) { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO payroll_personnel_movement (id, tenant_id, number, kind, status, draft_data, recorded_by, created_by) " +
                        "VALUES (?, ?, 'MOV-2026-000001', 'ALTA', 'BORRADOR', CAST(? AS jsonb), ?, ?)",
                ).use {
                    val user = UUID.randomUUID()
                    it.setObject(1, UUID.randomUUID())
                    it.setObject(2, tenant)
                    it.setString(3, """{"bankAccountNumber":"$draftAccount","givenNames":"Empleado Demo 01"}""")
                    it.setObject(4, user)
                    it.setObject(5, user)
                    it.executeUpdate()
                }
        }
        val target = Files.createTempFile("export-coverage-", ".zip")
        try {
            var last = 0L to 0L
            val summary = exporter.write(tenant, target) { done, total -> last = done to total }
            assertEquals(exporter.claims().exported.size, summary.tables)
            assertEquals(summary.tables.toLong(), last.first)
            assertEquals(last.first, last.second)
            val files =
                ZipInputStream(ByteArrayInputStream(Files.readAllBytes(target))).use { zip ->
                    buildMap {
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            put(entry.name, String(zip.readAllBytes(), Charsets.UTF_8))
                        }
                    }
                }
            assertEquals(
                exporter
                    .claims()
                    .exported.keys
                    .map { "$it.csv" }
                    .toSet() + "manifest.json",
                files.keys,
            )
            assertTrue(files.getValue("branch.csv").contains("Sucursal Uno"))
            assertTrue(files.getValue("branch.csv").contains("\"'=HYPERLINK(\"\"http://x\"\")\""), "a formula-looking cell is neutralised")
            assertFalse(files.getValue("branch.csv").contains(",\"=HYPERLINK"), "no cell starts with an unneutralised formula")
            assertTrue(files.getValue("manifest.json").contains("csv"))
            val movements = files.getValue("payroll_personnel_movement.csv")
            assertTrue(movements.contains("MOV-2026-000001"), "the draft's row is exported")
            assertFalse(movements.lineSequence().first().contains("draft_data"), "a draft's typed values are not exported")
            assertFalse(files.values.any { it.contains(draftAccount) }, "no whole bank account number from a draft is exported")
            assertFalse(files.values.any { it.contains(other.toString()) || it.contains("Sucursal Dos") || it.contains("Empresa Dos") })
            val secret = Regex("hash|token|secret|password|proof|passwd")
            files.filterKeys { it.endsWith(".csv") }.forEach { (name, text) ->
                val header = text.lineSequence().first().split(",")
                assertTrue(header.contains("tenant_id"), "$name has no tenant_id")
                assertTrue(header.none { secret.containsMatchIn(it) }, "$name exports a column that looks like a secret: $header")
            }
        } finally {
            Files.deleteIfExists(target)
        }
    }
}
