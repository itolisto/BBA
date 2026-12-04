package com.bbacore.testsupport

import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.utility.DockerImageName

/**
 * The one S3 stand-in every test shares (ADR-0019; ADR-0011 as amended): MinIO through the community build of the compose file,
 * started on first use. [AbstractIntegrationTest] points `bba.storage` at it; the application makes the bucket at start-up.
 */
object StorageTestContainer {
    const val ACCESS_KEY = "bba_storage_test"
    const val SECRET_KEY = "bba_storage_test_only"
    private const val PORT = 9000
    private const val IMAGE = "pgsty/silo:RELEASE.2026-09-16T00-00-00Z"

    private val container: GenericContainer<*> by lazy {
        GenericContainer(DockerImageName.parse(IMAGE))
            .withCommand("server", "/data")
            .withEnv("MINIO_ROOT_USER", ACCESS_KEY)
            .withEnv("MINIO_ROOT_PASSWORD", SECRET_KEY)
            .withExposedPorts(PORT)
            .waitingFor(Wait.forHttp("/minio/health/live").forPort(PORT))
            .also { it.start() }
    }

    /** `http://host:port`, the address the application and the tests reach it at. */
    val endpoint: String get() = "http://${container.host}:${container.getMappedPort(PORT)}"
}
