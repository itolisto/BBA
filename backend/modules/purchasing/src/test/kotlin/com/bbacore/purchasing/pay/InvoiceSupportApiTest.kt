package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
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
import java.util.UUID

/**
 * Slice 14b stage 2 (BR-PAY-041, ADR-0019 as amended): a non-FEL document's support, uploaded and confirmed for a supplier before
 * its invoice (UC-PAY-035, UC-PAY-036), cited by a NOFEL invoice (UC-PAY-003 revision 14b), reviewed by another person
 * (UC-PAY-037), listed by "Soporte por revisar" (UC-PAY-001), left out of the purchases book (UC-REP-001's own test), and released
 * by the nightly clean-up when never cited.
 */
class InvoiceSupportApiTest : AbstractApiTest() {
    @Autowired private lateinit var cleanup: InvoiceSupportCleanup

    private val http = HttpClient.newHttpClient()

    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun uploads(supplier: UUID) = "/api/v1/suppliers/$supplier/invoice-supports/uploads"

    private fun declared(
        type: String = PDF_TYPE,
        size: Int = PDF.size,
    ) = """{"file":{"contentType":"$type","size":$size}}"""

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

    /** Asked by [by] for [supplier], the bytes sent; answers the upload id. */
    private fun PayCompany.upload(
        by: TestClient = accountant,
        supplier: UUID = this.supplier,
        type: String = PDF_TYPE,
        bytes: ByteArray = PDF,
    ): String {
        val answer = by.post(uploads(supplier), declared(type, bytes.size)).andExpect(status().isCreated)
        assertEquals(200, put(answer.read("$.file.url"), type, bytes))
        return answer.read("$.uploadId")
    }

    private fun confirm(
        by: TestClient,
        upload: String,
    ): ResultActions = by.put("/api/v1/invoice-supports/$upload/confirm", "")

    /** A support confirmed by [by] for [supplier]; answers its file id. */
    private fun PayCompany.support(
        by: TestClient = accountant,
        supplier: UUID = this.supplier,
    ): String = confirm(by, upload(by, supplier)).andExpect(status().isOk).read("$.id")

    private fun PayCompany.nofel(
        support: String?,
        vatCredit: Boolean = false,
        extra: String = "",
    ): String =
        body(
            dteType = "NOFEL",
            vatCredit = vatCredit,
            extra = listOfNotNull(support?.let { """"supportFileId":"$it"""" }, extra.ifEmpty { null }).joinToString(","),
        )

    private fun review(
        by: TestClient,
        invoice: String,
        version: Any,
    ): ResultActions = by.post("$INVOICES/$invoice/support/review", "", ifMatch(version))

    @Test
    fun `TC-PAY-035-01 ask, send and confirm a support`() {
        val c = company()
        val upload = c.upload()
        val pending = c.query("SELECT purpose, part, owner_id, object_key, status FROM stored_file WHERE upload_id = ?::uuid", upload)
        assertEquals("invoice-support", pending.single()["purpose"])
        assertEquals("file", pending.single()["part"])
        assertEquals(c.supplier, pending.single()["owner_id"])
        assertEquals("PENDING", pending.single()["status"])
        assertTrue((pending.single()["object_key"] as String).contains("/invoice-support/${c.supplier}/"))
        val answer = confirm(c.accountant, upload).andExpect(status().isOk)
        assertEquals(c.supplier.toString(), answer.read("$.supplierId"))
        assertEquals(PDF_TYPE, answer.read("$.contentType"))
        assertNotNull(answer.read<String>("$.download.url"))
        assertEquals("ATTACHED", c.query("SELECT status FROM stored_file WHERE upload_id = ?::uuid", upload).single()["status"])
    }

    @Test
    fun `TC-PAY-035-02 the ask's refusals`() {
        val c = company()
        c.accountant.post(uploads(c.supplier), declared("text/plain", 10)).expectError(422, "FILE_TYPE_NOT_ALLOWED")
        c.accountant.post(uploads(c.supplier), declared(size = 10_000_001)).expectError(422, "FILE_TOO_LARGE")
        c.accountant.post(uploads(c.supplier), "{}").expectError(400, "VALIDATION_FAILED")
        c.accountant.post(uploads(UUID.randomUUID()), declared()).expectError(404, "RESOURCE_NOT_FOUND")
        c.accountant.post(uploads(company().supplier), declared()).expectError(404, "RESOURCE_NOT_FOUND")
        c.reader.post(uploads(c.supplier), declared()).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(0, c.query("SELECT id FROM stored_file WHERE purpose = 'invoice-support'").size)
    }

    @Test
    fun `TC-PAY-036-01 confirm records the event`() {
        val c = company()
        val id = c.support()
        val events = c.query("SELECT action FROM audit_event WHERE entity_id = ?::uuid ORDER BY occurred_at", id)
        assertEquals(listOf("invoice_support.confirm"), events.map { it["action"] })
    }

    @Test
    fun `TC-PAY-036-02 the confirm's refusals`() {
        val c = company()
        val other = signedIn(c.tenant, INV_READ, INV_POST)
        confirm(other, c.upload()).expectError(422, "FILE_UPLOAD_NOT_FOUND")
        confirm(c.accountant, c.upload(bytes = "not a pdf".toByteArray())).expectError(422, "FILE_TYPE_NOT_ALLOWED")
        val upload = c.upload()
        confirm(c.accountant, upload).andExpect(status().isOk)
        confirm(c.accountant, upload).expectError(422, "FILE_UPLOAD_NOT_FOUND")
        confirm(c.accountant, "not-an-id").expectError(422, "FILE_UPLOAD_NOT_FOUND")
    }

    @Test
    fun `TC-PAY-036-03 the clean-up releases a support never cited`() {
        val c = company()
        val cited = c.support()
        c.recorded(c.nofel(cited))
        val old = c.support()
        val recent = c.support()
        // Both confirmed 25 hours ago but the recent one (the register's own time, written as the owner).
        // A day back, past the file's own guard (lifted for that one statement, as the owner).
        c.owner(
            "ALTER TABLE stored_file DISABLE TRIGGER stored_file_guard_tg",
            "UPDATE stored_file SET created_at = created_at - interval '25 hours' WHERE id IN ('$cited', '$old')",
            "ALTER TABLE stored_file ENABLE TRIGGER stored_file_guard_tg",
        )
        cleanup.run()
        val states = c.query("SELECT id::text, status FROM stored_file WHERE purpose = 'invoice-support' ORDER BY id")
        assertEquals(
            mapOf(cited to "ATTACHED", old to "RELEASED", recent to "ATTACHED"),
            states.associate { it["id"] as String to it["status"] },
        )
        // The recent one is still citable; the released one is not.
        c.recorded(c.nofel(recent))
        c.record(c.nofel(old)).expectError(422, "PAY_SUPPORT_NOT_ALLOWED")
    }

    @Test
    fun `TC-PAY-003-55 a non-FEL document with its support`() {
        val c = company()
        val support = c.support()
        val id = c.recorded(c.nofel(support))
        val invoice = c.reader.get("$INVOICES/$id").andExpect(status().isOk)
        assertEquals("NOFEL", invoice.read("$.dteType"))
        assertEquals(PDF_TYPE, invoice.read("$.support.contentType"))
        assertEquals(PDF.size, invoice.read<Number>("$.support.size").toInt())
        assertNotNull(invoice.read<String>("$.support.download.url"))
        assertNull(invoice.read<Any?>("$.support.reviewedBy"))
        assertEquals(0, invoice.read<Number>("$.vat").toLong())
        // No IVA line: the expense at the whole amount against the payables.
        assertEquals(
            listOf(Codes.EXPENSE to 112_000L, Codes.SUPPLIERS to -112_000L),
            c.entryLines(c.entryOf(id)["id"]).map { it["code"] as String to (it["debit"] as Long) - (it["credit"] as Long) },
        )
        val after = c.query("SELECT after::text FROM audit_event WHERE entity_id = ?::uuid AND action = 'supplier_invoice.record'", id)
        assertTrue((after.single()["after"] as String).contains(support))
        // A DTE answers no support.
        val fact = c.recorded(c.body())
        assertNull(c.reader.get("$INVOICES/$fact").read<Any?>("$.support"))
    }

    @Test
    fun `TC-PAY-003-56 the non-FEL document's refusals`() {
        val c = company()
        val other = signedIn(c.tenant, INV_READ, INV_POST)
        c.record(c.nofel(null)).expectError(422, "PAY_SUPPORT_REQUIRED")
        c.record(c.nofel(c.support(), vatCredit = true)).expectError(422, "PAY_VAT_CREDIT_NOT_ALLOWED")
        val authorized = c.record(c.nofel(c.support(), extra = """"dteAuthorization":"${UUID.randomUUID()}""""))
        assertEquals(listOf("dteAuthorization" to "NOT_ALLOWED_VALUE"), authorized.expectError(400, "VALIDATION_FAILED").fieldErrors())
        val onFact = c.record(c.body(extra = """"supportFileId":"${c.support()}""""))
        assertEquals(listOf("supportFileId" to "NOT_ALLOWED_VALUE"), onFact.expectError(400, "VALIDATION_FAILED").fieldErrors())
        val unknown = c.record(c.nofel(UUID.randomUUID().toString()))
        assertEquals(listOf("supportFileId" to "REFERENCE_NOT_FOUND"), unknown.expectError(400, "VALIDATION_FAILED").fieldErrors())

        fun reason(result: ResultActions): String = result.expectError(422, "PAY_SUPPORT_NOT_ALLOWED").read("$.params.reason")
        val second = c.supplier()
        assertEquals("SUPPLIER", reason(c.record(c.nofel(c.support(supplier = second)))))
        assertEquals("OWNER", reason(c.record(c.nofel(c.support(by = other)))))
        val cited = c.support()
        c.recorded(c.nofel(cited))
        assertEquals("STATUS", reason(c.record(c.nofel(cited))))
        val pending = c.query("SELECT id::text FROM stored_file WHERE upload_id = ?::uuid", c.upload()).single()["id"] as String
        assertEquals("STATUS", reason(c.record(c.nofel(pending))))
    }

    @Test
    fun `TC-PAY-003-57 the database keeps the support with the invoice`() {
        val c = company()
        val support = c.support()
        val nofel = c.recorded(c.nofel(support))
        // Without IVA credit or authorisation, so that only the support tells it from a NOFEL below.
        val fact = c.recorded(c.body(vatCredit = false))
        val another = c.support()
        // The guard (as the application role): the support frozen, the type frozen.
        assertNotNull(c.asApp("UPDATE supplier_invoice SET support_file_id = '$another' WHERE id = '$nofel'"))
        assertNotNull(c.asApp("UPDATE supplier_invoice SET support_file_id = NULL WHERE id = '$nofel'"))
        assertNotNull(c.asApp("UPDATE supplier_invoice SET support_file_id = '$another' WHERE id = '$fact'"))
        // The checks, with the triggers off (as the owner): a NOFEL has its support and no authorisation, a DTE none.
        assertTrue(
            replicaError("UPDATE supplier_invoice SET support_file_id = NULL WHERE id = '$nofel'")
                .orEmpty()
                .contains("supplier_invoice_support_ck"),
        )
        assertTrue(
            replicaError("UPDATE supplier_invoice SET dte_authorization = gen_random_uuid() WHERE id = '$nofel'")
                .orEmpty()
                .contains("supplier_invoice_nofel_ck"),
        )
        assertTrue(
            replicaError("UPDATE supplier_invoice SET support_file_id = '$another' WHERE id = '$fact'")
                .orEmpty()
                .contains("supplier_invoice_support_ck"),
        )
        assertTrue(
            replicaError(
                "UPDATE supplier_invoice SET dte_type = 'NOFEL', support_file_id = '$support' WHERE id = '$fact'",
            ).orEmpty().contains("supplier_invoice_support_file_uq"),
        )
    }

    /** The message of [sql] past the triggers (as a superuser, `session_replication_role = replica`, rolled back): the checks alone. */
    private fun replicaError(sql: String): String? =
        PostgresTestContainer.superuserConnection(PostgresTestContainer.jdbcUrl).use { connection ->
            connection.autoCommit = false
            try {
                connection.createStatement().use { st ->
                    st.execute("SET LOCAL session_replication_role = replica")
                    runCatching { st.execute(sql) }.exceptionOrNull()?.message
                }
            } finally {
                connection.rollback()
            }
        }

    @Test
    fun `TC-PAY-001-07 the filter "Soporte por revisar" and each item's support`() {
        val c = company()
        val pending = c.recorded(c.nofel(c.support()))
        val reviewed = c.recorded(c.nofel(c.support()))
        val reviewer = signedIn(c.tenant, INV_READ, INV_POST)
        review(reviewer, reviewed, c.version(reviewed)).andExpect(status().isOk)
        val voided = c.recorded(c.nofel(c.support()))
        c.voided(voided)
        val fact = c.recorded(c.body())
        assertEquals(listOf(pending), c.reader.get("$INVOICES?supportPending=true").read<List<String>>("$.items[*].id"))
        assertEquals(
            setOf(reviewed, voided, fact),
            c.reader
                .get("$INVOICES?supportPending=false")
                .read<List<String>>("$.items[*].id")
                .toSet(),
        )
        c.reader.get("$INVOICES?supportPending=yes").expectError(400, "QUERY_PARAM_INVALID")
        val items = c.reader.get(INVOICES).read<List<Map<String, Any?>>>("$.items")
        assertNull(items.single { it["id"] == fact }["support"], "a DTE has no support")
        val support = items.single { it["id"] == pending }["support"] as Map<*, *>
        assertEquals(PDF_TYPE, support["contentType"])
        assertNull(support["reviewedBy"])
    }

    @Test
    fun `TC-PAY-002-05 the support on the invoice's page`() {
        val c = company()
        val id = c.recorded(c.nofel(c.support()))
        val answer = c.reader.get("$INVOICES/$id").andExpect(status().isOk)
        assertEquals(PDF_TYPE, answer.read("$.support.contentType"))
        assertEquals(PDF.size, answer.read<Number>("$.support.size").toInt())
        assertTrue(answer.read<String>("$.support.download.url").contains("response-content-disposition=attachment"))
        assertNotNull(answer.read<String>("$.support.download.expiresAt"))
        assertNull(answer.read<Any?>("$.support.reviewedAt"))
    }

    @Test
    fun `TC-PAY-037-01 review by another person`() {
        val c = company()
        val id = c.recorded(c.nofel(c.support()))
        val reviewer = signedIn(c.tenant, INV_READ, INV_POST)
        c.reader.get("$INVOICES?supportPending=true").andExpect(status().isOk).let {
            assertEquals(listOf(id), it.read<List<String>>("$.items[*].id"))
        }
        val answer = review(reviewer, id, c.version(id)).andExpect(status().isOk)
        assertEquals(c.idOf(reviewer).toString(), answer.read("$.support.reviewedBy.id"))
        assertNotNull(answer.read<String>("$.support.reviewedAt"))
        assertEquals(2, answer.read<Number>("$.version").toInt())
        val events = c.query("SELECT action FROM audit_event WHERE entity_id = ?::uuid ORDER BY occurred_at", id)
        assertEquals("supplier_invoice.support_review", events.last()["action"])
        assertEquals(emptyList<String>(), c.reader.get("$INVOICES?supportPending=true").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(id), c.reader.get("$INVOICES?supportPending=false").read<List<String>>("$.items[*].id"))
    }

    @Test
    fun `TC-PAY-037-02 the review's refusals`() {
        val c = company()
        val id = c.recorded(c.nofel(c.support()))
        val reviewer = signedIn(c.tenant, INV_READ, INV_POST)
        review(c.accountant, id, c.version(id)).expectError(409, "PAY_SUPPORT_REVIEW_BY_RECORDER")
        review(reviewer, id, 0).expectError(412, "VERSION_CONFLICT")
        reviewer.post("$INVOICES/$id/support/review", "").expectError(428, "VERSION_REQUIRED")
        c.reader.post("$INVOICES/$id/support/review", "", ifMatch(c.version(id))).expectError(403, "AUTH_FORBIDDEN")
        review(reviewer, id, c.version(id)).andExpect(status().isOk)
        assertEquals("REVIEWED", review(reviewer, id, c.version(id)).expectError(422, "PAY_SUPPORT_NOT_ALLOWED").read("$.params.reason"))
        val fact = c.recorded(c.body())
        review(reviewer, fact, c.version(fact)).expectError(404, "RESOURCE_NOT_FOUND")
        val voided = c.recorded(c.nofel(c.support()))
        c.voided(voided)
        assertEquals(
            "STATUS",
            review(reviewer, voided, c.version(voided)).expectError(422, "PAY_SUPPORT_NOT_ALLOWED").read("$.params.reason"),
        )
        c.reader.get("$INVOICES?supportPending=yes").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-PAY-037-03 the database's guard of the review`() {
        val c = company()
        val id = c.recorded(c.nofel(c.support()))
        val recorder = c.idOf(c.accountant)
        val other = UUID.randomUUID()
        val set = "UPDATE supplier_invoice SET support_reviewed_at = now(), support_reviewed_by = "
        // By the recorder; with no reviewer; on a DTE.
        assertNotNull(c.asApp("$set'$recorder', updated_by = '$recorder', version = version + 1 WHERE id = '$id'"))
        assertNotNull(c.asApp("UPDATE supplier_invoice SET support_reviewed_at = now(), version = version + 1 WHERE id = '$id'"))
        val fact = c.recorded(c.body())
        assertNotNull(c.asApp("$set'$other', updated_by = '$other', version = version + 1 WHERE id = '$fact'"))
        // Once, by another person; then never changed or cleared.
        assertNull(c.asApp("$set'$other', updated_by = '$other', version = version + 1 WHERE id = '$id'"))
        c.owner("$set'$other', updated_by = '$other', version = version + 1 WHERE id = '$id'")
        assertNotNull(c.asApp("$set'${UUID.randomUUID()}', version = version + 1 WHERE id = '$id'"))
        assertNotNull(
            c.asApp(
                "UPDATE supplier_invoice SET support_reviewed_at = NULL, support_reviewed_by = NULL, version = version + 1 WHERE id = '$id'",
            ),
        )
        // Never inserted already reviewed, even by the owner: a copy of the FACT with its review set (new id, number and DTE number).
        val copy =
            "DO \$\$ DECLARE cols text; BEGIN " +
                "SELECT string_agg(quote_ident(column_name), ', ' ORDER BY ordinal_position) INTO cols FROM information_schema.columns " +
                "WHERE table_schema = 'public' AND table_name = 'supplier_invoice' AND is_generated = 'NEVER'; " +
                "EXECUTE format('INSERT INTO supplier_invoice (%s) SELECT %s FROM jsonb_populate_record(NULL::supplier_invoice, " +
                "(SELECT to_jsonb(i) || jsonb_build_object(''id'', gen_random_uuid(), ''number'', i.number || ''-X'', " +
                "''dte_number'', i.dte_number || ''9'', ''support_reviewed_at'', now(), ''support_reviewed_by'', ''$other'') " +
                "FROM supplier_invoice i WHERE i.id = ''$fact''))', cols, cols); END \$\$"
        val refused = c.ownerError(copy).orEmpty()
        assertTrue(refused.contains("inserted with its support not reviewed"), refused)
    }

    private companion object {
        const val PDF_TYPE = "application/pdf"
        val PDF = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII) + ByteArray(200) { it.toByte() }
    }
}
