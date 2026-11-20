package com.bbacore.platform.email

import org.springframework.stereotype.Component
import org.springframework.web.util.HtmlUtils
import java.util.concurrent.ConcurrentHashMap

/** A message ready to queue: what the templates of ADR-0014 produce. */
internal data class RenderedEmail(
    val subject: String,
    val text: String,
    val html: String?,
)

/**
 * Renders the templates of the modules (`email/<module>/<name>.es.txt` and `.es.html` on the classpath). The format is
 * deliberately small: a subject line, a blank line, the text; `{{key}}` placeholders and nothing else, so a template can
 * hold no logic. A placeholder with no value is a bug of the caller and fails the change rather than send a broken link.
 */
@Component
internal class EmailTemplates {
    private val cache = ConcurrentHashMap<String, Pair<String, String?>>()

    fun render(
        template: String,
        values: Map<String, String>,
    ): RenderedEmail {
        require(TEMPLATE_NAME.matches(template)) { "template name '$template' is not <module>/<name>" }
        val (textSource, htmlSource) = cache.computeIfAbsent(template, ::load)
        val lines = textSource.lines()
        require(lines.size >= 3 && lines[0].startsWith(SUBJECT) && lines[1].isBlank()) {
            "email/$template.es.txt must start with '$SUBJECT ...' and a blank line"
        }
        // A value cannot add a header: line breaks become spaces in the subject.
        val subject = fill(lines[0].removePrefix(SUBJECT).trim(), template, values) { it.replace(LINE_BREAKS, " ") }
        val text = fill(lines.drop(2).joinToString("\n").trimEnd() + "\n", template, values) { it }
        val html = htmlSource?.let { fill(it, template, values) { value -> HtmlUtils.htmlEscape(value, Charsets.UTF_8.name()) } }
        return RenderedEmail(subject, text, html)
    }

    private fun fill(
        source: String,
        template: String,
        values: Map<String, String>,
        escape: (String) -> String,
    ): String =
        PLACEHOLDER.replace(source) { match ->
            val key = match.groupValues[1]
            escape(values[key] ?: error("email/$template: no value for {{$key}}"))
        }

    private fun load(template: String): Pair<String, String?> {
        val text = resource("email/$template.es.txt") ?: error("no template email/$template.es.txt on the classpath")
        return text to resource("email/$template.es.html")
    }

    private fun resource(path: String): String? =
        EmailTemplates::class.java.classLoader
            .getResourceAsStream(path)
            ?.use { it.readBytes().toString(Charsets.UTF_8) }

    private companion object {
        const val SUBJECT = "Asunto:"
        val TEMPLATE_NAME = Regex("^[a-z][a-z0-9-]*/[a-z][a-z0-9-]*$")
        val PLACEHOLDER = Regex("\\{\\{([a-zA-Z][a-zA-Z0-9]*)}}")
        val LINE_BREAKS = Regex("[\\r\\n]+")
    }
}
