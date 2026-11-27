package com.bbacore.sales.sal

import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BookItemDetail
import com.bbacore.treasury.api.BookItemDetails
import com.bbacore.treasury.api.ReconciliationHolds
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * `treasury.api.BookItemDetails` for the documents of `sales` that reach a bank account (UC-TRE-021, UC-TRE-022): a sale received on
 * it (the name it was issued to), a receipt into it (its reference and the customer's legal name), a cash session's deposit (its
 * slip's number). Read without a lock, by id.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class SalesBookItems(
    private val jdbc: JdbcClient,
    private val customers: Customers,
) : BookItemDetails {
    override fun details(documents: Collection<DocumentRef>): Map<DocumentRef, BookItemDetail> {
        val found = mutableMapOf<DocumentRef, BookItemDetail>()
        ids(documents, DocumentType.SALE).takeIf { it.isNotEmpty() }?.let { ids ->
            rows("SELECT id, receiver_name AS a, NULL::text AS b FROM sale", ids).forEach { (id, name, _) ->
                found[DocumentRef(DocumentType.SALE, id)] = BookItemDetail(null, name)
            }
        }
        ids(documents, DocumentType.RECEIPT).takeIf { it.isNotEmpty() }?.let { ids ->
            val receipts = rows("SELECT id, reference AS a, customer_id::text AS b FROM receipt", ids)
            val names = customers.find(receipts.mapNotNull { it.third?.let(UUID::fromString) }.distinct()).mapValues { it.value.legalName }
            receipts.forEach { (id, reference, customer) ->
                found[DocumentRef(DocumentType.RECEIPT, id)] = BookItemDetail(reference, customer?.let { names[UUID.fromString(it)] })
            }
        }
        ids(documents, DocumentType.CASH_DEPOSIT).takeIf { it.isNotEmpty() }?.let { ids ->
            rows("SELECT id, slip_reference AS a, NULL::text AS b FROM cash_deposit", ids).forEach { (id, slip, _) ->
                found[DocumentRef(DocumentType.CASH_DEPOSIT, id)] = BookItemDetail(slip, null)
            }
        }
        return found
    }

    private fun ids(
        documents: Collection<DocumentRef>,
        type: DocumentType,
    ) = documents.filter { it.type == type }.map { it.id }.distinct()

    /** [select] is one of this class's own texts, never a client's. */
    private fun rows(
        select: String,
        ids: List<UUID>,
    ): List<Triple<UUID, String?, String?>> =
        jdbc
            .sql("$select WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getString("a"), rs.getString("b")) }
            .list()
}

/**
 * BR-TRE-012 (UC-TRE-013 E8): a reconciliation does not close while a matched entry is a sale's that still waits for the certifier,
 * pending certification or with its cancellation pending (ADR-0018): the certifier's answer may still reverse it. Read through
 * `sale_entry_key (tenant_id, entry_id)` while the close holds the entries `FOR SHARE`.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class SaleReconciliationHolds(
    private val jdbc: JdbcClient,
) : ReconciliationHolds {
    override val holder: String = "SALE"

    override fun pending(entryIds: Collection<UUID>): Set<UUID> {
        if (entryIds.isEmpty()) return emptySet()
        return jdbc
            .sql(
                "SELECT entry_id FROM sale WHERE tenant_id = :tenant AND entry_id = ANY(:ids) " +
                    "AND fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE') ORDER BY entry_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *entryIds.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("entry_id", UUID::class.java) }
            .list()
            .toSet()
    }
}
