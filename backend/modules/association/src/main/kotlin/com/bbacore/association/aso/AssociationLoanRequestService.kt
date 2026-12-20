package com.bbacore.association.aso

import com.bbacore.association.loan.LoanBands
import com.bbacore.association.loan.LoanProduct
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.util.UUID

/**
 * UC-ASO-040, UC-ASO-041, UC-ASO-047 and UC-ASO-058 (BR-ASO-015, BR-ASO-018): the quote side of a loan request. Plain SQL.
 * Lock order: a quote takes the member `FOR SHARE` (the database's guard takes it too), then the company's loan advisory lock, then
 * inserts; a change, a discard and the pagaré's issue take the loan `FOR NO KEY UPDATE` first, a change then the member `FOR SHARE`,
 * the pagaré then the advisory lock. The terms are computed by [LoanPlanComputer], the one the simulator answers with.
 */
@Service
internal class AssociationLoanRequestService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val computer: LoanPlanComputer,
    private val store: LoanStore,
    private val numbers: LoanNumbers,
    private val json: JsonMapper,
    private val clock: Clock,
) {
    /** UC-ASO-040: a quote of an `ACTIVO` member at a rate of the Board. */
    @Transactional
    fun quote(
        memberId: UUID,
        values: LoanSimulationValues,
        purpose: String,
        session: CurrentSession,
    ): AssociationLoanResponse {
        gate.require()
        val member = store.memberShared(memberId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        checkMember(member, values)
        val terms = terms(values)
        val folio = numbers.next(LoanSeries.FOLIO)
        val now = clock.instant()
        val id = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO association_loan (id, tenant_id, folio, member_id, product, amount, rate_bps, band, policy, vehicle_note, " +
                    "method, term_months, fee, overrides, disbursement_date, maturity_date, day_base, purpose, created_at, created_by, " +
                    "updated_at, updated_by) VALUES (:id, :tenant, :folio, :member, :product, :amount, :rate, :band, :policy, :note, " +
                    ":method, :term, :fee, CAST(:overrides AS jsonb), :disbursed, :maturity, :dayBase, :purpose, :at, :by, :at, :by)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("folio", folio)
            .param("member", member.id)
            .params(terms.parameters())
            .param("purpose", purpose)
            .param("at", now.toSqlTimestamp())
            .param("by", session.userId)
            .update()
        journal.record(
            session.userId,
            "association_loan.quote",
            SUBJECT,
            id,
            mapOf(
                "folio" to folio,
                "member" to member.number,
                "product" to terms.product,
                "amount" to terms.amount,
                "rateBps" to terms.rateBps,
                "disbursedOn" to terms.disbursedOn,
                "maturityOn" to terms.lastDue,
            ),
        )
        return store.response(store.require(id))
    }

    /** UC-ASO-041: a merge patch of a quote's terms; the member and the folio stay. [patch] has been shaped by the controller. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        patch: JsonNode,
        session: CurrentSession,
    ): AssociationLoanResponse {
        gate.require()
        val row = store.require(id, lock = true)
        checkVersion(row, expectedVersion)
        checkQuote(row, "UPDATE")
        val member = store.memberShared(row.memberId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val merged = json.createObjectNode()
        val carried = carry(row, merged)
        patch.properties().forEach { (name, value) -> if (value.isNull) merged.remove(name) else merged.set(name, value) }
        // A product that does not take what the quote carried: the change must clear it (UC-ASO-041 A1).
        val dropped = mutableListOf<FieldError>()
        patch.get("product")?.takeIf { !it.isNull }?.let { given ->
            val single = LoanProduct.entries.firstOrNull { it.name == given.asString() }?.singlePayment
            if (single != null && single != row.singlePayment) {
                val notTaken = if (single) listOf("termMonths", "fee", "customInstalments") else listOf("maturity", "dayBase")
                notTaken.filter { it in carried && !patch.has(it) }.forEach {
                    merged.remove(it)
                    dropped += FieldError(it, FieldErrorCode.NOT_ALLOWED_VALUE)
                }
            }
        }
        val (values, purpose) =
            LoanBodies.read(merged, listOf("purpose")) { fields, extra ->
                extra += dropped
                fields.string("purpose", required = true, maxLength = MAX_PURPOSE, trim = true, singleLine = true)
            }
        checkMember(member, values)
        val terms = terms(values)
        val changed = changedFields(row, terms, checkNotNull(purpose))
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE association_loan SET product = :product, amount = :amount, rate_bps = :rate, band = :band, policy = :policy, " +
                        "vehicle_note = :note, method = :method, term_months = :term, fee = :fee, overrides = CAST(:overrides AS jsonb), " +
                        "disbursement_date = :disbursed, maturity_date = :maturity, day_base = :dayBase, purpose = :purpose, " +
                        "updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'COTIZACION'",
                ).params(terms.parameters())
                .param("purpose", purpose)
                .param("at", now.toSqlTimestamp())
                .param("by", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the loan was locked, so the conditional update must find it" }
        journal.record(
            session.userId,
            "association_loan.update",
            SUBJECT,
            id,
            mapOf("folio" to row.folio, "member" to row.memberNumber, "fields" to changed),
        )
        return store.response(store.require(id))
    }

    /** UC-ASO-058: a quote that will not go ahead keeps its folio and becomes read-only. */
    @Transactional
    fun discard(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): AssociationLoanResponse {
        gate.require()
        val row = store.require(id, lock = true)
        checkVersion(row, expectedVersion)
        checkQuote(row, "DISCARD")
        val updated =
            jdbc
                .sql(
                    "UPDATE association_loan SET status = 'DESCARTADO', updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'COTIZACION'",
                ).param("at", clock.instant().toSqlTimestamp())
                .param("by", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the loan was locked, so the conditional update must find it" }
        journal.record(
            session.userId,
            "association_loan.discard",
            SUBJECT,
            id,
            mapOf("folio" to row.folio, "member" to row.memberNumber),
        )
        return store.response(store.require(id))
    }

    /** UC-ASO-047 (BR-ASO-018): the pagaré of an approved loan, numbered once, with its places. */
    @Transactional
    fun issuePromissory(
        id: UUID,
        expectedVersion: Long,
        issuePlace: String,
        paymentPlace: String,
        session: CurrentSession,
    ): AssociationLoanResponse {
        gate.require()
        val row = store.require(id, lock = true)
        checkVersion(row, expectedVersion)
        if (row.status != "APROBADO") throw statusInvalid(row, "PROMISSORY_ISSUE")
        row.promissoryNumber?.let { throw ApiException(AsoErrorCode.ASO_PROMISSORY_ALREADY_ISSUED, mapOf("number" to it)) }
        val number = numbers.next(LoanSeries.PROMISSORY)
        val today = clock.today()
        val updated =
            jdbc
                .sql(
                    "UPDATE association_loan SET promissory_number = :number, promissory_issue_place = :issue, " +
                        "promissory_payment_place = :payment, promissory_issued_on = :today, promissory_issued_by = :by, " +
                        "updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'APROBADO'",
                ).param("number", number)
                .param("issue", issuePlace)
                .param("payment", paymentPlace)
                .param("today", today)
                .param("at", clock.instant().toSqlTimestamp())
                .param("by", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the loan was locked, so the conditional update must find it" }
        journal.record(
            session.userId,
            "association_loan.promissory_issue",
            SUBJECT,
            id,
            mapOf(
                "folio" to row.folio,
                "contractNumber" to row.contractNumber,
                "promissoryNumber" to number,
                "issuedOn" to today,
            ),
        )
        return store.response(store.require(id))
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** The member must be `ACTIVO` (BR-ASO-003) and the disbursement not before the affiliation (the database's guard says so too). */
    private fun checkMember(
        member: MemberHead,
        values: LoanSimulationValues,
    ) {
        if (member.status != "ACTIVO") throw ApiException(AsoErrorCode.ASO_MEMBER_NOT_ACTIVE, mapOf("status" to member.status))
        val affiliated = member.affiliatedOn
        if (affiliated != null && values.disbursedOn.isBefore(affiliated)) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("disbursedOn", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to affiliated.toString()))),
            )
        }
    }

    private fun checkVersion(
        row: LoanRow,
        expected: Long,
    ) {
        if (row.version != expected) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
    }

    private fun checkQuote(
        row: LoanRow,
        action: String,
    ) {
        if (row.status != "COTIZACION") throw statusInvalid(row, action)
    }

    private fun statusInvalid(
        row: LoanRow,
        action: String,
    ) = ApiException(AsoErrorCode.ASO_LOAN_STATUS_INVALID, mapOf("status" to row.status, "action" to action))

    /** The frozen terms of a request: the rate and band at the date, and the dates, term and overrides the loan stores (BR-ASO-011..014). */
    private class Terms(
        val product: String,
        val amount: Long,
        val rateBps: Int,
        val band: String,
        val policy: String,
        val vehicleNote: String?,
        val method: String,
        val termMonths: Int?,
        val fee: Long?,
        val overrides: Map<Int, Long>,
        val disbursedOn: java.time.LocalDate,
        val maturityOn: java.time.LocalDate?,
        val dayBase: Int?,
        val lastDue: java.time.LocalDate,
    ) {
        fun overridesJson(): String =
            overrides.entries
                .sortedBy { it.key }
                .joinToString(",", "[", "]") { """{"number":${it.key},"payment":${it.value}}""" }

        fun parameters(): Map<String, Any?> =
            mapOf(
                "product" to product,
                "amount" to amount,
                "rate" to rateBps,
                "band" to band,
                "policy" to policy,
                "note" to vehicleNote,
                "method" to method,
                "term" to termMonths,
                "fee" to fee,
                "overrides" to overridesJson(),
                "disbursed" to disbursedOn,
                "maturity" to maturityOn,
                "dayBase" to dayBase,
            )
    }

    private fun terms(values: LoanSimulationValues): Terms {
        val computed = computer.compute(values, formal = true)
        val product = computed.product
        return Terms(
            product = product.name,
            amount = values.amount,
            rateBps = computed.rate.bps,
            // The band of the amount is stored for both policies; a vehicle loan takes its rate from the vehicle's agreement.
            band = LoanBands.of(values.amount),
            policy = values.policy,
            vehicleNote = values.vehicleNote.takeIf { values.policy == "VEHICULO" },
            method = computed.method.name,
            termMonths = values.termMonths.takeIf { !product.singlePayment },
            fee = values.fee,
            overrides = values.customInstalments,
            disbursedOn = values.disbursedOn,
            maturityOn = computed.spec.maturity,
            dayBase = computed.spec.dayBase.takeIf { product.singlePayment },
            lastDue = computed.plan.last().dueOn,
        )
    }

    /** The quote's stored terms as the body of a quote would send them, so a patch merges into one body (UC-ASO-041). */
    private fun carry(
        row: LoanRow,
        body: tools.jackson.databind.node.ObjectNode,
    ): Set<String> {
        body.put("product", row.product)
        body.put("amount", row.amount)
        body.put("disbursedOn", row.disbursedOn.toString())
        body.put("policy", row.policy)
        body.put("purpose", row.purpose)
        body.put("method", row.method)
        val carried = mutableSetOf<String>()
        row.vehicleNote?.let { body.put("vehicleNote", it) }
        row.termMonths?.let {
            body.put("termMonths", it)
            carried += "termMonths"
        }
        row.fee?.let {
            body.put("fee", it)
            carried += "fee"
        }
        if (row.overrides.isNotEmpty()) {
            val list = body.putArray("customInstalments")
            row.overrides.forEach { list.addObject().put("number", it.number).put("payment", it.payment) }
            carried += "customInstalments"
        }
        row.maturityOn?.takeIf { row.singlePayment }?.let {
            body.put("maturity", it.toString())
            carried += "maturity"
        }
        row.dayBase?.let {
            body.put("dayBase", it)
            carried += "dayBase"
        }
        return carried
    }

    /** The names (API fields, and the rate and band that follow them) of what a change alters; never their values. */
    private fun changedFields(
        row: LoanRow,
        terms: Terms,
        purpose: String,
    ): List<String> =
        listOfNotNull(
            "product".takeIf { row.product != terms.product },
            "amount".takeIf { row.amount != terms.amount },
            "disbursedOn".takeIf { row.disbursedOn != terms.disbursedOn },
            "policy".takeIf { row.policy != terms.policy },
            "vehicleNote".takeIf { row.vehicleNote != terms.vehicleNote },
            "termMonths".takeIf { row.termMonths != terms.termMonths },
            "method".takeIf { row.method != terms.method },
            "fee".takeIf { row.fee != terms.fee },
            "customInstalments".takeIf { row.overrideMap != terms.overrides },
            "maturity".takeIf { row.maturityOn != terms.maturityOn },
            "dayBase".takeIf { row.dayBase != terms.dayBase },
            "purpose".takeIf { row.purpose != purpose },
            "rateBps".takeIf { row.rateBps != terms.rateBps },
            "band".takeIf { row.band != terms.band },
        )

    private companion object {
        const val SUBJECT = "ASSOCIATION_LOAN"
        const val MAX_PURPOSE = 200
    }
}
