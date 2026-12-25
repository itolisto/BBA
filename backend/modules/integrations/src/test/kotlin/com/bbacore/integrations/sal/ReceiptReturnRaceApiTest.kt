package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The races of UC-SAL-011 and UC-SAL-012 (TC-SAL-011-13, TC-SAL-012-06, TC-SAL-012-11): the lock order as built (UseCase-SAL.md, "The
 * returned cheques", "Lock order") against every writer a return or its void meets. A return and its void take the receipt first,
 * then its sales in id order, then the customer, then (from a line) the statement and the line in treasury's order; a receipt and a
 * sale's void take the sale and never a receipt; treasury's writers take the statement and never a row of `sales`. No pair deadlocks
 * (a lock wait past the timeout would answer 503), and each answer is one of the two orders'.
 */
class ReceiptReturnRaceApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private fun returns(c: SalesCompany): Returns = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun day(n: Int): LocalDate = LocalDate.of(2026, 11, n)

    private fun code(answer: ResultActions): String? = runCatching { answer.read<String>("$.code") }.getOrNull()

    /** No sale's posted receipts above its total, and the stored balances equal the documents (C-005). */
    private fun consistent(c: SalesCompany) {
        assertEquals(
            emptyList<Map<String, Any?>>(),
            c.query(
                "SELECT s.id FROM sale s JOIN receipt_application x ON x.sale_id = s.id JOIN receipt t ON t.id = x.receipt_id " +
                    "WHERE t.status = 'CONTABILIZADO' GROUP BY s.id, s.total HAVING sum(x.amount) > s.total",
            ),
        )
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-011-13 a return and the receipts' writers at once`() {
        repeat(RACES) {
            val c = company()
            val r = returns(c)
            val d = r.desk
            listOf(r.treasurer, r.finance, d.treasurer, d.finance).forEach { it.hashCode() } // signed in before the races
            // R's return and a new receipt of the rest of its sale, at once: both pass, the sale owes 60 000 in either order.
            val sale = r.sale(100_000)
            val returning = r.cheque(listOf(sale to 60_000L))
            val (returned, recorded) =
                d.concurrently(
                    { r.returnOf(returning) },
                    { d.record(d.body(listOf(sale to 40_000L), form = "TRANSFERENCIA", bank = c.bank)) },
                )
            assertEquals(listOf(200, 201), listOf(returned.httpStatus(), recorded.httpStatus()), "${returned.body()} ${recorded.body()}")
            assertEquals(60_000L, r.saleBalance(sale))
            // S's return and S's void (UC-SAL-010), at once: exactly one passes.
            val s = r.cheque(listOf(r.sale(50_000) to 50_000L))
            val version = r.version(s)
            val (returnAnswer, voidAnswer) =
                d.concurrently(
                    { r.returnOf(s, version = version) },
                    { d.void(s, version = version) },
                )
            val pair = listOf(returnAnswer, voidAnswer)
            assertEquals(1, pair.count { it.httpStatus() == 200 }, pair.joinToString { it.body() })
            val loser = pair.single { it.httpStatus() != 200 }
            assertTrue(
                (loser.httpStatus() == 409 && code(loser) == "SAL_RECEIPT_STATUS_INVALID") || loser.httpStatus() == 412,
                loser.body(),
            )
            // Two returns of one receipt at once, by two people: one passes.
            val twice = r.cheque(listOf(r.sale(30_000) to 30_000L))
            val again = r.version(twice)
            val both =
                d.concurrently(
                    { r.returnOf(twice, version = again) },
                    { r.returnOf(twice, version = again, by = r.finance) },
                )
            assertEquals(1, both.count { it.httpStatus() == 200 }, both.joinToString { it.body() })
            assertTrue(both.single { it.httpStatus() != 200 }.httpStatus() in setOf(409, 412))
            assertEquals(1, r.returnsOf(twice).size)
            consistent(c)
        }
    }

    @Test
    fun `TC-SAL-011-13 a return from a line and the statement's writers at once`() {
        repeat(RACES) {
            val c = company()
            val r = returns(c)
            val d = r.desk
            listOf(r.treasurer, r.finance).forEach { it.hashCode() }
            val first = r.cheque(listOf(r.sale(1_400_000, date = day(22)) to 1_400_000L), date = day(22))
            val second = r.cheque(listOf(r.sale(1_300_000, date = day(22)) to 1_300_000L), date = day(22))
            val s = r.statement(listOf(day(24) to -1_400_000L, day(24) to -1_300_000L, day(25) to 5L, day(25) to 7L))
            val five = r.bookItem(5, day(25))
            val seven = r.bookItem(7, day(25))
            val removable =
                UUID.fromString(r.match(s, listOf(r.lineId(s, 7)), listOf(seven to 1)).andExpect(status().isCreated).read("$.id"))
            // A return from a line and a match of another line of the same statement.
            val withMatch =
                d
                    .concurrently(
                        { r.returnOf(first, r.body(line = r.lineId(s, -1_400_000))) },
                        { r.match(s, listOf(r.lineId(s, 5)), listOf(five to 1)) },
                    ).map { it.httpStatus() }
            assertEquals(listOf(200, 201), withMatch, "a return from a line and a match of the same statement")
            // A return from a line and a match's removal on the same statement.
            val withRemoval =
                d
                    .concurrently(
                        { r.returnOf(second, r.body(line = r.lineId(s, -1_300_000))) },
                        { r.unmatch(s, removable) },
                    ).map { it.httpStatus() }
            assertEquals(listOf(200, 200), withRemoval, "a return from a line and a match's removal")
            // A return from a line and the close of its statement: the close first (the return finds it closed) or the return first
            // (the close's version is stale).
            val c2 = company()
            val r2 = returns(c2)
            listOf(r2.treasurer).forEach { it.hashCode() }
            val third = r2.cheque(listOf(r2.sale(900_000, date = day(22)) to 900_000L), date = day(22))
            val alone = r2.statement(listOf(day(24) to -900_000L))
            val version = r2.statementVersion(alone)
            val raced =
                r2.desk.concurrently(
                    { r2.returnOf(third, r2.body(line = r2.lineId(alone, -900_000))) },
                    { r2.close(alone, -900_000, version = version) },
                )
            val (returned, close) = raced.map { it.httpStatus() }
            assertTrue(
                (returned == 200 && close == 412) || (close == 200 && returned == 409 && code(raced[0]) == "TRE_STATEMENT_STATUS_INVALID"),
                "return $returned, close $close: ${raced.joinToString { it.body() }}",
            )
            consistent(c)
            consistent(c2)
        }
    }

    @Test
    fun `TC-SAL-012-06 a return's void and a new posting from its line at once`() {
        repeat(RACES) {
            val c = company()
            val r = returns(c)
            listOf(r.treasurer, r.finance).forEach { it.hashCode() }
            val id = r.cheque(listOf(r.sale(1_400_000, date = day(22)) to 1_400_000L), date = day(22))
            val s = r.statement(listOf(day(24) to -1_400_000L))
            val line = r.lineId(s, -1_400_000)
            r.returned(id, r.body(line = line))
            // The match removed first, so the line is pending and still claimed by the return.
            r.unmatch(s, checkNotNull(r.matchOf(line))).andExpect(status().isOk)
            val version = r.version(id)
            val (void, posting) =
                r.desk.concurrently(
                    { r.voidReturn(id, version = version) },
                    { r.movementFrom(s, line) },
                )
            assertEquals(200, void.httpStatus(), void.body())
            assertTrue(
                posting.httpStatus() == 201 ||
                    (posting.httpStatus() == 409 && posting.body().contains("\"documentType\":\"RECEIPT_RETURN\"")),
                posting.body(),
            )
            // Once the void committed, the line takes its posting.
            if (posting.httpStatus() != 201) r.movementFrom(s, line).andExpect(status().isCreated)
            assertEquals("BANK_MOVEMENT", r.liveClaim(line)?.first)
            consistent(c)
        }
    }

    @Test
    fun `TC-SAL-012-11 a return's void and the sales' writers at once`() {
        repeat(RACES) {
            val c = company()
            val r = returns(c)
            val d = r.desk
            listOf(r.treasurer, r.finance, d.treasurer, c.finance).forEach { it.hashCode() }
            // R's return void and a new receipt of the whole sale at once: exactly one passes, the other is above the balance.
            val sale = r.sale(100_000)
            val first = r.cheque(listOf(sale to 100_000L))
            r.returned(first)
            val version = r.version(first)
            val (voided, recorded) =
                d.concurrently(
                    { r.voidReturn(first, version = version) },
                    { d.record(d.body(listOf(sale to 100_000L), form = "TRANSFERENCIA", bank = c.bank)) },
                )
            val statuses = listOf(voided.httpStatus(), recorded.httpStatus())
            assertTrue(statuses == listOf(200, 422) || statuses == listOf(422, 201), "$statuses ${voided.body()} ${recorded.body()}")
            assertEquals("SAL_RECEIPT_ABOVE_BALANCE", code(if (statuses[0] == 422) voided else recorded))
            assertEquals(0L, r.saleBalance(sale))
            // S's return void and S's sale's void (UC-SAL-004) at once: the return's void first (both pass, and the sale's void moves
            // its receipt to what is owed) or the sale's void request first (the sale is no longer collectable).
            val other = r.sale(80_000)
            val second = r.cheque(listOf(other to 80_000L))
            r.returned(second)
            val receiptVersion = r.version(second)
            val saleVersion = c.version(other)
            val (returnVoid, saleVoid) =
                d.concurrently(
                    { r.voidReturn(second, version = receiptVersion) },
                    { c.void(other, version = saleVersion) },
                )
            assertEquals(200, saleVoid.httpStatus(), saleVoid.body())
            val owed =
                c
                    .query("SELECT coalesce(sum(amount), 0) AS n FROM customer_refund_movement WHERE sale_id = ?::uuid", other)
                    .single()["n"]
                    .long()
            if (returnVoid.httpStatus() == 200) {
                assertEquals(80_000L, owed)
            } else {
                assertEquals(409 to "SAL_SALE_NOT_COLLECTABLE", returnVoid.httpStatus() to code(returnVoid), returnVoid.body())
                assertEquals(0L, owed)
            }
            consistent(c)
        }
    }

    private companion object {
        const val RACES = 3
    }
}
