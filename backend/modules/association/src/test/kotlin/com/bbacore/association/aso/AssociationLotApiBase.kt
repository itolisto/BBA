package com.bbacore.association.aso

import com.bbacore.platform.api.xlsx.MoneyCell
import com.bbacore.platform.api.xlsx.XlsxSheet
import com.bbacore.platform.api.xlsx.XlsxWriter
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.test.web.servlet.ResultActions
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * The fixtures of the lots' api tests (UC-ASO-060..068, 074..078): loans that are really `VIGENTE` (the base's), the month their first
 * instalment falls due in, the lot issued through its endpoint, HR's XLSX written cell by cell, and its upload to the real store. Every
 * member and person is invented ("Asociado demo N", `example.test`), and so are the files' bytes.
 */
internal abstract class AssociationLotApiBase : AssociationCollectionsApiBase() {
    protected val lots = "$base/deduction-lots"
    private val http = HttpClient.newHttpClient()
    private val xlsxType = XlsxWriter.MEDIA_TYPE
    private val dueFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    @Autowired protected lateinit var s3: S3Client

    @Value("\${bba.storage.bucket}")
    protected lateinit var bucket: String

    /** What HR typed for one loan: the amount deducted (cents) and the reason when it is short. */
    protected class Deducted(
        val cents: Long,
        val reason: String? = null,
    )

    /** The month (`YYYY-MM`) a loan's first instalment falls due in. */
    protected fun monthOf(loan: Loan): String =
        loan.plan
            .first()
            .dueOn
            .toString()
            .take(MONTH)

    protected fun etag(version: Long) = mapOf("If-Match" to "\"$version\"")

    protected fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    protected fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    protected fun Org.preview(
        month: String,
        by: Person = lotOp,
    ): ResultActions = by.client.get("$lots/preview?month=$month")

    /** The body UC-ASO-061 takes, from what the preview shows now. */
    protected fun Org.issueBody(month: String): String {
        val rows = preview(month).ok().read<List<Map<String, Any>>>("$.rows")
        return """{"month":"$month","loans":[""" +
            rows.joinToString(",") {
                """{"loanId":"${it["loanId"]}","version":${it["loanVersion"]},"instalment":${it["instalment"]},"expected":${it["expected"]}}"""
            } + "]}"
    }

    protected fun Org.issue(
        month: String,
        by: Person = lotOp,
        body: String = issueBody(month),
        key: String = UUID.randomUUID().toString(),
    ): ResultActions = by.client.post(lots, body, mapOf("Idempotency-Key" to key))

    /** The lot of [month] issued from the preview; its id. */
    protected fun Org.issued(month: String): String = issue(month).created().read("$.id")

    protected fun Org.lotVersion(id: String): Long =
        query("SELECT version FROM association_lot WHERE id = ?::uuid", id).single()["version"] as Long

    protected fun Org.lotStatus(id: String): String = text("SELECT status FROM association_lot WHERE id = '$id'")

    protected fun Org.sendBody(reference: String = "OFICIO-1") = """{"reference":"$reference"}"""

    protected fun Org.send(
        id: String,
        by: Person = lotOp,
        reference: String = "OFICIO-1",
        version: Long = lotVersion(id),
    ): ResultActions = by.client.post("$lots/$id/send", sendBody(reference), etag(version))

    /** A lot of [month] that was issued and sent. */
    protected fun Org.sent(month: String): String = issued(month).also { send(it).ok() }

    protected fun Org.lot(id: String): ResultActions = lotReader.client.get("$lots/$id")

    /** HR's file for the lot: every loan deducted in full unless [what] says otherwise, then [mutate] changes the sheet. */
    protected fun Org.returnBytes(
        id: String,
        what: Map<String, Deducted> = emptyMap(),
        mutate: (XlsxSheet) -> Unit = {},
    ): ByteArray {
        val answer = lot(id).ok()
        val number = answer.read<String>("$.number")
        val rows = answer.read<List<Map<String, Any>>>("$.rows")
        val sheet = XlsxSheet(AsoLotSheet.SHEET)
        sheet.set("A1", "Descuentos para RR. HH.")
        sheet.set("A2", "Retorno ${UUID.randomUUID()}")
        AsoLotSheet.HEADERS.forEachIndexed { index, text -> sheet.set(XlsxSheet.letters(index + 1) + "5", text) }
        rows.forEachIndexed { index, row ->
            val line = 6 + index
            val expected = (row["expected"] as Number).toLong()
            sheet.set("A$line", number)
            sheet.set("B$line", row["memberCode"] as String)
            sheet.set("C$line", row["memberName"] as String)
            sheet.set("D$line", row["loanNumber"] as String)
            sheet.set("E$line", row["product"] as String)
            sheet.set("F$line", (row["instalment"] as Number).toLong())
            sheet.set("G$line", LocalDate.parse(row["dueOn"] as String).format(dueFormat))
            sheet.set("H$line", MoneyCell(expected))
            val deducted = what[row["loanNumber"] as String] ?: Deducted(expected)
            sheet.set("I$line", MoneyCell(deducted.cents))
            deducted.reason?.let { sheet.set("J$line", it) }
        }
        mutate(sheet)
        return XlsxWriter.write(sheet)
    }

    protected fun put(
        url: String,
        bytes: ByteArray,
        type: String = xlsxType,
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

    protected fun fetch(url: String): ByteArray =
        http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray()).body()

    protected fun Org.ask(
        id: String,
        by: Person = lotOp,
        type: String = xlsxType,
        size: Int = 2_000,
    ): ResultActions = by.client.post("$lots/$id/returns/upload", """{"contentType":"$type","size":$size}""")

    /** The file asked for and sent, as the browser does; the upload's id. */
    protected fun Org.sendFile(
        id: String,
        bytes: ByteArray,
        by: Person = lotOp,
    ): String {
        val answer = ask(id, by, size = bytes.size).created()
        assertEquals(200, put(answer.read("$.retorno.url"), bytes))
        return answer.read("$.uploadId")
    }

    private var entries = 0

    protected fun Org.confirmBody(
        upload: String,
        total: Long,
        reference: String = "POL-${++entries}-${UUID.randomUUID().toString().take(6)}",
        date: LocalDate = today,
    ) = """{"uploadId":"$upload","payrollEntryReference":"$reference","payrollEntryDate":"$date","payrollEntryTotal":$total}"""

    protected fun Org.confirm(
        id: String,
        body: String,
        by: Person = lotOp,
        key: String = UUID.randomUUID().toString(),
    ): ResultActions = by.client.post("$lots/$id/returns", body, mapOf("Idempotency-Key" to key))

    /** HR's clean return for a sent lot: its file uploaded and confirmed; the return's id and the entry's total. */
    protected fun Org.returned(
        id: String,
        what: Map<String, Deducted> = emptyMap(),
        reference: String = "POL-${UUID.randomUUID().toString().take(8)}",
        date: LocalDate = today,
    ): Pair<String, Long> {
        val rows = lot(id).ok().read<List<Map<String, Any>>>("$.rows")
        val total = rows.sumOf { (what[it["loanNumber"] as String]?.cents ?: (it["expected"] as Number).toLong()) }
        val upload = sendFile(id, returnBytes(id, what))
        val answer = confirm(id, confirmBody(upload, total, reference, date)).created()
        return answer.read<String>("$.id") to total
    }

    protected fun Org.apply(
        id: String,
        total: Long,
        by: Person = lotOp,
        version: Long = lotVersion(id),
        key: String = UUID.randomUUID().toString(),
    ): ResultActions = by.client.post("$lots/$id/apply", """{"confirmTotal":$total}""", etag(version) + mapOf("Idempotency-Key" to key))

    /** A lot `ENVIADO` of every loan due in the month, with a clean return; the lot's id and the entry's total. */
    protected fun Org.readyToApply(
        month: String,
        what: Map<String, Deducted> = emptyMap(),
    ): Pair<String, Long> {
        val id = sent(month)
        return id to returned(id, what).second
    }

    protected fun Org.requestCancel(
        id: String,
        by: Person = canceller,
        reason: String = "Mes emitido por error",
        version: Long = lotVersion(id),
    ): ResultActions = by.client.post("$lots/$id/cancel", """{"reason":"$reason"}""", etag(version))

    protected fun Org.approveCancel(
        id: String,
        by: Person = approver,
        version: Long = lotVersion(id),
    ): ResultActions = by.client.post("$lots/$id/cancel/approve", "{}", etag(version))

    protected fun Org.rejectCancel(
        id: String,
        by: Person = approver,
        reason: String = "Se mantiene el lote",
        version: Long = lotVersion(id),
    ): ResultActions = by.client.post("$lots/$id/cancel/reject", """{"reason":"$reason"}""", etag(version))

    /**
     * A lot of one loan written as the owner with its guards set aside, in a state the endpoints reach only slowly (`ANULADO` with its
     * request and decision, `ENVIADO`): for the lists. [number] is `RH-<yyyymm>-<nnn>`; the file is a stored XLSX row of its own.
     */
    protected fun Org.writeLot(
        month: String,
        status: String,
        number: String,
        held: String = UUID.randomUUID().toString(),
    ): String {
        val id = UUID.randomUUID().toString()
        val file = UUID.randomUUID().toString()
        val sent = if (status == "ENVIADO" || status == "ANULADO") ", sent_reference, sent_by, sent_at" else ""
        val sentValues = if (status == "ENVIADO" || status == "ANULADO") ", 'OFICIO-1', '${UUID.randomUUID()}', now()" else ""
        val cancelled =
            if (status == "ANULADO") {
                ", cancel_round_id, cancel_reason, cancel_requested_by, cancel_requested_at, cancelled_by, cancelled_at"
            } else {
                ""
            }
        val cancelledValues =
            if (status == "ANULADO") {
                ", '${UUID.randomUUID()}', 'Mes emitido por error', '${UUID.randomUUID()}', now(), '${UUID.randomUUID()}', now()"
            } else {
                ""
            }
        execEach(
            "ALTER TABLE association_lot DISABLE TRIGGER association_lot_guard_tg",
            "ALTER TABLE association_lot DISABLE TRIGGER association_lot_check_tg",
            "INSERT INTO stored_file (id, tenant_id, upload_id, part, purpose, owner_id, object_key, content_type, size, status, " +
                "expires_at, created_by) VALUES ('$file', '$tenant', '${UUID.randomUUID()}', 'lote', 'association-lot-file', '$id', " +
                "'t/$tenant/association-lot-file/$id/$file', '$xlsxType', 1000, 'PENDING', now() + interval '15 minutes', " +
                "'${UUID.randomUUID()}')",
            "UPDATE stored_file SET status = 'ATTACHED', version = 2, updated_at = now() WHERE id = '$file'",
            "INSERT INTO association_lot (id, tenant_id, number, month, status, rows, row_count, expected_total, file_id, created_by, " +
                "updated_by$sent$cancelled) VALUES ('$id', '$tenant', '$number', '$month', '$status', " +
                """'[{"loanId":"$held"}]'::jsonb, 1, 100000, '$file', '${UUID.randomUUID()}', '${UUID.randomUUID()}'$sentValues$cancelledValues)""",
            "ALTER TABLE association_lot ENABLE TRIGGER association_lot_guard_tg",
            "ALTER TABLE association_lot ENABLE TRIGGER association_lot_check_tg",
        )
        return id
    }

    /** One lot in each state a return or a sending is refused for, each of its own loan and month. */
    protected class LotStates(
        val issued: String,
        val applied: String,
        val cancelled: String,
        val waiting: String,
    )

    protected fun Org.states(): LotStates {
        val issued = issued(monthOf(live(daysAgo = 40)))
        val appliedLoan = live(daysAgo = 75)
        val (applied, total) = readyToApply(monthOf(appliedLoan))
        apply(applied, total).ok()
        val cancelled = sent(monthOf(live(daysAgo = 110)))
        requestCancel(cancelled).ok()
        approveCancel(cancelled).ok()
        val waiting = sent(monthOf(live(daysAgo = 145)))
        requestCancel(waiting).ok()
        return LotStates(issued, applied, cancelled, waiting)
    }

    /** The bytes of a workbook with a formula in [cell] (the cell keeps its cached value, as a spreadsheet writes it). */
    protected fun withFormula(
        bytes: ByteArray,
        cell: String,
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipInputStream(bytes.inputStream()).use { input ->
            java.util.zip.ZipOutputStream(out).use { zip ->
                generateSequence { input.nextEntry }.forEach { entry ->
                    var data = input.readAllBytes()
                    if (entry.name == "xl/worksheets/sheet1.xml") {
                        val text = String(data, Charsets.UTF_8)
                        val open = Regex("""(<c r="$cell"[^>]*>)""").find(text) ?: error("no cell $cell")
                        data = text.replaceFirst(open.value, open.value + "<f>1+1</f>").toByteArray(Charsets.UTF_8)
                    }
                    zip.putNextEntry(java.util.zip.ZipEntry(entry.name))
                    zip.write(data)
                    zip.closeEntry()
                }
            }
        }
        return out.toByteArray()
    }

    /** A ZIP that is no workbook. */
    protected fun notAWorkbook(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("nota.txt"))
            zip.write("no es un libro".toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    protected fun objectBytes(key: String): ByteArray = s3.getObjectAsBytes { it.bucket(bucket).key(key) }.asByteArray()

    protected fun jsonOf(answer: ResultActions): String = answer.andReturn().response.contentAsString

    protected fun <T> pathOf(
        json: String,
        path: String,
    ): T = JsonPath.read(json, path)

    protected fun overwrite(
        key: String,
        bytes: ByteArray,
    ) {
        s3.putObject({ it.bucket(bucket).key(key) }, RequestBody.fromBytes(bytes))
    }

    private companion object {
        const val MONTH = 7
    }
}
