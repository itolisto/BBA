package com.bbacore.association.aso

import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/**
 * What the collections add to a loan once it is `VIGENTE` or `PAGADO` (UC-ASO-043 from S5, UC-ASO-078): its standing, its payments, its
 * exceptions, the lot that holds it and where its live plan comes from (BR-ASO-023). Plain reads in the caller's transaction.
 */
@Component
internal class AsoLoanLiveReader(
    private val jdbc: JdbcClient,
    private val collections: AsoCollectionsStore,
    private val exceptions: AssociationExceptionService,
) {
    /** The detail with the live fields: a loan before its disbursement has none but the lot's (which it cannot be in). */
    fun add(
        row: LoanRow,
        detail: AssociationLoanResponse,
    ): AssociationLoanResponse {
        if (row.status != "VIGENTE" && row.status != "PAGADO") return detail
        val standing = collections.standing(row.id)
        return detail.copy(
            standing =
                AssociationLoanStandingResponse(
                    standing.standing.balance,
                    standing.standing.interestDue,
                    standing.standing.arrears,
                    standing.applied,
                    standing.standing.taken,
                ),
            payments = payments(row.id),
            exceptions = exceptions.forLoan(row.id),
            openLot = collections.holdingLot(row.id)?.let { holding(it) },
            planSource = if (revisedBy(row.id) != null) "REVISED" else "ORIGINAL",
        )
    }

    private fun holding(lot: HoldingLot): AssociationLotOpenResponse {
        val status =
            jdbc
                .sql("SELECT status FROM association_lot WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", lot.id)
                .query(String::class.java)
                .single()
        return AssociationLotOpenResponse(lot.id, lot.number, status)
    }

    private fun payments(loanId: UUID): List<AssociationLoanPaymentRow> =
        jdbc
            .sql(
                "SELECT id, number, kind, lot_id, exception_id, paid_on, reference, instalment, planned, requested, amount, interest, " +
                    "capital, reason, status, voided_at, voided_by, created_by, created_at, version FROM association_loan_payment " +
                    "WHERE tenant_id = :tenant AND loan_id = :loan ORDER BY seq DESC, id DESC",
            ).param("tenant", TenantContext.require())
            .param("loan", loanId)
            .query { rs, _ ->
                AssociationLoanPaymentRow(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    rs.getString("kind"),
                    rs.getObject("lot_id", UUID::class.java),
                    rs.getObject("exception_id", UUID::class.java),
                    rs.getObject("paid_on", LocalDate::class.java),
                    rs.getString("reference"),
                    rs.getObject("instalment", Int::class.javaObjectType),
                    rs.getLong("planned"),
                    rs.getLong("requested"),
                    rs.getLong("amount"),
                    rs.getLong("interest"),
                    rs.getLong("capital"),
                    rs.getString("reason"),
                    rs.getString("status"),
                    rs.instantOrNull("voided_at"),
                    rs.getObject("voided_by", UUID::class.java),
                    rs.getObject("created_by", UUID::class.java),
                    checkNotNull(rs.instantOrNull("created_at")),
                    rs.getLong("version"),
                )
            }.list()

    /** The rows of the plan that the extra payment [paymentId] revised the loan to, in instalment order (BR-ASO-023). */
    fun revisionRows(paymentId: UUID): List<com.bbacore.association.loan.Instalment> =
        jdbc
            .sql(
                "SELECT number, due_on, opening, interest, capital, payment, closing FROM association_loan_plan_revision " +
                    "WHERE tenant_id = :tenant AND payment_id = :payment ORDER BY number",
            ).param("tenant", TenantContext.require())
            .param("payment", paymentId)
            .query { rs, _ ->
                com.bbacore.association.loan.Instalment(
                    rs.getInt("number"),
                    rs.getObject("due_on", LocalDate::class.java),
                    rs.getLong("opening"),
                    rs.getLong("interest"),
                    rs.getLong("capital"),
                    rs.getLong("payment"),
                    rs.getLong("closing"),
                )
            }.list()

    /** The loan's last live extra payment that shortened the plan: the live plan is its revision (BR-ASO-023); null for the original. */
    fun revisedBy(loanId: UUID): UUID? =
        jdbc
            .sql(
                "SELECT p.id FROM association_loan_payment p WHERE p.tenant_id = " +
                    ":tenant AND p.loan_id = :loan AND p.status = 'REGISTRADO' " +
                    "AND EXISTS (SELECT 1 FROM association_loan_plan_revision r WHERE r.tenant_id = p.tenant_id AND r.payment_id = p.id) " +
                    "ORDER BY p.seq DESC LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("loan", loanId)
            .query(UUID::class.java)
            .optional()
            .orElse(null)
}

/** UC-ASO-078: the loan's live plan, read in one transaction. */
@Component
internal class AsoRemainingPlan(
    private val collections: AsoCollectionsStore,
    private val live: AsoLoanLiveReader,
) {
    fun of(row: LoanRow): AssociationRemainingPlanResponse {
        if (row.status != "VIGENTE" && row.status != "PAGADO") throw loanStatusInvalid(row, "REMAINING_PLAN")
        val standing = collections.standing(row.id)
        val revisedBy = live.revisedBy(row.id)
        val revision = revisedBy?.let { live.revisionRows(it) } ?: emptyList()
        val original = collections.originalPlan(row.id)
        val firstRevised = revision.minOfOrNull { it.number }
        val rows = if (firstRevised == null) original else original.filter { it.number < firstRevised } + revision
        val owed = collections.lastLive(row.id)?.owed ?: emptyList()
        val owedNumbers = owed.map { it.instalment }.toSet()
        val taken = standing.standing.taken
        val instalments =
            rows.map {
                val status =
                    when {
                        it.number > taken -> "PENDING"
                        it.number in owedNumbers -> "OWED"
                        else -> "TAKEN"
                    }
                AssociationRemainingInstalmentResponse(
                    it.number,
                    it.dueOn,
                    it.opening,
                    it.interest,
                    it.capital,
                    it.payment,
                    it.closing,
                    status,
                )
            }
        val pending = instalments.filter { it.status == "PENDING" }
        return AssociationRemainingPlanResponse(
            row.id,
            checkNotNull(row.loanNumber),
            if (revisedBy != null) "REVISED" else "ORIGINAL",
            revisedBy,
            AssociationLoanStandingResponse(
                standing.standing.balance,
                standing.standing.interestDue,
                standing.standing.arrears,
                standing.applied,
                taken,
            ),
            instalments,
            owed.map { AssociationRemainingOwedResponse(it.instalment, it.dueOn, it.interest, it.capital) },
            AssociationRemainingTotalsResponse(pending.sumOf { it.interest }, pending.sumOf { it.capital }, pending.sumOf { it.payment }),
        )
    }
}
