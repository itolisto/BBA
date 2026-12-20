package com.bbacore.app.contract

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.io.File

/**
 * springdoc names a schema by the class's simple name, so two classes of the same name in two modules are one schema in
 * `openapi.json` and the later one silently overwrites the first (T-ASOC S5: the association's `LotPaymentResponse` replaced payroll's
 * and the web stopped compiling). This test reads the schema names of the committed snapshot and fails when a name is declared as a class
 * or interface in more than one place under `modules/<module>/src/main`: a module's response and request classes carry its prefix
 * (`Association...`, `Payroll...`).
 *
 * [known] is the baseline of names that already clashed when the test was written (2026-12-20): the list only shrinks. A name that clashes
 * and is not in it fails; a name in it that no longer clashes fails too, so it is taken out. Whether each of these merges two different
 * shapes into one schema is not decided here: rename one of the pair (prefix with its module) and remove it from the list.
 */
class OpenApiSchemaNamesTest {
    private val known =
        setOf(
            "AccountRef",
            "BanguatRate",
            "BookLine",
            "Compared",
            "MovementEntryRef",
            "MovementResponse",
            "ReasonRequest",
            "StatementRow",
            "SupplierRef",
        )
    private val declaration = Regex("""\b(?:class|interface)\s+([A-Z][A-Za-z0-9_]*)""")

    @Test
    fun `no two classes behind the OpenAPI schemas share a simple name`() {
        val schemas =
            JsonMapper
                .builder()
                .build()
                .readTree(File("openapi.json"))
                .path("components")
                .path("schemas")
                .propertyNames()
                .toSet()
        val declared = HashMap<String, MutableList<String>>()
        File("modules")
            .listFiles { f -> f.isDirectory }
            .orEmpty()
            .forEach { module ->
                File(module, "src/main")
                    .walkTopDown()
                    .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
                    .forEach { file ->
                        declaration
                            .findAll(file.readText())
                            .map { it.groupValues[1] }
                            .filter { it in schemas }
                            .forEach { declared.getOrPut(it) { mutableListOf() }.add("${module.name}/${file.name}") }
                    }
            }
        val clashes = declared.filterValues { it.size > 1 }
        val added = clashes.filterKeys { it !in known }
        assertTrue(added.isEmpty(), "one schema name, several classes (springdoc merges them): $added")
        val gone = known.filter { it !in clashes }
        assertTrue(gone.isEmpty(), "no longer a clash, take it out of the known list: $gone")
    }
}
