package com.bbacore.purchasing.pay

import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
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
 * its cheque number or the bank's reference and the supplier's legal name. Read without a lock, by id.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PaymentBookItems(
    private val jdbc: JdbcClient,
    private val suppliers: Suppliers,
) : BookItemDetails {
    override fun details(documents: Collection<DocumentRef>): Map<DocumentRef, BookItemDetail> =
        supplierPayments(documents) + sat(documents)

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
                    "SELECT id, supplier_id, reference, bank_lot FROM supplier_payment WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                        "ORDER BY id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    PaymentItem(
                        rs.getObject("id", UUID::class.java),
                        rs.getObject("supplier_id", UUID::class.java),
                        rs.getString("reference"),
                        rs.getString("bank_lot"),
                    )
                }.list()
        val names = suppliers.find(payments.map { it.supplierId }.distinct()).mapValues { it.value.legalName }
        return payments.associate { payment ->
            DocumentRef(DocumentType.SUPPLIER_PAYMENT, payment.id) to
                BookItemDetail(payment.reference, names[payment.supplierId], payment.lot)
        }
    }

    private class PaymentItem(
        val id: UUID,
        val supplierId: UUID,
        val reference: String?,
        val lot: String?,
    )

    private companion object {
        const val SAT_PARTY = "SAT"
    }
}
