package com.bbacore.integrations.dte

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.org.api.CompanyProfile
import com.bbacore.purchasing.api.DteCandidate
import com.bbacore.purchasing.api.DteCheck
import com.bbacore.purchasing.api.DteInvoiceMatch
import com.bbacore.purchasing.api.ReceivedDteChecks
import com.bbacore.purchasing.api.SupplierInvoices
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * The row analysis of UseCase-INT.md (BR-INT-004, BR-INT-005): computed on every read, never stored. One call to
 * `purchasing.api.ReceivedDteChecks` for every row of the batch, one to `SupplierInvoices.states` for the linked invoices and one
 * for the names of who recorded or discarded, and since slice 17-rest one read of the company's NIT when a row names its receiver
 * (`org.api.CompanyProfile`): a fixed number of statements whatever the number of rows (TC-INT-003-10).
 *
 * **Visibility** (UseCase-INT.md, "Implementation Status"; Claude's choice, stage 1, widened in the 10b fix round, L2): the analysis
 * is always computed whole ([analysed]), and the record and the bulk decide on it; only the answer a session sees is cut ([visible],
 * through [analyse]): the state, the issue codes and `bulkReady` are the same for every reader, and so are the batch's counts. The
 * fields that tell a supplier's, an invoice's or an order's facts are left out without the code that reads them: without
 * `supplier.read` the supplier, the expense and the params of the supplier's and the expense's issues; without
 * `supplier_invoice.read` the invoice, the alert and the params of `DUPLICATE_INVOICE` (`by`) and `DUPLICATE_DIFFERS` (`fields`);
 * without `purchase_order.read` the orders and the counts of `ORDER_MATCH` and `OPEN_ORDERS`.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class DteAnalysis(
    private val checks: ReceivedDteChecks,
    private val invoices: SupplierInvoices,
    private val actors: ActorDirectory,
    private val company: CompanyProfile,
) {
    /** One row analysed: its whole answer (no field cut), and purchasing's [check] the record decides with (UC-INT-004, 005). */
    class Analysed(
        val row: DteRowResponse,
        val check: DteCheck,
    )

    /** [rows] analysed now, in their order, shown to a session holding [permissions] ([visible]). */
    fun analyse(
        rows: List<StoredRow>,
        permissions: Set<String>,
    ): List<DteRowResponse> = analysed(rows).map { visible(it.row, permissions) }

    /** [rows] analysed now, in their order, each whole with its check (the same statements as [analyse]); never answered as is. */
    fun analysed(rows: List<StoredRow>): List<Analysed> {
        if (rows.isEmpty()) return emptyList()
        val found = checks.check(rows.map(::candidate))
        val linked = invoices.states(rows.mapNotNull { it.invoiceId })
        val names = actors.namesOf((rows.mapNotNull { it.recordedBy } + rows.mapNotNull { it.discardedBy }).toSet())
        // Slice 17-rest (BR-INT-004 as revised): only an XML row names its receiver; with no company NIT nothing is compared.
        val companyNit = if (rows.any { it.receiverNit != null }) company.nit() else null
        return rows.map { row ->
            val check = checkNotNull(found[row.id]) { "every candidate is answered" }
            val linkedInvoice = row.invoiceId?.let { linked[it] }?.let { DteInvoiceView(it.id, it.number, it.status) }
            val result = state(row, check, linkedInvoice, companyNit)
            Analysed(
                row =
                    DteRowResponse(
                        id = row.id,
                        version = row.version,
                        position = row.position,
                        issuer = DteIssuer(row.issuerNit, row.issuerName),
                        dteType = row.dteType,
                        series = row.series,
                        number = row.number,
                        authorization = row.authorization,
                        issueDate = row.issueDate,
                        satStatus = row.satStatus,
                        satStatusChangedAt = row.satStatusChangedAt,
                        currency = row.currency,
                        total = row.total,
                        vat = row.vat,
                        idp = row.idp,
                        lineCount = row.lineCount,
                        receiverNit = row.receiverNit,
                        status = result.state,
                        bulkReady = result.bulkReady,
                        issues = result.issues,
                        alert = result.alert,
                        supplier = check.supplier?.let { DteSupplierView(it.id, it.code, it.legalName, it.status) },
                        invoice = result.invoice,
                        orders = result.orders,
                        expense = result.expense,
                        recordedAt = row.recordedAt,
                        recordedBy = row.recordedBy?.let { DtePerson(it, names[it]) },
                        discardReason = row.discardReason,
                        discardedAt = row.discardedAt,
                        discardedBy = row.discardedBy?.let { DtePerson(it, names[it]) },
                    ),
                check = check,
            )
        }
    }

    /**
     * [row] as a session holding [permissions] sees it (the class's **Visibility**): its state, issue codes and `bulkReady` unchanged,
     * the facts of a supplier, an invoice or an order left out without the code that reads them. An issue code this class does not
     * name is the expense check's (purchasing's) and is cut with the supplier's facts: a new code is hidden until it is named.
     */
    fun visible(
        row: DteRowResponse,
        permissions: Set<String>,
    ): DteRowResponse {
        val seeSuppliers = IntPermissions.SUPPLIER_READ in permissions
        val seeInvoices = IntPermissions.SUPPLIER_INVOICE_READ in permissions
        val seeOrders = IntPermissions.PURCHASE_ORDER_READ in permissions
        if (seeSuppliers && seeInvoices && seeOrders) return row
        return row.copy(
            supplier = row.supplier?.takeIf { seeSuppliers },
            invoice = row.invoice?.takeIf { seeInvoices },
            alert = row.alert?.takeIf { seeInvoices },
            orders = if (seeOrders) row.orders else emptyList(),
            expense = row.expense?.takeIf { seeSuppliers },
            issues =
                row.issues.map { issue ->
                    val seen =
                        when (issue.code) {
                            in ROW_ISSUES -> true
                            DUPLICATE_INVOICE, DUPLICATE_DIFFERS -> seeInvoices
                            ORDER_MATCH, OPEN_ORDERS -> seeOrders
                            else -> seeSuppliers
                        }
                    if (seen || issue.params.isEmpty()) issue else issue.copy(params = emptyMap())
                },
        )
    }

    private class Result(
        val state: DteRowState,
        val issues: List<DteIssue>,
        val bulkReady: Boolean = false,
        val alert: String? = null,
        val invoice: DteInvoiceView? = null,
        val orders: List<DteOrderView> = emptyList(),
        val expense: DteExpenseView? = null,
    )

    /** The first state that applies, in the order of UseCase-INT.md, "The row analysis"; every finding in the issues. */
    @Suppress("CyclomaticComplexMethod")
    private fun state(
        row: StoredRow,
        check: DteCheck,
        linked: DteInvoiceView?,
        companyNit: String?,
    ): Result {
        val annulled = row.satStatus == ANULADO
        // 1. Discarded: what the user did is final (UC-INT-006); the voided invoice it may keep is shown as history.
        if (row.status == DteStoredStatus.DESCARTADA) return Result(DteRowState.DESCARTADA, emptyList(), invoice = linked)
        // 2. Recorded, its invoice live (posted, or waiting for its authorisation since slice 12c); flagged when SAT shows it annulled since (BR-INT-007).
        if (row.status == DteStoredStatus.REGISTRADA && linked?.status in DteStore.LIVE_STATUSES) {
            return Result(
                DteRowState.REGISTRADA,
                if (annulled) listOf(DteIssue(SAT_ANNULLED)) else emptyList(),
                alert = if (annulled) ALERT else null,
                invoice = linked,
            )
        }
        // Pending, or recorded with its invoice voided or discarded since: analysed as pending (A2 of UC-INT-003).
        val issues = mutableListOf<DteIssue>()
        val supplier = check.supplier
        val duplicate = check.duplicate?.let { DteInvoiceView(it.id, it.number, it.status) }
        if (annulled) issues += DteIssue(SAT_ANNULLED)
        check.duplicate?.let { issues += DteIssue(DUPLICATE_INVOICE, mapOf("by" to it.by.name)) }
        // 4. A duplicate whose live invoice says otherwise than SAT's file (the fix round of slice 11a-1, the user's decision
        // 2026-11-30, BR-INT-005): flagged with an alert; the invoice is never changed, the accountant voids and records it again.
        val differs = if (annulled) emptyList() else check.duplicate?.let { differences(row, it) }.orEmpty()
        if (differs.isNotEmpty()) issues += DteIssue(DUPLICATE_DIFFERS, mapOf("fields" to differs))
        val exceptions = mutableListOf<DteIssue>()
        if (supplier == null) exceptions += DteIssue(SUPPLIER_UNKNOWN)
        when (row.dteType) {
            in ACCEPTED_TYPES -> Unit
            in NOTES -> exceptions += DteIssue(NOTE_NOT_SUPPORTED, mapOf("type" to row.dteType))
            else -> exceptions += DteIssue(TYPE_NOT_SUPPORTED, mapOf("type" to row.dteType))
        }
        if (row.currency != GTQ) exceptions += DteIssue(CURRENCY_NOT_GTQ, mapOf("currency" to row.currency))
        // Slice 17-rest: an XML received by another NIT than the company's (UC-INT-003 as revised).
        if (row.receiverNit != null && companyNit != null && row.receiverNit != companyNit) {
            exceptions += DteIssue(RECEIVER_NOT_COMPANY, mapOf("receiverNit" to row.receiverNit))
        }
        issues += exceptions
        val blocks = mutableListOf<DteIssue>()
        if (supplier != null && supplier.status != ACTIVE) blocks += DteIssue(SUPPLIER_NOT_ACTIVE, mapOf("status" to supplier.status))
        if (supplier != null && supplier.withholdingRequired) {
            blocks += DteIssue(SUPPLIER_WITHHOLDING, mapOf("mode" to supplier.isrWithholdingMode, "regime" to supplier.isrRegime))
        }
        issues += blocks
        val orders = check.matchingOrders.map { DteOrderView(it.id, it.number, it.pendingAmount) }
        if (orders.isNotEmpty()) issues += DteIssue(ORDER_MATCH, mapOf("count" to orders.size))
        val previous = linked // a voided invoice of a row analysed again
        return when {
            annulled -> Result(DteRowState.ANULADA_SAT, issues, alert = duplicate?.let { ALERT }, invoice = duplicate ?: previous)
            duplicate != null ->
                Result(DteRowState.DUPLICADA, issues, alert = if (differs.isEmpty()) null else DIFFERS_ALERT, invoice = duplicate)
            exceptions.isNotEmpty() -> Result(DteRowState.EXCEPCION, issues, invoice = previous)
            blocks.isNotEmpty() -> Result(DteRowState.BLOQUEADA, issues, invoice = previous)
            orders.isNotEmpty() -> Result(DteRowState.CON_OC, issues, invoice = previous, orders = orders)
            else -> {
                // 8. Ready; for bulk only when the expense check of BR-INT-005 finds nothing (the open orders do not keep it out).
                val expense = checkNotNull(check.expense) { "a row with a supplier has its expense check" }
                issues += expense.findings.map { DteIssue(it.code, it.params) }
                if (check.openOrders > 0) issues += DteIssue(OPEN_ORDERS, mapOf("count" to check.openOrders))
                // Slice 17-rest (BR-INT-005 as revised): a row with its XML's lines is recorded through the form, never in bulk.
                if (row.lineCount > 0) issues += DteIssue(LINES_PRESENT, mapOf("count" to row.lineCount))
                Result(
                    DteRowState.LISTA,
                    issues,
                    // Slice 17-rest stage 5 (BR-TAX-030): a row with IDP is recorded with it (no longer IDP_PRESENT); its one line is
                    // the total less the IDP, so a row whose IDP leaves no amount is never ready for bulk.
                    bulkReady = expense.findings.isEmpty() && row.lineCount == 0 && row.total - (row.idp ?: 0) >= 1,
                    invoice = previous,
                    expense =
                        expense.account?.let { account ->
                            DteExpenseView(
                                account = DteNamedView(account.id, account.code, account.name),
                                costCenter = expense.costCenter?.let { DteNamedView(it.id, it.code, it.name) },
                                vatCredit = expense.vatCredit,
                                base = expense.base,
                                vat = expense.vat,
                            )
                        },
                )
            }
        }
    }

    /**
     * What a live [invoice] of the row's DTE says otherwise than SAT's file, in this order: `dteType`, its type is not the row's;
     * `vatCredit`, it claims IVA credit while the file gives the DTE an IVA of 0 or the type `FPEQ` (a file without the IVA is no
     * reason, as UC-INT-004 E4).
     */
    private fun differences(
        row: StoredRow,
        invoice: DteInvoiceMatch,
    ): List<String> =
        buildList {
            if (invoice.dteType != row.dteType) add(FIELD_DTE_TYPE)
            if (invoice.vatCredit && (row.vat == 0L || row.dteType == SMALL_TAXPAYER)) add(FIELD_VAT_CREDIT)
        }

    companion object {
        /** A stored row as purchasing's candidate (its id the key). */
        fun candidate(row: StoredRow) =
            DteCandidate(
                row.id,
                row.issuerNit,
                row.series,
                row.number,
                row.authorization,
                row.issueDate,
                row.dteType,
                row.total,
                row.vat,
                row.idp ?: 0,
            )

        const val LIVE = "CONTABILIZADA"
        const val ANULADO = "ANULADO"
        const val ACTIVE = "ACTIVO"
        const val GTQ = "GTQ"
        const val ALERT = "ANULADA_SAT_REGISTRADA"
        const val DIFFERS_ALERT = "DUPLICADA_DIFIERE"
        const val SMALL_TAXPAYER = "FPEQ"
        const val FIELD_DTE_TYPE = "dteType"
        const val FIELD_VAT_CREDIT = "vatCredit"
        val ACCEPTED_TYPES = setOf("FACT", "FCAM", "FPEQ")
        val NOTES = setOf("NCRE", "NDEB")
        const val SAT_ANNULLED = "SAT_ANNULLED"
        const val DUPLICATE_INVOICE = "DUPLICATE_INVOICE"
        const val DUPLICATE_DIFFERS = "DUPLICATE_DIFFERS"
        const val SUPPLIER_UNKNOWN = "SUPPLIER_UNKNOWN"
        const val NOTE_NOT_SUPPORTED = "NOTE_NOT_SUPPORTED"
        const val TYPE_NOT_SUPPORTED = "TYPE_NOT_SUPPORTED"
        const val CURRENCY_NOT_GTQ = "CURRENCY_NOT_GTQ"
        const val SUPPLIER_NOT_ACTIVE = "SUPPLIER_NOT_ACTIVE"
        const val SUPPLIER_WITHHOLDING = "SUPPLIER_WITHHOLDING"
        const val ORDER_MATCH = "ORDER_MATCH"
        const val OPEN_ORDERS = "OPEN_ORDERS"
        const val RECEIVER_NOT_COMPANY = "RECEIVER_NOT_COMPANY"
        const val LINES_PRESENT = "LINES_PRESENT"

        /** The issues whose params come from the row itself (the file's own facts), shown to every reader. */
        val ROW_ISSUES =
            setOf(
                SAT_ANNULLED,
                SUPPLIER_UNKNOWN,
                NOTE_NOT_SUPPORTED,
                TYPE_NOT_SUPPORTED,
                CURRENCY_NOT_GTQ,
                RECEIVER_NOT_COMPANY,
                LINES_PRESENT,
            )
    }
}
