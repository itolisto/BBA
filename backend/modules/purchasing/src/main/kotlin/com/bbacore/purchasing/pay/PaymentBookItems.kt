package com.bbacore.purchasing.pay

import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.partners.api.Employees
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BookItemDetail
import com.bbacore.treasury.api.BookItemDetails
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * `treasury.api.BookItemDetails` for the supplier payments (UC-TRE-021, UC-TRE-022): a payment's book item on its bank account shows
 * its cheque number or the bank's reference and the supplier's legal name; a payment to SAT's and, since slice 14c-1 part c, an
 * advance's refund's likewise. Read without a lock, by id.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PaymentBookItems(
    private val jdbc: JdbcClient,
    private val suppliers: Suppliers,
    private val employees: Employees,
) : BookItemDetails {
    override fun details(documents: Collection<DocumentRef>): Map<DocumentRef, BookItemDetail> =
        supplierPayments(documents) + sat(documents) + refunds(documents)

    /** Slice 14c-1 part c: an advance's refund shows the bank's deposit reference and the supplier of its advance (BR-PAY-031). */
    private fun refunds(documents: Collection<DocumentRef>): Map<DocumentRef, BookItemDetail> {
        val ids = documents.filter { it.type == DocumentType.ADVANCE_REFUND }.map { it.id }.distinct()
        if (ids.isEmpty()) return emptyMap()
        val rows =
            jdbc
                .sql(
                    "SELECT r.id, a.supplier_id, r.reference FROM advance_refund r JOIN advance a ON a.tenant_id = r.tenant_id " +
                        "AND a.id = r.advance_id WHERE r.tenant_id = :tenant AND r.id = ANY(:ids) ORDER BY r.id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    Triple(rs.getObject("id", UUID::class.java), rs.getObject("supplier_id", UUID::class.java), rs.getString("reference"))
                }.list()
        val names = suppliers.find(rows.mapNotNull { it.second }.distinct()).mapValues { it.value.legalName }
        return rows.associate { (id, supplier, reference) ->
            DocumentRef(DocumentType.ADVANCE_REFUND, id) to BookItemDetail(reference, supplier?.let { names[it] })
        }
    }

    /** A payment to SAT's book item shows BancaSAT's reference, once given (BR-PAY-029), and SAT as the party. */
    private fun sat(documents: Collection<DocumentRef>): Map<DocumentRef, BookItemDetail> {
        val ids = documents.filter { it.type == DocumentType.SAT_PAYMENT }.map { it.id }.distinct()
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT id, reference FROM sat_payment WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ -> DocumentRef(DocumentType.SAT_PAYMENT, rs.getObject("id", UUID::class.java)) to rs.getString("reference") }
            .list()
            .associate { (ref, reference) -> ref to BookItemDetail(reference, SAT_PARTY) }
    }

    private fun supplierPayments(documents: Collection<DocumentRef>): Map<DocumentRef, BookItemDetail> {
        val ids = documents.filter { it.type == DocumentType.SUPPLIER_PAYMENT }.map { it.id }.distinct()
        if (ids.isEmpty()) return emptyMap()
        // Since slice 14b an ACH or electronic payment's reference may be completed after posting, with the bank's lot (BR-PAY-029).
        val payments =
            jdbc
                .sql(
                    "SELECT id, supplier_id, employee_id, reference, " +
                        "bank_lot FROM supplier_payment WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                        "ORDER BY id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    PaymentItem(
                        rs.getObject("id", UUID::class.java),
                        rs.getObject("supplier_id", UUID::class.java),
                        rs.getObject("employee_id", UUID::class.java),
                        rs.getString("reference"),
                        rs.getString("bank_lot"),
                    )
                }.list()
        val names = suppliers.find(payments.mapNotNull { it.supplierId }.distinct()).mapValues { it.value.legalName }
        // Since slice 14c-2 an employee's payment shows the employee's name.
        val employeeNames = employees.byIds(payments.mapNotNull { it.employeeId }.distinct()).mapValues { it.value.name }
        return payments.associate { payment ->
            DocumentRef(DocumentType.SUPPLIER_PAYMENT, payment.id) to
                BookItemDetail(
                    payment.reference,
                    payment.supplierId?.let { names[it] } ?: payment.employeeId?.let { employeeNames[it] },
                    payment.lot,
                )
        }
    }

    private class PaymentItem(
        val id: UUID,
        val supplierId: UUID?,
        val employeeId: UUID?,
        val reference: String?,
        val lot: String?,
    )

    private companion object {
        const val SAT_PARTY = "SAT"
    }
}
