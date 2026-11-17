package com.bbacore.app.architecture

import java.io.File

/**
 * The module table of `backend/CLAUDE.md`, "Modules": the single home of which module may depend on which.
 * The tests read it from the file, so the documentation cannot drift from what is enforced.
 */
internal object ModuleTable {
    /** Module name to the modules it may depend on, in the order of the table (lowest first). */
    val allowed: Map<String, Set<String>> by lazy { parse(File("CLAUDE.md").readText()) }

    val modules: List<String> get() = allowed.keys.toList()

    internal fun parse(markdown: String): Map<String, Set<String>> {
        val section = markdown.substringAfter("\n## Modules\n").substringBefore("\n## ")
        val base =
            Regex("""^base = (.+?)\.$""", RegexOption.MULTILINE)
                .find(section)
                ?.groupValues
                ?.get(1)
                ?.split(",")
                ?.map { it.trim() }
                ?.toSet()
                ?: error("CLAUDE.md, Modules: the line 'base = ...' is missing")

        val rows =
            section
                .lines()
                .filter { it.startsWith("| `") }
                .map { line -> line.trim('|').split("|").map { it.trim() } }
        check(rows.isNotEmpty()) { "CLAUDE.md, Modules: no table rows found" }

        val names = rows.map { it[0].trim('`') }
        val result = LinkedHashMap<String, Set<String>>()
        for (row in rows) {
            val name = row[0].trim('`')
            val words = row[2].split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val dependencies =
                words
                    .flatMap { word ->
                        when (word) {
                            "nothing" -> emptySet()
                            "base" -> base
                            "all" -> names.filter { it != name && it != "test-support" }.toSet()
                            else -> setOf(word)
                        }
                    }.toSet()
            result[name] = dependencies
        }
        return result
    }
}
