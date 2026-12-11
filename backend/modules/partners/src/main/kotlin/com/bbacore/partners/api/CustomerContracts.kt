package com.bbacore.partners.api

import java.time.LocalDate
import java.util.UUID

/**
 * One line of an institutional customer's service contract (BR-BIL-005, slice 20b) as other modules see it: the line with its kind
 * (`PUESTO` or `RENTA`), item and dates, its contract's reference, dates, billing frequency, branch and project, and the customer's
 * code and segment. [inForce] tells whether the line and its contract are in force on a date (null dates open).
 */
data class ContractLineRef(
    val id: UUID,
    val contractId: UUID,
    val customerId: UUID,
    val customerCode: String,
    val customerSegment: String,
    val contractReference: String,
    val number: Int,
    val kind: String,
    val productId: UUID,
    val description: String?,
    val schedule: String?,
    val shiftHours: Long?,
    val monthlyHours: Long?,
    val quantity: Long?,
    val validFrom: LocalDate?,
    val validTo: LocalDate?,
    val contractValidFrom: LocalDate?,
    val contractValidTo: LocalDate?,
    val projectId: UUID?,
    val frequency: String?,
    val branchId: UUID?,
) {
    fun inForce(date: LocalDate): Boolean =
        (validFrom == null || !date.isBefore(validFrom)) &&
            (validTo == null || !date.isAfter(validTo)) &&
            (contractValidFrom == null || !date.isBefore(contractValidFrom)) &&
            (contractValidTo == null || !date.isAfter(contractValidTo))

    companion object {
        const val PUESTO = "PUESTO"
        const val RENTA = "RENTA"
        const val INSTITUCIONAL = "INSTITUCIONAL"
    }
}

/**
 * A service contract (BR-CLI-016, BR-BIL-005) with what batch billing needs of its customer (slice 21a): the customer's code, legal
 * name, NIT, status, segment and IVA exemption (BR-SAL-005, BR-SAL-007), as stored when read.
 */
data class ContractRef(
    val id: UUID,
    val reference: String,
    val unit: String,
    val validFrom: LocalDate?,
    val validTo: LocalDate?,
    val frequency: String?,
    val branchId: UUID?,
    val projectId: UUID?,
    val customerId: UUID,
    val customerCode: String,
    val customerLegalName: String,
    val customerNit: String?,
    val customerStatus: String,
    val customerSegment: String,
    val customerVatExempt: Boolean,
    val customerExemptionValidUntil: LocalDate?,
) {
    /** Whether the contract is in force on some day of [from]..[to] (null dates open). */
    fun inForceOver(
        from: LocalDate,
        to: LocalDate,
    ): Boolean = (validFrom == null || !validFrom.isAfter(to)) && (validTo == null || !validTo.isBefore(from))
}

/** A post named the way payroll's attendance file names it (UC-PRL-011): the customer's code, the contract's reference, the number. */
data class ContractLineKey(
    val customerCode: String,
    val contractReference: String,
    val number: Int,
)

/**
 * The contracts' lines for the modules above (slice 20b; readers `payroll`, a guard's post and the attendance, and `sales`, billing):
 * declared and implemented by `partners`. Every read is in the caller's transaction and scoped to the company.
 */
interface CustomerContracts {
    /** The line, or null when it is not a line of the company. */
    fun line(id: UUID): ContractLineRef?

    /** The same, its customer held `FOR SHARE` (a contract is written under the customer's lock), for a write that names the line. */
    fun shareLine(id: UUID): ContractLineRef?

    /** The lines of the company among [ids], by id, in one statement (the attendance's page, slice 20c); an unknown id is absent. */
    fun lines(ids: Collection<UUID>): Map<UUID, ContractLineRef>

    /**
     * The lines named by the attendance file's keys, set-based (one statement): the customer's code and the contract's reference
     * compared as stored (the reference ignoring case, BR-CLI-016). A key with no line is absent from the answer. The lines'
     * customers are held `FOR SHARE` (a contract and its lines are written under the customer's lock), so a line's dates, kind
     * and segment stay as read until the import commits.
     */
    fun linesByRef(keys: Collection<ContractLineKey>): Map<ContractLineKey, ContractLineRef>

    /**
     * Whether a contract line of the company, of any contract and dates, names the item [productId] (backlog B-008, BR-BIL-005): a
     * line's item stays a `SERVICIO`, so `inventory` refuses its kind change (UC-INV-005 E7, `ProductHistorySource.CONTRACT_LINE`).
     * One probe of `customer_contract_line_product_idx`; no lock (the caller holds the product `FOR UPDATE`, which a line's insert
     * waits for through `ContractServices.share` and its foreign key).
     */
    fun namesProduct(productId: UUID): Boolean

    /** The contracts of the company among [ids] with their customers, read without a lock (slice 21a); an unknown id is absent. */
    fun contracts(ids: Collection<UUID>): Map<UUID, ContractRef>

    /**
     * The same, their customers held `FOR SHARE` in customer id order (every contract writer locks the customer `FOR UPDATE` first),
     * so the contracts, their lines, their rates and the customers' status and segment stay as read until the caller commits. Batch
     * billing takes it after `payroll.api.VerifiedHours`, never before (UC-BIL-004, UC-BIL-008).
     */
    fun shareContracts(ids: Collection<UUID>): Map<UUID, ContractRef>

    /** The contracts of the company billed by [frequency] (`QUINCENAL` or `MENSUAL`), by reference then id, read without a lock. */
    fun contractsOfFrequency(frequency: String): List<ContractRef>

    /** The contracts of [customerId], by reference then id, read without a lock (UC-BIL-002's and UC-BIL-013's filter). */
    fun contractsOf(customerId: UUID): List<ContractRef>

    /** Every line of the contracts [contractIds], whatever its dates, by contract id then number; read without a lock. */
    fun contractLines(contractIds: Collection<UUID>): List<ContractLineRef>

    /**
     * The `PUESTO` lines in force (the line and its contract) on some day of [from]..[to], of every contract whatever its frequency,
     * of [customerId] alone when given; by contract id then number, read without a lock (UC-BIL-012).
     */
    fun postsInForce(
        from: LocalDate,
        to: LocalDate,
        customerId: UUID?,
    ): List<ContractLineRef>

    /**
     * The rate (cents, IVA included) in force on [date] of each line among [lineIds] (BR-BIL-006: the latest one starting on or
     * before it); a line with none is absent. One statement through `customer_contract_rate_line_from_uq`.
     */
    fun ratesOn(
        lineIds: Collection<UUID>,
        date: LocalDate,
    ): Map<UUID, Long>
}

/**
 * Whether something names a contract or a line (BR-CLI-016 as revised, BR-BIL-005), asked by UC-CLI-015 and UC-CLI-023 under the
 * customer's lock before a contract or line left out of the set is deleted (named: ended instead), and the end of a line's last
 * billed period, asked by UC-CLI-024 (BR-BIL-006). Declared in `partners`, implemented by the modules that name them: `payroll`
 * (post assignments and, from 20c, attendance rows) and `sales` (pre-invoices and sales, from slice 21). Every implementation is
 * asked; with none, nothing is named.
 */
interface ContractReferences {
    /** The lines among [lineIds] this module names. */
    fun namedLines(lineIds: Collection<UUID>): Set<UUID>

    /** The contracts among [contractIds] this module names itself, beyond their lines (from slice 21, a sale naming a contract). */
    fun namedContracts(contractIds: Collection<UUID>): Set<UUID> = emptySet()

    /** The end of the line's last billed period as this module knows it, or null. */
    fun billedThrough(lineId: UUID): LocalDate? = null
}

/** An item a contract line may name: its code, name, kind and active flag (inventory's). */
data class ContractService(
    val id: UUID,
    val code: String,
    val name: String,
    val kind: String,
    val active: Boolean,
) {
    val sellableService: Boolean get() = active && kind == SERVICIO

    companion object {
        const val SERVICIO = "SERVICIO"
    }
}

/**
 * The items of contract lines (BR-BIL-005): declared here and implemented by `inventory`, which `partners` may not depend on.
 * [share] reads them `FOR SHARE` (a new line's item, checked an active `SERVICIO` under the lock); [find] without a lock, for names.
 * With none wired (`partners`' own tests wire a stub), a new line is refused `NOT_SERVICE`.
 */
interface ContractServices {
    fun share(ids: Collection<UUID>): Map<UUID, ContractService>

    fun find(ids: Collection<UUID>): Map<UUID, ContractService>
}
