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
}

/** The document a movement belongs to: a sale, or a receipt (a return is shown on its receipt). */
internal enum class CustomerStatementDocument { SALE, RECEIPT }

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
