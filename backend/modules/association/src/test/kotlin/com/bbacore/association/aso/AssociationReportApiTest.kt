package com.bbacore.association.aso

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.util.UUID

/**
 * UC-ASO-085 (the Board report) and UC-ASO-087 (the association's log) (T-ASOC S6 stage 2; BR-ASO-031, BR-ASO-032). Every person and
 * member is invented ("Asociado demo N", `example.test`); the log's rows are written as the owner where the services would write the same.
 */
internal class AssociationReportApiTest : AssociationCollectionsApiBase() {
    private val read = AsoPermissions.REPORT_READ

    private fun Org.board(
        by: Person = person(read),
        query: String = "",
    ): ResultActions = by.client.get("$base/board-report$query")

    private fun Org.log(
        by: Person = person(read),
        query: String = "",
    ): ResultActions = by.client.get("$base/log$query")

    /** A row of the log written as the owner: [ago] is a SQL interval (`'2 hours'`), [flag] marks it. */
    private fun Org.row(
        event: String,
        type: String = "ASSOCIATION_LOAN",
        subject: String? = UUID.randomUUID().toString(),
        flag: Boolean = false,
        ago: String = "'1 hour'",
        detail: String = "{}",
    ) = exec(
        "INSERT INTO association_log (tenant_id, at, actor, event, subject_type, subject_id, detail, flag) VALUES ('$tenant', " +
            "now() - interval $ago, '${UUID.randomUUID()}', '$event', '$type', ${subject?.let {
                "'$it'"
            } ?: "NULL"}, '$detail'::jsonb, $flag)",
    )

    /** A quote: a loan row in its first status, which the report leaves out. */
    private fun Org.quote(member: Member) =
        exec(
            "INSERT INTO association_loan (id, tenant_id, folio, member_id, product, amount, rate_bps, band, policy, method, " +
                "term_months, " +
                "overrides, disbursement_date, purpose, created_by, updated_by) VALUES ('${UUID.randomUUID()}', '$tenant', " +
                "'SC-$NUM_YEAR-900001', " +
                "'${member.id}', 'EXTRAFINANCIAMIENTO', 700000, 1200, 'HASTA_100K', 'TARIFARIO', 'CAPITAL_UNIFORME', 12, '[]'::jsonb, " +
                "'$today', 'Compra', '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )

    /** A cancellation request waiting on an open lot (the guards of the table set aside for this one statement, as `markPosted` does). */
    private fun Org.cancelWaiting(lot: String) =
        execEach(
            "ALTER TABLE association_lot DISABLE TRIGGER association_lot_guard_tg",
            "ALTER TABLE association_lot DISABLE TRIGGER association_lot_check_tg",
            "UPDATE association_lot SET cancel_round_id = '${UUID.randomUUID()}', cancel_reason = 'Mes emitido por error', " +
                "cancel_requested_by = '${UUID.randomUUID()}', cancel_requested_at = now() WHERE id = '$lot'",
            "ALTER TABLE association_lot ENABLE TRIGGER association_lot_guard_tg",
            "ALTER TABLE association_lot ENABLE TRIGGER association_lot_check_tg",
        )

    // ---- UC-ASO-085 -------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-085-01 the tiles`() {
        val org = Org()
        val live = org.live(daysAgo = 75)
        org.record(live, org.operator, live.plan[0].payment, paidOn = today.minusDays(20))
        val other = org.live(daysAgo = 40)
        org.loanAt("EN_APROBACION")
        org.loanAt("EN_APROBACION")
        org.loanAt("EN_LIBERACION")
        org.authorisedLoan()
        org.settings("approval_limit = 10000000")
        org.askFor(live, org.operator, 1_000)
        val held = org.live(daysAgo = 40)
        val (lot, _) = org.lot(held, status = "ENVIADO")
        org.cancelWaiting(lot)
        org.row("association_loan.reject", flag = true)
        org.row("association_loan.update", flag = false)
        val answer = org.board().ok()
        val balances = listOf(live, other, held).sumOf { (org.loanRow(it)["balance"] as Number).toLong() }
        assertEquals(4L, answer.read<Number>("$.tiles.requests").toLong())
        assertEquals(2, answer.read<Int>("$.tiles.pendingApprovals.credits"))
        assertEquals(1, answer.read<Int>("$.tiles.pendingApprovals.releases"))
        assertEquals(1, answer.read<Int>("$.tiles.pendingApprovals.exceptions"))
        assertEquals(1, answer.read<Int>("$.tiles.pendingApprovals.lotCancellations"))
        assertEquals(5, answer.read<Int>("$.tiles.pendingApprovals.total"))
        assertEquals(balances, answer.read<Number>("$.tiles.outstandingCapital").toLong())
        assertEquals(1, answer.read<Int>("$.tiles.alerts"))
        // The company's counts, whoever reads: a seat profile sees the same.
        val seat = org.board(org.person(read, AsoPermissions.RELEASE_SIGN_PRESIDENCY)).ok()
        assertEquals(answer.read<Any>("$.tiles"), seat.read<Any>("$.tiles"))
    }

    @Test
    fun `TC-ASO-085-02 alerts first`() {
        val org = Org()
        org.row("association_loan.reject", flag = true, ago = "'2 hours'", detail = """{"folio":"SC-$NUM_YEAR-000001"}""")
        org.row("association_exception.revoke", flag = true, ago = "'1 hour'")
        org.row("association_loan.update", flag = false, ago = "'30 minutes'")
        org.row("association_loan.reject", flag = true, ago = "'31 days'")
        val answer = org.board().ok()
        val body = answer.body()
        assertTrue(body.indexOf("\"tiles\"") < body.indexOf("\"alerts\""))
        assertTrue(body.indexOf("\"alerts\"") < body.indexOf("\"loans\""))
        assertTrue(body.indexOf("\"loans\"") < body.indexOf("\"log\""))
        val alerts = answer.read<List<Map<String, Any>>>("$.alerts")
        assertEquals(listOf("association_exception.revoke", "association_loan.reject"), alerts.map { it["event"] })
        assertTrue(alerts.all { it["flagged"] == true })
        assertEquals(alerts.size, answer.read<Int>("$.tiles.alerts"))
        assertFalse(answer.read<Boolean>("$.alertsTruncated"))
        // The log lists every row, flagged or not, newest first.
        assertEquals(4, answer.read<List<Any>>("$.log").size)
        assertEquals("association_loan.update", answer.read<List<Map<String, Any>>>("$.log")[0]["event"])
    }

    @Test
    fun `TC-ASO-085-03 every loan with its route and signatures`() {
        val org = Org()
        org.settings("approval_limit = 1000000")
        val live = org.live(daysAgo = 40)
        val junta = org.loanAt("EN_APROBACION", amount = 1_200_000)
        val gerencia = org.loanAt("EN_APROBACION", amount = 500_000)
        val releasing = org.loanAt("EN_LIBERACION_FIRMADA")
        org.quote(org.member())
        val loans = org.board().ok().read<List<Map<String, Any>>>("$.loans")
        assertEquals(4, loans.size, "the quote is not a request")
        val folios = loans.map { it["folio"] as String }
        assertEquals(folios.sortedDescending(), folios)
        val byId = loans.associateBy { it["id"] }
        assertEquals("GERENCIA", byId.getValue(live.id)["route"], "the stored route, though the amount is above the limit in force")
        assertEquals("VIGENTE", byId.getValue(live.id)["status"])
        assertEquals(live.number, byId.getValue(live.id)["loanNumber"])
        assertEquals("JUNTA", byId.getValue(junta.id)["route"], "above the limit in force")
        assertEquals("GERENCIA", byId.getValue(gerencia.id)["route"], "up to the limit")
        assertEquals(1, (byId.getValue(releasing.id)["signatures"] as List<*>).size)
        val signatures = byId.getValue(live.id)["signatures"] as List<Map<String, Any>>
        assertEquals(listOf("PRESIDENCIA", "TESORERIA"), signatures.map { it["seat"] })
        assertEquals(listOf(org.s1.id, org.s2.id), signatures.map { it["signerId"] })
        assertNotNull(signatures[0]["signedAt"])
        assertEquals(live.member.name, byId.getValue(live.id)["memberName"])
        assertEquals(live.member.id, byId.getValue(live.id)["memberId"], "the member's id, to open their file")
        assertEquals(emptyList<Any>(), byId.getValue(gerencia.id)["signatures"])
    }

    @Test
    fun `TC-ASO-085-04 the log's cap`() {
        val org = Org()
        org.exec(
            "INSERT INTO association_log (tenant_id, at, actor, event, subject_type, detail, flag) SELECT '${org.tenant}', " +
                "now() - make_interval(secs => n), '${UUID.randomUUID()}', 'association_member.update', 'ASSOCIATION_MEMBER', " +
                "'{}'::jsonb, false " +
                "FROM generate_series(1, 2001) AS n",
        )
        val answer = org.board().ok()
        assertEquals(2000, answer.read<List<Any>>("$.log").size)
        assertTrue(answer.read<Boolean>("$.logTruncated"))
        val at = answer.read<List<Map<String, Any>>>("$.log").map { it["at"] as String }
        assertEquals(at.sortedDescending(), at)
    }

    @Test
    fun `TC-ASO-085-05 an empty association`() {
        val org = Org()
        val answer = org.board().ok()
        assertEquals(0, answer.read<Int>("$.tiles.requests"))
        assertEquals(0, answer.read<Int>("$.tiles.pendingApprovals.total"))
        assertEquals(0, answer.read<Int>("$.tiles.outstandingCapital"))
        assertEquals(0, answer.read<Int>("$.tiles.alerts"))
        assertEquals(emptyList<Any>(), answer.read<List<Any>>("$.alerts"))
        assertEquals(emptyList<Any>(), answer.read<List<Any>>("$.loans"))
        assertEquals(emptyList<Any>(), answer.read<List<Any>>("$.log"))
        assertFalse(answer.read<Boolean>("$.logTruncated"))
    }

    @Test
    fun `TC-ASO-085-06 no PDF, no parameter`() {
        val org = Org()
        org.board(query = "?format=pdf").code(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("format"))
        org.board(query = "?foo=1").code(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-ASO-085-07 permission, gate and tenant`() {
        val org = Org()
        org.live(daysAgo = 40)
        forbidden(org.board(org.person(AsoPermissions.MEMBER_READ)), read)
        val other = Org()
        assertEquals(
            0,
            other
                .board()
                .ok()
                .read<List<Any>>("$.loans")
                .size,
        )
        assertEquals(
            1,
            org
                .board()
                .ok()
                .read<List<Any>>("$.loans")
                .size,
        )
        val plain = Org(enabled = false)
        plain.board(plain.person(read)).code(409, "ASO_NOT_ENABLED")
        client().get("$base/board-report").code(401, "AUTH_UNAUTHENTICATED")
    }

    // ---- UC-ASO-087 -------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-087-01 the log by subject`() {
        val org = Org()
        val loan = UUID.randomUUID().toString()
        org.row("association_loan.quote", subject = loan, ago = "'3 hours'", detail = """{"folio":"SC-$NUM_YEAR-000001"}""")
        org.row("association_loan.receive", subject = loan, ago = "'2 hours'")
        org.row("association_loan.quote", subject = UUID.randomUUID().toString(), ago = "'1 hour'")
        org.row("association_lot.issue", type = "ASSOCIATION_LOT", subject = loan, ago = "'1 hour'")
        val answer = org.log(query = "?subjectType=ASSOCIATION_LOAN&subjectId=$loan").ok()
        val items = answer.read<List<Map<String, Any>>>("$.items")
        assertEquals(listOf("association_loan.receive", "association_loan.quote"), items.map { it["event"] })
        assertEquals("SC-$NUM_YEAR-000001", (items[1]["detail"] as Map<*, *>)["folio"])
        assertTrue(items.all { it["subjectId"] == loan && it["subjectType"] == "ASSOCIATION_LOAN" })
        assertEquals(
            1,
            org
                .log(query = "?subjectType=ASSOCIATION_LOT")
                .ok()
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            4,
            org
                .log()
                .ok()
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-ASO-087-02 flagged rows`() {
        val org = Org()
        org.row("association_loan.reject", flag = true, ago = "'2 hours'")
        org.row("association_loan.update", flag = false, ago = "'1 hour'")
        org.row("association_exception.revoke", flag = true, ago = "'30 minutes'")
        assertEquals(
            listOf("association_exception.revoke", "association_loan.reject"),
            org
                .log(query = "?flagged=true")
                .ok()
                .read<List<Map<String, Any>>>("$.items")
                .map { it["event"] },
        )
        assertEquals(
            listOf("association_loan.update"),
            org
                .log(query = "?flagged=false")
                .ok()
                .read<List<Map<String, Any>>>("$.items")
                .map { it["event"] },
        )
        // The Board's rate agreement is one of the rows that is flagged (BR-ASO-032), written by its own service.
        val board = org.person(AsoPermissions.POLICY_UPDATE)
        board.client
            .post(
                "$base/rates",
                """{"band":"HASTA_100K","rateBps":1100,"effectiveOn":"$today","actReference":"Acta 1","reason":"Acuerdo de prueba"}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).created()
        val rate = org.log(query = "?subjectType=ASSOCIATION_RATE").ok().read<List<Map<String, Any>>>("$.items")
        assertEquals(1, rate.size)
        assertEquals(true, rate[0]["flagged"])
    }

    @Test
    fun `TC-ASO-087-03 default order, a tie and paging`() {
        val org = Org()
        org.exec(
            "INSERT INTO association_log (tenant_id, at, actor, event, subject_type, detail, flag) SELECT '${org.tenant}', " +
                "timestamptz '2026-01-01 10:00:00+00', '${UUID.randomUUID()}', 'association_member.update', 'ASSOCIATION_MEMBER', " +
                "jsonb_build_object('n', n), false FROM generate_series(1, 3) AS n",
        )
        org.row("association_loan.quote", ago = "'1 day'")
        val newest = org.log().ok().read<List<Map<String, Any>>>("$.items")
        assertEquals(4, newest.size)
        assertEquals("association_loan.quote", newest[0]["event"])
        val tied = newest.drop(1).map { it["id"] as String }
        assertEquals(tied.sortedDescending(), tied, "a tie breaks by id, the same direction")
        val oldest = org.log(query = "?sort=at").ok().read<List<Map<String, Any>>>("$.items")
        assertEquals(newest.map { it["id"] }.reversed(), oldest.map { it["id"] })
        val first = org.log(query = "?size=3").ok()
        assertTrue(first.read<Boolean>("$.page.hasNext"))
        assertNull(first.read<Map<String, Any>>("$.page")["total"])
        val second = org.log(query = "?size=3&page=2").ok()
        assertFalse(second.read<Boolean>("$.page.hasNext"))
        val ids =
            first.read<List<Map<String, Any>>>("$.items").map { it["id"] } + second.read<List<Map<String, Any>>>("$.items").map { it["id"] }
        assertEquals(newest.map { it["id"] }, ids, "no row repeated or skipped")
    }

    @Test
    fun `TC-ASO-087-04 invalid values`() {
        val org = Org()
        org.log(query = "?sort=event").code(400, "SORT_FIELD_INVALID").andExpect(jsonPath("$.params.field").value("event"))
        for (
        query in
        listOf(
            "?flagged=maybe",
            "?subjectId=x",
            "?subjectType=loan",
            "?subjectType=A&subjectType=B",
            "?foo=1",
            "?page=0",
        )
        ) {
            org.log(query = query).code(400, "QUERY_PARAM_INVALID")
        }
        org.log(query = "?size=201").code(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-ASO-087-05 permission, gate and tenant`() {
        val org = Org()
        org.row("association_loan.quote")
        forbidden(org.log(org.person(AsoPermissions.LOT_READ)), read)
        val other = Org()
        other.row("association_member.update", type = "ASSOCIATION_MEMBER")
        assertEquals(
            listOf("association_loan.quote"),
            org
                .log()
                .ok()
                .read<List<Map<String, Any>>>("$.items")
                .map { it["event"] },
        )
        assertEquals(
            listOf("association_member.update"),
            other
                .log()
                .ok()
                .read<List<Map<String, Any>>>("$.items")
                .map { it["event"] },
        )
        val plain = Org(enabled = false)
        plain.log(plain.person(read)).code(409, "ASO_NOT_ENABLED")
        client().get("$base/log").code(401, "AUTH_UNAUTHENTICATED")
    }

    @Test
    fun `TC-ASO-087-07 each row names its actor and numbers its subject (BR-AUD-005)`() {
        val org = Org()
        val member = org.member()
        val loan = org.live(daysAgo = 75, member = member)
        org.record(loan, org.operator, loan.plan[0].payment, paidOn = today.minusDays(5))
        org
            .person(AsoPermissions.SAVING_CREATE)
            .client
            .post(
                "$base/members/${member.id}/savings/movements",
                """{"kind":"DEPOSITO","channel":"CAJA","date":"${today.minusDays(
                    5,
                )}","reference":"Mov","ordinary":1000,"extraordinary":0}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).created()
        val items = org.log(query = "?size=200").ok().read<List<Map<String, Any?>>>("$.items")
        assertTrue(items.isNotEmpty())
        for (item in items) {
            @Suppress("UNCHECKED_CAST")
            val actor = item["actor"] as Map<String, Any?>?
            if (item["actorId"] == null) {
                assertNull(actor, "a row no user made has no actor")
            } else {
                assertEquals(item["actorId"], actor?.get("id"))
                assertNotNull(actor?.get("name"), "the name comes with the id")
            }
        }
        val loans = items.filter { it["subjectType"] == "ASSOCIATION_LOAN" }
        assertTrue(loans.isNotEmpty(), "the payment's row names its loan")
        loans.forEach { assertTrue((it["subjectNumber"] as String).startsWith("SC-"), "a loan row carries the loan's folio") }
        val savings = items.filter { it["subjectType"] == "ASSOCIATION_SAVING" }
        assertTrue(savings.isNotEmpty(), "the saving's row names its movement")
        savings.forEach { assertTrue((it["subjectNumber"] as String).startsWith("AH-"), "a saving row carries the movement's number") }
        items
            .filter { it["subjectType"] !in setOf("ASSOCIATION_LOAN", "ASSOCIATION_SAVING", "ASSOCIATION_MEMBER", "ASSOCIATION_LOT") }
            .forEach { assertNull(it["subjectNumber"], "a subject with no number has none") }
    }

    @Test
    fun `TC-ASO-087-08 an actor of another company is never named (BR-AUD-005, tenant isolation)`() {
        val org = Org()
        val other = Org()
        val stranger: String = other.operator.id
        org.exec(
            "INSERT INTO association_log (tenant_id, at, actor, event, subject_type, subject_id, detail, flag) VALUES ('${org.tenant}', " +
                "now(), '$stranger', 'association_loan.update', 'ASSOCIATION_LOAN', NULL, '{}'::jsonb, false)",
        )
        val item =
            org
                .log(query = "?size=10")
                .ok()
                .read<List<Map<String, Any?>>>("$.items")
                .single()

        @Suppress("UNCHECKED_CAST")
        val actor = item["actor"] as Map<String, Any?>
        assertEquals(stranger, actor["id"])
        assertNull(actor["name"], "another company's user has no name here")
    }

    @Test
    fun `TC-ASO-087-06 every write adds one row`() {
        val org = Org()
        val member = org.member()
        val loan = org.live(daysAgo = 75, member = member)
        org.record(loan, org.operator, loan.plan[0].payment, paidOn = today.minusDays(5))
        val saver = org.person(AsoPermissions.SAVING_CREATE)
        saver.client
            .post(
                "$base/members/${member.id}/savings/movements",
                """{"kind":"DEPOSITO","channel":"CAJA","date":"${today.minusDays(
                    5,
                )}","reference":"Mov","ordinary":1000,"extraordinary":0}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).created()
        org.settings("approval_limit = 10000000")
        org.askFor(loan, org.operator, 1_000)
        val events =
            org
                .log(query = "?size=200")
                .ok()
                .read<List<Map<String, Any>>>("$.items")
                .map { it["event"] }
        for (event in listOf(
            "association_payment.create",
            "association_saving.create",
            "association_exception.request",
            "association_disbursement.create",
        )) {
            assertEquals(1, events.count { it == event }, event)
        }
    }
}
