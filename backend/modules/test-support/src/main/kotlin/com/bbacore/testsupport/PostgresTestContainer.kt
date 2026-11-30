package com.bbacore.testsupport

import org.flywaydb.core.Flyway
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.MountableFile
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager

/**
 * The one PostgreSQL container every `api` test of every module shares (ADR-0011).
 *
 * It is built the way a real environment is: the role bootstrap of `../db/bootstrap` creates `bba_owner` and
 * `bba_app`, Flyway applies `../db/migrations` as the owner, and the tests connect as `bba_app`, the non-owner
 * role without BYPASSRLS, so RLS is really exercised (ADR-0004).
 *
 * Do not declare another container or another `@DynamicPropertySource` in a module: a second container breaks
 * the Spring context cache and doubles the start-up time. Paths are relative to `backend/`, the working
 * directory of every test task (buildSrc, test-conventions).
 */
object PostgresTestContainer {
    const val APP_USER = "bba_app"
    const val APP_PASSWORD = "bba_app_test_only"
    private const val OWNER_USER = "bba_owner"
    private const val OWNER_PASSWORD = "bba_owner_test_only"
    private const val FILE_MODE_EXECUTABLE = 0x1ED // rwxr-xr-x
    private const val SUPERUSER = "postgres"
    private const val SUPERUSER_PASSWORD = "postgres_test_only"
    private const val POSTGRES_PORT = 5432

    private val container: PostgreSQLContainer by lazy { startAndMigrate() }

    val jdbcUrl: String get() = container.jdbcUrl

    /** A connection as the schema owner, for fixtures that the application role is not allowed to write. */
    fun ownerConnection(): Connection = DriverManager.getConnection(jdbcUrl, OWNER_USER, OWNER_PASSWORD)

    /** A plain connection as the application role, outside Spring, for checks of what the role may call. */
    fun appConnection(): Connection = DriverManager.getConnection(jdbcUrl, APP_USER, APP_PASSWORD)

    /**
     * A new, empty database [name] in the shared container, prepared as `../db/bootstrap/010-roles.sh` prepares `bba` (owned by
     * `bba_owner`, `PUBLIC` revoked, `bba_app` may connect, no `EXECUTE` for `PUBLIC` on the owner's functions), and answers its JDBC
     * URL. For a test of a migration's backfill (TC-REP-001-10): migrate it with [migrate] up to the version before, write the rows
     * the backfill reads with [superuserConnection], then migrate the rest. Nothing drops it: it lives as long as the container.
     */
    fun scratchDatabase(name: String): String {
        require(name.matches(Regex("^[a-z][a-z0-9_]{0,40}$"))) { "a plain database name" }
        val url = "jdbc:postgresql://${container.host}:${container.getMappedPort(POSTGRES_PORT)}/$name"
        superuserConnection(container.jdbcUrl).use { it.createStatement().execute("CREATE DATABASE $name OWNER $OWNER_USER") }
        superuserConnection(url).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("ALTER SCHEMA public OWNER TO $OWNER_USER")
                statement.execute("REVOKE ALL ON DATABASE $name FROM PUBLIC")
                statement.execute("GRANT CONNECT ON DATABASE $name TO $APP_USER")
                statement.execute("REVOKE ALL ON SCHEMA public FROM PUBLIC")
                statement.execute("ALTER DEFAULT PRIVILEGES FOR ROLE $OWNER_USER REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC")
            }
        }
        return url
    }

    /** Applies `../db/migrations` to the database at [url] as the owner, up to the version [target] (every one when null). */
    fun migrate(
        url: String,
        target: String? = null,
    ) {
        Flyway
            .configure()
            .dataSource(url, OWNER_USER, OWNER_PASSWORD)
            .locations("filesystem:../db/migrations")
            .validateMigrationNaming(true)
            .cleanDisabled(true)
            .apply { if (target != null) target(target) }
            .load()
            .migrate()
    }

    /**
     * A connection as the container's superuser to the database at [url], for the fixtures of a migration test only: they are rows
     * as an earlier version of the schema held them, written with `session_replication_role = replica` (no trigger, no foreign key).
     *
     * **Migration tests only.** A superuser bypasses row-level security, so a query on this connection sees and writes every
     * tenant's rows: an `api` test that used it would pass while proving nothing about tenancy (ADR-0004). `api` tests connect as
     * `bba_app` and write their fixtures as the owner role (`TestTenants`), both under RLS.
     */
    fun superuserConnection(url: String): Connection = DriverManager.getConnection(url, SUPERUSER, SUPERUSER_PASSWORD)

    private fun startAndMigrate(): PostgreSQLContainer {
        val postgres =
            PostgreSQLContainer("postgres:18-alpine")
                .withDatabaseName("bba")
                .withUsername(SUPERUSER)
                .withPassword(SUPERUSER_PASSWORD)
                .withEnv("BBA_OWNER_PASSWORD", OWNER_PASSWORD)
                .withEnv("BBA_APP_PASSWORD", APP_PASSWORD)
                .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("../db/bootstrap/010-roles.sh"), FILE_MODE_EXECUTABLE),
                    "/docker-entrypoint-initdb.d/010-roles.sh",
                )
        postgres.start()

        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, OWNER_USER, OWNER_PASSWORD)
            .locations("filesystem:../db/migrations")
            .validateMigrationNaming(true)
            .cleanDisabled(true)
            .load()
            .migrate()

        return postgres
    }
}
