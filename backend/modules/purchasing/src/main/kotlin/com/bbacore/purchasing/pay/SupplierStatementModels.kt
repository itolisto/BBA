package com.bbacore.purchasing.pay

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.util.UUID

/** UC-PAY-030 (BR-PAY-040): what moves a supplier's balance, each on its own date. */
internal enum class SupplierStatementKind {
    /** A supplier invoice: a charge of its total on its invoice date. */
    INVOICE,

    /** An invoice's void: a credit on the Guatemala date of the void. */
    INVOICE_VOID,

    /** A posted payment: a credit of its total on its payment date. */
    PAYMENT,

    /** A payment's void: a charge on the date of the void. */
    PAYMENT_VOID,

    /**
     * Slice 14c-1 stage b (BR-PAY-032): the part of an invoice an advance pays, a credit on the invoice's date right after its charge;
     * `reference` is the advance's number.
     */
    ADVANCE_APPLICATION,

    /** The application given back by the invoice's void: a charge on the date of the void, right after the void's credit. */
    ADVANCE_APPLICATION_VOID,

    /**
     * Slice 14d-1 (BR-PAY-049): a supplier's credit note, the part that lowers an invoice's payable, a credit on the note's date; the
     * movement names the cited invoice and the note's number.
     */
    CREDIT_NOTE,

    /** The note given back by its void: a charge on the date of the void. */
    CREDIT_NOTE_VOID,

    /**
     * Slice 14d-2 (BR-PAY-051): an `ABONO` regularisation note, a charge of its amount on its date (the supplier is owed more); a
     * `CARGO` note is a debit balance, shown in none of the statement's figures (C-004 counts payables only).
     */
    REGULARISATION,

    /** An `ABONO` note's void: a credit on the Guatemala date of the void. */
    REGULARISATION_VOID,
}

/** The document a movement belongs to. */
internal enum class SupplierStatementDocument { SUPPLIER_INVOICE, SUPPLIER_PAYMENT, SUPPLIER_REGULARISATION }

internal data class StatementSupplierRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    @field:Schema(description = "Null for a supplier from abroad (BR-SUP-022)")
    val nit: String?,
    val status: String,
)

/** [reference]: the invoice's DTE (series and number) or the payment's own reference. */
internal data class SupplierStatementMovement(
    val date: LocalDate,
    val kind: SupplierStatementKind,
    val documentType: SupplierStatementDocument,
    val documentId: UUID,
    val number: String,
    val reference: String?,
    val dueDate: LocalDate?,
    val charge: Long,
    val credit: Long,
    val balance: Long,
)

internal data class SupplierStatementTotals(
    val charges: Long,
    val credits: Long,
)

/** An invoice with a balance at the statement's `to`: its DTE, total, balance and the days past its due date then (0 when not due). */
internal data class SupplierStatementOpenDocument(
    val id: UUID,
    val number: String,
    val dte: String,
    val date: LocalDate,
    val dueDate: LocalDate,
    val total: Long,
    val balance: Long,
    val daysPastDue: Int,
)

internal data class SupplierStatementResponse(
    val supplier: StatementSupplierRef,
    val from: LocalDate,
    val to: LocalDate,
    val openingBalance: Long,
    val movements: List<SupplierStatementMovement>,
    val totals: SupplierStatementTotals,
    val closingBalance: Long,
    val openDocuments: List<SupplierStatementOpenDocument>,
)
