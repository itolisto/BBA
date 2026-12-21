package com.bbacore.association.aso

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * UC-ASO-080, UC-ASO-081 and UC-ASO-082 (T-ASOC S6 stage 1, ADR-0030; BR-ASO-029, BR-APR-007): the association's movements posted to the
 * ledger as one `DI` each, and voided back to the queue. The chart is the tests' own (`LedgerSeed.ownChart`): savings credit `21`, `31`
 * and `43`, interest `42`, the employer's receivable is `41102`, the loans' receivable `112` and the bank's ledger account `1110101`.
 */
internal class AssociationPostingApiTest : AssociationPostingApiBase() {
    private fun Org.ready(): Desk {
        defaults()
        return Desk(this)
    }

    // ---- UC-ASO-081 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-081-01 a payroll saving posts its three parts against the employer's receivable`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member(), ordinary = 30_000, extraordinary = 5_000, employer = 30_000)
        val answer = org.postIt(desk.poster, "SAVING", saving).ok().andExpect(header().exists("ETag"))
        assertEquals("POSTED", answer.at<String>("$.state"))
        assertEquals(65_000, answer.at<Int>("$.total"))
        val entry = org.entryOf("SAVING", saving)!!
        assertEquals(entry, answer.at<String>("$.entry.id"))
        val head =
            org
                .query(
                    "SELECT type, origin, reference, entry_date, status, total, document_purpose FROM journal_entry WHERE id = ?::uuid",
                    entry,
                ).single()
        assertEquals("DI", head["type"])
        assertEquals("ASSOCIATION", head["origin"])
        assertEquals("AS-${answer.at<String>("$.number")}", head["reference"])
        assertEquals(today.toString(), head["entry_date"].toString())
        assertEquals("POSTED", head["status"])
        assertEquals(65_000L, head["total"])
        assertEquals("MAIN", head["document_purpose"])
        assertEquals(
            mapOf(
                "21" to (0L to 30_000L),
                "31" to (0L to 5_000L),
                "43" to (0L to 30_000L),
                "41102" to (65_000L to 0L),
            ),
            org.linesOf(entry),
        )
        val row = org.query("SELECT posted_by::text AS by, posted_at, version FROM association_saving WHERE id = ?::uuid", saving).single()
        assertEquals(desk.poster.id, row["by"])
        assertNotNull(row["posted_at"])
        assertEquals(2L, row["version"])
        assertEquals("\"2\"", answer.andReturn().response.getHeader("ETag"))
        assertEquals(1, auditEvents(org.tenant, "association_entry.post").size)
        assertEquals(1, org.logs("association_entry.post").size)
    }

    @Test
    fun `TC-ASO-081-02 a deposit and a withdrawal mirror each other`() {
        val org = Org()
        val desk = org.ready()
        val member = org.member()
        val deposit = org.saving(member, "DEPOSITO", today.minusDays(10), ordinary = 100_000, extraordinary = 20_000)
        val withdrawal = org.saving(member, "RETIRO", today.minusDays(5), ordinary = -40_000)
        // No default for the counterpart of a deposit: the poster names it.
        fieldCode(org.postIt(desk.poster, "SAVING", deposit), "counterpartAccountId", "REQUIRED")
        val counterpart = org.postBody("counterpartAccountId" to org.acc("52"))
        org.postIt(desk.poster, "SAVING", deposit, counterpart).ok()
        org.postIt(desk.poster, "SAVING", withdrawal, counterpart).ok()
        assertEquals(
            mapOf("21" to (0L to 100_000L), "31" to (0L to 20_000L), "52" to (120_000L to 0L)),
            org.linesOf(org.entryOf("SAVING", deposit)!!),
        )
        assertEquals(
            mapOf("21" to (40_000L to 0L), "52" to (0L to 40_000L)),
            org.linesOf(org.entryOf("SAVING", withdrawal)!!),
        )
        // Every line is a positive amount on one side only, and each entry balances to the record's total.
        for ((id, total) in listOf(deposit to 120_000L, withdrawal to 40_000L)) {
            val lines = org.query("SELECT debit, credit FROM journal_entry_line WHERE entry_id = ?::uuid", org.entryOf("SAVING", id)!!)
            assertTrue(
                lines.all {
                    (it["debit"] as Long) >= 0 &&
                        (it["credit"] as Long) >= 0 &&
                        (it["debit"] as Long) * (it["credit"] as Long) == 0L
                },
            )
            assertTrue(lines.all { (it["debit"] as Long) + (it["credit"] as Long) > 0 })
            assertEquals(total, lines.sumOf { it["debit"] as Long })
            assertEquals(total, lines.sumOf { it["credit"] as Long })
        }
    }

    @Test
    fun `TC-ASO-081-03 a payment credits the loan's receivable and the interest`() {
        val org = Org()
        val desk = org.ready()
        val loan = org.live()
        val first = loan.plan[0]
        val payment = org.record(loan, org.operator, first.payment)
        val counterpart = org.postBody("counterpartAccountId" to org.acc("52"))
        val answer = org.postIt(desk.poster, "PAYMENT", payment, counterpart).ok()
        assertEquals(first.payment.toInt(), answer.at<Int>("$.total"))
        assertEquals(loan.number, answer.at<String>("$.loanNumber"))
        val lines = org.linesOf(org.entryOf("PAYMENT", payment)!!)
        assertEquals(0L to first.capital, lines.getValue("112"))
        assertEquals(0L to first.interest, lines.getValue("42"))
        assertEquals(first.payment to 0L, lines.getValue("52"))
        assertEquals(3, lines.size)
    }

    @Test
    fun `TC-ASO-081-04 the capital line is fixed and amounts, dates and the capital account are refused`() {
        val org = Org()
        val desk = org.ready()
        val loan = org.live()
        val payment = org.record(loan, org.operator, loan.plan[0].payment)
        for (field in listOf("capitalAccountId", "amount", "date", "capital")) {
            org
                .postIt(desk.poster, "PAYMENT", payment, """{"$field":"${org.acc("21")}","counterpartAccountId":"${org.acc("52")}"}""")
                .code(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[?(@.field == '$field')].code").value("UNKNOWN_FIELD"))
        }
        // The saving's own accounts do not belong to a payment, nor the interest account to a saving.
        org
            .postIt(desk.poster, "PAYMENT", payment, """{"ordinaryAccountId":"${org.acc("21")}"}""")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        val saving = org.saving(org.member())
        org.postIt(desk.poster, "SAVING", saving, """{"interestAccountId":"${org.acc("42")}"}""").code(400, "VALIDATION_FAILED")
        assertNull(org.entryOf("PAYMENT", payment))
        assertNull(org.entryOf("SAVING", saving))
    }

    @Test
    fun `TC-ASO-081-05 an applied lot is one entry with its capital per receivable account`() {
        val org = Org()
        val desk = org.ready()
        val (lot, loans, total) = org.appliedLot(2)
        val answer = org.postIt(desk.poster, "LOT", lot).ok()
        assertEquals(total.toInt(), answer.at<Int>("$.total"))
        val entry = org.entryOf("LOT", lot)!!
        val payments = org.query("SELECT capital, interest, entry_id FROM association_loan_payment WHERE lot_id = ?::uuid", lot)
        assertEquals(loans.size, payments.size)
        assertTrue(payments.all { it["entry_id"] == null })
        val lines = org.linesOf(entry)
        assertEquals(0L to payments.sumOf { it["capital"] as Long }, lines.getValue("112"))
        assertEquals(0L to payments.sumOf { it["interest"] as Long }, lines.getValue("42"))
        assertEquals(total to 0L, lines.getValue("41102"))
        assertEquals(
            "AS-${answer.at<String>("$.number")}",
            org.query("SELECT reference FROM journal_entry WHERE id = ?::uuid", entry).single()["reference"],
        )
        assertEquals(1, org.liveEntries("ASSOCIATION_LOT", lot))
    }

    @Test
    fun `TC-ASO-081-06 a lot's payment is not posted singly, and the queue and the close check do not count it`() {
        val org = Org()
        val desk = org.ready()
        val (lot, _, _) = org.appliedLot(2)
        val payment =
            org
                .query(
                    "SELECT id::text AS id FROM association_loan_payment WHERE lot_id = ?::uuid ORDER BY id",
                    lot,
                ).first()["id"] as String
        org
            .postIt(desk.poster, "PAYMENT", payment, org.postBody("counterpartAccountId" to org.acc("52")))
            .code(409, "ASO_NOT_POSTABLE")
            .andExpect(jsonPath("$.params.reason").value("FROM_LOT"))
        val kinds = org.queue(desk.reader).ok().at<List<String>>("$.items[*].kind")
        assertEquals(listOf("LOT"), kinds)
        assertEquals(1L, unposted(org))
    }

    @Test
    fun `TC-ASO-081-07 a second click and a replay leave one live entry`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member())
        val key = UUID.randomUUID().toString()
        val first = org.postIt(desk.poster, "SAVING", saving, key = key).ok()
        val replay = org.postIt(desk.poster, "SAVING", saving, key = key).ok()
        assertEquals(first.at<String>("$.entry.id"), replay.at<String>("$.entry.id"))
        org
            .postIt(desk.poster2, "SAVING", saving)
            .code(409, "ASO_ALREADY_POSTED")
            .andExpect(jsonPath("$.params.entry").value(first.at<String>("$.entry.number")))
        assertEquals(1, org.liveEntries("ASSOCIATION_SAVING", saving))
        assertEquals(1, auditEvents(org.tenant, "association_entry.post").size)
    }

    @Test
    fun `TC-ASO-081-07 two posters at once leave one live entry`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member())
        val answers =
            listOf(desk.poster, desk.poster2)
                .map { by ->
                    CompletableFuture.supplyAsync {
                        org
                            .postIt(by, "SAVING", saving)
                            .andReturn()
                            .response.status
                    }
                }.map { it.get() }
        assertEquals(listOf(200, 409), answers.sorted())
        assertEquals(1, org.liveEntries("ASSOCIATION_SAVING", saving))
    }

    @Test
    fun `TC-ASO-081-08 each account is checked`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member())
        // No default at all in a company without them: every account of the saving is required.
        val fresh = Org()
        val bare = fresh.saving(fresh.member())
        val answer = fresh.postIt(Desk(fresh).poster, "SAVING", bare).code(400, "VALIDATION_FAILED")
        for (field in listOf("ordinaryAccountId", "employerAccountId", "counterpartAccountId")) {
            answer.andExpect(jsonPath("$.fieldErrors[?(@.field == '$field')].code").value("REQUIRED"))
        }
        // The chart's group, an unknown account, an inactive one and the counterpart equal to a savings account.
        fieldCode(
            org.postIt(desk.poster, "SAVING", saving, org.postBody("ordinaryAccountId" to org.acc("111"))),
            "ordinaryAccountId",
            "NOT_ALLOWED_VALUE",
        )
        fieldCode(
            org.postIt(desk.poster, "SAVING", saving, org.postBody("ordinaryAccountId" to UUID.randomUUID().toString())),
            "ordinaryAccountId",
            "REFERENCE_NOT_FOUND",
        )
        org.exec("UPDATE account SET status = 'INACTIVE' WHERE tenant_id = '${org.tenant}' AND code = '51201'")
        fieldCode(
            org.postIt(desk.poster, "SAVING", saving, org.postBody("employerAccountId" to org.acc("51201"))),
            "employerAccountId",
            "REFERENCE_INACTIVE",
        )
        fieldCode(
            org.postIt(desk.poster, "SAVING", saving, org.postBody("counterpartAccountId" to org.acc("21"))),
            "counterpartAccountId",
            "NOT_ALLOWED_VALUE",
        )
        // A payment's interest account is never the loan's receivable.
        val loan = org.live()
        val payment = org.record(loan, org.operator, loan.plan[0].payment)
        fieldCode(
            org.postIt(
                desk.poster,
                "PAYMENT",
                payment,
                org.postBody(
                    "counterpartAccountId" to org.acc("52"),
                    "interestAccountId" to org.acc("112"),
                ),
            ),
            "interestAccountId",
            "NOT_ALLOWED_VALUE",
        )
        assertNull(org.entryOf("SAVING", saving))
    }

    /** The refusal of an account: `VALIDATION_FAILED` with `NOT_ALLOWED_VALUE` on [field] and `params.reason` [reason]. */
    private fun refused(
        reason: String,
        answer: org.springframework.test.web.servlet.ResultActions,
        field: String,
    ) = fieldCode(answer, field, "NOT_ALLOWED_VALUE")
        .andExpect(jsonPath("$.fieldErrors[?(@.field == '$field')].params.reason").value(reason))

    @Test
    fun `TC-ASO-081-18 a system role's account, a subledger group's account and a bank account's are refused, each with its reason`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member())
        val loan = org.live()
        val payment = org.record(loan, org.operator, loan.plan[0].payment)
        // A system role names 51201; the role SUPPLIERS names 44001 and its sibling 44002 sits in its group; 1110101 is the bank account's.
        val group = UUID.randomUUID()
        val ids = mapOf("44001" to UUID.randomUUID(), "44002" to UUID.randomUUID())
        org.exec(
            "INSERT INTO account (id, tenant_id, code, name, parent_id, role, status, origin) VALUES " +
                "('$group', '${org.tenant}', '44', 'Grupo propio', '${org.acc("4")}', 'GROUP', 'ACTIVE', 'OFFICIAL')",
        )
        org.exec(
            "INSERT INTO account (id, tenant_id, code, name, parent_id, role, status, origin) VALUES " +
                "('${ids.getValue("44001")}', '${org.tenant}', '44001', 'Proveedores', '$group', 'POSTING', 'ACTIVE', 'OFFICIAL'), " +
                "('${ids.getValue("44002")}', '${org.tenant}', '44002', 'Hermana propia', '$group', 'POSTING', 'ACTIVE', 'OFFICIAL')",
        )
        org.exec(
            "INSERT INTO system_account (tenant_id, role, account_id) VALUES " +
                "('${org.tenant}', 'VAT_DEBIT', '${org.acc("51201")}'), ('${org.tenant}', 'SUPPLIERS', '${ids.getValue("44001")}')",
        )
        val others = org.acc("52")
        refused(
            "SYSTEM_ROLE",
            org.postIt(desk.poster, "SAVING", saving, org.postBody("counterpartAccountId" to org.acc("51201"))),
            "counterpartAccountId",
        )
        refused(
            "SYSTEM_ROLE",
            org.postIt(
                desk.poster,
                "SAVING",
                saving,
                org.postBody(
                    "counterpartAccountId" to ids.getValue("44001").toString(),
                ),
            ),
            "counterpartAccountId",
        )
        refused(
            "SUBLEDGER",
            org.postIt(desk.poster, "SAVING", saving, org.postBody("counterpartAccountId" to ids.getValue("44002").toString())),
            "counterpartAccountId",
        )
        refused(
            "BANK_ACCOUNT",
            org.postIt(desk.poster, "SAVING", saving, org.postBody("counterpartAccountId" to org.acc("1110101"))),
            "counterpartAccountId",
        )
        // The same tests apply to a default the poster did not override (a role-named savings default), and to the interest account.
        org.exec("UPDATE association_account_default SET account_id = '${org.acc("51201")}' WHERE key = 'SAVINGS_ORDINARY'")
        refused(
            "SYSTEM_ROLE",
            org.postIt(desk.poster, "SAVING", saving, org.postBody("counterpartAccountId" to others)),
            "ordinaryAccountId",
        )
        refused(
            "SUBLEDGER",
            org.postIt(
                desk.poster,
                "PAYMENT",
                payment,
                org.postBody(
                    "counterpartAccountId" to others,
                    "interestAccountId" to ids.getValue("44002").toString(),
                ),
            ),
            "interestAccountId",
        )
        assertNull(org.entryOf("SAVING", saving))
        assertNull(org.entryOf("PAYMENT", payment))
        // The accounts the defaults name are none of these: the plain post still goes through.
        org.exec("UPDATE association_account_default SET account_id = '${org.acc("21")}' WHERE key = 'SAVINGS_ORDINARY'")
        org.postIt(desk.poster, "SAVING", saving, org.postBody("counterpartAccountId" to others)).ok()
    }

    @Test
    fun `TC-ASO-081-17 no loan's receivable is chosen as a counterpart, an interest or a savings account`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member())
        val loan = org.live()
        val payment = org.record(loan, org.operator, loan.plan[0].payment)
        val counterpart = org.acc("52")

        // The stored receivable of the disbursed loan (112), as the counterpart of a saving and as the interest account of a payment.
        refused(
            "LOAN_RECEIVABLE",
            org.postIt(desk.poster, "SAVING", saving, org.postBody("counterpartAccountId" to org.acc("112"))),
            "counterpartAccountId",
        )
        refused(
            "LOAN_RECEIVABLE",
            org.postIt(
                desk.poster,
                "SAVING",
                saving,
                org.postBody(
                    "ordinaryAccountId" to org.acc("112"),
                    "counterpartAccountId" to counterpart,
                ),
            ),
            "ordinaryAccountId",
        )
        refused(
            "LOAN_RECEIVABLE",
            org.postIt(
                desk.poster,
                "PAYMENT",
                payment,
                org.postBody(
                    "counterpartAccountId" to counterpart,
                    "interestAccountId" to org.acc("112"),
                ),
            ),
            "interestAccountId",
        )
        // The account a loan product is disbursed to by default is a receivable too, though no loan holds it yet.
        org.exec(
            "INSERT INTO association_account_default (tenant_id, key, account_id) VALUES ('${org.tenant}', 'LOAN_BONO14', '${org.acc(
                "51101",
            )}')",
        )
        refused(
            "LOAN_RECEIVABLE",
            org.postIt(desk.poster, "SAVING", saving, org.postBody("counterpartAccountId" to org.acc("51101"))),
            "counterpartAccountId",
        )
        assertNull(org.entryOf("SAVING", saving))
        assertNull(org.entryOf("PAYMENT", payment))
        // The book is untouched: the receivable is still the whole disbursement.
        assertEquals(loan.amount, org.balance("112"))
    }

    @Test
    fun `TC-ASO-081-09 the receivable's balance is the outstanding capital after posting, voiding and posting again`() {
        val org = Org()
        val desk = org.ready()
        val loan = org.live()
        val counterpart = org.postBody("counterpartAccountId" to org.acc("52"))
        val first = org.record(loan, org.operator, loan.plan[0].payment)
        org.postIt(desk.poster, "PAYMENT", first, counterpart).ok()
        assertEquals(loan.amount - loan.plan[0].capital, org.balance("112"))
        org.voidIt(desk.voider, "PAYMENT", first, org.versionOf("PAYMENT", first)).ok()
        assertEquals(loan.amount, org.balance("112"))
        org.postIt(desk.poster, "PAYMENT", first, counterpart).ok()
        assertEquals(loan.amount - loan.plan[0].capital, org.balance("112"))
        assertEquals(1, org.liveEntries("ASSOCIATION_PAYMENT", first))
        assertEquals(
            2,
            org.query("SELECT 1 FROM journal_entry WHERE document_type = 'ASSOCIATION_PAYMENT' AND document_id = ?::uuid", first).size,
        )
    }

    @Test
    fun `TC-ASO-081-11 a closed month is strict`() {
        val org = Org()
        val desk = org.ready()
        val date = today.minusDays(50)
        val saving = org.saving(org.member(), date = date)
        org.exec(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 " +
                "WHERE tenant_id = '${org.tenant}' AND year = ${date.year} AND month = ${date.monthValue}",
        )
        org
            .postIt(desk.poster, "SAVING", saving)
            .code(409, "JRN_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.month").value(date.monthValue))
        assertNull(org.entryOf("SAVING", saving))
        assertEquals(listOf(saving), org.queue(desk.reader, "?month=${date.toString().take(7)}").ok().at<List<String>>("$.items[*].id"))
        assertEquals(0, auditEvents(org.tenant, "association_entry.post").size)
    }

    @Test
    fun `TC-ASO-081-12 a posted record is not voided at its source`() {
        val org = Org()
        val desk = org.ready()
        val member = org.member()
        val saving = org.saving(member, date = today.minusDays(1))
        org.postIt(desk.poster, "SAVING", saving).ok()
        val loan = org.live()
        val payment = org.record(loan, org.operator, loan.plan[0].payment)
        org.postIt(desk.poster, "PAYMENT", payment, org.postBody("counterpartAccountId" to org.acc("52"))).ok()
        org
            .voidPayment(payment, org.accountant)
            .code(409, "ASO_PAYMENT_VOID_REFUSED")
            .andExpect(jsonPath("$.params.reason").value("POSTED"))
        val manager = org.person(AsoPermissions.SAVING_VOID, AsoPermissions.MEMBER_READ)
        manager.client
            .post("$base/savings/$saving/void", """{"reason":"Error"}""", mapOf("If-Match" to "\"${org.versionOf("SAVING", saving)}\""))
            .code(409, "ASO_SAVING_POSTED")
        // A lot's payment after the lot is posted.
        val (lot, _, _) = org.appliedLot(1)
        org.postIt(desk.poster, "LOT", lot).ok()
        val lotPayment =
            org
                .query(
                    "SELECT id::text AS id FROM association_loan_payment WHERE lot_id = ?::uuid",
                    lot,
                ).first()["id"] as String
        org
            .voidPayment(
                lotPayment,
                org.accountant,
            ).code(409, "ASO_PAYMENT_VOID_REFUSED")
            .andExpect(jsonPath("$.params.reason").value("FROM_LOT"))
    }

    @Test
    fun `TC-ASO-081-13 a lot whose parts do not add up to its total is refused`() {
        val org = Org()
        val desk = org.ready()
        val (lot, _, _) = org.appliedLot(1)
        org.execEach(
            "ALTER TABLE association_lot_return DISABLE TRIGGER association_lot_return_guard_tg",
            "UPDATE association_lot_return SET actual_total = actual_total + 1, payroll_entry_total = payroll_entry_total + 1 " +
                "WHERE lot_id = '$lot'",
            "ALTER TABLE association_lot_return ENABLE TRIGGER association_lot_return_guard_tg",
        )
        org.postIt(desk.poster, "LOT", lot).code(422, "ASO_POSTING_PARTS_MISMATCH").andExpect(jsonPath("$.params.expected").exists())
        assertNull(org.entryOf("LOT", lot))
    }

    @Test
    fun `TC-ASO-081-14 permission, gate, tenant and the shape of the request`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member())
        forbidden(org.postIt(desk.stranger, "SAVING", saving), post)
        forbidden(org.postIt(desk.voider, "SAVING", saving), post)
        forbidden(org.voidIt(desk.poster, "SAVING", saving, 1), void)
        forbidden(org.queue(desk.stranger), read)
        val other = Org()
        val otherDesk = other.ready()
        org.postIt(otherDesk.poster, "SAVING", saving).code(404, "RESOURCE_NOT_FOUND")
        org.postIt(desk.poster, "SAVING", UUID.randomUUID().toString()).code(404, "RESOURCE_NOT_FOUND")
        org.postIt(desk.poster, "WHATEVER", saving).code(404, "RESOURCE_NOT_FOUND")
        org.postIt(desk.poster, "SAVING", "not-a-uuid").code(404, "RESOURCE_NOT_FOUND")
        desk.poster.client
            .post("$postings/SAVING/$saving", "{}")
            .code(400, "VALIDATION_FAILED")
        val closed = Org(enabled = false)
        val closedDesk = Desk(closed)
        closed.postIt(closedDesk.poster, "SAVING", saving).code(409, "ASO_NOT_ENABLED")
        closed.queue(closedDesk.reader).code(409, "ASO_NOT_ENABLED")
        assertNull(org.entryOf("SAVING", saving))
    }

    // ---- UC-ASO-082 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-082-01 a void returns each kind to the queue`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member())
        val loan = org.live()
        val payment = org.record(loan, org.operator, loan.plan[0].payment)
        val (lot, _, _) = org.appliedLot(1)
        val counterpart = org.postBody("counterpartAccountId" to org.acc("52"))
        val movements = listOf(Triple("SAVING", saving, "{}"), Triple("PAYMENT", payment, counterpart), Triple("LOT", lot, "{}"))
        movements.forEach { (kind, id, body) -> org.postIt(desk.poster, kind, id, body).ok() }
        movements.forEach { (kind, id, _) ->
            val entry = org.entryOf(kind, id)!!
            val version = org.versionOf(kind, id)
            val answer = org.voidIt(desk.voider, kind, id, version).ok()
            assertEquals("UNPOSTED", answer.at<String>("$.state"))
            assertEquals("\"${version + 1}\"", answer.andReturn().response.getHeader("ETag"))
            assertNull(org.entryOf(kind, id))
            val row = org.query("SELECT posted_by, posted_at FROM ${table(kind)} WHERE id = ?::uuid", id).single()
            assertNull(row["posted_by"])
            assertNull(row["posted_at"])
            val original = org.query("SELECT status, reversed_by FROM journal_entry WHERE id = ?::uuid", entry).single()
            assertEquals("VOIDED", original["status"])
            assertNotNull(original["reversed_by"])
        }
        assertEquals(3, auditEvents(org.tenant, "association_entry.void").size)
        assertTrue(org.logs("association_entry.void").all { it["flag"] == true })
        assertEquals(
            3,
            org
                .queue(desk.reader)
                .ok()
                .at<List<String>>("$.items[*].id")
                .size,
        )
    }

    @Test
    fun `TC-ASO-082-02 the poster does not void, the administrator included`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member())
        org.postIt(desk.admin, "SAVING", saving).ok()
        org
            .voidIt(desk.admin, "SAVING", saving, org.versionOf("SAVING", saving))
            .code(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("ASSOCIATION_SAVING"))
        assertEquals(1, org.liveEntries("ASSOCIATION_SAVING", saving))
        org.voidIt(desk.voider, "SAVING", saving, org.versionOf("SAVING", saving)).ok()
        assertEquals(0, org.liveEntries("ASSOCIATION_SAVING", saving))
        // No bar between a movement's recorder and its poster: the one who recorded the payment posts it.
        val loan = org.live()
        val admin = org.person(AsoPermissions.PAYMENT_CREATE, read, post, void)
        val payment = org.record(loan, admin, loan.plan[0].payment)
        org.postIt(admin, "PAYMENT", payment, org.postBody("counterpartAccountId" to org.acc("52"))).ok()
    }

    @Test
    fun `TC-ASO-082-03 post again after a void`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member())
        val first = org.postIt(desk.poster, "SAVING", saving).ok().at<String>("$.entry.id")
        org.voidIt(desk.voider, "SAVING", saving, org.versionOf("SAVING", saving)).ok()
        val second = org.postIt(desk.poster2, "SAVING", saving, org.postBody("counterpartAccountId" to org.acc("52"))).ok()
        assertTrue(first != second.at<String>("$.entry.id"))
        assertEquals(1, org.liveEntries("ASSOCIATION_SAVING", saving))
        assertEquals(
            desk.poster2.id,
            org.query("SELECT posted_by::text AS by FROM association_saving WHERE id = ?::uuid", saving).single()["by"],
        )
    }

    @Test
    fun `TC-ASO-082-04 not posted, version, reason and header`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member())
        org.voidIt(desk.voider, "SAVING", saving, 1).code(409, "ASO_NOT_POSTED")
        org.postIt(desk.poster, "SAVING", saving).ok()
        org.voidIt(desk.voider, "SAVING", saving, 1).code(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(2))
        desk.voider.client
            .post("$postings/SAVING/$saving/void", """{"reason":"x"}""")
            .code(428, "VERSION_REQUIRED")
        desk.voider.client
            .post("$postings/SAVING/$saving/void", "{}", mapOf("If-Match" to "\"2\""))
            .code(400, "VALIDATION_FAILED")
        desk.voider.client
            .post("$postings/SAVING/$saving/void", """{"reason":"x","entryId":"y"}""", mapOf("If-Match" to "\"2\""))
            .code(400, "VALIDATION_FAILED")
        org.voidIt(desk.voider, "SAVING", saving, 2).ok()
        org.voidIt(desk.voider, "SAVING", saving, 3).code(409, "ASO_NOT_POSTED")
    }

    @Test
    fun `TC-ASO-082-06 the void's permission, gate and tenant`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member())
        org.postIt(desk.poster, "SAVING", saving).ok()
        val version = org.versionOf("SAVING", saving)
        forbidden(org.voidIt(desk.stranger, "SAVING", saving, version), void)
        forbidden(org.voidIt(desk.poster, "SAVING", saving, version), void)
        val other = Org()
        org.voidIt(Desk(other).voider, "SAVING", saving, version).code(404, "RESOURCE_NOT_FOUND")
        Org(enabled = false).let { closed -> closed.voidIt(Desk(closed).voider, "SAVING", saving, version).code(409, "ASO_NOT_ENABLED") }
        assertEquals(1, org.liveEntries("ASSOCIATION_SAVING", saving))
    }

    @Test
    fun `TC-ASO-082-08 the ledger's own void refuses the entry of a movement`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member())
        val entry = org.postIt(desk.poster, "SAVING", saving).ok().at<String>("$.entry.id")
        val version = org.query("SELECT version FROM journal_entry WHERE id = ?::uuid", entry).single()["version"] as Long
        org
            .person("journal.void", "journal.read")
            .client
            .post("/api/v1/journal-entries/$entry/void", """{"reason":"Error"}""", mapOf("If-Match" to "\"$version\""))
            .code(409, "JRN_ENTRY_BELONGS_TO_DOCUMENT")
        assertEquals(1, org.liveEntries("ASSOCIATION_SAVING", saving))
        assertEquals(entry, org.entryOf("SAVING", saving))
    }

    @Test
    fun `TC-ASO-082-05 a posting whose month has closed is not voided`() {
        val org = Org()
        val desk = org.ready()
        val date = today.minusDays(50)
        val saving = org.saving(org.member(), date = date)
        org.postIt(desk.poster, "SAVING", saving).ok()
        org.exec(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 " +
                "WHERE tenant_id = '${org.tenant}' AND year = ${date.year} AND month = ${date.monthValue}",
        )
        org.voidIt(desk.voider, "SAVING", saving, org.versionOf("SAVING", saving)).code(409, "JRN_PERIOD_CLOSED")
        assertEquals(1, org.liveEntries("ASSOCIATION_SAVING", saving))
        assertNotNull(org.entryOf("SAVING", saving))
    }

    // ---- UC-ASO-080 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-080-01 the queue holds the three kinds and never a lot's payments`() {
        val org = Org()
        val desk = org.ready()
        val saving = org.saving(org.member())
        val voided = org.saving(org.member())
        val nobody = UUID.randomUUID()
        org.exec(
            "UPDATE association_saving SET status = 'ANULADO', voided_by = '$nobody', voided_at = now(), " +
                "void_reason = 'Error', " +
                "updated_by = '$nobody', updated_at = now(), version = version + 1 WHERE id = '$voided'",
        )
        val loan = org.live()
        val payment = org.record(loan, org.operator, loan.plan[0].payment)
        val (lot, _, _) = org.appliedLot(2)
        val items = org.queue(desk.reader).ok().at<List<Map<String, Any?>>>("$.items")
        assertEquals(
            setOf("SAVING" to saving, "PAYMENT" to payment, "LOT" to lot),
            items
                .map {
                    (it["kind"] as String) to
                        (it["id"] as String)
                }.toSet(),
        )
        assertTrue(items.all { it["state"] == "UNPOSTED" && it["entry"] == null })
        val savingItem = items.single { it["kind"] == "SAVING" }
        assertEquals(3, (savingItem["lines"] as List<*>).size)
    }

    @Test
    fun `TC-ASO-080-02 posted movements, filters and the month`() {
        val org = Org()
        val desk = org.ready()
        val member = org.member()
        val posted = org.saving(member, date = today.minusDays(60))
        val open = org.saving(member, "DEPOSITO", today, ordinary = 1_000)
        org.postIt(desk.poster, "SAVING", posted).ok()
        val loan = org.live()
        val payment = org.record(loan, org.operator, loan.plan[0].payment)
        assertEquals(listOf(posted), org.queue(desk.reader, "?state=POSTED").ok().at<List<String>>("$.items[*].id"))
        val entry = org.queue(desk.reader, "?state=POSTED").ok().at<String>("$.items[0].entry.number")
        assertTrue(entry.startsWith("DI-"))
        assertEquals(
            setOf(open, payment),
            org
                .queue(desk.reader)
                .ok()
                .at<List<String>>("$.items[*].id")
                .toSet(),
        )
        assertEquals(listOf(payment), org.queue(desk.reader, "?kind=PAYMENT").ok().at<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(posted),
            org.queue(desk.reader, "?state=POSTED&month=${today.minusDays(60).toString().take(7)}").ok().at<List<String>>("$.items[*].id"),
        )
        // The posted movement carries its entry's own lines.
        val lines = org.queue(desk.reader, "?state=POSTED").ok().at<List<Map<String, Any?>>>("$.items[0].lines")
        assertEquals(setOf("21", "43", "41102"), lines.map { it["accountCode"] as String }.toSet())
    }

    @Test
    fun `TC-ASO-080-03 the default order, a tie and the pages`() {
        val org = Org()
        val desk = org.ready()
        val member = org.member()
        val ids = List(5) { org.saving(member, "DEPOSITO", today.minusDays(if (it < 3) 3 else 2L), ordinary = 1_000L * (it + 1)) }
        val all = org.queue(desk.reader).ok().at<List<Map<String, Any?>>>("$.items")
        assertEquals(5, all.size)
        assertEquals(all.map { it["date"] as String }, all.map { it["date"] as String }.sorted())
        val tied = all.filter { it["date"] == today.minusDays(3).toString() }.map { it["id"] as String }
        assertEquals(tied.sorted(), tied)
        assertEquals(ids.toSet(), all.map { it["id"] as String }.toSet())
        val descending = org.queue(desk.reader, "?sort=-total").ok().at<List<Int>>("$.items[*].total")
        assertEquals(listOf(5_000, 4_000, 3_000, 2_000, 1_000), descending)
        val seen = mutableListOf<String>()
        for (page in 1..3) {
            val answer = org.queue(desk.reader, "?size=2&page=$page").ok()
            seen += answer.at<List<String>>("$.items[*].id")
            assertEquals(page < 3, answer.at<Boolean>("$.page.hasNext"))
        }
        assertEquals(all.map { it["id"] as String }, seen)
        assertFalse(
            org
                .queue(desk.reader)
                .ok()
                .andReturn()
                .response.contentAsString
                .contains("\"total\":5,\"hasNext\""),
        )
    }

    @Test
    fun `TC-ASO-080-04 invalid values`() {
        val org = Org()
        val desk = org.ready()
        org.queue(desk.reader, "?sort=member").code(400, "SORT_FIELD_INVALID").andExpect(jsonPath("$.params.field").value("member"))
        for (query in listOf("?state=ALL", "?kind=X", "?month=2026-13", "?month=26-1", "?foo=1", "?state=POSTED&state=UNPOSTED")) {
            org.queue(desk.reader, query).code(400, "QUERY_PARAM_INVALID")
        }
        org.queue(desk.reader, "?size=201").code(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-ASO-080-05 each company sees its own movements`() {
        val org = Org()
        val desk = org.ready()
        val other = Org()
        val otherDesk = other.ready()
        val mine = org.saving(org.member())
        other.saving(other.member())
        forbidden(org.queue(desk.stranger), read)
        org.queue(Desk(Org(enabled = false)).reader).code(409, "ASO_NOT_ENABLED")
        assertEquals(listOf(mine), org.queue(desk.reader).ok().at<List<String>>("$.items[*].id"))
        assertEquals(
            1,
            other
                .queue(otherDesk.reader)
                .ok()
                .at<List<String>>("$.items[*].id")
                .size,
        )
    }

    @Test
    fun `TC-ASO-080-06 the proposed lines`() {
        val org = Org()
        val desk = org.ready()
        val member = org.member()
        val payroll = org.saving(member)
        val deposit = org.saving(member, "DEPOSITO", today.minusDays(1), ordinary = 1_000)
        val loan = org.live()
        val payment = org.record(loan, org.operator, loan.plan[0].payment)
        val items =
            org
                .queue(desk.reader)
                .ok()
                .at<List<Map<String, Any?>>>("$.items")
                .associateBy { it["id"] as String }

        @Suppress("UNCHECKED_CAST")
        fun counterpart(id: String) = (items.getValue(id)["lines"] as List<Map<String, Any?>>).single { it["role"] == "COUNTERPART" }
        assertEquals(org.acc("41102"), counterpart(payroll)["accountId"])
        assertNull(counterpart(deposit)["accountId"])
        assertNull(counterpart(payment)["accountId"])

        @Suppress("UNCHECKED_CAST")
        val capital = (items.getValue(payment)["lines"] as List<Map<String, Any?>>).single { it["role"] == "CAPITAL" }
        assertEquals(true, capital["fixed"])
        assertEquals(org.acc("112"), capital["accountId"])
        assertEquals(loan.plan[0].capital.toInt(), capital["amount"])
    }

    // ---- The close check ----------------------------------------------------------------------------------------------------

    private fun checks(
        org: Org,
        month: LocalDate,
    ): List<Map<String, Any?>> {
        val reader = org.person("period.read", read)
        val period =
            org
                .query(
                    "SELECT id::text AS id FROM accounting_period WHERE tenant_id = '${org.tenant}' AND year = ${month.year} AND month = ${month.monthValue}",
                ).single()["id"] as String
        return reader.client
            .get("/api/v1/periods/$period/checks")
            .ok()
            .at<List<Map<String, Any?>>>("$.items")
    }

    private fun unposted(org: Org): Long =
        checks(org, today).single { it["code"] == "ASO_MOVEMENTS_UNPOSTED" }["count"].let { (it as Number).toLong() }

    @Test
    fun `TC-ASO-081-20 the close counts each unposted movement once and stays in its tenant`() {
        val org = Org()
        val desk = org.ready()
        val member = org.member()
        org.saving(member)
        val posted = org.saving(member, "DEPOSITO", today, ordinary = 500)
        org.postIt(desk.poster, "SAVING", posted, org.postBody("counterpartAccountId" to org.acc("52"))).ok()
        val loan = org.live()
        org.record(loan, org.operator, loan.plan[0].payment)
        org.appliedLot(2)
        // A saving, a manual payment and a lot: three; the lot's two payments never singly; the posted saving not at all.
        assertEquals(3L, unposted(org))
        val check = checks(org, today).single { it["code"] == "ASO_MOVEMENTS_UNPOSTED" }
        assertEquals("ASSOCIATION_MOVEMENT", check["holder"])
        assertEquals(false, check["passed"])
        // Another company's movements are not counted.
        val other = Org()
        other.saving(other.member())
        assertEquals(3L, unposted(org))
        assertEquals(1L, unposted(other))
        // A company that is not an association lists no such check (ASTRA's close).
        val astra = Org(enabled = false)
        assertTrue(checks(astra, today).none { it["code"] == "ASO_MOVEMENTS_UNPOSTED" })
    }

    @Test
    fun `TC-ASO-081-22 the real close of a month waits for the association's movements, and only its own`() {
        val org = Org()
        val desk = org.ready()
        val date = today.minusDays(50)
        val member = org.member()
        val first = org.saving(member, "DEPOSITO", date, ordinary = 1_000)
        val second = org.saving(member, "DEPOSITO", date, ordinary = 2_000)
        // Another association's unposted movement of the same month does not hold this company's close.
        val other = Org()
        other.defaults()
        other.saving(other.member(), "DEPOSITO", date, ordinary = 500)
        // A company that is not an association closes the same month with no association line at all.
        val astra = Org(enabled = false)

        fun close(who: Org) =
            who
                .person("period.close")
                .client
                .post(
                    "/api/v1/periods/${periodOf(who, date)}/close",
                    null,
                    mapOf("If-Match" to "\"1\""),
                )
        close(org)
            .code(409, "PER_DOCUMENTS_PENDING")
            .andExpect(jsonPath("$.params.check").value("ASO_MOVEMENTS_UNPOSTED"))
            .andExpect(jsonPath("$.params.holder").value("ASSOCIATION_MOVEMENT"))
            .andExpect(jsonPath("$.params.count").value(2))
        val counterpart = org.postBody("counterpartAccountId" to org.acc("31"))
        org.postIt(desk.poster, "SAVING", first, counterpart).ok()
        close(org).code(409, "PER_DOCUMENTS_PENDING").andExpect(jsonPath("$.params.count").value(1))
        org.postIt(desk.poster, "SAVING", second, counterpart).ok()
        close(org).ok()
        close(astra).ok()
        assertTrue(checks(astra, date).none { it["code"] == "ASO_MOVEMENTS_UNPOSTED" })
        assertEquals(1L, checks(other, date).single { it["code"] == "ASO_MOVEMENTS_UNPOSTED" }["count"].let { (it as Number).toLong() })
    }

    private fun periodOf(
        org: Org,
        date: LocalDate,
    ): String =
        org
            .query(
                "SELECT id::text AS id FROM accounting_period WHERE tenant_id = '${org.tenant}' AND year = ${date.year} AND month = ${date.monthValue}",
            ).single()["id"] as String

    @Test
    fun `TC-ASO-081-21 a lot of nothing is not counted`() {
        val org = Org()
        val desk = org.ready()
        val loan = org.live()
        val id = org.sent(monthOf(loan))
        val what = mapOf(loan.number to Deducted(0, "Sin descuento en la planilla"))
        val (_, total) = org.returned(id, what)
        assertEquals(0L, total)
        org.apply(id, total).ok()
        assertEquals(0L, unposted(org))
        assertTrue(
            org
                .queue(desk.reader)
                .ok()
                .at<List<String>>("$.items[*].id")
                .isEmpty(),
        )
    }
}
