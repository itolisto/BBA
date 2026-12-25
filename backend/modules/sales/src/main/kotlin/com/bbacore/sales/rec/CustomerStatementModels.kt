package com.bbacore.sales.rec

import java.time.LocalDate
import java.util.UUID

/** UC-SAL-025 (BR-SAL-032): what moves a customer's balance, each on its own date. */
internal enum class CustomerStatementKind {
    /** A credit sale: a charge of its total on its sale date. */
    SALE,

    /** A credit sale's annulment: a credit on the Guatemala date of its void. */
    SALE_VOID,

    /** A receipt: a credit of its amount on its receipt date. */
    RECEIPT,

    /** A receipt's void: a charge on the date of the void. */
    RECEIPT_VOID,

    /** A cheque's return (UC-SAL-011): a charge on its return date. */
    CHEQUE_RETURN,

    /** The void of a cheque's return (UC-SAL-012): a credit on the date of that void. */
    CHEQUE_RETURN_VOID,

    /** Slice 15c: a posted cargo, a charge of its amount on its date. */
    NOTE_CARGO,

    /** A cargo's void: a credit on the date of the void. */
    NOTE_CARGO_VOID,

    /** An abono: a credit of its amount on its date. */
    NOTE_ABONO,

    /** An abono's void: a charge on the date of the void. */
    NOTE_ABONO_VOID,

    /** Slice 15d: an authorised credit note refunded to the balance, a credit of its total on its date. */
    SALE_NOTE,

    /** A credit note's cancellation: a charge on the date it is cancelled. */
    SALE_NOTE_VOID,

    /** Slice 15d stage 5 (BR-SAL-041): an authorised debit note, a charge of its total on its date. */
    DEBIT_NOTE,

    /** A debit note's cancellation: a credit on the date it is cancelled. */
    DEBIT_NOTE_VOID,

    /**
     * BR-SAL-050: what moved between a sale's balance and what is owed to the customer: a charge when it becomes owed (the credit that
     * paid it no longer lowers the balance), a credit when it no longer is. Its document is the sale; its reference, the document that
     * caused it.
     */
    REFUND_TRANSFER,
}

/** The document a movement belongs to: a sale, a receipt (a return is shown on its receipt), or (15c) a customer note, or (15d) a sale's fiscal note. */
internal enum class CustomerStatementDocument { SALE, RECEIPT, NOTE, SALE_NOTE, DEBIT_NOTE }

internal data class StatementCustomerRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
    val status: String,
)

internal data class CustomerStatementMovement(
    val date: LocalDate,
    val kind: CustomerStatementKind,
    val documentType: CustomerStatementDocument,
    val documentId: UUID,
    val number: String,
    val reference: String?,
    val dueDate: LocalDate?,
    val charge: Long,
    val credit: Long,
    val balance: Long,
)

/** A statement's sums over its movements (cents). */
internal data class StatementTotals(
    val charges: Long,
    val credits: Long,
)

/** A document with a balance at the statement's `to`: its total, balance and the days past its due date then (0 when not due). */
internal data class StatementOpenDocument(
    val id: UUID,
    val number: String,
    val date: LocalDate,
    val dueDate: LocalDate,
    val total: Long,
    val balance: Long,
    val daysPastDue: Int,
    /** Slice 15c: `SALE` or `NOTE` (a cargo). */
    val documentType: CustomerStatementDocument = CustomerStatementDocument.SALE,
)

internal data class CustomerStatementResponse(
    val customer: StatementCustomerRef,
    val from: LocalDate,
    val to: LocalDate,
    val openingBalance: Long,
    val movements: List<CustomerStatementMovement>,
    val totals: StatementTotals,
    val closingBalance: Long,
    val openDocuments: List<StatementOpenDocument>,
)
