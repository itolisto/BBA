package com.bbacore.payroll.prl

import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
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
 * `treasury.api.BookItemDetails` for a payroll run's payment (UC-TRE-021, UC-TRE-022; UC-PRL-026): the book item on the bank account
 * shows the run's number as the bank reference (the bank file's reference) and the party "Planilla NOM-…"; and, since slice 20g, for a
 * month's contribution payment (UC-PRL-030): its own number and the party "IGSS" or "IRTRA". Read without a lock, by id.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PayrollBookItems(
    private val jdbc: JdbcClient,
) : BookItemDetails {
    override fun details(documents: Collection<DocumentRef>): Map<DocumentRef, BookItemDetail> =
        runPayments(documents) + contributions(documents)

    private fun runPayments(documents: Collection<DocumentRef>): Map<DocumentRef, BookItemDetail> {
        val ids = documents.filter { it.type == DocumentType.PAYROLL_PAYMENT }.map { it.id }.distinct()
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT y.id, coalesce(t.number, r.number) AS number FROM payroll_payment y " +
                    "JOIN payroll_run r ON r.tenant_id = y.tenant_id AND r.id = y.run_id " +
                    "LEFT JOIN payroll_lot t ON t.tenant_id = y.tenant_id AND t.id = y.lot_id " +
                    "WHERE y.tenant_id = :tenant AND y.id = ANY(:ids) ORDER BY y.id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ -> DocumentRef(DocumentType.PAYROLL_PAYMENT, rs.getObject("id", UUID::class.java)) to rs.getString("number") }
            .list()
            .associate { (ref, number) -> ref to BookItemDetail(bankReference = number, party = "Planilla $number") }
    }

    private fun contributions(documents: Collection<DocumentRef>): Map<DocumentRef, BookItemDetail> {
        val ids = documents.filter { it.type == DocumentType.PAYROLL_CONTRIBUTION_PAYMENT }.map { it.id }.distinct()
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT id, number, kind FROM payroll_contribution_payment WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ ->
                DocumentRef(DocumentType.PAYROLL_CONTRIBUTION_PAYMENT, rs.getObject("id", UUID::class.java)) to
                    BookItemDetail(bankReference = rs.getString("number"), party = rs.getString("kind"))
            }.list()
            .toMap()
    }
}
