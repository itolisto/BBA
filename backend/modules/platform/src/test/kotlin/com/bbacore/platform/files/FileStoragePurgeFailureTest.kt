package com.bbacore.platform.files

import com.bbacore.platform.api.files.DeclaredPart
import com.bbacore.platform.api.files.FilePolicy
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doCallRealMethod
import org.mockito.Mockito.doThrow
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.S3Exception
import java.time.Duration
import java.util.UUID
import java.util.function.Consumer

/**
 * The purge keeps a row whose object the store would not delete (db review of 2026-12-04, B1): no object is ever left without its
 * row. Its own class because it spies on the S3 client, which gives it a Spring context of its own.
 */
class FileStoragePurgeFailureTest : AbstractApiTest() {
    @MockitoSpyBean private lateinit var s3: S3Client

    @Autowired private lateinit var storage: FileStorage

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Test
    fun `a row stays while the store refuses to delete its object`() {
        val tenant = TestTenants.create()
        val policy = FilePolicy(setOf(FileStorage.JPEG), 1_000)
        val owner = UUID.randomUUID()
        repeat(2) {
            tenantTransaction.execute(tenant) {
                storage.prepare("test-file", owner, owner, listOf(DeclaredPart("photo", FileStorage.JPEG, 10, policy)))
            }
        }
        clock.advance(Duration.ofMinutes(76))
        try {
            doThrow(S3Exception.builder().statusCode(503).build()).`when`(s3).deleteObject(any<Consumer<DeleteObjectRequest.Builder>>())
            assertEquals(0, storage.purge(tenant, clock.instant(), 100))
            assertEquals(2, TestTenants.query(tenant, "SELECT id FROM stored_file").size, "both rows kept")
        } finally {
            doCallRealMethod().`when`(s3).deleteObject(any<Consumer<DeleteObjectRequest.Builder>>())
        }
        assertEquals(2, storage.purge(tenant, clock.instant(), 100), "the next run deletes them")
        assertEquals(0, TestTenants.query(tenant, "SELECT id FROM stored_file").size)
    }
}
