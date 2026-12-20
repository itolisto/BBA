package com.bbacore.association.aso

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID

/** The filters of UC-ASO-052, read and checked by the controller. */
internal class OrderFilter(
    val memberId: UUID?,
    val products: List<String>,
)

/**
 * UC-ASO-052 and UC-ASO-056 (BR-ASO-021, BR-ASO-004, BR-ASO-020): the disbursement orders waiting in Treasury and the data of an order's
 * printable document. Reads only: nothing is written or audited. The account number is whole for a holder of
 * `association_member.bank_read` and masked for the others; the order's payee fingerprint is compared and never answered.
 */
@Service
internal class AssociationDisbursementOrderService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val store: LoanStore,
    private val loans: AssociationLoanReadService,
) {
    /** UC-ASO-052: the loans `AUTORIZADO`, the newest release first by default, then the id. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: OrderFilter,
        session: CurrentSession,
    ): DisbursementOrderListResponse {
        gate.require()
        val conditions = mutableListOf("l.tenant_id = :tenant", "l.status = 'AUTORIZADO'")
        val params = mutableMapOf<String, Any>("tenant" to TenantContext.require())
        filter.memberId?.let {
            conditions += "l.member_id = :member"
            params["member"] = it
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
                        "releasedAt" -> "l.released_at"
                        "orderNumber" -> "l.order_number"
                        "amount" -> "l.amount"
                        "disbursedOn" -> "l.disbursement_date"
                        "memberName" -> "m.name"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", l.id"
        val whole = AsoPermissions.MEMBER_BANK_READ in session.permissions
        val rows =
            jdbc
                .sql(
                    "SELECT l.id, l.order_number, l.loan_number, l.folio, l.member_id, m.member_number, m.name AS member_name, " +
                        "m.status AS member_status, l.product, l.amount, l.disbursement_date, l.released_at, l.version, " +
                        "l.payee_fingerprint, m.bank_name, m.bank_code, m.bank_account_type, m.bank_account_number, m.bank_verified_by " +
                        "${LoanStore.FROM} WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ ->
                    DisbursementOrder(
                        loanId = rs.getObject("id", UUID::class.java),
                        orderNumber = rs.getString("order_number"),
                        loanNumber = rs.getString("loan_number"),
                        folio = rs.getString("folio"),
                        memberId = rs.getObject("member_id", UUID::class.java),
                        memberNumber = rs.getString("member_number"),
                        memberName = rs.getString("member_name"),
                        memberActive = rs.getString("member_status") == "ACTIVO",
                        product = rs.getString("product"),
                        amount = rs.getLong("amount"),
                        disbursedOn = rs.getObject("disbursement_date", LocalDate::class.java),
                        releasedAt = checkNotNull(rs.instantOrNull("released_at")),
                        payee = payee(rs, rs.getString("payee_fingerprint"), whole),
                        version = rs.getLong("version"),
                    )
                }.list()
        val total =
            jdbc
                .sql("SELECT count(*) ${LoanStore.FROM} WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        return DisbursementOrderListResponse(
            rows.take(request.size),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** UC-ASO-056: the data of the order of a loan `AUTORIZADO` (waiting) or `VIGENTE` (a reprint). */
    @Transactional(readOnly = true)
    fun document(
        loanId: UUID,
        session: CurrentSession,
    ): DisbursementDocumentResponse {
        gate.require()
        val row = store.require(loanId)
        if (row.status != "AUTORIZADO" && row.status != "VIGENTE") throw loanStatusInvalid(row, "DOCUMENT")
        val whole = AsoPermissions.MEMBER_BANK_READ in session.permissions
        val frozen = store.frozenPayee(row.id)
        val payee =
            jdbc
                .sql(
                    "SELECT m.bank_name, m.bank_code, m.bank_account_type, m.bank_account_number, m.bank_verified_by " +
                        "FROM association_member m WHERE m.tenant_id = :tenant AND m.id = :member",
                ).param("tenant", TenantContext.require())
                .param("member", row.memberId)
                // A member with no bank details has no payee: the mapped value is null, which `optional()` would take for no row.
                .query { rs, _ -> java.util.Optional.ofNullable(payee(rs, frozen, whole)) }
                .optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
                .orElse(null)
        val live = row.status == "VIGENTE"
        return DisbursementDocumentResponse(
            loanId = row.id,
            folio = row.folio,
            status = row.status,
            orderNumber = checkNotNull(row.orderNumber),
            loanNumber = checkNotNull(row.loanNumber),
            contractNumber = row.contractNumber,
            releasedAt = checkNotNull(row.releasedAt),
            association = loans.companyName(),
            member = MemberNameRef(row.memberNumber, row.memberName),
            product = row.product,
            amount = row.amount,
            rateBps = row.rateBps,
            termMonths = row.termMonths,
            disbursedOn = row.disbursedOn,
            purpose = row.purpose,
            methods = if (payee?.verified == true && !payee.changedSinceOrder) listOf("CHEQUE", "ACH", "ELECTRONICO") else listOf("CHEQUE"),
            payee = payee,
            signatures = store.signatures(row.id),
            termsHash = store.termsHash(row),
            disbursement = if (live) liveDisbursement(row.id) else null,
            notice = "TEST_MODEL_PENDING_LEGAL_REVIEW",
        )
    }

    /**
     * The member's bank details as the order shows them now: null when there are none; the number whole or masked; `verified` as it
     * stands; `changedSinceOrder` when the details' fingerprint is no longer the [frozen] one (the same function the release froze).
     */
    private fun payee(
        rs: ResultSet,
        frozen: String?,
        whole: Boolean,
    ): OrderPayee? {
        val code = rs.getString("bank_code") ?: return null
        val type = rs.getString("bank_account_type")
        val number = rs.getString("bank_account_number")
        return OrderPayee(
            bankName = rs.getString("bank_name"),
            accountType = type,
            accountNumber = if (whole) number else maskedAccountNumber(number),
            verified = rs.getObject("bank_verified_by", UUID::class.java) != null,
            changedSinceOrder = payeeFingerprintOf(code, type, number) != frozen,
        )
    }

    private fun liveDisbursement(loanId: UUID): OrderDisbursement? =
        jdbc
            .sql(
                "SELECT number, method, disbursement_date, status FROM association_disbursement " +
                    "WHERE tenant_id = :tenant AND loan_id = :loan AND status = 'REGISTRADO'",
            ).param("tenant", TenantContext.require())
            .param("loan", loanId)
            .query { rs, _ ->
                OrderDisbursement(
                    rs.getString("number"),
                    rs.getString("method"),
                    rs.getObject("disbursement_date", LocalDate::class.java),
                    rs.getString("status"),
                )
            }.optional()
            .orElse(null)
}
