package com.bbacore.sales.sal

import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BookItemChains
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
 * slip's number) and, since 10a-2, a deposit's correction (its deposit's slip), since 14e its confirmation (the same), and a cheque's
 * return (its receipt's cheque number and
 * the customer's legal name). Read without a lock, by id.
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
            // Slice 15b (BR-POS-011, UC-TRE-021): a bank-received sale shows its transfer's reference; one issued before has none.
            rows("SELECT id, payment_reference AS a, receiver_name AS b FROM sale", ids).forEach { (id, reference, name) ->
                found[DocumentRef(DocumentType.SALE, id)] = BookItemDetail(reference, name)
            }
        }
        // Slice 15d stage 4: a credit note refunded at a bank shows the bank's reference and the receiver it was issued to.
        ids(documents, DocumentType.SALE_NOTE).takeIf { it.isNotEmpty() }?.let { ids ->
            rows("SELECT id, reference AS a, receiver_name AS b FROM sale_note", ids).forEach { (id, reference, name) ->
                found[DocumentRef(DocumentType.SALE_NOTE, id)] = BookItemDetail(reference, name)
            }
        }
        // V344 T-REF: a refund to a customer shows its cheque or transfer reference and the payee it was issued to.
        ids(documents, DocumentType.CUSTOMER_REFUND).takeIf { it.isNotEmpty() }?.let { ids ->
            rows("SELECT id, reference AS a, payee_name AS b FROM customer_refund", ids).forEach { (id, reference, payee) ->
                found[DocumentRef(DocumentType.CUSTOMER_REFUND, id)] = BookItemDetail(reference, payee)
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
        // 10a-2 (UC-POS-010): a deposit's correction shows its deposit's slip and no party.
        ids(documents, DocumentType.CASH_DEPOSIT_CORRECTION).takeIf { it.isNotEmpty() }?.let { ids ->
            rows(
                "SELECT c.id, d.slip_reference AS a, NULL::text AS b FROM cash_deposit_correction c JOIN cash_deposit d " +
                    "ON d.tenant_id = c.tenant_id AND d.id = c.cash_deposit_id",
                ids,
                alias = "c.",
            ).forEach { (id, slip, _) ->
                found[DocumentRef(DocumentType.CASH_DEPOSIT_CORRECTION, id)] = BookItemDetail(slip, null)
            }
        }
        // Slice 14e (UC-POS-021): a deposit's confirmation shows its deposit's slip and no party.
        ids(documents, DocumentType.CASH_DEPOSIT_CONFIRMATION).takeIf { it.isNotEmpty() }?.let { ids ->
            rows(
                "SELECT k.id, d.slip_reference AS a, NULL::text AS b FROM cash_deposit_confirmation k JOIN cash_deposit d " +
                    "ON d.tenant_id = k.tenant_id AND d.id = k.cash_deposit_id",
                ids,
                alias = "k.",
            ).forEach { (id, slip, _) ->
                found[DocumentRef(DocumentType.CASH_DEPOSIT_CONFIRMATION, id)] = BookItemDetail(slip, null)
            }
        }
        // 10a-2 (UC-SAL-011): a cheque's return shows its receipt's cheque number and the customer's legal name.
        ids(documents, DocumentType.RECEIPT_RETURN).takeIf { it.isNotEmpty() }?.let { ids ->
            val returns =
                rows(
                    "SELECT t.id, r.reference AS a, r.customer_id::text AS b FROM receipt_return t JOIN receipt r " +
                        "ON r.tenant_id = t.tenant_id AND r.id = t.receipt_id",
                    ids,
                    alias = "t.",
                )
            val names = customers.find(returns.mapNotNull { it.third?.let(UUID::fromString) }.distinct()).mapValues { it.value.legalName }
            returns.forEach { (id, reference, customer) ->
                found[DocumentRef(DocumentType.RECEIPT_RETURN, id)] =
                    BookItemDetail(reference, customer?.let { names[UUID.fromString(it)] })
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
        alias: String = "",
    ): List<Triple<UUID, String?, String?>> =
        jdbc
            .sql("$select WHERE ${alias}tenant_id = :tenant AND ${alias}id = ANY(:ids) ORDER BY ${alias}id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getString("a"), rs.getString("b")) }
            .list()
}

/**
 * `treasury.api.BookItemChains` (UC-TRE-011 A5, BR-TRE-011 as revised with the user's decision of 2026-11-27): the document chains of
 * `sales` that reach a bank account. A cash deposit heads its own chain and its corrections' (`cash_deposit_correction.cash_deposit_id`,
 * UC-POS-010) and, since slice 14e, its confirmations' (`cash_deposit_confirmation.cash_deposit_id`, UC-POS-021); a receipt heads its own and its cheque's returns' (`receipt_return.receipt_id`, UC-SAL-011). A deposit's or a receipt's
 * own entry names it, and its agreement check keeps it existing, so neither is read; a correction's and a return's head is read by
 * primary key, without a lock (neither column ever changes, their guards freeze them). A sale has no chain beyond its own entry.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class SalesBookItemChains(
    private val jdbc: JdbcClient,
) : BookItemChains {
    override fun chains(documents: Collection<DocumentRef>): Map<DocumentRef, DocumentRef> {
        val found = mutableMapOf<DocumentRef, DocumentRef>()
        documents.filter { it.type == DocumentType.CASH_DEPOSIT || it.type == DocumentType.RECEIPT }.forEach { found[it] = it }
        heads(documents, DocumentType.CASH_DEPOSIT_CORRECTION, "SELECT id, cash_deposit_id AS head FROM cash_deposit_correction")
            .forEach { (id, head) ->
                found[DocumentRef(DocumentType.CASH_DEPOSIT_CORRECTION, id)] = DocumentRef(DocumentType.CASH_DEPOSIT, head)
            }
        heads(documents, DocumentType.CASH_DEPOSIT_CONFIRMATION, "SELECT id, cash_deposit_id AS head FROM cash_deposit_confirmation")
            .forEach { (id, head) ->
                found[DocumentRef(DocumentType.CASH_DEPOSIT_CONFIRMATION, id)] = DocumentRef(DocumentType.CASH_DEPOSIT, head)
            }
        heads(documents, DocumentType.RECEIPT_RETURN, "SELECT id, receipt_id AS head FROM receipt_return")
            .forEach { (id, head) ->
                found[DocumentRef(DocumentType.RECEIPT_RETURN, id)] = DocumentRef(DocumentType.RECEIPT, head)
            }
        return found
    }

    /** [select] is one of this class's own texts, never a client's. */
    private fun heads(
        documents: Collection<DocumentRef>,
        type: DocumentType,
        select: String,
    ): List<Pair<UUID, UUID>> {
        val ids = documents.filter { it.type == type }.map { it.id }.distinct()
        if (ids.isEmpty()) return emptyList()
        return jdbc
            .sql("$select WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getObject("head", UUID::class.java) }
            .list()
    }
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
                    "AND fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE') " +
                    // Slice 15d stage 4: a note refunded at a bank is held the same way, so that its rejection or cancellation can
                    // always reverse an entry no closed reconciliation has matched.
                    "UNION SELECT entry_id FROM sale_note WHERE tenant_id = :tenant AND entry_id = ANY(:ids) " +
                    "AND status = 'AUTORIZADA' AND fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE') ORDER BY entry_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *entryIds.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("entry_id", UUID::class.java) }
            .list()
            .toSet()
    }
}
