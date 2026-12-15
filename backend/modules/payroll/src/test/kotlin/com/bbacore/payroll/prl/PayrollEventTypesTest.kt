package com.bbacore.payroll.prl

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** TC-PRL-066-05: the event log reaches every entity type payroll writes, because one constant lists them and a write cannot name another. */
class PayrollEventTypesTest {
    @Test
    fun `TC-PRL-066-05 every entity type a payroll write names is in the log's list`() {
        // Gradle runs the tests from the backend directory (or the module's own, from an IDE).
        val source =
            listOf("modules/payroll/src/main/kotlin", "src/main/kotlin").map { File(it) }.firstOrNull { it.isDirectory }
                ?: File("src/main/kotlin")
        assertTrue(source.isDirectory, "the module's sources are read from its own directory: ${source.absolutePath}")
        // Every `ENTITY` constant and every `entityType = "..."` of payroll's code names an entity type of an `audit_event`.
        val literal = Regex("""(?:ENTITY|entityType)\s*=\s*"([a-z_]+)"""")
        val found =
            source
                .walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .flatMap { file -> literal.findAll(file.readText()).map { it.groupValues[1] } }
                .toSet()
        assertTrue(found.isNotEmpty(), "the scan finds the entity constants")
        // The reports' downloads are `report.export` events of the shared `report` type (ADR-0010), not payroll's own.
        val missing = found - PayrollEventLog.ENTITY_TYPES.toSet() - "report"
        assertTrue(missing.isEmpty(), "entity types written by payroll and absent from PayrollEventLog.ENTITY_TYPES: $missing")
    }
}
