package com.bbacore.auth

import com.bbacore.auth.api.CoSignPurpose
import com.bbacore.auth.api.CoSignTerms
import com.bbacore.auth.api.CoSignUse
import com.bbacore.auth.api.CoSignatureRefused
import com.bbacore.auth.api.CoSignatures
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestPerson
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.stereotype.Component
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * The purpose the tests of UC-AUTH-015 co-sign: declared in the tests only. The requester needs `profile.read`, the co-signer
 * `user.read` (both `auth`'s own codes, the only ones these tests know; the administrator holds both); the subject is one positive amount, bound as given.
 */
@Component
internal class TestCoSignPurpose : CoSignPurpose {
    override val code = CODE
    override val requesterPermission = "profile.read"
    override val subjectFields = setOf("amount")

    override fun terms(
        subject: JsonBody,
        session: CurrentSession,
    ): CoSignTerms {
        val amount = subject.integer("amount", 1, 1_000_000)
        subject.validate()
        return CoSignTerms("user.read", mapOf("amount" to amount))
    }

    companion object {
        const val CODE = "TEST_PURPOSE"
    }
}

/** UC-AUTH-015: a supervisor co-signs on another user's screen (BR-AUTH-010, BR-AUTH-011). */
@ExtendWith(OutputCaptureExtension::class)
class CoSignApiTest : UserApiTest() {
    @Autowired
    private lateinit var coSignatures: CoSignatures

    @Autowired
    private lateinit var tenantTransaction: TenantTransaction

    private val reason = "Precio acordado con el cliente"

    private fun cosign(
        browser: TestClient,
        email: String,
        password: String = TestUsers.PASSWORD,
        amount: Long = 100,
        headers: Map<String, String> = emptyMap(),
    ): ResultActions =
        browser.post(
            "/api/v1/auth/co-signatures",
            """{"purpose":"${TestCoSignPurpose.CODE}","subject":{"amount":$amount},"reason":"$reason","email":"$email","password":"$password"}""",
            headers,
        )

    /** A user of [c] whose profile grants only the purpose's requester code, signed in from a browser of its own. */
    private inner class Requester(
        c: Company,
    ) {
        val person: TestPerson = TestUsers.createPerson()
        val id: UUID =
            TestUsers.addUser(
                person,
                c.tenant,
                TestUsers.createProfile(c.tenant, "VEN_${suffix()}", "profile.read"),
                name = "Vendedor",
            )
        val browser: TestClient = client().also { it.signIn(person.email).andExpect(status().isOk) }
    }

    /** A user of [c] with the administrator's profile (the purpose's co-signer code), not signed in anywhere. */
    private fun supervisor(
        c: Company,
        active: Boolean = true,
        accepted: Boolean = true,
        profile: UUID = c.adminProfile,
    ): Pair<TestPerson, UUID> =
        TestUsers.createPerson().let { it to TestUsers.addUser(it, c.tenant, profile, active, "Supervisora", accepted) }

    private fun failures(tenant: UUID): List<String> =
        auditEvents(tenant, "auth.cosign_failed").map { Regex("\"reason\": \"([A-Z_]+)\"").find(it.after!!)!!.groupValues[1] }

    private fun proofs(tenant: UUID): List<Map<String, Any?>> =
        TestTenants.query(
            tenant,
            "SELECT id, requester_id, cosigner_id, bound::text AS bound, used_at FROM co_signature ORDER BY created_at, id",
        )

    @Test
    fun `TC-AUTH-015-01 co-sign`() {
        val c = Company()
        val seller = Requester(c)
        val (boss, bossId) = supervisor(c)
        val before = clock.instant()

        val answer =
            cosign(seller.browser, boss.email, headers = mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.purpose").value(TestCoSignPurpose.CODE))
                .andExpect(jsonPath("$.cosigner.id").value(bossId.toString()))
                .andExpect(jsonPath("$.cosigner.name").value("Supervisora"))
                .andExpect(jsonPath("$.bound.amount").value(100))
                .andExpect(header().doesNotExist("Set-Cookie"))
        val id = UUID.fromString(answer.read<String>("$.id"))
        val expires = Instant.parse(answer.read<String>("$.expiresAt"))
        assertTrue(Duration.between(before, expires).minus(AuthPolicy.COSIGN_LIFETIME).abs() < Duration.ofSeconds(5))

        val proof = proofs(c.tenant).single()
        assertEquals(id, proof["id"])
        assertEquals(seller.id, proof["requester_id"])
        assertEquals(bossId, proof["cosigner_id"])
        assertNull(proof["used_at"])
        val event = auditEvents(c.tenant, "auth.cosign").single()
        assertEquals(seller.id, event.actorId)
        assertEquals("co_signature", event.entityType)
        assertEquals(id, event.entityId)
        // Nothing stored by the idempotency layer, nor any session made or ended.
        assertTrue(TestTenants.query(c.tenant, "SELECT 1 FROM idempotency_key").isEmpty())
        assertTrue(sessions(c.tenant).none { it["user_id"] == bossId })
        assertTrue(sessions(c.tenant).none { it["revoked_reason"] != null })
        seller.browser.get("/api/v1/me").andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-015-02 one identical refusal, and the password stored nowhere`(output: CapturedOutput) {
        val c = Company()
        val other = Company()
        val (boss, _) = supervisor(c)
        val (inactive, _) = supervisor(c, active = false)
        val (pending, _) = supervisor(c, accepted = false)
        val (viewer, _) = supervisor(c, profile = c.viewerProfile)
        val (elsewhere, _) = supervisor(other)
        val typed = "una-clave-que-nadie-debe-guardar"
        val bodies =
            listOf(
                cosign(Requester(c).browser, boss.email, typed),
                cosign(Requester(c).browser, newEmail(), typed),
                cosign(Requester(c).browser, elsewhere.email),
                cosign(Requester(c).browser, inactive.email),
                cosign(Requester(c).browser, pending.email),
                cosign(Requester(c).browser, viewer.email),
            ).map { it.expectError(422, "AUTH_COSIGN_REFUSED").andExpect(jsonPath("$.params").isEmpty).body() }
        assertEquals(1, bodies.map { it.replace(Regex("\"traceId\":\"[^\"]*\""), "") }.toSet().size)

        assertEquals(listOf("WRONG_PASSWORD", "NOT_A_USER", "NOT_A_USER", "INACTIVE", "INACTIVE", "NOT_PERMITTED"), failures(c.tenant))
        assertTrue(auditEvents(other.tenant, "auth.cosign_failed").isEmpty())
        val stored =
            TestTenants
                .query(c.tenant, "SELECT coalesce(string_agg(after::text, ' '), '') AS text FROM audit_event")
                .single()["text"]
                .toString()
        assertFalse(typed in stored || TestUsers.PASSWORD in stored || boss.email in stored)
        assertTrue(proofs(c.tenant).isEmpty())
        // Nor in the logs, a malformed request's included.
        Requester(c)
            .browser
            .post(
                "/api/v1/auth/co-signatures",
                """{"purpose":"${TestCoSignPurpose.CODE}","email":"${boss.email}","password":"$typed","x":1}""",
            ).expectError(400, "VALIDATION_FAILED")
        assertFalse(typed in output.all)
        assertFalse(TestUsers.PASSWORD in output.all)
    }

    @Test
    fun `TC-AUTH-015-03 the pair's limit`() {
        val c = Company()
        val seller = Requester(c)
        val (boss, _) = supervisor(c)
        val (other, _) = supervisor(c)
        repeat(3) { cosign(seller.browser, boss.email, wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED") }
        cosign(seller.browser, boss.email)
            .expectError(429, "AUTH_COSIGN_LOCKED")
            .andExpect(jsonPath("$.params.scope").value("PAIR"))
            .andExpect(header().exists("Retry-After"))
        // Counted on the person: another spelling of the same email is stopped too.
        cosign(seller.browser, " ${boss.email.uppercase()} ").expectError(429, "AUTH_COSIGN_LOCKED")
        // Only this seller with this supervisor: the seller co-signs with another supervisor, another seller with this one
        // (BR-AUTH-010 as revised 2026-12-07), and the supervisor still signs in.
        cosign(seller.browser, other.email).andExpect(status().isCreated)
        cosign(Requester(c).browser, boss.email).andExpect(status().isCreated)
        client().signIn(boss.email).andExpect(status().isOk)
        assertEquals(listOf("WRONG_PASSWORD", "WRONG_PASSWORD", "WRONG_PASSWORD", "LOCKED", "LOCKED"), failures(c.tenant))
        assertTrue(auditEvents(c.tenant, "auth.cosign_failed").filter { "LOCKED" in it.after!! }.all { "\"PAIR\"" in it.after!! })

        // An email nobody has stops the same way, so the limit tells nothing (BR-AUTH-004).
        val nobody = newEmail()
        val another = Requester(c)
        repeat(3) { cosign(another.browser, nobody).expectError(422, "AUTH_COSIGN_REFUSED") }
        cosign(another.browser, nobody).expectError(429, "AUTH_COSIGN_LOCKED").andExpect(jsonPath("$.params.scope").value("PAIR"))

        clock.advance(Duration.ofMinutes(15).plusSeconds(1))
        seller.browser.signIn(seller.person.email).andExpect(status().isOk) // the access token has expired meanwhile
        cosign(seller.browser, boss.email).andExpect(status().isCreated)
    }

    @Test
    fun `TC-AUTH-015-04 the requester's limit`() {
        val c = Company()
        val seller = Requester(c)
        val bosses = (1..6).map { supervisor(c).first }
        bosses.take(5).forEach { cosign(seller.browser, it.email, wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED") }
        cosign(seller.browser, bosses[5].email)
            .expectError(429, "AUTH_COSIGN_LOCKED")
            .andExpect(jsonPath("$.params.scope").value("REQUESTER"))
        // Another seller co-signs with the same supervisor; everyone still signs in.
        cosign(Requester(c).browser, bosses[5].email).andExpect(status().isCreated)
        client().signIn(seller.person.email).andExpect(status().isOk)
        client().signIn(bosses[0].email).andExpect(status().isOk)

        clock.advance(Duration.ofMinutes(15).plusSeconds(1))
        seller.browser.signIn(seller.person.email).andExpect(status().isOk) // the access token has expired meanwhile
        cosign(seller.browser, bosses[5].email).andExpect(status().isCreated)
    }

    @Test
    fun `TC-AUTH-015-05 sign-in is never affected`() {
        val c = Company()
        val seller = Requester(c)
        val (boss, _) = supervisor(c)
        repeat(5) { cosign(seller.browser, newEmail(), wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED") }
        cosign(seller.browser, boss.email).expectError(429, "AUTH_COSIGN_LOCKED")
        // Six refusals from this browser's address: had they counted on BR-AUTH-003's lock, sign-in would be refused here.
        seller.browser.signIn(boss.email).andExpect(status().isOk)
        seller.browser.signIn(seller.person.email).andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-015-06 self`() {
        val c = Company()
        // The administrator holds both codes, and is bound like anyone else.
        c.admin
            .post(
                "/api/v1/auth/co-signatures",
                """{"purpose":"${TestCoSignPurpose.CODE}","subject":{"amount":5},"reason":"$reason","email":" ${c.adminPerson.email.uppercase()} ","password":"${TestUsers.PASSWORD}"}""",
            ).expectError(422, "AUTH_COSIGN_SELF")
        assertTrue(auditEvents(c.tenant, "auth.cosign_failed").isEmpty())
        // Nothing counted: three wrong passwords on that email would stop it; two do not.
        val seller = Requester(c)
        repeat(2) { cosign(seller.browser, c.adminPerson.email, wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED") }
        cosign(seller.browser, c.adminPerson.email).andExpect(status().isCreated)
    }

    @Test
    fun `TC-AUTH-015-07 the requester may not ask, and the body`() {
        val c = Company()
        val (boss, _) = supervisor(c)
        // A user whose profile lacks the purpose's requester code.
        val outsider = TestUsers.createPerson()
        TestUsers.addUser(outsider, c.tenant, TestUsers.createProfile(c.tenant, "SIN_${suffix()}", "user.read"))
        val browser = client().also { it.signIn(outsider.email).andExpect(status().isOk) }
        cosign(browser, boss.email).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("profile.read"))

        val seller = Requester(c)
        seller.browser
            .post(
                "/api/v1/auth/co-signatures",
                """{"purpose":"OTRO_PROPOSITO","subject":{},"reason":"x","email":"${boss.email}","password":"p"}""",
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'reason')].code").value("TOO_SHORT"))
        seller.browser
            .post(
                "/api/v1/auth/co-signatures",
                """{"purpose":"OTRO_PROPOSITO","subject":{},"reason":"$reason","email":"${boss.email}","password":"p"}""",
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("purpose"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        seller.browser
            .post(
                "/api/v1/auth/co-signatures",
                """{"purpose":"${TestCoSignPurpose.CODE}","subject":{"amount":0,"x":1},"reason":"$reason","email":"${boss.email}","password":"p"}""",
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("subject.x"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        // The purpose's own field errors come once the body is clean, still under `subject.`.
        seller.browser
            .post(
                "/api/v1/auth/co-signatures",
                """{"purpose":"${TestCoSignPurpose.CODE}","subject":{"amount":0},"reason":"$reason","email":"${boss.email}","password":"p"}""",
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("subject.amount"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
        seller.browser
            .post(
                "/api/v1/auth/co-signatures",
                """{"purpose":"${TestCoSignPurpose.CODE}"}""",
            ).expectError(400, "VALIDATION_FAILED")

        assertTrue(auditEvents(c.tenant, "auth.cosign_failed").isEmpty())
        // Nothing counted: three wrong passwords would stop the email; two do not.
        repeat(2) { cosign(seller.browser, boss.email, wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED") }
        cosign(seller.browser, boss.email).andExpect(status().isCreated)
    }

    @Test
    fun `TC-AUTH-015-08 another company`() {
        val c = Company()
        val other = Company()
        cosign(Requester(c).browser, other.adminPerson.email).expectError(422, "AUTH_COSIGN_REFUSED")
        assertEquals(listOf("NOT_A_USER"), failures(c.tenant))
        assertNull(auditEvents(c.tenant, "auth.cosign_failed").single().entityId)
    }

    @Test
    fun `TC-AUTH-015-09 the proof works once`() {
        val c = Company()
        val seller = Requester(c)
        val (boss, bossId) = supervisor(c)
        val proof = { UUID.fromString(cosign(seller.browser, boss.email).andExpect(status().isCreated).read<String>("$.id")) }
        val bound = mapOf<String, Any?>("amount" to 100L)
        val use = CoSignUse("SALE", UUID.randomUUID(), 1)
        val consume = { id: UUID, purpose: String, values: Map<String, Any?>, requester: UUID ->
            tenantTransaction.execute(c.tenant) { coSignatures.consume(id, purpose, values, requester, use) }
        }
        val refused = { block: () -> Unit -> assertThrows<CoSignatureRefused> { block() }.reason }

        val first = proof()
        // Another user, other values, another purpose: refused, and the proof stays unused.
        assertEquals(CoSignatureRefused.Reason.NOT_FOUND, refused { consume(first, TestCoSignPurpose.CODE, bound, bossId) })
        assertEquals(CoSignatureRefused.Reason.NOT_FOUND, refused { consume(UUID.randomUUID(), TestCoSignPurpose.CODE, bound, seller.id) })
        // Another company's transaction does not see it.
        val other = Company()
        assertEquals(
            CoSignatureRefused.Reason.NOT_FOUND,
            refused {
                tenantTransaction.execute(
                    other.tenant,
                ) { coSignatures.consume(first, TestCoSignPurpose.CODE, bound, seller.id, use) }
            },
        )
        assertEquals(
            CoSignatureRefused.Reason.MISMATCH,
            refused { consume(first, TestCoSignPurpose.CODE, mapOf("amount" to 101L), seller.id) },
        )
        assertEquals(CoSignatureRefused.Reason.MISMATCH, refused { consume(first, "OTRO_PROPOSITO", bound, seller.id) })
        // Slice 12d stage 3: a refusal for other values carries the values the proof was given, so the owner can tell which moved.
        val mismatch =
            assertThrows<CoSignatureRefused> { consume(first, TestCoSignPurpose.CODE, mapOf("amount" to 101L), seller.id) }
        assertEquals(100L, (mismatch.stored!!["amount"] as Number).toLong())
        assertNull(assertThrows<CoSignatureRefused> { consume(first, TestCoSignPurpose.CODE, bound, bossId) }.stored)
        // Rolled back with the caller's transaction: still unused.
        assertThrows<IllegalStateException> {
            tenantTransaction.execute(c.tenant) {
                coSignatures.consume(first, TestCoSignPurpose.CODE, bound, seller.id, use)
                error("the operation failed")
            }
        }
        val signed = consume(first, TestCoSignPurpose.CODE, bound, seller.id)
        assertEquals(bossId, signed.cosignerId)
        assertEquals(reason, signed.reason)
        assertEquals(CoSignatureRefused.Reason.USED, refused { consume(first, TestCoSignPurpose.CODE, bound, seller.id) })
        val row = proofs(c.tenant).single { it["id"] == first }
        assertNotNull(row["used_at"])

        val second = proof()
        clock.advance(AuthPolicy.COSIGN_LIFETIME)
        assertEquals(CoSignatureRefused.Reason.EXPIRED, refused { consume(second, TestCoSignPurpose.CODE, bound, seller.id) })

        // Slice 12d stage 3: who co-signed a set of proofs, used or not, of this company only.
        val found = tenantTransaction.execute(c.tenant) { coSignatures.find(listOf(first, second, UUID.randomUUID())) }
        assertEquals(setOf(first, second), found.keys)
        assertEquals(bossId, found.getValue(first).cosignerId)
        assertEquals(reason, found.getValue(second).reason)
        assertTrue(tenantTransaction.execute(other.tenant) { coSignatures.find(listOf(first)) }.isEmpty())

        // The database: a used proof never changes again, nothing else ever changes, nothing is deleted.
        val sql =
            listOf(
                "UPDATE co_signature SET used_line = 2 WHERE id = '$first'",
                "UPDATE co_signature SET reason = 'Otro motivo' WHERE id = '$second'",
                "DELETE FROM co_signature WHERE id = '$second'",
            )
        sql.forEach { statement ->
            assertThrows<Exception> { TestTenants.asOwner(c.tenant) { it.createStatement().use { st -> st.execute(statement) } } }
        }
    }

    @Test
    fun `TC-AUTH-015-10 no session, no XSRF header`() {
        val c = Company()
        val (boss, _) = supervisor(c)
        cosign(client(), boss.email).expectError(401, "AUTH_UNAUTHENTICATED")
        val seller = Requester(c)
        seller.browser.sendXsrfHeader = false
        cosign(seller.browser, boss.email).expectError(403, "CSRF_TOKEN_INVALID")
        assertTrue(auditEvents(c.tenant, "auth.cosign_failed").isEmpty())
    }

    @Test
    fun `TC-AUTH-015-11 the alert, once`() {
        val c = Company()
        val (boss, bossId) = supervisor(c)
        val sellers = (1..4).map { Requester(c) }
        // Nine failures from three sellers (three each, each pair stopped after its third), then the tenth from a fourth.
        sellers.take(3).forEach { s -> repeat(3) { cosign(s.browser, boss.email, wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED") } }
        assertTrue(auditEvents(c.tenant, "auth.cosign_alert").isEmpty())
        cosign(sellers[3].browser, boss.email, wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED")
        val alert = auditEvents(c.tenant, "auth.cosign_alert").single()
        assertEquals(sellers[3].id, alert.actorId)
        assertEquals(bossId, alert.entityId)
        assertEquals("WARNING", alert.severity)
        assertFalse(boss.email in alert.after!!)

        // It locks nothing, and fires once in its window: a success, then more failures from other sellers, write no second one.
        cosign(sellers[3].browser, boss.email).andExpect(status().isCreated)
        cosign(sellers[3].browser, boss.email, wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED")
        repeat(2) { cosign(Requester(c).browser, boss.email, wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED") }
        cosign(Requester(c).browser, boss.email).andExpect(status().isCreated)
        assertEquals(1, auditEvents(c.tenant, "auth.cosign_alert").size)
        client().signIn(boss.email).andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-015-12 one budget in every company`() {
        val a = Company()
        val b = Company()
        val person = TestUsers.createPerson()
        TestUsers.addUser(person, a.tenant, TestUsers.createProfile(a.tenant, "VEN_${suffix()}", "profile.read"))
        TestUsers.addUser(person, b.tenant, TestUsers.createProfile(b.tenant, "VEN_${suffix()}", "profile.read"))
        val inA = client().also { it.signIn(person.email, tenantId = a.tenant).andExpect(status().isOk) }
        val inB = client().also { it.signIn(person.email, tenantId = b.tenant).andExpect(status().isOk) }
        val (boss, _) = supervisor(a)
        TestUsers.addUser(boss, b.tenant, b.adminProfile)

        // The pair: two failures in one company and one in the other stop it in both.
        repeat(2) { cosign(inA, boss.email, wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED") }
        cosign(inB, boss.email, wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED")
        cosign(inA, boss.email).expectError(429, "AUTH_COSIGN_LOCKED").andExpect(jsonPath("$.params.scope").value("PAIR"))
        cosign(inB, boss.email).expectError(429, "AUTH_COSIGN_LOCKED").andExpect(jsonPath("$.params.scope").value("PAIR"))
        // The requester's cap: two failures more, one in each, make five across both companies.
        cosign(inB, newEmail(), wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED")
        cosign(inA, newEmail(), wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED")
        val (other, _) = supervisor(a)
        cosign(inA, other.email).expectError(429, "AUTH_COSIGN_LOCKED").andExpect(jsonPath("$.params.scope").value("REQUESTER"))
        cosign(inB, other.email).expectError(429, "AUTH_COSIGN_LOCKED").andExpect(jsonPath("$.params.scope").value("REQUESTER"))
        // Each failure audited in the company where it happened.
        assertEquals(listOf("WRONG_PASSWORD", "WRONG_PASSWORD", "LOCKED", "NOT_A_USER", "LOCKED"), failures(a.tenant))
        assertEquals(listOf("WRONG_PASSWORD", "LOCKED", "NOT_A_USER", "LOCKED"), failures(b.tenant))
        // Sign-in is untouched in both companies.
        client().signIn(person.email, tenantId = b.tenant).andExpect(status().isOk)
        client().signIn(boss.email, tenantId = a.tenant).andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-015-13 the alert counts per company`() {
        val a = Company()
        val b = Company()
        val (boss, _) = supervisor(a)
        TestUsers.addUser(boss, b.tenant, b.adminProfile)
        // Nine failures naming the supervisor at each company's tills: eighteen in all, below 10 in each (user decision 2026-12-07).
        listOf(a, b).forEach { c ->
            repeat(3) {
                val seller = Requester(c)
                repeat(3) { cosign(seller.browser, boss.email, wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED") }
            }
        }
        assertTrue(auditEvents(a.tenant, "auth.cosign_alert").isEmpty())
        assertTrue(auditEvents(b.tenant, "auth.cosign_alert").isEmpty())
        // The tenth at one company alerts that company only.
        cosign(Requester(a).browser, boss.email, wrongPassword).expectError(422, "AUTH_COSIGN_REFUSED")
        assertEquals(1, auditEvents(a.tenant, "auth.cosign_alert").size)
        assertTrue(auditEvents(b.tenant, "auth.cosign_alert").isEmpty())
    }
}
