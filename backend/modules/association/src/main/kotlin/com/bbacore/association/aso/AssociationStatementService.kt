package com.bbacore.association.aso

import com.bbacore.association.loan.Instalment
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * UC-ASO-083 and UC-ASO-084 (BR-ASO-030, BR-ASO-034): a member's statement as at a date, and its self-contained HTML copy. Everything is read
 * from what the records stored (each payment keeps the loan's standing after it, its carry and, for an extra payment, the revised plan), so no
 * figure is worked out twice; the savings come from the member's ledger (UC-ASO-022). Only the copy writes: its log row and audit event.
 */
@Service
internal class AssociationStatementService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val savings: AssociationSavingService,
    private val collections: AsoCollectionsStore,
    private val live: AsoLoanLiveReader,
    private val loanReads: AssociationLoanReadService,
    private val journal: AssociationJournal,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun statement(
        memberId: UUID,
        date: LocalDate?,
    ): StatementResponse {
        gate.require()
        return build(memberId, date ?: clock.today())
    }

    /** UC-ASO-084: the copy, made by staff; audited because it takes the member's figures out of the system. */
    @Transactional
    fun copy(
        memberId: UUID,
        date: LocalDate?,
        session: CurrentSession,
    ): StatementCopy {
        gate.require()
        val statement = build(memberId, date ?: clock.today())
        journal.record(
            session.userId,
            "association_statement.copy",
            "ASSOCIATION_MEMBER",
            memberId,
            mapOf("number" to statement.member.number, "asOf" to statement.asOf, "loans" to statement.loans.size),
        )
        return StatementCopy("estado-de-cuenta-${statement.member.number}-${statement.asOf}.html", StatementHtml.render(statement))
    }

    private fun build(
        memberId: UUID,
        asOf: LocalDate,
    ): StatementResponse {
        val member = member(memberId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val savingsAt = savingsAt(memberId, asOf)
        val loanRows = loans(memberId, asOf)
        return StatementResponse(
            association = loanReads.companyName(),
            asOf = asOf,
            member = member,
            savings = savingsAt,
            loans = loanRows,
            totals =
                MemberStatementTotals(
                    loanBalance = loanRows.sumOf { it.standing.balance },
                    interestDue = loanRows.sumOf { it.standing.interestDue },
                    arrears = loanRows.sumOf { it.standing.arrears },
                    savingsOwn = savingsAt.balances.own,
                    savingsTotal = savingsAt.balances.total,
                ),
        )
    }

    private fun member(id: UUID): StatementMember? =
        jdbc
            .sql(
                "SELECT id, member_number, employer_code, name, position, area, status, affiliated_on, left_on FROM association_member " +
                    "WHERE tenant_id = :tenant AND id = :id",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                StatementMember(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("member_number"),
                    rs.getString("employer_code"),
                    rs.getString("name"),
                    rs.getString("position"),
                    rs.getString("area"),
                    rs.getString("status"),
                    rs.getObject("affiliated_on", LocalDate::class.java),
                    rs.getObject("left_on", LocalDate::class.java),
                )
            }.optional()
            .orElse(null)

    /** The member's ledger (UC-ASO-022) cut at the date: the voided records are out, and so are the later ones, whose balances come after. */
    private fun savingsAt(
        memberId: UUID,
        asOf: LocalDate,
    ): StatementSavings {
        val rows = savings.ledger(memberId).items.filter { it.saving.status == "REGISTRADO" && !it.saving.date.isAfter(asOf) }
        val items =
            rows.map {
                StatementSavingRow(
                    it.saving.number,
                    it.saving.kind,
                    it.saving.date,
                    it.saving.reference,
                    it.saving.ordinary,
                    it.saving.extraordinary,
                    it.saving.employer,
                    it.balance,
                )
            }
        val byKind =
            KIND_ORDER.mapNotNull { kind ->
                val of = items.filter { it.kind == kind }
                if (of.isEmpty()) {
                    null
                } else {
                    StatementKindTotals(kind, of.size, of.sumOf { it.ordinary }, of.sumOf { it.extraordinary }, of.sumOf { it.employer })
                }
            }
        return StatementSavings(items.lastOrNull()?.balance ?: SavingBalances(0, 0, 0, 0, 0), byKind, items)
    }

    /** One head per loan with a live disbursement on or before the date: `VIGENTE` or `PAGADO` now, oldest disbursement first. */
    private fun loans(
        memberId: UUID,
        asOf: LocalDate,
    ): List<StatementLoan> =
        jdbc
            .sql(
                "SELECT l.id, l.loan_number, l.contract_number, l.product, l.method, l.amount, l.rate_bps, l.term_months, " +
                    "l.disbursement_date, l.maturity_date, l.status, d.number AS d_number, d.disbursement_date AS d_date, " +
                    "d.amount AS d_amount, d.method AS d_method FROM association_loan l " +
                    "JOIN association_disbursement d ON d.tenant_id = l.tenant_id AND d.loan_id = l.id AND d.status = 'REGISTRADO' " +
                    "WHERE l.tenant_id = :tenant AND l.member_id = :member AND l.status IN ('VIGENTE', 'PAGADO') " +
                    "AND d.disbursement_date <= :asOf ORDER BY d.disbursement_date, l.loan_number, l.id",
            ).param("tenant", TenantContext.require())
            .param("member", memberId)
            .param("asOf", asOf)
            .query { rs, _ ->
                LoanHead(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("loan_number"),
                    rs.getString("contract_number"),
                    rs.getString("product"),
                    rs.getString("method"),
                    rs.getLong("amount"),
                    rs.getInt("rate_bps"),
                    rs.getObject("term_months", Int::class.javaObjectType),
                    rs.getObject("disbursement_date", LocalDate::class.java),
                    rs.getObject("maturity_date", LocalDate::class.java),
                    rs.getString("status"),
                    StatementDisbursement(
                        rs.getString("d_number"),
                        rs.getObject("d_date", LocalDate::class.java),
                        rs.getLong("d_amount"),
                        rs.getString("d_method"),
                    ),
                )
            }.list()
            .map { loan(it, asOf) }

    private fun loan(
        head: LoanHead,
        asOf: LocalDate,
    ): StatementLoan {
        val payments = payments(head.id, asOf)
        val last = payments.lastOrNull()
        val standing =
            AssociationLoanStandingResponse(
                balance = last?.balanceAfter ?: head.amount,
                interestDue = last?.interestDueAfter ?: 0,
                arrears = last?.arrearsAfter ?: 0,
                paymentsApplied = payments.size,
                instalmentsTaken = last?.takenAfter ?: 0,
            )
        val revision = payments.lastOrNull { it.revises }?.let { live.revisionRows(it.id) } ?: emptyList()
        val original = collections.originalPlan(head.id)
        val firstRevised = revision.minOfOrNull { it.number }
        val rows: List<Instalment> = if (firstRevised == null) original else original.filter { it.number < firstRevised } + revision
        return StatementLoan(
            id = head.id,
            loanNumber = head.loanNumber,
            contractNumber = head.contractNumber,
            product = head.product,
            method = head.method,
            amount = head.amount,
            rateBps = head.rateBps,
            termMonths = head.termMonths,
            plannedOn = head.plannedOn,
            maturityOn = head.maturityOn,
            status = if (head.status == "PAGADO" && standing.balance == 0L) "PAGADO" else "VIGENTE",
            disbursement = head.disbursement,
            standing = standing,
            owed =
                last
                    ?.let {
                        collections.owed(
                            it.carry,
                        )
                    }?.map { AssociationRemainingOwedResponse(it.instalment, it.dueOn, it.interest, it.capital) }
                    ?: emptyList(),
            payments = payments.map { it.row },
            planSource = if (firstRevised == null) "ORIGINAL" else "REVISED",
            nextInstalments =
                rows
                    .filter { it.number > standing.instalmentsTaken }
                    .map { LoanInstalmentResponse(it.number, it.dueOn, it.opening, it.interest, it.capital, it.payment, it.closing) },
        )
    }

    /** The loan's live payments dated on or before the date, in the order they were made: the order of their dates too (BR-ASO-022). */
    private fun payments(
        loanId: UUID,
        asOf: LocalDate,
    ): List<PaymentAt> =
        jdbc
            .sql(
                "SELECT p.id, p.number, p.kind, p.paid_on, p.reference, p.instalment, p.amount, p.interest, p.capital, " +
                    "p.balance_after, p.interest_due_after, p.arrears_after, p.taken_after, p.carry_after::text AS carry, " +
                    "EXISTS (SELECT 1 FROM association_loan_plan_revision r " +
                    "WHERE r.tenant_id = p.tenant_id AND r.payment_id = p.id) AS revises " +
                    "FROM association_loan_payment p WHERE p.tenant_id = :tenant AND p.loan_id = :loan AND p.status = 'REGISTRADO' " +
                    "AND p.paid_on <= :asOf ORDER BY p.seq, p.id",
            ).param("tenant", TenantContext.require())
            .param("loan", loanId)
            .param("asOf", asOf)
            .query { rs, _ ->
                val balanceAfter = rs.getLong("balance_after")
                PaymentAt(
                    id = rs.getObject("id", UUID::class.java),
                    balanceAfter = balanceAfter,
                    interestDueAfter = rs.getLong("interest_due_after"),
                    arrearsAfter = rs.getLong("arrears_after"),
                    takenAfter = rs.getInt("taken_after"),
                    carry = rs.getString("carry"),
                    revises = rs.getBoolean("revises"),
                    row =
                        StatementPayment(
                            rs.getString("number"),
                            rs.getString("kind"),
                            rs.getObject("paid_on", LocalDate::class.java),
                            rs.getString("reference"),
                            rs.getObject("instalment", Int::class.javaObjectType),
                            rs.getLong("amount"),
                            rs.getLong("interest"),
                            rs.getLong("capital"),
                            balanceAfter,
                        ),
                )
            }.list()

    private class LoanHead(
        val id: UUID,
        val loanNumber: String,
        val contractNumber: String?,
        val product: String,
        val method: String,
        val amount: Long,
        val rateBps: Int,
        val termMonths: Int?,
        val plannedOn: LocalDate,
        val maturityOn: LocalDate?,
        val status: String,
        val disbursement: StatementDisbursement,
    )

    private class PaymentAt(
        val id: UUID,
        val balanceAfter: Long,
        val interestDueAfter: Long,
        val arrearsAfter: Long,
        val takenAfter: Int,
        val carry: String,
        val revises: Boolean,
        val row: StatementPayment,
    )

    private companion object {
        val KIND_ORDER = listOf("PLANILLA", "DEPOSITO", "RETIRO")
    }
}
