package com.bbacore.platform.files

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.DeclaredPart
import com.bbacore.platform.api.files.FilePolicy
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.files.PreparedUpload
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.NoSuchKeyException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

/** The file store itself (ADR-0019), below any owner's endpoint: the tenant's prefix and the nightly clean-up. */
class FileStorageTest : AbstractApiTest() {
    @Autowired private lateinit var storage: FileStorage

    @Autowired private lateinit var s3FileStorage: S3FileStorage

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var s3: S3Client

    @Autowired private lateinit var bucket: StorageBucket

    @Autowired private lateinit var jdbc: JdbcClient

    private val http = HttpClient.newHttpClient()
    private val policy = FilePolicy(setOf(FileStorage.JPEG), 1_000)
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(60)

    private fun prepare(tenant: UUID): PreparedUpload =
        tenantTransaction.execute(tenant) {
            storage.prepare("test-file", OWNER, ASKER, listOf(DeclaredPart("photo", FileStorage.JPEG, jpeg.size.toLong(), policy)))
        }

    private fun send(upload: PreparedUpload) {
        val target = checkNotNull(upload.parts["photo"])
        val request =
            HttpRequest
                .newBuilder(URI.create(target.url))
                .apply { target.headers.forEach { (name, value) -> header(name, value) } }
                .PUT(HttpRequest.BodyPublishers.ofByteArray(jpeg))
                .build()
        assertEquals(200, http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
    }

    private fun attach(
        tenant: UUID,
        upload: PreparedUpload,
    ): UUID =
        tenantTransaction.execute(tenant) {
            checkNotNull(storage.attach(upload.uploadId, "test-file", OWNER, ASKER, mapOf("photo" to policy))["photo"]).id
        }

    private fun keyOf(
        tenant: UUID,
        upload: PreparedUpload,
    ): String =
        TestTenants.query(tenant, "SELECT object_key FROM stored_file WHERE upload_id = '${upload.uploadId}'").single()["object_key"]
            as String

    private fun stored(key: String): Boolean =
        try {
            s3.headObject { it.bucket(bucket.name).key(key) }
            true
        } catch (_: NoSuchKeyException) {
            false
        }

    private fun statusOf(
        tenant: UUID,
        upload: PreparedUpload,
    ): String? =
        TestTenants.query(tenant, "SELECT status FROM stored_file WHERE upload_id = '${upload.uploadId}'").singleOrNull()?.get("status")
            as String?

    @Test
    fun `TC-INV-017-08 the store refuses a key outside the tenant`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        val upload = prepare(b)
        val bKey = keyOf(b, upload)
        tenantTransaction.execute(a) {
            assertThrows(IllegalStateException::class.java) { s3FileStorage.ownKey(bKey) }
            assertThrows(IllegalStateException::class.java) { s3FileStorage.ownKey("t/$b/test-file/x") }
            assertEquals(emptyMap<UUID, Any>(), storage.downloadLinks(listOf(UUID.randomUUID())))
        }
        tenantTransaction.execute(b) { assertEquals(bKey, s3FileStorage.ownKey(bKey)) }
        // The database refuses a row naming another company's key, whoever writes it.
        val refused =
            TestTenants.ownerAttempt(
                a,
                "INSERT INTO stored_file (id, tenant_id, upload_id, part, purpose, owner_id, object_key, content_type, size, expires_at, " +
                    "created_by) VALUES ('$OWNER', '$a', '$OWNER', 'photo', 'test-file', '$OWNER', 't/$b/test-file/$OWNER/$OWNER', " +
                    "'image/jpeg', 1, now(), '$ASKER')",
            )
        assertTrue(refused.orEmpty().contains("stored_file_key_ck"), refused)
    }

    @Test
    fun `TC-INV-017-09 the clean-up`() {
        val tenant = TestTenants.create()
        val expired = prepare(tenant).also { send(it) }
        val neverSent = prepare(tenant)
        val released = prepare(tenant).also { send(it) }
        val releasedId = attach(tenant, released)
        tenantTransaction.execute(tenant) { storage.release(listOf(releasedId)) }
        val attached = prepare(tenant).also { send(it) }
        attach(tenant, attached)
        clock.advance(Duration.ofMinutes(60))
        val inGrace = prepare(tenant).also { send(it) } // expired at the run, but less than an hour ago
        clock.advance(Duration.ofMinutes(16))
        val fresh = prepare(tenant).also { send(it) }
        val keys = listOf(expired, neverSent, released, attached, inGrace, fresh).associateWith { keyOf(tenant, it) }

        val removed = storage.purge(tenant, clock.instant(), 100)

        assertEquals(3, removed)
        listOf(expired, neverSent, released).forEach {
            assertNull(statusOf(tenant, it))
            assertEquals(false, stored(keys.getValue(it)))
        }
        assertEquals("ATTACHED", statusOf(tenant, attached))
        listOf(attached, inGrace, fresh).forEach { assertEquals(true, stored(keys.getValue(it))) }
        assertEquals("PENDING", statusOf(tenant, inGrace))
        assertEquals("PENDING", statusOf(tenant, fresh))
        assertEquals(0, storage.purge(tenant, clock.instant(), 100), "a second run removes nothing")
    }

    @Test
    fun `the register's guard, as every role`() {
        val tenant = TestTenants.create()
        val upload = prepare(tenant).also { send(it) }
        val id = attach(tenant, upload)
        val where = "WHERE id = '$id'"

        fun refused(sql: String) = TestTenants.ownerAttempt(tenant, sql).orEmpty()
        assertTrue(refused("UPDATE stored_file SET size = 999999, version = version + 1 $where").contains("only the status changes"))
        assertTrue(refused("UPDATE stored_file SET expires_at = now() + interval '100 years', version = version + 1 $where").isNotEmpty())
        assertTrue(refused("UPDATE stored_file SET status = 'ATTACHED' $where").contains("cannot become"))
        assertTrue(refused("UPDATE stored_file SET status = 'RELEASED', released_at = now() $where").contains("bumps the version"))
        assertTrue(refused("DELETE FROM stored_file $where").contains("released before it is deleted"))
        assertTrue(
            refused(
                "INSERT INTO stored_file (id, tenant_id, upload_id, part, purpose, owner_id, object_key, content_type, size, expires_at, " +
                    "created_by, status) VALUES ('$OWNER', '$tenant', '$OWNER', 'photo', 'test-file', '$OWNER', " +
                    "'t/$tenant/test-file/$OWNER/$OWNER', 'image/jpeg', 1, now(), '$ASKER', 'ATTACHED')",
            ).contains("written PENDING"),
        )
        // Released, a row moves no more.
        tenantTransaction.execute(tenant) { storage.release(listOf(id)) }
        assertTrue(refused("UPDATE stored_file SET status = 'ATTACHED', released_at = NULL, version = version + 1 $where").isNotEmpty())
        // The application may change the status columns only.
        val denied =
            runCatching {
                tenantTransaction.execute(tenant) {
                    jdbc.sql("UPDATE stored_file SET object_key = object_key, version = version + 1 $where").update()
                }
            }.exceptionOrNull()
        assertTrue(generateSequence(denied) { it.cause }.any { it.message.orEmpty().contains("permission denied") }, denied.toString())
    }

    @Test
    fun `the signatures of the types read`() {
        assertEquals(FileStorage.JPEG, FileSignatures.typeOf(jpeg))
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0)
        assertEquals(FileStorage.PNG, FileSignatures.typeOf(png))
        assertEquals(FileStorage.WEBP, FileSignatures.typeOf("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.US_ASCII)))
        assertEquals(FileStorage.PDF, FileSignatures.typeOf("%PDF-1.7\n%".toByteArray(Charsets.US_ASCII)))
        assertNull(FileSignatures.typeOf("%PDF".toByteArray(Charsets.US_ASCII)))
        assertNull(FileSignatures.typeOf("<html><body>".toByteArray()))
        assertNull(FileSignatures.typeOf(ByteArray(0)))
    }

    private val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(60)

    private fun putBytes(
        upload: PreparedUpload,
        bytes: ByteArray,
    ) {
        val target = checkNotNull(upload.parts["photo"])
        val request =
            HttpRequest
                .newBuilder(URI.create(target.url))
                .apply { target.headers.forEach { (name, value) -> header(name, value) } }
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes))
                .build()
        assertEquals(200, http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
    }

    /**
     * The ZIP signature types a file as an XLSX for every caller (the association's HR return needs it), so a ZIP passes only where the
     * policy allows XLSX: every other caller's policy (pagaré, supplier documents, invoice supports, photos, suspensions) lists images and
     * PDFs only, and a ZIP sent under any of those declarations is refused and its object deleted.
     */
    @Test
    fun `a ZIP is an XLSX only where the policy allows it`() {
        assertEquals(FileStorage.XLSX, FileSignatures.typeOf(zip))
        for (declared in listOf(FileStorage.JPEG, FileStorage.PNG, FileStorage.WEBP, FileStorage.PDF)) {
            val tenant = TestTenants.create()
            val only = FilePolicy(setOf(declared), 1_000)
            val upload =
                tenantTransaction.execute(tenant) {
                    storage.prepare("test-file", OWNER, ASKER, listOf(DeclaredPart("photo", declared, zip.size.toLong(), only)))
                }
            putBytes(upload, zip)
            val key = keyOf(tenant, upload)
            val refused =
                runCatching {
                    tenantTransaction.execute(tenant) { storage.attach(upload.uploadId, "test-file", OWNER, ASKER, mapOf("photo" to only)) }
                }.exceptionOrNull()
            assertTrue(refused is ApiException && refused.errorCode == GenericErrorCode.FILE_TYPE_NOT_ALLOWED, "$declared: $refused")
            assertFalse(stored(key), "the refused object is deleted")
        }
        // A declaration of XLSX under a policy that does not list it is refused before any byte is sent.
        val tenant = TestTenants.create()
        val refused =
            runCatching {
                tenantTransaction.execute(tenant) {
                    storage.prepare("test-file", OWNER, ASKER, listOf(DeclaredPart("photo", FileStorage.XLSX, 64, policy)))
                }
            }.exceptionOrNull()
        assertTrue(refused is ApiException && refused.errorCode == GenericErrorCode.FILE_TYPE_NOT_ALLOWED, "$refused")
        // Where the policy allows XLSX, a ZIP attaches.
        val both = FilePolicy(setOf(FileStorage.XLSX), 1_000)
        val upload =
            tenantTransaction.execute(tenant) {
                storage.prepare("test-file", OWNER, ASKER, listOf(DeclaredPart("photo", FileStorage.XLSX, zip.size.toLong(), both)))
            }
        putBytes(upload, zip)
        val attached =
            tenantTransaction.execute(tenant) { storage.attach(upload.uploadId, "test-file", OWNER, ASKER, mapOf("photo" to both)) }
        assertEquals(FileStorage.XLSX, checkNotNull(attached["photo"]).contentType)
    }

    @Test
    fun `a PDF's link downloads, an image's shows`() {
        val tenant = TestTenants.create()
        val pdf = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII) + ByteArray(40)
        val both = FilePolicy(setOf(FileStorage.PDF, FileStorage.JPEG), 1_000)
        val upload =
            tenantTransaction.execute(tenant) {
                storage.prepare(
                    "test-file",
                    OWNER,
                    ASKER,
                    listOf(
                        DeclaredPart("doc", FileStorage.PDF, pdf.size.toLong(), both),
                        DeclaredPart("photo", FileStorage.JPEG, jpeg.size.toLong(), both),
                    ),
                )
            }
        mapOf("doc" to pdf, "photo" to jpeg).forEach { (part, bytes) ->
            val target = checkNotNull(upload.parts[part])
            val request =
                HttpRequest
                    .newBuilder(URI.create(target.url))
                    .apply { target.headers.forEach { (name, value) -> header(name, value) } }
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes))
                    .build()
            assertEquals(200, http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
        }
        val links =
            tenantTransaction.execute(tenant) {
                val files = storage.attach(upload.uploadId, "test-file", OWNER, ASKER, mapOf("doc" to both, "photo" to both))
                val doc = checkNotNull(files["doc"]).id
                val photo = checkNotNull(files["photo"]).id
                storage.downloadLinks(listOf(doc, photo)).let { checkNotNull(it[doc]).url to checkNotNull(it[photo]).url }
            }
        assertTrue(links.first.contains("response-content-disposition=attachment"), links.first)
        assertTrue(!links.second.contains("response-content-disposition"), links.second)
        val fetched = http.send(HttpRequest.newBuilder(URI.create(links.first)).GET().build(), HttpResponse.BodyHandlers.ofByteArray())
        assertEquals(200, fetched.statusCode())
        assertEquals("attachment", fetched.headers().firstValue("Content-Disposition").orElse(null))
        assertEquals(FileStorage.PDF, fetched.headers().firstValue("Content-Type").orElse(null))
    }

    private companion object {
        val OWNER: UUID = UUID.fromString("0193d0a0-2b00-7a10-8c01-00000000f001")
        val ASKER: UUID = UUID.fromString("0193d0a0-2b00-7a10-8c01-00000000f002")
    }
}
