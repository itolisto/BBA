package com.bbacore.app.registry

/** Reads the `### heading` plus table blocks of ERROR_CODES.md and PERMISSIONS.md. */
internal object MarkdownRegistry {
    data class Row(
        val heading: String,
        val cells: List<String>,
    ) {
        val code: String get() = cells[0].trim('`')
    }

    /** The text of a `## title` section, up to the next `## ` heading. */
    fun section(
        markdown: String,
        title: String,
    ): String {
        val start = markdown.indexOf("\n## $title\n")
        check(start >= 0) { "section '## $title' not found" }
        val body = markdown.substring(start + title.length + 5)
        val end = body.indexOf("\n## ")
        return if (end >= 0) body.substring(0, end) else body
    }

    /** Table rows whose first cell is a backticked code, tagged with the `###` heading they are under. */
    fun rows(section: String): List<Row> {
        val rows = mutableListOf<Row>()
        var heading = ""
        for (line in section.lines()) {
            if (line.startsWith("### ")) {
                heading = line.removePrefix("### ").trim()
            } else if (line.startsWith("| `")) {
                rows +=
                    Row(
                        heading,
                        line
                            .trim()
                            .trim('|')
                            .split("|")
                            .map { it.trim() },
                    )
            }
        }
        return rows
    }
}
