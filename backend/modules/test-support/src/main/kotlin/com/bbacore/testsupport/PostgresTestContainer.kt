package com.bbacore.testsupport

import org.flywaydb.core.Flyway
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.MountableFile
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicBoolean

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

    private val ownerPool = ConnectionPool(OWNER_USER, OWNER_PASSWORD)
    private val appPool = ConnectionPool(APP_USER, APP_PASSWORD)

    /**
     * A connection as the schema owner, for fixtures that the application role is not allowed to write. Close it with `.use {}`
     * as any connection: the close resets the session and keeps the physical connection for the next caller ([ConnectionPool]).
     */
    fun ownerConnection(): Connection = ownerPool.borrow()

    /**
     * A plain connection as the application role, outside Spring, for checks of what the role may call. Closed and reused as
     * [ownerConnection].
     */
    fun appConnection(): Connection = appPool.borrow()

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

    /**
     * A small per-JVM pool of physical connections to the shared container, one per role, behind [ownerConnection] and
     * [appConnection].
     *
     * Why: fixture helpers (`TestTenants`, `LedgerSeed`, ...) open a connection per call and close it with `.use {}`. Every closed
     * TCP connection sits in TIME_WAIT for 30 s on macOS (`net.inet.tcp.msl` 15000), and the machine has only 16,384 ephemeral
     * ports (49152-65535). Normal runs rerun a few modules and never notice, but `./gradlew check --rerun-tasks` runs every
     * module at once and failed 488 tests with `BindException: Can't assign requested address` (2026-12-23).
     *
     * A handle is a [Proxy] over the physical connection. Its `close()` resets the session so the next caller sees a fresh one
     * (rollback, autocommit, read-only, isolation, then `DISCARD ALL`: temp tables, session advisory locks, GUCs, role and prepared
     * statements) and keeps the connection idle, at most [MAX_IDLE]; a connection that fails the reset or is no longer valid is
     * really closed and never pooled. After `close()` the handle throws on every method except `isClosed()`.
     */
    private class ConnectionPool(
        private val user: String,
        private val password: String,
    ) {
        private val idle = ConcurrentLinkedDeque<Connection>()

        fun borrow(): Connection {
            val physical = takeIdle() ?: DriverManager.getConnection(jdbcUrl, user, password)
            return Proxy.newProxyInstance(
                Connection::class.java.classLoader,
                arrayOf(Connection::class.java),
                Handle(physical, this),
            ) as Connection
        }

        private fun takeIdle(): Connection? {
            while (true) {
                val candidate = idle.pollFirst() ?: return null
                if (runCatching { !candidate.isClosed && candidate.isValid(VALID_TIMEOUT_SECONDS) }.getOrDefault(false)) return candidate
                discard(candidate)
            }
        }

        fun giveBack(physical: Connection) {
            if (!reset(physical) || idle.size >= MAX_IDLE) {
                discard(physical)
                return
            }
            idle.offerFirst(physical)
        }

        private fun reset(physical: Connection): Boolean =
            try {
                if (physical.isClosed) {
                    false
                } else {
                    if (!physical.autoCommit) {
                        physical.rollback()
                        physical.autoCommit = true
                    }
                    if (physical.isReadOnly) physical.isReadOnly = false
                    if (physical.transactionIsolation != Connection.TRANSACTION_READ_COMMITTED) {
                        physical.transactionIsolation = Connection.TRANSACTION_READ_COMMITTED
                    }
                    physical.createStatement().use { it.execute("DISCARD ALL") }
                    physical.clearWarnings()
                    true
                }
            } catch (_: SQLException) {
                false
            }

        private fun discard(physical: Connection) {
            runCatching { physical.close() }
        }

        private companion object {
            const val MAX_IDLE = 8
            const val VALID_TIMEOUT_SECONDS = 1
        }
    }

    private class Handle(
        private val physical: Connection,
        private val pool: ConnectionPool,
    ) : InvocationHandler {
        private val closed = AtomicBoolean(false)

        override fun invoke(
            proxy: Any,
            method: Method,
            args: Array<out Any?>?,
        ): Any? {
            val plain = method.parameterCount == 0
            if (plain && method.name == "isClosed") return closed.get()
            if (plain && method.name == "close") {
                if (closed.compareAndSet(false, true)) pool.giveBack(physical)
                return null
            }
            if (plain && method.name == "hashCode") return System.identityHashCode(proxy)
            if (method.name == "equals" && method.parameterCount == 1) return proxy === args?.get(0)
            if (closed.get()) throw SQLException("connection closed")
            return try {
                method.invoke(physical, *(args ?: emptyArray()))
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        }
    }
}
