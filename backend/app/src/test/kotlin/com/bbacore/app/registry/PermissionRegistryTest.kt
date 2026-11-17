package com.bbacore.app.registry

import com.bbacore.kernel.PermissionCode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * PERMISSIONS.md against the `PermissionCode` enums of every module (ADR-0013, "Shared files").
 * Same purpose as [ErrorCodeRegistryTest]: catch what a union merge can leave behind, and any drift between
 * the file and the code. A heading whose module has no enum yet is not compared.
 */
class PermissionRegistryTest {
    private val markdown = File("PERMISSIONS.md").readText()
    private val codeRows = MarkdownRegistry.rows(MarkdownRegistry.section(markdown, "Codes"))
    private val registered = codeRows.map { it.code }
    private val implemented: List<PermissionCode> = CodeScanner.enumConstantsOf(PermissionCode::class.java)
    private val codeFormat = Regex("""^[a-z_]+\.[a-z_]+$""")

    @Test
    fun `no code appears twice in the registry`() {
        val duplicates = registered.groupBy { it }.filterValues { it.size > 1 }.keys
        assertTrue(duplicates.isEmpty(), "duplicated rows in PERMISSIONS.md: $duplicates")
    }

    @Test
    fun `headings are sorted, and rows are sorted by code under each heading`() {
        val headings = codeRows.map { it.heading }.distinct()
        assertEquals(headings.sorted(), headings, "PERMISSIONS.md: headings are not sorted")
        codeRows.groupBy { it.heading }.forEach { (heading, rows) ->
            val codes = rows.map { it.code }
            assertEquals(codes.sorted(), codes, "PERMISSIONS.md, '$heading': rows are not sorted by code")
        }
    }

    @Test
    fun `codes are resource dot action, and the wildcard is not a code`() {
        val wrong = registered.filterNot { codeFormat.matches(it) }
        assertTrue(wrong.isEmpty(), "not <resource>.<action>: $wrong")
    }

    @Test
    fun `seeded profiles grant only registered codes`() {
        val profiles = MarkdownRegistry.section(markdown, "Seeded profiles")
        val granted =
            profiles
                .lines()
                .filter { it.startsWith("| `") }
                .flatMap { line -> Regex("""`([a-z_]+\.[a-z_]+)`""").findAll(line).map { it.groupValues[1] } }
                .toSet()
        val unknown = granted - registered.toSet()
        assertTrue(unknown.isEmpty(), "profiles grant codes that are not in the registry: $unknown")
    }

    @Test
    fun `every implemented permission is in the registry`() {
        val unknown = implemented.map { it.code }.toSet() - registered.toSet()
        assertTrue(unknown.isEmpty(), "declared in code but not in PERMISSIONS.md: $unknown")
    }

    @Test
    fun `every registry permission of a module that has code is implemented`() {
        val implementedCodes = implemented.map { it.code }.toSet()
        val missing =
            codeRows
                .groupBy { it.heading }
                .filterValues { rows -> rows.any { it.code in implementedCodes } }
                .flatMap { (_, rows) -> rows.filterNot { it.code in implementedCodes }.map { it.code } }
        assertTrue(missing.isEmpty(), "in PERMISSIONS.md but in no enum: $missing")
    }
}
