package com.bbacore.association.aso

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * UC-ASO-044, 045, 046 and 055 (T-ASOC S4 stage 1c-B, ADR-0030, ADR-0017 amendment 25): the reception of the signed request, the
 * credit's approval and rejection, and the credits a caller may decide. The three people of a decision are distinct everywhere: a
 * creator (`association_loan.create`), an analyst (`association_loan.analyze`) and a decider (`association_credit.approve` or
 * `.approve_unlimited`); an administrator profile holds every code. Every member and person is invented ("Asociado demo N").
 */
class AssociationCreditApiTest : AbstractApiTest() {
    private val base = "/api/v1/association/loans"
    private val listPath = "/api/v1/association/approvals"
    private val today get() = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala")))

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

    /** An association with its limit, the rates the quotes take, its people and its loans. */
    private inner class Org(
        enabled: Boolean = true,
        limit: Long = LIMIT,
        val tenant: UUID = TestTenants.create(),
    ) {
        private val people = mutableListOf<Person>()
        private var members = 0

        fun person(vararg permissions: String) = Person(tenant, *permissions).also { people += it }

        val creator by lazy { person(READ, CREATE, MEMBER_READ) }
        val creator2 by lazy { person(READ, CREATE) }
        val analyst by lazy { person(READ, ANALYZE) }
        val gerencia by lazy { person(READ, APPROVE) }
        val junta by lazy { person(READ, APPROVE, UNLIMITED) }
        val junta2 by lazy { person(READ, APPROVE, UNLIMITED) }
        val unlimitedOnly by lazy { person(READ, UNLIMITED) }
        val creatorApprover by lazy { person(READ, CREATE, APPROVE) }
        val analystApprover by lazy { person(READ, ANALYZE, APPROVE) }
        val creatorAnalyst by lazy { person(READ, CREATE, ANALYZE) }
        val editorAnalyst by lazy { person(READ, CREATE, ANALYZE) }
        val admin by lazy { person(*EVERY) }
        val admin2 by lazy { person(*EVERY) }

        init {
            if (enabled) {
                exec("INSERT INTO association_settings (tenant_id, approval_limit) VALUES ('$tenant', $limit)")
                agree("HASTA_100K", 1450, "2026-01-01")
                agree("TRAMO_100K_101K", 1500, "2026-01-01")
                agree("MAYOR_101K", 1600, "2026-01-01")
                agree("VEHICULO", 900, "2026-01-01")
            }
        }

        fun exec(vararg sql: String) = TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.execute(it) } } }

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun refused(vararg sql: String): String? = TestTenants.ownerAttempt(tenant, *sql)

        fun agree(
            band: String,
            bps: Int,
            on: String,
        ) = exec(
            "INSERT INTO association_rate_agreement (tenant_id, band, rate_bps, effective_on, act_reference, reason) " +
                "VALUES ('$tenant', '$band', $bps, '$on', 'Acta $band $on', 'Prueba')",
        )

        fun setLimit(cents: Long) = exec("UPDATE association_settings SET approval_limit = $cents, version = version + 1")

        /** Moves the clock [days] ahead; everyone signs in again (the access token lives 15 minutes). */
        fun passDays(days: Long) {
            clock.advance(Duration.ofDays(days))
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

        /** A quote by [by] (the creator); answers its id. */
        fun quote(
            amount: Long = 1_000_000,
            on: LocalDate = today.plusDays(20),
            member: String = member(),
            by: Person = creator,
        ): String =
            by.client
                .post(base, quoteBody(member, amount, on), mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .created()
                .read("$.id")

        fun quoteBody(
            member: String,
            amount: Long,
            on: LocalDate,
        ) = """{"memberId":"$member","purpose":"Compra de enseres","product":"FINANCIAMIENTO","amount":$amount,"disbursedOn":"$on",""" +
            """"policy":"TARIFARIO","termMonths":24,"method":"VENCIDA"}"""

        fun version(id: String): Long = query("SELECT version FROM association_loan WHERE id = ?::uuid", id).single()["version"] as Long

        fun statusOf(id: String): String = query("SELECT status FROM association_loan WHERE id = ?::uuid", id).single()["status"] as String

        fun dateOf(id: String): String =
            query("SELECT disbursement_date::text AS d FROM association_loan WHERE id = ?::uuid", id).single()["d"] as String

        fun get(
            id: String,
            by: Person = junta,
        ): ResultActions = by.client.get("$base/$id")

        fun receive(
            id: String,
            by: Person = analyst,
            reference: String = "REF-${UUID.randomUUID()}",
            result: String = "FAVORABLE",
            text: String = "Cumple con los requisitos",
            version: Long = version(id),
        ): ResultActions =
            by.client.post(
                "$base/$id/receive",
                """{"requestReference":"$reference","analysisResult":"$result","analysisText":"$text"}""",
                mapOf("If-Match" to "\"$version\""),
            )

        /** A quote created by [creator], received favourably by [analyst]; answers its id. */
        fun review(
            amount: Long = 1_000_000,
            creator: Person = this.creator,
            analyst: Person = this.analyst,
            on: LocalDate = today.plusDays(20),
        ): String = quote(amount, on, by = creator).also { receive(it, analyst).ok() }

        fun approve(
            id: String,
            by: Person = junta,
            date: String = dateOf(id),
            version: Long = version(id),
            places: String = "",
        ): ResultActions =
            by.client.post("$base/$id/approve", """{"disbursementDate":"$date"$places}""", mapOf("If-Match" to "\"$version\""))

        fun reject(
            id: String,
            by: Person = junta,
            reason: String = "No cumple la capacidad de pago",
            version: Long = version(id),
        ): ResultActions = by.client.post("$base/$id/reject", """{"reason":"$reason"}""", mapOf("If-Match" to "\"$version\""))

        /** A quote created by [by] and changed by [editor] (UC-ASO-041), twice when [twice]; answers its id. */
        fun changed(
            editor: Person,
            by: Person = creator,
            twice: Boolean = false,
        ): String =
            quote(by = by).also { id ->
                repeat(if (twice) 2 else 1) {
                    editor.client
                        .patch("$base/$id", """{"purpose":"Otro destino $it"}""", "\"${version(id)}\"")
                        .ok()
                }
            }

        fun steps(id: String): List<Pair<String, String>> =
            query(
                "SELECT s.kind, s.actor_id::text AS actor FROM approval_step s JOIN association_loan l ON l.credit_round_id = s.round_id " +
                    "WHERE l.id = ?::uuid ORDER BY s.occurred_at, s.id",
                id,
            ).map { it["kind"] as String to it["actor"] as String }

        fun roundStatus(id: String): String =
            query("SELECT r.status FROM approval_round r JOIN association_loan l ON l.credit_round_id = r.id WHERE l.id = ?::uuid", id)
                .single()["status"] as String

        fun logs(event: String) = query("SELECT detail::text AS detail, flag FROM association_log WHERE event = ? ORDER BY at, id", event)

        fun list(
            by: Person = junta,
            vararg query: Pair<String, String>,
        ): ResultActions = by.client.get(listPath, *query)

        /** The list's rows by folio. */
        fun rows(
            by: Person = junta,
            vararg query: Pair<String, String>,
        ): Map<String, Map<String, Any?>> =
            list(by, *query).ok().read<List<Map<String, Any?>>>("$.items").associateBy { it["folio"] as String }

        fun folio(id: String): String = query("SELECT folio FROM association_loan WHERE id = ?::uuid", id).single()["folio"] as String
    }

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.code(
        httpStatus: Int,
        code: String,
    ): ResultActions = expect(httpStatus).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.ok(): ResultActions = expect(200)

    private fun ResultActions.created(): ResultActions = expect(201)

    /** The status, with the body in the message when it is another. */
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

    private fun sha256(text: String) =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    // UC-ASO-044

    @Test
    fun `TC-ASO-044-01 a favourable analysis submits the round and notes the creator`() {
        val org = Org()
        val member = org.member()
        val id = org.quote(member = member)
        val answer =
            org
                .receive(id, org.analyst, reference = "SOL-0001")
                .ok()
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals("EN_APROBACION", answer.read<String>("$.status"))
        assertEquals(org.analyst.id, answer.read<String>("$.analystId"))
        assertEquals(2, answer.read<Int>("$.version"))
        assertEquals("SOL-0001", answer.read<String>("$.requestReference"))
        val round = org.query("SELECT id::text AS id, status, subject_type FROM approval_round WHERE subject_id = ?::uuid", id).single()
        assertEquals(round["id"], answer.read<String>("$.creditRoundId"))
        assertEquals("OPEN", round["status"])
        assertEquals("ASOC_CREDIT", round["subject_type"])
        assertEquals(listOf("SUBMIT" to org.analyst.id, "EDIT" to org.creator.id), org.steps(id))
        val stored =
            org
                .query(
                    "SELECT member_fingerprint, m.name, m.employer_code FROM association_loan l JOIN association_member m ON m.id = l.member_id WHERE l.id = ?::uuid",
                    id,
                ).single()
        val fingerprint = stored["member_fingerprint"] as String
        assertTrue(Regex("[0-9a-f]{64}").matches(fingerprint))
        assertNotEquals(stored["name"], fingerprint)
        assertNotEquals(stored["employer_code"], fingerprint)
        assertEquals(sha256("${stored["name"]}\u0000${stored["employer_code"]}"), fingerprint)
        assertEquals(1, auditEvents(org.tenant, "association_loan.receive").size)
        assertEquals(1, org.logs("association_loan.receive").size)
    }

    @Test
    fun `TC-ASO-044-02 an unfavourable analysis ends the request with no round`() {
        val org = Org()
        val id = org.quote()
        val folio = org.folio(id)
        val answer = org.receive(id, result = "DESFAVORABLE", text = "No cumple", reference = "SOL-0002").ok()
        assertEquals("RECHAZADO", answer.read<String>("$.status"))
        assertEquals("DESFAVORABLE", answer.read<String>("$.analysisResult"))
        assertEquals("SOL-0002", answer.read<String>("$.requestReference"))
        assertEquals(folio, answer.read<String>("$.folio"))
        assertEquals(24, answer.read<Int>("$.termMonths"))
        assertEquals(1450, answer.read<Int>("$.rateBps"))
        assertEquals(0, org.query("SELECT 1 FROM approval_round WHERE subject_id = ?::uuid", id).size)
        assertNull(org.query("SELECT member_fingerprint FROM association_loan WHERE id = ?::uuid", id).single()["member_fingerprint"])
        assertEquals(listOf(true), org.logs("association_loan.receive").map { it["flag"] })
        val version = org.version(id)
        statusInvalid(org.creator.client.patch("$base/$id", """{"purpose":"Otro destino"}""", "\"$version\""), "RECHAZADO", "UPDATE")
        statusInvalid(org.creator.client.post("$base/$id/discard", null, mapOf("If-Match" to "\"$version\"")), "RECHAZADO", "DISCARD")
    }

    @Test
    fun `TC-ASO-044-03 a duplicate request reference`() {
        val org = Org()
        val other = Org()
        val first = org.quote()
        val second = org.quote()
        val foreign = other.quote()
        org.receive(first, reference = "REF-1").ok()
        org.receive(second, reference = "REF-1").code(409, "ASO_REQUEST_REFERENCE_DUPLICATE")
        assertEquals("COTIZACION", org.statusOf(second))
        org.receive(second, reference = "REF-2").ok()
        other.receive(foreign, reference = "REF-1").ok()
    }

    @Test
    fun `TC-ASO-044-04 the planned date has passed`() {
        val org = Org()
        val id = org.quote(on = today.plusDays(1))
        val planned = today.plusDays(1)
        org.passDays(3)
        org
            .receive(id)
            .code(422, "ASO_DATE_PASSED")
            .andExpect(jsonPath("$.params.date").value(planned.toString()))
            .andExpect(jsonPath("$.params.today").value(today.toString()))
        assertEquals("COTIZACION", org.statusOf(id))
        // An unfavourable analysis is not held to the date.
        org.receive(id, result = "DESFAVORABLE").ok()
        assertEquals("RECHAZADO", org.statusOf(id))
    }

    @Test
    fun `TC-ASO-044-05 a Board agreement changed the rate since the quote`() {
        val org = Org()
        val id = org.quote(on = today.plusDays(14))
        org.agree("HASTA_100K", 1500, today.plusDays(7).toString())
        org
            .receive(id)
            .code(409, "ASO_TERMS_CHANGED")
            .andExpect(jsonPath("$.params.reason").value("RATE"))
            .andExpect(jsonPath("$.params.rateBps").value(1500))
        assertEquals("COTIZACION", org.statusOf(id))
        assertEquals(1450, org.query("SELECT rate_bps FROM association_loan WHERE id = ?::uuid", id).single()["rate_bps"])
        val fresh =
            org.creator.client
                .post(
                    base,
                    org.quoteBody(org.member(), 1_000_000, today.plusDays(14)),
                    mapOf(
                        "Idempotency-Key" to UUID.randomUUID().toString(),
                    ),
                ).created()
        assertEquals(1500, fresh.read<Int>("$.rateBps"))
    }

    @Test
    fun `TC-ASO-044-06 the season and the member still hold`() {
        val org = Org()
        // A single payment's season is a function of its stored date, which the quote checked: the reception checks it again. The
        // fixture is a Bono 14 written as the owner with an August disbursement, which the quote would have refused.
        val member = org.member()
        var august = LocalDate.of(today.year, 8, 10)
        if (august.isBefore(today)) august = august.plusYears(1)
        org.exec(
            "INSERT INTO association_loan (tenant_id, folio, member_id, product, amount, rate_bps, band, policy, method, " +
                "disbursement_date, " +
                "maturity_date, day_base, purpose, created_by, updated_by) VALUES ('${org.tenant}', 'SC-$NUM_YEAR-000900', " +
                "'$member', 'BONO14', " +
                "400000, 1450, 'HASTA_100K', 'TARIFARIO', 'UNICO', '$august', '${august.plusDays(100)}', 365, 'Compra', " +
                "'${org.creator.id}', '${org.creator.id}')",
        )
        val seasonal =
            org
                .query(
                    "SELECT id::text AS id FROM association_loan WHERE folio = 'SC-$NUM_YEAR-000900'",
                ).single()["id"] as String
        org
            .receive(seasonal)
            .code(422, "ASO_SEASON_INVALID")
            .andExpect(jsonPath("$.params.product").value("BONO14"))
            .andExpect(jsonPath("$.params.month").value(8))
        val inactive = org.member()
        val id = org.quote(member = inactive)
        org.exec("UPDATE association_member SET status = 'INACTIVO', left_on = '2026-01-01', version = version + 1 WHERE id = '$inactive'")
        org.receive(id).code(422, "ASO_MEMBER_NOT_ACTIVE").andExpect(jsonPath("$.params.status").value("INACTIVO"))
        assertEquals(0, org.query("SELECT 1 FROM approval_round").size)
        assertEquals("COTIZACION", org.statusOf(id))
    }

    @Test
    fun `TC-ASO-044-07 only a quote is received`() {
        val org = Org()
        val review = org.review()
        val approved = org.review().also { org.approve(it).ok() }
        val rejected = org.quote().also { org.receive(it, result = "DESFAVORABLE").ok() }
        val dropped =
            org.quote().also {
                org.creator.client
                    .post("$base/$it/discard", null, mapOf("If-Match" to "\"1\""))
                    .ok()
            }
        val before =
            mapOf(
                review to org.version(review),
                approved to org.version(approved),
                rejected to org.version(rejected),
                dropped to org.version(dropped),
            )
        val statuses = listOf(review to "EN_APROBACION", approved to "APROBADO", rejected to "RECHAZADO", dropped to "DESCARTADO")
        statuses.forEach { (id, status) ->
            statusInvalid(org.receive(id), status, "RECEIVE")
            assertEquals(before[id], org.version(id))
        }
        assertEquals(1, org.query("SELECT 1 FROM approval_round WHERE subject_id = ?::uuid", review).size)
    }

    @Test
    fun `TC-ASO-044-08 version, body, permission, tenant`() {
        val org = Org()
        val other = Org()
        val id = org.quote()
        val path = "$base/$id/receive"
        val good = """{"requestReference":"REF-8","analysisResult":"FAVORABLE","analysisText":"Cumple"}"""
        org.receive(id, version = 7).code(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        org.analyst.client
            .post(path, good)
            .code(428, "VERSION_REQUIRED")
        val ifMatch = mapOf("If-Match" to "\"1\"")
        org.analyst.client
            .post(path, """{"analysisResult":"FAVORABLE","analysisText":"Cumple"}""", ifMatch)
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("requestReference"))
        org.analyst.client
            .post(path, """{"requestReference":"REF-8","analysisResult":"QUIZAS","analysisText":"Cumple"}""", ifMatch)
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("analysisResult"))
        org.analyst.client
            .post(path, """{"requestReference":"REF-8","analysisResult":"FAVORABLE","analysisText":"${"x".repeat(1001)}"}""", ifMatch)
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("analysisText"))
        forbidden(org.creator.client.post(path, good, ifMatch), "association_loan.analyze")
        other.receive(id, other.analyst, version = 1).code(404, "RESOURCE_NOT_FOUND")
        assertEquals("COTIZACION", org.statusOf(id))
    }

    @Test
    fun `TC-ASO-044-09 the creator is barred from analysing, whatever the result, and nothing changes`() {
        val org = Org()
        val id = org.quote(by = org.creatorAnalyst)
        val before = org.version(id)
        barred(org.receive(id, org.creatorAnalyst), "VALIDATE", "EDITOR")
        barred(org.receive(id, org.creatorAnalyst, result = "DESFAVORABLE"), "VALIDATE", "EDITOR")
        assertEquals("COTIZACION", org.statusOf(id))
        assertEquals(before, org.version(id))
        assertTrue(org.query("SELECT 1 FROM approval_round WHERE subject_id = ?::uuid", id).isEmpty())
        assertTrue(org.query("SELECT 1 FROM association_loan WHERE id = ?::uuid AND analyst_id IS NOT NULL", id).isEmpty())
        // An administrator holding every code is bound like anyone: as the creator, not as a stranger.
        val own = org.quote(by = org.admin)
        barred(org.receive(own, org.admin), "VALIDATE", "EDITOR")
        assertEquals("COTIZACION", org.statusOf(own))
        org.receive(own, org.admin2).ok()
    }

    @Test
    fun `TC-ASO-044-13 whoever changed the quote is barred from analysing it`() {
        val org = Org()
        val id = org.changed(org.editorAnalyst)
        barred(org.receive(id, org.editorAnalyst), "VALIDATE", "EDITOR")
        barred(org.receive(id, org.editorAnalyst, result = "DESFAVORABLE"), "VALIDATE", "EDITOR")
        assertEquals("COTIZACION", org.statusOf(id))
        assertTrue(org.query("SELECT 1 FROM approval_round WHERE subject_id = ?::uuid", id).isEmpty())
        // A stranger to the quote analyses it, and the other order of the same two people works too.
        org.receive(id, org.analyst).ok()
        assertEquals("EN_APROBACION", org.statusOf(id))
        val reversed = org.changed(org.creatorAnalyst, by = org.editorAnalyst)
        barred(org.receive(reversed, org.creatorAnalyst), "VALIDATE", "EDITOR")
        barred(org.receive(reversed, org.editorAnalyst), "VALIDATE", "EDITOR")
    }

    @Test
    fun `TC-ASO-044-14 a wrong status answers its own code before the segregation check`() {
        val org = Org()
        val id = org.quote(by = org.creatorAnalyst)
        org.exec("UPDATE association_loan SET status = 'DESCARTADO', version = version + 1 WHERE id = '$id'")
        statusInvalid(org.receive(id, org.creatorAnalyst), "DESCARTADO", "RECEIVE")
    }

    @Test
    fun `TC-ASO-044-15 creator, analyst and approver are three distinct people, and each pair is barred`() {
        val org = Org()
        val id = org.review(creator = org.creatorApprover, analyst = org.analystApprover)
        assertEquals(setOf(org.creatorApprover.id, org.analystApprover.id, org.gerencia.id).size, 3)
        barred(org.approve(id, org.creatorApprover), "APPROVE", "EDITOR")
        barred(org.approve(id, org.analystApprover), "APPROVE", "SUBMITTER")
        org.approve(id, org.gerencia).ok()
    }

    @Test
    fun `TC-ASO-044-10 the audit event and the log carry no free text`() {
        val org = Org()
        val id = org.quote()
        org.receive(id, reference = "REF-XYZ-10", text = "Texto-de-analisis-reservado").ok()
        val rejected = org.quote()
        org.receive(rejected, result = "DESFAVORABLE", reference = "REF-XYZ-11", text = "Otro-texto-reservado").ok()
        val folio = org.folio(id)
        val events = auditEvents(org.tenant, "association_loan.receive")
        assertEquals(2, events.size)
        val audit = events.first().after!!
        listOf(folio, "FAVORABLE", "REF-XYZ-10", "GERENCIA").forEach { assertTrue(audit.contains(it), "the audit event holds $it: $audit") }
        assertEquals(org.analyst.id, events.first().actorId.toString())
        events.forEach { assertFalse(it.after!!.contains("reservado")) }
        val logs = org.logs("association_loan.receive")
        assertEquals(listOf(false, true), logs.map { it["flag"] })
        logs.forEach { assertFalse((it["detail"] as String).contains("reservado")) }
        assertTrue((logs.first()["detail"] as String).contains("REF-XYZ-10"))
    }

    @Test
    fun `TC-ASO-044-11 the database keeps the status`() {
        val org = Org()
        val id = org.quote()
        val by = org.analyst.id

        fun move(status: String) =
            "UPDATE association_loan SET status = '$status', version = version + 1, updated_by = '$by' WHERE id = '$id'"
        assertNotNull(org.refused(move("EN_APROBACION")))
        assertNotNull(
            org.refused(
                "UPDATE association_loan SET status = 'EN_APROBACION', request_reference = 'X-1', analysis_result = 'FAVORABLE', " +
                    "analysis_text = 'Cumple', member_fingerprint = '${"a".repeat(
                        64,
                    )}', version = version + 1, updated_by = '$by' WHERE id = '$id'",
            ),
        )
        assertNotNull(
            org.refused(
                "UPDATE association_loan SET status = 'EN_APROBACION', request_reference = 'X-1', analysis_result = 'FAVORABLE', " +
                    "analysis_text = 'Cumple', analyst_id = '$by', version = version + 1, updated_by = '$by' WHERE id = '$id'",
            ),
        )
        listOf("EN_LIBERACION", "AUTORIZADO", "VIGENTE", "PAGADO").forEach { assertNotNull(org.refused(move(it)), it) }
        assertEquals("COTIZACION", org.statusOf(id))
    }

    @Test
    fun `TC-ASO-044-12 whoever changed the quote is noted on the round as an editor`() {
        val org = Org()
        val id = org.changed(org.creatorApprover, twice = true)
        org.receive(id, org.analyst).ok()
        assertEquals(
            listOf("SUBMIT" to org.analyst.id, "EDIT" to org.creator.id, "EDIT" to org.creatorApprover.id),
            org.steps(id),
        )
        // A quote nobody else changed has the creator's EDIT only.
        val plain = org.review()
        assertEquals(listOf("SUBMIT" to org.analyst.id, "EDIT" to org.creator.id), org.steps(plain))
        // The creator who also changed it is noted once.
        val own = org.quote()
        org.creator.client
            .patch("$base/$own", """{"purpose":"Otro destino"}""", "\"1\"")
            .ok()
        org.receive(own, org.analyst).ok()
        assertEquals(listOf("SUBMIT" to org.analyst.id, "EDIT" to org.creator.id), org.steps(own))
        assertFalse(auditEvents(org.tenant, "association_loan.receive").first().after!!.contains(org.creatorApprover.id))
    }

    // UC-ASO-045

    @Test
    fun `TC-ASO-045-01 Gerencia approves at the limit exactly`() {
        val org = Org()
        val id = org.review(amount = LIMIT)
        val answer = org.approve(id, org.gerencia).ok().andExpect(header().string("ETag", "\"3\""))
        assertEquals("APROBADO", answer.read<String>("$.status"))
        assertEquals("GERENCIA", answer.read<String>("$.approvalRoute"))
        assertEquals(org.gerencia.id, answer.read<String>("$.approvedBy"))
        assertTrue(Regex("CT-\\d{4}-\\d{6}").matches(answer.read<String>("$.contractNumber")))
        assertEquals("STORED", answer.read<String>("$.plan.source"))
        assertEquals("APPROVED", org.roundStatus(id))
        assertEquals(listOf("SUBMIT", "EDIT", "APPROVE"), org.steps(id).map { it.first })
        assertEquals(1, auditEvents(org.tenant, "association_loan.approve").size)
    }

    @Test
    fun `TC-ASO-045-02 one cent over the limit needs the unlimited code`() {
        val org = Org()
        val id = org.review(amount = LIMIT + 1)
        forbidden(org.approve(id, org.gerencia), "association_credit.approve_unlimited")
        assertEquals("OPEN", org.roundStatus(id))
        assertEquals(listOf("SUBMIT", "EDIT"), org.steps(id).map { it.first })
        assertEquals("EN_APROBACION", org.statusOf(id))
        val answer = org.approve(id, org.junta).ok()
        assertEquals("APROBADO", answer.read<String>("$.status"))
        assertEquals("JUNTA", answer.read<String>("$.approvalRoute"))
    }

    @Test
    fun `TC-ASO-045-03 a limit of 0 sends every credit to the Junta`() {
        val org = Org(limit = 0)
        val id = org.review(amount = 50_000)
        forbidden(org.approve(id, org.gerencia), "association_credit.approve_unlimited")
        assertEquals("JUNTA", org.approve(id, org.junta).ok().read<String>("$.approvalRoute"))
    }

    @Test
    fun `TC-ASO-045-04 a lowered limit re-routes an open request`() {
        val org = Org()
        val id = org.review(amount = 5_000_000)
        assertEquals("GERENCIA", org.get(id).ok().read<String>("$.route"))
        assertEquals("GERENCIA", org.rows().getValue(org.folio(id))["route"])
        org.setLimit(4_000_000)
        assertEquals("JUNTA", org.get(id).ok().read<String>("$.route"))
        assertEquals("JUNTA", org.rows().getValue(org.folio(id))["route"])
        forbidden(org.approve(id, org.gerencia), "association_credit.approve_unlimited")
        assertEquals("JUNTA", org.approve(id, org.junta).ok().read<String>("$.approvalRoute"))
    }

    @Test
    fun `TC-ASO-045-05 the Junta approves below the limit`() {
        val org = Org()
        val first = org.review(amount = 1_000_000)
        val second = org.review(amount = 1_000_000)
        val answer = org.approve(first, org.unlimitedOnly).ok()
        assertEquals("APROBADO", answer.read<String>("$.status"))
        assertEquals("GERENCIA", answer.read<String>("$.approvalRoute"))
        assertEquals(org.unlimitedOnly.id, answer.read<String>("$.approvedBy"))
        assertEquals("GERENCIA", org.approve(second, org.junta).ok().read<String>("$.approvalRoute"))
    }

    @Test
    fun `TC-ASO-045-06 the analyst is barred`() {
        val org = Org()
        val id = org.review(analyst = org.analystApprover)
        barred(org.approve(id, org.analystApprover), "APPROVE", "SUBMITTER")
        assertEquals("OPEN", org.roundStatus(id))
        assertEquals("EN_APROBACION", org.statusOf(id))
    }

    @Test
    fun `TC-ASO-045-07 the creator is barred, with three distinct people`() {
        val org = Org()
        val id = org.review(creator = org.creatorApprover)
        barred(org.approve(id, org.creatorApprover), "APPROVE", "EDITOR")
        assertEquals("EN_APROBACION", org.statusOf(id))
        org.approve(id, org.gerencia).ok()
        assertEquals(setOf(org.creatorApprover.id, org.analyst.id, org.gerencia.id).size, 3)
    }

    @Test
    fun `TC-ASO-045-08 an administrator holding every code is barred like anyone`() {
        val org = Org()
        val own = org.review(creator = org.admin)
        barred(org.approve(own, org.admin), "APPROVE", "EDITOR")
        val analysed = org.review(creator = org.creator2, analyst = org.admin)
        barred(org.approve(analysed, org.admin), "APPROVE", "SUBMITTER")
        assertEquals("EN_APROBACION", org.statusOf(own))
        assertEquals("EN_APROBACION", org.statusOf(analysed))
        org.approve(analysed, org.admin2).ok()
    }

    @Test
    fun `TC-ASO-045-09 stale or missing version, wrong status`() {
        val org = Org()
        val id = org.review()
        org.approve(id, version = 9).code(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(2))
        org.junta.client
            .post("$base/$id/approve", """{"disbursementDate":"${org.dateOf(id)}"}""")
            .code(428, "VERSION_REQUIRED")
        val quote = org.quote()
        val approved = org.review().also { org.approve(it).ok() }
        val rejected = org.review().also { org.reject(it).ok() }
        statusInvalid(org.approve(quote, date = org.dateOf(quote)), "COTIZACION", "APPROVE")
        statusInvalid(org.approve(approved), "APROBADO", "APPROVE")
        statusInvalid(org.approve(rejected), "RECHAZADO", "APPROVE")
        assertEquals(3, org.version(approved))
        assertEquals(1, org.query("SELECT 1 FROM association_loan_instalment WHERE loan_id = ?::uuid AND number = 1", approved).size)
        // Two approvals of one loan at once: one wins, the other is refused.
        val racing = org.review()
        val date = org.dateOf(racing)
        val version = org.version(racing)
        val answers =
            listOf(org.junta, org.junta2)
                .map { by -> CompletableFuture.supplyAsync { org.approve(racing, by, date, version).andReturn().response } }
                .map { it.get() }
        assertEquals(listOf(200), answers.map { it.status }.filter { it == 200 })
        assertTrue(answers.map { it.status }.filter { it != 200 }.all { it == 412 || it == 409 }, answers.map { it.status }.toString())
        assertEquals(1, org.steps(racing).count { it.first == "APPROVE" })
        assertEquals(1, org.query("SELECT 1 FROM association_loan WHERE id = ?::uuid AND contract_number IS NOT NULL", racing).size)
        assertEquals(24, org.query("SELECT 1 FROM association_loan_instalment WHERE loan_id = ?::uuid", racing).size)
    }

    @Test
    fun `TC-ASO-045-10 the member's identity changed`() {
        val org = Org()
        val id = org.review()
        org.exec("UPDATE association_member SET name = 'Asociado demo renombrado', version = version + 1")
        org.approve(id, org.gerencia).code(409, "ASO_MEMBER_CHANGED")
        assertEquals("EN_APROBACION", org.statusOf(id))
        assertEquals("OPEN", org.roundStatus(id))
        assertEquals(2, org.version(id))
        org.reject(id, org.gerencia).ok()
        assertEquals("RECHAZADO", org.statusOf(id))
    }

    @Test
    fun `TC-ASO-045-11 the date confirmation`() {
        val org = Org()
        val id = org.review(on = today.plusDays(1))
        val planned = org.dateOf(id)
        org
            .approve(id, date = today.plusDays(9).toString())
            .code(409, "ASO_TERMS_CHANGED")
            .andExpect(jsonPath("$.params.reason").value("DATE"))
            .andExpect(jsonPath("$.params.disbursedOn").value(planned))
        org.junta.client
            .post("$base/$id/approve", "{}", mapOf("If-Match" to "\"2\""))
            .code(400, "VALIDATION_FAILED")
        org.junta.client
            .post("$base/$id/approve", """{"disbursementDate":"13/01/2027"}""", mapOf("If-Match" to "\"2\""))
            .code(400, "VALIDATION_FAILED")
        org.passDays(3)
        org
            .approve(id, date = planned)
            .code(422, "ASO_DATE_PASSED")
            .andExpect(jsonPath("$.params.date").value(planned))
            .andExpect(jsonPath("$.params.today").value(today.toString()))
        assertEquals("EN_APROBACION", org.statusOf(id))
        assertEquals("OPEN", org.roundStatus(id))
        assertEquals(0, org.query("SELECT 1 FROM association_loan_instalment").size)
    }

    @Test
    fun `TC-ASO-045-12 the plan is frozen and the contract numbered`() {
        val org = Org()
        val id = org.review()
        val before = org.get(id).ok().read<List<Map<String, Any?>>>("$.plan.instalments")
        assertEquals("COMPUTED", org.get(id).ok().read<String>("$.plan.source"))
        org.approve(id, org.gerencia).ok()
        val stored =
            org.query(
                "SELECT number, due_on::text AS due_on, opening, interest, capital, payment, closing FROM association_loan_instalment WHERE loan_id = ?::uuid ORDER BY number",
                id,
            )
        assertEquals(24, stored.size)
        assertEquals(1_000_000L, stored.sumOf { it["capital"] as Long })
        assertEquals(
            before.map {
                listOf(it["number"], it["dueOn"], it["opening"], it["interest"], it["capital"], it["payment"], it["closing"]).map { v ->
                    v.toString()
                }
            },
            stored.map {
                listOf(it["number"], it["due_on"], it["opening"], it["interest"], it["capital"], it["payment"], it["closing"]).map { v ->
                    v.toString()
                }
            },
        )
        // A Board agreement now changes the band's rate: the stored plan does not move.
        org.agree("HASTA_100K", 1700, today.toString())
        val after = org.get(id).ok()
        assertEquals("STORED", after.read<String>("$.plan.source"))
        assertEquals(before, after.read<List<Map<String, Any?>>>("$.plan.instalments"))
        // The contract's numbers run one after the other from the year's counter, apart from the folios'; two approvals at once take distinct ones.
        assertEquals("CT-$NUM_YEAR-000001", after.read<String>("$.contractNumber"))
        val a = org.review()
        val b = org.review()
        val numbers =
            listOf(a to org.junta, b to org.junta2)
                .map { (loan, by) -> CompletableFuture.supplyAsync { org.approve(loan, by).andReturn().response } }
                .map { it.get() }
                .map {
                    assertEquals(200, it.status, it.contentAsString)
                    JsonPath.read<String>(it.contentAsString, "$.contractNumber")
                }
        assertEquals(listOf("CT-$NUM_YEAR-000002", "CT-$NUM_YEAR-000003"), numbers.sorted())
        assertNotNull(org.refused("UPDATE association_loan_instalment SET payment = payment + 1 WHERE loan_id = '$id'"))
        // The plan shapes beyond the monthly arrears: an anticipated plan and a single payment are stored as the quote showed them.
        val date = today.plusDays(20)
        val single = if (date.monthValue in listOf(1, 2, 3, 4, 5, 6, 12)) "BONO14" else "AGUINALDO"
        listOf(
            """"product":"FINANCIAMIENTO","amount":900000,"termMonths":18,"method":"ANTICIPADA"""" to 18,
            """"product":"$single","amount":400000""" to 1,
        ).forEach { (terms, count) ->
            val loan =
                org.creator.client
                    .post(
                        base,
                        """{"memberId":"${org.member()}","purpose":"Compra","disbursedOn":"$date","policy":"TARIFARIO",$terms}""",
                        mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                    ).created()
                    .read<String>("$.id")
            val shown = org.get(loan).ok().read<List<Map<String, Any?>>>("$.plan.instalments")
            org.receive(loan).ok()
            org.approve(loan, org.junta).ok()
            val kept = org.get(loan).ok().read<List<Map<String, Any?>>>("$.plan.instalments")
            assertEquals(count, kept.size)
            assertEquals(shown, kept)
        }
        assertNotNull(org.refused("DELETE FROM association_loan_instalment WHERE loan_id = '$id'"))
    }

    @Test
    fun `TC-ASO-045-13 the pagaré issued with the approval`() {
        val org = Org()
        val places = ""","issuePlace":"Ciudad de Guatemala","paymentPlace":"Guatemala""""
        val both = org.review()
        val answer = org.approve(both, places = places).ok()
        assertTrue(Regex("PG-\\d{4}-\\d{6}").matches(answer.read<String>("$.promissory.number")))
        assertEquals("Ciudad de Guatemala", answer.read<String>("$.promissory.issuePlace"))
        assertEquals("Guatemala", answer.read<String>("$.promissory.paymentPlace"))
        assertEquals(today.toString(), answer.read<String>("$.promissory.issuedOn"))
        assertEquals(1, auditEvents(org.tenant, "association_loan.promissory_issue").size)
        val one = org.review()
        org
            .approve(one, places = ""","issuePlace":"Ciudad de Guatemala"""")
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("paymentPlace"))
        org.approve(one, places = ""","issuePlace":"","paymentPlace":"Guatemala"""").code(400, "VALIDATION_FAILED")
        org.approve(one, places = ""","issuePlace":"${"x".repeat(101)}","paymentPlace":"Guatemala"""").code(400, "VALIDATION_FAILED")
        assertEquals("EN_APROBACION", org.statusOf(one))
        val none = org.approve(one).ok()
        assertNull(none.read<Any?>("$.promissory"))
        org.creator.client
            .post(
                "$base/$one/promissory-note",
                """{"issuePlace":"Ciudad de Guatemala","paymentPlace":"Guatemala"}""",
                mapOf(
                    "If-Match" to "\"3\"",
                ),
            ).ok()
    }

    @Test
    fun `TC-ASO-045-14 permission, gate and tenant`() {
        val org = Org()
        val other = Org()
        val off = Org(enabled = false)
        val id = org.review()
        forbidden(org.approve(id, org.creator), "association_credit.approve")
        forbidden(org.approve(id, org.analyst), "association_credit.approve")
        // A holder of a release seat code decides no credit either.
        forbidden(org.approve(id, org.person(READ, "association_release.sign_presidency")), "association_credit.approve")
        off.gerencia.client
            .post("$base/${UUID.randomUUID()}/approve", """{"disbursementDate":"2027-01-15"}""", mapOf("If-Match" to "\"1\""))
            .code(409, "ASO_NOT_ENABLED")
        other.approve(id, other.gerencia, date = org.dateOf(id), version = 2).code(404, "RESOURCE_NOT_FOUND")
        assertEquals("EN_APROBACION", org.statusOf(id))
    }

    @Test
    fun `TC-ASO-045-15 the audit events and the log carry no free text`() {
        val org = Org()
        val id = org.review()
        org
            .approve(
                id,
                org.gerencia,
                places = ""","issuePlace":"Lugar-de-emision-reservado","paymentPlace":"Lugar-de-pago-reservado"""",
            ).ok()
        val folio = org.folio(id)
        val approve = auditEvents(org.tenant, "association_loan.approve").single().after!!
        listOf(folio, "CT-$NUM_YEAR-000001", "GERENCIA", "1000000").forEach {
            assertTrue(approve.contains(it), "the approval holds $it: $approve")
        }
        assertEquals(org.gerencia.id, auditEvents(org.tenant, "association_loan.approve").single().actorId.toString())
        val issue = auditEvents(org.tenant, "association_loan.promissory_issue").single().after!!
        assertTrue(issue.contains("PG-$NUM_YEAR-000001"))
        val texts =
            listOf(approve, issue) + org.logs("association_loan.approve").map { it["detail"] as String } +
                org.logs("association_loan.promissory_issue").map { it["detail"] as String }
        texts.forEach { text ->
            listOf("reservado", "Compra de enseres", "Cumple con los requisitos").forEach { assertFalse(text.contains(it), "$it in $text") }
        }
        val pagare =
            org
                .query(
                    "SELECT promissory_issue_place, promissory_payment_place FROM association_loan WHERE id = ?::uuid",
                    id,
                ).single()
        assertEquals("Lugar-de-emision-reservado", pagare["promissory_issue_place"])
    }

    @Test
    fun `TC-ASO-045-16 the database keeps the approval`() {
        val org = Org()
        val id = org.review()
        val by = org.gerencia.id
        val approved = "status = 'APROBADO', approved_by = '$by', approved_at = now(), approval_route = 'GERENCIA'"
        val touch = "version = version + 1, updated_by = '$by'"
        assertNotNull(
            org.refused("UPDATE association_loan SET $approved, contract_number = 'CT-$NUM_YEAR-000099', $touch WHERE id = '$id'"),
        )
        assertNotNull(org.refused("UPDATE association_loan SET $approved, $touch WHERE id = '$id'"))
        assertNotNull(
            org.refused(
                "UPDATE association_loan SET status = 'APROBADO', contract_number = 'CT-$NUM_YEAR-000099', $touch WHERE id = '$id'",
            ),
        )
        org.approve(id, org.gerencia).ok()
        assertNotNull(
            org.refused("UPDATE association_loan_instalment SET interest = interest + 1, payment = payment + 1 WHERE loan_id = '$id'"),
        )
        assertNotNull(org.refused("UPDATE association_loan SET amount = amount + 1, $touch WHERE id = '$id'"))
        assertNotNull(org.refused("UPDATE association_loan SET status = 'EN_APROBACION', $touch WHERE id = '$id'"))
        assertEquals("APROBADO", org.statusOf(id))
    }

    @Test
    fun `TC-ASO-045-17 whoever changed the quote is barred from the decision`() {
        val org = Org()
        val id = org.changed(org.creatorApprover)
        org.receive(id, org.analyst).ok()
        barred(org.approve(id, org.creatorApprover), "APPROVE", "EDITOR")
        barred(org.reject(id, org.creatorApprover), "REJECT", "EDITOR")
        assertEquals("OPEN", org.roundStatus(id))
        assertEquals("EN_APROBACION", org.statusOf(id))
        assertEquals("APROBADO", org.approve(id, org.gerencia).ok().read<String>("$.status"))
    }

    // UC-ASO-046

    @Test
    fun `TC-ASO-046-01 reject by route`() {
        val org = Org()
        val under = org.review(amount = 1_000_000)
        val over = org.review(amount = LIMIT + 1)
        val answer = org.reject(under, org.gerencia, "Capacidad insuficiente").ok().andExpect(header().string("ETag", "\"3\""))
        assertEquals("RECHAZADO", answer.read<String>("$.status"))
        assertEquals("REJECTED", org.roundStatus(under))
        assertEquals(
            "Capacidad insuficiente",
            org
                .query(
                    "SELECT s.reason FROM approval_step s JOIN association_loan l ON l.credit_round_id = s.round_id WHERE l.id = ?::uuid AND s.kind = 'REJECT'",
                    under,
                ).single()["reason"],
        )
        assertEquals(listOf("SUBMIT", "EDIT", "REJECT"), org.get(under).ok().read<List<String>>("$.round.steps[*].kind"))
        forbidden(org.reject(over, org.gerencia), "association_credit.approve_unlimited")
        assertEquals("OPEN", org.roundStatus(over))
        org.reject(over, org.junta).ok()
        assertEquals(listOf(true, true), org.logs("association_loan.reject").map { it["flag"] })
        assertEquals(0, org.query("SELECT 1 FROM association_loan_instalment").size)
    }

    @Test
    fun `TC-ASO-046-02 the analyst and the creator are barred, an administrator too`() {
        val org = Org()
        val first = org.review(creator = org.creatorApprover, analyst = org.analystApprover)
        val second = org.review(creator = org.admin, analyst = org.analystApprover)
        val third = org.review(creator = org.creatorApprover, analyst = org.admin)
        barred(org.reject(first, org.analystApprover), "REJECT", "SUBMITTER")
        barred(org.reject(first, org.creatorApprover), "REJECT", "EDITOR")
        barred(org.reject(second, org.admin), "REJECT", "EDITOR")
        barred(org.reject(third, org.admin), "REJECT", "SUBMITTER")
        listOf(first, second, third).forEach {
            assertEquals("EN_APROBACION", org.statusOf(it))
            assertEquals("OPEN", org.roundStatus(it))
        }
    }

    @Test
    fun `TC-ASO-046-03 the reason, the status and the version`() {
        val org = Org()
        val id = org.review()
        val path = "$base/$id/reject"
        val ifMatch = mapOf("If-Match" to "\"2\"")
        org.junta.client
            .post(
                path,
                "{}",
                ifMatch,
            ).code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("reason"))
        org.junta.client
            .post(path, """{"reason":"${"x".repeat(501)}"}""", ifMatch)
            .code(400, "VALIDATION_FAILED")
        org.reject(id, version = 9).code(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(2))
        org.junta.client
            .post(path, """{"reason":"Sin capacidad"}""")
            .code(428, "VERSION_REQUIRED")
        val quote = org.quote()
        val approved = org.review().also { org.approve(it).ok() }
        val rejected = org.review().also { org.reject(it).ok() }
        statusInvalid(org.reject(quote), "COTIZACION", "REJECT")
        statusInvalid(org.reject(approved), "APROBADO", "REJECT")
        statusInvalid(org.reject(rejected), "RECHAZADO", "REJECT")
        assertEquals("EN_APROBACION", org.statusOf(id))
    }

    @Test
    fun `TC-ASO-046-04 a rejected request ends, a new one is a new quote`() {
        val org = Org()
        val id = org.review()
        val folio = org.folio(id)
        org.reject(id).ok()
        statusInvalid(org.approve(id), "RECHAZADO", "APPROVE")
        statusInvalid(
            org.creator.client.patch("$base/$id", """{"purpose":"Otro destino"}""", "\"${org.version(id)}\""),
            "RECHAZADO",
            "UPDATE",
        )
        val fresh =
            org.creator.client
                .post(
                    base,
                    org.quoteBody(org.member(), 1_000_000, today.plusDays(20)),
                    mapOf(
                        "Idempotency-Key" to UUID.randomUUID().toString(),
                    ),
                ).created()
        assertNotEquals(folio, fresh.read<String>("$.folio"))
    }

    @Test
    fun `TC-ASO-046-05 permission, gate and tenant`() {
        val org = Org()
        val other = Org()
        val off = Org(enabled = false)
        val id = org.review()
        forbidden(org.reject(id, org.creator), "association_credit.approve")
        forbidden(org.reject(id, org.person(READ, "association_release.sign_presidency")), "association_credit.approve")
        off.gerencia.client
            .post("$base/${UUID.randomUUID()}/reject", """{"reason":"No procede"}""", mapOf("If-Match" to "\"1\""))
            .code(409, "ASO_NOT_ENABLED")
        other.reject(id, other.gerencia, version = 2).code(404, "RESOURCE_NOT_FOUND")
        assertEquals("EN_APROBACION", org.statusOf(id))
    }

    @Test
    fun `TC-ASO-046-06 the audit event and the log carry no reason text`() {
        val org = Org()
        val id = org.review()
        org.reject(id, reason = "text-of-reason").ok()
        val folio = org.folio(id)
        val event = auditEvents(org.tenant, "association_loan.reject").single()
        assertEquals(org.junta.id, event.actorId.toString())
        listOf(folio, "GERENCIA", "1000000").forEach { assertTrue(event.after!!.contains(it), "the audit event holds $it") }
        val log = org.logs("association_loan.reject").single()
        assertTrue((log["detail"] as String).contains(folio))
        assertFalse(event.after!!.contains("text-of-reason"))
        assertFalse((log["detail"] as String).contains("text-of-reason"))
    }

    // UC-ASO-055

    @Test
    fun `TC-ASO-055-01 the open credits with their route, oldest first`() {
        val org = Org()
        val first = org.quote(on = today.plusDays(30))
        val second = org.quote(on = today.plusDays(30))
        val third = org.quote(on = today.plusDays(30))
        val fourth = org.quote(on = today.plusDays(30))
        org.receive(second).ok()
        org.passDays(1)
        org.receive(third).ok()
        org.passDays(1)
        org.receive(first).ok()
        org.receive(fourth).ok()
        org.approve(fourth, org.junta).ok()
        val items = org.list().ok().read<List<Map<String, Any?>>>("$.items")
        assertEquals(listOf(second, third, first).map { org.folio(it) }, items.map { it["folio"] })
        assertEquals(false, org.list().ok().read<Boolean>("$.page.hasNext"))
        val row = items.first()
        assertEquals("CREDIT", row["kind"])
        assertEquals(second, row["loanId"])
        val member =
            org
                .query(
                    "SELECT m.member_number, m.name FROM association_loan l JOIN association_member m ON m.id = l.member_id WHERE l.id = ?::uuid",
                    second,
                ).single()
        assertEquals(member["member_number"], row["memberNumber"])
        assertEquals(member["name"], row["memberName"])
        assertEquals("FINANCIAMIENTO", row["product"])
        assertEquals(1_000_000, row["amount"])
        assertEquals("GERENCIA", row["route"])
        assertEquals(org.analyst.id, row["analystId"])
        assertNotNull(row["analystName"])
        assertEquals(today.minusDays(2).toString(), row["openedAt"])
        assertEquals(2, row["version"])
    }

    @Test
    fun `TC-ASO-055-02 mayDecide and barredAs`() {
        val org = Org()
        val under = org.review(amount = 1_000_000, creator = org.creatorApprover, analyst = org.analystApprover)
        val over = org.review(amount = LIMIT + 1, creator = org.creatorApprover, analyst = org.analystApprover)
        val underFolio = org.folio(under)
        val overFolio = org.folio(over)
        val c = org.rows(org.gerencia)
        assertEquals(listOf(null, true), listOf(c.getValue(underFolio)["barredAs"], c.getValue(underFolio)["mayDecide"]))
        assertEquals(listOf(null, false), listOf(c.getValue(overFolio)["barredAs"], c.getValue(overFolio)["mayDecide"]))
        assertEquals("JUNTA", c.getValue(overFolio)["route"])
        val b = org.rows(org.analystApprover)
        assertEquals(listOf("SUBMITTER", false), listOf(b.getValue(underFolio)["barredAs"], b.getValue(underFolio)["mayDecide"]))
        val a = org.rows(org.creatorApprover)
        assertEquals(listOf("EDITOR", false), listOf(a.getValue(underFolio)["barredAs"], a.getValue(underFolio)["mayDecide"]))
        val d = org.rows(org.junta)
        assertEquals(listOf(null, true), listOf(d.getValue(overFolio)["barredAs"], d.getValue(overFolio)["mayDecide"]))
    }

    @Test
    fun `TC-ASO-055-03 the route follows the limit`() {
        val org = Org()
        val id = org.review(amount = 5_000_000)
        val folio = org.folio(id)
        assertEquals(listOf("GERENCIA", true), org.rows(org.gerencia).getValue(folio).let { listOf(it["route"], it["mayDecide"]) })
        org.setLimit(4_000_000)
        assertEquals(listOf("JUNTA", false), org.rows(org.gerencia).getValue(folio).let { listOf(it["route"], it["mayDecide"]) })
    }

    @Test
    fun `TC-ASO-055-04 a decided credit leaves the list`() {
        val org = Org()
        val approved = org.review()
        val rejected = org.review()
        val open = org.review()
        assertEquals(3, org.rows().size)
        org.approve(approved).ok()
        org.reject(rejected).ok()
        assertEquals(setOf(org.folio(open)), org.rows().keys)
    }

    @Test
    fun `TC-ASO-055-05 sort, ties, filters and invalid values`() {
        val org = Org()
        val small = org.review(amount = 1_000_000)
        val large = org.review(amount = 3_000_000)
        val ids = listOf(small, large)
        // Received the same day: the default order breaks the tie by the loan's id.
        assertEquals(ids.sortedBy { it }.map { org.folio(it) }, org.list().ok().read<List<String>>("$.items[*].folio"))
        assertEquals(
            listOf(large, small).map {
                org.folio(it)
            },
            org.list(org.junta, "sort" to "-amount").ok().read<List<String>>("$.items[*].folio"),
        )
        assertEquals(
            listOf(small, large).map {
                org.folio(it)
            },
            org.list(org.junta, "sort" to "amount").ok().read<List<String>>("$.items[*].folio"),
        )
        org.list(org.junta, "sort" to "name").code(400, "SORT_FIELD_INVALID").andExpect(jsonPath("$.params.field").value("name"))
        org.list(org.junta, "kind" to "EXCEPTION").code(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("kind"))
        org.list(org.junta, "mayDecide" to "yes").code(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("mayDecide"))
        org.list(org.junta, "size" to "201").code(400, "PAGE_SIZE_INVALID")
        org.list(org.junta, "foo" to "1").code(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("foo"))
        org.list(org.junta, "kind" to "CREDIT").ok()
        org.list(org.junta, "size" to "1").ok().andExpect(jsonPath("$.page.hasNext").value(true))
        // `mayDecide=true` holds only what the caller may decide: the analyst of one of two credits.
        val own = org.review(amount = 2_000_000, analyst = org.analystApprover)
        val may = org.rows(org.analystApprover, "mayDecide" to "true")
        assertEquals(setOf(small, large).map { org.folio(it) }.toSet(), may.keys)
        assertFalse(org.folio(own) in may.keys)
        assertEquals(setOf(org.folio(own)), org.rows(org.analystApprover, "mayDecide" to "false").keys)
    }

    @Test
    fun `TC-ASO-055-06 permission, gate and tenant`() {
        val org = Org()
        val other = Org()
        val off = Org(enabled = false)
        val mine = org.review()
        val theirs = other.review()
        forbidden(org.list(org.creator), "association_credit.approve")
        forbidden(org.list(org.analyst), "association_credit.approve")
        off.list(off.gerencia).code(409, "ASO_NOT_ENABLED")
        assertEquals(setOf(org.folio(mine)), org.rows(org.gerencia).keys)
        assertEquals(setOf(other.folio(theirs)), other.rows(other.gerencia).keys)
    }

    private companion object {
        const val READ = "association_loan.read"
        const val CREATE = "association_loan.create"
        const val ANALYZE = "association_loan.analyze"
        const val APPROVE = "association_credit.approve"
        const val UNLIMITED = "association_credit.approve_unlimited"
        const val MEMBER_READ = "association_member.read"

        /** Q100,000.00, the Gerencia's limit of the tests. */
        const val LIMIT = 10_000_000L
        val EVERY = arrayOf(READ, CREATE, ANALYZE, APPROVE, UNLIMITED, MEMBER_READ)
    }
}
