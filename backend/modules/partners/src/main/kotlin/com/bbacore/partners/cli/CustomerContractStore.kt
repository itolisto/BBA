package com.bbacore.partners.cli

import com.bbacore.kernel.UuidV7
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.ContractReferences
import com.bbacore.partners.api.ContractService
import com.bbacore.partners.api.ContractServices
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import org.springframework.beans.factory.ObjectProvider
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

/**
 * BR-CLI-016, BR-BIL-005, BR-BIL-006: an institutional customer's contracts (`customer_contract`), their lines
 * (`customer_contract_line`) and the lines' dated rates (`customer_contract_rate`), read for UC-CLI-002 and UC-CLI-025 and written
 * by UC-CLI-015, UC-CLI-023 and UC-CLI-024 in the caller's transaction, with the customer already locked `FOR UPDATE` (so a set is
 * never replaced twice at once and the segment the database's guards read cannot change under it). A contract is matched by its
 * reference ignoring case, a line by its id. Left out of a set, a contract or line something names (`ContractReferences`: payroll's
 * post assignments and, from slice 21, sales' documents) is ended (its `valid_to` today, or its own earlier end); one named by
 * nothing is deleted with its lines and rates.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class CustomerContractStore(
    private val jdbc: JdbcClient,
    private val dimensions: Dimensions,
    private val clock: Clock,
    private val services: ObjectProvider<ContractServices>,
    private val references: ObjectProvider<ContractReferences>,
) {
    internal class Stored(
        val id: UUID,
        val customerId: UUID,
        val reference: String,
        val businessLineId: UUID?,
        val unit: String,
        val validFrom: LocalDate?,
        val validTo: LocalDate?,
        val frequency: String?,
        val branchId: UUID?,
        val projectId: UUID?,
        val version: Long,
    )

    internal class StoredLine(
        val id: UUID,
        val contractId: UUID,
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
        val version: Long,
    )

    /** What a replacement changed, for the audit event: the rows before and after, and which were ended and which deleted. */
    data class ContractChange(
        val before: List<Map<String, Any?>>,
        val after: List<Map<String, Any?>>,
        val ended: List<Any>,
        val deleted: List<Any>,
    )

    fun today(): LocalDate = BusinessDate.today(clock)

    /** A customer's contracts by reference (case ignored), then the id, each with its lines and their rates on [date]. */
    fun of(
        customerId: UUID,
        date: LocalDate = today(),
    ): List<CustomerContractView> = views(stored(customerId), date)

    /** The views of [contracts] in their order: three statements for the lines, the rates and the items, and one per kind of dimension. */
    fun views(
        contracts: List<Stored>,
        date: LocalDate,
    ): List<CustomerContractView> {
        if (contracts.isEmpty()) return emptyList()
        val lines = linesOf(contracts.map { it.id })
        val rates = ratesOf(lines.map { it.id })
        val products = products(lines.map { it.productId })
        val businessLines = dimensionRefs(DimensionKind.BUSINESS_LINE, contracts.mapNotNull { it.businessLineId })
        val branches = dimensionRefs(DimensionKind.BRANCH, contracts.mapNotNull { it.branchId })
        val projects = dimensionRefs(DimensionKind.PROJECT, contracts.mapNotNull { it.projectId })
        val today = today()
        val byContract = lines.groupBy { it.contractId }
        return contracts.map { stored ->
            CustomerContractView(
                id = stored.id,
                reference = stored.reference,
                businessLine = stored.businessLineId?.let { businessLines[it] },
                unit = stored.unit,
                validFrom = stored.validFrom,
                validTo = stored.validTo,
                version = stored.version,
                frequency = stored.frequency,
                branch = stored.branchId?.let { branches[it] },
                project = stored.projectId?.let { projects[it] },
                ended = ended(stored.validTo, today),
                lines = byContract[stored.id].orEmpty().map { lineView(it, rates[it.id].orEmpty(), products, date, today) },
            )
        }
    }

    /** The view of one line with all its rates, newest first (UC-CLI-024's answer). */
    fun lineWithRates(lineId: UUID): ContractLineRatesResponse {
        val line = linesWhere("l.id = :id", mapOf("id" to lineId)).single()
        val rates = ratesOf(listOf(line.id))[line.id].orEmpty()
        val today = today()
        return ContractLineRatesResponse(
            line = lineView(line, rates, products(listOf(line.productId)), today, today),
            rates = rates.sortedByDescending { it.validFrom },
        )
    }

    /** The customer's contract [contractId], or null when it is not one of the customer's. */
    fun contract(
        customerId: UUID,
        contractId: UUID,
    ): Stored? = stored(customerId).firstOrNull { it.id == contractId }

    /** The line [lineId] of [contractId], or null. */
    fun line(
        contractId: UUID,
        lineId: UUID,
    ): StoredLine? = linesOf(listOf(contractId)).firstOrNull { it.id == lineId }

    // ---- UC-CLI-015 ------------------------------------------------------------------------------------------------------

    /**
     * UC-CLI-015: the set becomes [items] (references unique, checked by the caller). A business line, branch or project is checked
     * active only on a contract that is new or names another value (E2): a kept contract whose value was deactivated since is not
     * refused. A contract with a `PUESTO` line keeps a project (E6). Left out: ended when named, else deleted (A2). Answers the set
     * before and after, for the audit event.
     */
    fun replace(
        customerId: UUID,
        items: List<ContractInput>,
        session: CurrentSession,
    ): ContractChange {
        val stored = stored(customerId)
        val byKey = stored.associateBy { key(it.reference) }
        val errors =
            checkDimensions(items, byKey, DimensionKind.BUSINESS_LINE, "businessLineId", { it.businessLineId }, { it.businessLineId }) +
                checkDimensions(items, byKey, DimensionKind.BRANCH, "branchId", { it.branchId }, { it.branchId }) +
                checkDimensions(items, byKey, DimensionKind.PROJECT, "projectId", { it.projectId }, { it.projectId })
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)

        // E6: a kept contract with a post keeps a project.
        val withPosts = postContracts(stored.map { it.id })
        items.firstOrNull { item -> item.projectId == null && byKey[key(item.reference)]?.id?.let { it in withPosts } == true }?.let {
            throw ApiException(CliErrorCode.CLI_CONTRACT_PROJECT_REQUIRED, mapOf("contract" to it.reference))
        }

        val tenant = TenantContext.require()
        val instant = clock.instant()
        val now = instant.toSqlTimestamp()
        val today = today()
        val storedLines = linesOf(stored.map { it.id })
        val namedLines = namedLines(storedLines.map { it.id })
        val namedContracts = namedContracts(stored.map { it.id }) + storedLines.filter { it.id in namedLines }.map { it.contractId }
        // A contract ended and named is read only (A2): sent back, it must be as it is; left out, it stays as it is.
        val frozen = stored.filter { it.id in namedContracts && ended(it.validTo, today) }.map { it.id }.toSet()
        val readOnly =
            items.withIndex().mapNotNull { (index, item) ->
                val old = byKey[key(item.reference)]
                FieldError("$CONTRACTS[$index].reference", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("ended" to true))
                    .takeIf { old != null && old.id in frozen && changed(old, item) }
            }
        if (readOnly.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = readOnly)
        val kept = items.map { key(it.reference) }.toSet()
        val leftOut = stored.filter { key(it.reference) !in kept && it.id !in frozen }.sortedBy { it.id }
        val endedRefs = mutableListOf<String>()
        val deletedRefs = mutableListOf<String>()
        // Deletes and ends first, then changes and inserts: a reference kept never collides in the unique index on lower(reference).
        leftOut.forEach { gone ->
            if (gone.id in namedContracts) {
                endContract(gone, today, now, session.userId)
                storedLines.filter { it.contractId == gone.id }.forEach { endLine(it, today, now, session.userId) }
                endedRefs += gone.reference
            } else {
                jdbc
                    .sql("DELETE FROM customer_contract WHERE tenant_id = :tenant AND id = :id")
                    .param("tenant", tenant)
                    .param("id", gone.id)
                    .update()
                deletedRefs += gone.reference
            }
        }
        items.forEachIndexed { index, item ->
            val old = byKey[key(item.reference)]
            val params =
                mapOf(
                    "tenant" to tenant,
                    "reference" to item.reference,
                    "line" to item.businessLineId,
                    "unit" to item.unit,
                    "from" to item.validFrom,
                    "to" to item.validTo,
                    "frequency" to item.frequency,
                    "branch" to item.branchId,
                    "project" to item.projectId,
                    "now" to now,
                    "user" to session.userId,
                )
            try {
                if (old == null) {
                    jdbc
                        .sql(
                            "INSERT INTO customer_contract (id, tenant_id, customer_id, reference, business_line_id, unit, valid_from, " +
                                "valid_to, frequency, branch_id, project_id, created_at, created_by, updated_at, updated_by) " +
                                "VALUES (:id, :tenant, :customer, :reference, :line, :unit, :from, :to, :frequency, :branch, :project, " +
                                ":now, :user, :now, :user)",
                        ).params(params + mapOf("id" to UuidV7.generate(instant), "customer" to customerId))
                        .update()
                } else if (changed(old, item)) {
                    val updated =
                        jdbc
                            .sql(
                                "UPDATE customer_contract SET reference = :reference, business_line_id = :line, unit = :unit, " +
                                    "valid_from = :from, valid_to = :to, frequency = :frequency, branch_id = :branch, " +
                                    "project_id = :project, updated_at = :now, updated_by = :user, version = version + 1 " +
                                    "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                            ).params(params + mapOf("id" to old.id, "version" to old.version))
                            .update()
                    check(updated == 1) { "the customer is locked, so its contract cannot have changed" }
                }
            } catch (refused: DuplicateKeyException) {
                // The controller compares references in Kotlin's lower case; the index in PostgreSQL's, which differs on a few
                // letters (db-reviewer 2026-12-08). The index decides, answered as the controller's own refusal (E2).
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError("$CONTRACTS[$index].reference", FieldErrorCode.NOT_UNIQUE)),
                )
            }
        }
        val codes =
            dimensionCodes(
                stored.flatMap { listOfNotNull(it.businessLineId, it.branchId, it.projectId) } +
                    items.flatMap { listOfNotNull(it.businessLineId, it.branchId, it.projectId) },
            )
        val before =
            stored.filter { it.id !in frozen }.map {
                audited(it.reference, it.businessLineId, it.unit, it.validFrom, it.validTo, it.frequency, it.branchId, it.projectId, codes)
            }
        val after =
            items
                .filter { item -> byKey[key(item.reference)]?.id !in frozen }
                .sortedWith(compareBy({ key(it.reference) }, { it.reference }))
                .map {
                    audited(
                        it.reference,
                        it.businessLineId,
                        it.unit,
                        it.validFrom,
                        it.validTo,
                        it.frequency,
                        it.branchId,
                        it.projectId,
                        codes,
                    )
                } +
                endedRefs.map { ref ->
                    val gone = stored.first { it.reference == ref }
                    audited(
                        gone.reference,
                        gone.businessLineId,
                        gone.unit,
                        gone.validFrom,
                        endDate(gone.validFrom, gone.validTo, today),
                        gone.frequency,
                        gone.branchId,
                        gone.projectId,
                        codes,
                    )
                }
        return ContractChange(before, after, endedRefs, deletedRefs)
    }

    private fun checkDimensions(
        items: List<ContractInput>,
        byKey: Map<String, Stored>,
        kind: DimensionKind,
        field: String,
        value: (ContractInput) -> UUID?,
        storedValue: (Stored) -> UUID?,
    ): List<FieldError> {
        val named =
            items.withIndex().filter { (_, item) ->
                val id = value(item)
                id != null && byKey[key(item.reference)]?.let(storedValue) != id
            }
        if (named.isEmpty()) return emptyList()
        val found = dimensions.find(kind, named.map { checkNotNull(value(it.value)) }.toSet(), forShare = true)
        return named.mapNotNull { (index, item) ->
            val ref = found[value(item)]
            val name = "$CONTRACTS[$index].$field"
            when {
                ref == null -> FieldError(name, FieldErrorCode.REFERENCE_NOT_FOUND)
                !ref.active -> FieldError(name, FieldErrorCode.REFERENCE_INACTIVE)
                else -> null
            }
        }
    }

    private fun changed(
        old: Stored,
        item: ContractInput,
    ): Boolean =
        old.reference != item.reference ||
            old.businessLineId != item.businessLineId ||
            old.unit != item.unit ||
            old.validFrom != item.validFrom ||
            old.validTo != item.validTo ||
            old.frequency != item.frequency ||
            old.branchId != item.branchId ||
            old.projectId != item.projectId

    // ---- UC-CLI-023 ------------------------------------------------------------------------------------------------------

    /**
     * UC-CLI-023: the contract's lines become [items] (ids unique and the fields' shapes checked by the caller). A kept line keeps
     * its number, kind and item (E2); a new line takes the contract's next number, and its item is read `FOR SHARE` through
     * `ContractServices` (E4 `NOT_SERVICE`); a line left out is ended when something names it, else deleted (A1). Answers the lines
     * before and after, for the audit event.
     */
    fun replaceLines(
        contract: Stored,
        items: List<ContractLineInput>,
        session: CurrentSession,
    ): ContractChange {
        val stored = linesOf(listOf(contract.id))
        val byId = stored.associateBy { it.id }
        val today = today()
        val named = namedLines(stored.map { it.id })
        // A line ended and named is read only (A1): sent back, it must be as it is; left out, it stays as it is.
        val frozen = stored.filter { it.id in named && ended(it.validTo, today) }.map { it.id }.toSet()
        val errors = mutableListOf<FieldError>()
        items.forEachIndexed { index, item ->
            val prefix = "$LINES[$index]."
            val old = item.id?.let { byId[it] }
            if (item.id != null && old == null) errors += FieldError(prefix + "id", FieldErrorCode.REFERENCE_NOT_FOUND)
            if (old != null && old.id in frozen && lineChanged(old, item)) {
                errors += FieldError(prefix + "id", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("ended" to true))
            }
            if (old != null && old.kind != item.kind) errors += FieldError(prefix + "kind", FieldErrorCode.NOT_ALLOWED_VALUE)
            if (old != null && old.productId != item.productId) errors += FieldError(prefix + "productId", FieldErrorCode.NOT_ALLOWED_VALUE)
            if (contract.validFrom != null && item.validFrom != null && item.validFrom.isBefore(contract.validFrom)) {
                errors += FieldError(prefix + "validFrom", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to contract.validFrom.toString()))
            }
            if (contract.validTo != null && item.validTo != null && item.validTo.isAfter(contract.validTo)) {
                errors += FieldError(prefix + "validTo", FieldErrorCode.OUT_OF_RANGE, mapOf("max" to contract.validTo.toString()))
            }
        }
        val newItems = items.withIndex().filter { it.value.id == null }
        val wanted = newItems.map { it.value.productId }.toSet()
        val found: Map<UUID, ContractService> = if (wanted.isEmpty()) emptyMap() else services.ifAvailable?.share(wanted).orEmpty()
        if (services.ifAvailable != null) {
            newItems.filter { found[it.value.productId] == null }.forEach { (index, _) ->
                errors += FieldError("$LINES[$index].productId", FieldErrorCode.REFERENCE_NOT_FOUND)
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)

        // E4: each line's fields fit its kind, and a new line's item is an active service (with no implementation wired: refused).
        items.forEachIndexed { index, item ->
            if (!fitsKind(item)) throw lineKindInvalid(index, FIELDS)
            if (item.id == null && found[item.productId]?.sellableService != true) throw lineKindInvalid(index, NOT_SERVICE)
        }
        // E5: a post needs the contract's project.
        if (contract.projectId == null && items.any { it.kind == PUESTO }) {
            throw ApiException(CliErrorCode.CLI_CONTRACT_PROJECT_REQUIRED, mapOf("contract" to contract.reference))
        }

        val tenant = TenantContext.require()
        val instant = clock.instant()
        val now = instant.toSqlTimestamp()
        val keptIds = items.mapNotNull { it.id }.toSet()
        val leftOut = stored.filter { it.id !in keptIds && it.id !in frozen }.sortedBy { it.id }
        val ended = mutableListOf<Int>()
        val deleted = mutableListOf<Int>()
        leftOut.forEach { gone ->
            if (gone.id in named) {
                endLine(gone, today, now, session.userId)
                ended += gone.number
            } else {
                jdbc
                    .sql("DELETE FROM customer_contract_line WHERE tenant_id = :tenant AND id = :id")
                    .param("tenant", tenant)
                    .param("id", gone.id)
                    .update()
                deleted += gone.number
            }
        }
        var next = lastLineNumber(contract.id)
        val numbers = mutableMapOf<Int, Int>()
        items.forEachIndexed { index, item ->
            val params =
                mapOf(
                    "tenant" to tenant,
                    "description" to item.description,
                    "schedule" to item.schedule,
                    "shift" to item.shiftHours,
                    "monthly" to item.monthlyHours,
                    "quantity" to item.quantity,
                    "from" to item.validFrom,
                    "to" to item.validTo,
                    "now" to now,
                    "user" to session.userId,
                )
            val old = item.id?.let { byId[it] }
            if (old == null) {
                next += 1
                numbers[index] = next
                jdbc
                    .sql(
                        "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, description, " +
                            "schedule, shift_hours, monthly_hours, quantity, valid_from, valid_to, created_at, created_by, updated_at, " +
                            "updated_by) VALUES (:id, :tenant, :contract, :number, :kind, :product, :description, :schedule, :shift, " +
                            ":monthly, :quantity, :from, :to, :now, :user, :now, :user)",
                    ).params(
                        params +
                            mapOf(
                                "id" to UuidV7.generate(instant),
                                "contract" to contract.id,
                                "number" to next,
                                "kind" to item.kind,
                                "product" to item.productId,
                            ),
                    ).update()
            } else {
                numbers[index] = old.number
                if (lineChanged(old, item)) {
                    val updated =
                        jdbc
                            .sql(
                                "UPDATE customer_contract_line SET description = :description, schedule = :schedule, " +
                                    "shift_hours = :shift, monthly_hours = :monthly, quantity = :quantity, valid_from = :from, " +
                                    "valid_to = :to, updated_at = :now, updated_by = :user, version = version + 1 " +
                                    "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                            ).params(params + mapOf("id" to old.id, "version" to old.version))
                            .update()
                    check(updated == 1) { "the customer is locked, so its contract's line cannot have changed" }
                }
            }
        }
        val codes = products(stored.map { it.productId } + items.map { it.productId })
        val before =
            stored.filter { it.id !in frozen }.map {
                auditedLine(
                    it.number,
                    it.kind,
                    it.productId,
                    it.description,
                    it.schedule,
                    it.shiftHours,
                    it.monthlyHours,
                    it.quantity,
                    it.validFrom,
                    it.validTo,
                    codes,
                )
            }
        val after =
            items
                .mapIndexedNotNull { index, it ->
                    if (it.id in frozen) {
                        null
                    } else {
                        auditedLine(
                            numbers.getValue(index),
                            it.kind,
                            it.productId,
                            it.description,
                            it.schedule,
                            it.shiftHours,
                            it.monthlyHours,
                            it.quantity,
                            it.validFrom,
                            it.validTo,
                            codes,
                        )
                    }
                } +
                stored.filter { it.number in ended }.map {
                    auditedLine(
                        it.number,
                        it.kind,
                        it.productId,
                        it.description,
                        it.schedule,
                        it.shiftHours,
                        it.monthlyHours,
                        it.quantity,
                        it.validFrom,
                        endDate(it.validFrom, it.validTo, today),
                        codes,
                    )
                }
        return ContractChange(before, after.sortedBy { it["number"] as Int }, ended.sorted(), deleted.sorted())
    }

    private fun fitsKind(item: ContractLineInput): Boolean =
        when (item.kind) {
            PUESTO -> item.schedule != null && item.shiftHours != null && item.monthlyHours != null && item.quantity == null
            RENTA -> item.quantity != null && item.schedule == null && item.shiftHours == null && item.monthlyHours == null
            else -> false
        }

    private fun lineKindInvalid(
        index: Int,
        reason: String,
    ) = ApiException(CliErrorCode.CLI_CONTRACT_LINE_KIND_INVALID, mapOf("line" to index + 1, "reason" to reason))

    private fun lineChanged(
        old: StoredLine,
        item: ContractLineInput,
    ): Boolean =
        old.description != item.description ||
            old.schedule != item.schedule ||
            old.shiftHours != item.shiftHours ||
            old.monthlyHours != item.monthlyHours ||
            old.quantity != item.quantity ||
            old.validFrom != item.validFrom ||
            old.validTo != item.validTo

    private fun lastLineNumber(contractId: UUID): Int =
        jdbc
            .sql("SELECT last_line_number FROM customer_contract WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", contractId)
            .query(Int::class.java)
            .single()

    // ---- UC-CLI-024 ------------------------------------------------------------------------------------------------------

    /** UC-CLI-024: the end of the line's last billed period as every module naming it knows it, the latest (E4), or null. */
    fun billedThrough(lineId: UUID): LocalDate? =
        references
            .orderedStream()
            .toList()
            .mapNotNull { it.billedThrough(lineId) }
            .maxOrNull()

    /** UC-CLI-024: whether the line has a rate from [from] already (E2 `NOT_UNIQUE`). */
    fun rateExists(
        lineId: UUID,
        from: LocalDate,
    ): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM customer_contract_rate WHERE tenant_id = :tenant AND contract_line_id = :line " +
                    "AND valid_from = :from)",
            ).param("tenant", TenantContext.require())
            .param("line", lineId)
            .param("from", from)
            .query(Boolean::class.java)
            .single()

    /** UC-CLI-024: the rate inserted (append-only). Answers the rate in force on its date before it, for the audit event. */
    fun addRate(
        lineId: UUID,
        from: LocalDate,
        rate: Long,
        session: CurrentSession,
    ): Long? {
        val before =
            ratesOf(listOf(lineId))[lineId]
                .orEmpty()
                .filter { !it.validFrom.isAfter(from) }
                .maxByOrNull { it.validFrom }
                ?.rate
        val instant = clock.instant()
        try {
            jdbc
                .sql(
                    "INSERT INTO customer_contract_rate (id, tenant_id, contract_line_id, valid_from, rate, created_at, created_by) " +
                        "VALUES (:id, :tenant, :line, :from, :rate, :now, :user)",
                ).param("id", UuidV7.generate(instant))
                .param("tenant", TenantContext.require())
                .param("line", lineId)
                .param("from", from)
                .param("rate", rate)
                .param("now", instant.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        } catch (refused: DuplicateKeyException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError("validFrom", FieldErrorCode.NOT_UNIQUE)))
        }
        return before
    }

    // ---- shared ----------------------------------------------------------------------------------------------------------

    private fun namedLines(ids: Collection<UUID>): Set<UUID> =
        if (ids.isEmpty()) {
            emptySet()
        } else {
            references
                .orderedStream()
                .toList()
                .flatMap { it.namedLines(ids) }
                .toSet()
        }

    private fun namedContracts(ids: Collection<UUID>): Set<UUID> =
        if (ids.isEmpty()) {
            emptySet()
        } else {
            references
                .orderedStream()
                .toList()
                .flatMap { it.namedContracts(ids) }
                .toSet()
        }

    /** The contracts among [ids] with a `PUESTO` line. */
    private fun postContracts(ids: Collection<UUID>): Set<UUID> =
        if (ids.isEmpty()) {
            emptySet()
        } else {
            jdbc
                .sql(
                    "SELECT DISTINCT contract_id FROM customer_contract_line WHERE tenant_id = :tenant AND contract_id IN (:ids) " +
                        "AND kind = 'PUESTO' ORDER BY contract_id",
                ).param("tenant", TenantContext.require())
                .param("ids", ids.toList())
                .query { rs, _ -> rs.getObject(1, UUID::class.java) }
                .list()
                .toSet()
        }

    /** The end a named contract or line takes when left out: today, or its own earlier end, never before its start. */
    private fun endDate(
        from: LocalDate?,
        to: LocalDate?,
        today: LocalDate,
    ): LocalDate {
        val end = if (to != null && !to.isAfter(today)) to else today
        return if (from != null && end.isBefore(from)) from else end
    }

    private fun endContract(
        contract: Stored,
        today: LocalDate,
        now: Any,
        user: UUID,
    ) {
        val end = endDate(contract.validFrom, contract.validTo, today)
        if (end == contract.validTo) return
        jdbc
            .sql(
                "UPDATE customer_contract SET valid_to = :to, updated_at = :now, updated_by = :user, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = :id",
            ).param("tenant", TenantContext.require())
            .param("id", contract.id)
            .param("to", end)
            .param("now", now)
            .param("user", user)
            .update()
    }

    private fun endLine(
        line: StoredLine,
        today: LocalDate,
        now: Any,
        user: UUID,
    ) {
        val end = endDate(line.validFrom, line.validTo, today)
        if (end == line.validTo) return
        jdbc
            .sql(
                "UPDATE customer_contract_line SET valid_to = :to, updated_at = :now, updated_by = :user, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = :id",
            ).param("tenant", TenantContext.require())
            .param("id", line.id)
            .param("to", end)
            .param("now", now)
            .param("user", user)
            .update()
    }

    private fun stored(customerId: UUID): List<Stored> = storedWhere("c.customer_id = :customer", mapOf("customer" to customerId))

    fun storedWhere(
        condition: String,
        params: Map<String, Any?>,
    ): List<Stored> =
        jdbc
            .sql(
                "SELECT c.id, c.customer_id, c.reference, c.business_line_id, c.unit, c.valid_from, c.valid_to, c.frequency, " +
                    "c.branch_id, c.project_id, c.version FROM customer_contract c WHERE c.tenant_id = :tenant AND $condition " +
                    "ORDER BY lower(c.reference), c.id",
            ).param("tenant", TenantContext.require())
            .params(params)
            .query { rs, _ ->
                Stored(
                    id = rs.getObject("id", UUID::class.java),
                    customerId = rs.getObject("customer_id", UUID::class.java),
                    reference = rs.getString("reference"),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    unit = rs.getString("unit"),
                    validFrom = rs.getObject("valid_from", LocalDate::class.java),
                    validTo = rs.getObject("valid_to", LocalDate::class.java),
                    frequency = rs.getString("frequency"),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                    version = rs.getLong("version"),
                )
            }.list()

    private fun linesOf(contractIds: Collection<UUID>): List<StoredLine> =
        if (contractIds.isEmpty()) emptyList() else linesWhere("l.contract_id IN (:contracts)", mapOf("contracts" to contractIds.toList()))

    private fun linesWhere(
        condition: String,
        params: Map<String, Any?>,
    ): List<StoredLine> =
        jdbc
            .sql(
                "SELECT l.id, l.contract_id, l.number, l.kind, l.product_id, l.description, l.schedule, l.shift_hours, l.monthly_hours, " +
                    "l.quantity, l.valid_from, l.valid_to, l.version FROM customer_contract_line l " +
                    "WHERE l.tenant_id = :tenant AND $condition ORDER BY l.contract_id, l.number",
            ).param("tenant", TenantContext.require())
            .params(params)
            .query { rs, _ ->
                StoredLine(
                    id = rs.getObject("id", UUID::class.java),
                    contractId = rs.getObject("contract_id", UUID::class.java),
                    number = rs.getInt("number"),
                    kind = rs.getString("kind"),
                    productId = rs.getObject("product_id", UUID::class.java),
                    description = rs.getString("description"),
                    schedule = rs.getString("schedule"),
                    shiftHours = rs.getObject("shift_hours", java.lang.Long::class.java)?.toLong(),
                    monthlyHours = rs.getObject("monthly_hours", java.lang.Long::class.java)?.toLong(),
                    quantity = rs.getObject("quantity", java.lang.Long::class.java)?.toLong(),
                    validFrom = rs.getObject("valid_from", LocalDate::class.java),
                    validTo = rs.getObject("valid_to", LocalDate::class.java),
                    version = rs.getLong("version"),
                )
            }.list()

    private fun ratesOf(lineIds: Collection<UUID>): Map<UUID, List<ContractRateView>> =
        if (lineIds.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    "SELECT contract_line_id, valid_from, rate FROM customer_contract_rate WHERE tenant_id = :tenant " +
                        "AND contract_line_id IN (:lines) ORDER BY contract_line_id, valid_from",
                ).param("tenant", TenantContext.require())
                .param("lines", lineIds.toList())
                .query { rs, _ ->
                    rs.getObject("contract_line_id", UUID::class.java) to
                        ContractRateView(rs.getObject("valid_from", LocalDate::class.java), rs.getLong("rate"))
                }.list()
                .groupBy({ it.first }, { it.second })
        }

    /** The items' codes and names: through `ContractServices` when wired, else the id alone stands for code and name. */
    private fun products(ids: Collection<UUID>): Map<UUID, ContractProductRef> {
        val wanted = ids.toSet()
        if (wanted.isEmpty()) return emptyMap()
        val found = services.ifAvailable?.find(wanted).orEmpty()
        return wanted.associateWith { id ->
            found[id]?.let { ContractProductRef(it.id, it.code, it.name) }
                ?: ContractProductRef(id, id.toString(), id.toString())
        }
    }

    private fun lineView(
        line: StoredLine,
        rates: List<ContractRateView>,
        products: Map<UUID, ContractProductRef>,
        date: LocalDate,
        today: LocalDate,
    ) = ContractLineView(
        id = line.id,
        number = line.number,
        kind = line.kind,
        product = products.getValue(line.productId),
        description = line.description,
        schedule = line.schedule,
        shiftHours = line.shiftHours,
        monthlyHours = line.monthlyHours,
        quantity = line.quantity,
        validFrom = line.validFrom,
        validTo = line.validTo,
        ended = ended(line.validTo, today),
        rate = rates.filter { !it.validFrom.isAfter(date) }.maxByOrNull { it.validFrom },
        upcoming = rates.filter { it.validFrom.isAfter(date) }.sortedBy { it.validFrom },
        version = line.version,
    )

    private fun dimensionRefs(
        kind: DimensionKind,
        ids: Collection<UUID>,
    ): Map<UUID, CustomerDimensionRef> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            dimensions.find(kind, ids.toSet()).mapValues { (_, it) -> CustomerDimensionRef(it.id, it.code, it.name, it.active) }
        }

    private fun dimensionCodes(ids: Collection<UUID>): Map<UUID, String> {
        if (ids.isEmpty()) return emptyMap()
        val set = ids.toSet()
        return listOf(DimensionKind.BUSINESS_LINE, DimensionKind.BRANCH, DimensionKind.PROJECT)
            .flatMap { kind -> dimensions.find(kind, set).values.map { it.id to it.code } }
            .toMap()
    }

    private fun audited(
        reference: String,
        businessLineId: UUID?,
        unit: String,
        validFrom: LocalDate?,
        validTo: LocalDate?,
        frequency: String?,
        branchId: UUID?,
        projectId: UUID?,
        codes: Map<UUID, String>,
    ): Map<String, Any?> =
        mapOf(
            "reference" to reference,
            "businessLine" to businessLineId?.let { codes[it] ?: it.toString() },
            "unit" to unit,
            "validFrom" to validFrom?.toString(),
            "validTo" to validTo?.toString(),
            "frequency" to frequency,
            "branch" to branchId?.let { codes[it] ?: it.toString() },
            "project" to projectId?.let { codes[it] ?: it.toString() },
        )

    private fun auditedLine(
        number: Int,
        kind: String,
        productId: UUID,
        description: String?,
        schedule: String?,
        shiftHours: Long?,
        monthlyHours: Long?,
        quantity: Long?,
        validFrom: LocalDate?,
        validTo: LocalDate?,
        products: Map<UUID, ContractProductRef>,
    ): Map<String, Any?> =
        mapOf(
            "number" to number,
            "kind" to kind,
            "product" to (products[productId]?.code ?: productId.toString()),
            "description" to description,
            "schedule" to schedule,
            "shiftHours" to shiftHours,
            "monthlyHours" to monthlyHours,
            "quantity" to quantity,
            "validFrom" to validFrom?.toString(),
            "validTo" to validTo?.toString(),
        )

    companion object {
        const val CONTRACTS = "contracts"
        const val MAX_CONTRACTS = 100
        const val LINES = "lines"
        const val MAX_LINES = 100
        const val PUESTO = "PUESTO"
        const val RENTA = "RENTA"
        const val FIELDS = "FIELDS"
        const val NOT_SERVICE = "NOT_SERVICE"
        val KINDS = listOf(PUESTO, RENTA)
        val FREQUENCIES = listOf("QUINCENAL", "MENSUAL")

        /** BR-CLI-016: a reference is the same contract whatever its case (the database's `lower(reference)`). */
        fun key(reference: String): String = reference.lowercase(Locale.ROOT)

        /** Ended once its end is reached: a contract or line whose `validTo` is today or before is read only. */
        fun ended(
            validTo: LocalDate?,
            today: LocalDate,
        ): Boolean = validTo != null && !validTo.isAfter(today)
    }
}
