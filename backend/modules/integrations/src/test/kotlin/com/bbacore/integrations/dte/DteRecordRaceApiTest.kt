package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.body
import com.bbacore.integrations.sal.httpStatus
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The races of UC-INT-004 and UC-INT-005 (TC-INT-004-06, TC-INT-004-11, TC-INT-005-03, TC-INT-005-09, TC-INT-005-11): the analysis
 * again under the batch's and the rows' locks, purchasing's own checks under the supplier's lock, the checks after the record with
 * the supplier still locked, and the lock order against the company's other writers. Each "meanwhile" is a fixed interleaving: an
 * owner transaction holds the lock the record waits for (seen in `pg_locks`), changes the state and commits. A deadlock would answer
 * `503` (40P01): the lock waits here are far below the role's 5 s timeout, so a `503` is a deadlock.
 */
class DteRecordRaceApiTest : DteTestBase() {
    private fun lockSupplier(supplier: UUID) = "SELECT id FROM supplier WHERE id = '$supplier' FOR NO KEY UPDATE"

    private fun lockBatch(batch: String) = "SELECT id FROM dte_import_batch WHERE id = '$batch' FOR NO KEY UPDATE"

    private fun never500or503(answers: List<ResultActions>) =
        answers.forEach { assertTrue(it.httpStatus() !in setOf(500, 503), "${it.httpStatus()} ${it.body()}") }

    @Test
    fun `TC-INT-004-06 the supplier blocked meanwhile`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf((1..2).map { c.row(c.nitOf(s), series = "M1", number = "$it", date = date) })
        c.accountant.hashCode()
        // Blocked after the analysis, before purchasing's lock: purchasing refuses it under the lock (E6).
        val (one) =
            c.whileHeld(
                listOf(lockSupplier(s)),
                listOf(blockSql(s)),
                { c.record(batch, rows[0], c.recordBody(s, "M1", "1", date)) },
            )
        assertEquals(422, one.httpStatus(), one.body())
        assertEquals("PAY_SUPPLIER_NOT_ACTIVE", one.code())
        assertEquals("PENDIENTE", c.storedStatus(rows[0]))
        assertEquals(0L, c.invoiceCount())

        // Blocked while the request waits for the batch: the analysis under the locks sees it (E3; in bulk E4).
        val c2 = company()
        val s2 = c2.supplier()
        val (batch2, rows2) = c2.batchOf((1..2).map { c2.row(c2.nitOf(s2), series = "M2", number = "$it", date = date) })
        c2.accountant.hashCode()
        val (single) =
            c2.whileHeld(
                listOf(lockBatch(batch2)),
                listOf(blockSql(s2)),
                { c2.record(batch2, rows2[0], c2.recordBody(s2, "M2", "1", date)) },
            )
        assertEquals(409, single.httpStatus(), single.body())
        assertEquals("INT_ROW_STATUS_INVALID", single.code())
        assertEquals("BLOQUEADA", single.read<String>("$.params.status"))
        val c3 = company()
        val s3 = c3.supplier()
        val (batch3, rows3) = c3.batchOf((1..2).map { c3.row(c3.nitOf(s3), series = "M3", number = "$it", date = date) })
        c3.accountant.hashCode()
        val version = c3.batchVersion(batch3)
        val (bulk) = c3.whileHeld(listOf(lockBatch(batch3)), listOf(blockSql(s3)), { c3.bulk(batch3, rows3, version = version) })
        assertEquals(409, bulk.httpStatus(), bulk.body())
        assertEquals("INT_ROW_NOT_READY", bulk.code())
        assertEquals("BLOQUEADA", bulk.read<String>("$.params.status"))
        assertEquals(0L, c3.invoiceCount())
    }

    @Test
    fun `TC-INT-004-11 the supplier's NIT changed while the record waits for it`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(s), series = "M4", number = "1", date = date)))
        c.accountant.hashCode()
        val change = "UPDATE supplier SET nit = '${uniqueNit()}', version = version + 1 WHERE id = '$s'"
        val (answer) = c.whileHeld(listOf(lockSupplier(s)), listOf(change), { c.record(batch, rows[0], c.recordBody(s, "M4", "1", date)) })
        // Not the 500 the deferred agreement check would give at commit: the NIT under the supplier's lock is not the row's.
        assertEquals(422, answer.httpStatus(), answer.body())
        assertEquals("INT_ROW_MISMATCH", answer.code())
        assertEquals("supplierId", answer.read<String>("$.params.field"))
        assertEquals(null, answer.read<String?>("$.params.expected"))
        assertEquals(0L, c.invoiceCount())
        assertEquals("PENDIENTE", c.storedStatus(rows[0]))
    }

    @Test
    fun `TC-INT-004-11 the same DTE recorded by hand meanwhile`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val auth = UUID.randomUUID()
        val (batch, rows) =
            c.batchOf(
                listOf(
                    c.row(c.nitOf(s), series = "H1", number = "1", date = date),
                    c.row(c.nitOf(s), series = "H1", number = "2", date = date, authorization = auth),
                ),
            )
        listOf(c.accountant, c.recorder).forEach { it.hashCode() }

        fun byHand(
            number: String,
            authorization: UUID? = null,
        ) = {
            c.recorder.post(
                "/api/v1/supplier-invoices",
                c.recordBody(s, if (number == "2") "OTRA" else "H1", number, date, authorization = authorization),
                key(),
            )
        }
        // By series and number (BR-PAY-002): the hand record waits first for the supplier, so it is recorded first; purchasing
        // then refuses the row's under the supplier's lock.
        val (hand, row) =
            c.whileHeld(listOf(lockSupplier(s)), emptyList(), byHand("1"), { c.record(batch, rows[0], c.recordBody(s, "H1", "1", date)) })
        assertEquals(201, hand.httpStatus(), hand.body())
        assertEquals(409, row.httpStatus(), row.body())
        assertEquals("PAY_DUPLICATE_INVOICE", row.code())
        // By authorisation with another series: since the 10b fix round purchasing refuses it itself under the supplier's lock
        // (BR-PAY-002 as widened 2026-11-28, UC-INT-004 E6), with the hand invoice's number.
        val (hand2, row2) =
            c.whileHeld(
                listOf(lockSupplier(s)),
                emptyList(),
                byHand("2", auth),
                { c.record(batch, rows[1], c.recordBody(s, "H1", "2", date, authorization = auth)) },
            )
        assertEquals(201, hand2.httpStatus(), hand2.body())
        assertEquals(409, row2.httpStatus(), row2.body())
        assertEquals("PAY_DUPLICATE_AUTHORIZATION", row2.code())
        assertEquals(hand2.read<String>("$.number"), row2.read<String>("$.params.invoice"))
        assertEquals(2L, c.invoiceCount())
        rows.forEach { assertEquals("PENDIENTE", c.storedStatus(it)) }
    }

    @Test
    fun `TC-INT-004-11 the row discarded meanwhile, and two records of one row at once`() {
        val c = company()
        val s = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) = c.batchOf((1..2).map { c.row(c.nitOf(s), series = "W1", number = "$it", date = date) })
        c.accountant.hashCode()
        val discard =
            listOf(
                "UPDATE dte_import_row SET status = 'DESCARTADA', discard_reason = 'Descartada mientras tanto', discarded_at = now(), " +
                    "discarded_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '${rows[0]}'",
                "UPDATE dte_import_batch SET version = version + 1 WHERE id = '$batch'",
            )
        val (answer) =
            c.whileHeld(
                listOf(lockBatch(batch)),
                discard,
                { c.record(batch, rows[0], c.recordBody(s, "W1", "1", date), version = 1) },
            )
        assertEquals(412, answer.httpStatus(), answer.body())
        assertEquals(0L, c.invoiceCount())

        // Two records of one row at once, two keys: one passes, the other sees the new version.
        val other = signedIn(c.tenant, READ, CREATE, *ASSUMED, "supplier_invoice.post")
        repeat(RACES) { round ->
            val (batchN, rowsN) = c.batchOf(listOf(c.row(c.nitOf(s), series = "W2", number = "$round", date = date)))
            val both =
                concurrently(
                    { c.record(batchN, rowsN[0], c.recordBody(s, "W2", "$round", date), version = 1) },
                    { c.record(batchN, rowsN[0], c.recordBody(s, "W2", "$round", date), version = 1, by = other) },
                )
            assertEquals(1, both.count { it.httpStatus() == 200 }, both.joinToString { it.body() })
            assertTrue(both.single { it.httpStatus() != 200 }.httpStatus() in setOf(409, 412))
        }
        assertEquals(RACES.toLong(), c.invoiceCount())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-INT-005-03 a bulk against a manual record of one of its DTEs`() {
        val c = company()
        val s1 = c.supplier()
        val s2 = c.supplier()
        val date = c.today().minusDays(1)
        val (batch, rows) =
            c.batchOf(
                listOf(
                    c.row(c.nitOf(s1), series = "K1", number = "1", date = date),
                    c.row(c.nitOf(s2), series = "K1", number = "2", date = date),
                ),
            )
        listOf(c.accountant, c.recorder).forEach { it.hashCode() }
        val version = c.batchVersion(batch)
        // The hand record of row 2's DTE waits first for its supplier; the bulk, once it has locked the other, waits behind it.
        val (hand, bulk) =
            c.whileHeld(
                listOf(lockSupplier(s2)),
                emptyList(),
                { c.recorder.post("/api/v1/supplier-invoices", c.recordBody(s2, "K1", "2", date), key()) },
                { c.bulk(batch, rows, version = version) },
            )
        assertEquals(201, hand.httpStatus(), hand.body())
        assertEquals(422, bulk.httpStatus(), bulk.body())
        assertEquals("INT_BULK_ROW_REFUSED", bulk.code())
        assertEquals(2, bulk.read<Int>("$.params.row"))
        assertEquals("PAY_DUPLICATE_INVOICE", bulk.read<String>("$.params.reason"))
        assertEquals(1L, c.invoiceCount())
        rows.forEach { assertEquals("PENDIENTE", c.storedStatus(it)) }

        // The same DTE by authorisation with another series, recorded by hand while the bulk waits for the supplier: since the 10b fix
        // round purchasing refuses the row's invoice itself (BR-PAY-002 as widened 2026-11-28), so the bulk answers E5 for it.
        val auth = UUID.randomUUID()
        val (authBatch, authRows) = c.batchOf(listOf(c.row(c.nitOf(s2), series = "K4", number = "1", date = date, authorization = auth)))
        val (byHand, refused) =
            c.whileHeld(
                listOf(lockSupplier(s2)),
                emptyList(),
                { c.recorder.post("/api/v1/supplier-invoices", c.recordBody(s2, "OTRA", "1", date, authorization = auth), key()) },
                { c.bulk(authBatch, authRows, version = 1) },
            )
        assertEquals(201, byHand.httpStatus(), byHand.body())
        assertEquals(422, refused.httpStatus(), refused.body())
        assertEquals("INT_BULK_ROW_REFUSED", refused.code())
        assertEquals("PAY_DUPLICATE_AUTHORIZATION", refused.read<String>("$.params.reason"))
        assertEquals(byHand.read<String>("$.number"), refused.read<String>("$.params.reasonParams.invoice"))
        assertEquals("PENDIENTE", c.storedStatus(authRows[0]))

        // At once, several times, in either order: the bulk records both or is refused; the manual record passes or is a duplicate.
        repeat(RACES) { round ->
            val (b, r) =
                c.batchOf(
                    listOf(
                        c.row(c.nitOf(s1), series = "K2", number = "$round", date = date),
                        c.row(c.nitOf(s2), series = "K3", number = "$round", date = date),
                    ),
                )
            val pair =
                concurrently(
                    { c.bulk(b, r, version = 1) },
                    { c.recorder.post("/api/v1/supplier-invoices", c.recordBody(s2, "K3", "$round", date), key()) },
                )
            never500or503(pair)
            val (bulkAnswer, handAnswer) = pair
            assertTrue(
                (bulkAnswer.httpStatus() == 200 && handAnswer.httpStatus() == 409 && handAnswer.code() == "PAY_DUPLICATE_INVOICE") ||
                    (handAnswer.httpStatus() == 201 && bulkAnswer.httpStatus() in setOf(409, 422)),
                "${bulkAnswer.body()} ${handAnswer.body()}",
            )
        }
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-INT-005-09 no deadlock with the company's other invoices`() {
        repeat(RACES) {
            val c = company()
            val s1 = c.supplier()
            val s2 = c.supplier()
            val s3 = c.supplier()
            val date = c.today().minusDays(1)
            val toVoid = c.invoice(s1, unique("V"), "1", date = date)
            val order = c.approvedOrder(s3, 50_000)
            val (bulkBatch, bulkRows) =
                c.batchOf(listOf(s1, s2, s3).mapIndexed { i, s -> c.row(c.nitOf(s), series = "X", number = "${i + 1}", date = date) })
            val (oneBatch, oneRows) = c.batchOf(listOf(c.row(c.nitOf(s2), series = "X", number = "9", date = date)))
            listOf(c.accountant, c.recorder, c.finance).forEach { it.hashCode() }
            val voidVersion = c.finance.get("/api/v1/supplier-invoices/$toVoid").read<Number>("$.version")
            val orderLine =
                """{"kind":"GASTO","orderLineNo":1,"description":"Servicio","accountId":"${c.account(DteCodes.EXPENSE)}",""" +
                    """"quantity":1000,"unitPrice":50000}"""
            val answers =
                concurrently(
                    { c.bulk(bulkBatch, bulkRows, version = 1) },
                    {
                        c.recorder.post(
                            "/api/v1/supplier-invoices",
                            c.recordBody(s3, unique("OC"), "1", date, total = 50_000, order = order, lines = orderLine),
                            key(),
                        )
                    },
                    { c.finance.post("/api/v1/supplier-invoices/$toVoid/void", """{"reason":"Error"}""", ifMatch(voidVersion)) },
                    { c.record(oneBatch, oneRows[0], c.recordBody(s2, "X", "9", date), version = 1) },
                )
            never500or503(answers)
            assertEquals(listOf(200, 201, 200, 200), answers.map { it.httpStatus() }, answers.joinToString { it.body() })
            assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        }
    }

    @Test
    fun `TC-INT-005-11 two bulks across two years in opposite orders do not deadlock`() {
        clock.setTo(Instant.parse("2027-01-05T18:00:00Z"))
        val dec = LocalDate.of(2026, 12, 30)
        val jan = LocalDate.of(2027, 1, 4)
        repeat(RACES) {
            val c = company()
            val (a1, a2, b1, b2) = (1..4).map { c.supplier() }
            // Batch A: January first, then December; batch B the other way round; no supplier in common, so only the counters meet.
            val (batchA, rowsA) =
                c.batchOf(
                    (1..6).map { i ->
                        c.row(
                            c.nitOf(
                                if (i % 2 ==
                                    0
                                ) {
                                    a2
                                } else {
                                    a1
                                },
                            ),
                            series = "YA",
                            number = "$i",
                            date = if (i <= 3) jan else dec,
                        )
                    },
                )
            val (batchB, rowsB) =
                c.batchOf(
                    (1..6).map { i ->
                        c.row(
                            c.nitOf(
                                if (i % 2 ==
                                    0
                                ) {
                                    b2
                                } else {
                                    b1
                                },
                            ),
                            series = "YB",
                            number = "$i",
                            date = if (i <= 3) dec else jan,
                        )
                    },
                )
            c.accountant.hashCode()
            val both = concurrently({ c.bulk(batchA, rowsA, version = 1) }, { c.bulk(batchB, rowsB, version = 1) })
            never500or503(both)
            assertEquals(listOf(200, 200), both.map { it.httpStatus() }, both.joinToString { it.body() })
            assertEquals(12L, c.invoiceCount())
            assertEquals(6L, c.lastCmp(2026))
            assertEquals(6L, c.lastCmp(2027))
        }
    }

    /** The year's `CMP` counter held: every record of the company waits for it after its checks, before its insert. */
    private fun DteCompany.counterLock() = "SELECT last_value FROM number_sequence WHERE type = 'CMP' AND year = ${today().year} FOR UPDATE"

    @Test
    fun `TC-INT-004-15 a hand record and a DTE record of one authorisation at once`() {
        val c = company()
        val s1 = c.supplier()
        val s2 = c.supplier()
        val date = c.today().minusDays(1)
        c.invoice(s2, unique("F"), "1", date = date) // the CMP counter of the year exists, so it can be held
        listOf(c.accountant, c.recorder).forEach { it.hashCode() }

        // Both pass their checks (neither invoice exists yet) and wait for the counter; the first records and commits, and the
        // second's insert meets supplier_invoice_dte_authorization_uq (BR-PAY-002 as widened 2026-11-28): the code, never a 500.
        fun hand(auth: UUID) =
            { c.recorder.post("/api/v1/supplier-invoices", c.recordBody(s2, unique("H"), "1", date, authorization = auth), key()) }

        // The DTE's record first: it wins; the hand record is refused.
        val a = UUID.randomUUID()
        val (batchA, rowsA) = c.batchOf(listOf(c.row(c.nitOf(s1), series = "Q1", number = "1", date = date, authorization = a)))
        val (recordedA, handA) =
            c.whileHeld(listOf(c.counterLock()), emptyList(), {
                c.record(batchA, rowsA[0], c.recordBody(s1, "Q1", "1", date, authorization = a))
            }, hand(a))
        assertEquals(200, recordedA.httpStatus(), recordedA.body())
        assertEquals(409, handA.httpStatus(), handA.body())
        assertEquals("PAY_DUPLICATE_AUTHORIZATION", handA.code())
        assertTrue("invoice" !in handA.read<Map<String, Any?>>("$.params"), handA.body())
        assertEquals("REGISTRADA", c.storedStatus(rowsA[0]))

        // The hand record first: it wins; the row's record is refused by purchasing (E6) and the row stays pending.
        val b = UUID.randomUUID()
        val (batchB, rowsB) = c.batchOf(listOf(c.row(c.nitOf(s1), series = "Q2", number = "1", date = date, authorization = b)))
        val (handB, recordedB) =
            c.whileHeld(listOf(c.counterLock()), emptyList(), hand(b), {
                c.record(batchB, rowsB[0], c.recordBody(s1, "Q2", "1", date, authorization = b))
            })
        assertEquals(201, handB.httpStatus(), handB.body())
        assertEquals(409, recordedB.httpStatus(), recordedB.body())
        assertEquals("PAY_DUPLICATE_AUTHORIZATION", recordedB.code())
        assertTrue("invoice" !in recordedB.read<Map<String, Any?>>("$.params"), recordedB.body())
        assertEquals("PENDIENTE", c.storedStatus(rowsB[0]))

        // At once, several times: one invoice of the authorisation, the other request its code.
        repeat(RACES) { round ->
            val auth = UUID.randomUUID()
            val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(s1), series = "Q3", number = "$round", date = date, authorization = auth)))
            val both =
                concurrently(
                    { c.record(batch, rows[0], c.recordBody(s1, "Q3", "$round", date, authorization = auth), version = 1) },
                    hand(auth),
                )
            never500or503(both)
            assertEquals(1, both.count { it.httpStatus() in setOf(200, 201) }, both.joinToString { it.body() })
            assertEquals(
                1L,
                (c.query("SELECT count(*) AS n FROM supplier_invoice WHERE dte_authorization = ?", auth).single()["n"] as Number).toLong(),
            )
        }
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-INT-005-13 a hand record and a bulk of one authorisation at once`() {
        val c = company()
        val s1 = c.supplier()
        val s2 = c.supplier()
        val s3 = c.supplier()
        val date = c.today().minusDays(1)
        c.invoice(s3, unique("F"), "1", date = date)
        listOf(c.accountant, c.recorder).forEach { it.hashCode() }

        fun hand(auth: UUID) =
            {
                c.recorder.post("/api/v1/supplier-invoices", c.recordBody(s3, unique("H"), "1", date, authorization = auth), key())
            }

        // The row of the authorisation first: its check runs before the bulk waits for the counter, so it meets the index.
        fun batch(auth: UUID) =
            c.batchOf(
                listOf(
                    c.row(c.nitOf(s2), series = unique("B"), number = "1", date = date, authorization = auth),
                    c.row(c.nitOf(s1), series = unique("B"), number = "2", date = date),
                ),
            )

        // The bulk first: it records both rows; the hand record is refused.
        val a = UUID.randomUUID()
        val (batchA, rowsA) = batch(a)
        val (bulkA, handA) = c.whileHeld(listOf(c.counterLock()), emptyList(), { c.bulk(batchA, rowsA, version = 1) }, hand(a))
        assertEquals(200, bulkA.httpStatus(), bulkA.body())
        assertEquals(409, handA.httpStatus(), handA.body())
        assertEquals("PAY_DUPLICATE_AUTHORIZATION", handA.code())

        // The hand record first: the bulk's first row is refused at its insert (E5), the whole request rolls back.
        val b = UUID.randomUUID()
        val (batchB, rowsB) = batch(b)
        val before = c.invoiceCount()
        val (handB, bulkB) = c.whileHeld(listOf(c.counterLock()), emptyList(), hand(b), { c.bulk(batchB, rowsB, version = 1) })
        assertEquals(201, handB.httpStatus(), handB.body())
        assertEquals(422, bulkB.httpStatus(), bulkB.body())
        assertEquals("INT_BULK_ROW_REFUSED", bulkB.code())
        assertEquals(1, bulkB.read<Int>("$.params.row"))
        assertEquals("PAY_DUPLICATE_AUTHORIZATION", bulkB.read<String>("$.params.reason"))
        // Refused by the index, not by the check: the aborted transaction cannot name the other invoice.
        assertTrue("invoice" !in bulkB.read<Map<String, Any?>>("$.params.reasonParams"), bulkB.body())
        assertEquals(before + 1, c.invoiceCount())
        rowsB.forEach { assertEquals("PENDIENTE", c.storedStatus(it)) }

        // At once, several times: never a 500.
        repeat(RACES) {
            val auth = UUID.randomUUID()
            val (batchN, rowsN) = batch(auth)
            val both = concurrently({ c.bulk(batchN, rowsN, version = 1) }, hand(auth))
            never500or503(both)
            assertEquals(
                1L,
                (c.query("SELECT count(*) AS n FROM supplier_invoice WHERE dte_authorization = ?", auth).single()["n"] as Number).toLong(),
            )
        }
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    private companion object {
        const val RACES = 4
    }
}
