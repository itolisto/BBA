package com.bbacore.association.aso

import com.bbacore.association.loan.Instalment
import com.bbacore.association.loan.LoanMethod
import com.bbacore.association.loan.LoanProduct
import com.bbacore.association.loan.Owed
import com.bbacore.association.loan.PlanSpec
import com.bbacore.association.loan.Standing
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.util.UUID

/** A loan's counters as the table holds them (a `VIGENTE` or `PAGADO` loan has all of them). */
internal class LoanStandingRow(
    val standing: Standing,
    val applied: Int,
    val version: Long,
)

/** An open lot that holds a loan: it takes payments from the lot only (BR-ASO-022). */
internal class HoldingLot(
    val id: UUID,
    val number: String,
)

/** An exception `PENDIENTE` or `AUTORIZADA` on an instalment. */
internal class OpenException(
    val id: UUID,
    val number: String,
    val status: String,
)

/** The loan's last live payment: where the next one starts (BR-ASO-023). */
internal class LastLivePayment(
    val seq: Int,
    val paidOn: LocalDate,
    val owed: List<Owed>,
)

/** One instalment of the live plan (the original's, or the revision of the last live extra payment). */
internal class LiveInstalment(
    val dueOn: LocalDate,
    val interest: Long,
    val capital: Long,
    val payment: Long,
)

/** The reads of the loan's collections that the payments' and the exceptions' services share. Every one runs under the caller's loan lock. */
@Component
internal class AsoCollectionsStore(
    private val jdbc: JdbcClient,
    private val json: JsonMapper,
) {
    fun standing(loanId: UUID): LoanStandingRow =
        jdbc
            .sql(
                "SELECT balance, interest_due, arrears, instalments_taken, payments_applied, version FROM association_loan " +
                    "WHERE tenant_id = :tenant AND id = :id",
            ).param("tenant", TenantContext.require())
            .param("id", loanId)
            .query { rs, _ ->
                LoanStandingRow(
                    Standing(rs.getLong("balance"), rs.getLong("interest_due"), rs.getLong("arrears"), rs.getInt("instalments_taken")),
                    rs.getInt("payments_applied"),
                    rs.getLong("version"),
                )
            }.single()

    /** The open lot (`EMITIDO` or `ENVIADO`) whose frozen rows name the loan, read in a plain query: never a lock on the lot. */
    fun holdingLot(loanId: UUID): HoldingLot? =
        jdbc
            .sql(
                "SELECT l.id, l.number FROM association_lot l WHERE l.tenant_id = :tenant AND l.status IN ('EMITIDO', 'ENVIADO') " +
                    "AND l.rows @> jsonb_build_array(jsonb_build_object('loanId', CAST(CAST(:loan AS uuid) AS text))) " +
                    "ORDER BY l.month, l.id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("loan", loanId)
            .query { rs, _ -> HoldingLot(rs.getObject("id", UUID::class.java), rs.getString("number")) }
            .optional()
            .orElse(null)

    fun openException(
        loanId: UUID,
        instalment: Int,
    ): OpenException? =
        jdbc
            .sql(
                "SELECT id, number, status FROM association_instalment_exception WHERE tenant_id = :tenant AND loan_id = :loan " +
                    "AND instalment = :instalment AND status IN ('PENDIENTE', 'AUTORIZADA') ORDER BY id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("loan", loanId)
            .param("instalment", instalment)
            .query { rs, _ -> OpenException(rs.getObject("id", UUID::class.java), rs.getString("number"), rs.getString("status")) }
            .optional()
            .orElse(null)

    /** The live plan's row [number] (`association_plan_row`, the function the guards use), or null past the plan's end. */
    fun planRow(
        loanId: UUID,
        number: Int,
    ): LiveInstalment? =
        jdbc
            .sql("SELECT due, int_amt, cap_amt, pay_amt FROM association_plan_row(:tenant, :loan, :number)")
            .param("tenant", TenantContext.require())
            .param("loan", loanId)
            .param("number", number)
            .query { rs, _ ->
                LiveInstalment(
                    rs.getObject("due", LocalDate::class.java),
                    rs.getLong("int_amt"),
                    rs.getLong("cap_amt"),
                    rs.getLong("pay_amt"),
                )
            }.optional()
            .orElse(null)

    fun lastLive(loanId: UUID): LastLivePayment? =
        jdbc
            .sql(
                "SELECT seq, paid_on, carry_after::text AS carry FROM association_loan_payment WHERE tenant_id = :tenant " +
                    "AND loan_id = :loan AND status = 'REGISTRADO' ORDER BY seq DESC LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("loan", loanId)
            .query { rs, _ ->
                LastLivePayment(rs.getInt("seq"), rs.getObject("paid_on", LocalDate::class.java), owed(rs.getString("carry")))
            }.optional()
            .orElse(null)

    /** The latest date of the loan's live payments: with the disbursement's, its last movement (BR-ASO-022). */
    fun lastPaidOn(loanId: UUID): LocalDate? =
        jdbc
            .sql(
                "SELECT max(paid_on) FROM association_loan_payment WHERE tenant_id = :tenant AND loan_id = :loan AND status = 'REGISTRADO'",
            ).param("tenant", TenantContext.require())
            .param("loan", loanId)
            .query { rs, _ -> rs.getObject(1, LocalDate::class.java) }
            .list()
            .singleOrNull()

    fun nextSeq(loanId: UUID): Int =
        jdbc
            .sql("SELECT coalesce(max(seq), 0) + 1 FROM association_loan_payment WHERE tenant_id = :tenant AND loan_id = :loan")
            .param("tenant", TenantContext.require())
            .param("loan", loanId)
            .query(Int::class.java)
            .single()

    /** The loan's stored plan: never changed after the approval (BR-ASO-018). */
    fun originalPlan(loanId: UUID): List<Instalment> =
        jdbc
            .sql(
                "SELECT number, due_on, opening, interest, capital, payment, closing FROM association_loan_instalment " +
                    "WHERE tenant_id = :tenant AND loan_id = :loan ORDER BY number",
            ).param("tenant", TenantContext.require())
            .param("loan", loanId)
            .query { rs, _ ->
                Instalment(
                    rs.getInt("number"),
                    rs.getObject("due_on", LocalDate::class.java),
                    rs.getLong("opening"),
                    rs.getLong("interest"),
                    rs.getLong("capital"),
                    rs.getLong("payment"),
                    rs.getLong("closing"),
                )
            }.list()

    /** What the engine needs of the loan's frozen terms to revise its plan. */
    fun spec(row: LoanRow): PlanSpec =
        LoanPlans.spec(
            LoanProduct.valueOf(row.product),
            LoanMethod.valueOf(row.method),
            row.amount,
            row.rateBps,
            row.disbursedOn,
            row.termMonths,
            row.fee,
            row.overrideMap,
            row.maturityOn,
            row.dayBase,
        )

    private fun owed(text: String): List<Owed> =
        json.readTree(text).map {
            Owed(
                it.get("instalment").asInt(),
                LocalDate.parse(it.get("dueOn").asString()),
                it.get("interest").asLong(),
                it.get("capital").asLong(),
            )
        }
}
