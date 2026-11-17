package com.bbacore.app.registry

import com.bbacore.kernel.ErrorCode
import com.bbacore.platform.api.error.FieldErrorCode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * ERROR_CODES.md against the `ErrorCode` enums of every module (ADR-0013, "Shared files").
 *
 * The file is merged with `merge=union` (.gitattributes), which can leave a duplicated or misplaced row after
 * two people edit it. This test is what catches that, and what catches a code that exists only on one side.
 *
 * A heading whose module has no enum yet is not compared (the module is not built), and neither is a heading
 * marked "(planned)".
 */
class ErrorCodeRegistryTest {
    private val markdown = File("ERROR_CODES.md").readText()
    private val errorRows = MarkdownRegistry.rows(MarkdownRegistry.section(markdown, "Error codes"))
    private val fieldRows = MarkdownRegistry.rows(MarkdownRegistry.section(markdown, "Field error codes"))
    private val implemented: List<ErrorCode> = CodeScanner.enumConstantsOf(ErrorCode::class.java)

    private fun MarkdownRegistry.Row.isPlanned() = heading.endsWith("(planned)")

    @Test
    fun `no code appears twice in the registry`() {
        val duplicates = (errorRows + fieldRows).groupBy { it.code }.filterValues { it.size > 1 }.keys
        assertTrue(duplicates.isEmpty(), "duplicated rows in ERROR_CODES.md: $duplicates")
    }

    @Test
    fun `rows are sorted by code under each heading`() {
        errorRows.groupBy { it.heading }.forEach { (heading, rows) ->
            val codes = rows.map { it.code }
            assertEquals(codes.sorted(), codes, "ERROR_CODES.md, '$heading': rows are not sorted by code")
        }
    }

    @Test
    fun `a module code sits under the heading of its prefix`() {
        val wrong =
            errorRows
                .filterNot { it.heading.startsWith("Generic") }
                .filterNot { it.code.startsWith(it.heading.substringBefore(" ") + "_") }
                .map { "${it.code} under '${it.heading}'" }
        assertTrue(wrong.isEmpty(), "codes under the wrong heading: $wrong")
    }

    @Test
    fun `no code is implemented twice`() {
        val duplicates = implemented.groupBy { it.code }.filterValues { it.size > 1 }.keys
        assertTrue(duplicates.isEmpty(), "codes declared by more than one enum: $duplicates")
    }

    @Test
    fun `every implemented code is in the registry with the same HTTP status`() {
        val registered = errorRows.filterNot { it.isPlanned() }.associate { it.code to it.cells[1].toInt() }
        val wrong =
            implemented
                .filter { registered[it.code] != it.httpStatus }
                .map { "${it.code} (${it.httpStatus}) vs registry ${registered[it.code] ?: "missing"}" }
        assertTrue(wrong.isEmpty(), "enums and ERROR_CODES.md differ: $wrong")
    }

    @Test
    fun `every registry code of a module that has code is implemented`() {
        val implementedCodes = implemented.map { it.code }.toSet()
        val missing =
            errorRows
                .filterNot { it.isPlanned() }
                .groupBy { it.heading }
                .filterValues { rows -> rows.any { it.code in implementedCodes } }
                .flatMap { (_, rows) -> rows.filterNot { it.code in implementedCodes }.map { it.code } }
        assertTrue(missing.isEmpty(), "in ERROR_CODES.md but in no enum: $missing")
    }

    @Test
    fun `field error codes match the enum`() {
        assertEquals(FieldErrorCode.entries.map { it.name }.toSet(), fieldRows.map { it.code }.toSet())
    }
}
