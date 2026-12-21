package com.bbacore.association.aso

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * UC-ASO-086 (BR-ASO-026): the HR deduction summary of a month: each lot of the month (not the cancelled) with, per member, what the lot asked
 * and what HR took, the difference and its reason. Nothing is worked out: the asked amount is the lot's frozen row, the deduction is the
 * applied lot's `LOTE` payment (or, before the apply, the lot's last return's deduction), and the reason is the one stored with it.
 */
@Service
internal class AssociationDeductionSummaryService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val lots: AssociationLotStore,
) {
    @Transactional(readOnly = true)
    fun summary(month: String): DeductionSummaryResponse {
        gate.require()
        val records =
            jdbc
                .sql(
                    "SELECT id FROM association_lot WHERE tenant_id = :tenant AND month = :month AND status <> 'ANULADO' ORDER BY number, id",
                ).param("tenant", TenantContext.require())
                .param("month", month)
                .query(UUID::class.java)
                .list()
                .filterNotNull()
                .map { lots.require(it) }
        val result = records.map { lot(it) }
        val applied = result.filter { it.source == "APPLIED" }.flatMap { it.rows }
        return DeductionSummaryResponse(
            month = month,
            lots = result,
            totals =
                SummaryTotals(
                    expected = result.sumOf { it.expectedTotal },
                    deducted = applied.sumOf { it.deducted ?: 0 },
                    difference = applied.sumOf { it.difference ?: 0 },
                    rowsWithDifference = applied.count { (it.difference ?: 0) != 0L },
                ),
        )
    }

    private fun lot(lot: LotRecord): SummaryLot {
        val frozen = lots.rows(lot).map { lots.row(it) }
        val taken: Map<UUID, Pair<Long, String?>>
        val source: String
        if (lot.status == "APLICADO") {
            source = "APPLIED"
            taken = payments(lot.id)
        } else {
            val last = lots.lastReturn(lot.id)
            val deductions = last?.let { lots.deductions(it) }.orEmpty()
            source = if (deductions.isEmpty()) "NONE" else "RETURN"
            taken = deductions.associate { it.loanId to (it.deducted to it.reason) }
        }
        val rows =
            frozen
                .map {
                    val deduction = taken[it.loanId]
                    SummaryRow(
                        it.loanId,
                        it.loanNumber,
                        it.memberCode,
                        it.memberName,
                        it.expected,
                        deduction?.first,
                        deduction?.let { d -> d.first - it.expected },
                        deduction?.second,
                        it.exceptionId,
                    )
                }.sortedWith(compareBy({ it.memberCode }, { it.loanNumber }, { it.loanId }))
        return SummaryLot(
            lot.id,
            lot.number,
            lot.status,
            source,
            lot.sentReference,
            lot.appliedAt,
            lot.expectedTotal,
            if (source == "NONE") null else rows.sumOf { it.deducted ?: 0 },
            rows,
        )
    }

    /** What the applied lot's payments took per loan, and the reason each carries. */
    private fun payments(lotId: UUID): Map<UUID, Pair<Long, String?>> =
        jdbc
            .sql(
                "SELECT loan_id, amount, reason FROM association_loan_payment WHERE tenant_id = :tenant AND lot_id = :lot " +
                    "AND status = 'REGISTRADO' ORDER BY loan_id, id",
            ).param("tenant", TenantContext.require())
            .param("lot", lotId)
            .query { rs, _ -> rs.getObject("loan_id", UUID::class.java) to (rs.getLong("amount") to rs.getString("reason")) }
            .list()
            .toMap()
}
