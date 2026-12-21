package com.bbacore.association.aso

import com.bbacore.platform.api.xlsx.MoneyCell
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-ASO-074 (the upload link) and 065 (HR's return: read cell by cell, kept, checked) (T-ASOC S5 stage B; BR-ASO-025, BR-ASO-026).
 * The store is the real one: a file is put through the link and read back.
 */
internal class AssociationLotReturnApiTest : AssociationLotApiBase() {
    private val create = AsoPermissions.LOT_CREATE

    private fun Org.loans(count: Int) = List(count) { live() }

    // ---- UC-ASO-074 -------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-074-01 the link`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        val version = org.lotVersion(id)
        val answer = org.ask(id, size = 48_210).created()
        val rows =
            org.query(
                "SELECT part, purpose, status, owner_id::text AS owner, created_by::text AS by, object_key, expires_at FROM stored_file WHERE purpose = 'association-lot-return'",
            )
        val row = rows.single()
        assertEquals("retorno", row["part"])
        assertEquals("PENDING", row["status"])
        assertEquals(id, row["owner"])
        assertEquals(org.lotOp.id, row["by"])
        assertTrue((row["object_key"] as String).startsWith("t/${org.tenant}/association-lot-return/$id/"))
        val expires = Instant.parse(answer.read<String>("$.expiresAt"))
        assertTrue(Duration.between(Instant.now(), expires).abs() < Duration.ofMinutes(16))
        assertTrue(Duration.between(Instant.now(), expires) > Duration.ofMinutes(13))
        val bytes = org.returnBytes(id)
        val sized = org.ask(id, size = bytes.size).created()
        assertEquals(200, put(sized.read("$.retorno.url"), bytes))
        assertEquals(0, auditEvents(org.tenant, "association_lot.return").size)
        assertEquals(0, org.logs("association_lot.return").size)
        assertEquals(version, org.lotVersion(id))
    }

    @Test
    fun `TC-ASO-074-02 types and sizes refused`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        for (type in listOf("text/csv", "application/pdf", "application/zip")) {
            org
                .ask(id, type = type)
                .code(422, "FILE_TYPE_NOT_ALLOWED")
                .andExpect(jsonPath("$.params.part").value("retorno"))
                .andExpect(jsonPath("$.params.allowed").exists())
        }
        org.ask(id, size = 12_000_001).code(422, "FILE_TOO_LARGE").andExpect(jsonPath("$.params.max").value(12_000_000))
        fieldCode(org.ask(id, size = 0), "size", "OUT_OF_RANGE")
        assertEquals(0L, org.count("SELECT count(*) FROM stored_file WHERE purpose = 'association-lot-return'"))
        org.ask(id, size = 12_000_000).created()
    }

    @Test
    fun `TC-ASO-074-03 a lot that cannot take it`() {
        val org = Org()
        val states = org.states()
        val before = org.count("SELECT count(*) FROM stored_file WHERE purpose = 'association-lot-return'")
        org.ask(states.issued).code(409, "ASO_LOT_NOT_SENT")
        for (lot in listOf(states.applied, states.cancelled)) {
            org.ask(lot).code(409, "ASO_LOT_STATUS_INVALID").andExpect(jsonPath("$.params.action").value("RETURN"))
        }
        org
            .ask(states.waiting)
            .code(409, "ASO_LOT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.action").value("RETURN"))
            .andExpect(jsonPath("$.params.reason").value("CANCEL_PENDING"))
            .andExpect(jsonPath("$.params.status").value("ENVIADO"))
        assertEquals(before, org.count("SELECT count(*) FROM stored_file WHERE purpose = 'association-lot-return'"))
    }

    @Test
    fun `TC-ASO-074-04 the body`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        val path = "$lots/$id/returns/upload"
        org.lotOp.client
            .post(path, "")
            .code(400, "MALFORMED_REQUEST")
        fieldCode(org.lotOp.client.post(path, """{"contentType":"$XLSX"}"""), "size", "REQUIRED")
        fieldCode(org.lotOp.client.post(path, """{"contentType":"$XLSX","size":"muchos"}"""), "size", "INVALID_FORMAT")
        fieldCode(org.lotOp.client.post(path, """{"contentType":"$XLSX","size":10,"foo":1}"""), "foo", "UNKNOWN_FIELD")
        assertEquals(0L, org.count("SELECT count(*) FROM stored_file WHERE purpose = 'association-lot-return'"))
    }

    @Test
    fun `TC-ASO-074-05 permission, gate and tenant`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        forbidden(org.ask(id, by = org.lotReader), create)
        Org(enabled = false).let { it.ask(id).code(409, "ASO_NOT_ENABLED") }
        Org().let { it.ask(id).code(404, "RESOURCE_NOT_FOUND") }
        assertEquals(0L, org.count("SELECT count(*) FROM stored_file WHERE purpose = 'association-lot-return'"))
    }

    // ---- UC-ASO-065 -------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-065-01 a clean return`() {
        val org = Org()
        val loans = org.loans(3)
        val id = org.sent(monthOf(loans[0]))
        val version = org.lotVersion(id)
        val short = loans[1]
        val what = mapOf(short.number to Deducted(short.plan[0].payment - 10_000, "Descuento parcial en planilla"))
        val bytes = org.returnBytes(id, what)
        val upload = org.sendFile(id, bytes)
        val total = loans.sumOf { it.plan[0].payment } - 10_000
        val answer = org.confirm(id, org.confirmBody(upload, total, "POL-77")).created()
        assertEquals(true, answer.read<Boolean>("$.clean"))
        assertEquals(true, answer.read<Boolean>("$.last"))
        assertEquals(sha256(bytes), answer.read<String>("$.sha256"))
        assertEquals(total.toInt(), answer.read<Int>("$.actualTotal"))
        assertEquals(0, answer.read<Int>("$.errorCount"))
        val copy =
            org
                .query(
                    "SELECT part, owner_id::text AS owner, status, object_key FROM stored_file WHERE part = 'retorno-copia'",
                ).single()
        assertEquals(id, copy["owner"])
        assertEquals("ATTACHED", copy["status"])
        assertEquals(sha256(bytes), sha256(objectBytes(copy["object_key"] as String)))
        val stored =
            org
                .query(
                    "SELECT deductions::text AS deductions FROM association_lot_return WHERE lot_id = ?::uuid",
                    id,
                ).single()["deductions"] as String
        assertTrue(stored.contains("Descuento parcial en planilla"))
        assertEquals("RELEASED", org.text("SELECT status FROM stored_file WHERE part = 'retorno'"))
        assertEquals(1, auditEvents(org.tenant, "association_lot.return").size)
        assertEquals(1, org.logs("association_lot.return").size)
        assertEquals(version, org.lotVersion(id))
    }

    @Test
    fun `TC-ASO-065-02 cell errors are kept and listed`() {
        val org = Org()
        val loans = org.loans(8)
        val id = org.sent(monthOf(loans[0]))
        val rows = org.lot(id).ok().read<List<Map<String, Any>>>("$.rows")
        val shortened = rows[4]
        val what = mapOf(shortened["loanNumber"] as String to Deducted((shortened["expected"] as Number).toLong() - 100))
        val bytes =
            org.returnBytes(id, what) { sheet ->
                sheet.set("B6", "OTRO")
                sheet.set("I7", MoneyCell((rows[1]["expected"] as Number).toLong() + 100))
                sheet.set("I8", MoneyCell(-500))
                sheet.set("I9", "abc")
                sheet.set("D12", rows[5]["loanNumber"] as String)
            }
        val upload = org.sendFile(id, withFormula(bytes, "I13"))
        val answer = org.confirm(id, org.confirmBody(upload, 1)).code(422, "ASO_LOT_RETURN_INVALID")
        val cells = answer.read<List<Map<String, String?>>>("$.params.cells")
        val codes = cells.associate { it["cell"] to it["code"] }
        assertEquals("ROW_CHANGED", codes["B6"])
        assertEquals("OVER_REQUESTED", codes["I7"])
        assertEquals("NEGATIVE", codes["I8"])
        assertEquals("NOT_A_NUMBER", codes["I9"])
        assertEquals("REASON_REQUIRED", cells.single { it["code"] == "REASON_REQUIRED" }["code"])
        assertEquals("LOAN_DUPLICATE", codes["D12"])
        assertEquals("FORMULA", codes["I13"])
        assertTrue(cells.any { it["code"] == "LOAN_MISSING" }, cells.toString())
        assertEquals(cells.size, answer.read<Int>("$.params.count"))
        val returnId = answer.read<String>("$.params.returnId")
        val kept = org.query("SELECT actual_total FROM association_lot_return WHERE id = ?::uuid", returnId).single()
        assertEquals(null, kept["actual_total"])
        val shown =
            org
                .lot(id)
                .ok()
                .read<List<Map<String, Any>>>("$.returns")
                .single()
        assertEquals(false, shown["clean"])
        assertEquals(cells.size, shown["errorCount"])
        assertEquals("ENVIADO", org.lotStatus(id))
    }

    @Test
    fun `TC-ASO-065-02 more than fifty errors give fifty cells and the count`() {
        val org = Org()
        val many = org.loans(10)
        val lot = org.sent(monthOf(many[0]))
        val file =
            org.sendFile(
                lot,
                org.returnBytes(lot) { sheet ->
                    for (line in 6..15) {
                        for (column in listOf("A", "B", "C", "E", "F", "G", "H")) sheet.set("$column$line", "x")
                        sheet.set("I$line", "abc")
                    }
                },
            )
        val refused = org.confirm(lot, org.confirmBody(file, 1)).code(422, "ASO_LOT_RETURN_INVALID")
        assertEquals(50, refused.read<List<Any>>("$.params.cells").size)
        assertEquals(10 * 8, refused.read<Int>("$.params.count"))
        assertEquals(
            50,
            org
                .lot(lot)
                .ok()
                .read<List<Any>>("$.returns[0].errors")
                .size,
        )
    }

    @Test
    fun `TC-ASO-065-03 a file that cannot be read`() {
        val org = Org()
        val loans = org.loans(2)
        val month = monthOf(loans[0])

        fun refuse(
            bytes: (String) -> ByteArray,
            code: String,
        ) {
            val id = org.sent(month)
            val upload = org.sendFile(id, bytes(id))
            val answer = org.confirm(id, org.confirmBody(upload, 1)).code(422, "ASO_LOT_RETURN_INVALID")
            assertEquals(code, answer.read<String>("$.params.cells[0].code"))
            assertEquals(null, answer.read<String?>("$.params.cells[0].cell"))
            assertEquals(1, answer.read<Int>("$.params.count"))
            assertEquals(
                1,
                org
                    .lot(id)
                    .ok()
                    .read<List<Any>>("$.returns")
                    .size,
            )
            // The lot goes back to EMITIDO's twin by being cancelled, so the next case can use the month again.
            org.requestCancel(id).ok()
            org.approveCancel(id).ok()
        }
        refuse({ notAWorkbook() }, "NOT_XLSX")
        refuse({ id -> noSheet(org.returnBytes(id)) }, "NO_SHEET")
        refuse({ id -> org.returnBytes(id) { it.set("B5", "Otro") } }, "HEADERS_CHANGED")
        refuse({ id -> org.returnBytes(id) { it.set("K6", "x") } }, "EXTRA_COLUMN")
        refuse({ id -> org.returnBytes(id) { it.set("A8", "x") } }, "TOO_MANY_ROWS")
    }

    /** A ZIP of the named parts, deflated. */
    private fun zipOf(parts: Map<String, ByteArray>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            parts.forEach { (name, data) ->
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** What the reader refuses before it reads a cell: a plain ZIP, a docx, a ZIP of too many entries, a ZIP bomb. */
    @Test
    fun `TC-ASO-065-03 a ZIP that is no workbook, one of too many entries, or a bomb`() {
        val org = Org()
        val loans = org.loans(2)
        val month = monthOf(loans[0])
        val types = "<Types/>".toByteArray()
        val workbook = """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheets/></workbook>""".toByteArray()

        fun refuse(bytes: ByteArray) {
            val id = org.sent(month)
            val upload = org.sendFile(id, bytes)
            val answer = org.confirm(id, org.confirmBody(upload, 1)).code(422, "ASO_LOT_RETURN_INVALID")
            assertEquals("NOT_XLSX", answer.read<String>("$.params.cells[0].code"))
            assertEquals(null, answer.read<String?>("$.params.cells[0].cell"))
            org.requestCancel(id).ok()
            org.approveCancel(id).ok()
        }
        refuse(zipOf(mapOf("notas.txt" to "no es un libro".toByteArray())))
        refuse(zipOf(mapOf("[Content_Types].xml" to types, "word/document.xml" to "<document/>".toByteArray())))
        val many = (1..1001).associate { "x/$it.txt" to ByteArray(1) }
        refuse(zipOf(mapOf("[Content_Types].xml" to types, "xl/workbook.xml" to workbook) + many))
        refuse(zipOf(mapOf("[Content_Types].xml" to types, "xl/workbook.xml" to workbook, "x/bomba.bin" to ByteArray(2 * 1024 * 1024))))
    }

    /** A workbook of another sheet's name. */
    private fun noSheet(bytes: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipInputStream(bytes.inputStream()).use { input ->
            java.util.zip.ZipOutputStream(out).use { zip ->
                generateSequence { input.nextEntry }.forEach { entry ->
                    var data = input.readAllBytes()
                    if (entry.name ==
                        "xl/workbook.xml"
                    ) {
                        data = String(data, Charsets.UTF_8).replace("Descuentos", "Otra").toByteArray(Charsets.UTF_8)
                    }
                    zip.putNextEntry(java.util.zip.ZipEntry(entry.name))
                    zip.write(data)
                    zip.closeEntry()
                }
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `TC-ASO-065-04 the payroll entry's data`() {
        val org = Org()
        val loans = org.loans(3)
        val month = monthOf(loans[0])
        // A payment of today before the lot is issued (a loan in an open lot takes none): the third loan's last movement.
        org.record(loans[2], org.operator, 5_000, kind = "ABONO_CAPITAL")
        val id = org.sent(month)
        val bytes = org.returnBytes(id)
        val total =
            org
                .lot(id)
                .ok()
                .read<Int>("$.expectedTotal")
                .toLong()

        fun attempt(
            date: LocalDate = today,
            reference: String = "POL-${UUID.randomUUID().toString().take(8)}",
            amount: Long = total,
        ) = org.confirm(id, org.confirmBody(org.sendFile(id, bytes), amount, reference, date))
        fieldCode(attempt(date = today.plusDays(1)), "payrollEntryDate", "OUT_OF_RANGE")
        fieldCode(attempt(date = LocalDate.parse("$month-01").minusDays(1)), "payrollEntryDate", "OUT_OF_RANGE")
        attempt(date = LocalDate.parse("$month-01"))
            .code(422, "ASO_PAYMENT_DATE_BACKWARDS")
            .andExpect(jsonPath("$.params.loanId").value(loans[2].id))
            .andExpect(jsonPath("$.params.lastOn").value(today.toString()))
        // A reference a loan of the lot already used (written as the owner: a loan in an open lot takes no payment of its own).
        org.execEach(
            "ALTER TABLE association_loan_payment DISABLE TRIGGER association_loan_payment_guard_tg",
            "UPDATE association_loan_payment SET reference = 'REF-USADA' WHERE loan_id = '${loans[2].id}'",
            "ALTER TABLE association_loan_payment ENABLE TRIGGER association_loan_payment_guard_tg",
        )
        attempt(
            reference = "ref-usada ",
        ).code(409, "ASO_PAYMENT_REFERENCE_DUPLICATE").andExpect(jsonPath("$.params.loanId").value(loans[2].id))
        attempt(amount = total + 1).code(422, "ASO_LOT_TOTAL_MISMATCH").andExpect(jsonPath("$.params.expected").value(total + 1))
        assertEquals(0L, org.count("SELECT count(*) FROM association_lot_return"))
        attempt().created()
    }

    @Test
    fun `TC-ASO-065-04 the reference of an applied lot`() {
        val org = Org()
        val first = org.live(daysAgo = 40)
        val second = org.live(daysAgo = 75)
        val (lot, total) = org.readyToApply(monthOf(first))
        val used =
            org
                .query(
                    "SELECT payroll_entry_reference AS r FROM association_lot_return WHERE lot_id = ?::uuid",
                    lot,
                ).single()["r"] as String
        org.apply(lot, total).ok()
        val other = org.sent(monthOf(second))
        val upload = org.sendFile(other, org.returnBytes(other))
        org
            .confirm(other, org.confirmBody(upload, second.plan[0].payment, used))
            .code(409, "ASO_PAYMENT_REFERENCE_DUPLICATE")
            .andExpect(jsonPath("$.params.lot").value(org.text("SELECT number FROM association_lot WHERE id = '$lot'")))
    }

    @Test
    fun `TC-ASO-065-11 a closed month refuses the payroll entry's date`() {
        val org = Org()
        val loan = org.live()
        val id = org.sent(monthOf(loan))
        val total =
            org
                .lot(id)
                .ok()
                .read<Int>("$.expectedTotal")
                .toLong()
        val upload = org.sendFile(id, org.returnBytes(id))
        org.closeMonth(today)
        org
            .confirm(id, org.confirmBody(upload, total))
            .code(409, "JRN_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.month").value(today.monthValue))
        assertEquals(0L, org.count("SELECT count(*) FROM association_lot_return"))
    }

    @Test
    fun `TC-ASO-065-05 the lot's state`() {
        val org = Org()
        val states = org.states()
        val body = org.confirmBody(UUID.randomUUID().toString(), 1)
        org.confirm(states.issued, body).code(409, "ASO_LOT_NOT_SENT")
        for (lot in listOf(states.applied, states.cancelled)) {
            org.confirm(lot, body).code(409, "ASO_LOT_STATUS_INVALID").andExpect(jsonPath("$.params.action").value("RETURN"))
        }
        org
            .confirm(states.waiting, body)
            .code(409, "ASO_LOT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.reason").value("CANCEL_PENDING"))
        assertEquals(0L, org.count("SELECT count(*) FROM association_lot_return WHERE lot_id <> '${states.applied}'"))
    }

    @Test
    fun `TC-ASO-065-06 the server's copy is what is hashed`() {
        val org = Org()
        val loan = org.live()
        val id = org.sent(monthOf(loan))
        val bytes = org.returnBytes(id)
        val ask = org.ask(id, size = bytes.size).created()
        val upload: String = ask.read("$.uploadId")
        assertEquals(200, put(ask.read("$.retorno.url"), bytes))
        val total = loan.plan[0].payment
        val answer = org.confirm(id, org.confirmBody(upload, total)).created()
        // The client writes again through its old link: its own object changes, what was validated does not.
        val key = org.text("SELECT object_key FROM stored_file WHERE part = 'retorno'")
        overwrite(key, "otro contenido".toByteArray())
        val copyKey = org.text("SELECT object_key FROM stored_file WHERE part = 'retorno-copia'")
        assertEquals(sha256(bytes), answer.read<String>("$.sha256"))
        assertEquals(sha256(bytes), sha256(objectBytes(copyKey)))
        org.confirm(id, org.confirmBody(upload, total)).code(422, "FILE_UPLOAD_NOT_FOUND")
    }

    @Test
    fun `TC-ASO-065-07 uploads that cannot be used`() {
        val org = Org()
        val first = org.live(daysAgo = 40)
        val second = org.live(daysAgo = 75)
        val id = org.sent(monthOf(first))
        val other = org.sent(monthOf(second))
        val body = { upload: String -> org.confirmBody(upload, first.plan[0].payment) }
        org.confirm(id, body(UUID.randomUUID().toString())).code(422, "FILE_UPLOAD_NOT_FOUND")
        val foreign = org.sendFile(other, org.returnBytes(other))
        org.confirm(id, body(foreign)).code(422, "FILE_UPLOAD_NOT_FOUND")
        val mine = org.sendFile(id, org.returnBytes(id))
        org.confirm(id, body(mine), by = org.lotOp2).code(422, "FILE_UPLOAD_NOT_FOUND")
        val never: String = org.ask(id).created().read("$.uploadId")
        org.confirm(id, body(never)).code(422, "FILE_NOT_UPLOADED").andExpect(jsonPath("$.params.part").value("retorno"))
        val pdf = org.ask(id, size = 400).created()
        assertEquals(200, put(pdf.read("$.retorno.url"), "%PDF-1.4 ".padEnd(400, 'x').toByteArray()))
        org.confirm(id, body(pdf.read("$.uploadId"))).code(422, "FILE_TYPE_NOT_ALLOWED")
        assertEquals(0L, org.count("SELECT count(*) FROM association_lot_return"))
        assertEquals(0L, org.count("SELECT count(*) FROM stored_file WHERE part = 'retorno-copia'"))
    }

    @Test
    fun `TC-ASO-065-08 the same file in another lot, and the idempotent repeat`() {
        val org = Org()
        val loan = org.live()
        val id = org.sent(monthOf(loan))
        val bytes = org.returnBytes(id)
        val total = loan.plan[0].payment
        // An applied lot of an earlier month that carries the same bytes' hash (written as the owner: no file read can give two lots one hash).
        val earlier = org.sent(monthOf(org.live(daysAgo = 75)))
        val (_, earlierTotal) = org.returned(earlier)
        org.apply(earlier, earlierTotal).ok()
        val earlierNumber = org.text("SELECT number FROM association_lot WHERE id = '$earlier'")
        org.execEach(
            "ALTER TABLE association_lot DISABLE TRIGGER association_lot_guard_tg",
            "ALTER TABLE association_lot DISABLE TRIGGER association_lot_check_tg",
            "UPDATE association_lot SET applied_sha256 = '${sha256(bytes)}' WHERE id = '$earlier'",
            "ALTER TABLE association_lot ENABLE TRIGGER association_lot_guard_tg",
            "ALTER TABLE association_lot ENABLE TRIGGER association_lot_check_tg",
        )
        val upload = org.sendFile(id, bytes)
        org
            .confirm(
                id,
                org.confirmBody(upload, total),
            ).code(409, "ASO_LOT_FILE_ALREADY_APPLIED")
            .andExpect(jsonPath("$.params.lot").value(earlierNumber))
        org.execEach(
            "ALTER TABLE association_lot DISABLE TRIGGER association_lot_guard_tg",
            "UPDATE association_lot SET applied_sha256 = '${"0".repeat(64)}' WHERE id = '$earlier'",
            "ALTER TABLE association_lot ENABLE TRIGGER association_lot_guard_tg",
        )
        val fresh = org.sendFile(id, bytes)
        val body = org.confirmBody(fresh, total, "POL-REP")
        val key = UUID.randomUUID().toString()
        val first = org.confirm(id, body, key = key).created()
        val again = org.confirm(id, body, key = key).created()
        assertEquals(first.read<String>("$.id"), again.read<String>("$.id"))
        assertEquals(1L, org.count("SELECT count(*) FROM association_lot_return WHERE lot_id = '$id'"))
        org.confirm(id, org.confirmBody(fresh, total + 1, "POL-REP"), key = key).code(422, "IDEMPOTENCY_KEY_REUSED")
    }

    @Test
    fun `TC-ASO-065-09 permission, gate and tenant`() {
        val org = Org()
        val loan = org.live()
        val id = org.sent(monthOf(loan))
        val upload = org.sendFile(id, org.returnBytes(id))
        val body = org.confirmBody(upload, loan.plan[0].payment)
        forbidden(org.confirm(id, body, by = org.lotReader), create)
        Org(enabled = false).let { it.confirm(id, body).code(409, "ASO_NOT_ENABLED") }
        Org().let { it.confirm(id, body).code(404, "RESOURCE_NOT_FOUND") }
        org.lotOp.client
            .post("$lots/$id/returns", body, emptyMap())
            .expect(400)
        org.lotOp.client
            .post("$lots/$id/returns", "", key())
            .expect(400)
        assertEquals(0L, org.count("SELECT count(*) FROM association_lot_return"))
    }

    private companion object {
        const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    }
}
