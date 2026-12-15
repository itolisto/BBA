package com.bbacore.reporting.rep

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * UC-REP-010..013 and UC-REP-023 without a round (slice 18c stage 2): the year's list, a version's page and CSV, a draft's creation,
 * its lines and its discard. The cases that need an approved version or a version in approval are in [BudgetRoundApiTest].
 */
class BudgetApiTest : BudgetApiBase() {
    @Test
    fun `TC-REP-010-03 sort, parameters, permission`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val first = c.create(u)
        u.client.discard(first, 1).ok()
        val second = c.create(u)

        val default = u.client.get(PATH).ok()
        assertEquals(listOf(2, 1), default.read<List<Int>>("$.items[*].number"), "-number by default")
        assertEquals(listOf(second.toString(), first.toString()), default.read<List<String>>("$.items[*].id"))
        assertEquals(YEAR, default.read<Int>("$.year"), "the current year when absent")
        assertNull(default.read<Any?>("$.inForce"))
        assertNull(default.read<Any?>("$.original"))
        assertNull(default.read<Any?>("$.account"))
        assertEquals(listOf("BORRADOR", "DESCARTADA"), default.read<List<String>>("$.items[*].status"))
        assertEquals(u.id.toString(), default.read<String>("$.items[0].createdBy.id"))
        assertEquals(0, default.read<Int>("$.items[0].lineCount"))
        assertEquals(
            listOf(1, 2),
            u.client
                .get(PATH, "sort" to "number")
                .ok()
                .read<List<Int>>("$.items[*].number"),
        )
        u.client
            .get(PATH, "sort" to "status")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("SORT_FIELD_INVALID"))
        u.client
            .get(PATH, "year" to "x")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
            .andExpect(jsonPath("$.params.param").value("year"))
        u.client
            .get(PATH, "foo" to "1")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
        u.client
            .get(PATH, "accountId" to "nope")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
        assertEquals(
            0,
            u.client
                .get(PATH, "year" to "2027")
                .ok()
                .read<List<Any>>("$.items")
                .size,
            "another year's list",
        )
        c
            .person("budget.prepare")
            .client
            .get(PATH)
            .andExpect(status().isForbidden)
    }

    @Test
    fun `TC-REP-010-04 tenant isolation`() {
        val a = Company()
        val b = Company()
        val ua = a.person("budget.read", "budget.prepare")
        a.draft(ua, SALES to 120_000)
        val ub = b.person("budget.read")

        val list = ub.client.get(PATH, "accountId" to a.account(SALES).toString()).ok()
        assertEquals(0, list.read<List<Any>>("$.items").size, "A's versions are not B's")
        assertNull(list.read<Any?>("$.account.inForce"), "A's account answers no figure")
        assertNull(list.read<Any?>("$.account.original"))
    }

    @Test
    fun `TC-REP-011-03 CSV of a draft`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val id = c.draft(u, SALES to 120_001, SALARIES to 60_000)

        val response =
            u.client
                .getWith("$PATH/$id", mapOf("Accept" to "text/csv"))
                .andExpect(status().isOk)
                .andReturn()
                .response
        val bytes = response.contentAsByteArray
        assertEquals(listOf(0xEF, 0xBB, 0xBF), bytes.take(3).map { it.toInt() and 0xFF }, "byte order mark")
        val lines = String(bytes, Charsets.UTF_8).removePrefix("").trim().lines()
        assertTrue(lines[0].contains("Sección") && lines[0].contains("Dic"), lines[0])
        assertTrue(!lines[0].contains("Original anual"), "the original's column only when the version is not the original")
        assertEquals(3, lines.size, "a header and two lines")
        assertTrue(lines[1].contains(SALES) && lines[1].contains("1200.01") && lines[1].contains("100.00"), lines[1])
        assertTrue(lines[1].contains("100.01"), "December the rest: ${lines[1]}")
        assertTrue(lines[2].contains(SALARIES) && lines[2].contains("600.00"), "operating expenses after net sales: ${lines[2]}")
        val export = auditEvents(c.tenant, "report.export").single()
        assertTrue(export.after!!.contains(id.toString()) && export.after!!.contains("budget-version"), export.after)
    }

    @Test
    fun `TC-REP-011-04 tenant isolation and permission`() {
        val a = Company()
        val ua = a.person("budget.read", "budget.prepare")
        val id = a.draft(ua, SALES to 12_000)

        val page = ua.client.get("$PATH/$id").ok()
        page.andExpect(header().string("ETag", "\"2\""))
        assertEquals(1, page.read<List<Any>>("$.lines").size)
        assertEquals("NET_SALES", page.read<String>("$.lines[0].account.section"))
        assertEquals(emptyList<Any>(), page.read<List<Any>>("$.rounds"))
        assertNull(page.read<Any?>("$.lines[0].original"), "no approved version: no original")
        assertEquals(emptyList<Int>(), page.read<List<Int>>("$.closedMonths"))

        val b = Company()
        b
            .person("budget.read")
            .client
            .get("$PATH/$id")
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
        ua.client.get("$PATH/${UUID.randomUUID()}").andExpect(status().isNotFound)
        ua.client.get("$PATH/not-an-id").andExpect(status().isNotFound)
        a
            .person("budget.prepare")
            .client
            .get("$PATH/$id")
            .andExpect(status().isForbidden)
    }

    @Test
    fun `TC-REP-012-02 a first version starts empty`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")

        val created =
            u.client
                .create(YEAR)
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
        val id = created.read<String>("$.id")
        created.andExpect(header().string("Location", "$PATH/$id"))
        assertEquals(1, created.read<Int>("$.number"))
        assertEquals("BORRADOR", created.read<String>("$.status"))
        assertEquals(0, created.read<List<Any>>("$.lines").size)
        assertNull(created.read<Any?>("$.basedOn"))
        assertNull(created.read<Any?>("$.reason"))
        assertEquals(u.id.toString(), created.read<String>("$.createdBy.id"))
        val event = auditEvents(c.tenant, "budget_version.create").single()
        assertEquals(id, event.entityId.toString())
        assertTrue(event.after!!.contains("\"number\": 1") && event.after!!.contains("\"lineCount\": 0"), event.after)

        // A first version may carry a reason; one of 4 characters, 201, or a number is refused.
        val other = Company().person("budget.prepare")
        other.client
            .create(YEAR, "abcd")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("reason"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_SHORT"))
        other.client
            .create(YEAR, "x".repeat(201))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
        other.client
            .post(PATH, "{\"year\":\"2026\"}", mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("year"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        other.client.create(YEAR, "  Primer presupuesto  ").andExpect(status().isCreated).andExpect(
            jsonPath("$.reason").value("Primer presupuesto"),
        )
    }

    @Test
    fun `TC-REP-012-04 one version in the works`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val draft = c.create(u)

        u.client
            .create(YEAR)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_VERSION_OPEN"))
            .andExpect(jsonPath("$.params.versionId").value(draft.toString()))

        // Two creations of a free year at once: one 201, one 409 naming the other's draft.
        val v = c.person("budget.prepare")
        val pool = Executors.newFixedThreadPool(2)
        try {
            val answers =
                pool
                    .invokeAll(
                        listOf(u, v).map { who ->
                            Callable {
                                who.client
                                    .create(YEAR + 1)
                                    .andReturn()
                                    .response
                            }
                        },
                    ).map { it.get() }
            assertEquals(listOf(201, 409), answers.map { it.status }.sorted(), answers.map { it.contentAsString }.toString())
            val winner = answers.single { it.status == 201 }.contentAsString
            val loser = answers.single { it.status == 409 }.contentAsString
            assertTrue(
                loser.contains(
                    com.jayway.jsonpath.JsonPath
                        .read<String>(winner, "$.id"),
                ),
                loser,
            )
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun `TC-REP-012-05 the year`() {
        val c = Company()
        val u = c.person("budget.prepare")
        // V270 R-31: from the current year -3 to +5 (2023 to 2031 with the clock in 2026).
        listOf(2022, 2032).forEach { year ->
            u.client
                .create(year)
                .andExpect(status().isUnprocessableContent)
                .andExpect(jsonPath("$.code").value("REP_BUDGET_YEAR_INVALID"))
                .andExpect(jsonPath("$.params.year").value(year))
                .andExpect(jsonPath("$.params.min").value(2023))
                .andExpect(jsonPath("$.params.max").value(2031))
        }
        listOf(2023, 2025, 2027, 2031).forEach { year ->
            val version = created(u.client.create(year)).read<String>("$.id").let { UUID.fromString(it) }
            u.client.discard(version, c.version(version)).ok()
        }
        u.client
            .create(2027)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.year").value(2027))
        // The fiscal year is Guatemala's: on 31 December 2026 at 20:00 there (02:00 UTC on 1 January), 2026 is still current.
        clock.setTo(java.time.Instant.parse("2027-01-01T02:00:00Z"))
        c
            .person("budget.prepare")
            .client
            .create(YEAR)
            .andExpect(status().isCreated)
    }

    @Test
    fun `TC-REP-012-06 idempotency, permission, tenant`() {
        val a = Company()
        val u = a.person("budget.read", "budget.prepare")
        val key = UUID.randomUUID().toString()
        val first = u.client.create(YEAR, key = key).andExpect(status().isCreated)
        u.client
            .create(YEAR, key = key)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.id").value(first.read<String>("$.id")))
        u.client
            .create(YEAR + 1, key = key)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
        u.client
            .post(PATH, "{\"year\":2027}")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        a
            .person("budget.read", "budget.approve")
            .client
            .create(YEAR + 1)
            .andExpect(status().isForbidden)
        assertEquals(1, auditEvents(a.tenant, "budget_version.create").size, "the replay wrote nothing")

        // A's draft never blocks B.
        val b = Company()
        b
            .person("budget.prepare")
            .client
            .create(YEAR)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.number").value(1))
    }

    @Test
    fun `TC-REP-013-02 save the whole set`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val id = c.draft(u, SALES to 120_000, SALARIES to 24_000)
        val before = c.version(id)

        val months = listOf(1_000L, 1_000, 1_000, 1_000, 1_000, 1_000, 1_000, 1_000, 1_000, 1_000, 1_000, 19_000)
        val saved =
            u.client
                .put(
                    linesPath(id),
                    "{\"lines\":[${c.line(SALARIES, 30_000, months)},${c.line(COST, 100_007)}]}",
                    etag(before),
                ).ok()
                .andExpect(header().string("ETag", "\"${before + 1}\""))
        assertEquals(before + 1, saved.read<Number>("$.version").toLong())
        assertEquals(listOf(COST, SALARIES), saved.read<List<String>>("$.lines[*].account.code"), "cost of sales before expenses")
        assertEquals(listOf("COST_OF_SALES", "OPERATING_EXPENSES"), saved.read<List<String>>("$.lines[*].account.section"))
        assertEquals(List(11) { 8_333L } + 8_344L, saved.read<List<Number>>("$.lines[0].months").map { it.toLong() }, "December the rest")
        assertEquals(months, saved.read<List<Number>>("$.lines[1].months").map { it.toLong() })
        assertEquals(30_000L, saved.read<Number>("$.lines[1].annual").toLong())
        val event = auditEvents(c.tenant, "budget_version.update").last()
        assertTrue(
            event.after!!.contains("\"added\": 1") && event.after!!.contains("\"changed\": 1") && event.after!!.contains("\"removed\": 1"),
            event.after,
        )
        // The same set again: nothing added, changed or removed, the version still goes up.
        u.client
            .put(linesPath(id), "{\"lines\":[${c.line(SALARIES, 30_000, months)},${c.line(COST, 100_007)}]}", etag(before + 1))
            .ok()
        assertTrue(auditEvents(c.tenant, "budget_version.update").last().after!!.contains("\"changed\": 0"))
        // An empty set removes every line.
        u.client
            .put(linesPath(id), "{\"lines\":[]}", etag(before + 2))
            .ok()
            .andExpect(jsonPath("$.lines.length()").value(0))
    }

    @Test
    fun `TC-REP-013-11 the goal and the simulation saved with the lines`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val id = c.draft(u, SALES to 120_000)
        val lines = c.line(SALES, 120_000)

        fun put(extra: String) = u.client.put(linesPath(id), "{\"lines\":[$lines]$extra}", etag(c.version(id)))

        val saved = put(",\"goal\":250000000,\"simulation\":{\"year\":2027,\"rate\":500}").ok()
        assertEquals(250_000_000L, saved.read<Number>("$.goal").toLong())
        assertEquals(500, saved.read<Int>("$.simulation.rate"))
        val set = auditEvents(c.tenant, "budget_version.update").last().after!!
        assertTrue(set.contains("\"to\": 250000000") && set.contains("\"simulation\": \"SET\""), set)

        val kept = put("").ok()
        assertEquals(250_000_000L, kept.read<Number>("$.goal").toLong(), "absent keeps")
        assertEquals(2027, kept.read<Int>("$.simulation.year"))
        assertEquals(
            250_000_000L,
            u.client
                .get("$PATH/$id")
                .ok()
                .read<Number>("$.goal")
                .toLong(),
            "the page shows it too",
        )

        val cleared = put(",\"goal\":null,\"simulation\":null").ok()
        assertNull(cleared.read<Any?>("$.goal"))
        assertNull(cleared.read<Any?>("$.simulation"))
        val clearedEvent = auditEvents(c.tenant, "budget_version.update").last().after!!
        assertTrue(clearedEvent.contains("\"simulation\": \"CLEARED\"") && clearedEvent.contains("\"from\": 250000000"), clearedEvent)

        assertEquals(3_000_000_000_000L, put(",\"goal\":3000000000000").ok().read<Number>("$.goal").toLong())
        assertEquals(-3_000_000_000_000L, put(",\"goal\":-3000000000000").ok().read<Number>("$.goal").toLong())
        // 65 536 bytes of compact JSON are accepted; one more is refused.
        put(",\"simulation\":{\"x\":\"${"a".repeat(65_528)}\"}").ok()
        val before = c.version(id)
        put(",\"goal\":3000000000001")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.fieldErrors[0].field").value("goal"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
        put(",\"goal\":1.5")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("goal"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        put(",\"simulation\":{\"x\":\"${"a".repeat(65_529)}\"}")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("simulation"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
            .andExpect(jsonPath("$.fieldErrors[0].params.max").value(65_536))
        put(",\"simulation\":[1]")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("simulation"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        assertEquals(before, c.version(id), "a refused save changes nothing")
    }

    @Test
    fun `TC-REP-013-03 accounts refused`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        c.owner(
            "UPDATE account SET budgetable = true WHERE code = '$CASH'",
            "UPDATE account SET status = 'INACTIVE' WHERE code = '$OTHER_INCOME'",
        )
        val id = c.draft(u, SALES to 12_000)
        val notBudgetable = "612010102"
        val refusals = listOf(GROUP to "NOT_POSTING", notBudgetable to "NOT_BUDGETABLE", OTHER_INCOME to "INACTIVE")
        refusals.forEach { (code, reason) ->
            u.client
                .put(linesPath(id), "{\"lines\":[${c.line(SALES, 12_000)},${c.line(code, 1_200)}]}", etag(c.version(id)))
                .andExpect(status().isUnprocessableContent)
                .andExpect(jsonPath("$.code").value("REP_BUDGET_ACCOUNT_NOT_BUDGETABLE"))
                .andExpect(jsonPath("$.params.accountId").value(c.account(code).toString()))
                .andExpect(jsonPath("$.params.reason").value(reason))
        }
        u.client
            .put(linesPath(id), "{\"lines\":[{\"accountId\":\"${UUID.randomUUID()}\",\"annual\":100}]}", etag(c.version(id)))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("lines[0].accountId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        // Families 1 to 6 (V270 R-26): a budgetable asset account saves.
        u.client.put(linesPath(id), "{\"lines\":[${c.line(SALES, 12_000)},${c.line(CASH, 1_200)}]}", etag(c.version(id))).ok()
        // A line the draft already carries keeps its account made inactive and not budgetable since (BR-REP-014).
        c.owner("UPDATE account SET budgetable = false, status = 'INACTIVE' WHERE code = '$SALES'")
        u.client.put(linesPath(id), "{\"lines\":[${c.line(SALES, 24_000)}]}", etag(c.version(id))).ok()
    }

    @Test
    fun `TC-REP-013-04 amounts`() {
        val c = Company()
        val u = c.person("budget.prepare")
        val id = c.draft(u)
        val v = c.version(id)
        val eleven = List(11) { 100L }
        u.client
            .put(linesPath(id), "{\"lines\":[${c.line(SALES, 1_201, List(12) { 100L })}]}", etag(v))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_MONTHS_MISMATCH"))
            .andExpect(jsonPath("$.params.accountId").value(c.account(SALES).toString()))
            .andExpect(jsonPath("$.params.annual").value(1_201))
            .andExpect(jsonPath("$.params.sum").value(1_200))
        listOf(
            c.line(SALES, 400_000_000_000L) to ("lines[0].annual" to "OUT_OF_RANGE"),
            c.line(SALES, 360_000_000_000L - 1) to ("lines[0].annual" to "OUT_OF_RANGE"),
            c.line(SALES, 1_100, listOf(30_000_000_001L) + List(11) { 0L }) to ("lines[0].months[0]" to "OUT_OF_RANGE"),
            c.line(SALES, 1_100, eleven) to ("lines[0].months" to "INVALID_FORMAT"),
            "{\"accountId\":\"${c.account(SALES)}\"}" to ("lines[0].months" to "REQUIRED"),
        ).forEach { (line, error) ->
            u.client
                .put(linesPath(id), "{\"lines\":[$line]}", etag(v))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value(error.first))
                .andExpect(jsonPath("$.fieldErrors[0].code").value(error.second))
        }
        // Negative months and an annual amount are saved (V270 R-27), the annual their sum.
        u.client
            .put(
                linesPath(id),
                "{\"lines\":[${c.line(SALES, -1_200)},${c.line(SALES, 1_100, listOf(-100L) + List(11) { 110L })}]}",
                etag(v),
            ).andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_CELL_DUPLICATE"))
            .andExpect(jsonPath("$.params.accountId").value(c.account(SALES).toString()))
        u.client
            .put(linesPath(id), "{\"lines\":[${c.line(SALES, -1_200)}]}", etag(v))
            .ok()
        val saved = c.version(id)
        val many =
            (0..2000).joinToString(
                prefix = "{\"lines\":[",
                postfix = "]}",
            ) { "{\"accountId\":\"${UUID.randomUUID()}\",\"annual\":1}" }
        u.client
            .put(linesPath(id), many, etag(c.version(id)))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_TOO_MANY_LINES"))
            .andExpect(jsonPath("$.params.max").value(2000))
        u.client
            .put(linesPath(id), "{\"lines\":[${c.line(SALES, 100)}],\"x\":1}", etag(c.version(id)))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        assertEquals(saved, c.version(id), "nothing saved by the refused bodies")
    }

    @Test
    fun `TC-REP-013-05 who changes, and when`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val id = c.draft(u, SALES to 12_000)
        c
            .person("budget.prepare")
            .client
            .put(linesPath(id), "{\"lines\":[]}", etag(c.version(id)))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_NOT_DRAFT_CREATOR"))
        val past = c.pastDraft(u)
        u.client
            .put(linesPath(past), "{\"lines\":[${c.line(SALES, 1_200)}]}", etag(1))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_YEAR_INVALID"))
        u.client.discard(id, c.version(id)).ok()
        u.client
            .put(linesPath(id), "{\"lines\":[]}", etag(c.version(id)))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("DESCARTADA"))
        c
            .person("budget.read")
            .client
            .put(linesPath(id), "{\"lines\":[]}", etag(1))
            .andExpect(status().isForbidden)
    }

    @Test
    fun `TC-REP-013-08 concurrency and tenant`() {
        val c = Company()
        val u = c.person("budget.prepare")
        val id = c.draft(u, SALES to 12_000)
        u.client
            .put(linesPath(id), "{\"lines\":[]}", etag(1))
            .andExpect(status().isPreconditionFailed)
            .andExpect(jsonPath("$.params.current").value(2))
        u.client.put(linesPath(id), "{\"lines\":[]}").andExpect(status().isPreconditionRequired)
        val other = Company().person("budget.prepare")
        other.client.put(linesPath(id), "{\"lines\":[]}", etag(2)).andExpect(status().isNotFound)
    }

    @Test
    fun `TC-REP-023-01 the discard`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val v = c.person("budget.prepare")
        val w = c.person("budget.approve")
        val first = c.draft(u, SALES to 12_000)

        v.client
            .discard(first, c.version(first))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_NOT_DRAFT_CREATOR"))
        val discarded = u.client.discard(first, c.version(first)).ok()
        assertEquals("DESCARTADA", discarded.read<String>("$.status"))
        assertEquals(u.id, c.row(first, "discarded_by")["discarded_by"])
        assertEquals(1, discarded.read<List<Any>>("$.lines").size, "its lines stay")
        val event = auditEvents(c.tenant, "budget_version.discard").single()
        assertEquals(first, event.entityId)
        assertTrue(event.before!!.contains("BORRADOR") && event.after!!.contains("DESCARTADA"))

        // The year is free again; a holder of budget.approve discards another's draft; a past year's draft is discarded.
        val second = c.create(u)
        assertEquals(2, (c.row(second, "number")["number"] as Number).toInt())
        w.client.discard(second, c.version(second)).ok()
        assertEquals(w.id, c.row(second, "discarded_by")["discarded_by"])
        val past = c.pastDraft(u)
        u.client
            .discard(past, 1)
            .ok()
            .andExpect(jsonPath("$.status").value("DESCARTADA"))
    }

    @Test
    fun `TC-REP-023-02 refusals`() {
        val c = Company()
        val u = c.person("budget.prepare")
        val id = c.draft(u)
        c
            .person("budget.read")
            .client
            .discard(id, 1)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("budget.prepare"))
        u.client
            .discard(id, 7)
            .andExpect(status().isPreconditionFailed)
        u.client.discard(id, null).andExpect(status().isPreconditionRequired)
        Company()
            .person("budget.prepare")
            .client
            .discard(id, 1)
            .andExpect(status().isNotFound)
        u.client.discard(id, 1).ok()
        u.client
            .discard(id, 2)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_STATUS_INVALID"))
    }
}
