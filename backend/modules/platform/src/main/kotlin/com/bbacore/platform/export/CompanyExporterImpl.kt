package com.bbacore.platform.export

import com.bbacore.platform.api.export.CompanyExporter
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.export.ExportClaims
import com.bbacore.platform.api.export.ExportPart
import com.bbacore.platform.api.export.ExportSummary
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.io.BufferedWriter
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.sql.Connection
import java.sql.ResultSet
import java.sql.Types
import java.time.Clock
import java.time.OffsetDateTime
import java.util.Base64
import java.util.HexFormat
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.sql.DataSource

/**
 * [CompanyExporter] (ADR-0026). Its own connection from the pool, never the request's: REPEATABLE READ and read only are set before
 * anything else, then the tenant is bound with the `SET LOCAL` form, so every table is read as of one moment, as the application role,
 * with RLS. Each table is `SELECT <columns> FROM <table> WHERE tenant_id = :tenant ORDER BY <primary key>`, streamed with a fetch
 * size: the company's data never sits in memory. A table without `tenant_id` or without forced RLS, a column that looks like a
 * secret, or a table two parts claim stops the export before it writes anything.
 */
@Component
internal class CompanyExporterImpl(
    private val dataSource: DataSource,
    private val json: JsonMapper,
    private val clock: Clock,
    parts: List<ExportPart>,
) : CompanyExporter {
    private val parts = parts.sortedBy { it.module }

    override fun claims(): ExportClaims {
        val exported = linkedMapOf<String, String>()
        val never = linkedMapOf<String, String>()
        val excluded = linkedMapOf<String, Set<String>>()
        parts.forEach { part ->
            part.tables.sorted().forEach { table ->
                check(table !in exported && table !in never) { "table $table is claimed twice" }
                check(TABLE.matches(table)) { "table name $table" }
                exported[table] = part.module
            }
            part.neverExported.toSortedMap().forEach { (table, reason) ->
                check(table !in exported && table !in never) { "table $table is claimed twice" }
                check(reason.isNotBlank()) { "table $table is never exported without a reason" }
                never[table] = part.module
            }
            part.excludedColumns.forEach { (table, columns) ->
                check(table in part.tables) { "excluded columns of $table, which the part does not export" }
                excluded[table] = columns
            }
        }
        return ExportClaims(exported, never, excluded)
    }

    override fun write(
        tenant: UUID,
        target: Path,
        progress: (done: Long, total: Long) -> Unit,
    ): ExportSummary {
        val claims = claims()
        val tables = claims.exported.keys.sorted()
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            try {
                // Before anything else: the isolation level cannot change once a statement ran.
                connection.createStatement().use { it.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY") }
                // A big table's first rows wait for its sort: the application role's 30 s limit is for requests, not for this.
                connection.createStatement().use { it.execute("SET LOCAL statement_timeout = '30min'") }
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, tenant.toString())
                    it.execute()
                }
                // The snapshot is the point of the export: refuse to read a table if the connection is not in it.
                connection.createStatement().use { statement ->
                    statement
                        .executeQuery(
                            "SELECT current_setting('transaction_isolation'), current_setting('transaction_read_only')",
                        ).use {
                            check(it.next() && it.getString(1) == "repeatable read" && it.getString(2) == "on") {
                                "the export's connection is not a read-only repeatable-read snapshot"
                            }
                        }
                }
                val plans = tables.map { plan(connection, it, claims.excludedColumns[it].orEmpty()) }
                val company =
                    connection.prepareStatement("SELECT name FROM tenant WHERE id = ?").use {
                        it.setObject(1, tenant)
                        it.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
                    }
                val counts = linkedMapOf<String, Pair<Long, String>>()
                var rows = 0L
                ZipOutputStream(Files.newOutputStream(target).buffered()).use { zip ->
                    plans.forEachIndexed { index, plan ->
                        zip.putNextEntry(ZipEntry("${plan.table}.csv"))
                        val digest = MessageDigest.getInstance("SHA-256")
                        val count =
                            writeTable(connection, tenant, plan, DigestOutputStream(NonClosing(zip), digest)) {
                                progress(index.toLong(), tables.size.toLong())
                            }
                        zip.closeEntry()
                        counts[plan.table] = count to HexFormat.of().formatHex(digest.digest())
                        rows += count
                        progress(index + 1L, tables.size.toLong())
                    }
                    zip.putNextEntry(ZipEntry("manifest.json"))
                    zip.write(
                        json
                            .writerWithDefaultPrettyPrinter()
                            .writeValueAsBytes(
                                mapOf(
                                    "schemaVersion" to 1,
                                    "generatedAt" to clock.instant().toString(),
                                    "csv" to
                                        "UTF-8, comma-separated, CRLF; numbers, booleans, dates and instants as the database prints " +
                                        "them; every other cell quoted, and a text cell that starts with = + - or @ (after blanks), " +
                                        "a tab or a line break has an apostrophe in front so a spreadsheet never runs it as a " +
                                        "formula: remove it when loading the file back",
                                    "company" to company,
                                    "tables" to
                                        counts.map { (table, entry) ->
                                            mapOf("name" to table, "file" to "$table.csv", "rows" to entry.first, "sha256" to entry.second)
                                        },
                                ),
                            ),
                    )
                    zip.closeEntry()
                }
                return ExportSummary(tables.size, rows)
            } finally {
                // Nothing was written: end the read-only transaction either way.
                connection.rollback()
            }
        }
    }

    private class Plan(
        val table: String,
        val columns: List<String>,
        val orderBy: List<String>,
    )

    private fun plan(
        connection: Connection,
        table: String,
        excluded: Set<String>,
    ): Plan {
        val forced =
            connection.prepareStatement("SELECT relrowsecurity AND relforcerowsecurity FROM pg_class WHERE oid = to_regclass(?)").use {
                it.setString(1, "public.$table")
                it.executeQuery().use { rs -> rs.next() && rs.getBoolean(1) }
            }
        check(forced) { "table $table has no forced row-level security: it cannot be exported" }
        val all =
            connection
                .prepareStatement(
                    "SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = ? " +
                        "ORDER BY ordinal_position",
                ).use {
                    it.setString(1, table)
                    it.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toList() }
                }
        check("tenant_id" in all) { "table $table has no tenant_id: it cannot be exported" }
        val unknown = excluded - all.toSet()
        check(unknown.isEmpty()) { "table $table has no column $unknown to leave out" }
        val columns = all.filter { it !in excluded }
        columns.firstOrNull { SECRET.containsMatchIn(it) }?.let { error("column $table.$it looks like a secret: declare it excluded") }
        val keys =
            connection
                .prepareStatement(
                    "SELECT a.attname FROM pg_index i CROSS JOIN LATERAL unnest(i.indkey) WITH ORDINALITY AS k(attnum, ord) " +
                        "JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = k.attnum " +
                        "WHERE i.indrelid = to_regclass(?) AND i.indisprimary ORDER BY k.ord",
                ).use {
                    it.setString(1, "public.$table")
                    it.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toList() }
                }
        check(keys.isNotEmpty()) { "table $table has no primary key to order its export by" }
        return Plan(table, columns, keys)
    }

    private fun writeTable(
        connection: Connection,
        tenant: UUID,
        plan: Plan,
        out: OutputStream,
        heartbeat: () -> Unit,
    ): Long {
        val select =
            "SELECT ${plan.columns.joinToString(", ") { "\"$it\"" }} FROM \"${plan.table}\" WHERE tenant_id = ? " +
                "ORDER BY ${plan.orderBy.joinToString(", ") { "\"$it\"" }}"
        val writer = BufferedWriter(OutputStreamWriter(out, StandardCharsets.UTF_8))
        writer.write(plan.columns.joinToString(","))
        writer.write("\r\n")
        var count = 0L
        connection.prepareStatement(select).use { statement ->
            statement.fetchSize = FETCH_SIZE
            statement.setObject(1, tenant)
            statement.executeQuery().use { rs ->
                val types = (1..plan.columns.size).map { rs.metaData.getColumnType(it) }
                while (rs.next()) {
                    for (index in 1..plan.columns.size) {
                        if (index > 1) writer.write(",")
                        value(rs, index, types[index - 1])?.let { writer.write(if (types[index - 1] in PLAIN) it else Csv.text(it)) }
                    }
                    writer.write("\r\n")
                    count++
                    if (count % HEARTBEAT_ROWS == 0L) heartbeat()
                }
            }
        }
        writer.flush()
        return count
    }

    /** A value as the database stores it: ISO instants, bytes in base64, null as nothing. */
    private fun value(
        rs: ResultSet,
        index: Int,
        type: Int,
    ): String? =
        when (type) {
            Types.TIMESTAMP_WITH_TIMEZONE -> rs.getObject(index, OffsetDateTime::class.java)?.toInstant()?.toString()
            Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> rs.getBytes(index)?.let { Base64.getEncoder().encodeToString(it) }
            else -> rs.getString(index)
        }

    /** The zip entry's digest stream must not close the zip. */
    private class NonClosing(
        private val zip: ZipOutputStream,
    ) : OutputStream() {
        override fun write(b: Int) = zip.write(b)

        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) = zip.write(b, off, len)

        override fun flush() = zip.flush()

        override fun close() = Unit
    }

    private companion object {
        const val FETCH_SIZE = 2_000

        /**
         * Column types written as the database prints them, unquoted: numbers (a negative amount starts with `-` and is a number, not a
         * formula), booleans, dates and instants. Every other value is a text cell: quoted, and neutralised when a spreadsheet could run
         * it as a formula (`Csv.text`), so such a cell carries a leading apostrophe, which a re-import removes (said in the manifest).
         */
        val PLAIN =
            setOf(
                Types.BIGINT,
                Types.INTEGER,
                Types.SMALLINT,
                Types.TINYINT,
                Types.NUMERIC,
                Types.DECIMAL,
                Types.DOUBLE,
                Types.FLOAT,
                Types.REAL,
                Types.BIT,
                Types.BOOLEAN,
                Types.DATE,
                Types.TIME,
                Types.TIMESTAMP,
                Types.TIMESTAMP_WITH_TIMEZONE,
            )

        /** Rows between two reports of progress: renews the job's lease while one large table is written. */
        const val HEARTBEAT_ROWS = 20_000L
        val TABLE = Regex("^[a-z][a-z0-9_]*$")

        /** A column name that says it holds a credential. `sha256` (a content hash) does not match; a hash of a password does. */
        val SECRET = Regex("hash|token|secret|password|passwd|proof|salt|credential|cipher|private_key|api_key")
    }
}
