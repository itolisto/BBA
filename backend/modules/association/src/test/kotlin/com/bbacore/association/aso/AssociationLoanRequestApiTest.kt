package com.bbacore.association.aso

import com.bbacore.platform.api.xlsx.XlsxCellValue
import com.bbacore.platform.api.xlsx.XlsxReader
import com.bbacore.platform.api.xlsx.XlsxWriter
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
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
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * UC-ASO-040, 041, 042, 043, 047, 048, 057 and 058 (T-ASOC S4 stage 1c-A, ADR-0030): the quote side of a loan request and its reads.
 * The states the credit's workflow reaches (`EN_APROBACION`, `APROBADO`, `RECHAZADO`; UC-ASO-044..046 are stage 1c-B's) are written as the
 * owner does, with the rows the database's guard demands. Every member and person is invented ("Asociado demo N").
 */
class AssociationLoanRequestApiTest : AbstractApiTest() {
    private val base = "/api/v1/association/loans"
    private val today get() = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala")))

    /** An association with the agreements the tests use (first and third band at the dates below, the vehicle band), its people and loans. */
    private inner class Org(
        enabled: Boolean = true,
        rated: Boolean = true,
        val tenant: UUID = TestTenants.create(),
    ) {
        val operator = signedIn(tenant, READ, CREATE, MEMBER_READ)
        val reader = signedIn(tenant, READ)
        val writer = signedIn(tenant, CREATE)
        val analyst = UUID.randomUUID().toString()
        val approver = UUID.randomUUID().toString()
        private var members = 0
        private var seconds = 0

        val operatorId: String by lazy { operator.get("/api/v1/me").read("$.user.id") }

        init {
            if (enabled) {
                exec("INSERT INTO association_settings (tenant_id) VALUES ('$tenant')")
                if (rated) {
                    agree("HASTA_100K", 1450, "2026-01-01")
                    agree("MAYOR_101K", 1600, "2026-03-01")
                    agree("VEHICULO", 900, "2026-01-01")
                }
            }
        }

        fun exec(vararg sql: String) = TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.execute(it) } } }

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun agree(
            band: String,
            bps: Int?,
            on: String,
        ) = exec(
            "INSERT INTO association_rate_agreement (tenant_id, band, rate_bps, effective_on, act_reference, reason) " +
                "VALUES ('$tenant', '$band', ${bps ?: "NULL"}, '$on', 'Acta $on', 'Prueba')",
        )

        /** A member written as the owner: `ACTIVO` from 2020 unless [status] says otherwise. */
        fun member(
            status: String = "ACTIVO",
            extra: String = "",
        ): String {
            val id = UUID.randomUUID().toString()
            members++
            val dates =
                when (status) {
                    "ACTIVO" -> "'2019-01-10', '2020-02-15', NULL"
                    "INACTIVO" -> "'2019-01-10', '2020-02-15', '2024-01-01'"
                    else -> "'2019-01-10', NULL, NULL"
                }
            exec(
                "INSERT INTO association_member (id, tenant_id, member_number, employer_code, name, status, hired_on, affiliated_on, " +
                    "left_on, created_by) VALUES ('$id', '$tenant', 'ASO-$NUM_YEAR-${members.toString().padStart(
                        6,
                        '0',
                    )}', 'E-$members', " +
                    "'Asociado demo $members', '$status', $dates, '$analyst')",
            )
            if (extra.isNotEmpty()) exec("UPDATE association_member SET $extra WHERE id = '$id'")
            return id
        }

        fun term(
            months: Int = 24,
            method: String = "VENCIDA",
            more: String = "",
        ) = ""","termMonths":$months,"method":"$method"$more"""

        fun body(
            member: String,
            product: String = "FINANCIAMIENTO",
            amount: Long = 1_000_000,
            on: String = "2026-06-01",
            policy: String = "TARIFARIO",
            extra: String = term(),
            purpose: String = "Compra de enseres",
        ) =
            """{"memberId":"$member","purpose":"$purpose","product":"$product","amount":$amount,"disbursedOn":"$on","policy":"$policy"$extra}"""

        fun quote(
            body: String,
            by: TestClient = operator,
            key: String = UUID.randomUUID().toString(),
        ): ResultActions = by.post(base, body, mapOf("Idempotency-Key" to key))

        /** A quote that must succeed; answers its id. */
        fun loan(
            member: String = member(),
            body: String = body(member),
        ): String = quote(body).created().read("$.id")

        fun get(
            id: String,
            by: TestClient = operator,
        ): ResultActions = by.get("$base/$id")

        fun version(id: String): Long = query("SELECT version FROM association_loan WHERE id = ?::uuid", id).single()["version"] as Long

        fun statusOf(id: String): String = query("SELECT status FROM association_loan WHERE id = ?::uuid", id).single()["status"] as String

        fun patch(
            id: String,
            body: String,
            version: Long = version(id),
            by: TestClient = operator,
        ): ResultActions = by.patch("$base/$id", body, "\"$version\"")

        fun discard(
            id: String,
            version: Long = version(id),
            by: TestClient = operator,
        ): ResultActions = by.post("$base/$id/discard", null, mapOf("If-Match" to "\"$version\""))

        fun issue(
            id: String,
            version: Long = version(id),
            issue: String = "Ciudad de Guatemala",
            payment: String = "Guatemala",
            by: TestClient = operator,
        ): ResultActions =
            by.post(
                "$base/$id/promissory-note",
                """{"issuePlace":"$issue","paymentPlace":"$payment"}""",
                mapOf("If-Match" to "\"$version\""),
            )

        private fun at() = "clock_timestamp() + interval '${++seconds} seconds'"

        /** The quote taken to the credit's round, as the reception (UC-ASO-044) leaves it; answers the round's id. */
        fun toReview(id: String): String {
            val round = UUID.randomUUID().toString()
            exec(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$round', '$tenant', 'ASOC_CREDIT', '$id', 1, clock_timestamp())",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('$tenant', '$round', 'SUBMIT', '$analyst', ${at()})",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('$tenant', '$round', 'EDIT', '$operatorId', ${at()})",
                "UPDATE association_loan SET status = 'EN_APROBACION', request_reference = 'SOL-${UUID.randomUUID()}', " +
                    "analysis_result = 'FAVORABLE', analysis_text = 'Cumple', analyst_id = '$analyst', member_fingerprint = '${"a".repeat(
                        64,
                    )}', " +
                    "credit_round_id = '$round', version = version + 1, updated_by = '$analyst', updated_at = now() WHERE id = '$id'",
            )
            return round
        }

        /** The loan approved with its computed plan stored (what UC-ASO-045 will do); the contract number is [contract]. */
        fun toApproved(
            id: String,
            contract: String = "CT-$NUM_YEAR-000001",
        ): String {
            val round = toReview(id)
            val plan = get(id).read<List<Map<String, Any>>>("$.plan.instalments")
            exec(
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$tenant', '$round', 'APPROVE', '$approver', ${at()})",
            )
            exec(
                *plan
                    .map {
                        "INSERT INTO association_loan_instalment (tenant_id, loan_id, number, due_on, opening, interest, " +
                            "capital, payment, closing, created_by) VALUES ('$tenant', '$id', ${it["number"]}, '${it["dueOn"]}', " +
                            "${it["opening"]}, ${it["interest"]}, " +
                            "${it["capital"]}, ${it["payment"]}, ${it["closing"]}, '$operatorId')"
                    }.toTypedArray(),
            )
            exec(
                "UPDATE association_loan SET status = 'APROBADO', approved_by = '$approver', approved_at = now(), " +
                    "approval_route = 'GERENCIA', " +
                    "contract_number = '$contract', version = version + 1, updated_by = '$approver', updated_at = now() WHERE id = '$id'",
            )
            return round
        }

        /** An unfavourable analysis: the quote is `RECHAZADO`, with no round. */
        fun toRejected(id: String) =
            exec(
                "UPDATE association_loan SET status = 'RECHAZADO', request_reference = 'SOL-${UUID.randomUUID()}', " +
                    "analysis_result = 'DESFAVORABLE', analysis_text = 'No cumple', analyst_id = '$analyst', version = version + 1, " +
                    "updated_by = '$analyst', updated_at = now() WHERE id = '$id'",
            )

        /** A quote of a loan in each status of the stage, answers (status to id). */
        fun everyStatus(): Map<String, String> {
            val result = linkedMapOf<String, String>()
            result["COTIZACION"] = loan()
            result["EN_APROBACION"] = loan().also { toReview(it) }
            result["APROBADO"] = loan().also { toApproved(it, "CT-$NUM_YEAR-000001") }
            result["RECHAZADO"] = loan().also { toRejected(it) }
            result["DESCARTADO"] = loan().also { discard(it).ok() }
            return result
        }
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

    // UC-ASO-040

    @Test
    fun `TC-ASO-040-01 a quote of each product`() {
        val org = Org()
        val member = org.member()
        val folios = mutableListOf<String>()
        val bodies =
            listOf(
                org.body(member, "FINANCIAMIENTO", 1_000_000, "2026-06-01", extra = org.term(24)),
                org.body(member, "EXTRAFINANCIAMIENTO", 500_000, "2026-06-01", extra = org.term(6, "CAPITAL_UNIFORME")),
                org.body(member, "BONO14", 400_000, "2026-06-10", extra = ""),
                org.body(member, "AGUINALDO", 400_000, "2026-08-10", extra = ""),
            )
        bodies.forEach { body ->
            val answer =
                org
                    .quote(body)
                    .created()
                    .andExpect(header().string("ETag", "\"1\""))
            val id = answer.read<String>("$.id")
            assertEquals("/api/v1/association/loans/$id", answer.andReturn().response.getHeader("Location"))
            assertEquals("COTIZACION", answer.read<String>("$.status"))
            assertEquals(1, answer.read<Int>("$.version"))
            assertTrue(Regex("SC-\\d{4}-\\d{6}").matches(answer.read<String>("$.folio")))
            folios += answer.read<String>("$.folio")
            assertEquals("Compra de enseres", answer.read<String>("$.purpose"))
            assertNull(answer.read<Any?>("$.plan"))
            assertEquals(0, org.query("SELECT 1 FROM association_loan_instalment WHERE loan_id = ?::uuid", id).size)
            val computed = org.get(id).ok()
            assertEquals("COMPUTED", computed.read<String>("$.plan.source"))
        }
        assertEquals(listOf("SC-$NUM_YEAR-000001", "SC-$NUM_YEAR-000002", "SC-$NUM_YEAR-000003", "SC-$NUM_YEAR-000004"), folios)
        val rows =
            org.query(
                "SELECT product, rate_bps, band, term_months, maturity_date::text AS maturity, day_base FROM association_loan ORDER BY folio",
            )
        assertEquals(1450, rows[0]["rate_bps"])
        assertEquals("HASTA_100K", rows[0]["band"])
        assertEquals(24, rows[0]["term_months"])
        assertNull(rows[0]["maturity"])
        assertEquals(6, rows[1]["term_months"])
        assertNull(rows[2]["term_months"])
        assertEquals("2026-07-14", rows[2]["maturity"])
        assertEquals(365, rows[2]["day_base"])
        assertEquals("2026-12-15", rows[3]["maturity"])
        // A single payment's plan is one instalment on the maturity.
        val single = org.get(org.query("SELECT id::text AS id FROM association_loan WHERE product = 'BONO14'").single()["id"] as String)
        assertEquals(listOf("2026-07-14"), single.read<List<String>>("$.plan.instalments[*].dueOn"))
    }

    @Test
    fun `TC-ASO-040-02 the folio is SC-YYYY-NNNNNN, one more than the year's counter, and is per company`() {
        val org = Org()
        val other = Org()
        val member = org.member()
        org.exec(
            "INSERT INTO association_loan (tenant_id, folio, member_id, product, amount, rate_bps, band, policy, method, term_months, " +
                "disbursement_date, purpose, created_by, updated_by) VALUES ('${org.tenant}', 'SC-$NUM_YEAR-000007', '$member', " +
                "'EXTRAFINANCIAMIENTO', " +
                "300000, 1200, 'HASTA_100K', 'TARIFARIO', 'VENCIDA', 3, '2026-12-20', 'Compra', '${org.analyst}', '${org.analyst}')",
        )
        // The counter of the year (BR-NUM-002), not the highest folio, gives the next one.
        org.exec(
            "DO ${'$'}${'$'} BEGIN FOR i IN 1..7 LOOP INSERT INTO number_sequence (tenant_id, type, year, last_value) " +
                "VALUES ('${org.tenant}', 'SC', $NUM_YEAR, 1) ON CONFLICT (tenant_id, type, year) " +
                "DO UPDATE SET last_value = number_sequence.last_value + 1; END LOOP; END ${'$'}${'$'}",
        )
        assertEquals("SC-$NUM_YEAR-000008", org.quote(org.body(member)).created().read<String>("$.folio"))
        assertEquals("SC-$NUM_YEAR-000001", other.quote(other.body(other.member())).created().read<String>("$.folio"))
        // Two quotes at once take distinct, consecutive folios.
        val second = signedIn(org.tenant, CREATE)
        val folios =
            listOf(org.operator, second)
                .map { client -> CompletableFuture.supplyAsync { org.quote(org.body(member), by = client).andReturn().response } }
                .map { it.get() }
                .map {
                    assertEquals(201, it.status)
                    JsonPath.read<String>(it.contentAsString, "$.folio")
                }
        assertEquals(listOf("SC-$NUM_YEAR-000009", "SC-$NUM_YEAR-000010"), folios.sorted())
        // A discarded loan's folio is not reused.
        val last = org.loan(member)
        org.discard(last).ok()
        assertEquals("SC-$NUM_YEAR-000012", org.quote(org.body(member)).created().read<String>("$.folio"))
    }

    @Test
    fun `TC-ASO-040-03 the quote equals the simulation, row by row`() {
        val org = Org()
        val member = org.member()
        val cases =
            listOf(
                org.term(24, "ANTICIPADA"),
                org.term(24, "VENCIDA"),
                org.term(18, "CAPITAL_UNIFORME"),
                org.term(24, "PLAN_VARIABLE", ""","fee":40000"""),
                org.term(24, "VENCIDA", ""","customInstalments":[{"number":2,"payment":55000},{"number":5,"payment":52000}]"""),
            )
        cases.forEach { extra ->
            val simulated =
                org.operator
                    .post(
                        "/api/v1/association/loan-simulations",
                        org.body(member, extra = extra).replace(Regex("\"memberId\":\"[^\"]+\",\"purpose\":\"[^\"]+\","), ""),
                    ).ok()
            val id = org.loan(member, org.body(member, extra = extra))
            val plan = org.get(id).ok()
            assertEquals(simulated.read<Any>("$.instalments"), plan.read<Any>("$.plan.instalments"))
            assertEquals(simulated.read<Any>("$.totals"), plan.read<Any>("$.plan.totals"))
            assertEquals(simulated.read<Any>("$.rateBps"), plan.read<Any>("$.rateBps"))
        }
    }

    @Test
    fun `TC-ASO-040-04 a free rate or a band with no rate is not formalised`() {
        val org = Org()
        val member = org.member()
        org
            .quote(org.body(member, policy = "LIBRE", extra = org.term(24, "VENCIDA", ""","freeRateBps":1200""")))
            .code(422, "ASO_RATE_NOT_FORMALISABLE")
            .andExpect(jsonPath("$.params.reason").value("FREE_RATE"))
        org
            .quote(org.body(member, amount = 10_050_000))
            .code(422, "ASO_RATE_NOT_FORMALISABLE")
            .andExpect(jsonPath("$.params.reason").value("BAND_UNDEFINED"))
            .andExpect(jsonPath("$.params.band").value("TRAMO_100K_101K"))
        val bare = Org(rated = false)
        bare
            .quote(bare.body(bare.member(), policy = "VEHICULO", extra = bare.term(24, "VENCIDA", ""","vehicleNote":"Toyota demo 2024"""")))
            .code(422, "ASO_RATE_NOT_FORMALISABLE")
            .andExpect(jsonPath("$.params.reason").value("BAND_UNDEFINED"))
            .andExpect(jsonPath("$.params.band").value("VEHICULO"))
        assertEquals(0, org.query("SELECT 1 FROM association_loan").size)
        assertEquals(0, bare.query("SELECT 1 FROM association_loan").size)
    }

    @Test
    fun `TC-ASO-040-05 the member must be active`() {
        val org = Org()
        val pending = org.member("POR_CONFIRMAR")
        val inactive = org.member("INACTIVO")
        val active = org.member()
        org.quote(org.body(pending)).code(422, "ASO_MEMBER_NOT_ACTIVE").andExpect(jsonPath("$.params.status").value("POR_CONFIRMAR"))
        org.quote(org.body(inactive)).code(422, "ASO_MEMBER_NOT_ACTIVE").andExpect(jsonPath("$.params.status").value("INACTIVO"))
        assertEquals(0, org.query("SELECT 1 FROM association_loan").size)
        org.quote(org.body(active)).created()
        // A disbursement before the affiliation is a field error, never a database refusal.
        org
            .quote(org.body(active, on = "2020-01-01"))
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("disbursedOn"))
    }

    @Test
    fun `TC-ASO-040-06 the simulation's refusals pass through`() {
        val org = Org()
        val member = org.member()
        val refused = { body: String, code: String -> org.quote(body).code(422, code) }
        refused(org.body(member, extra = org.term(12)), "ASO_TERM_OUT_OF_RANGE")
            .andExpect(jsonPath("$.params.min").value(13))
            .andExpect(jsonPath("$.params.max").value(60))
        refused(
            org.body(member, extra = org.term(61)),
            "ASO_TERM_OUT_OF_RANGE",
        ).andExpect(jsonPath("$.params.product").value("FINANCIAMIENTO"))
        refused(org.body(member, "BONO14", on = "2026-08-15", extra = ""), "ASO_SEASON_INVALID")
            .andExpect(jsonPath("$.params.product").value("BONO14"))
            .andExpect(jsonPath("$.params.month").value(8))
        refused(org.body(member, policy = "VEHICULO"), "ASO_VEHICLE_NOTE_REQUIRED")
        refused(org.body(member, amount = 12, extra = org.term(13, "CAPITAL_UNIFORME")), "ASO_AMOUNT_BELOW_TERM")
            .andExpect(jsonPath("$.params.amount").value(12))
            .andExpect(jsonPath("$.params.instalments").value(13))
        refused(
            org.body(member, extra = org.term(24, "VENCIDA", ""","customInstalments":[{"number":2,"payment":10000}]""")),
            "ASO_INSTALMENT_BELOW_INTEREST",
        ).andExpect(jsonPath("$.params.instalment").value(2))
        refused(
            org.body(member, extra = org.term(24, "VENCIDA", ""","customInstalments":[{"number":3,"payment":1000000}]""")),
            "ASO_PLAN_SETTLES_EARLY",
        ).andExpect(jsonPath("$.params.instalment").value(3))
        assertEquals(0, org.query("SELECT 1 FROM association_loan").size)
    }

    @Test
    fun `TC-ASO-040-07 the shape of the body`() {
        val org = Org()
        val member = org.member()
        val good = org.body(member)
        val field = { body: String, name: String ->
            org.quote(body).code(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[?(@.field == '$name')]").exists())
        }
        field(good.replace("\"memberId\":\"$member\",", ""), "memberId")
        field(good.replace("\"purpose\":\"Compra de enseres\",", ""), "purpose")
        field(org.body(member, purpose = "x".repeat(201)), "purpose")
        field(good.dropLast(1) + ""","extra":1}""", "extra")
        org.quote("""{"memberId":"x"}""").code(400, "VALIDATION_FAILED")
        org.operator.post(base, null, mapOf("Idempotency-Key" to UUID.randomUUID().toString())).code(400, "MALFORMED_REQUEST")
        assertEquals(0, org.query("SELECT 1 FROM association_loan").size)
    }

    @Test
    fun `TC-ASO-040-08 a replayed key`() {
        val org = Org()
        val member = org.member()
        val key = UUID.randomUUID().toString()
        val body = org.body(member)
        val first = org.quote(body, key = key).created()
        val again = org.quote(body, key = key).created()
        assertEquals(first.body(), again.body())
        assertEquals(1, org.query("SELECT 1 FROM association_loan").size)
        org.quote(org.body(member, amount = 2_000_000), key = key).code(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals("SC-$NUM_YEAR-000002", org.quote(body).created().read<String>("$.folio"))
    }

    @Test
    fun `TC-ASO-040-09 permission, gate and tenant`() {
        val org = Org()
        val member = org.member()
        org
            .quote(org.body(member), by = org.reader)
            .code(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(CREATE))
        val bare = Org(enabled = false)
        bare.quote(bare.body(UUID.randomUUID().toString())).code(409, "ASO_NOT_ENABLED")
        val other = Org()
        org.quote(org.body(other.member())).code(404, "RESOURCE_NOT_FOUND")
        assertEquals(0, org.query("SELECT 1 FROM association_loan").size)
    }

    @Test
    fun `TC-ASO-040-10 the audit event and the log carry no free text`() {
        val org = Org()
        val member = org.member()
        val body =
            org.body(
                member,
                amount = 2_000_000,
                policy = "VEHICULO",
                extra = org.term(24, "VENCIDA", ""","vehicleNote":"text-of-note""""),
                purpose = "text-of-purpose",
            )
        val id = org.quote(body).created().read<String>("$.id")
        val events = auditEvents(org.tenant, "association_loan.quote")
        assertEquals(1, events.size)
        val after = events.single().after!!
        assertEquals(UUID.fromString(org.operatorId), events.single().actorId)
        assertEquals(UUID.fromString(id), events.single().entityId)
        listOf("SC-$NUM_YEAR-000001", "ASO-$NUM_YEAR-000001", "FINANCIAMIENTO", "2000000", "900", "2026-06-01").forEach {
            assertTrue(after.contains(it), "the event holds $it: $after")
        }
        assertFalse(after.contains("text-of"))
        val log =
            org
                .query(
                    "SELECT detail::text AS detail FROM association_log WHERE event = 'association_loan.quote'",
                ).single()["detail"] as String
        assertFalse(log.contains("text-of"))
        assertTrue(log.contains("SC-$NUM_YEAR-000001"))
    }

    // UC-ASO-041

    @Test
    fun `TC-ASO-041-01 change a quote's terms`() {
        val org = Org()
        val member = org.member()
        val id = org.loan(member, org.body(member, amount = 10_000_000, extra = org.term(24)))
        val folio = org.get(id).read<String>("$.folio")
        val answer = org.patch(id, """{"amount":10100001,"termMonths":36}""").ok().andExpect(header().string("ETag", "\"2\""))
        assertEquals(folio, answer.read<String>("$.folio"))
        assertEquals("MAYOR_101K", answer.read<String>("$.band"))
        assertEquals(1600, answer.read<Int>("$.rateBps"))
        assertEquals(2, answer.read<Int>("$.version"))
        val plan = org.get(id).ok()
        assertEquals(36, plan.read<List<Any>>("$.plan.instalments").size)
        assertEquals(10_100_001L, plan.read<Number>("$.plan.totals.capital").toLong())
        val events = auditEvents(org.tenant, "association_loan.update")
        assertEquals(1, events.size)
        listOf("amount", "termMonths", "band", "rateBps").forEach { assertTrue(events.single().after!!.contains(it)) }
    }

    @Test
    fun `TC-ASO-041-02 the member cannot change, an empty patch is refused`() {
        val org = Org()
        val id = org.loan()
        org
            .patch(id, """{"memberId":"${org.member()}"}""")
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("memberId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        org.patch(id, "{}").code(400, "VALIDATION_FAILED")
        assertEquals(1L, org.version(id))
    }

    @Test
    fun `TC-ASO-041-03 only a quote changes`() {
        val org = Org()
        val loans = org.everyStatus()
        loans.filterKeys { it != "COTIZACION" }.forEach { (status, id) ->
            val before = org.get(id).read<Any>("$.amount")
            statusInvalid(org.patch(id, """{"purpose":"Otro uso"}"""), status, "UPDATE")
            assertEquals(before, org.get(id).read<Any>("$.amount"))
        }
        org.patch(loans.getValue("COTIZACION"), """{"purpose":"Otro uso"}""").ok()
    }

    @Test
    fun `TC-ASO-041-04 the quote's refusals apply again`() {
        val org = Org()
        val member = org.member()
        val id = org.loan(member)
        org.patch(id, """{"termMonths":61}""").code(422, "ASO_TERM_OUT_OF_RANGE")
        org
            .patch(id, """{"policy":"LIBRE","freeRateBps":1200}""")
            .code(422, "ASO_RATE_NOT_FORMALISABLE")
            .andExpect(jsonPath("$.params.reason").value("FREE_RATE"))
        org.patch(id, """{"policy":"VEHICULO"}""").code(422, "ASO_VEHICLE_NOTE_REQUIRED")
        org
            .patch(id, """{"amount":10050000}""")
            .code(422, "ASO_RATE_NOT_FORMALISABLE")
            .andExpect(jsonPath("$.params.band").value("TRAMO_100K_101K"))
        org.patch(id, """{"customInstalments":[{"number":2,"payment":10000}]}""").code(422, "ASO_INSTALMENT_BELOW_INTEREST")
        assertEquals(1L, org.version(id))
        org.exec("UPDATE association_member SET status = 'INACTIVO', left_on = '2026-01-01', version = version + 1 WHERE id = '$member'")
        org
            .patch(
                id,
                """{"purpose":"Otro uso"}""",
            ).code(422, "ASO_MEMBER_NOT_ACTIVE")
            .andExpect(jsonPath("$.params.status").value("INACTIVO"))
        assertEquals(1L, org.version(id))
    }

    @Test
    fun `TC-ASO-041-04b a change of product takes the new product's fields`() {
        val org = Org()
        val id = org.loan()
        // A single payment takes no term: it must be sent as null.
        org
            .patch(id, """{"product":"BONO14","disbursedOn":"2026-06-10"}""")
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'termMonths')].code").value("NOT_ALLOWED_VALUE"))
        val single = org.patch(id, """{"product":"BONO14","disbursedOn":"2026-06-10","termMonths":null,"method":null}""").ok()
        assertNull(single.read<Any?>("$.termMonths"))
        assertEquals("UNICO", single.read<String>("$.method"))
        assertEquals("2026-07-14", single.read<String>("$.maturityOn"))
    }

    @Test
    fun `TC-ASO-041-05 version`() {
        val org = Org()
        val id = org.loan()
        org
            .patch(
                id,
                """{"purpose":"Otro uso"}""",
                version = 7,
            ).code(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(1))
        org.operator.patch("$base/$id", """{"purpose":"Otro uso"}""").code(428, "VERSION_REQUIRED")
        org.patch(id, """{"purpose":"Otro uso"}""", version = 1).ok()
        org
            .patch(
                id,
                """{"purpose":"Uso distinto"}""",
                version = 1,
            ).code(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(2))
    }

    @Test
    fun `TC-ASO-041-06 permission, gate and tenant`() {
        val org = Org()
        val id = org.loan()
        org
            .patch(
                id,
                """{"purpose":"Otro uso"}""",
                by = org.reader,
            ).code(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(CREATE))
        val bare = Org(enabled = false)
        bare.patch(UUID.randomUUID().toString(), """{"purpose":"Otro uso"}""", version = 1).code(409, "ASO_NOT_ENABLED")
        Org().patch(id, """{"purpose":"Otro uso"}""", version = 1).code(404, "RESOURCE_NOT_FOUND")
        assertEquals(1L, org.version(id))
    }

    @Test
    fun `TC-ASO-041-07 the audit event carries no free text`() {
        val org = Org()
        val member = org.member()
        val id =
            org.loan(
                member,
                org.body(
                    member,
                    amount = 2_000_000,
                    policy = "VEHICULO",
                    extra = org.term(24, "VENCIDA", ""","vehicleNote":"first-note""""),
                    purpose = "first-purpose",
                ),
            )
        org.patch(id, """{"purpose":"text-of-purpose","vehicleNote":"text-of-note"}""").ok()
        val after = auditEvents(org.tenant, "association_loan.update").single().after!!
        assertTrue(after.contains("purpose") && after.contains("vehicleNote") && after.contains("SC-$NUM_YEAR-000001"))
        listOf("text-of", "first-").forEach { assertFalse(after.contains(it)) }
        val log =
            org
                .query(
                    "SELECT detail::text AS detail FROM association_log WHERE event = 'association_loan.update'",
                ).single()["detail"] as String
        listOf("text-of", "first-").forEach { assertFalse(log.contains(it)) }
    }

    // UC-ASO-042

    @Test
    fun `TC-ASO-042-01 the default order is the newest folio first`() {
        val org = Org()
        val a = org.member()
        val b = org.member()
        val ids = listOf(org.loan(a), org.loan(b), org.loan(a), org.loan(b), org.loan(a))
        org.discard(ids[1]).ok()
        val answer = org.operator.get(base).ok()
        assertEquals(
            listOf(
                "SC-$NUM_YEAR-000005",
                "SC-$NUM_YEAR-000004",
                "SC-$NUM_YEAR-000003",
                "SC-$NUM_YEAR-000002",
                "SC-$NUM_YEAR-000001",
            ),
            answer.read<List<String>>("$.items[*].folio"),
        )
        assertEquals(5, answer.read<Int>("$.page.total"))
        assertEquals("ASO-$NUM_YEAR-000001", answer.read<String>("$.items[4].memberNumber"))
        assertEquals("Asociado demo 1", answer.read<String>("$.items[4].memberName"))
        val row = answer.read<Map<String, Any?>>("$.items[0]")
        listOf("plan", "history", "purpose", "analysisText", "vehicleNote", "round").forEach { assertFalse(row.containsKey(it), it) }
        listOf(
            "id",
            "folio",
            "status",
            "memberId",
            "product",
            "amount",
            "rateBps",
            "termMonths",
            "disbursedOn",
            "requestReference",
            "contractNumber",
            "approvalRoute",
            "createdAt",
            "version",
        ).forEach { assertTrue(row.containsKey(it), it) }
    }

    @Test
    fun `TC-ASO-042-02 filters`() {
        val org = Org()
        val a = org.member()
        val b = org.member()
        val one = org.loan(a)
        val two = org.loan(b, org.body(b, "BONO14", 300_000, "2026-06-10", extra = ""))
        val three = org.loan(a, org.body(a, "EXTRAFINANCIAMIENTO", 300_000, extra = org.term(6)))
        org.toApproved(three)
        org.discard(one).ok()

        fun folios(vararg query: Pair<String, String>) =
            org.operator
                .get(base, *query)
                .ok()
                .read<List<String>>("$.items[*].folio")
        assertEquals(listOf("SC-$NUM_YEAR-000003", "SC-$NUM_YEAR-000001"), folios("memberId" to a))
        assertEquals(listOf("SC-$NUM_YEAR-000003", "SC-$NUM_YEAR-000002"), folios("status" to "COTIZACION", "status" to "APROBADO"))
        assertEquals(listOf("SC-$NUM_YEAR-000002"), folios("product" to "BONO14"))
        assertEquals(listOf("SC-$NUM_YEAR-000003"), folios("memberId" to a, "status" to "APROBADO", "product" to "EXTRAFINANCIAMIENTO"))
        assertEquals(
            2,
            org.operator
                .get(base, "status" to "COTIZACION", "status" to "APROBADO")
                .ok()
                .read<Int>("$.page.total"),
        )
        assertEquals(emptyList<String>(), folios("memberId" to b, "status" to "DESCARTADO"))
        assertEquals(two, org.operator.get(base, "product" to "BONO14").read<String>("$.items[0].id"))
    }

    @Test
    fun `TC-ASO-042-03 sort, ties and invalid values`() {
        val org = Org()
        val member = org.member()
        val ids = (1..5).map { org.loan(member, org.body(member, amount = 1_000_000L * it)) }
        val answer = org.operator.get(base, "sort" to "status").ok()
        assertEquals(ids, answer.read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(
                "SC-$NUM_YEAR-000005",
                "SC-$NUM_YEAR-000004",
                "SC-$NUM_YEAR-000003",
                "SC-$NUM_YEAR-000002",
                "SC-$NUM_YEAR-000001",
            ),
            org.operator
                .get(base, "sort" to "-amount")
                .ok()
                .read<List<String>>("$.items[*].folio"),
        )
        org.operator
            .get(base, "sort" to "name")
            .code(400, "SORT_FIELD_INVALID")
            .andExpect(jsonPath("$.params.field").value("name"))
        org.operator
            .get(base, "status" to "OTRO")
            .code(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("status"))
        org.operator
            .get(base, "product" to "OTRO")
            .code(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("product"))
        org.operator
            .get(base, "memberId" to "x")
            .code(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("memberId"))
        org.operator.get(base, "memberId" to member, "memberId" to member).code(400, "QUERY_PARAM_INVALID")
        org.operator
            .get(base, "foo" to "1")
            .code(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("foo"))
        org.operator.get(base, "size" to "201").code(400, "PAGE_SIZE_INVALID")
        org.operator.get(base, "size" to "0").code(400, "PAGE_SIZE_INVALID")
        val first = org.operator.get(base, "page" to "1", "size" to "2", "sort" to "folio").ok()
        assertTrue(first.read<Boolean>("$.page.hasNext"))
        assertEquals(listOf("SC-$NUM_YEAR-000001", "SC-$NUM_YEAR-000002"), first.read<List<String>>("$.items[*].folio"))
        val third = org.operator.get(base, "page" to "3", "size" to "2", "sort" to "folio").ok()
        assertFalse(third.read<Boolean>("$.page.hasNext"))
        assertEquals(listOf("SC-$NUM_YEAR-000005"), third.read<List<String>>("$.items[*].folio"))
    }

    @Test
    fun `TC-ASO-042-04 permission, gate and tenant`() {
        val org = Org()
        val other = Org()
        org.loan()
        other.loan()
        other.loan()
        org.operator
            .get(base)
            .ok()
            .andExpect(jsonPath("$.page.total").value(1))
        org.writer
            .get(base)
            .code(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(READ))
        Org(enabled = false).operator.get(base).code(409, "ASO_NOT_ENABLED")
    }

    // UC-ASO-043

    @Test
    fun `TC-ASO-043-01 a quote shows its computed plan`() {
        val org = Org()
        val member = org.member()
        val body = org.body(member, extra = org.term(18, "CAPITAL_UNIFORME"))
        val id = org.loan(member, body)
        val simulated =
            org.operator
                .post("/api/v1/association/loan-simulations", body.replace(Regex("\"memberId\":\"[^\"]+\",\"purpose\":\"[^\"]+\","), ""))
                .ok()
        val answer = org.get(id).ok().andExpect(header().string("ETag", "\"1\""))
        assertEquals("COMPUTED", answer.read<String>("$.plan.source"))
        assertEquals(simulated.read<Any>("$.instalments"), answer.read<Any>("$.plan.instalments"))
        assertNull(answer.read<Any?>("$.route"))
        assertNull(answer.read<Any?>("$.round"))
        assertNull(answer.read<Any?>("$.analysisText"))
        assertEquals(listOf("association_loan.quote"), answer.read<List<String>>("$.history[*].action"))
        assertEquals(org.operatorId, answer.read<String>("$.history[0].actor.id"), "UX-6: the history names who did it")
        assertNotNull(answer.read<String?>("$.history[0].actor.name"))
        assertEquals("ASO-$NUM_YEAR-000001", answer.read<String>("$.memberNumber"))
        assertEquals(org.operatorId, answer.read<String>("$.createdBy"))
    }

    @Test
    fun `TC-ASO-043-02 an approved loan shows its stored plan`() {
        val org = Org()
        val id = org.loan(body = org.body(org.member(), "EXTRAFINANCIAMIENTO", 900_000, extra = org.term(5)))
        val before = org.get(id).ok().read<Any>("$.plan.instalments")
        val round = org.toApproved(id, "CT-$NUM_YEAR-000009")
        val answer = org.get(id).ok()
        assertEquals("STORED", answer.read<String>("$.plan.source"))
        assertEquals(before, answer.read<Any>("$.plan.instalments"))
        assertEquals("APROBADO", answer.read<String>("$.status"))
        assertEquals("GERENCIA", answer.read<String>("$.approvalRoute"))
        assertEquals("CT-$NUM_YEAR-000009", answer.read<String>("$.contractNumber"))
        assertEquals(org.approver, answer.read<String>("$.approvedBy"))
        assertNull(answer.read<Any?>("$.route"))
        assertEquals(round, answer.read<String>("$.round.id"))
        assertEquals("APPROVED", answer.read<String>("$.round.status"))
        assertEquals(listOf("SUBMIT", "EDIT", "APPROVE"), answer.read<List<String>>("$.round.steps[*].kind"))
        assertEquals(listOf(org.analyst, org.operatorId, org.approver), answer.read<List<String>>("$.round.steps[*].actor.id"))
        assertEquals("Cumple", answer.read<String>("$.analysisText"))
    }

    @Test
    fun `TC-ASO-043-03 the route follows the limit while in approval`() {
        val org = Org()
        val id = org.loan(body = org.body(org.member(), amount = 5_000_000))
        org.toReview(id)
        org.exec("UPDATE association_settings SET approval_limit = 10000000")
        assertEquals("GERENCIA", org.get(id).ok().read<String>("$.route"))
        org.exec("UPDATE association_settings SET approval_limit = 4000000")
        assertEquals("JUNTA", org.get(id).ok().read<String>("$.route"))
        org.exec("UPDATE association_settings SET approval_limit = 5000000")
        assertEquals("GERENCIA", org.get(id).ok().read<String>("$.route"))
    }

    @Test
    fun `TC-ASO-043-04 the answer holds no personal datum beyond the member's number and name`() {
        val org = Org()
        val member =
            org.member(
                extra =
                    "work_email = 'asociado1@example.test', phone = '5555-0001', bank_code = 'BANCO1', bank_name = 'Banco demo', " +
                        "bank_account_type = 'AHORRO', bank_account_number = '1234567890'",
            )
        val id = org.loan(member)
        org.toReview(id)
        val text = org.get(id).ok().body()
        listOf(
            "example.test",
            "5555-0001",
            "BANCO1",
            "Banco demo",
            "1234567890",
            "a".repeat(64),
        ).forEach { assertFalse(text.contains(it), it) }
        val keys = org.get(id).read<Map<String, Any?>>("$").keys
        assertTrue(
            keys.none {
                it.contains("bank", true) ||
                    it.contains("fingerprint", true) ||
                    it.contains("email", true) ||
                    it.contains("phone", true)
            },
        )
    }

    @Test
    fun `TC-ASO-043-05 permission, gate and tenant`() {
        val org = Org()
        val id = org.loan()
        org.get(id, by = org.writer).code(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(READ))
        Org(enabled = false).get(id).code(409, "ASO_NOT_ENABLED")
        Org().get(id).code(404, "RESOURCE_NOT_FOUND")
        org.get(UUID.randomUUID().toString()).code(404, "RESOURCE_NOT_FOUND")
        org.get("not-an-id").code(404, "RESOURCE_NOT_FOUND")
    }

    // UC-ASO-047

    @Test
    fun `TC-ASO-047-01 the pagaré of an approved loan`() {
        val org = Org()
        val first = org.loan()
        val second = org.loan()
        org.toApproved(first, "CT-$NUM_YEAR-000001")
        org.toApproved(second, "CT-$NUM_YEAR-000002")
        val planBefore = org.get(first).read<Any>("$.plan")
        val answer = org.issue(first).ok().andExpect(header().string("ETag", "\"4\""))
        assertEquals("APROBADO", answer.read<String>("$.status"))
        assertEquals("PG-$NUM_YEAR-000001", answer.read<String>("$.promissory.number"))
        assertEquals("Ciudad de Guatemala", answer.read<String>("$.promissory.issuePlace"))
        assertEquals("Guatemala", answer.read<String>("$.promissory.paymentPlace"))
        assertEquals(today.toString(), answer.read<String>("$.promissory.issuedOn"))
        assertEquals("SC-$NUM_YEAR-000001", answer.read<String>("$.folio"))
        assertEquals(planBefore, org.get(first).read<Any>("$.plan"))
        assertEquals("PG-$NUM_YEAR-000002", org.issue(second).ok().read<String>("$.promissory.number"))
        assertEquals(1, auditEvents(org.tenant, "association_loan.promissory_issue").filter { it.entityId == UUID.fromString(first) }.size)
    }

    @Test
    fun `TC-ASO-047-02 a second issue is refused`() {
        val org = Org()
        val id = org.loan()
        org.toApproved(id)
        org.issue(id).ok()
        val version = org.version(id)
        org
            .issue(
                id,
                issue = "Otro lugar",
            ).code(409, "ASO_PROMISSORY_ALREADY_ISSUED")
            .andExpect(jsonPath("$.params.number").value("PG-$NUM_YEAR-000001"))
        assertEquals(version, org.version(id))
        assertEquals("Ciudad de Guatemala", org.get(id).read<String>("$.promissory.issuePlace"))
    }

    @Test
    fun `TC-ASO-047-03 only an approved loan`() {
        val org = Org()
        org.everyStatus().filterKeys { it != "APROBADO" }.forEach { (status, id) ->
            statusInvalid(org.issue(id), status, "PROMISSORY_ISSUE")
        }
    }

    @Test
    fun `TC-ASO-047-04 the places, the version, the numbers under concurrency`() {
        val org = Org()
        val id = org.loan()
        org.toApproved(id)
        org.issue(id, issue = "").code(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].field").value("issuePlace"))
        org
            .issue(
                id,
                payment = "x".repeat(101),
            ).code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("paymentPlace"))
        org.operator
            .post("$base/$id/promissory-note", """{"issuePlace":"Ciudad"}""", mapOf("If-Match" to "\"3\""))
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("paymentPlace"))
        org.issue(id, version = 1).code(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(3))
        org.operator.post("$base/$id/promissory-note", """{"issuePlace":"Ciudad","paymentPlace":"Ciudad"}""").code(428, "VERSION_REQUIRED")
        // Two issues at once on two loans take distinct, consecutive numbers.
        val a = org.loan()
        val b = org.loan()
        org.toApproved(a, "CT-$NUM_YEAR-000002")
        org.toApproved(b, "CT-$NUM_YEAR-000003")
        val second = signedIn(org.tenant, CREATE)
        val numbers =
            listOf(a to org.operator, b to second)
                .map { (loan, client) -> CompletableFuture.supplyAsync { org.issue(loan, by = client).andReturn().response } }
                .map { it.get() }
                .map {
                    assertEquals(200, it.status)
                    JsonPath.read<String>(it.contentAsString, "$.promissory.number")
                }
        assertEquals(listOf("PG-$NUM_YEAR-000001", "PG-$NUM_YEAR-000002"), numbers.sorted())
    }

    @Test
    fun `TC-ASO-047-05 permission, gate and tenant`() {
        val org = Org()
        val id = org.loan()
        org.toApproved(id)
        org.issue(id, by = org.reader).code(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(CREATE))
        Org(enabled = false).issue(id, version = 3).code(409, "ASO_NOT_ENABLED")
        val other = Org()
        other.issue(id, version = 3).code(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-ASO-047-06 the audit event and the log carry no places`() {
        val org = Org()
        val id = org.loan()
        org.toApproved(id, "CT-$NUM_YEAR-000005")
        org.issue(id, issue = "text-of-issue", payment = "text-of-payment").ok()
        val event = auditEvents(org.tenant, "association_loan.promissory_issue").single()
        val after = event.after!!
        listOf("SC-$NUM_YEAR-000001", "CT-$NUM_YEAR-000005", "PG-$NUM_YEAR-000001", today.toString()).forEach {
            assertTrue(after.contains(it), it)
        }
        assertEquals(UUID.fromString(org.operatorId), event.actorId)
        val log =
            org
                .query(
                    "SELECT detail::text AS detail FROM association_log WHERE event = 'association_loan.promissory_issue'",
                ).single()["detail"] as String
        listOf(after, log).forEach { assertFalse(it.contains("text-of")) }
    }

    // UC-ASO-048

    private fun terms(
        member: String,
        loan: Map<String, Any?>,
    ): String {
        fun text(key: String) = loan[key]?.let { "\"$it\"" } ?: "null"
        val overrides =
            (loan["customInstalments"] as List<*>).joinToString(",") {
                "{\"number\":${(it as Map<*, *>)["number"]},\"payment\":${it["payment"]}}"
            }
        return "{\"amount\":${loan["amount"]},\"band\":${text(
            "band",
        )},\"dayBase\":${loan["dayBase"] ?: "null"},\"disbursedOn\":${text("disbursedOn")}," +
            "\"fee\":${loan["fee"] ?: "null"},\"maturityOn\":${text("maturityOn")},\"memberId\":\"$member\",\"method\":${text("method")}," +
            "\"overrides\":[$overrides],\"policy\":${text("policy")},\"product\":${text("product")},\"rateBps\":${loan["rateBps"]}," +
            "\"termMonths\":${loan["termMonths"] ?: "null"}}"
    }

    private fun sha256(text: String) =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test
    fun `TC-ASO-048-01 the request, the contract and the pagaré of an approved loan`() {
        val org = Org()
        val id = org.loan()
        org.toApproved(id, "CT-$NUM_YEAR-000004")
        org.issue(id).ok()
        val loan = org.get(id).ok()
        listOf("SOLICITUD", "CONTRATO", "PAGARE").forEach { kind ->
            val document = org.get("$id/documents/$kind").ok()
            assertEquals(kind, document.read<String>("$.kind"))
            assertEquals(id, document.read<String>("$.loanId"))
            assertEquals("SC-$NUM_YEAR-000001", document.read<String>("$.folio"))
            assertEquals("CT-$NUM_YEAR-000004", document.read<String>("$.contractNumber"))
            assertEquals("ASO-$NUM_YEAR-000001", document.read<String>("$.member.number"))
            assertEquals("Asociado demo 1", document.read<String>("$.member.name"))
            assertEquals(1_000_000, document.read<Int>("$.amount"))
            assertEquals(1450, document.read<Int>("$.rateBps"))
            assertEquals("Compra de enseres", document.read<String>("$.purpose"))
            assertEquals(loan.read<Any>("$.plan.instalments"), document.read<Any>("$.plan.instalments"))
            assertEquals(loan.read<Any>("$.plan.totals"), document.read<Any>("$.plan.totals"))
            assertEquals("TEST_MODEL_PENDING_LEGAL_REVIEW", document.read<String>("$.notice"))
            assertTrue(document.read<String>("$.association").isNotBlank())
            assertEquals(
                "application/json",
                document
                    .andReturn()
                    .response.contentType!!
                    .substringBefore(';'),
            )
        }
        val pagare = org.get("$id/documents/PAGARE").ok()
        assertEquals("PG-$NUM_YEAR-000001", pagare.read<String>("$.promissoryNumber"))
        assertEquals("Ciudad de Guatemala", pagare.read<String>("$.issuePlace"))
        assertEquals("Guatemala", pagare.read<String>("$.paymentPlace"))
        assertEquals(today.toString(), pagare.read<String>("$.documentDate"))
        val contract = org.get("$id/documents/CONTRATO").ok()
        assertNull(contract.read<Any?>("$.promissoryNumber"))
        assertEquals(today.toString(), contract.read<String>("$.documentDate"))
        val request = org.get("$id/documents/SOLICITUD").ok()
        assertEquals(today.toString(), request.read<String>("$.documentDate"))
    }

    @Test
    fun `TC-ASO-048-02 the terms hash`() {
        val org = Org()
        val member = org.member()
        val a = org.loan(member, org.body(member, purpose = "Primer uso"))
        val b = org.loan(member, org.body(member, purpose = "Segundo uso, otro texto"))
        val c = org.loan(member, org.body(member, amount = 1_000_001))
        listOf(a, b, c).forEachIndexed { index, id -> org.toApproved(id, "CT-$NUM_YEAR-00000${index + 1}") }
        org.issue(a).ok()
        val hashes = listOf("SOLICITUD", "CONTRATO", "PAGARE").map { org.get("$a/documents/$it").ok().read<String>("$.termsHash") }
        assertEquals(1, hashes.distinct().size)
        assertEquals(hashes[0], org.get("$a/documents/SOLICITUD").read<String>("$.termsHash"))
        assertTrue(Regex("[0-9a-f]{64}").matches(hashes[0]))
        assertEquals(sha256(terms(member, org.get(a).read("$"))), hashes[0])
        // The purpose and the numbers are not in it; a term is.
        assertEquals(hashes[0], org.get("$b/documents/CONTRATO").read<String>("$.termsHash"))
        assertNotEquals(hashes[0], org.get("$c/documents/CONTRATO").read<String>("$.termsHash"))
    }

    @Test
    fun `TC-ASO-048-02b the hash of a loan with overrides and a single payment is canonical`() {
        val org = Org()
        val member = org.member()
        val withOverrides =
            org.loan(
                member,
                org.body(
                    member,
                    extra = org.term(24, "VENCIDA", ""","customInstalments":[{"number":5,"payment":52000},{"number":2,"payment":55000}]"""),
                ),
            )
        val single = org.loan(member, org.body(member, "BONO14", 400_000, "2026-06-10", extra = ""))
        org.toApproved(withOverrides, "CT-$NUM_YEAR-000001")
        org.toApproved(single, "CT-$NUM_YEAR-000002")
        listOf(withOverrides, single).forEach { id ->
            assertEquals(sha256(terms(member, org.get(id).read("$"))), org.get("$id/documents/CONTRATO").read<String>("$.termsHash"))
        }
    }

    @Test
    fun `TC-ASO-048-03 status gates`() {
        val org = Org()
        val loans = org.everyStatus()
        val allowed =
            mapOf(
                "COTIZACION" to emptySet(),
                "EN_APROBACION" to setOf("SOLICITUD"),
                "APROBADO" to setOf("SOLICITUD", "CONTRATO"),
                "RECHAZADO" to emptySet(),
                "DESCARTADO" to emptySet(),
            )
        loans.forEach { (status, id) ->
            listOf("SOLICITUD", "CONTRATO", "PAGARE").forEach { kind ->
                val answer = org.get("$id/documents/$kind")
                if (kind in allowed.getValue(status)) {
                    answer.ok()
                } else {
                    answer
                        .code(409, "ASO_LOAN_STATUS_INVALID")
                        .andExpect(jsonPath("$.params.status").value(status))
                        .andExpect(jsonPath("$.params.action").value("DOCUMENT"))
                        .andExpect(jsonPath("$.params.kind").value(kind))
                }
            }
        }
        org.issue(loans.getValue("APROBADO")).ok()
        org.get("${loans.getValue("APROBADO")}/documents/PAGARE").ok()
    }

    @Test
    fun `TC-ASO-048-04 the document equals the approved terms`() {
        val org = Org()
        val id = org.loan()
        org.toApproved(id)
        val before = org.get("$id/documents/CONTRATO").ok()
        org.agree("HASTA_100K", 1500, "2026-05-01")
        val after = org.get("$id/documents/CONTRATO").ok()
        assertEquals(1450, after.read<Int>("$.rateBps"))
        assertEquals(before.read<Any>("$.plan"), after.read<Any>("$.plan"))
        assertEquals(before.read<String>("$.termsHash"), after.read<String>("$.termsHash"))
        // A new quote takes the new rate.
        assertEquals(1500, org.get(org.loan()).read<Int>("$.rateBps"))
    }

    @Test
    fun `TC-ASO-048-05 unknown kind, permission, gate, tenant, no audit`() {
        val org = Org()
        val id = org.loan()
        org.toApproved(id)
        val audits = { org.query("SELECT count(*) AS n FROM audit_event").single()["n"] as Long }
        val written = audits()
        org
            .get("$id/documents/SOBRE")
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("kind"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        org
            .get(
                "$id/documents/CONTRATO",
                by = org.writer,
            ).code(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(READ))
        Org(enabled = false).get("$id/documents/CONTRATO").code(409, "ASO_NOT_ENABLED")
        Org().get("$id/documents/CONTRATO").code(404, "RESOURCE_NOT_FOUND")
        org.get("$id/documents/CONTRATO").ok()
        org.get("$id/documents/SOLICITUD").ok()
        assertEquals(written, audits())
    }

    // UC-ASO-057

    private fun text(value: XlsxCellValue): String = (value as XlsxCellValue.Text).value

    private fun cents(value: XlsxCellValue): Long = (value as XlsxCellValue.Number).value.movePointRight(2).toLong()

    private fun assertSheetMatches(
        bytes: ByteArray,
        plan: List<Map<String, Any>>,
    ) {
        val workbook = XlsxReader.read(bytes)
        assertEquals("PLAN", workbook.sheetName)
        val rows = workbook.rows
        val header = rows.indexOfFirst { it.firstOrNull() == XlsxCellValue.Text("N.º") }
        assertTrue(header > 0)
        plan.forEachIndexed { index, item ->
            val row = rows[header + 1 + index]
            assertEquals((item["number"] as Number).toInt(), (row[0] as XlsxCellValue.Number).value.toInt())
            assertEquals((item["opening"] as Number).toLong(), cents(row[2]))
            assertEquals((item["payment"] as Number).toLong(), cents(row[3]))
            assertEquals((item["interest"] as Number).toLong(), cents(row[4]))
            assertEquals((item["capital"] as Number).toLong(), cents(row[5]))
            assertEquals((item["closing"] as Number).toLong(), cents(row[6]))
        }
        val totals = rows[header + 1 + plan.size]
        assertEquals("Totales", text(totals[0]))
        assertEquals(plan.sumOf { (it["payment"] as Number).toLong() }, cents(totals[3]))
        assertEquals(plan.sumOf { (it["capital"] as Number).toLong() }, cents(totals[5]))
        assertEquals(header + 2 + plan.size, rows.size)
    }

    @Test
    fun `TC-ASO-057-01 the plan of a quote and of an approved loan`() {
        val org = Org()
        val quote = org.loan()
        val approved =
            org.loan(
                body = org.body(org.member(), extra = org.term(12, "ANTICIPADA")).replace("FINANCIAMIENTO", "EXTRAFINANCIAMIENTO"),
            )
        org.toApproved(approved, "CT-$NUM_YEAR-000003")
        listOf(quote to "COMPUTED", approved to "STORED").forEach { (id, source) ->
            val loan = org.get(id).ok()
            assertEquals(source, loan.read<String>("$.plan.source"))
            val answer = org.operator.get("$base/$id/plan", "format" to "xlsx").ok()
            val response = answer.andReturn().response
            assertEquals(XlsxWriter.MEDIA_TYPE, response.contentType)
            assertTrue(response.getHeader("Content-Disposition")!!.contains("plan-${loan.read<String>("$.folio")}.xlsx"))
            assertSheetMatches(response.contentAsByteArray, loan.read("$.plan.instalments"))
            val summary =
                XlsxReader.read(response.contentAsByteArray).rows.filter { it.size > 1 && it[0] is XlsxCellValue.Text }.associate {
                    text(it[0]) to
                        it[1]
                }
            assertEquals(loan.read<String>("$.folio"), text(summary.getValue("Folio")))
            assertTrue(text(summary.getValue("Asociado")).startsWith("ASO-$NUM_YEAR-00000"))
        }
    }

    @Test
    fun `TC-ASO-057-02 format is strict`() {
        val org = Org()
        val id = org.loan()
        val audits = { auditEvents(org.tenant, "association_loan.export").size }
        val attempts =
            listOf(
                emptyList(),
                listOf("format" to "pdf"),
                listOf("format" to "csv"),
                listOf("format" to "XLSX"),
                listOf("format" to "xlsx", "format" to "xlsx"),
                listOf("format" to "xlsx", "x" to "1"),
                listOf("format" to ""),
            )
        attempts.forEach { query ->
            org.operator
                .get(
                    "$base/$id/plan",
                    *query.toTypedArray(),
                ).code(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").exists())
        }
        assertEquals(0, audits())
    }

    @Test
    fun `TC-ASO-057-03 the export is audited and the event carries no free text`() {
        val org = Org()
        val member = org.member()
        val id = org.loan(member, org.body(member, purpose = "text-of-purpose"))
        org.operator.get("$base/$id/plan", "format" to "xlsx").ok()
        val event = auditEvents(org.tenant, "association_loan.export").single()
        assertEquals(UUID.fromString(org.operatorId), event.actorId)
        listOf("SC-$NUM_YEAR-000001", "COMPUTED", "24").forEach { assertTrue(event.after!!.contains(it), it) }
        assertEquals(1, org.query("SELECT 1 FROM association_log WHERE event = 'association_loan.export'").size)
        val log =
            org
                .query(
                    "SELECT detail::text AS detail FROM association_log WHERE event = 'association_loan.export'",
                ).single()["detail"] as String
        listOf(event.after!!, log).forEach {
            assertFalse(it.contains("text-of"))
            assertFalse(it.contains("Asociado demo"))
        }
    }

    @Test
    fun `TC-ASO-057-04 permission, gate and tenant`() {
        val org = Org()
        val id = org.loan()
        org.writer
            .get(
                "$base/$id/plan",
                "format" to "xlsx",
            ).code(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(READ))
        Org(enabled = false).operator.get("$base/$id/plan", "format" to "xlsx").code(409, "ASO_NOT_ENABLED")
        Org().operator.get("$base/$id/plan", "format" to "xlsx").code(404, "RESOURCE_NOT_FOUND")
        assertEquals(0, auditEvents(org.tenant, "association_loan.export").size)
    }

    // UC-ASO-058

    @Test
    fun `TC-ASO-058-01 a quote is discarded`() {
        val org = Org()
        val id = org.loan()
        val before = org.get(id).ok()
        val answer = org.discard(id).ok().andExpect(header().string("ETag", "\"2\""))
        assertEquals("DESCARTADO", answer.read<String>("$.status"))
        assertEquals(2, answer.read<Int>("$.version"))
        assertEquals(before.read<String>("$.folio"), answer.read<String>("$.folio"))
        assertEquals(before.read<Any>("$.amount"), answer.read<Any>("$.amount"))
        assertEquals(before.read<Any>("$.rateBps"), answer.read<Any>("$.rateBps"))
        assertEquals(
            listOf(id),
            org.operator
                .get(base, "status" to "DESCARTADO")
                .ok()
                .read<List<String>>("$.items[*].id"),
        )
        assertEquals(1, auditEvents(org.tenant, "association_loan.discard").size)
        assertTrue(auditEvents(org.tenant, "association_loan.discard").single().after!!.contains("SC-$NUM_YEAR-000001"))
    }

    @Test
    fun `TC-ASO-058-02 only a quote is discarded`() {
        val org = Org()
        org.everyStatus().filterKeys { it != "COTIZACION" }.forEach { (status, id) ->
            val version = org.version(id)
            statusInvalid(org.discard(id), status, "DISCARD")
            assertEquals(version, org.version(id))
            assertEquals(status, org.statusOf(id))
        }
    }

    @Test
    fun `TC-ASO-058-03 a discarded quote cannot be changed and its folio is not reused`() {
        val org = Org()
        val member = org.member()
        val id = org.loan(member)
        org.discard(id).ok()
        statusInvalid(org.patch(id, """{"purpose":"Otro uso"}"""), "DESCARTADO", "UPDATE")
        assertEquals("SC-$NUM_YEAR-000002", org.quote(org.body(member)).created().read<String>("$.folio"))
    }

    @Test
    fun `TC-ASO-058-04 version`() {
        val org = Org()
        val id = org.loan()
        org.discard(id, version = 9).code(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        org.operator.post("$base/$id/discard").code(428, "VERSION_REQUIRED")
        org.discard(id, version = 1).ok()
        org.discard(id, version = 1).code(412, "VERSION_CONFLICT")
    }

    @Test
    fun `TC-ASO-058-05 permission, gate and tenant`() {
        val org = Org()
        val id = org.loan()
        org.discard(id, by = org.reader).code(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(CREATE))
        Org(enabled = false).discard(UUID.randomUUID().toString(), version = 1).code(409, "ASO_NOT_ENABLED")
        Org().discard(id, version = 1).code(404, "RESOURCE_NOT_FOUND")
        assertEquals("COTIZACION", org.statusOf(id))
    }

    private companion object {
        const val READ = "association_loan.read"
        const val CREATE = "association_loan.create"
        const val MEMBER_READ = "association_member.read"
    }
}
