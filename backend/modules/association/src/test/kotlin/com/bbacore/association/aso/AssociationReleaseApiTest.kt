package com.bbacore.association.aso

import com.bbacore.platform.api.files.FileStorage
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * UC-ASO-059, 049, 050, 051 and the release's part of UC-ASO-043 and UC-ASO-055 (T-ASOC S4 stage 2, ADR-0030, ADR-0017 amendment 26):
 * the upload of the signed pagaré, its filing, the two signatures, the rejection and the releases a seat holder may sign. Every person
 * who made the credit also holds a seat code here, so the engine's bars are what keeps them out. Every member and person is invented
 * ("Asociado demo N", `example.test`), and so are the bytes of the files.
 */
class AssociationReleaseApiTest : AbstractApiTest() {
    private val base = "/api/v1/association/loans"
    private val listPath = "/api/v1/association/approvals"
    private val http = HttpClient.newHttpClient()
    private val today get() = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala")))

    @Autowired private lateinit var storage: FileStorage

    @Autowired private lateinit var s3: S3Client

    @Autowired private lateinit var releases: AssociationReleaseService

    @Value("\${bba.storage.bucket}")
    private lateinit var bucket: String

    /** A signed-in person of a company, who signs in again when the test moves the clock. */
    private inner class Person(
        tenant: UUID,
        vararg permissions: String,
    ) {
        private val email = TestUsers.createUser(tenant, *permissions).email
        val client: TestClient = client().also { it.signIn(email) }
        val id: String by lazy { client.get("/api/v1/me").read("$.user.id") }

        fun again() {
            client.signIn(email)
        }
    }

    /** A file sent to the store: its upload id, the link it went through and its bytes. */
    private class Sent(
        val id: String,
        val url: String,
        val bytes: ByteArray,
        val type: String,
    )

    /** An association with its limit, the rates, its people and its loans. */
    private inner class Org(
        enabled: Boolean = true,
        val tenant: UUID = TestTenants.create(),
    ) {
        private val people = mutableListOf<Person>()
        private var members = 0
        private val sentFiles = mutableMapOf<String, Sent>()

        fun person(vararg permissions: String) = Person(tenant, *permissions).also { people += it }

        // The people of the credit, each holding a seat code too: the engine's bars are what keeps them out of the release.
        val creator by lazy { person(READ, CREATE, MEMBER_READ, PRES) }
        val creator2 by lazy { person(READ, CREATE, VICE) }
        val analyst by lazy { person(READ, ANALYZE, TREAS) }
        val approver by lazy { person(READ, APPROVE, PRES) }
        val filer by lazy { person(READ, CREATE, VICE) }
        val filer2 by lazy { person(READ, CREATE) }

        /** Issues the pagaré when it is not the approver who does, and holds a seat code too. */
        val issuer by lazy { person(READ, CREATE, TREAS) }
        val adminCreator by lazy { person(READ, CREATE, MEMBER_READ, PRES, VICE, TREAS) }

        // Pure seat holders.
        val s1 by lazy { person(READ, PRES) }
        val s2 by lazy { person(READ, TREAS) }
        val s3 by lazy { person(READ, PRES) }
        val s4 by lazy { person(READ, VICE) }
        val s5 by lazy { person(READ, TREAS) }
        val both by lazy { person(READ, PRES, VICE) }
        val admin3 by lazy { person(READ, PRES, VICE, TREAS) }
        val readOnly by lazy { person(READ) }
        val creditOnly by lazy { person(READ, APPROVE) }

        init {
            if (enabled) {
                exec("INSERT INTO association_settings (tenant_id, approval_limit) VALUES ('$tenant', $LIMIT)")
                agree("HASTA_100K", 1450)
                agree("TRAMO_100K_101K", 1500)
                agree("MAYOR_101K", 1600)
                agree("VEHICULO", 900)
            }
        }

        fun exec(vararg sql: String) = TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.execute(it) } } }

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun agree(
            band: String,
            bps: Int,
        ) = exec(
            "INSERT INTO association_rate_agreement (tenant_id, band, rate_bps, effective_on, act_reference, reason) " +
                "VALUES ('$tenant', '$band', $bps, '2026-01-01', 'Acta $band', 'Prueba')",
        )

        /** Moves the clock [days] ahead; everyone signs in again (the access token lives 15 minutes). */
        fun passDays(days: Long) {
            clock.advance(Duration.ofDays(days))
            people.forEach { it.again() }
        }

        fun passMinutes(minutes: Long) {
            clock.advance(Duration.ofMinutes(minutes))
            people.forEach { it.again() }
        }

        fun member(): String {
            val id = UUID.randomUUID().toString()
            members++
            exec(
                "INSERT INTO association_member (id, tenant_id, member_number, employer_code, name, status, hired_on, affiliated_on, " +
                    "created_by) VALUES ('$id', '$tenant', 'ASO-$NUM_YEAR-${members.toString().padStart(6, '0')}', 'E-$members', " +
                    "'Asociado demo $members', 'ACTIVO', '2019-01-10', '2020-02-15', '${UUID.randomUUID()}')",
            )
            return id
        }

        fun quote(
            amount: Long = 1_000_000,
            on: LocalDate = today.plusDays(20),
            by: Person = creator,
        ): String =
            by.client
                .post(
                    base,
                    """{"memberId":"${member()}","purpose":"Compra de enseres","product":"FINANCIAMIENTO","amount":$amount,""" +
                        """"disbursedOn":"$on","policy":"TARIFARIO","termMonths":24,"method":"VENCIDA"}""",
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                ).created()
                .read("$.id")

        fun version(id: String): Long = query("SELECT version FROM association_loan WHERE id = ?::uuid", id).single()["version"] as Long

        fun statusOf(id: String): String = query("SELECT status FROM association_loan WHERE id = ?::uuid", id).single()["status"] as String

        fun folio(id: String): String = query("SELECT folio FROM association_loan WHERE id = ?::uuid", id).single()["folio"] as String

        private fun etag(version: Long) = mapOf("If-Match" to "\"$version\"")

        fun receive(
            id: String,
            by: Person = analyst,
            reference: String = "REF-${UUID.randomUUID().toString().take(8)}",
        ): ResultActions =
            by.client.post(
                "$base/$id/receive",
                """{"requestReference":"$reference","analysisResult":"FAVORABLE","analysisText":"Cumple con los requisitos"}""",
                etag(version(id)),
            )

        fun approve(
            id: String,
            by: Person = approver,
            places: Boolean = true,
        ): ResultActions {
            val date =
                query("SELECT disbursement_date::text AS d FROM association_loan WHERE id = ?::uuid", id).single()["d"] as String
            val body = """{"disbursementDate":"$date"${if (places) ""","issuePlace":"Guatemala","paymentPlace":"Guatemala"""" else ""}}"""
            return by.client.post("$base/$id/approve", body, etag(version(id)))
        }

        /** A loan `APROBADO` with its pagaré issued (or not, with [issued] false), made by the people given. */
        fun approvedLoan(
            amount: Long = 1_000_000,
            creator: Person = this.creator,
            editor: Person? = null,
            analyst: Person = this.analyst,
            approver: Person = this.approver,
            reference: String = "REF-${UUID.randomUUID().toString().take(8)}",
            issued: Boolean = true,
            issuer: Person? = null,
        ): String {
            val id = quote(amount, by = creator)
            editor?.client?.patch("$base/$id", """{"purpose":"Otro destino"}""", "\"${version(id)}\"")?.ok()
            receive(id, analyst, reference).ok()
            approve(id, approver, issued && issuer == null).ok()
            issuer
                ?.client
                ?.post(
                    "$base/$id/promissory-note",
                    """{"issuePlace":"Guatemala","paymentPlace":"Guatemala"}""",
                    etag(version(id)),
                )?.ok()
            return id
        }

        fun ask(
            id: String,
            by: Person = filer,
            type: String = PDF,
            size: Int = 200,
        ): ResultActions = by.client.post("$base/$id/promissory-note/upload", """{"contentType":"$type","size":$size}""")

        /** The file asked for and sent, as the browser does. */
        fun sent(
            id: String,
            by: Person = filer,
            bytes: ByteArray = pdf(),
            type: String = PDF,
        ): Sent {
            val answer = ask(id, by, type, bytes.size).created()
            val url = answer.read<String>("$.pagare.url")
            assertEquals(200, put(url, type, bytes))
            return Sent(answer.read("$.uploadId"), url, bytes, type).also { sentFiles[id] = it }
        }

        fun confirm(
            id: String,
            upload: String,
            by: Person = filer,
            signedOn: String = today.toString(),
            reference: String = "FIRMA-${UUID.randomUUID().toString().take(8)}",
            version: Long = version(id),
        ): ResultActions =
            by.client.post(
                "$base/$id/promissory-note/confirm",
                """{"uploadId":"$upload","signedOn":"$signedOn","contractSignedReference":"$reference"}""",
                etag(version),
            )

        /** A loan `EN_LIBERACION`: approved, its file sent and filed. */
        fun releasing(
            creator: Person = this.creator,
            editor: Person? = null,
            analyst: Person = this.analyst,
            approver: Person = this.approver,
            filer: Person = this.filer,
            bytes: ByteArray = pdf(),
            reference: String = "FIRMA-${UUID.randomUUID().toString().take(8)}",
            issuer: Person? = null,
        ): String {
            val id = approvedLoan(creator = creator, editor = editor, analyst = analyst, approver = approver, issuer = issuer)
            confirm(id, sent(id, filer, bytes).id, filer, reference = reference).ok()
            return id
        }

        fun fileOf(id: String): Sent = checkNotNull(sentFiles[id])

        fun sign(
            id: String,
            by: Person,
            seat: String? = null,
            act: String? = null,
            version: Long = version(id),
        ): ResultActions {
            val fields = listOfNotNull(seat?.let { """"seat":"$it"""" }, act?.let { """"actReference":"$it"""" })
            return by.client.post("$base/$id/release/sign", fields.joinToString(",", "{", "}"), etag(version))
        }

        fun reject(
            id: String,
            by: Person,
            reason: String = "No se completó la documentación",
            version: Long = version(id),
        ): ResultActions = by.client.post("$base/$id/release/reject", """{"reason":"$reason"}""", etag(version))

        /** Authorises a loan `EN_LIBERACION`: the first and the second seat holder sign. */
        fun authorise(
            id: String,
            first: Person = s1,
            second: Person = s2,
        ) {
            sign(id, first).ok()
            sign(id, second).ok()
        }

        fun steps(id: String): List<Pair<String, String>> =
            query(
                "SELECT s.kind, s.actor_id::text AS actor FROM approval_step s " +
                    "JOIN association_loan l ON l.release_round_id = s.round_id " +
                    "WHERE l.id = ?::uuid ORDER BY s.occurred_at, s.id",
                id,
            ).map { it["kind"] as String to it["actor"] as String }

        fun roundStatus(id: String): String =
            query("SELECT r.status FROM approval_round r JOIN association_loan l ON l.release_round_id = r.id WHERE l.id = ?::uuid", id)
                .single()["status"] as String

        fun signatures(id: String) =
            query(
                "SELECT seat, signer::text AS signer, signed_at FROM association_release_signature WHERE loan_id = ?::uuid ORDER BY signed_at, id",
                id,
            )

        fun logs(event: String) = query("SELECT detail::text AS detail, flag FROM association_log WHERE event = ? ORDER BY at, id", event)

        fun fileRows() =
            query(
                "SELECT id::text AS id, status, purpose, part, owner_id::text AS owner, created_by::text AS creator, object_key " +
                    "FROM stored_file ORDER BY created_at, id",
            )

        fun get(
            id: String,
            by: Person = s1,
        ): ResultActions = by.client.get("$base/$id")

        fun rows(
            by: Person,
            vararg query: Pair<String, String>,
        ): Map<String, Map<String, Any?>> =
            by.client
                .get(listPath, *query)
                .ok()
                .read<List<Map<String, Any?>>>("$.items")
                .associateBy { it["folio"] as String }
    }

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.code(
        httpStatus: Int,
        code: String,
    ): ResultActions = expect(httpStatus).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.ok(): ResultActions = expect(200)

    private fun ResultActions.created(): ResultActions = expect(201)

    private fun ResultActions.expect(httpStatus: Int): ResultActions {
        val response = andReturn().response
        assertEquals(httpStatus, response.status, response.contentAsString)
        return this
    }

    private fun statusInvalid(
        answer: ResultActions,
        status: String,
        action: String,
    ) = answer
        .code(409, "ASO_LOAN_STATUS_INVALID")
        .andExpect(jsonPath("$.params.status").value(status))
        .andExpect(jsonPath("$.params.action").value(action))

    private fun barred(
        answer: ResultActions,
        step: String,
        role: String,
    ) = answer
        .code(422, "APR_SEGREGATION_OF_DUTIES")
        .andExpect(jsonPath("$.params.step").value(step))
        .andExpect(jsonPath("$.params.role").value(role))

    private fun forbidden(
        answer: ResultActions,
        permission: String,
    ) = answer.code(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(permission))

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

    private fun fetch(url: String): ByteArray =
        http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray()).body()

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Invented bytes that start as a PDF does; each call makes another file. */
    private fun pdf(): ByteArray = "%PDF-1.4\n% documento de prueba ${UUID.randomUUID()}\n%%EOF\n".toByteArray()

    // UC-ASO-059

    @Test
    fun `TC-ASO-059-01 the link`() {
        val org = Org()
        val id = org.approvedLoan()
        val version = org.version(id)
        val answer = org.ask(id, org.filer, PDF, 1_483_320).created()
        val rows = org.fileRows()
        assertEquals(1, rows.size)
        assertEquals("PENDING", rows.single()["status"])
        assertEquals("association-promissory-note", rows.single()["purpose"])
        assertEquals("pagare", rows.single()["part"])
        assertEquals(id, rows.single()["owner"])
        assertEquals(org.filer.id, rows.single()["creator"])
        val key = org.query("SELECT object_key, expires_at FROM stored_file").single()
        assertTrue((key["object_key"] as String).startsWith("t/${org.tenant}/association-promissory-note/$id/"), key.toString())
        val expires = Instant.parse(answer.read("$.expiresAt"))
        assertTrue(Duration.between(clock.instant(), expires).toMinutes() in 14..15, expires.toString())
        assertTrue(answer.read<String>("$.pagare.url").contains("X-Amz-SignedHeaders=content-length%3Bcontent-type%3Bhost"))
        assertEquals(PDF, answer.read<String>("$.pagare.headers['Content-Type']"))
        // The bytes of the declared size go through the store (the link signs their type and length).
        val bytes = ByteArray(1_483_320) { 'a'.code.toByte() }
        "%PDF-".toByteArray().copyInto(bytes)
        assertEquals(200, put(answer.read("$.pagare.url"), PDF, bytes))
        assertEquals(0, auditEvents(org.tenant, "association_loan.promissory_upload").size)
        assertEquals(0, org.logs("association_loan.promissory_upload").size)
        assertEquals(version, org.version(id))
    }

    @Test
    fun `TC-ASO-059-02 types and sizes refused`() {
        val org = Org()
        val id = org.approvedLoan()
        org.ask(id, type = "text/html").code(422, "FILE_TYPE_NOT_ALLOWED").also {
            it.andExpect(jsonPath("$.params.part").value("pagare"))
            assertEquals(listOf(PDF, "image/jpeg", "image/png").sorted(), it.read<List<String>>("$.params.allowed").sorted())
        }
        org.ask(id, type = "image/webp").code(422, "FILE_TYPE_NOT_ALLOWED")
        org.ask(id, type = "application/zip").code(422, "FILE_TYPE_NOT_ALLOWED")
        org.ask(id, size = 8_000_001).code(422, "FILE_TOO_LARGE").andExpect(jsonPath("$.params.max").value(8_000_000))
        org.ask(id, size = 0).code(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
        assertEquals(0, org.fileRows().size, "no row written")
        org.ask(id, size = 8_000_000).created()
        org.ask(id, type = "image/jpeg").created()
        org.ask(id, type = "image/png").created()
    }

    @Test
    fun `TC-ASO-059-03 a loan that cannot take it`() {
        val org = Org()
        val quote = org.quote()
        statusInvalid(org.ask(quote), "COTIZACION", "PROMISSORY_UPLOAD")
        val review = org.quote().also { org.receive(it).ok() }
        statusInvalid(org.ask(review), "EN_APROBACION", "PROMISSORY_UPLOAD")
        val rejected = org.quote().also { org.receive(it).ok() }
        org.creditOnly.client
            .post("$base/$rejected/reject", """{"reason":"No cumple"}""", mapOf("If-Match" to "\"${org.version(rejected)}\""))
            .ok()
        statusInvalid(org.ask(rejected), "RECHAZADO", "PROMISSORY_UPLOAD")
        val discarded = org.quote()
        org.creator.client
            .post("$base/$discarded/discard", "", mapOf("If-Match" to "\"${org.version(discarded)}\""))
            .ok()
        statusInvalid(org.ask(discarded), "DESCARTADO", "PROMISSORY_UPLOAD")
        val unissued = org.approvedLoan(issued = false)
        statusInvalid(org.ask(unissued), "APROBADO", "PROMISSORY_UPLOAD")
        val filed = org.releasing()
        org.ask(filed).code(409, "ASO_PROMISSORY_ALREADY_FILED")
        assertEquals(2, org.fileRows().size, "only the filed loan's upload and its copy")
    }

    @Test
    fun `TC-ASO-059-04 the body`() {
        val org = Org()
        val id = org.approvedLoan()
        val post = { body: String -> org.filer.client.post("$base/$id/promissory-note/upload", body) }
        org.filer.client
            .post("$base/$id/promissory-note/upload", "")
            .code(400, "MALFORMED_REQUEST")
        post(
            """{"contentType":"application/pdf"}""",
        ).code(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        post("""{"contentType":"application/pdf","size":"grande"}""")
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        post("""{"contentType":"application/pdf","size":10,"extra":1}""")
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        assertEquals(0, org.fileRows().size, "no row written")
    }

    @Test
    fun `TC-ASO-059-05 permission, gate and tenant`() {
        val org = Org()
        val id = org.approvedLoan()
        forbidden(org.ask(id, org.readOnly), CREATE)
        val bare = Org(enabled = false)
        bare.ask(UUID.randomUUID().toString(), bare.person(CREATE)).code(409, "ASO_NOT_ENABLED")
        val other = Org()
        other.ask(id, other.person(CREATE)).code(404, "RESOURCE_NOT_FOUND")
        org.ask(UUID.randomUUID().toString()).code(404, "RESOURCE_NOT_FOUND")
        assertEquals(0, org.fileRows().size)
    }

    // UC-ASO-049

    @Test
    fun `TC-ASO-049-01 the signed pagare is filed and the release opens`() {
        val org = Org()
        val id = org.approvedLoan()
        val before = org.query("SELECT promissory_number, contract_number, amount FROM association_loan WHERE id = ?::uuid", id).single()
        val version = org.version(id)
        val file = org.sent(id)
        val answer =
            org
                .confirm(id, file.id, reference = "FIRMA-2026-0042", signedOn = today.toString())
                .ok()
                .andExpect(header().string("ETag", "\"${version + 1}\""))
        assertEquals("EN_LIBERACION", answer.read<String>("$.status"))
        assertEquals(version + 1, answer.read<Int>("$.version").toLong())
        val signed = answer.read<Map<String, Any?>>("$.signedPromissory")
        assertEquals(sha256(file.bytes), signed["sha256"])
        assertEquals(today.toString(), signed["signedOn"])
        assertEquals("FIRMA-2026-0042", signed["contractSignedReference"])
        assertEquals(org.filer.id, signed["uploadedBy"])
        assertEquals(PDF, signed["contentType"])
        assertEquals(file.bytes.size, (signed["size"] as Number).toInt())
        assertEquals(sha256(file.bytes), sha256(fetch(signed["url"] as String)), "the link serves the bytes filed")
        val round =
            org
                .query(
                    "SELECT id::text AS id, status, subject_type FROM approval_round WHERE subject_id = ?::uuid AND subject_type = 'ASOC_RELEASE'",
                    id,
                ).single()
        assertEquals("OPEN", round["status"])
        assertEquals(round["id"], answer.read<String>("$.releaseRound.id"))
        val steps = org.steps(id)
        assertEquals("SUBMIT" to org.filer.id, steps.first())
        assertEquals(
            setOf(org.creator.id, org.analyst.id, org.approver.id),
            steps
                .drop(1)
                .onEach {
                    assertEquals("EDIT", it.first)
                }.map { it.second }
                .toSet(),
        )
        assertEquals(4, steps.size, "no other step")
        // The loan's file is the server's own copy, not the client's upload (BR-ASO-019).
        val rows = org.fileRows()
        assertEquals(2, rows.size)
        val copy = rows.single { it["status"] == "ATTACHED" }
        assertEquals("RELEASED", rows.single { it !== copy }["status"], "the client's upload is released")
        assertEquals(
            copy["id"],
            org.query("SELECT promissory_file_id::text AS f FROM association_loan WHERE id = ?::uuid", id).single()["f"],
        )
        assertEquals(id, copy["owner"])
        assertEquals(
            before,
            org.query("SELECT promissory_number, contract_number, amount FROM association_loan WHERE id = ?::uuid", id).single(),
        )
        val event = auditEvents(org.tenant, "association_loan.promissory_upload").single().after!!
        assertTrue(event.contains(sha256(file.bytes)))
        assertFalse(event.contains("FIRMA-2026-0042"), "never the reference")
        val log = org.logs("association_loan.promissory_upload").single()
        assertEquals(false, log["flag"])
        assertTrue((log["detail"] as String).contains(sha256(file.bytes)))
        assertFalse((log["detail"] as String).contains("FIRMA-2026-0042"))
    }

    @Test
    fun `TC-ASO-049-01 the filer may be the request's creator`() {
        val org = Org()
        val id = org.approvedLoan()
        org.confirm(id, org.sent(id, org.creator).id, org.creator).ok()
        val steps = org.steps(id)
        assertEquals("SUBMIT" to org.creator.id, steps.first())
        assertEquals(setOf(org.analyst.id, org.approver.id), steps.drop(1).map { it.second }.toSet(), "no edit of the submitter's own")
    }

    @Test
    fun `TC-ASO-049-02 a hash already filed on a live loan is refused`() {
        val org = Org()
        val bytes = pdf()
        val a = org.releasing(bytes = bytes)
        val b = org.approvedLoan()
        val file = org.sent(b, bytes = bytes)
        org.confirm(b, file.id).code(409, "ASO_PROMISSORY_DUPLICATE").andExpect(jsonPath("$.params.folio").value(org.folio(a)))
        assertEquals("APROBADO", org.statusOf(b))
        assertEquals(0, org.query("SELECT 1 FROM approval_round WHERE subject_id = ?::uuid", b).size - 1, "only the credit's round")
        // The refusal came after the attach and the copy: the upload and the copy are both released, nothing names them.
        val ofB = org.fileRows().filter { it["owner"] == b }
        assertEquals(2, ofB.size)
        assertTrue(ofB.all { it["status"] == "RELEASED" }, ofB.toString())
        assertEquals(
            null,
            org.query("SELECT promissory_file_id FROM association_loan WHERE id = ?::uuid", b).single()["promissory_file_id"],
        )
        // The upload is spent (TC-ASO-049-06: confirmed twice).
        org.confirm(b, file.id).code(422, "FILE_UPLOAD_NOT_FOUND")
        // Once A is rejected at the release, the same bytes are accepted for B through a new upload.
        org.reject(a, org.s1).ok()
        org.confirm(b, org.sent(b, bytes = bytes).id).ok()
        assertEquals("EN_LIBERACION", org.statusOf(b))
    }

    @Test
    fun `TC-ASO-049-03 a second filing is refused`() {
        val org = Org()
        val id = org.releasing()
        val version = org.version(id)
        // An upload cannot be asked for a filed loan (UC-ASO-059), so any id shows that the loan is checked first.
        val any = UUID.randomUUID().toString()
        org.confirm(id, any).code(409, "ASO_PROMISSORY_ALREADY_FILED")
        org.confirm(id, org.fileOf(id).id).code(409, "ASO_PROMISSORY_ALREADY_FILED")
        org.confirm(id, any).code(409, "ASO_PROMISSORY_ALREADY_FILED")
        assertEquals(version, org.version(id))
        org.authorise(id)
        org.confirm(id, any).code(409, "ASO_PROMISSORY_ALREADY_FILED")
        val rejected = org.releasing()
        org.reject(rejected, org.s3).ok()
        org.confirm(rejected, any).code(409, "ASO_PROMISSORY_ALREADY_FILED")
        assertEquals("RECHAZADO", org.statusOf(rejected))
    }

    @Test
    fun `TC-ASO-049-04 the signing date's bounds`() {
        val org = Org()
        val issued = today
        val refused = org.approvedLoan()
        val atMin = org.approvedLoan()
        val atToday = org.approvedLoan()
        val late = org.approvedLoan()
        org.passDays(3)
        val now = today
        // The date is checked before the upload is looked at.
        val any = UUID.randomUUID().toString()
        org.confirm(refused, any, signedOn = issued.minusDays(1).toString()).code(422, "ASO_SIGNING_DATE_INVALID").also {
            it.andExpect(jsonPath("$.params.reason").value("BEFORE_ISSUE")).andExpect(jsonPath("$.params.min").value(issued.toString()))
        }
        org.confirm(refused, any, signedOn = now.plusDays(1).toString()).code(422, "ASO_SIGNING_DATE_INVALID").also {
            it.andExpect(jsonPath("$.params.reason").value("FUTURE")).andExpect(jsonPath("$.params.max").value(now.toString()))
        }
        assertEquals("APROBADO", org.statusOf(refused))
        org.confirm(atMin, org.sent(atMin).id, signedOn = issued.toString()).ok()
        org.confirm(atToday, org.sent(atToday).id, signedOn = now.toString()).ok()
        // The planned date (issued + 20 days) is in the past: it is the bound then.
        org.passDays(19)
        val planned = issued.plusDays(20)
        org.confirm(late, any, signedOn = planned.plusDays(1).toString()).code(422, "ASO_SIGNING_DATE_INVALID").also {
            it
                .andExpect(
                    jsonPath("$.params.reason").value("AFTER_DISBURSEMENT"),
                ).andExpect(jsonPath("$.params.max").value(planned.toString()))
        }
        assertEquals("APROBADO", org.statusOf(late))
        org.confirm(late, org.sent(late).id, signedOn = planned.toString()).ok()
    }

    @Test
    fun `TC-ASO-049-05 the contract's signed reference`() {
        val org = Org()
        val a = org.approvedLoan(reference = "SOL-1")
        val taken = org.releasing(reference = "FIRMA-1")
        val any = UUID.randomUUID().toString()
        org
            .confirm(
                a,
                any,
                reference = "SOL-1",
            ).code(409, "ASO_CONTRACT_REFERENCE_DUPLICATE")
            .andExpect(jsonPath("$.params.reason").value("REQUEST"))
        org
            .confirm(a, any, reference = "FIRMA-1")
            .code(409, "ASO_CONTRACT_REFERENCE_DUPLICATE")
            .andExpect(jsonPath("$.params.reason").value("LOAN"))
            .andExpect(jsonPath("$.params.folio").value(org.folio(taken)))
        assertEquals("APROBADO", org.statusOf(a))
        org.confirm(a, org.sent(a).id, reference = "firma-1").ok()
    }

    @Test
    fun `TC-ASO-049-06 the upload cannot be used`() {
        val org = Org()
        val id = org.approvedLoan()
        val other = org.approvedLoan()
        val ofOther = org.sent(other)
        val byColleague = org.sent(id, org.filer)
        val foreign = Org()
        val foreignLoan = foreign.approvedLoan()
        val foreignFile = foreign.sent(foreignLoan, foreign.filer)
        listOf(UUID.randomUUID().toString(), ofOther.id, foreignFile.id).forEach {
            org.confirm(id, it).code(422, "FILE_UPLOAD_NOT_FOUND")
        }
        org.confirm(id, byColleague.id, by = org.filer2).code(422, "FILE_UPLOAD_NOT_FOUND")
        // Never sent: the row is there, the object is not.
        val unsent = org.ask(id).created().read<String>("$.uploadId")
        org.confirm(id, unsent).code(422, "FILE_NOT_UPLOADED").andExpect(jsonPath("$.params.part").value("pagare"))
        assertEquals("APROBADO", org.statusOf(id))
        // An upload already attached to another loan is that loan's (TC-ASO-049-06's second confirm of one upload meets the loan's own
        // refusal first, ASO_PROMISSORY_ALREADY_FILED: the loan is checked before the file).
        org.confirm(other, ofOther.id).ok()
        org.confirm(id, ofOther.id).code(422, "FILE_UPLOAD_NOT_FOUND")
        org.confirm(other, ofOther.id).code(409, "ASO_PROMISSORY_ALREADY_FILED")
        // Expired: 16 minutes later everyone signs in again and the asker confirms.
        org.passMinutes(16)
        org.confirm(id, byColleague.id).code(422, "FILE_UPLOAD_NOT_FOUND")
        assertEquals("APROBADO", org.statusOf(id))
    }

    @Test
    fun `TC-ASO-049-07 the bytes are not what was declared`() {
        val org = Org()
        val id = org.approvedLoan()
        val text = "<html><script>alert(1)</script></html>".toByteArray()
        val html = org.sent(id, bytes = text)
        org.confirm(id, html.id).code(422, "FILE_TYPE_NOT_ALLOWED").also {
            it.andExpect(jsonPath("$.params.part").value("pagare"))
            assertTrue(it.read<List<String>>("$.params.allowed").contains(PDF))
        }
        assertEquals("APROBADO", org.statusOf(id))
        // A PNG declared for bytes that are a PDF's.
        val mislabelled = org.sent(id, bytes = pdf(), type = "image/png")
        org.confirm(id, mislabelled.id).code(422, "FILE_TYPE_NOT_ALLOWED")
        // A file larger than the policy is refused when it is asked for (the store signs the length, so no larger object can be sent).
        org.ask(id, size = 8_000_001).code(422, "FILE_TOO_LARGE").andExpect(jsonPath("$.params.max").value(8_000_000))
        assertEquals("APROBADO", org.statusOf(id))
        assertEquals(0, org.query("SELECT 1 FROM stored_file WHERE status = 'ATTACHED'").size, "nothing attached")
    }

    @Test
    fun `TC-ASO-049-08 only an approved loan with its pagare, the version, the body, permission, gate and tenant`() {
        val org = Org()
        val any = UUID.randomUUID().toString()
        val quote = org.quote()
        statusInvalid(org.confirm(quote, any), "COTIZACION", "PROMISSORY_UPLOAD")
        val review = org.quote().also { org.receive(it).ok() }
        statusInvalid(org.confirm(review, any), "EN_APROBACION", "PROMISSORY_UPLOAD")
        val rejected = org.quote().also { org.receive(it).ok() }
        org.creditOnly.client
            .post(
                "$base/$rejected/reject",
                """{"reason":"No cumple"}""",
                mapOf(
                    "If-Match" to "\"${org.version(rejected)}\"",
                ),
            ).ok()
        statusInvalid(org.confirm(rejected, any), "RECHAZADO", "PROMISSORY_UPLOAD")
        val discarded = org.quote()
        org.creator.client
            .post("$base/$discarded/discard", "", mapOf("If-Match" to "\"${org.version(discarded)}\""))
            .ok()
        statusInvalid(org.confirm(discarded, any), "DESCARTADO", "PROMISSORY_UPLOAD")
        val unissued = org.approvedLoan(issued = false)
        statusInvalid(org.confirm(unissued, any), "APROBADO", "PROMISSORY_UPLOAD")
        val id = org.approvedLoan()
        val current = org.version(id)
        org.confirm(id, any, version = current - 1).code(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(current))
        org.filer.client
            .post("$base/$id/promissory-note/confirm", """{"uploadId":"$any","signedOn":"$today","contractSignedReference":"X"}""")
            .code(428, "VERSION_REQUIRED")
        val post = { body: String ->
            org.filer.client.post("$base/$id/promissory-note/confirm", body, mapOf("If-Match" to "\"$current\""))
        }
        post("""{"uploadId":"$any","contractSignedReference":"X"}""")
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("signedOn"))
        post("""{"uploadId":"$any","signedOn":"$today","contractSignedReference":"${"x".repeat(41)}"}""")
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("contractSignedReference"))
        post("""{"uploadId":"$any","signedOn":"$today","contractSignedReference":"X","extra":1}""").code(400, "VALIDATION_FAILED")
        forbidden(org.confirm(id, any, by = org.readOnly), CREATE)
        val bare = Org(enabled = false)
        bare.confirm(any, any, by = bare.person(CREATE), version = 1).code(409, "ASO_NOT_ENABLED")
        val foreign = Org()
        foreign.confirm(id, any, by = foreign.person(CREATE), version = current).code(404, "RESOURCE_NOT_FOUND")
        assertEquals("APROBADO", org.statusOf(id))
    }

    // UC-ASO-050

    @Test
    fun `TC-ASO-050-01 the first signature`() {
        val org = Org()
        val id = org.releasing()
        val version = org.version(id)
        val answer = org.sign(id, org.s1).ok().andExpect(header().string("ETag", "\"$version\""))
        assertEquals("EN_LIBERACION", answer.read<String>("$.status"))
        assertNull(answer.read<String?>("$.loanNumber"))
        assertEquals(listOf("PRESIDENCIA"), org.signatures(id).map { it["seat"] })
        assertEquals(org.s1.id, org.signatures(id).single()["signer"])
        assertEquals("VALIDATE" to org.s1.id, org.steps(id).last())
        assertEquals("OPEN", org.roundStatus(id))
        assertEquals(version, org.version(id), "the first signature leaves the loan as it is")
        val event = auditEvents(org.tenant, "association_loan.sign").single().after!!
        assertTrue(event.contains("FIRST"))
        assertTrue(event.contains("PRESIDENCIA"))
        assertEquals(1, org.logs("association_loan.sign").size)
    }

    @Test
    fun `TC-ASO-050-02 the second signature authorises the loan`() {
        val org = Org()
        val first = org.releasing()
        val id = org.releasing()
        org.exec(
            "UPDATE association_member SET bank_code = 'BANCO_PRUEBA', bank_name = 'Banco de prueba', bank_account_type = 'AHORRO', " +
                "bank_account_number = '12345-67890' WHERE id = (SELECT member_id FROM association_loan WHERE id = '$id')",
        )
        org.authorise(first, org.s3, org.s5)
        assertEquals(
            listOf("PR-$NUM_YEAR-000001" to "SD-$NUM_YEAR-000001"),
            org.query("SELECT loan_number, order_number FROM association_loan WHERE id = ?::uuid", first).map {
                it["loan_number"] to
                    it["order_number"]
            },
        )
        val version = org.version(id)
        org.sign(id, org.s1, act = "Acta 14-2026").ok()
        val answer = org.sign(id, org.s2).ok().andExpect(header().string("ETag", "\"${version + 1}\""))
        assertEquals("AUTORIZADO", answer.read<String>("$.status"))
        assertEquals(version + 1, org.version(id))
        assertEquals(listOf("PRESIDENCIA", "TESORERIA"), org.signatures(id).map { it["seat"] })
        assertEquals(listOf(org.s1.id, org.s2.id), org.signatures(id).map { it["signer"] })
        assertEquals("APPROVE" to org.s2.id, org.steps(id).last())
        assertEquals("APPROVED", org.roundStatus(id))
        assertEquals("PR-$NUM_YEAR-000002", answer.read<String>("$.loanNumber"))
        assertEquals("SD-$NUM_YEAR-000002", answer.read<String>("$.orderNumber"))
        val stored = org.query("SELECT payee_fingerprint, released_at, updated_at FROM association_loan WHERE id = ?::uuid", id).single()
        val fingerprint = stored["payee_fingerprint"] as String
        assertEquals(
            sha256("""{"accountNumber":"12345-67890","accountType":"AHORRO","bankCode":"BANCO_PRUEBA"}""".toByteArray()),
            fingerprint,
        )
        assertEquals(org.signatures(id).last()["signed_at"], stored["released_at"])
        assertEquals(stored["released_at"], stored["updated_at"])
        assertFalse(answer.body().contains(fingerprint), "the fingerprint is never in the answer")
        org.exec(
            "UPDATE association_member SET bank_account_number = '99999-00000', version = version + 1 WHERE id = (SELECT member_id FROM association_loan WHERE id = '$id')",
        )
        assertEquals(
            fingerprint,
            org.query("SELECT payee_fingerprint FROM association_loan WHERE id = ?::uuid", id).single()["payee_fingerprint"],
        )
        val event =
            auditEvents(org.tenant, "association_loan.sign").map { it.after!! }.last {
                it.contains("SECOND") &&
                    it.contains("PR-$NUM_YEAR-000002")
            }
        assertTrue(event.contains("SD-$NUM_YEAR-000002"))
        assertFalse(event.contains("Acta 14-2026"), "the act reference is in neither the audit event nor the log")
        assertFalse(org.logs("association_loan.sign").any { (it["detail"] as String).contains("Acta 14-2026") })
        assertEquals(
            "Acta 14-2026",
            org
                .query(
                    "SELECT act_reference FROM association_release_signature WHERE loan_id = ?::uuid ORDER BY signed_at, id",
                    id,
                ).first()["act_reference"],
        )
    }

    @Test
    fun `TC-ASO-050-03 a seat signs once and one person signs once`() {
        val org = Org()
        val first = org.releasing()
        org.sign(first, org.s1).ok()
        org
            .sign(
                first,
                org.s3,
                seat = "PRESIDENCIA",
            ).code(409, "ASO_SEAT_ALREADY_SIGNED")
            .andExpect(jsonPath("$.params.seat").value("PRESIDENCIA"))
        val second = org.releasing()
        org.sign(second, org.admin3, seat = "PRESIDENCIA").ok()
        barred(org.sign(second, org.admin3, seat = "TESORERIA"), "APPROVE", "VALIDATOR")
        assertEquals(1, org.signatures(second).size, "nothing written")
        org.sign(second, org.admin3, seat = "PRESIDENCIA").code(409, "ASO_SEAT_ALREADY_SIGNED")
        // Another seat holder completes the release.
        org.sign(second, org.s2).ok()
        assertEquals("AUTORIZADO", org.statusOf(second))
    }

    @Test
    fun `TC-ASO-050-04 the seat the caller signs as`() {
        val org = Org()
        val id = org.releasing()
        val answer = org.sign(id, org.both).code(422, "ASO_SEAT_AMBIGUOUS")
        assertEquals(listOf("PRESIDENCIA", "VICEPRESIDENCIA"), answer.read<List<String>>("$.params.seats"))
        assertEquals(0, org.signatures(id).size)
        org.sign(id, org.both, seat = "VICEPRESIDENCIA").ok()
        assertEquals(listOf("VICEPRESIDENCIA"), org.signatures(id).map { it["seat"] })
        forbidden(org.sign(id, org.both, seat = "TESORERIA"), TREAS)
        org
            .sign(
                id,
                org.both,
                seat = "SENADO",
            ).code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        org.sign(id, org.s2).ok()
        assertEquals(listOf("VICEPRESIDENCIA", "TESORERIA"), org.signatures(id).map { it["seat"] })
        forbidden(org.sign(org.releasing(), org.readOnly), PRES)
    }

    @Test
    fun `TC-ASO-050-05 the people who made the credit never sign`() {
        val org = Org()
        val id = org.releasing(editor = org.creator2)
        listOf(org.creator, org.creator2, org.analyst, org.approver).forEach { barred(org.sign(id, it), "VALIDATE", "EDITOR") }
        barred(org.sign(id, org.filer), "VALIDATE", "SUBMITTER")
        assertEquals(0, org.signatures(id).size, "no signature row stays")
        // Whoever issued the pagaré (when it is not the approver) is noted on the round as an editor too, and barred from both signatures.
        val issued = org.releasing(issuer = org.issuer)
        assertEquals(5, org.steps(issued).size, "the filer's submission and one edit for each of the four people of the loan")
        barred(org.sign(issued, org.issuer), "VALIDATE", "EDITOR")
        org.sign(issued, org.both, seat = "PRESIDENCIA").ok()
        barred(org.sign(issued, org.issuer), "APPROVE", "EDITOR")
        assertEquals(1, org.signatures(issued).size)
        // An administrator who made the credit is no exception.
        val byAdmin = org.releasing(creator = org.adminCreator)
        barred(org.sign(byAdmin, org.adminCreator, seat = "TESORERIA"), "VALIDATE", "EDITOR")
        assertEquals(0, org.signatures(byAdmin).size)
        // And after the first signature the people of the credit are still barred from the second.
        org.sign(id, org.both, seat = "PRESIDENCIA").ok()
        barred(org.sign(id, org.analyst), "APPROVE", "EDITOR")
        barred(org.sign(id, org.both, seat = "VICEPRESIDENCIA"), "APPROVE", "VALIDATOR")
    }

    @Test
    fun `TC-ASO-050-12 the second signature needs the member still active`() {
        val org = Org()
        val id = org.releasing()
        val member = org.query("SELECT member_id::text AS m FROM association_loan WHERE id = ?::uuid", id).single()["m"] as String
        org.exec("UPDATE association_member SET status = 'INACTIVO', left_on = '2026-01-01', version = version + 1 WHERE id = '$member'")
        // The first signature does not look at the member.
        org.sign(id, org.s1).ok()
        val version = org.version(id)
        org.sign(id, org.s2).code(422, "ASO_MEMBER_NOT_ACTIVE").andExpect(jsonPath("$.params.status").value("INACTIVO"))
        assertEquals("EN_LIBERACION", org.statusOf(id))
        assertEquals(version, org.version(id))
        assertEquals(1, org.signatures(id).size, "no second signature row stays")
        assertEquals("OPEN", org.roundStatus(id))
        org.exec("UPDATE association_member SET status = 'ACTIVO', left_on = NULL, version = version + 1 WHERE id = '$member'")
        org.sign(id, org.s2).ok()
        assertEquals("AUTORIZADO", org.statusOf(id))
    }

    @Test
    fun `TC-ASO-050-06 the stored pagare is rechecked before each signature`() {
        val org = Org()
        val id = org.releasing()
        val copy =
            org.query(
                "SELECT f.object_key AS k FROM stored_file f JOIN association_loan l ON l.promissory_file_id = f.id WHERE l.id = ?::uuid",
                id,
            )
        val key = copy.single()["k"] as String
        val original = org.fileOf(id).bytes
        val replaced = pdf().copyOf(original.size)
        // Only the store's own credentials can write the loan's copy: the client holds no link for it.
        s3.putObject({ it.bucket(bucket).key(key) }, RequestBody.fromBytes(replaced))
        org.sign(id, org.s1).code(409, "ASO_PROMISSORY_HASH_MISMATCH")
        assertEquals(0, org.signatures(id).size)
        assertEquals(4, org.steps(id).size, "no step written")
        s3.putObject({ it.bucket(bucket).key(key) }, RequestBody.fromBytes(original))
        org.sign(id, org.s1).ok()
        s3.putObject({ it.bucket(bucket).key(key) }, RequestBody.fromBytes(replaced))
        org.sign(id, org.s2).code(409, "ASO_PROMISSORY_HASH_MISMATCH")
        assertEquals(1, org.signatures(id).size)
        assertEquals("EN_LIBERACION", org.statusOf(id))
        s3.putObject({ it.bucket(bucket).key(key) }, RequestBody.fromBytes(original))
        org.sign(id, org.s2).ok()
        assertEquals("AUTORIZADO", org.statusOf(id))
    }

    @Test
    fun `TC-ASO-049-12 a failed filing never releases the copy the loan names`() {
        val org = Org()
        val id = org.releasing()
        val loan = UUID.fromString(id)
        val rows = org.fileRows()
        val upload = UUID.fromString(rows.single { it["status"] == "RELEASED" }["id"] as String)
        val copy = UUID.fromString(rows.single { it["status"] == "ATTACHED" }["id"] as String)
        // The filing committed and its acknowledgement was lost: the cleanup finds the loan naming the copy and keeps it.
        releases.cleanUp(org.tenant, loan, upload, copy)
        assertEquals("ATTACHED", org.fileRows().single { it["id"] == copy.toString() }["status"])
        // A copy no loan names is released with the upload.
        val unfiled = org.approvedLoan()
        val other = org.releasing()
        val strayCopy = UUID.fromString(org.fileRows().single { it["owner"] == other && it["status"] == "ATTACHED" }["id"] as String)
        releases.cleanUp(org.tenant, UUID.fromString(unfiled), upload, strayCopy)
        assertEquals("RELEASED", org.fileRows().single { it["id"] == strayCopy.toString() }["status"])
    }

    @Test
    fun `TC-ASO-049-12 the filed pagare is the server's copy, out of the client's reach`() {
        val org = Org()
        val id = org.approvedLoan()
        val file = org.sent(id)
        val answer = org.confirm(id, file.id).ok()
        val served = answer.read<Map<String, Any?>>("$.signedPromissory")
        // (c) The hash stored is that of the bytes served from the copy.
        assertEquals(sha256(file.bytes), served["sha256"])
        assertEquals(served["sha256"], sha256(fetch(served["url"] as String)))
        // (a) The client still holds the upload's link: overwriting its object changes nothing of the loan's.
        val upload = org.fileRows().single { it["status"] == "RELEASED" }
        val copy = org.fileRows().single { it["status"] == "ATTACHED" }
        assertTrue(upload["id"] != copy["id"] && upload["object_key"] != copy["object_key"])
        assertEquals("pagare", upload["part"])
        assertEquals("pagare-copia", copy["part"], "the copy's part is the one the database requires of the loan's file")
        val other = pdf().copyOf(file.bytes.size)
        assertEquals(200, put(file.url, PDF, other), "the old link still writes the upload's own object")
        val again = org.get(id, org.filer).ok()
        assertEquals(sha256(file.bytes), sha256(fetch(again.read<String>("$.signedPromissory.url"))), "the served file is the copy's")
        assertEquals(
            copy["id"],
            org.query("SELECT promissory_file_id::text AS f FROM association_loan WHERE id = ?::uuid", id).single()["f"],
        )
        assertEquals(id, copy["owner"])
        // The signatures read the copy: the release completes.
        org.sign(id, org.s1).ok()
        org.sign(id, org.s2).ok()
        assertEquals("AUTORIZADO", org.statusOf(id))
        assertEquals(
            sha256(file.bytes),
            org.query("SELECT promissory_sha256 FROM association_loan WHERE id = ?::uuid", id).single()["promissory_sha256"],
        )
    }

    @Test
    fun `TC-ASO-050-07 status, version, body, permission, gate and tenant`() {
        val org = Org()
        val approved = org.approvedLoan()
        statusInvalid(org.sign(approved, org.s1), "APROBADO", "RELEASE_SIGN")
        val authorised = org.releasing().also { org.authorise(it) }
        statusInvalid(org.sign(authorised, org.s3), "AUTORIZADO", "RELEASE_SIGN")
        val rejected = org.releasing().also { org.reject(it, org.s1).ok() }
        statusInvalid(org.sign(rejected, org.s3), "RECHAZADO", "RELEASE_SIGN")
        val id = org.releasing()
        val current = org.version(id)
        org.sign(id, org.s1, version = current + 1).code(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(current))
        org.s1.client
            .post("$base/$id/release/sign", "")
            .code(428, "VERSION_REQUIRED")
        val post = { body: String -> org.s1.client.post("$base/$id/release/sign", body, mapOf("If-Match" to "\"$current\"")) }
        post("""{"extra":1}""").code(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        post("""{"actReference":"${"a".repeat(101)}"}""").code(400, "VALIDATION_FAILED")
        post("""{"actReference":"  "}""").code(400, "VALIDATION_FAILED")
        forbidden(org.sign(id, org.readOnly), PRES)
        // Nor an operator with no seat code, nor a credit approver (the credit's codes are not the release's).
        forbidden(org.sign(id, org.filer2), PRES)
        forbidden(org.sign(id, org.creditOnly), PRES)
        // The approval engine has no route that acts on a round: nothing there bypasses these checks.
        val round = org.query("SELECT release_round_id::text AS r FROM association_loan WHERE id = ?::uuid", id).single()["r"]
        for (path in listOf(
            "/api/v1/approval-plans",
            "/api/v1/approvals/$round",
            "/api/v1/approvals/$round/approve",
            "/api/v1/approval-rounds/$round",
        )) {
            for (answer in listOf(org.s1.client.post(path, "{}"), org.s1.client.put(path, "{}"), org.s1.client.delete(path))) {
                val status = answer.andReturn().response.status
                assertTrue(status == 404 || status == 405, "$path answered $status")
            }
        }
        val bare = Org(enabled = false)
        bare.sign(UUID.randomUUID().toString(), bare.person(PRES), version = 1).code(409, "ASO_NOT_ENABLED")
        val foreign = Org()
        foreign.sign(id, foreign.person(PRES), version = current).code(404, "RESOURCE_NOT_FOUND")
        assertEquals(0, org.signatures(id).size)
    }

    @Test
    fun `TC-ASO-050-08 two signers at once, and numbers under concurrency`() {
        val org = Org()
        val id = org.releasing()
        val version = org.version(id)
        val answers =
            listOf(org.s1, org.s2)
                .map { by -> CompletableFuture.supplyAsync { org.sign(id, by, version = version).andReturn().response } }
                .map { it.get() }
        assertEquals(listOf(200, 200), answers.map { it.status }, answers.map { it.contentAsString }.toString())
        assertEquals("AUTORIZADO", org.statusOf(id))
        assertEquals(2, org.signatures(id).size)
        // A request that finds the loan authorised already is refused for its status.
        statusInvalid(org.sign(id, org.s3), "AUTORIZADO", "RELEASE_SIGN")
        val x = org.releasing()
        val y = org.releasing()
        org.sign(x, org.s1).ok()
        org.sign(y, org.s3).ok()
        val numbers =
            listOf(x to org.s2, y to org.s5)
                .map { (loan, by) -> CompletableFuture.supplyAsync { org.sign(loan, by).andReturn().response } }
                .map { it.get() }
                .map {
                    assertEquals(200, it.status, it.contentAsString)
                    JsonPath.read<String>(it.contentAsString, "$.loanNumber") to JsonPath.read<String>(it.contentAsString, "$.orderNumber")
                }
        assertEquals(listOf("PR-$NUM_YEAR-000002", "PR-$NUM_YEAR-000003"), numbers.map { it.first }.sorted())
        assertEquals(listOf("SD-$NUM_YEAR-000002", "SD-$NUM_YEAR-000003"), numbers.map { it.second }.sorted())
    }

    // UC-ASO-051

    @Test
    fun `TC-ASO-051-01 a seat holder rejects the release`() {
        val org = Org()
        val id = org.releasing()
        val version = org.version(id)
        val plan = org.query("SELECT count(*) AS n FROM association_loan_instalment WHERE loan_id = ?::uuid", id).single()["n"]
        val answer = org.reject(id, org.s1, "Falta la firma de la Junta").ok().andExpect(header().string("ETag", "\"${version + 1}\""))
        assertEquals("RECHAZADO", answer.read<String>("$.status"))
        assertEquals(org.s1.id, answer.read<String>("$.rejectedBy"))
        assertEquals("Falta la firma de la Junta", answer.read<String>("$.rejectionReason"))
        assertEquals("REJECTED", org.roundStatus(id))
        assertEquals("REJECT" to org.s1.id, org.steps(id).last())
        assertEquals(
            "Falta la firma de la Junta",
            org
                .query(
                    "SELECT reason FROM approval_step WHERE kind = 'REJECT' AND round_id = (SELECT release_round_id FROM association_loan WHERE id = ?::uuid)",
                    id,
                ).single()["reason"],
        )
        assertEquals(plan, org.query("SELECT count(*) AS n FROM association_loan_instalment WHERE loan_id = ?::uuid", id).single()["n"])
        assertTrue(answer.read<Any?>("$.signedPromissory") != null && answer.read<Any?>("$.contractNumber") != null)
        assertEquals(listOf(true), org.logs("association_loan.release_reject").map { it["flag"] })
        assertFalse(auditEvents(org.tenant, "association_loan.release_reject").single().after!!.contains("Falta la firma"))
        assertFalse((org.logs("association_loan.release_reject").single()["detail"] as String).contains("Falta la firma"))
    }

    @Test
    fun `TC-ASO-051-02 after the first signature`() {
        val org = Org()
        val id = org.releasing()
        org.sign(id, org.s1).ok()
        org.reject(id, org.s1).ok()
        assertEquals("RECHAZADO", org.statusOf(id))
        assertEquals(1, org.signatures(id).size, "the signature is kept as history")
        statusInvalid(org.sign(id, org.s2), "RECHAZADO", "RELEASE_SIGN")
        val other = org.releasing()
        org.sign(other, org.s1).ok()
        org.reject(other, org.s2).ok()
        assertEquals("RECHAZADO", org.statusOf(other))
    }

    @Test
    fun `TC-ASO-051-03 the people who made the credit never reject`() {
        val org = Org()
        val id = org.releasing(editor = org.creator2)
        listOf(org.creator, org.creator2, org.analyst, org.approver).forEach { barred(org.reject(id, it), "REJECT", "EDITOR") }
        barred(org.reject(id, org.filer), "REJECT", "SUBMITTER")
        val issued = org.releasing(issuer = org.issuer)
        barred(org.reject(issued, org.issuer), "REJECT", "EDITOR")
        assertEquals("EN_LIBERACION", org.statusOf(issued))
        val byAdmin = org.releasing(creator = org.adminCreator)
        barred(org.reject(byAdmin, org.adminCreator), "REJECT", "EDITOR")
        assertEquals("EN_LIBERACION", org.statusOf(id))
        assertEquals("EN_LIBERACION", org.statusOf(byAdmin))
    }

    @Test
    fun `TC-ASO-051-04 the hash is free after a rejection, the reference is not`() {
        val org = Org()
        val bytes = pdf()
        val a = org.releasing(bytes = bytes, reference = "FIRMA-A")
        org.reject(a, org.s1).ok()
        val b = org.approvedLoan()
        val upload = org.sent(b, bytes = bytes)
        org
            .confirm(
                b,
                upload.id,
                reference = "FIRMA-A",
            ).code(409, "ASO_CONTRACT_REFERENCE_DUPLICATE")
            .andExpect(jsonPath("$.params.reason").value("LOAN"))
        org.confirm(b, upload.id, reference = "FIRMA-B").ok()
        assertEquals("EN_LIBERACION", org.statusOf(b))
        org.confirm(a, UUID.randomUUID().toString(), reference = "FIRMA-C").code(409, "ASO_PROMISSORY_ALREADY_FILED")
    }

    @Test
    fun `TC-ASO-051-06 status, version, body, permission, gate and tenant`() {
        val org = Org()
        val approved = org.approvedLoan()
        statusInvalid(org.reject(approved, org.s1), "APROBADO", "RELEASE_REJECT")
        val authorised = org.releasing().also { org.authorise(it) }
        statusInvalid(org.reject(authorised, org.s3), "AUTORIZADO", "RELEASE_REJECT")
        val rejected = org.releasing().also { org.reject(it, org.s1).ok() }
        statusInvalid(org.reject(rejected, org.s3), "RECHAZADO", "RELEASE_REJECT")
        val id = org.releasing()
        val current = org.version(id)
        org.reject(id, org.s1, version = current + 1).code(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(current))
        org.s1.client
            .post("$base/$id/release/reject", """{"reason":"x"}""")
            .code(428, "VERSION_REQUIRED")
        val post = { body: String -> org.s1.client.post("$base/$id/release/reject", body, mapOf("If-Match" to "\"$current\"")) }
        post("""{}""").code(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        post("""{"reason":"${"a".repeat(501)}"}""").code(400, "VALIDATION_FAILED")
        post("""{"reason":"x","extra":1}""").code(400, "VALIDATION_FAILED")
        forbidden(org.reject(id, org.readOnly), PRES)
        forbidden(org.reject(id, org.filer2), PRES)
        forbidden(org.reject(id, org.creditOnly), PRES)
        val bare = Org(enabled = false)
        bare.reject(UUID.randomUUID().toString(), bare.person(PRES), version = 1).code(409, "ASO_NOT_ENABLED")
        val foreign = Org()
        foreign.reject(id, foreign.person(PRES), version = current).code(404, "RESOURCE_NOT_FOUND")
        assertEquals("EN_LIBERACION", org.statusOf(id))
    }

    // UC-ASO-043

    @Test
    fun `TC-ASO-043-06 the signed pagare and the release`() {
        val org = Org()
        val id = org.releasing()
        org.sign(id, org.s1, act = "Acta 3").ok()
        val answer = org.get(id, org.s1).ok()
        val signed = answer.read<Map<String, Any?>>("$.signedPromissory")
        val file = org.fileOf(id)
        assertEquals(sha256(file.bytes), signed["sha256"])
        assertEquals(sha256(file.bytes), sha256(fetch(signed["url"] as String)))
        assertEquals(today.toString(), signed["signedOn"])
        assertEquals(org.filer.id, signed["uploadedBy"])
        assertTrue((signed["contractSignedReference"] as String).startsWith("FIRMA-"))
        assertEquals("OPEN", answer.read<String>("$.releaseRound.status"))
        assertEquals(
            listOf("SUBMIT", "EDIT", "EDIT", "EDIT", "VALIDATE").sorted(),
            answer.read<List<String>>("$.releaseRound.steps[*].kind").sorted(),
        )
        val signatures = answer.read<List<Map<String, Any?>>>("$.signatures")
        assertEquals(1, signatures.size)
        assertEquals("PRESIDENCIA", signatures.single()["seat"])
        assertEquals(org.s1.id, signatures.single()["signerId"])
        assertEquals("Acta 3", signatures.single()["actReference"])
        assertNull(answer.read<String?>("$.loanNumber"))
        assertFalse(answer.body().lowercase().contains("payeefingerprint"))
        // Before the filing nothing of it is there.
        val before = org.get(org.approvedLoan(), org.s1).ok()
        assertNull(before.read<Any?>("$.signedPromissory"))
        assertNull(before.read<Any?>("$.releaseRound"))
        assertEquals(0, before.read<List<Any?>>("$.signatures").size)
    }

    @Test
    fun `TC-ASO-043-07 an authorised loan and a loan rejected at the release`() {
        val org = Org()
        val authorised = org.releasing()
        org.authorise(authorised)
        val a = org.get(authorised, org.s1).ok()
        assertEquals("AUTORIZADO", a.read<String>("$.status"))
        assertEquals(2, a.read<List<Any?>>("$.signatures").size)
        assertEquals("PR-$NUM_YEAR-000001", a.read<String>("$.loanNumber"))
        assertEquals("SD-$NUM_YEAR-000001", a.read<String>("$.orderNumber"))
        assertEquals("APPROVED", a.read<String>("$.releaseRound.status"))
        assertTrue(a.read<String>("$.releasedAt").isNotBlank())
        assertEquals("STORED", a.read<String>("$.plan.source"))
        val rejected = org.releasing()
        org.reject(rejected, org.s1, "Documentación incompleta").ok()
        val r = org.get(rejected, org.s3).ok()
        assertEquals("REJECTED", r.read<String>("$.releaseRound.status"))
        assertEquals("Documentación incompleta", r.read<String>("$.rejectionReason"))
        assertEquals("STORED", r.read<String>("$.plan.source"))
        assertNotEquals(null, r.read<Any?>("$.signedPromissory"))
        assertNull(r.read<String?>("$.loanNumber"))
        // A reader without `association_loan.read` is refused (the link is issued after that permission).
        forbidden(org.get(authorised, org.person(CREATE)), READ)
    }

    // UC-ASO-055

    @Test
    fun `TC-ASO-055-07 the releases to sign`() {
        val org = Org()
        val first = org.releasing()
        org.passDays(1)
        val second = org.releasing()
        val done = org.releasing().also { org.authorise(it) }
        val credit = org.quote().also { org.receive(it).ok() }
        val rows = org.rows(org.s1)
        assertEquals(listOf(org.folio(first), org.folio(second)).sorted(), rows.keys.sorted(), "the two releases and nothing else")
        assertFalse(rows.containsKey(org.folio(done)))
        assertFalse(rows.containsKey(org.folio(credit)))
        val row = rows.getValue(org.folio(first))
        assertEquals("RELEASE", row["kind"])
        assertEquals("VALIDATE", row["nextStep"])
        assertEquals(emptyList<String>(), row["signedSeats"])
        assertEquals(listOf("PRESIDENCIA"), row["seats"])
        assertEquals(true, row["mayDecide"])
        assertNull(row["route"])
        assertNull(row["barredAs"])
        assertEquals(org.analyst.id, row["analystId"])
        assertEquals(version(org, first), (row["version"] as Number).toLong())
        // Oldest filed first.
        val items =
            org.s1.client
                .get(listPath)
                .ok()
                .read<List<Map<String, Any?>>>("$.items")
        assertEquals(listOf(org.folio(first), org.folio(second)), items.map { it["folio"] })
        assertTrue(items[0]["openedAt"].toString() < items[1]["openedAt"].toString())
        // A credit code sees the credits only; the kind filter follows the caller's codes.
        assertEquals(listOf(org.folio(credit)), org.rows(org.creditOnly).keys.toList())
        assertEquals(2, org.rows(org.s1, "kind" to "RELEASE").size)
        assertEquals(0, org.rows(org.s1, "kind" to "CREDIT").size)
        assertEquals(0, org.rows(org.creditOnly, "kind" to "RELEASE").size)
        org.s1.client
            .get(listPath, "kind" to "EXCEPTION")
            .code(400, "QUERY_PARAM_INVALID")
        forbidden(org.readOnly.client.get(listPath), APPROVE)
    }

    private fun version(
        org: Org,
        id: String,
    ) = org.version(id)

    @Test
    fun `TC-ASO-055-08 after the first signature`() {
        val org = Org()
        val id = org.releasing()
        org.sign(id, org.s1).ok()
        val folio = org.folio(id)
        val mine = org.rows(org.s1).getValue(folio)
        assertEquals("VALIDATOR", mine["barredAs"])
        assertEquals(false, mine["mayDecide"])
        val next = org.rows(org.s2).getValue(folio)
        assertEquals("APPROVE", next["nextStep"])
        assertEquals(listOf("PRESIDENCIA"), next["signedSeats"])
        assertEquals(listOf("TESORERIA"), next["seats"])
        assertEquals(true, next["mayDecide"])
        val same = org.rows(org.s3).getValue(folio)
        assertEquals(emptyList<String>(), same["seats"])
        assertEquals(false, same["mayDecide"])
        assertNull(same["barredAs"])
    }

    @Test
    fun `TC-ASO-055-09 the people who made the credit`() {
        val org = Org()
        val id = org.releasing()
        val folio = org.folio(id)
        listOf(org.creator, org.analyst, org.approver).forEach {
            val row = org.rows(it).getValue(folio)
            assertEquals("EDITOR", row["barredAs"])
            assertEquals(false, row["mayDecide"])
        }
        val filer = org.rows(org.filer).getValue(folio)
        assertEquals("SUBMITTER", filer["barredAs"])
        assertEquals(false, filer["mayDecide"])
    }

    @Test
    fun `TC-ASO-055-10 a decided release leaves the list`() {
        val org = Org()
        val authorised = org.releasing()
        val rejected = org.releasing()
        val open = org.releasing()
        assertEquals(3, org.rows(org.s1).size)
        org.authorise(authorised)
        org.reject(rejected, org.s1).ok()
        assertEquals(listOf(org.folio(open)), org.rows(org.s3).keys.toList())
    }

    private companion object {
        const val READ = "association_loan.read"
        const val CREATE = "association_loan.create"
        const val ANALYZE = "association_loan.analyze"
        const val APPROVE = "association_credit.approve"
        const val MEMBER_READ = "association_member.read"
        const val PRES = "association_release.sign_presidency"
        const val VICE = "association_release.sign_vice_presidency"
        const val TREAS = "association_release.sign_treasury"
        const val PDF = "application/pdf"

        /** Q100,000.00, the Gerencia's limit of the tests. */
        const val LIMIT = 10_000_000L
    }
}
