package com.bbacore.purchasing.pay

import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.AccountRef
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.ControlledAccounts
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.SupplierAccount
import com.bbacore.partners.api.SupplierAccounts
import com.bbacore.partners.api.SupplierTerms
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.api.DteCandidate
import com.bbacore.purchasing.api.DteCheck
import com.bbacore.purchasing.api.DteExpense
import com.bbacore.purchasing.api.DteFinding
import com.bbacore.purchasing.api.DteInvoiceMatch
import com.bbacore.purchasing.api.DteOrderMatch
import com.bbacore.purchasing.api.DteRef
import com.bbacore.purchasing.api.DteSupplier
import com.bbacore.purchasing.api.DuplicateBy
import com.bbacore.purchasing.api.ReceivedDteChecks
import com.bbacore.purchasing.pur.amountOfBase
import com.bbacore.tax.api.TaxRates
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

/**
 * `purchasing.api.ReceivedDteChecks` (UseCase-PAY.md, "What increment 10b adds"; BR-INT-004, BR-INT-005): the facts the analysis of a
 * batch of received DTEs needs, read set-based, one statement per kind of lookup whatever the number of candidates:
 *
 * 1. the suppliers of the distinct NITs (`Suppliers.byNits`, `supplier_nit_uq`);
 * 2. the live invoices of the authorisations (`supplier_invoice_dte_authorization_uq`, partial on live invoices);
 * 3. the live invoices of the matched suppliers' series and numbers (`supplier_invoice_dte_uq`, joined with the candidates);
 *    both with the invoice's DTE type and IVA credit (since the fix round of slice 11a-1, so the analysis compares them with the DTE);
 * 4. the open orders of the matched suppliers with their lines and what the live invoices billed of each (UC-PUR-010's sums,
 *    `purchase_order_supplier_idx`, `supplier_invoice_line_order_idx`), the pending amount per line rounded as UC-PUR-010 does;
 * 5. the accounts the expense would post to (`Accounts.find`), the roles `SUPPLIERS` and `VAT_CREDIT`, the bank accounts' holds on
 *    the debit accounts (`AccountHolds.heldAmong`), the suppliers' own accounts (`SupplierAccounts.allowedAmong`, BR-SUP-010) and
 *    the suppliers' cost centres (`Dimensions.findAll`).
 *
 * The tests of the record are the same predicates ([withholdingRequired], [expenseAccountError], [baseOf]), so the analysis and
 * UC-PAY-003 do not drift. No lock: the record checks everything again under its locks.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class ReceivedDtes(
    private val jdbc: JdbcClient,
    private val suppliers: Suppliers,
    private val supplierAccounts: SupplierAccounts,
    private val accounts: Accounts,
    private val systemAccounts: SystemAccounts,
    private val holds: List<AccountHolds>,
    /** Since slice 12a stage 3: the accounts of `inventory`'s nodes and products (BR-INV-015, BR-PAY-009 as widened). */
    private val controlled: List<ControlledAccounts>,
    private val dimensions: Dimensions,
    private val taxRates: TaxRates,
) : ReceivedDteChecks {
    private class Live(
        val id: UUID,
        val number: String,
        val dteType: String,
        val vatCredit: Boolean,
        val status: String,
    )

    override fun check(candidates: Collection<DteCandidate>): Map<UUID, DteCheck> {
        if (candidates.isEmpty()) return emptyMap()
        val tenant = TenantContext.require()
        val found = suppliers.byNits(candidates.map { it.issuerNit }.distinct())

        // 2: the live invoices of the authorisations.
        val authorizations = candidates.mapNotNull { it.authorization }.distinct()
        val byAuthorization =
            if (authorizations.isEmpty()) {
                emptyMap()
            } else {
                jdbc
                    .sql(
                        "SELECT id, number, dte_type, vat_credit, status, dte_authorization FROM supplier_invoice " +
                            "WHERE tenant_id = :tenant AND dte_authorization = ANY(:authorizations) " +
                            "AND status NOT IN ('ANULADA', 'DESCARTADA') ORDER BY dte_authorization, id",
                    ).param("tenant", tenant)
                    .param("authorizations", SqlArrayValue("uuid", *authorizations.toTypedArray()))
                    .query { rs, _ ->
                        rs.getObject("dte_authorization", UUID::class.java) to live(rs)
                    }.list()
                    .groupBy({ it.first }, { it.second })
            }

        // 3: the live invoices of the matched suppliers' series and numbers, ignoring case (BR-PAY-002).
        val keyed = candidates.mapNotNull { c -> found[c.issuerNit]?.let { Triple(it.id, upper(c.series), upper(c.number)) } }.distinct()
        val bySeries =
            if (keyed.isEmpty()) {
                emptyMap()
            } else {
                jdbc
                    .sql(
                        "SELECT i.id, i.number, i.dte_type, i.vat_credit, i.status, i.supplier_id, i.dte_series_key, i.dte_number_key " +
                            "FROM supplier_invoice i " +
                            "JOIN unnest(CAST(:suppliers AS uuid[]), CAST(:series AS text[]), CAST(:numbers AS text[])) " +
                            "AS c (supplier_id, series_key, number_key) ON i.supplier_id = c.supplier_id " +
                            "AND i.dte_series_key = c.series_key AND i.dte_number_key = c.number_key " +
                            "WHERE i.tenant_id = :tenant AND i.status NOT IN ('ANULADA', 'DESCARTADA') ORDER BY i.id",
                    ).param("tenant", tenant)
                    .param("suppliers", SqlArrayValue("uuid", *keyed.map { it.first }.toTypedArray()))
                    .param("series", SqlArrayValue("text", *keyed.map { it.second }.toTypedArray()))
                    .param("numbers", SqlArrayValue("text", *keyed.map { it.third }.toTypedArray()))
                    .query { rs, _ ->
                        Triple(
                            rs.getObject("supplier_id", UUID::class.java),
                            rs.getString("dte_series_key"),
                            rs.getString("dte_number_key"),
                        ) to live(rs)
                    }.list()
                    .toMap()
            }

        val supplierIds = found.values.map { it.id }.distinct()
        val openOrders = openOrders(supplierIds)
        val expenses = expenses(candidates, found)

        return candidates.associate { c ->
            val supplier = found[c.issuerNit]
            // Every live invoice of the DTE, the first its duplicate: by authorisation, then by the supplier's series and number.
            val byAuth =
                c.authorization?.let { byAuthorization[it] }.orEmpty().map {
                    DteInvoiceMatch(it.id, it.number, DuplicateBy.AUTHORIZATION, it.dteType, it.vatCredit, it.status)
                }
            val bySeriesNumber =
                supplier
                    ?.let { bySeries[Triple(it.id, upper(c.series), upper(c.number))] }
                    ?.takeIf { live ->
                        byAuth.none { it.id == live.id }
                    }?.let { DteInvoiceMatch(it.id, it.number, DuplicateBy.SERIES_NUMBER, it.dteType, it.vatCredit, it.status) }
            val duplicates = byAuth + listOfNotNull(bySeriesNumber)
            val duplicate = duplicates.firstOrNull()
            val orders = supplier?.let { openOrders[it.id] }.orEmpty()
            c.key to
                DteCheck(
                    supplier =
                        supplier?.let {
                            DteSupplier(
                                it.id,
                                it.code,
                                it.legalName,
                                it.status,
                                it.vatRegime,
                                it.isrRegime,
                                it.isrWithholdingMode,
                                withholdingRequired(it),
                            )
                        },
                    duplicate = duplicate,
                    duplicates = duplicates,
                    // Slice 17-rest stage 5 (BR-TAX-030): an order bills the lines, the IDP stays outside them.
                    matchingOrders = orders.filter { it.pendingAmount == c.total - c.idp },
                    openOrders = orders.size,
                    expense = expenses[c.key],
                )
        }
    }

    /**
     * 4: each supplier's open orders (`APROBADA`, `FACTURADA_PARCIAL`) that still have something to bill, oldest first, with their
     * pending amount: per line its quantity less what the live invoices billed, in base units, priced as UC-PUR-010 does
     * ([amountOfBase]: the price is per presentation of the line's factor, BR-PUR-008; half up once per line), then summed. One
     * statement for every supplier.
     */
    private fun openOrders(supplierIds: List<UUID>): Map<UUID, List<DteOrderMatch>> {
        if (supplierIds.isEmpty()) return emptyMap()

        class Line(
            val orderId: UUID,
            val number: String,
            val supplierId: UUID,
            val orderDate: LocalDate,
            val pending: Long,
        )
        val lines =
            jdbc
                .sql(
                    "SELECT o.id, o.number, o.supplier_id, o.order_date, l.quantity, l.unit_price, l.factor, " +
                        // BR-PUR-004 as revised (slice 12c): posted invoices bill (less their authorised excess), waiting ones hold.
                        "coalesce((SELECT sum(il.quantity - il.authorized_excess) FROM supplier_invoice_line il " +
                        "JOIN supplier_invoice i ON i.tenant_id = il.tenant_id AND i.id = il.invoice_id " +
                        "AND i.status IN ('CONTABILIZADA', 'PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') " +
                        "WHERE il.tenant_id = l.tenant_id AND il.purchase_order_id = l.order_id " +
                        "AND il.order_line_no = l.line_no), 0) AS billed FROM purchase_order o JOIN purchase_order_line l " +
                        "ON l.tenant_id = o.tenant_id AND l.order_id = o.id WHERE o.tenant_id = :tenant " +
                        "AND o.supplier_id = ANY(:suppliers) " +
                        "AND o.status IN ('APROBADA', 'FACTURADA_PARCIAL') ORDER BY o.order_date, o.number, o.id, l.line_no",
                ).param("tenant", TenantContext.require())
                .param("suppliers", SqlArrayValue("uuid", *supplierIds.toTypedArray()))
                .query { rs, _ ->
                    val pending = rs.getLong("quantity") - rs.getLong("billed")
                    Line(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        rs.getObject("supplier_id", UUID::class.java),
                        rs.getObject("order_date", LocalDate::class.java),
                        if (pending > 0) amountOfBase(pending, rs.getLong("unit_price"), rs.getInt("factor")) else 0,
                    )
                }.list()
        // The statement's order (date, number, id) is kept by groupBy, so each supplier's orders stay oldest first.
        return lines
            .groupBy { it.orderId }
            .values
            .mapNotNull { order ->
                val first = order.first()
                val pending = order.sumOf { it.pending }
                if (pending <= 0) null else first.supplierId to DteOrderMatch(first.orderId, first.number, first.orderDate, pending)
            }.groupBy({ it.first }, { it.second })
    }

    /**
     * 5: the one-line expense invoice of each candidate whose NIT names a supplier, as UC-INT-005 would record it through UC-PAY-003's
     * tests (BR-INT-005): the debit account (BR-PAY-009), the dimensions the posting's accounts require against the supplier's cost
     * centre (no business line or project in bulk), the accounts of the posting (BR-PAY-012: the roles or the supplier's own,
     * BR-SUP-010), and the IVA at the date's rate against the file's (BR-PAY-008).
     */
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun expenses(
        candidates: Collection<DteCandidate>,
        found: Map<String, SupplierTerms>,
    ): Map<UUID, DteExpense> {
        val involved = candidates.mapNotNull { found[it.issuerNit] }.distinctBy { it.id }
        if (involved.isEmpty()) return emptyMap()
        val payablesRole = systemAccounts.accountFor(ROLE_SUPPLIERS)
        val vatRole = systemAccounts.accountFor(ROLE_VAT_CREDIT)
        // Slice 17-rest stage 5 (BR-TAX-030): the IDP's account, asked only when a candidate carries IDP.
        val idpRole = if (candidates.any { it.idp > 0 }) systemAccounts.accountFor(ROLE_FUEL_IDP) else null
        val debitIds = involved.mapNotNull { it.debitAccountId }.toSet()
        val ownPayables = involved.mapNotNull { it.payablesAccountId }.toSet()
        val ownVat = involved.mapNotNull { it.vatCreditAccountId }.toSet()
        val named = accounts.find(debitIds + ownPayables + ownVat + listOfNotNull(payablesRole, vatRole, idpRole))
        // The same test as the record's (UC-PAY-003 E3), so a row the analysis calls ready is recorded: the holds and, since slice 12a
        // stage 3, the accounts of nodes and products (BR-INV-015).
        val held =
            if (debitIds.isEmpty()) {
                emptySet()
            } else {
                holds.flatMapTo(mutableSetOf()) { it.heldAmong(EXPENSE_HOLD_ROLE, debitIds) } +
                    controlled.flatMap { it.controlledAmong(debitIds) }
            }
        val payablesAllowed = supplierAccounts.allowedAmong(SupplierAccount.PAYABLES, ownPayables)
        val vatAllowed = supplierAccounts.allowedAmong(SupplierAccount.VAT_CREDIT, ownVat)
        val costCenters =
            dimensions
                .findAll(
                    mapOf(DimensionKind.COST_CENTER to involved.mapNotNull { it.suggestedCostCenterId }.distinct()),
                )[DimensionKind.COST_CENTER]
                .orEmpty()

        fun code(id: UUID) = named[id]?.code

        return candidates
            .mapNotNull { c ->
                val supplier = found[c.issuerNit] ?: return@mapNotNull null
                val findings = mutableListOf<DteFinding>()
                val vatCredit = supplier.vatRegime == VAT_GENERAL && c.dteType != SMALL_TAXPAYER
                val rate = taxRates.vatRateBp(c.issueDate)
                // The one expense line is the total less the IDP (BR-TAX-030), on which the IVA is computed (BR-TAX-024).
                val net = c.total - c.idp
                val base = if (vatCredit && rate != null) baseOf(net, rate) else net
                val vat = net - base
                val debitId = supplier.debitAccountId
                val debit = debitId?.let { named[it] }
                if (debitId == null) {
                    findings += DteFinding(NO_DEBIT_ACCOUNT)
                } else if (debit == null || expenseAccountError(debit, held = debit.id in held) != null) {
                    findings += DteFinding(DEBIT_ACCOUNT_NOT_ALLOWED, mapOf("account" to code(debitId)))
                }
                // The accounts of the posting (UC-PAY-003 step 8, E11, E16): the supplier's own or the role's.
                val payables = supplier.payablesAccountId ?: payablesRole
                if (payables == null) findings += DteFinding(SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_SUPPLIERS))
                val vatAccount = if (vat > 0) supplier.vatCreditAccountId ?: vatRole else null
                if (vat > 0 && vatAccount == null) findings += DteFinding(SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_VAT_CREDIT))
                val idpAccount = if (c.idp > 0) idpRole else null
                if (c.idp > 0 && idpAccount == null) findings += DteFinding(SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_FUEL_IDP))
                supplier.vatCreditAccountId?.takeIf { vat > 0 && it !in vatAllowed }?.let {
                    findings +=
                        DteFinding(SUPPLIER_ACCOUNT_NOT_ALLOWED, mapOf("field" to SupplierAccount.VAT_CREDIT.field, "account" to code(it)))
                }
                supplier.payablesAccountId?.takeIf { it !in payablesAllowed }?.let {
                    findings +=
                        DteFinding(SUPPLIER_ACCOUNT_NOT_ALLOWED, mapOf("field" to SupplierAccount.PAYABLES.field, "account" to code(it)))
                }
                // The payables and IVA accounts the posting would use are active (the ledger refuses an inactive one, JRN_ACCOUNT_INACTIVE,
                // which a bulk record would answer as a refusal of the whole request; since 10b stage 2). Read in `named` above.
                listOfNotNull(payables, vatAccount, idpAccount).distinct().forEach { id ->
                    named[id]?.takeIf { it.status != ACTIVE }?.let { findings += DteFinding(ACCOUNT_INACTIVE, mapOf("account" to it.code)) }
                }
                // The dimensions every account of the posting requires (BR-JRN-013): the record gives the branch and the supplier's
                // cost centre only.
                val costCenter = supplier.suggestedCostCenterId?.let { costCenters[it] }
                val required =
                    listOfNotNull(debit, payables?.let { named[it] }, vatAccount?.let { named[it] }, idpAccount?.let { named[it] })
                        .flatMap(AccountRef::requiredDimensions)
                        .toSet()
                DIMENSIONS.filter { it in required }.forEach { dimension ->
                    if (dimension != COST_CENTER ||
                        costCenter == null
                    ) {
                        findings += DteFinding(DIMENSION_REQUIRED, mapOf("dimension" to dimension))
                    }
                }
                if (costCenter != null &&
                    !costCenter.active
                ) {
                    findings += DteFinding(COST_CENTER_INACTIVE, mapOf("costCenter" to costCenter.code))
                }
                if (c.vat != null && c.vat != vat) findings += DteFinding(VAT_DIFFERS, mapOf("computed" to vat, "file" to c.vat))
                c.key to
                    DteExpense(
                        account = debit?.let { DteRef(it.id, it.code, it.name) },
                        costCenter = costCenter?.let { DteRef(it.id, it.code, it.name) },
                        vatCredit = vatCredit,
                        base = base,
                        vat = vat,
                        findings = findings,
                    )
            }.toMap()
    }

    private fun upper(text: String) = text.uppercase(Locale.ROOT)

    /** A live invoice of statements 2 and 3, with the type it records and its IVA credit (read by the same statements). */
    private fun live(rs: ResultSet) =
        Live(
            rs.getObject("id", UUID::class.java),
            rs.getString("number"),
            rs.getString("dte_type"),
            rs.getBoolean("vat_credit"),
            rs.getString("status"),
        )

    private companion object {
        const val VAT_GENERAL = "GENERAL_12"
        const val SMALL_TAXPAYER = "FPEQ"
        const val ROLE_SUPPLIERS = "SUPPLIERS"
        const val ROLE_VAT_CREDIT = "VAT_CREDIT"
        const val ROLE_FUEL_IDP = "FUEL_IDP"
        const val COST_CENTER = "COST_CENTER"
        val DIMENSIONS = listOf(COST_CENTER, "BUSINESS_LINE", "PROJECT")
        const val NO_DEBIT_ACCOUNT = "NO_DEBIT_ACCOUNT"
        const val DEBIT_ACCOUNT_NOT_ALLOWED = "DEBIT_ACCOUNT_NOT_ALLOWED"
        const val DIMENSION_REQUIRED = "DIMENSION_REQUIRED"
        const val COST_CENTER_INACTIVE = "COST_CENTER_INACTIVE"
        const val SYSTEM_ACCOUNT_MISSING = "SYSTEM_ACCOUNT_MISSING"
        const val SUPPLIER_ACCOUNT_NOT_ALLOWED = "SUPPLIER_ACCOUNT_NOT_ALLOWED"
        const val VAT_DIFFERS = "VAT_DIFFERS"
        const val ACCOUNT_INACTIVE = "ACCOUNT_INACTIVE"
        const val ACTIVE = "ACTIVE"
    }
}
