package com.bbacore.payroll.prl.control

import com.bbacore.payroll.prl.LotStatus
import com.bbacore.payroll.prl.RunStatus
import java.util.UUID

/**
 * UC-PRL-094, BR-PRL-063: the figures and the `state` of the payment-control report, a pure function of what the service reads (so a
 * unit test proves each state). Integer cents throughout.
 */
internal object PaymentControlFigures {
    /** A lot of the run that is not void. */
    class LotIn(
        val id: UUID,
        val number: String,
        val status: LotStatus,
    )

    /** One line of a lot: an employee's net in it. */
    class LineIn(
        val lotId: UUID,
        val fileId: UUID,
        val net: Long,
    )

    /** An employee's net of `payroll_posted_line`; [lotId] is null for the lines of a legacy or zero-net run and of an advance. */
    class PostedIn(
        val fileId: UUID,
        val lotId: UUID?,
        val net: Long,
    )

    class Input(
        val status: RunStatus,
        /** The recipients' snapshot, by labour file, already 0 for a run that is not approved. */
        val authorised: Map<UUID, Long>,
        val lots: List<LotIn>,
        val lines: List<LineIn>,
        val posted: List<PostedIn>,
        /** The labour files with a live case that is not released. */
        val openCases: Set<UUID>,
        /** The labour files, in the order the rows are answered. */
        val order: Comparator<UUID>,
    )

    class Row(
        val fileId: UUID,
        val authorised: Long,
        val batched: Long?,
        val posted: Long,
        val lots: List<PaymentControlEmployeeLot>,
    ) {
        val difference: Long get() = authorised - posted
    }

    class Built(
        val rows: List<Row>,
        val totals: PaymentControlTotals,
        val state: PaymentControlState,
    )

    /** The states of a run that Gerencia has approved (a voided run was approved first). */
    val APPROVED = setOf(RunStatus.APROBADA, RunStatus.CERRADA, RunStatus.PAGADA, RunStatus.ANULADA)

    fun build(input: Input): Built {
        val voided = input.status == RunStatus.ANULADA
        val hasLots = input.lots.isNotEmpty()
        val lotById = input.lots.associateBy { it.id }
        val linesByFile = input.lines.groupBy { it.fileId }
        // A line with no lot (a legacy or zero-net run, an advance) belongs to the employee's paid lot when there is exactly one.
        val paidLotOf =
            linesByFile.mapValues { (_, lines) ->
                lines.filter { lotById[it.lotId]?.status == LotStatus.PAGADO }.map { it.lotId }.singleOrNull()
            }
        val postedByFile = if (voided) emptyMap() else input.posted.groupBy { it.fileId }
        val files =
            (input.authorised.keys + linesByFile.keys + postedByFile.keys)
                .sortedWith(input.order)
        val rows =
            files.map { file ->
                val lines = linesByFile[file].orEmpty()
                val posted = postedByFile[file].orEmpty()
                val perLot =
                    input.lots.mapNotNull { lot ->
                        val batched = lines.filter { it.lotId == lot.id }.sumOf { it.net }
                        val here = posted.filter { it.lotId == lot.id || (it.lotId == null && paidLotOf[file] == lot.id) }.sumOf { it.net }
                        if (lines.none { it.lotId == lot.id } && here == 0L) {
                            null
                        } else {
                            PaymentControlEmployeeLot(lot.id, lot.number, batched, here)
                        }
                    }
                Row(
                    fileId = file,
                    authorised = input.authorised[file] ?: 0L,
                    batched = if (hasLots) lines.sumOf { it.net } else null,
                    posted = posted.sumOf { it.net },
                    lots = perLot,
                )
            }
        val totals =
            PaymentControlTotals(
                authorised = rows.sumOf { it.authorised },
                batched = if (hasLots) rows.sumOf { it.batched ?: 0L } else null,
                posted = rows.sumOf { it.posted },
                difference = rows.sumOf { it.difference },
            )
        return Built(rows, totals, stateOf(input, rows, totals, linesByFile))
    }

    private fun stateOf(
        input: Input,
        rows: List<Row>,
        totals: PaymentControlTotals,
        linesByFile: Map<UUID, List<LineIn>>,
    ): PaymentControlState {
        if (input.status == RunStatus.ANULADA) return PaymentControlState.VOIDED
        if (input.status !in APPROVED) return PaymentControlState.PENDING_AUTHORISATION
        if (totals.authorised == 0L) return PaymentControlState.NO_DISBURSEMENT
        val paid =
            input.lots
                .filter { it.status == LotStatus.PAGADO }
                .map { it.id }
                .toSet()
        // DIFFERENCE wins (V338 L39199-39201): an employee with no open case whose batch is not what was authorised, or whose paid line
        // is not what the books hold. The comparison skips an employee with an open case: the case explains it.
        val paidNet = { file: UUID -> linesByFile[file].orEmpty().filter { it.lotId in paid }.sumOf { it.net } }
        val different =
            rows.any { row ->
                row.fileId !in input.openCases &&
                    ((row.batched != null && row.batched != row.authorised) || (paid.isNotEmpty() && row.posted != paidNet(row.fileId)))
            }
        if (different) return PaymentControlState.DIFFERENCE
        if (input.lots.isEmpty()) {
            // A legacy run has no lot: it is paid when the books hold every authorised net, otherwise the lot is missing.
            val settled = rows.all { it.authorised == 0L || it.posted == it.authorised }
            return if (settled && input.openCases.isEmpty()) PaymentControlState.PAID else PaymentControlState.PENDING_LOT
        }
        if (paid.isEmpty()) return PaymentControlState.PENDING_PAYMENT
        val unpaidLot = input.lots.any { it.status == LotStatus.POR_PAGAR }
        val unposted = rows.any { it.authorised > 0 && it.posted == 0L }
        return if (unpaidLot || input.openCases.isNotEmpty() || unposted) PaymentControlState.PARTIAL_PAYMENT else PaymentControlState.PAID
    }
}
