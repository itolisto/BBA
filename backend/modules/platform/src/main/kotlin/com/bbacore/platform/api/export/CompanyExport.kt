package com.bbacore.platform.api.export

import java.nio.file.Path
import java.util.UUID

/**
 * What a module says about the tables it owns for the company's data export (ADR-0026). A module DECLARES; the engine in `platform`
 * does the reading, so no module writes its own export SQL and no table can be exported by accident. Every table of the live schema
 * that carries `tenant_id` must be in exactly one part's [tables] or [neverExported]: a test in `app` reads the catalogue and fails
 * for one that is in neither.
 */
interface ExportPart {
    /** The owning module's name, for the manifest and the test's messages. */
    val module: String

    /** Tables the engine writes, one CSV each: every column but the ones in [excludedColumns]. */
    val tables: Set<String>

    /** Columns left out of a table's CSV (a hash, a token, a key): table to column names. */
    val excludedColumns: Map<String, Set<String>>
        get() = emptyMap()

    /** Tables never exported, each with its reason (credentials, sessions, queues, rows outside the company's own data). */
    val neverExported: Map<String, String>
        get() = emptyMap()
}

/** The export engine (ADR-0026). Implemented in `platform`; its caller is `org`'s export job. */
interface CompanyExporter {
    /**
     * Writes the company's data as a ZIP at [target]: one CSV per exported table and a `manifest.json`, all read in one
     * snapshot (REPEATABLE READ, read only, bound to [tenant]). [progress] gets (tables done, tables total) after each table.
     */
    fun write(
        tenant: UUID,
        target: Path,
        progress: (done: Long, total: Long) -> Unit,
    ): ExportSummary

    /** Every table the parts claim, as exported or never exported (for the architecture tests and the manifest). */
    fun claims(): ExportClaims
}

data class ExportSummary(
    val tables: Int,
    val rows: Long,
)

/** Table to the module that claims it; [excludedColumns] per exported table. */
data class ExportClaims(
    val exported: Map<String, String>,
    val neverExported: Map<String, String>,
    val excludedColumns: Map<String, Set<String>>,
)
