package com.bbacore.association.aso

import com.bbacore.platform.api.xlsx.XlsxCellValue
import com.bbacore.platform.api.xlsx.XlsxReader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * UC-ASO-060 (preview), 061 (issue), 062 (list), 063 (the file's link), 064 (send) and 075 (a lot) (T-ASOC S5 stage B; BR-ASO-024,
 * BR-ASO-028). The loans are the base's: `VIGENTE` after a real disbursement, their first instalment due about ten days ago.
 */
internal class AssociationLotApiTest : AssociationLotApiBase() {
    private val read = AsoPermissions.LOT_READ
    private val create = AsoPermissions.LOT_CREATE

    private fun Org.loans(count: Int) = List(count) { live() }

    /** An authorised exception for the loan's next instalment, of [amount] cents. */
    private fun Org.authorised(
        loan: Loan,
        amount: Long,
    ): String {
        settings("approval_limit = 10000000")
        val id = askFor(loan, operator, amount)
        decide(id, gerencia).ok()
        return id
    }

    // ---- UC-ASO-060 -------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-060-01 the month's rows, an exception applied`() {
        val org = Org()
        val a = org.live()
        val b = org.live()
        val c = org.live(daysAgo = 5)
        val d = org.live()
        org.authorised(b, 1_000)
        org.record(d, org.operator, d.amount, kind = "ABONO_CAPITAL")
        val month = monthOf(a)
        val answer = org.preview(month).ok()
        val rows = answer.read<List<Map<String, Any>>>("$.rows")
        assertEquals(setOf(a.id, b.id), rows.map { it["loanId"] }.toSet())
        assertEquals(listOf(a.member.name, b.member.name).sorted(), rows.map { it["memberName"] })
        val rowB = rows.single { it["loanId"] == b.id }
        assertEquals(1_000, rowB["expected"])
        assertEquals(a.plan[0].payment.toInt(), rowB["planned"])
        assertEquals(org.query("SELECT id FROM association_instalment_exception").single()["id"].toString(), rowB["exceptionId"])
        assertEquals(listOf("EXCEPTION_AUTHORISED"), rowB["warnings"])
        assertEquals(b.plan[0].interest.toInt(), rowB["interest"])
        assertEquals(b.amount.toInt(), rowB["opening"])
        assertEquals(1, rowB["instalment"])
        assertEquals((a.plan[0].payment + 1_000).toInt(), answer.read<Int>("$.expectedTotal"))
        assertEquals(2, answer.read<Int>("$.rowCount"))
        assertEquals(true, answer.read<Boolean>("$.canIssue"))
        assertNull(answer.read<Any?>("$.openLot"))
        // The later month holds the third loan only; the first two are set aside as the earlier ones.
        val later = org.preview(monthOf(c)).ok()
        assertEquals(listOf(c.id), later.read<List<Map<String, Any>>>("$.rows").map { it["loanId"] })
        assertEquals(setOf(a.id, b.id), later.read<List<Map<String, Any>>>("$.skipped").map { it["loanId"] }.toSet())
        // Nothing was written.
        assertEquals(0L, org.count("SELECT count(*) FROM association_lot"))
        assertEquals(0, org.logs("association_lot.issue").size)
        assertEquals(0, auditEvents(org.tenant, "association_lot.issue").size)
    }

    @Test
    fun `TC-ASO-060-02 what is set aside`() {
        val org = Org()
        val early = org.live()
        val held = org.live()
        val inactive = org.live()
        val arrears = org.live()
        val current = org.live(daysAgo = 5)
        val month = monthOf(current)
        // A loan whose first instalment fell due in an earlier month (untaken), one in another month's open lot, one of a member who left.
        org.lot(held, status = "ENVIADO", month = "2020-01")
        org.exec(
            "UPDATE association_member SET status = 'INACTIVO', left_on = '2026-01-01', version = version + 1 WHERE id = '${inactive.member.id}'",
        )
        // A loan in arrears: its first instalment paid short, so the second is next and falls due in the month.
        org.record(arrears, org.operator, 80_000, reason = "Descuento parcial")
        val answer = org.preview(month).ok()
        val skipped = answer.read<List<Map<String, Any>>>("$.skipped").associate { it["loanId"] as String to it["reason"] as String }
        assertEquals("EARLIER_MONTH", skipped[early.id])
        assertEquals("IN_OPEN_LOT", skipped[held.id])
        assertEquals("EARLIER_MONTH", skipped[inactive.id])
        val later =
            org.preview(monthOf(early)).ok().read<List<Map<String, Any>>>("$.skipped").associate {
                it["loanId"] as String to
                    it["reason"] as String
            }
        assertEquals("MEMBER_NOT_ACTIVE", later[inactive.id])
        assertEquals("IN_OPEN_LOT", later[held.id])
        // The loan with arrears is a row of its second instalment's month, with its warning and its arrears.
        val second =
            org
                .preview(
                    arrears.plan[1]
                        .dueOn
                        .toString()
                        .take(7),
                ).ok()
        val row = second.read<List<Map<String, Any>>>("$.rows").single { it["loanId"] == arrears.id }
        assertEquals(2, row["instalment"])
        assertEquals(listOf("ARREARS"), row["warnings"])
        assertEquals((arrears.plan[0].payment - 80_000).toInt(), row["arrears"])
    }

    @Test
    fun `TC-ASO-060-03 what blocks the issue`() {
        val org = Org()
        val a = org.live()
        val month = monthOf(a)
        val lot = org.issued(month)
        val blocked = org.preview(month).ok()
        assertEquals(lot, blocked.read<String>("$.openLot.id"))
        assertEquals("EMITIDO", blocked.read<String>("$.openLot.status"))
        assertEquals(false, blocked.read<Boolean>("$.canIssue"))
        // A pending exception due in the month.
        val other = Org()
        val loan = other.live()
        val exception = other.askFor(loan, other.operator, 600)
        val pending = other.preview(monthOf(loan)).ok()
        assertEquals(exception, pending.read<String>("$.pendingExceptions[0].id"))
        assertEquals(false, pending.read<Boolean>("$.canIssue"))
        // A month with no due loan.
        val empty = other.preview("2030-01").ok()
        assertEquals(0, empty.read<Int>("$.rowCount"))
        assertEquals(false, empty.read<Boolean>("$.canIssue"))
    }

    @Test
    fun `TC-ASO-060-04 the month parameter`() {
        val org = Org()
        fieldCode(org.lotOp.client.get("$lots/preview"), "month", "REQUIRED")
        fieldCode(org.lotOp.client.get("$lots/preview?month=2026-13"), "month", "INVALID_FORMAT")
        fieldCode(org.lotOp.client.get("$lots/preview?month=2026-1"), "month", "INVALID_FORMAT")
        fieldCode(org.lotOp.client.get("$lots/preview?month=1999-12"), "month", "OUT_OF_RANGE")
        org.lotOp.client
            .get("$lots/preview?month=2026-12&foo=1")
            .code(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-ASO-060-05 permission, gate and tenant`() {
        val org = Org()
        val loan = org.live()
        forbidden(org.preview(monthOf(loan), org.reader), read)
        Org(enabled = false).let { it.preview("2026-12").code(409, "ASO_NOT_ENABLED") }
        val other = Org()
        val answer = other.preview(monthOf(loan)).ok()
        assertEquals(0, answer.read<Int>("$.rowCount"))
        assertEquals(0, answer.read<List<Any>>("$.skipped").size)
    }

    // ---- UC-ASO-061 -------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-061-01 the lot and its file`() {
        val org = Org()
        val loans = org.loans(3)
        org.authorised(loans[1], 1_000)
        val month = monthOf(loans[0])
        val before = loans.map { org.loanRow(it) }
        val body = org.issueBody(month)
        val answer = org.issue(month, body = body).created()
        val prefix = "RH-" + month.take(4) + "-000001"
        assertEquals(prefix, answer.read<String>("$.number"))
        assertEquals("EMITIDO", answer.read<String>("$.status"))
        assertEquals(3, answer.read<Int>("$.rowCount"))
        val expected = loans[0].plan[0].payment + 1_000 + loans[2].plan[0].payment
        assertEquals(expected.toInt(), answer.read<Int>("$.expectedTotal"))
        val id = answer.read<String>("$.id")
        answer
            .andExpect(header().string("Location", "$lots/$id"))
            .andExpect(header().string("ETag", "\"1\""))
        val rows = answer.read<List<Map<String, Any>>>("$.rows")
        assertEquals(3, rows.size)
        assertEquals(loans.map { it.id }.toSet(), rows.map { it["loanId"] }.toSet())
        val file =
            org
                .query(
                    "SELECT f.part, f.purpose, f.status, f.owner_id::text AS owner FROM " +
                        "stored_file f JOIN association_lot l ON l.file_id = f.id " +
                        "WHERE l.id = ?::uuid",
                    id,
                ).single()
        assertEquals(mapOf("part" to "lote", "purpose" to "association-lot-file", "status" to "ATTACHED", "owner" to id), file)
        assertEquals(1, auditEvents(org.tenant, "association_lot.issue").size)
        assertEquals(1, org.logs("association_lot.issue").size)
        // The loans are as they were: the lot moves nothing until its return is applied.
        assertEquals(before, loans.map { org.loanRow(it) })
        assertEquals(0L, org.count("SELECT count(*) FROM association_loan_payment"))
    }

    @Test
    fun `TC-ASO-061-02 the XLSX`() {
        val org = Org()
        val loans = org.loans(3)
        val month = monthOf(loans[0])
        val id = org.issued(month)
        val link =
            org.lotReader.client
                .get("$lots/$id/file")
                .ok()
        val workbook = XlsxReader.read(fetch(link.read("$.url")))
        assertEquals("Descuentos", workbook.sheetName)

        fun text(
            row: Int,
            column: Int,
        ) = (workbook.rows[row - 1][column] as XlsxCellValue.Text).value
        assertEquals(AsoLotSheet.HEADERS, (0 until 10).map { text(5, it) })
        val data = workbook.rows.drop(5).filter { it.any { cell -> cell != XlsxCellValue.Empty } }
        assertEquals(3, data.size)
        for (row in data) {
            assertTrue(row[7] is XlsxCellValue.Number)
            assertTrue(row.getOrNull(8) == null || row[8] == XlsxCellValue.Empty)
            assertTrue(row.getOrNull(9) == null || row[9] == XlsxCellValue.Empty)
        }
        val asked = data.map { (it[7] as XlsxCellValue.Number).value.movePointRight(2).toLong() }
        assertEquals(loans.map { it.plan[0].payment }.sorted(), asked.sorted())
        val every =
            workbook.rows
                .flatten()
                .filterIsInstance<XlsxCellValue.Text>()
                .joinToString(" ") { it.value }
        assertFalse(every.contains("@"), "no e-mail")
        assertEquals(link.read<String>("$.fileName"), org.text("SELECT number FROM association_lot WHERE id = '$id'") + ".xlsx")
    }

    @Test
    fun `TC-ASO-061-03 one live lot per month`() {
        val org = Org()
        val loans = org.loans(2)
        val month = monthOf(loans[0])
        val first = org.issued(month)
        val number = org.text("SELECT number FROM association_lot WHERE id = '$first'")
        org
            .issue(month, body = """{"month":"$month","loans":[{"loanId":"${loans[0].id}","version":1,"instalment":1,"expected":1}]}""")
            .code(409, "ASO_LOT_OPEN_FOR_MONTH")
            .andExpect(jsonPath("$.params.number").value(number))
            .andExpect(jsonPath("$.params.status").value("EMITIDO"))
        // Cancelled, the month is free and the number goes on: a cancelled lot's number is never reused.
        org.requestCancel(first).ok()
        org.approveCancel(first).ok()
        val second = org.issue(month).created()
        assertEquals(number.dropLast(3) + "002", second.read<String>("$.number"))
        // Two concurrent issues leave one lot and one 409.
        val other = Org()
        val rival = other.loans(2)
        val rivalMonth = monthOf(rival[0])
        val body = other.issueBody(rivalMonth)
        val answers =
            List(2) { CompletableFuture.supplyAsync { other.issue(rivalMonth, body = body).andReturn().response } }.map { it.get() }
        assertEquals(listOf(201, 409), answers.map { it.status }.sorted(), answers.map { it.contentAsString }.toString())
        assertEquals(1L, other.count("SELECT count(*) FROM association_lot WHERE status = 'EMITIDO'"))
    }

    @Test
    fun `TC-ASO-061-04 pending exceptions`() {
        val org = Org()
        val a = org.live()
        val b = org.live()
        val month = monthOf(a)
        val body = org.issueBody(month)
        org.settings("approval_limit = 10000000")
        val exception = org.askFor(b, org.operator, 1_000)
        org
            .issue(month, body = body)
            .code(409, "ASO_LOT_PENDING_EXCEPTIONS")
            .andExpect(jsonPath("$.params.count").value(1))
            .andExpect(jsonPath("$.params.exceptionIds[0]").value(exception))
        org.decide(exception, org.gerencia).ok()
        // The old body asked the planned amount of the loan; the lot asks what the exception allows.
        org.issue(month, body = body).code(409, "ASO_LOT_LOANS_CHANGED")
        val lot = org.issue(month).created()
        val rows = lot.read<List<Map<String, Any>>>("$.rows")
        assertEquals(1_000, rows.single { it["loanId"] == b.id }["expected"])
        assertEquals(exception, rows.single { it["loanId"] == b.id }["exceptionId"])
    }

    @Test
    fun `TC-ASO-061-05 the loans changed since the preview`() {
        val org = Org()
        val a = org.live()
        val b = org.live()
        val month = monthOf(a)
        val body = org.issueBody(month)
        // The second loan took its instalment by a manual payment in between: it is not the loan the preview showed.
        org.record(b, org.operator, b.plan[0].payment)
        val answer = org.issue(month, body = body).code(409, "ASO_LOT_LOANS_CHANGED")
        answer.andExpect(jsonPath("$.params.loanIds[0]").value(b.id)).andExpect(jsonPath("$.params.count").value(1))
        assertEquals(0L, org.count("SELECT count(*) FROM association_lot"))
        assertEquals(0L, org.count("SELECT count(*) FROM stored_file WHERE purpose = 'association-lot-file' AND status = 'ATTACHED'"))
        // A loan that is not due in the month.
        val c = org.live(daysAgo = 5)
        val withExtra =
            org.issueBody(month).dropLast(2) +
                """,{"loanId":"${c.id}","version":${org.loanRow(c)["version"]},"instalment":1,"expected":100}]}"""
        org.issue(month, body = withExtra).code(409, "ASO_LOT_LOANS_CHANGED")
        assertEquals(0L, org.count("SELECT count(*) FROM association_lot"))
    }

    @Test
    fun `TC-ASO-061-06 body, key and idempotency`() {
        val org = Org()
        val loan = org.live()
        val month = monthOf(loan)
        val body = org.issueBody(month)
        org.lotOp.client
            .post(lots, "", key())
            .code(400, "MALFORMED_REQUEST")
        fieldCode(org.issue(month, body = """{"month":"$month"}"""), "loans", "REQUIRED")
        fieldCode(org.issue(month, body = """{"month":"$month","loans":[]}"""), "loans", "TOO_SHORT")
        val one = """{"loanId":"${loan.id}","version":1,"instalment":1,"expected":1}"""
        fieldCode(org.issue(month, body = """{"month":"$month","loans":[$one,$one]}"""), "loans[1].loanId", "NOT_UNIQUE")
        fieldCode(org.issue(month, body = """{"month":"$month","loans":[$one],"foo":1}"""), "foo", "UNKNOWN_FIELD")
        fieldCode(org.issue(month, body = """{"month":"2026-13","loans":[$one]}"""), "month", "INVALID_FORMAT")
        fieldCode(
            org.issue(month, body = """{"month":"$month","loans":[{"loanId":"${loan.id}","version":1,"instalment":1,"expected":-1}]}"""),
            "loans[0].expected",
            "OUT_OF_RANGE",
        )
        org.lotOp.client
            .post(lots, body, emptyMap())
            .expect(400)
        val key = UUID.randomUUID().toString()
        val first = org.issue(month, body = body, key = key).created()
        val again = org.issue(month, body = body, key = key).created()
        assertEquals(first.read<String>("$.id"), again.read<String>("$.id"))
        assertEquals(1L, org.count("SELECT count(*) FROM association_lot"))
        assertEquals(1, auditEvents(org.tenant, "association_lot.issue").size)
        org.issue(month, body = """{"month":"$month","loans":[$one]}""", key = key).code(422, "IDEMPOTENCY_KEY_REUSED")
    }

    @Test
    fun `TC-ASO-061-07 permission, gate and tenant`() {
        val org = Org()
        val loan = org.live()
        val month = monthOf(loan)
        forbidden(org.issue(month, by = org.lotReader), create)
        val one = """{"loanId":"${loan.id}","version":1,"instalment":1,"expected":1}"""
        Org(enabled = false).let { it.issue(month, body = """{"month":"$month","loans":[$one]}""").code(409, "ASO_NOT_ENABLED") }
        val other = Org()
        other.live()
        other
            .issue(month, body = """{"month":"$month","loans":[{"loanId":"${loan.id}","version":1,"instalment":1,"expected":1}]}""")
            .code(409, "ASO_LOT_LOANS_CHANGED")
    }

    // ---- UC-ASO-062 -------------------------------------------------------------------------------------------------------

    /** Four lots written as the owner (their making is UC-ASO-061's): 2026-10 and 2026-11 sent, 2026-12 cancelled then issued again. */
    private fun Org.fourLots(): List<String> =
        listOf(
            writeLot("2026-10", "ENVIADO", "RH-2026-000001"),
            writeLot("2026-11", "ENVIADO", "RH-2026-000002"),
            writeLot("2026-12", "ANULADO", "RH-2026-000003"),
            writeLot("2026-12", "EMITIDO", "RH-2026-000004"),
        )

    @Test
    fun `TC-ASO-062-01 the default order`() {
        val org = Org()
        val ids = org.fourLots()
        val answer =
            org.lotReader.client
                .get(lots)
                .ok()
        assertEquals(listOf(ids[3], ids[2], ids[1], ids[0]), answer.read<List<String>>("$.items[*].id"))
        assertEquals(4, answer.read<Int>("$.page.total"))
        assertFalse(answer.read<List<Boolean>>("$.items[*].cancelPending").any { it })
        assertTrue(answer.read<List<Map<String, Any>>>("$.items").none { it.containsKey("rows") || it.containsKey("returns") })
        // A lot with a request waiting is marked.
        val other = Org()
        val waiting = other.sent(monthOf(other.live()))
        other.requestCancel(waiting).ok()
        val marked =
            other.lotReader.client
                .get("$lots?status=ENVIADO")
                .ok()
        assertEquals(listOf(true), marked.read<List<Boolean>>("$.items[*].cancelPending"))
    }

    @Test
    fun `TC-ASO-062-02 filters`() {
        val org = Org()
        val ids = org.fourLots()

        fun ask(query: String) =
            org.lotReader.client
                .get("$lots?$query")
                .ok()
                .read<List<String>>("$.items[*].id")
        assertEquals(setOf(ids[2], ids[3]), ask("month=2026-12").toSet())
        assertEquals(setOf(ids[0], ids[1], ids[2]), ask("status=ENVIADO&status=ANULADO").toSet())
        assertEquals(listOf(ids[2]), ask("month=2026-12&status=ENVIADO&status=ANULADO"))
    }

    @Test
    fun `TC-ASO-062-03 sort, ties, invalid values`() {
        val org = Org()
        val ids = org.fourLots()
        val byStatus =
            org.lotReader.client
                .get("$lots?sort=status")
                .ok()
                .read<List<String>>("$.items[*].status")
        assertEquals(byStatus.sorted(), byStatus)
        org.lotReader.client
            .get("$lots?sort=-expectedTotal")
            .ok()
        // A tie on the month breaks by the unique id.
        assertEquals(
            listOf(ids[2], ids[3]).sorted(),
            org.lotReader.client
                .get("$lots?sort=month&month=2026-12")
                .ok()
                .read<List<String>>("$.items[*].id"),
        )
        org.lotReader.client
            .get("$lots?sort=name")
            .code(400, "SORT_FIELD_INVALID")
            .andExpect(jsonPath("$.params.field").value("name"))
        org.lotReader.client
            .get("$lots?status=OTRO")
            .code(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("status"))
        org.lotReader.client
            .get("$lots?month=2026-13")
            .code(400, "QUERY_PARAM_INVALID")
        org.lotReader.client
            .get("$lots?foo=1")
            .code(400, "QUERY_PARAM_INVALID")
        org.lotReader.client
            .get("$lots?size=201")
            .code(400, "PAGE_SIZE_INVALID")
        val page =
            org.lotReader.client
                .get("$lots?page=1&size=2")
                .ok()
        assertEquals(true, page.read<Boolean>("$.page.hasNext"))
        val tail =
            org.lotReader.client
                .get("$lots?page=2&size=2")
                .ok()
        assertEquals(false, tail.read<Boolean>("$.page.hasNext"))
        assertEquals(4, (page.read<List<String>>("$.items[*].id") + tail.read<List<String>>("$.items[*].id")).distinct().size)
    }

    @Test
    fun `TC-ASO-062-04 permission, gate and tenant`() {
        val org = Org()
        org.fourLots()
        forbidden(org.operator.client.get(lots), read)
        Org(enabled = false).let {
            it.lotReader.client
                .get(lots)
                .code(409, "ASO_NOT_ENABLED")
        }
        val other = Org()
        assertEquals(
            0,
            other.lotReader.client
                .get(lots)
                .ok()
                .read<List<Any>>("$.items")
                .size,
        )
    }

    // ---- UC-ASO-063 -------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-063-01 the link`() {
        val org = Org()
        val loan = org.live()
        val id = org.issued(monthOf(loan))
        val answer =
            org.lotReader.client
                .get("$lots/$id/file")
                .ok()
        val number = org.text("SELECT number FROM association_lot WHERE id = '$id'")
        assertEquals("$number.xlsx", answer.read<String>("$.fileName"))
        val workbook = XlsxReader.read(fetch(answer.read("$.url")))
        assertEquals("Descuentos", workbook.sheetName)
        assertEquals("Lote", (workbook.rows[4][0] as XlsxCellValue.Text).value)
        assertEquals(0, auditEvents(org.tenant, "association_lot.file").size)
        assertEquals(1L, org.count("SELECT count(*) FROM association_log WHERE subject_type = 'ASSOCIATION_LOT'"))
    }

    @Test
    fun `TC-ASO-063-02 every state`() {
        val org = Org()
        val loan = org.live()
        val month = monthOf(loan)
        val id = org.sent(month)
        val sentLink =
            org.lotReader.client
                .get("$lots/$id/file")
                .ok()
        val bytes = fetch(sentLink.read("$.url"))
        org.requestCancel(id).ok()
        org.approveCancel(id).ok()
        val cancelled =
            org.lotReader.client
                .get("$lots/$id/file")
                .ok()
        assertEquals(sha256(bytes), sha256(fetch(cancelled.read("$.url"))))
        val (applied, total) =
            Org().let { other ->
                val b = other.live()
                val ready = other.readyToApply(monthOf(b))
                other.apply(ready.first, ready.second).ok()
                other.lotReader.client
                    .get("$lots/${ready.first}/file")
                    .ok()
                    .read<String>("$.url") to ready.second
            }
        assertTrue(fetch(applied).isNotEmpty())
        assertTrue(total > 0)
    }

    @Test
    fun `TC-ASO-063-03 permission, gate and tenant`() {
        val org = Org()
        val loan = org.live()
        val id = org.issued(monthOf(loan))
        Org()
            .lotReader.client
            .get("$lots/$id/file")
            .code(404, "RESOURCE_NOT_FOUND")
        forbidden(org.operator.client.get("$lots/$id/file"), read)
        Org(enabled = false).let {
            it.lotReader.client
                .get("$lots/$id/file")
                .code(409, "ASO_NOT_ENABLED")
        }
    }

    // ---- UC-ASO-064 -------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-064-01 the sending`() {
        val org = Org()
        val loan = org.live()
        val id = org.issued(monthOf(loan))
        val rows = org.query("SELECT rows::text AS rows, file_id FROM association_lot WHERE id = ?::uuid", id).single()
        val answer = org.send(id, reference = "OFICIO-77").ok()
        assertEquals("ENVIADO", answer.read<String>("$.status"))
        assertEquals("OFICIO-77", answer.read<String>("$.sentReference"))
        assertEquals(2, answer.read<Int>("$.version"))
        answer.andExpect(header().string("ETag", "\"2\""))
        val row = org.query("SELECT rows::text AS rows, file_id, sent_by::text AS by FROM association_lot WHERE id = ?::uuid", id).single()
        assertEquals(rows["rows"], row["rows"])
        assertEquals(rows["file_id"], row["file_id"])
        assertEquals(org.lotOp.id, row["by"])
        assertEquals(1, auditEvents(org.tenant, "association_lot.send").size)
        assertEquals(1, org.logs("association_lot.send").size)
    }

    @Test
    fun `TC-ASO-064-02 not in the right state`() {
        val org = Org()
        val loan = org.live()
        val month = monthOf(loan)
        val sent = org.sent(month)
        org
            .send(
                sent,
            ).code(
                409,
                "ASO_LOT_STATUS_INVALID",
            ).andExpect(jsonPath("$.params.status").value("ENVIADO"))
            .andExpect(jsonPath("$.params.action").value("SEND"))
        org.requestCancel(sent).ok()
        org.approveCancel(sent).ok()
        org.send(sent).code(409, "ASO_LOT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("ANULADO"))
        val waiting = org.issued(month)
        org.requestCancel(waiting).ok()
        org
            .send(waiting)
            .code(409, "ASO_LOT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("CANCEL_PENDING"))
            .andExpect(jsonPath("$.params.action").value("SEND"))
        assertEquals("EMITIDO", org.lotStatus(waiting))
        val other = Org()
        val b = other.live()
        val applied = other.readyToApply(monthOf(b))
        other.apply(applied.first, applied.second).ok()
        other.send(applied.first).code(409, "ASO_LOT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("APLICADO"))
    }

    @Test
    fun `TC-ASO-064-03 body and version`() {
        val org = Org()
        val loan = org.live()
        val id = org.issued(monthOf(loan))
        org.lotOp.client
            .post("$lots/$id/send", org.sendBody(), emptyMap())
            .code(428, "VERSION_REQUIRED")
        org.send(id, version = 99).code(412, "VERSION_CONFLICT")

        fun body(text: String) = org.lotOp.client.post("$lots/$id/send", text, etag(1))
        fieldCode(body("{}"), "reference", "REQUIRED")
        fieldCode(body("""{"reference":"${"x".repeat(81)}"}"""), "reference", "TOO_LONG")
        fieldCode(body("""{"reference":"uno\ndos"}"""), "reference", "INVALID_FORMAT")
        fieldCode(body("""{"reference":"OF-1","foo":1}"""), "foo", "UNKNOWN_FIELD")
        assertEquals("EMITIDO", org.lotStatus(id))
    }

    @Test
    fun `TC-ASO-064-04 permission, gate and tenant`() {
        val org = Org()
        val loan = org.live()
        val id = org.issued(monthOf(loan))
        forbidden(org.send(id, by = org.lotReader), create)
        Org(enabled = false).let {
            it.lotOp.client
                .post("$lots/$id/send", it.sendBody(), etag(1))
                .code(409, "ASO_NOT_ENABLED")
        }
        val other = Org()
        other.lotOp.client
            .post("$lots/$id/send", other.sendBody(), etag(1))
            .code(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-ASO-075 -------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-075-01 an issued lot`() {
        val org = Org()
        val loans = org.loans(2)
        val id = org.issued(monthOf(loans[0]))
        val answer = org.lot(id).ok()
        assertEquals(2, answer.read<List<Any>>("$.rows").size)
        assertEquals(0, answer.read<List<Any>>("$.returns").size)
        assertNull(answer.read<Any?>("$.cancel"))
        assertEquals(
            listOf("association_lot.issue"),
            answer.read<List<String>>("$.history[*].action").ifEmpty {
                answer.read("$.history[*].event")
            },
        )
        assertEquals(
            listOf(true),
            answer.read<List<String?>>("$.history[*].actor.name").map { it != null },
            "UX-6: events name their actor",
        )
        answer.andExpect(header().string("ETag", "\"${answer.read<Int>("$.version")}\""))
        val row = answer.read<List<Map<String, Any>>>("$.rows").first()
        assertEquals(
            setOf(
                "loanId",
                "loanNumber",
                "loanVersion",
                "memberCode",
                "memberName",
                "product",
                "instalment",
                "dueOn",
                "planned",
                "expected",
                "exceptionId",
                "opening",
                "interest",
                "arrears",
                "warnings",
            ),
            row.keys,
        )
    }

    @Test
    fun `TC-ASO-075-02 a sent lot with two returns`() {
        val org = Org()
        val loans = org.loans(2)
        val id = org.sent(monthOf(loans[0]))
        val broken = org.sendFile(id, org.returnBytes(id) { it.set("B6", "OTRO") })
        org.confirm(id, org.confirmBody(broken, 1)).code(422, "ASO_LOT_RETURN_INVALID")
        val (returnId, _) = org.returned(id)
        val answer = org.lot(id).ok()
        val returns = answer.read<List<Map<String, Any>>>("$.returns")
        assertEquals(2, returns.size)
        assertEquals(false, returns[0]["clean"])
        assertEquals(1, (returns[0]["errors"] as List<*>).size)
        assertEquals(true, returns[1]["clean"])
        assertEquals(true, returns[1]["last"])
        assertEquals(returnId, returns[1]["id"])
        assertEquals("OFICIO-1", answer.read<String>("$.sentReference"))
        assertEquals(org.lotOp.id, org.query("SELECT sent_by::text AS by FROM association_lot WHERE id = ?::uuid", id).single()["by"])
    }

    @Test
    fun `TC-ASO-075-03 an applied lot`() {
        val org = Org()
        val loans = org.loans(2)
        val id = org.sent(monthOf(loans[0]))
        val zero = loans[1]
        val (_, total) = org.returned(id, mapOf(zero.number to Deducted(0, "Sin descuento en la planilla")))
        org.apply(id, total).ok()
        val answer = org.lot(id).ok()
        assertEquals("APLICADO", answer.read<String>("$.status"))
        val payments = answer.read<List<Map<String, Any>>>("$.payments")
        assertEquals(2, payments.size)
        assertTrue(payments.all { it["status"] == "REGISTRADO" })
        val none = payments.single { it["loanNumber"] == zero.number }
        assertEquals(0, none["amount"])
        assertEquals("Sin descuento en la planilla", none["reason"])
        assertEquals(org.lotOp.id, answer.read<String>("$.appliedBy"))
        assertEquals(
            org.query("SELECT applied_return_id::text AS r FROM association_lot WHERE id = ?::uuid", id).single()["r"],
            answer.read<String>("$.appliedReturnId"),
        )
        assertFalse(answer.read<Any?>("$.appliedAt") == null)
    }

    @Test
    fun `TC-ASO-075-04 a lot with a cancellation waiting, and a cancelled one`() {
        val org = Org()
        val loan = org.live()
        val month = monthOf(loan)
        val id = org.sent(month)
        org.requestCancel(id, reason = "Mes emitido por error").ok()
        val waiting = org.lot(id).ok()
        assertEquals(true, waiting.read<Boolean>("$.cancelPending"))
        assertEquals("Mes emitido por error", waiting.read<String>("$.cancel.reason"))
        assertEquals(org.canceller.id, waiting.read<String>("$.cancel.requestedBy"))
        assertEquals("OPEN", waiting.read<String>("$.cancel.status"))
        org.approveCancel(id).ok()
        val done = org.lot(id).ok()
        assertEquals("ANULADO", done.read<String>("$.status"))
        assertEquals(org.approver.id, done.read<String>("$.cancel.cancelledBy"))
        assertEquals("APPROVED", done.read<String>("$.cancel.status"))
        assertFalse(done.read<Any?>("$.cancel.cancelledAt") == null)
    }

    @Test
    fun `TC-ASO-075-05 permission, gate and tenant`() {
        val org = Org()
        val loan = org.live()
        val id = org.issued(monthOf(loan))
        Org()
            .lotReader.client
            .get("$lots/$id")
            .code(404, "RESOURCE_NOT_FOUND")
        forbidden(org.operator.client.get("$lots/$id"), read)
        Org(enabled = false).let {
            it.lotReader.client
                .get("$lots/$id")
                .code(409, "ASO_NOT_ENABLED")
        }
        org.lotReader.client
            .get("$lots/${UUID.randomUUID()}")
            .code(404, "RESOURCE_NOT_FOUND")
    }
}
