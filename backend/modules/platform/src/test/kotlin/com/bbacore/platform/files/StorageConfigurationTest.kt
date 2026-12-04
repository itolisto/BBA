package com.bbacore.platform.files

import com.bbacore.platform.web.HttpProperties
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client

/** ADR-0019, "Configuration": a deployment without a bucket does not start, and only dev and test make the bucket themselves. */
class StorageConfigurationTest {
    private val configuration = StorageConfiguration()

    @Test
    fun `no bucket, no start`() {
        val refused = assertThrows(IllegalStateException::class.java) { configuration.s3Client(StorageProperties(bucket = " ")) }
        assertEquals("bba.storage.bucket is required (ADR-0019)", refused.message)
    }

    @Test
    fun `the bucket is never made under prod`() {
        val s3 =
            S3Client
                .builder()
                .region(Region.US_EAST_1)
                .credentialsProvider(AnonymousCredentialsProvider.create())
                .build()
        s3.use {
            val refused =
                assertThrows(IllegalStateException::class.java) {
                    configuration.storageBucket(
                        StorageProperties(bucket = "bba-files", createBucket = true),
                        HttpProperties(),
                        it,
                        MockEnvironment().apply { setActiveProfiles("prod") },
                    )
                }
            assertEquals("bba.storage.create-bucket is for dev and test only", refused.message)
            // Without it, prod only names the bucket (a deployment provisions it): no call to the store.
            assertEquals(
                "bba-files",
                configuration.storageBucket(StorageProperties(bucket = "bba-files"), HttpProperties(), it, MockEnvironment()).name,
            )
        }
    }
}
