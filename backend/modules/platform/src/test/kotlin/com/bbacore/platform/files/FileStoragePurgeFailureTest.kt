package com.bbacore.platform.files

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.DeclaredPart
import com.bbacore.platform.api.files.FilePolicy
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doCallRealMethod
import org.mockito.Mockito.doThrow
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import software.amazon.awssdk.core.exception.SdkClientException
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.HeadObjectRequest
import software.amazon.awssdk.services.s3.model.S3Exception
import java.time.Duration
import java.util.UUID
import java.util.function.Consumer

/**
 * The store failing (db review of 2026-12-04): the purge keeps a row whose object the store would not delete (B1), so no object is
 * ever left without its row, and a confirm the store does not answer is a 503 that attaches nothing. Its own class because it spies on
 * the S3 client, which gives it a Spring context of its own.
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

    @Test
    fun `TC-INV-017-12 the store does not answer a confirm`() {
        val tenant = TestTenants.create()
        val policy = FilePolicy(setOf(FileStorage.JPEG), 1_000)
        val owner = UUID.randomUUID()
        val upload =
            tenantTransaction.execute(tenant) {
                storage.prepare("test-file", owner, owner, listOf(DeclaredPart("photo", FileStorage.JPEG, 10, policy)))
            }
        try {
            doThrow(SdkClientException.create("unreachable")).`when`(s3).headObject(any<Consumer<HeadObjectRequest.Builder>>())
            val refused =
                assertThrows(ApiException::class.java) {
                    tenantTransaction.execute(
                        tenant,
                    ) { storage.attach(upload.uploadId, "test-file", owner, owner, mapOf("photo" to policy)) }
                }
            assertEquals(GenericErrorCode.SERVICE_UNAVAILABLE, refused.errorCode)
            assertEquals("5", refused.headers["Retry-After"])
        } finally {
            doCallRealMethod().`when`(s3).headObject(any<Consumer<HeadObjectRequest.Builder>>())
        }
        assertEquals(
            listOf("PENDING"),
            TestTenants.query(tenant, "SELECT status FROM stored_file").map { it["status"] },
            "nothing attached",
        )
    }
}
