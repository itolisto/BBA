package com.bbacore.partners.sup

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

/** UC-SUP-020..023 (slice T-SUP): a supplier's documents in the file store (BR-SUP-020, ADR-0019 as amended 2026-12-08). */
class SupplierDocumentApiTest : AbstractApiTest() {
    private val http = HttpClient.newHttpClient()
    private var nits = 7_000_000L

    /** A company: the assistant requests suppliers and attaches documents, the manager stops (no update), logistics holds both. */
    private inner class Company(
        val tenant: UUID = TestTenants.create(),
    ) {
        val assistant = signedIn(tenant, READ, CREATE, UPDATE)
        val manager = signedIn(tenant, READ, BLOCK)
        val logistics = signedIn(tenant, READ, UPDATE, BLOCK)
        val reader = signedIn(tenant, READ)

        /** A supplier requested by the assistant, pending validation. */
        fun supplier(): String {
            val nit = "${nits++}1"
            val body =
                """{"legalName":"Proveedor $nit, S.A.","nit":"$nit","fiscalVerified":true,"legalDocsReviewed":true,""" +
                    """"dueDiligenceDone":true,"conflictOfInterestReviewed":true,"paymentMethod":"CHEQUE",""" +
                    """"isrRegime":"UTILIDADES","vatRegime":"GENERAL_12"}"""
            return assistant
                .post(SUPPLIERS, body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .andExpect(status().isCreated)
                .read("$.id")
        }

        fun version(supplier: String): Int = reader.get("$SUPPLIERS/$supplier").read("$.version")

        /** Asked by [by], the bytes sent (unless [bytes] is null); answers the upload id. */
        fun upload(
            supplier: String,
            type: String = PDF_TYPE,
            bytes: ByteArray? = PDF,
            declaredSize: Int = (bytes ?: PDF).size,
            by: TestClient = assistant,
        ): String {
            val answer = by.post(uploads(supplier), declared(type, declaredSize)).andExpect(status().isCreated)
            if (bytes != null) assertEquals(200, put(answer.read("$.file.url"), type, bytes))
            return answer.read("$.uploadId")
        }

        fun attach(
            supplier: String,
            upload: String,
            name: String = "RTU actualizado",
            by: TestClient = assistant,
            version: Any = version(supplier),
        ): ResultActions = by.post(documents(supplier), """{"uploadId":"$upload","name":"$name"}""", ifMatch(version))

        /** A document attached; answers its id. */
        fun document(
            supplier: String,
            type: String = PDF_TYPE,
            bytes: ByteArray = PDF,
            name: String = "RTU actualizado",
        ): String = attach(supplier, upload(supplier, type, bytes), name).andExpect(status().isCreated).read("$.document.id")

        fun remove(
            supplier: String,
            document: String,
            reason: String = "Vencido",
            by: TestClient = logistics,
            version: Any = version(supplier),
        ): ResultActions = by.post("${documents(supplier)}/$document/remove", """{"reason":"$reason"}""", ifMatch(version))
    }

    private fun uploads(supplier: String) = "$SUPPLIERS/$supplier/documents/uploads"

    private fun documents(supplier: String) = "$SUPPLIERS/$supplier/documents"

    private fun declared(
        type: String,
        size: Int,
    ) = """{"file":{"contentType":"$type","size":$size}}"""

    private fun ifMatch(version: Any) = mapOf("If-Match" to "\"$version\"")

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

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun rows(
        tenant: UUID,
        supplier: String,
    ) = TestTenants.query(
        tenant,
        "SELECT id, file_id, name, removed_at, removed_reason FROM supplier_document WHERE supplier_id = '$supplier' ORDER BY id",
    )

    private fun fileStatus(
        tenant: UUID,
        upload: String,
    ): String? =
        TestTenants.query(tenant, "SELECT status FROM stored_file WHERE upload_id = '$upload'").singleOrNull()?.get("status") as String?

    @Test
    fun `TC-SUP-020-01 the list and its links`() {
        val c = Company()
        val supplier = c.supplier()
        val pdf = c.document(supplier, name = "RTU actualizado")
        clock.advance(Duration.ofMinutes(1))
        val png = c.document(supplier, PNG_TYPE, PNG, "Patente de comercio")
        val jpeg = c.document(supplier, JPEG_TYPE, JPEG, "Constancia vieja")
        c.remove(supplier, jpeg, "Reemplazada").andExpect(status().isOk)

        val answer = c.reader.get(documents(supplier)).andExpect(status().isOk)
        // Newest first; the two of the same instant by id, descending.
        val tied = listOf(png, jpeg).sortedDescending()
        assertEquals(tied + pdf, answer.read<List<String>>("$.items[*].id"))
        val items = answer.read<List<Map<String, Any?>>>("$.items").associateBy { it["id"] }
        val pdfLink = (items.getValue(pdf)["download"] as Map<*, *>)["url"] as String
        val pngLink = (items.getValue(png)["download"] as Map<*, *>)["url"] as String
        assertTrue(pdfLink.contains("response-content-disposition=attachment"), pdfLink)
        assertFalse(pngLink.contains("response-content-disposition"), pngLink)
        assertEquals("attachment", fetch(pdfLink).headers().firstValue("Content-Disposition").orElse(null))
        assertEquals(PNG.toList(), fetch(pngLink).body().toList())
        items.getValue(pdf).let {
            assertEquals("VIGENTE", it["status"])
            assertEquals(PDF_TYPE, it["contentType"])
            assertEquals(PDF.size, (it["size"] as Number).toInt())
            assertNotNull((it["createdBy"] as Map<*, *>)["name"])
        }
        items.getValue(jpeg).let {
            assertEquals("RETIRADO", it["status"])
            assertNull(it["download"])
            assertEquals("Reemplazada", it["removedReason"])
            assertNotNull(it["removedAt"])
            assertNotNull((it["removedBy"] as Map<*, *>)["name"])
        }
    }

    @Test
    fun `TC-SUP-020-02 sort, permission, not found, tenant isolation`() {
        val c = Company()
        val supplier = c.supplier()
        c.document(supplier, name = "b documento")
        c.document(supplier, name = "A documento")
        assertEquals(
            listOf("A documento", "b documento"),
            c.reader
                .get(documents(supplier), "sort" to "name")
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].name"),
        )
        c.reader.get(documents(supplier), "sort" to "size").expectError(400, "SORT_FIELD_INVALID")
        c.reader.get(documents(supplier), "page" to "1").expectError(400, "QUERY_PARAM_INVALID")
        signedIn(c.tenant, UPDATE).get(documents(supplier)).expectError(403, "AUTH_FORBIDDEN")
        Company().reader.get(documents(supplier)).expectError(404, "RESOURCE_NOT_FOUND")
        c.reader.get(documents("abc")).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-SUP-021-01 the link`() {
        val c = Company()
        val supplier = c.supplier()
        val answer = c.assistant.post(uploads(supplier), declared(PDF_TYPE, PDF.size)).andExpect(status().isCreated)
        assertEquals(PDF_TYPE, answer.read<String>("$.file.headers['Content-Type']"))
        val upload = answer.read<String>("$.uploadId")
        val row =
            TestTenants
                .query(c.tenant, "SELECT status, purpose, part, object_key FROM stored_file WHERE upload_id = '$upload'")
                .single()
        assertEquals("PENDING", row["status"])
        assertEquals("supplier-document", row["purpose"])
        assertEquals("file", row["part"])
        assertTrue((row["object_key"] as String).startsWith("t/${c.tenant}/supplier-document/$supplier/"), row.toString())
        assertEquals(0, auditEvents(c.tenant, "supplier_document.attach").size)
    }

    @Test
    fun `TC-SUP-021-02 types, sizes, body, permission, isolation`() {
        val c = Company()
        val supplier = c.supplier()
        c.assistant.post(uploads(supplier), declared("text/html", 10)).expectError(422, "FILE_TYPE_NOT_ALLOWED").let {
            assertEquals("file", it.read<String>("$.params.part"))
            assertEquals(listOf(PDF_TYPE, JPEG_TYPE, PNG_TYPE, WEBP_TYPE), it.read<List<String>>("$.params.allowed"))
        }
        c.assistant
            .post(uploads(supplier), declared(PDF_TYPE, 10_000_001))
            .expectError(422, "FILE_TOO_LARGE")
            .andExpect(jsonPath("$.params.max").value(10_000_000))
        c.assistant.post(uploads(supplier), "{}").expectError(400, "VALIDATION_FAILED")
        c.assistant.post(uploads(supplier), declared(PDF_TYPE, 0)).expectError(400, "VALIDATION_FAILED")
        c.assistant.post(uploads(supplier), """{"file":{"contentType":"$PDF_TYPE","size":5},"x":1}""").expectError(400, "VALIDATION_FAILED")
        c.reader.post(uploads(supplier), declared(PDF_TYPE, 5)).expectError(403, "AUTH_FORBIDDEN")
        Company().assistant.post(uploads(supplier), declared(PDF_TYPE, 5)).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(0, TestTenants.query(c.tenant, "SELECT id FROM stored_file").size, "no row written")
    }

    @Test
    fun `TC-SUP-022-01 a PDF attached`() {
        val c = Company()
        val supplier = c.supplier()
        val before = c.reader.get("$SUPPLIERS/$supplier").read<Map<String, Any?>>("$")
        val upload = c.upload(supplier)
        val answer =
            c
                .attach(supplier, upload, "  RTU actualizado  ")
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"${before["version"] as Int + 1}\""))
        assertEquals(before["version"] as Int + 1, answer.read<Int>("$.supplier.version"))
        assertEquals("RTU actualizado", answer.read<String>("$.document.name"))
        assertEquals("VIGENTE", answer.read<String>("$.document.status"))
        assertEquals(PDF_TYPE, answer.read<String>("$.document.contentType"))
        assertEquals(PDF.size, answer.read<Int>("$.document.size"))
        assertEquals("ATTACHED", fileStatus(c.tenant, upload))
        val after = c.reader.get("$SUPPLIERS/$supplier").read<Map<String, Any?>>("$")
        listOf("status", "fiscalVerified", "legalDocsReviewed", "dueDiligenceDone", "conflictOfInterestReviewed").forEach {
            assertEquals(before[it], after[it], it)
        }
        val event = auditEvents(c.tenant, "supplier_document.attach").single()
        assertEquals("INFO", event.severity)
        listOf(before["code"] as String, "RTU actualizado", PDF_TYPE, "\"size\": ${PDF.size}").forEach {
            assertTrue(event.after.orEmpty().contains(it), event.after)
        }
    }

    @Test
    fun `TC-SUP-022-02 the bytes are checked`() {
        val c = Company()
        val supplier = c.supplier()
        val missing = c.upload(supplier, bytes = null, declaredSize = PDF.size)
        c.attach(supplier, missing).expectError(422, "FILE_NOT_UPLOADED")
        val html = "<html><body>x</body></html>".toByteArray()
        c.attach(supplier, c.upload(supplier, PDF_TYPE, html)).expectError(422, "FILE_TYPE_NOT_ALLOWED")
        c.attach(supplier, c.upload(supplier, PNG_TYPE, PDF)).expectError(422, "FILE_TYPE_NOT_ALLOWED")
        assertEquals(0, rows(c.tenant, supplier).size)
        assertEquals("PENDING", fileStatus(c.tenant, missing))
    }

    @Test
    fun `TC-SUP-022-03 the limit of 30`() {
        val c = Company()
        val supplier = c.supplier()
        val first = (1..30).map { c.document(supplier, name = "Documento $it") }
        val extra = c.upload(supplier)
        c.attach(supplier, extra).expectError(422, "SUP_DOCUMENT_LIMIT").andExpect(jsonPath("$.params.max").value(30))
        assertEquals("PENDING", fileStatus(c.tenant, extra), "the upload waits for the clean-up")
        c.remove(supplier, first.first()).andExpect(status().isOk)
        c.attach(supplier, extra).andExpect(status().isCreated)
        assertEquals(31, rows(c.tenant, supplier).size)
    }

    @Test
    fun `TC-SUP-022-04 another supplier's or person's upload, a replay, a stale version`() {
        val c = Company()
        val a = c.supplier()
        val b = c.supplier()
        val upload = c.upload(a)
        c.attach(b, upload).expectError(422, "FILE_UPLOAD_NOT_FOUND")
        c.attach(a, upload, by = c.logistics).expectError(422, "FILE_UPLOAD_NOT_FOUND")
        c.attach(a, upload, version = 0).expectError(412, "VERSION_CONFLICT")
        c.attach(a, upload).andExpect(status().isCreated)
        c.attach(a, upload).expectError(422, "FILE_UPLOAD_NOT_FOUND")
        assertEquals(1, rows(c.tenant, a).size)
        c.assistant.post(documents(a), """{"uploadId":"$upload","name":"x"}""").expectError(428, "VERSION_REQUIRED")
        c.attach(a, upload, name = "").expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-SUP-023-01 removed`() {
        val c = Company()
        val supplier = c.supplier()
        val upload = c.upload(supplier)
        val document = c.attach(supplier, upload, "Constancia").andExpect(status().isCreated).read<String>("$.document.id")
        val version = c.version(supplier)
        val answer = c.remove(supplier, document, "Vencida").andExpect(status().isOk)
        assertEquals(version + 1, answer.read<Int>("$.supplier.version"))
        assertEquals("RETIRADO", answer.read<String>("$.document.status"))
        assertEquals("Vencida", answer.read<String>("$.document.removedReason"))
        assertNull(answer.read<Any?>("$.document.download"))
        val row = rows(c.tenant, supplier).single()
        assertNull(row["file_id"])
        assertNotNull(row["removed_at"])
        assertEquals("RELEASED", fileStatus(c.tenant, upload))
        val event = auditEvents(c.tenant, "supplier_document.remove").single()
        assertEquals("WARNING", event.severity)
        listOf("Constancia", "Vencida", "RETIRADO").forEach { assertTrue(event.after.orEmpty().contains(it), event.after) }
    }

    @Test
    fun `TC-SUP-023-02 both permissions`() {
        val c = Company()
        val supplier = c.supplier()
        val document = c.document(supplier)
        val version = c.version(supplier)
        c.remove(supplier, document, by = c.assistant).expectError(403, "AUTH_FORBIDDEN").let {
            assertEquals("supplier.block", it.read<String>("$.params.permission"))
        }
        c.remove(supplier, document, by = c.manager).expectError(403, "AUTH_FORBIDDEN").let {
            assertEquals("supplier.update", it.read<String>("$.params.permission"))
        }
        assertEquals(version, c.version(supplier))
        assertNull(rows(c.tenant, supplier).single()["removed_at"])
    }

    @Test
    fun `TC-SUP-023-03 twice, stale, another supplier's, isolation`() {
        val c = Company()
        val a = c.supplier()
        val b = c.supplier()
        val document = c.document(a)
        val ofB = c.document(b)
        c.remove(a, document, version = 0).expectError(412, "VERSION_CONFLICT")
        c.remove(a, document).andExpect(status().isOk)
        c.remove(a, document).expectError(409, "SUP_DOCUMENT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("RETIRADO"))
        c.remove(a, ofB).expectError(404, "RESOURCE_NOT_FOUND")
        val other = Company()
        c.remove(a, document, by = other.logistics, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        c.remove(a, "abc").expectError(404, "RESOURCE_NOT_FOUND")
        c.remove(a, ofB, reason = "").expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-SUP-023-04 the database keeps the record`() {
        val c = Company()
        val supplier = c.supplier()
        val live = c.document(supplier, name = "Vigente")
        val removed = c.document(supplier, name = "Retirado")
        c.remove(supplier, removed).andExpect(status().isOk)

        fun refused(sql: String) = TestTenants.ownerAttempt(c.tenant, sql).orEmpty()
        assertTrue(refused("DELETE FROM supplier_document WHERE id = '$live'").contains("never deleted"))
        assertTrue(
            refused(
                "UPDATE supplier_document SET removed_at = NULL, removed_by = NULL, removed_reason = NULL, version = version + 1 " +
                    "WHERE id = '$removed'",
            ).contains("never changes"),
        )
        assertTrue(refused("UPDATE supplier_document SET name = 'Otro', version = version + 1 WHERE id = '$live'").contains("only change"))
        assertTrue(
            refused(
                "UPDATE supplier_document SET file_id = NULL, removed_at = now(), removed_by = created_by, version = version + 1 " +
                    "WHERE id = '$live'",
            ).contains("supplier_document_removed_ck"),
        )
        assertTrue(
            refused(
                "UPDATE supplier_document SET file_id = NULL, removed_at = now(), removed_by = created_by, " +
                    "removed_reason = ' Vencido ', version = version + 1 WHERE id = '$live'",
            ).contains("supplier_document_reason_ck"),
            "a reason is stored trimmed",
        )
        assertTrue(
            refused(
                "INSERT INTO supplier_document (tenant_id, supplier_id, file_id, name, content_type, size, created_by, updated_by) " +
                    "SELECT tenant_id, supplier_id, file_id, 'Copia', content_type, size, created_by, updated_by " +
                    "FROM supplier_document WHERE id = '$live'",
            ).contains("supplier_document_file_idx"),
            "a file is one document's",
        )
    }

    private companion object {
        const val SUPPLIERS = "/api/v1/suppliers"
        const val READ = "supplier.read"
        const val CREATE = "supplier.create"
        const val UPDATE = "supplier.update"
        const val BLOCK = "supplier.block"
        const val PDF_TYPE = "application/pdf"
        const val JPEG_TYPE = "image/jpeg"
        const val PNG_TYPE = "image/png"
        const val WEBP_TYPE = "image/webp"
        val PDF = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII) + ByteArray(200) { it.toByte() }
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(100)
        val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(100)
    }
}
