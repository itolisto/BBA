package com.bbacore.purchasing.pay

import com.bbacore.ledger.api.Postings
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/** What the screens add to a salary advance: its [discountDate], whether payroll may take it ([confirmed]) and payroll's side. */
internal class SalaryAdvanceView(
    val discountDate: LocalDate,
    val confirmed: Boolean,
    val payroll: SalaryAdvancePayroll?,
)

/**
 * UC-PAY-061, UC-PAY-048, UC-PAY-068 as revised (BR-PAY-054): the salary advances' payroll state, read in one statement for a page. A
 * read, no lock. `confirmed` is the live payment's: a cheque, or a transfer whose bank reference is recorded.
 */
@Component
internal class SalaryAdvanceStates(
    private val jdbc: JdbcClient,
    private val postings: Postings,
) {
    private class Fact(
        val id: UUID,
        val status: String,
        val discountDate: LocalDate,
        val method: String?,
        val reference: String?,
        val runNumber: String?,
        val decision: String?,
        val reason: String?,
        val decisionStatus: String?,
        val entryId: UUID?,
    )

    /** The salary advances among [ids] (the others are absent). */
    fun of(ids: Collection<UUID>): Map<UUID, SalaryAdvanceView> {
        if (ids.isEmpty()) return emptyMap()
        val facts =
            jdbc
                .sql(
                    "SELECT a.id, a.status, a.discount_date, p.method, p.reference, d.run_number, d.decision, d.reason, " +
                        "d.status AS decision_status, d.entry_id FROM advance a " +
                        "LEFT JOIN LATERAL (SELECT sp.method, sp.reference FROM supplier_payment_line l " +
                        "JOIN supplier_payment sp ON sp.tenant_id = l.tenant_id AND sp.id = l.payment_id " +
                        "WHERE l.tenant_id = a.tenant_id AND l.advance_id = a.id " +
                        "AND sp.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') LIMIT 1) p ON true " +
                        "LEFT JOIN LATERAL (SELECT x.run_number, x.decision, x.reason, x.status, x.entry_id " +
                        "FROM salary_advance_decision x " +
                        "WHERE x.tenant_id = a.tenant_id AND x.advance_id = a.id AND x.status <> 'LIBERADA' " +
                        "ORDER BY (x.decision = 'DESCONTAR') DESC, x.decided_at DESC LIMIT 1) d ON true " +
                        "WHERE a.tenant_id = :tenant AND a.kind = 'SUELDO' AND a.id = ANY(:ids)",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
                .query { rs, _ ->
                    Fact(
                        id = rs.getObject("id", UUID::class.java),
                        status = rs.getString("status"),
                        discountDate = rs.getObject("discount_date", LocalDate::class.java),
                        method = rs.getString("method"),
                        reference = rs.getString("reference"),
                        runNumber = rs.getString("run_number"),
                        decision = rs.getString("decision"),
                        reason = rs.getString("reason"),
                        decisionStatus = rs.getString("decision_status"),
                        entryId = rs.getObject("entry_id", UUID::class.java),
                    )
                }.list()
        val entries = postings.states(facts.mapNotNull { it.entryId }.distinct())
        return facts.associate { fact ->
            val confirmed = fact.method == "CHEQUE" || fact.reference != null
            val payroll =
                when {
                    fact.status == "LIQUIDADO" ->
                        SalaryAdvancePayroll(
                            "DESCONTADO",
                            fact.runNumber,
                            fact.decision,
                            fact.reason,
                            fact.entryId?.let { entries[it]?.number },
                        )
                    fact.status != "PAGADO" -> null
                    fact.decisionStatus == "VIGENTE" ->
                        SalaryAdvancePayroll("EN_CORRIDA", fact.runNumber, fact.decision, fact.reason, null)
                    confirmed -> SalaryAdvancePayroll("PENDIENTE", null, null, null, null)
                    else -> SalaryAdvancePayroll("SIN_CONFIRMAR", null, null, null, null)
                }
            fact.id to SalaryAdvanceView(fact.discountDate, confirmed, payroll)
        }
    }
}
