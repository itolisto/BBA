package com.bbacore.payroll.prl.control

import com.bbacore.payroll.prl.LotStatus
import com.bbacore.payroll.prl.RunStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.UUID

/** UC-PRL-094 (BR-PRL-063): the figures and the state of the report, as a pure function of what the service reads. */
class PaymentControlFiguresTest {
    private val a = UUID.fromString("00000000-0000-7000-8000-00000000000a")
    private val b = UUID.fromString("00000000-0000-7000-8000-00000000000b")
    private val lotOne = UUID.fromString("00000000-0000-7000-8000-0000000000c1")
    private val lotTwo = UUID.fromString("00000000-0000-7000-8000-0000000000c2")

    private fun input(
        status: RunStatus = RunStatus.APROBADA,
        authorised: Map<UUID, Long> = mapOf(a to 440_000L, b to 440_000L),
        lots: List<PaymentControlFigures.LotIn> = emptyList(),
        lines: List<PaymentControlFigures.LineIn> = emptyList(),
        posted: List<PaymentControlFigures.PostedIn> = emptyList(),
        open: Set<UUID> = emptySet(),
    ) = PaymentControlFigures.Input(status, authorised, lots, lines, posted, open, compareBy { it })

    private fun lot(
        id: UUID,
        status: LotStatus,
    ) = PaymentControlFigures.LotIn(id, "LOT-$id", status)

    private fun line(
        lot: UUID,
        file: UUID,
        net: Long,
    ) = PaymentControlFigures.LineIn(lot, file, net)

    private fun posted(
        file: UUID,
        lot: UUID?,
        net: Long,
    ) = PaymentControlFigures.PostedIn(file, lot, net)

    private fun state(input: PaymentControlFigures.Input) = PaymentControlFigures.build(input).state

    @Test
    fun `TC-PRL-094-01 a paid run reconciles to the cent`() {
        val built =
            PaymentControlFigures.build(
                input(
                    status = RunStatus.PAGADA,
                    lots = listOf(lot(lotOne, LotStatus.PAGADO)),
                    lines = listOf(line(lotOne, a, 440_000), line(lotOne, b, 440_000)),
                    posted = listOf(posted(a, lotOne, 440_000), posted(b, lotOne, 440_000)),
                ),
            )
        assertEquals(PaymentControlState.PAID, built.state)
        assertEquals(listOf(0L, 0L), built.rows.map { it.difference })
        assertEquals(880_000L, built.totals.authorised)
        assertEquals(880_000L, built.totals.batched)
        assertEquals(880_000L, built.totals.posted)
        assertEquals(0L, built.totals.difference)
    }

    @Test
    fun `TC-PRL-094-02 before the approval nothing is authorised`() {
        for (status in listOf(RunStatus.BORRADOR, RunStatus.EN_REVISION, RunStatus.VALIDADA, RunStatus.DESCARTADA)) {
            assertEquals(PaymentControlState.PENDING_AUTHORISATION, state(input(status = status, authorised = mapOf(a to 0L, b to 0L))))
        }
    }

    @Test
    fun `an approved run with nothing to pay, a voided run, and a run with no lot`() {
        assertEquals(PaymentControlState.NO_DISBURSEMENT, state(input(status = RunStatus.CERRADA, authorised = mapOf(a to 0L))))
        val voided = PaymentControlFigures.build(input(status = RunStatus.ANULADA, posted = listOf(posted(a, lotOne, 440_000))))
        assertEquals(PaymentControlState.VOIDED, voided.state)
        assertEquals(0L, voided.totals.posted)
        assertEquals(880_000L, voided.totals.authorised)
        assertEquals(PaymentControlState.PENDING_LOT, state(input()))
        // A legacy run: no lot, the books hold every authorised net.
        assertEquals(
            PaymentControlState.PAID,
            state(input(status = RunStatus.PAGADA, posted = listOf(posted(a, null, 440_000), posted(b, null, 440_000)))),
        )
    }

    @Test
    fun `TC-PRL-094-03 TC-PRL-094-04 a lot to pay, and a held case that explains what is missing`() {
        val waiting =
            PaymentControlFigures.build(
                input(
                    lots = listOf(lot(lotOne, LotStatus.POR_PAGAR)),
                    lines = listOf(line(lotOne, a, 440_000), line(lotOne, b, 440_000)),
                ),
            )
        assertEquals(PaymentControlState.PENDING_PAYMENT, waiting.state)
        assertEquals(listOf(440_000L, 440_000L), waiting.rows.map { it.difference })
        val held =
            input(
                lots = listOf(lot(lotOne, LotStatus.PAGADO)),
                lines = listOf(line(lotOne, a, 440_000)),
                posted = listOf(posted(a, lotOne, 440_000)),
                open = setOf(b),
            )
        val built = PaymentControlFigures.build(held)
        assertEquals(PaymentControlState.PARTIAL_PAYMENT, built.state)
        assertEquals(0L, built.rows.single { it.fileId == b }.batched)
        assertEquals(440_000L, built.totals.difference)
        // Without the case the same figures are a difference.
        assertEquals(PaymentControlState.DIFFERENCE, state(input(lots = held.lots, lines = held.lines, posted = held.posted)))
    }

    @Test
    fun `TC-PRL-094-05 a released case paid in a second lot, TC-PRL-094-06 a batch moved by a cent`() {
        val released =
            PaymentControlFigures.build(
                input(
                    status = RunStatus.PAGADA,
                    lots = listOf(lot(lotOne, LotStatus.PAGADO), lot(lotTwo, LotStatus.PAGADO)),
                    lines = listOf(line(lotOne, a, 440_000), line(lotTwo, b, 440_000)),
                    posted = listOf(posted(a, lotOne, 440_000), posted(b, lotTwo, 440_000)),
                ),
            )
        assertEquals(PaymentControlState.PAID, released.state)
        assertEquals(
            listOf(lotTwo),
            released.rows
                .single { it.fileId == b }
                .lots
                .map { it.lotId },
        )
        assertEquals(
            PaymentControlState.DIFFERENCE,
            state(
                input(
                    lots = listOf(lot(lotOne, LotStatus.POR_PAGAR)),
                    lines = listOf(line(lotOne, a, 440_001), line(lotOne, b, 440_000)),
                ),
            ),
        )
        // A paid line the books do not hold in full.
        assertEquals(
            PaymentControlState.DIFFERENCE,
            state(
                input(
                    lots = listOf(lot(lotOne, LotStatus.PAGADO)),
                    lines = listOf(line(lotOne, a, 440_000), line(lotOne, b, 440_000)),
                    posted = listOf(posted(a, lotOne, 440_000), posted(b, lotOne, 439_999)),
                ),
            ),
        )
    }

    @Test
    fun `an advance's posted lines carry no lot and count for the employee's paid lot`() {
        val built =
            PaymentControlFigures.build(
                input(
                    status = RunStatus.PAGADA,
                    lots = listOf(lot(lotOne, LotStatus.PAGADO)),
                    lines = listOf(line(lotOne, a, 440_000), line(lotOne, b, 440_000)),
                    posted = listOf(posted(a, null, 440_000), posted(b, null, 440_000)),
                ),
            )
        assertEquals(PaymentControlState.PAID, built.state)
        assertEquals(listOf(440_000L, 440_000L), built.rows.map { it.lots.single().posted })
    }
}
