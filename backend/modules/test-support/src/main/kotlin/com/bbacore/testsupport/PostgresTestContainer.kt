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

    private val container: PostgreSQLContainer by lazy { startAndMigrate() }

    val jdbcUrl: String get() = container.jdbcUrl

    /** A connection as the schema owner, for fixtures that the application role is not allowed to write. */
    fun ownerConnection(): Connection = DriverManager.getConnection(jdbcUrl, OWNER_USER, OWNER_PASSWORD)

    /** A plain connection as the application role, outside Spring, for checks of what the role may call. */
    fun appConnection(): Connection = DriverManager.getConnection(jdbcUrl, APP_USER, APP_PASSWORD)

    private fun startAndMigrate(): PostgreSQLContainer {
        val postgres =
            PostgreSQLContainer("postgres:18-alpine")
                .withDatabaseName("bba")
                .withUsername("postgres")
                .withPassword("postgres_test_only")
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
