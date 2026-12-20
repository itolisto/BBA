package com.bbacore.association.aso

import com.bbacore.org.api.CompanyProfile
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.xlsx.MoneyCell
import com.bbacore.platform.api.xlsx.XlsxWriter
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** The filters of UC-ASO-042, read and checked by the controller. */
internal class LoanFilter(
    val memberId: UUID?,
    val statuses: List<String>,
    val products: List<String>,
)

/**
 * UC-ASO-042, UC-ASO-043, UC-ASO-048 and UC-ASO-057 (BR-ASO-013, BR-ASO-015, BR-ASO-018): reading the loans, their plan, the data of
 * their printable documents and their plan as a sheet. Only the export writes (its log and audit event).
 */
@Service
internal class AssociationLoanReadService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val store: LoanStore,
    private val companyProfile: CompanyProfile,
) {
    /** UC-ASO-042: newest folio first by default, then the id. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: LoanFilter,
    ): AssociationLoanListResponse {
        gate.require()
        val conditions = mutableListOf("l.tenant_id = :tenant")
        val params = mutableMapOf<String, Any>("tenant" to TenantContext.require())
        filter.memberId?.let {
            conditions += "l.member_id = :member"
            params["member"] = it
        }
        if (filter.statuses.isNotEmpty()) {
            conditions += filter.statuses.indices.joinToString(", ", "l.status IN (", ")") { ":status$it" }
            filter.statuses.forEachIndexed { index, value -> params["status$index"] = value }
        }
        if (filter.products.isNotEmpty()) {
            conditions += filter.products.indices.joinToString(", ", "l.product IN (", ")") { ":product$it" }
            filter.products.forEachIndexed { index, value -> params["product$index"] = value }
        }
        val where = conditions.joinToString(" AND ")
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "folio" -> "l.folio"
                        "status" -> "l.status"
                        "product" -> "l.product"
                        "amount" -> "l.amount"
                        "disbursedOn" -> "l.disbursement_date"
                        "memberName" -> "m.name"
                        "createdAt" -> "l.created_at"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", l.id"
        val rows =
            jdbc
                .sql(
                    "SELECT l.id, l.folio, l.status, l.member_id, m.member_number, m.name AS member_name, l.product, l.amount, " +
                        "l.rate_bps, l.term_months, l.disbursement_date, l.request_reference, l.contract_number, l.approval_route, " +
                        "l.created_at, l.version ${LoanStore.FROM} WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ ->
                    AssociationLoanListItem(
                        id = rs.getObject("id", UUID::class.java),
                        folio = rs.getString("folio"),
                        status = rs.getString("status"),
                        memberId = rs.getObject("member_id", UUID::class.java),
                        memberNumber = rs.getString("member_number"),
                        memberName = rs.getString("member_name"),
                        product = rs.getString("product"),
                        amount = rs.getLong("amount"),
                        rateBps = rs.getInt("rate_bps"),
                        termMonths = rs.getObject("term_months", Int::class.javaObjectType),
                        disbursedOn = rs.getObject("disbursement_date", LocalDate::class.java),
                        requestReference = rs.getString("request_reference"),
                        contractNumber = rs.getString("contract_number"),
                        approvalRoute = rs.getString("approval_route"),
                        createdAt = checkNotNull(rs.instantOrNull("created_at")),
                        version = rs.getLong("version"),
                    )
                }.list()
        val total =
            jdbc
                .sql("SELECT count(*) ${LoanStore.FROM} WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        return AssociationLoanListResponse(
            rows.take(request.size),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** UC-ASO-043: the loan with its plan, its round and its history. */
    @Transactional(readOnly = true)
    fun get(id: UUID): AssociationLoanResponse {
        gate.require()
        return store.response(store.require(id), detailed = true)
    }

    /** UC-ASO-048 (BR-ASO-018): the data of the request, the contract or the pagaré; nothing is written. */
    @Transactional(readOnly = true)
    fun document(
        id: UUID,
        kind: String,
    ): LoanDocumentResponse {
        gate.require()
        val row = store.require(id)
        val allowed =
            when (kind) {
                "SOLICITUD" -> row.status !in NO_DOCUMENT && row.status != "COTIZACION"
                "CONTRATO" -> row.status in STORED_PLAN_STATUSES
                else -> row.status in STORED_PLAN_STATUSES && row.promissoryNumber != null
            }
        if (!allowed) {
            throw ApiException(
                AsoErrorCode.ASO_LOAN_STATUS_INVALID,
                mapOf("status" to row.status, "action" to "DOCUMENT", "kind" to kind),
            )
        }
        val documentDate =
            when (kind) {
                "SOLICITUD" -> receivedOn(row)
                "CONTRATO" -> row.approvedAt?.let { store.dayOf(it) }
                else -> row.promissoryIssuedOn
            }
        val pagare = kind == "PAGARE"
        return LoanDocumentResponse(
            kind = kind,
            loanId = row.id,
            folio = row.folio,
            status = row.status,
            requestReference = row.requestReference,
            contractNumber = row.contractNumber,
            promissoryNumber = row.promissoryNumber.takeIf { pagare },
            issuePlace = row.issuePlace.takeIf { pagare },
            paymentPlace = row.paymentPlace.takeIf { pagare },
            documentDate = documentDate,
            association = companyName(),
            member = MemberNameRef(row.memberNumber, row.memberName),
            product = row.product,
            amount = row.amount,
            rateBps = row.rateBps,
            band = row.band,
            policy = row.policy,
            method = row.method,
            termMonths = row.termMonths,
            fee = row.fee,
            disbursedOn = row.disbursedOn,
            maturityOn = row.maturityOn,
            dayBase = row.dayBase,
            purpose = row.purpose,
            plan = store.plan(row),
            termsHash = store.termsHash(row),
            notice = "TEST_MODEL_PENDING_LEGAL_REVIEW",
        )
    }

    /** UC-ASO-057: the plan as a workbook; audited, because it takes a member's figures out of the system. */
    @Transactional
    fun planFile(
        id: UUID,
        session: CurrentSession,
    ): LoanPlanFile {
        gate.require()
        val row = store.require(id)
        val plan = store.plan(row)
        val summary =
            mutableListOf<Pair<String, Any>>(
                "Folio" to row.folio,
                "Asociado" to "${row.memberNumber} ${row.memberName}",
                "Producto" to PlanSheet.product(row.product),
                "Monto" to MoneyCell(row.amount),
                "Tasa" to PlanSheet.percent(row.rateBps),
                "Método" to PlanSheet.method(row.method),
                "Política" to PlanSheet.policy(row.policy),
                "Fecha de desembolso" to PlanSheet.date(row.disbursedOn),
            )
        if (row.termMonths != null) {
            summary += "Plazo" to "${row.termMonths} meses"
        } else {
            summary += "Vencimiento" to PlanSheet.date(plan.instalments.last().dueOn)
            row.dayBase?.let { summary += "Base de días" to it }
        }
        row.contractNumber?.let { summary += "Contrato" to it }
        val sheet = PlanSheet.build("PLAN", "Plan de pagos", summary, plan.instalments, plan.totals)
        journal.record(
            session.userId,
            "association_loan.export",
            "ASSOCIATION_LOAN",
            row.id,
            mapOf("folio" to row.folio, "source" to plan.source, "instalments" to plan.instalments.size),
        )
        return LoanPlanFile("plan-${row.folio}.xlsx", XlsxWriter.write(sheet))
    }

    /** The date the signed request was received: the day of the credit round's submission (BR-ASO-015). */
    private fun receivedOn(row: LoanRow): LocalDate? =
        jdbc
            .sql(
                "SELECT min(occurred_at) AS at FROM approval_step WHERE tenant_id = :tenant AND round_id = :round AND kind = 'SUBMIT'",
            ).param("tenant", TenantContext.require())
            .param("round", row.creditRoundId)
            .query { rs, _ -> rs.instantOrNull("at") }
            .optional()
            .orElse(null)
            ?.let { store.dayOf(it) }

    /** The company's name as the books hold it: its profile's legal name, or the tenant's name while it has no profile. */
    private fun companyName(): String =
        companyProfile.issuer()?.legalName
            ?: jdbc
                .sql("SELECT name FROM tenant WHERE id = :tenant")
                .param("tenant", TenantContext.require())
                .query(String::class.java)
                .optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

    private companion object {
        val NO_DOCUMENT = setOf("RECHAZADO", "DESCARTADO")
    }
}
