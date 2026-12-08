package com.bbacore.inventory.inv

import com.bbacore.platform.api.files.FileStorage
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** UC-INV-016..018 (slice 12a-3): a product's photo and its thumbnail in the file store (BR-INV-019, ADR-0019). */
class ProductPhotoApiTest : AbstractApiTest() {
    private val http = HttpClient.newHttpClient()

    @Autowired private lateinit var storage: FileStorage

    private fun company() = InventoryCompany { tenant, permissions -> signedIn(tenant, *permissions) }

    private fun uploads(product: String) = "/api/v1/products/$product/photo/uploads"

    private fun photoPath(product: String) = "/api/v1/products/$product/photo"

    private class Upload(
        val id: String,
        val photoUrl: String,
        val thumbnailUrl: String,
    )

    private fun body(
        photoType: String = JPEG_TYPE,
        photoSize: Int = PHOTO.size,
        thumbnailType: String = JPEG_TYPE,
        thumbnailSize: Int = THUMBNAIL.size,
    ) = """{"photo":{"contentType":"$photoType","size":$photoSize},"thumbnail":{"contentType":"$thumbnailType","size":$thumbnailSize}}"""

    private fun ask(
        by: TestClient,
        product: String,
        photoType: String = JPEG_TYPE,
        photo: ByteArray = PHOTO,
    ): Upload {
        val answer = by.post(uploads(product), body(photoType, photo.size)).andExpect(status().isCreated)
        assertEquals(photoType, answer.read<String>("$.photo.headers['Content-Type']"))
        return Upload(answer.read("$.uploadId"), answer.read("$.photo.url"), answer.read("$.thumbnail.url"))
    }

    private fun put(
        url: String,
        type: String,
        bytes: ByteArray,
    ): Int =
        http
            .send(
                HttpRequest
                    .newBuilder(URI.create(url))
                    .header("Content-Type", type)
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes))
                    .build(),
                HttpResponse.BodyHandlers.discarding(),
            ).statusCode()

    private fun fetch(url: String): HttpResponse<ByteArray> =
        http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray())

    /** Asked, both parts sent, as the browser does. */
    private fun sent(
        by: TestClient,
        product: String,
        photoType: String = JPEG_TYPE,
        photo: ByteArray = PHOTO,
    ): Upload =
        ask(by, product, photoType, photo).also {
            assertEquals(200, put(it.photoUrl, photoType, photo))
            assertEquals(200, put(it.thumbnailUrl, JPEG_TYPE, THUMBNAIL))
        }

    private fun confirm(
        by: TestClient,
        product: String,
        upload: String,
        version: Any,
    ): ResultActions = by.put(photoPath(product), """{"uploadId":"$upload"}""", "\"$version\"")

    private fun InventoryCompany.photographed(product: String = product()): String {
        val upload = sent(admin, product)
        confirm(admin, product, upload.id, version(product)).andExpect(status().isOk)
        return product
    }

    private fun files(
        tenant: UUID,
        upload: String,
    ) = TestTenants.query(
        tenant,
        "SELECT part, status, object_key, content_type, size, created_by, expires_at FROM stored_file " +
            "WHERE upload_id = '$upload' ORDER BY part",
    )

    @Test
    fun `TC-INV-016-01 the links`() {
        val c = company()
        val product = c.product()
        val answer = c.admin.post(uploads(product), body()).andExpect(status().isCreated)
        val upload = answer.read<String>("$.uploadId")
        val rows = files(c.tenant, upload)
        assertEquals(listOf("photo", "thumbnail"), rows.map { it["part"] })
        rows.forEach {
            assertEquals("PENDING", it["status"])
            assertTrue((it["object_key"] as String).startsWith("t/${c.tenant}/product-photo/$product/"), it.toString())
            assertEquals(JPEG_TYPE, it["content_type"])
        }
        assertEquals(listOf(PHOTO.size.toLong(), THUMBNAIL.size.toLong()), rows.map { (it["size"] as Number).toLong() })
        val expires = Instant.parse(answer.read("$.expiresAt"))
        assertTrue(Duration.between(clock.instant(), expires).toMinutes() in 14..15, expires.toString())
        listOf("$.photo.url", "$.thumbnail.url").forEach {
            assertTrue(answer.read<String>(it).contains("X-Amz-SignedHeaders=content-length%3Bcontent-type%3Bhost"), it)
        }
        assertEquals(200, put(answer.read("$.photo.url"), JPEG_TYPE, PHOTO))
        assertEquals(200, put(answer.read("$.thumbnail.url"), JPEG_TYPE, THUMBNAIL))
        assertEquals(0, auditEvents(c.tenant, "product.update").size, "nothing attached, nothing audited")
    }

    @Test
    fun `TC-INV-016-02 types and sizes refused`() {
        val c = company()
        val product = c.product()

        fun refusal(
            body: String,
            code: String,
        ) = c.admin
            .post(uploads(product), body)
            .expectError(422, code)
            .read<Map<String, Any?>>("$.params")
        refusal(body(photoType = "text/html"), "FILE_TYPE_NOT_ALLOWED").let {
            assertEquals("photo", it["part"])
            assertEquals(listOf("image/jpeg", "image/png", "image/webp"), it["allowed"])
        }
        // The store reads PDF since slice T-SUP; a product's photo still refuses it (BR-INV-019).
        assertEquals("photo", refusal(body(photoType = "application/pdf"), "FILE_TYPE_NOT_ALLOWED")["part"])
        assertEquals("thumbnail", refusal(body(thumbnailType = "image/png"), "FILE_TYPE_NOT_ALLOWED")["part"])
        refusal(body(photoSize = 10_000_001), "FILE_TOO_LARGE").let {
            assertEquals("photo", it["part"])
            assertEquals(10_000_000, (it["max"] as Number).toInt())
        }
        refusal(body(thumbnailSize = 200_001), "FILE_TOO_LARGE").let {
            assertEquals("thumbnail", it["part"])
            assertEquals(200_000, (it["max"] as Number).toInt())
        }
        assertEquals(0, TestTenants.query(c.tenant, "SELECT id FROM stored_file").size, "no row written")
    }

    @Test
    fun `TC-INV-016-03 the body`() {
        val c = company()
        val product = c.product()
        val missing = c.admin.post(uploads(product), """{"photo":{"contentType":"image/jpeg","size":10}}""")
        assertEquals(listOf("thumbnail"), missing.expectError(400, "VALIDATION_FAILED").fieldNames())
        val zero = c.admin.post(uploads(product), body(photoSize = 0)).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("photo.size"), zero.fieldNames())
        assertEquals(listOf("OUT_OF_RANGE"), zero.fieldCodes())
        val unknown = c.admin.post(uploads(product), body().dropLast(1) + ""","name":"x"}""").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("UNKNOWN_FIELD"), unknown.fieldCodes())
    }

    @Test
    fun `TC-INV-016-04 permission, not found and tenant isolation`() {
        val a = company()
        val product = a.product()
        val reader = signedIn(a.tenant, PRODUCT_READ)
        assertEquals(
            "product.update",
            reader.post(uploads(product), body()).expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"),
        )
        val stranger = signedIn(company().tenant, PRODUCT_READ, PRODUCT_UPDATE)
        listOf(product, UUID.randomUUID().toString(), "abc").forEach {
            stranger.post(uploads(it), body()).expectError(404, "RESOURCE_NOT_FOUND")
        }
        assertEquals(0, TestTenants.query(a.tenant, "SELECT id FROM stored_file").size)
    }

    @Test
    fun `TC-INV-017-02 set, then replace, audit`() {
        val c = company()
        val product = c.product()
        val first = sent(c.admin, product)
        val set = confirm(c.admin, product, first.id, 1).andExpect(status().isOk)
        assertEquals(2, set.read<Int>("$.version"))
        assertArrayEquals(PHOTO, fetch(set.read("$.photo.url")).body())
        assertArrayEquals(THUMBNAIL, fetch(set.read("$.photo.thumbnailUrl")).body())
        assertEquals(listOf("ATTACHED", "ATTACHED"), files(c.tenant, first.id).map { it["status"] })

        val second = sent(c.admin, product, PNG_TYPE, PNG)
        val replaced = confirm(c.admin, product, second.id, 2).andExpect(status().isOk)
        assertEquals(3, replaced.read<Int>("$.version"))
        assertArrayEquals(PNG, fetch(replaced.read("$.photo.url")).body())
        assertEquals(listOf("RELEASED", "RELEASED"), files(c.tenant, first.id).map { it["status"] })

        val events = auditEvents(c.tenant, "product.update")
        assertEquals(2, events.size)
        assertTrue(events[0].before!!.contains("\"photo\": null"), events[0].before)
        val firstPhoto = files(c.tenant, first.id).single { it["part"] == "photo" }["object_key"].toString().substringAfterLast('/')
        assertTrue(events[0].after!!.contains("\"photo\": \"$firstPhoto\""), events[0].after)
        assertTrue(events[1].before!!.contains("\"photo\": \"$firstPhoto\""), events[1].before)
    }

    @Test
    fun `TC-INV-017-03 uploads that cannot be used`() {
        val c = company()
        val product = c.product()
        val other = c.product()
        val colleague = signedIn(c.tenant, PRODUCT_READ, PRODUCT_UPDATE)
        val foreign = company()
        val foreignUpload = sent(foreign.admin, foreign.product())
        val ofOther = sent(c.admin, other)
        val byColleague = sent(colleague, product)
        val used = sent(c.admin, product)
        confirm(c.admin, product, used.id, 1).andExpect(status().isOk)
        listOf(UUID.randomUUID().toString(), ofOther.id, foreignUpload.id, byColleague.id, used.id).forEach {
            confirm(c.admin, product, it, 2).expectError(422, "FILE_UPLOAD_NOT_FOUND")
        }
        // Expired: 16 minutes later the asker signs in again (the access token lasts 15 minutes) and confirms.
        val asker = TestUsers.createUser(c.tenant, PRODUCT_READ, PRODUCT_UPDATE)
        val late = sent(client().also { it.signIn(asker.email) }, product)
        clock.advance(Duration.ofMinutes(16))
        val again = client().also { it.signIn(asker.email) }
        confirm(again, product, late.id, 2).expectError(422, "FILE_UPLOAD_NOT_FOUND")
        assertEquals(2, again.get("/api/v1/products/$product").read<Int>("$.version"), "the product unchanged")
        assertEquals(1, auditEvents(c.tenant, "product.update").size)
    }

    @Test
    fun `TC-INV-017-04 a part missing`() {
        val c = company()
        val product = c.product()
        val upload = ask(c.admin, product)
        assertEquals(200, put(upload.photoUrl, JPEG_TYPE, PHOTO))
        val refused = confirm(c.admin, product, upload.id, 1).expectError(422, "FILE_NOT_UPLOADED")
        assertEquals("thumbnail", refused.read<String>("$.params.part"))
        // The photo that was sent is gone from the store: a confirm again finds neither part.
        assertEquals("photo", confirm(c.admin, product, upload.id, 1).expectError(422, "FILE_NOT_UPLOADED").read<String>("$.params.part"))
        assertNull(c.admin.get("/api/v1/products/$product").read<Any?>("$.photo"))
    }

    @Test
    fun `TC-INV-017-05 bytes that are not an image`() {
        val c = company()
        val product = c.product()
        val text = "<html><script>alert(1)</script>".toByteArray().copyOf(PHOTO.size)
        val html = sent(c.admin, product, JPEG_TYPE, text)
        val refused = confirm(c.admin, product, html.id, 1).expectError(422, "FILE_TYPE_NOT_ALLOWED")
        assertEquals("photo", refused.read<String>("$.params.part"))
        assertEquals("photo", confirm(c.admin, product, html.id, 1).expectError(422, "FILE_NOT_UPLOADED").read<String>("$.params.part"))
        val mislabelled = sent(c.admin, product, PNG_TYPE, PHOTO)
        assertEquals(
            "photo",
            confirm(c.admin, product, mislabelled.id, 1).expectError(422, "FILE_TYPE_NOT_ALLOWED").read<String>("$.params.part"),
        )
        assertEquals(1, c.admin.get("/api/v1/products/$product").read<Int>("$.version"), "the product unchanged")
    }

    @Test
    fun `TC-INV-017-06 version and body`() {
        val c = company()
        val product = c.product()
        c.admin.patch("/api/v1/products/$product", """{"minimum":1000}""", "\"1\"").andExpect(status().isOk)
        val upload = sent(c.admin, product)
        assertEquals(2, confirm(c.admin, product, upload.id, 1).expectError(412, "VERSION_CONFLICT").read<Int>("$.params.current"))
        c.admin.put(photoPath(product), """{"uploadId":"${upload.id}"}""").expectError(428, "VERSION_REQUIRED")
        assertEquals(
            listOf("REQUIRED"),
            c.admin
                .put(photoPath(product), "{}", "\"2\"")
                .expectError(400, "VALIDATION_FAILED")
                .fieldCodes(),
        )
        assertEquals(
            listOf("INVALID_FORMAT"),
            c.admin
                .put(photoPath(product), """{"uploadId":"abc"}""", "\"2\"")
                .expectError(400, "VALIDATION_FAILED")
                .fieldCodes(),
        )
        assertEquals(listOf("PENDING", "PENDING"), files(c.tenant, upload.id).map { it["status"] })
    }

    @Test
    fun `TC-INV-017-07 permission and tenant isolation`() {
        val c = company()
        val product = c.product()
        val upload = sent(c.admin, product)
        val reader = signedIn(c.tenant, PRODUCT_READ)
        assertEquals(
            "product.update",
            confirm(reader, product, upload.id, 1).expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"),
        )
        confirm(signedIn(company().tenant, PRODUCT_READ, PRODUCT_UPDATE), product, upload.id, 1).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-INV-017-10 the thumbnail in the list`() {
        val c = company()
        val with = c.photographed(c.product(code = "F-1"))
        c.product(code = "F-2")
        val list = c.admin.get("/api/v1/products").andExpect(status().isOk)
        val items: List<Map<String, Any?>> = list.read("$.items")
        val first = items.single { it["id"] == with }["photo"] as Map<*, *>
        assertNull(first["url"])
        assertArrayEquals(THUMBNAIL, fetch(first["thumbnailUrl"] as String).body())
        val expires = Instant.parse(first["expiresAt"] as String)
        assertTrue(Duration.between(Instant.now(), expires).toMinutes() in 14..15, expires.toString())
        assertNull(items.single { it["id"] != with }["photo"])
    }

    @Test
    fun `TC-INV-017-11 the photo's links on the product`() {
        val c = company()
        val product = c.photographed()
        val reader = signedIn(c.tenant, PRODUCT_READ)
        val answer = reader.get("/api/v1/products/$product").andExpect(status().isOk)
        val photo = fetch(answer.read("$.photo.url"))
        assertArrayEquals(PHOTO, photo.body())
        assertEquals(JPEG_TYPE, photo.headers().firstValue("Content-Type").orElse(null))
        assertArrayEquals(THUMBNAIL, fetch(answer.read("$.photo.thumbnailUrl")).body())
        assertTrue(answer.read<String>("$.photo.url").contains("/t/${c.tenant}/product-photo/"))
        assertNull(reader.get("/api/v1/products/${c.product()}").read<Any?>("$.photo"))
    }

    @Test
    fun `TC-INV-018-02 remove, audit, nothing to remove`() {
        val c = company()
        val product = c.photographed()
        val upload = TestTenants.query(c.tenant, "SELECT DISTINCT upload_id FROM stored_file").single()["upload_id"]
        val removed = c.admin.delete(photoPath(product), "\"2\"").andExpect(status().isOk)
        assertNull(removed.read<Any?>("$.photo"))
        assertEquals(3, removed.read<Int>("$.version"))
        assertEquals(listOf("RELEASED", "RELEASED"), files(c.tenant, upload.toString()).map { it["status"] })
        val again = c.admin.delete(photoPath(product), "\"3\"").andExpect(status().isOk)
        assertEquals(3, again.read<Int>("$.version"))
        val events = auditEvents(c.tenant, "product.update")
        assertEquals(2, events.size, "the set and the removal, nothing for the second removal")
        assertTrue(events[1].after!!.contains("\"photo\": null"), events[1].after)
    }

    @Test
    fun `TC-INV-018-03 version, permission and tenant isolation`() {
        val c = company()
        val product = c.photographed()
        c.admin.patch("/api/v1/products/$product", """{"minimum":1000}""", "\"2\"").andExpect(status().isOk)
        assertEquals(
            3,
            c.admin
                .delete(photoPath(product), "\"2\"")
                .expectError(412, "VERSION_CONFLICT")
                .read<Int>("$.params.current"),
        )
        c.admin.delete(photoPath(product)).expectError(428, "VERSION_REQUIRED")
        assertEquals(
            "product.update",
            signedIn(
                c.tenant,
                PRODUCT_READ,
            ).delete(photoPath(product), "\"3\"").expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"),
        )
        signedIn(company().tenant, PRODUCT_READ, PRODUCT_UPDATE).delete(photoPath(product), "\"3\"").expectError(404, "RESOURCE_NOT_FOUND")
        assertNotNull(c.admin.get("/api/v1/products/$product").read<Any?>("$.photo"), "the photo kept")
    }

    @Test
    fun `the product names only its own attached upload, whoever writes it`() {
        val c = company()
        val product = c.product()
        val other = c.photographed()
        val pending = ask(c.admin, product)
        val ids = TestTenants.query(c.tenant, "SELECT id, part FROM stored_file WHERE upload_id = '${pending.id}' ORDER BY part")
        val (photo, thumbnail) = ids.map { it["id"] }
        val othersFiles = TestTenants.query(c.tenant, "SELECT photo_file_id, photo_thumbnail_id FROM product WHERE id = '$other'").single()

        fun refusedAtCommit(sql: String): String? = runCatching { c.owner(sql) }.exceptionOrNull()?.message
        assertTrue(
            refusedAtCommit(
                "UPDATE product SET photo_file_id = '$photo', photo_thumbnail_id = '$thumbnail', version = version + 1 WHERE id = '$product'",
            ).orEmpty()
                .contains("not its own attached upload"),
        )
        assertTrue(
            refusedAtCommit(
                "UPDATE product SET photo_file_id = '${othersFiles["photo_file_id"]}', " +
                    "photo_thumbnail_id = '${othersFiles["photo_thumbnail_id"]}', version = version + 1 WHERE id = '$product'",
            ).orEmpty()
                .contains("not its own attached upload"),
        )
        assertTrue(
            refusedAtCommit("UPDATE product SET photo_file_id = '$photo', version = version + 1 WHERE id = '$product'")
                .orEmpty()
                .contains("product_photo_pair_ck"),
        )
    }

    @Test
    fun `the purge leaves a released file its product still names, and takes the rest`() {
        val c = company()
        val named = c.photographed()
        val photo = TestTenants.query(c.tenant, "SELECT photo_file_id FROM product WHERE id = '$named'").single()["photo_file_id"]
        c.owner("UPDATE stored_file SET status = 'RELEASED', released_at = now(), version = version + 1 WHERE id = '$photo'")
        val abandoned = ask(c.admin, c.product())
        clock.advance(Duration.ofMinutes(76))

        val removed = storage.purge(c.tenant, clock.instant(), 100)

        assertEquals(2, removed, "the abandoned upload's two rows")
        assertEquals(0, TestTenants.query(c.tenant, "SELECT id FROM stored_file WHERE upload_id = '${abandoned.id}'").size)
        assertEquals("RELEASED", TestTenants.query(c.tenant, "SELECT status FROM stored_file WHERE id = '$photo'").single()["status"])
    }

    private fun InventoryCompany.owner(sql: String) {
        TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { it.execute(sql) } }
    }

    private companion object {
        const val JPEG_TYPE = "image/jpeg"
        const val PNG_TYPE = "image/png"
        val PHOTO = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(300) { it.toByte() }
        val THUMBNAIL = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDB.toByte()) + ByteArray(40)
        val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(120)
    }
}
