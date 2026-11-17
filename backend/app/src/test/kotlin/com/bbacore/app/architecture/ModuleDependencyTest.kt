package com.bbacore.app.architecture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Gradle edges against the module table (backend/CLAUDE.md, "Modules"; ADR-0013):
 * dependencies point down only, are `implementation` only, and are edges the table allows.
 */
class ModuleDependencyTest {
    // `implementation(project(":modules:x"))`, also in the quoted form `"implementation"(project(...))` and across lines.
    private val projectDependency = Regex(""""?(\w+)"?\s*\(\s*project\(\s*":modules:([a-z-]+)"\s*\)\s*\)""")
    private val moduleMention = Regex("""":modules:[a-z-]+"""")

    private data class Edge(
        val from: String,
        val configuration: String,
        val to: String,
    )

    private fun buildFileOf(module: String) =
        if (module == "app") File("app/build.gradle.kts") else File("modules/$module/build.gradle.kts")

    /** The build file without its `//` comments, so a commented-out edge is not an edge. */
    private fun codeOf(buildFile: File): String = buildFile.readLines().joinToString("\n") { it.substringBefore("//") }

    private fun edgesOf(
        module: String,
        buildFile: File,
    ): List<Edge> = projectDependency.findAll(codeOf(buildFile)).map { Edge(module, it.groupValues[1], it.groupValues[2]) }.toList()

    private val edges: List<Edge> by lazy {
        ModuleTable.modules.flatMap { module ->
            edgesOf(module, buildFileOf(module))
        }
    }

    @Test
    fun `the table, the settings file and the module directories list the same modules`() {
        val inTable = ModuleTable.modules.toSet()
        val inSettings =
            Regex("""":modules:([a-z-]+)"""")
                .findAll(File("settings.gradle.kts").readText())
                .map { it.groupValues[1] }
                .toSet() + "app"
        val onDisk =
            File("modules")
                .listFiles { file -> file.isDirectory && File(file, "build.gradle.kts").exists() }!!
                .map { it.name }
                .toSet() + "app"

        assertEquals(inTable, inSettings, "settings.gradle.kts and the module table differ")
        assertEquals(inTable, onDisk, "the module directories and the module table differ")
    }

    @Test
    fun `every module mentioned in a build file is a dependency this test understands`() {
        // Guards the parser itself: a module dependency written in a form the regex does not read (a variable,
        // a type-safe accessor, a helper function) would otherwise escape every other check in this class.
        val wrong =
            ModuleTable.modules.mapNotNull { module ->
                val code = codeOf(buildFileOf(module))
                val mentions = moduleMention.findAll(code).count()
                val parsed = edgesOf(module, buildFileOf(module)).size
                when {
                    "projects.modules" in code -> "$module: type-safe project accessors are not allowed"
                    mentions != parsed -> "$module: $mentions module mentions but $parsed understood as dependencies"
                    else -> null
                }
            }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test
    fun `the table only points down`() {
        val seen = mutableSetOf<String>()
        for ((module, dependencies) in ModuleTable.allowed) {
            val upward = dependencies - seen
            assertTrue(upward.isEmpty(), "$module may depend on $upward, which is not above it in the table")
            seen += module
        }
    }

    @Test
    fun `project dependencies are implementation or testImplementation only`() {
        val wrong = edges.filter { it.configuration !in setOf("implementation", "testImplementation") }
        assertTrue(wrong.isEmpty(), "never `api` or another configuration for a module dependency: $wrong")
    }

    @Test
    fun `every main dependency is an edge the table allows`() {
        val wrong =
            edges
                .filter { it.configuration == "implementation" }
                .filterNot { it.to in ModuleTable.allowed.getValue(it.from) }
        assertTrue(wrong.isEmpty(), "edges missing from backend/CLAUDE.md, Modules: $wrong")
    }

    @Test
    fun `tests depend only on what the module may depend on, plus test-support`() {
        val wrong =
            edges
                .filter { it.configuration == "testImplementation" }
                .filterNot { it.to == "test-support" || it.to in ModuleTable.allowed.getValue(it.from) }
        assertTrue(wrong.isEmpty(), "a module's tests must not reach a module above it: $wrong")
    }

    @Test
    fun `test-support is never a main dependency`() {
        val wrong = edges.filter { it.to == "test-support" && it.configuration != "testImplementation" }
        assertTrue(wrong.isEmpty(), "test-support is for tests only: $wrong")
    }
}
