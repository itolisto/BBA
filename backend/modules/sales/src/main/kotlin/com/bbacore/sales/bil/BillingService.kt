package com.bbacore.sales.bil

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.partners.api.ContractLineRef
import com.bbacore.partners.api.ContractRef
import com.bbacore.partners.api.CustomerContracts
import com.bbacore.payroll.api.AttendanceKind
import com.bbacore.payroll.api.VerifiedHours
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.sal.SalPermissions
import com.bbacore.tax.api.TaxRates
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.util.UUID

internal data class GenerateCommand(
    val period: BillingPeriod,
    val contractIds: List<UUID>?,
)

/** UC-BIL-004's answer and its status: 201 with a batch, 200 when nothing was billed (A3). */
internal class Generated(
    val created: Boolean,
    val body: GenerateResponse,
)

internal data class BillFilter(
    val batchId: UUID?,
    val statuses: List<BillStatus>,
    val customerId: UUID?,
    val contractId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
)

internal data class BillPatch(
    val invoiceDate: LocalDate?,
    val description: String?,
    val lines: List<BillLinePatch>?,
)

/**
 * UC-BIL-004..009, UC-BIL-011..013: the batches and their pre-invoices (BR-BIL-001, BR-BIL-003, BR-BIL-004, BR-BIL-007..009,
 * BR-BIL-013). Plain SQL; the database keeps the same rules (migration `bil_billing`).
 *
 * Lock order (UseCase-BIL.md, UC-BIL-004 and UC-BIL-008):
 * - a generation takes the company's billing lock (a transaction-level advisory lock), reads the candidates unlocked, reads
 *   payroll's verified hours (`VerifiedHours`, which holds payroll's periods `FOR SHARE`), then shares the customers in id order
 *   (`CustomerContracts.shareContracts`) and reads their contracts, lines and rates again as the authoritative ones, then locks the
 *   period's pending extras `FOR UPDATE` in id order, then takes the `FM` number, then writes;
 * - a rebuild locks the pre-invoice, reads the hours, shares the customer, then locks the extras in id order;
 * - a correction, a review and a discard lock the pre-invoices `FOR UPDATE` (a review in id order), a discard then its extras;
 * - every write of a pre-invoice's lines comes after the pre-invoice's own update in the same transaction (one update per request).
 */
@Service
internal class BillingService(
    private val jdbc: JdbcClient,
    private val store: BillingStore,
    private val contracts: CustomerContracts,
    private val verified: VerifiedHours,
    private val taxRates: TaxRates,
    private val numbers: NumberSequences,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    // ---- UC-BIL-004 -----------------------------------------------------------------------------------------------------------------

    @Transactional
    fun generate(
        command: GenerateCommand,
        session: CurrentSession,
    ): Generated {
        val period = command.period
        val tenant = TenantContext.require()
        jdbc
            .sql("SELECT pg_advisory_xact_lock(hashtextextended('sales.billing-generation:' || CAST(:tenant AS text), 0))")
            .param("tenant", tenant)
            .query { _, _ -> 1 }
            .single()
        val named = command.contractIds
        val candidates =
            if (named == null) {
                contracts.contractsOfFrequency(period.frequency)
            } else {
                val found = contracts.contracts(named)
                val missing =
                    named.withIndex().filter { it.value !in found }.map {
                        FieldError("$CONTRACT_IDS[${it.index}]", FieldErrorCode.REFERENCE_NOT_FOUND)
                    }
                if (missing.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = missing)
                named.map { found.getValue(it) }
            }
        // Under the billing lock no other generation writes a pre-invoice, so the live ones read here stay as read.
        val live = liveBills(candidates.map { it.id }, period.start, period.end)
        val first = Snapshot(period, contracts.contractLines(candidates.map { it.id }))
        val firstReasons = candidates.associate { it.id to reason(it, first, live, named != null) }
        if (named != null) refuseNamed(candidates, firstReasons, live)
        val due = candidates.filter { firstReasons[it.id] == null }
        val posts = due.flatMap { first.posts(it.id) }.map { it.id }.toSet()
        val hours = readHours(posts, period)
        // Now the customers, in id order; their contracts, lines and rates read again are the ones billed.
        val locked = contracts.shareContracts(due.map { it.id })
        val second = Snapshot(period, contracts.contractLines(due.map { it.id }))
        val secondReasons = due.associate { it.id to reason(locked.getValue(it.id), second, live, named != null) }
        if (named != null) refuseNamed(due.map { locked.getValue(it.id) }, secondReasons, live)
        val billed = due.filter { secondReasons[it.id] == null }.map { locked.getValue(it.id) }
        val billedPosts = billed.flatMap { second.posts(it.id) }.map { it.id }.toSet()
        // A post the hours were not read for (a line added or brought into force meanwhile): try again.
        if (!posts.containsAll(billedPosts)) throw ApiException(GenericErrorCode.SERVICE_UNAVAILABLE)
        val skipped =
            candidates.mapNotNull { c ->
                (firstReasons[c.id] ?: secondReasons[c.id])?.let { SkippedContract(BillContractRef(c.id, c.reference, c.unit), it) }
            }
        if (billed.isEmpty()) {
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(session.userId),
                    action = "billing_batch.generate",
                    entityType = BATCH,
                    entityId = null,
                    after = generationSummary(period, null, 0, 0, skipped),
                ),
            )
            return Generated(false, GenerateResponse(null, emptyList(), skipped))
        }
        val extras = lockPendingExtras(billedPosts, period)
        val now = clock.instant()
        val today = BusinessDate.today(clock)
        // BR-NUM-002: the year of the generation's own business date.
        val number = numbers.next(SERIES, today.year)
        val batchId = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO billing_batch (id, tenant_id, number, frequency, period_start, period_end, created_by) " +
                    "VALUES (:id, :tenant, :number, :frequency, :start, :end, :user)",
            ).param("id", batchId)
            .param("tenant", tenant)
            .param("number", number)
            .param("frequency", period.frequency)
            .param("start", period.start)
            .param("end", period.end)
            .param("user", session.userId)
            .update()
        val vatRate = vatRate(period.end)
        val bills =
            billed.map { contract ->
                val lines = second.inForce(contract.id)
                val mine = extras.filter { e -> lines.any { it.id == e.contractLineId } }
                val computed =
                    BillingMath.lines(
                        period,
                        lines,
                        second.rates,
                        hours,
                        mine.groupBy { it.contractLineId }.mapValues { (_, l) -> l.sumOf { it.hours } },
                        vatRate,
                        exempt(contract, period.end),
                    )
                val billId = UuidV7.generate(now)
                val total = computed.sumOf { it.amount }
                jdbc
                    .sql(
                        "INSERT INTO billing_bill (id, tenant_id, batch_id, contract_id, customer_id, period_start, period_end, " +
                            "invoice_date, description, total, generated_by, created_by, updated_by) VALUES (:id, :tenant, :batch, " +
                            ":contract, :customer, :start, :end, :end, :description, :total, :user, :user, :user)",
                    ).param("id", billId)
                    .param("tenant", tenant)
                    .param("batch", batchId)
                    .param("contract", contract.id)
                    .param("customer", contract.customerId)
                    .param("start", period.start)
                    .param("end", period.end)
                    .param("description", period.description(contract.reference))
                    .param("total", total)
                    .param("user", session.userId)
                    .update()
                insertLines(billId, computed, now)
                markBilled(mine.map { it.id }, billId, session.userId, now)
                GeneratedBill(
                    billId,
                    BillContractRef(contract.id, contract.reference, contract.unit),
                    BillStatus.BORRADOR,
                    period.end,
                    total,
                )
            }
        val total = bills.sumOf { it.total }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "billing_batch.generate",
                entityType = BATCH,
                entityId = batchId,
                after = generationSummary(period, number, bills.size, total, skipped),
            ),
        )
        return Generated(
            true,
            GenerateResponse(
                GeneratedBatch(batchId, number, period.frequency, period.start, period.end, bills.size, total),
                bills,
                skipped,
            ),
        )
    }

    /** The contracts and lines of one read: the lines in force over the period, and their rates at its end (BR-BIL-006). */
    private inner class Snapshot(
        val period: BillingPeriod,
        lines: List<ContractLineRef>,
    ) {
        private val inForce: Map<UUID, List<ContractLineRef>> =
            lines.filter { BillingMath.inForceOver(it, period) }.groupBy { it.contractId }
        val rates: Map<UUID, Long> = contracts.ratesOn(inForce.values.flatten().map { it.id }, period.end)

        fun inForce(contractId: UUID): List<ContractLineRef> = inForce[contractId].orEmpty()

        fun posts(contractId: UUID): List<ContractLineRef> = inForce(contractId).filter { it.kind == ContractLineRef.PUESTO }
    }

    /** UC-BIL-004 A1 and E4: why [contract] is not billed for the period, or null when it is due. */
    private fun reason(
        contract: ContractRef,
        snapshot: Snapshot,
        live: Map<UUID, UUID>,
        named: Boolean,
    ): SkipReason? {
        val period = snapshot.period
        return when {
            named && contract.frequency != period.frequency -> SkipReason.NO_FREQUENCY
            contract.id in live -> SkipReason.BILLED
            contract.customerStatus != ACTIVO || contract.customerSegment != ContractLineRef.INSTITUCIONAL ->
                SkipReason.CUSTOMER_NOT_ACTIVE
            !contract.inForceOver(period.start, period.end) -> SkipReason.NOT_IN_FORCE
            snapshot.inForce(contract.id).isEmpty() -> SkipReason.NO_LINES
            snapshot.inForce(contract.id).any { it.id !in snapshot.rates } -> SkipReason.NO_RATE
            else -> null
        }
    }

    /** E4 and E5, the first named contract refused, in the request's order. */
    private fun refuseNamed(
        named: List<ContractRef>,
        reasons: Map<UUID, SkipReason?>,
        live: Map<UUID, UUID>,
    ) {
        named.firstOrNull { reasons[it.id] != null }?.let { contract ->
            val reason = checkNotNull(reasons[contract.id])
            if (reason == SkipReason.BILLED) {
                throw ApiException(BilErrorCode.BIL_BILL_EXISTS, mapOf("bill" to live.getValue(contract.id).toString()))
            }
            throw ApiException(BilErrorCode.BIL_CONTRACT_NOT_BILLABLE, mapOf("reason" to reason.name, "contract" to contract.reference))
        }
    }

    /** The live pre-invoice of each contract whose period overlaps [start]..[end] (a monthly and a fortnightly one never both). */
    private fun liveBills(
        contractIds: Collection<UUID>,
        start: LocalDate,
        end: LocalDate,
    ): Map<UUID, UUID> =
        if (contractIds.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    "SELECT contract_id, id FROM billing_bill WHERE tenant_id = :tenant AND contract_id IN (:contracts) " +
                        "AND period_start <= :end AND period_end >= :start AND status IN ${BillingStore.LIVE} " +
                        "ORDER BY contract_id, period_start DESC, id",
                ).param("tenant", TenantContext.require())
                .param("contracts", contractIds.toSet())
                .param("start", start)
                .param("end", end)
                .query { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getObject(2, UUID::class.java) }
                .list()
                .distinctBy { it.first }
                .toMap()
        }

    /**
     * BR-BIL-008, BR-PRL-023: every day of the period validated, then the verified hours of [posts] by post (BR-BIL-001: `TURNO`
     * and `RELEVO`). A period of rentals alone needs no validated day (the decision of 2026-12-11). Payroll's periods stay held
     * `FOR SHARE` until the caller commits.
     */
    private fun readHours(
        posts: Set<UUID>,
        period: BillingPeriod,
    ): Map<UUID, PostHours> {
        if (posts.isEmpty()) return emptyMap()
        val pending = verified.pendingDays(period.start, period.end)
        if (pending.isNotEmpty()) {
            throw ApiException(
                BilErrorCode.BIL_HOURS_NOT_VALIDATED,
                mapOf("from" to pending.first().toString(), "to" to pending.last().toString()),
            )
        }
        return hoursOf(posts, period.start, period.end)
    }

    private fun hoursOf(
        posts: Set<UUID>,
        from: LocalDate,
        to: LocalDate,
    ): Map<UUID, PostHours> =
        if (posts.isEmpty()) {
            emptyMap()
        } else {
            verified.hours(posts, from, to).groupBy { it.contractLineId }.mapValues { (_, rows) ->
                PostHours(rows.sumOf { it.hours }, rows.filter { it.kind == AttendanceKind.RELEVO }.sumOf { it.hours })
            }
        }

    /** The period's pending extras of [posts] `FOR UPDATE` in id order; a row no longer `PENDIENTE` once locked is left out. */
    private fun lockPendingExtras(
        posts: Set<UUID>,
        period: BillingPeriod,
        billId: UUID? = null,
    ): List<LockedExtra> =
        if (posts.isEmpty() && billId == null) {
            emptyList()
        } else {
            jdbc
                .sql(
                    "SELECT id, contract_line_id, hours, status, bill_id FROM billing_extra_service WHERE tenant_id = :tenant AND (" +
                        "(contract_line_id IN (:posts) AND work_date BETWEEN :start AND :end AND status = 'PENDIENTE')" +
                        (if (billId != null) " OR bill_id = :bill" else "") +
                        ") ORDER BY id FOR UPDATE",
                ).param("tenant", TenantContext.require())
                .param("posts", posts.ifEmpty { setOf(UUID(0, 0)) })
                .param("start", period.start)
                .param("end", period.end)
                .param("bill", billId)
                .query { rs, _ ->
                    LockedExtra(
                        rs.getObject("id", UUID::class.java),
                        rs.getObject("contract_line_id", UUID::class.java),
                        rs.getLong("hours"),
                        ExtraStatus.valueOf(rs.getString("status")),
                        rs.getObject("bill_id", UUID::class.java),
                    )
                }.list()
        }

    private class LockedExtra(
        val id: UUID,
        val contractLineId: UUID,
        val hours: Long,
        val status: ExtraStatus,
        val billId: UUID?,
    )

    private fun insertLines(
        billId: UUID,
        lines: List<ComputedLine>,
        now: Instant,
    ) {
        val tenant = TenantContext.require()
        lines.forEach { line ->
            jdbc
                .sql(
                    "INSERT INTO billing_bill_line (id, tenant_id, bill_id, line_no, contract_line_id, kind, contracted_hours, " +
                        "verified_hours, relief_hours, extra_hours, billable_hours, rate, amount, base, vat) VALUES (:id, " +
                        ":tenant, :bill, " +
                        ":no, :line, :kind, :contracted, :verified, :relief, :extra, :billable, :rate, :amount, :base, :vat)",
                ).param("id", UuidV7.generate(now))
                .param("tenant", tenant)
                .param("bill", billId)
                .param("no", line.lineNo)
                .param("line", line.contractLineId)
                .param("kind", line.kind.name)
                .param("contracted", line.contractedHours)
                .param("verified", line.verifiedHours)
                .param("relief", line.reliefHours)
                .param("extra", line.extraHours)
                .param("billable", line.billableHours)
                .param("rate", line.rate)
                .param("amount", line.amount)
                .param("base", line.base)
                .param("vat", line.vat)
                .update()
        }
    }

    private fun markBilled(
        extraIds: List<UUID>,
        billId: UUID,
        user: UUID,
        now: Instant,
    ) {
        if (extraIds.isEmpty()) return
        jdbc
            .sql(
                "UPDATE billing_extra_service SET status = 'FACTURADO', bill_id = :bill, updated_at = :now, updated_by = :user, " +
                    "version = version + 1 WHERE tenant_id = :tenant AND id IN (:ids) AND status = 'PENDIENTE'",
            ).param("bill", billId)
            .param("now", now.toSqlTimestamp())
            .param("user", user)
            .param("tenant", TenantContext.require())
            .param("ids", extraIds.toSet())
            .update()
            .also { check(it == extraIds.size) { "the extras are locked and pending" } }
    }

    /** Gives a pre-invoice's billed extras back (`PENDIENTE`, no pre-invoice): its discard and its rebuild. Locked by the caller. */
    private fun giveBack(
        extraIds: List<UUID>,
        user: UUID,
        now: Instant,
    ) {
        if (extraIds.isEmpty()) return
        jdbc
            .sql(
                "UPDATE billing_extra_service SET status = 'PENDIENTE', bill_id = NULL, updated_at = :now, updated_by = :user, " +
                    "version = version + 1 WHERE tenant_id = :tenant AND id IN (:ids) AND status = 'FACTURADO'",
            ).param("now", now.toSqlTimestamp())
            .param("user", user)
            .param("tenant", TenantContext.require())
            .param("ids", extraIds.toSet())
            .update()
            .also { check(it == extraIds.size) { "the extras are locked and billed" } }
    }

    private fun generationSummary(
        period: BillingPeriod,
        number: String?,
        bills: Int,
        total: Long,
        skipped: List<SkippedContract>,
    ): Map<String, Any?> =
        mapOf(
            "number" to number,
            "frequency" to period.frequency,
            "periodStart" to period.start.toString(),
            "periodEnd" to period.end.toString(),
            "bills" to bills,
            "total" to total,
            "skippedContracts" to skipped.map { mapOf("contract" to it.contract.reference, "reason" to it.reason.name) },
        )

    // ---- UC-BIL-005 -----------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun batches(
        request: ListRequest,
        from: LocalDate,
        to: LocalDate,
    ): ListResponse<BatchResponse> {
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "periodEnd" -> "bt.period_end$direction, bt.number$direction"
                    "number" -> "bt.number$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", bt.id" + if (request.sort.first().descending) " DESC" else " ASC"
        val tenant = TenantContext.require()
        val rows =
            jdbc
                .sql(
                    "SELECT bt.id, bt.number, bt.frequency, bt.period_start, bt.period_end, bt.created_by, bt.created_at " +
                        "FROM billing_batch bt WHERE bt.tenant_id = :tenant AND bt.period_end BETWEEN :from AND :to " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).param("tenant", tenant)
                .param("from", from)
                .param("to", to)
                .param("limit", request.size + 1)
                .param("offset", request.offset)
                .query { rs, _ ->
                    BatchRow(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        rs.getString("frequency"),
                        rs.getObject("period_start", LocalDate::class.java),
                        rs.getObject("period_end", LocalDate::class.java),
                        rs.getObject("created_by", UUID::class.java),
                        rs.getObject("created_at", OffsetDateTime::class.java).toInstant(),
                    )
                }.list()
        val page = rows.take(request.size)
        val counts =
            if (page.isEmpty()) {
                emptyMap()
            } else {
                jdbc
                    .sql(
                        "SELECT batch_id, status, count(*) AS n, sum(total) AS total FROM billing_bill WHERE tenant_id = :tenant " +
                            "AND batch_id IN (:batches) GROUP BY batch_id, status ORDER BY batch_id, status",
                    ).param("tenant", tenant)
                    .param("batches", page.map { it.id }.toSet())
                    .query { rs, _ ->
                        rs.getObject("batch_id", UUID::class.java) to
                            BatchBillCount(BillStatus.valueOf(rs.getString("status")), rs.getLong("n"), rs.getLong("total"))
                    }.list()
                    .groupBy({ it.first }, { it.second })
            }
        val names = store.Names(emptySet(), page.map { it.createdBy }.toSet())
        return ListResponse(
            page.map {
                BatchResponse(
                    it.id,
                    it.number,
                    it.frequency,
                    it.periodStart,
                    it.periodEnd,
                    names.person(it.createdBy),
                    it.createdAt,
                    counts[it.id].orEmpty().sortedBy { c -> c.status.ordinal },
                )
            },
            PageInfo(request.size, rows.size > request.size),
        )
    }

    private class BatchRow(
        val id: UUID,
        val number: String,
        val frequency: String,
        val periodStart: LocalDate,
        val periodEnd: LocalDate,
        val createdBy: UUID,
        val createdAt: Instant,
    )

    // ---- UC-BIL-013, UC-BIL-006 -----------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun bills(
        request: ListRequest,
        filter: BillFilter,
        session: CurrentSession,
    ): ListResponse<BillResponse> {
        val conditions = mutableListOf("TRUE")
        val params = mutableMapOf<String, Any?>()
        filter.batchId?.let {
            conditions += "b.batch_id = :batch"
            params["batch"] = it
        }
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "b.status IN (:statuses)"
            params["statuses"] = it.map { s -> s.name }
        }
        filter.customerId?.let {
            conditions += "b.customer_id = :customer"
            params["customer"] = it
        }
        filter.contractId?.let {
            conditions += "b.contract_id = :contract"
            params["contract"] = it
        }
        filter.from?.let {
            conditions += "b.period_end >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "b.period_end <= :to"
            params["to"] = it
        }
        // The contract's reference breaks a tie (UC-BIL-013): `partners`' column, read in the ORDER BY alone (as UC-SAL-006 reads the
        // customer's name) so that a page is stable; the names shown come from `partners.api`.
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "periodEnd" -> "b.period_end$direction"
                    "total" -> "b.total$direction"
                    "invoiceDate" -> "b.invoice_date$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", (SELECT c.reference FROM customer_contract c WHERE c.tenant_id = b.tenant_id AND c.id = b.contract_id) ASC, b.id ASC"
        val rows =
            store.bills(
                conditions.joinToString(" AND "),
                params + mapOf("limit" to request.size + 1, "offset" to request.offset),
                "ORDER BY $order LIMIT :limit OFFSET :offset",
            )
        val page = rows.take(request.size)
        val names = store.billNames(page)
        val mayReadSale = SalPermissions.SALE_READ in session.permissions
        return ListResponse(page.map { store.billResponse(it, names, mayReadSale, null) }, PageInfo(request.size, rows.size > request.size))
    }

    /** Read-write: `VerifiedHours` holds payroll's periods `FOR SHARE`, which a read-only transaction refuses. */
    @Transactional
    fun get(
        id: UUID,
        session: CurrentSession,
    ): BillResponse = detail(store.bill(id, lock = false) ?: throw notFound(), session)

    private fun detail(
        row: BillRow,
        session: CurrentSession,
    ): BillResponse {
        val lines = store.lines(row.id)
        val extras = store.extraResponses(store.extras("e.bill_id = :bill", mapOf("bill" to row.id), "ORDER BY e.work_date, e.id"))
        val posts = lines.filter { it.kind != BillLineKind.RENTA }.map { it.contractLineId }.toSet()
        val detail =
            BillDetail(
                lines = lines,
                extras = extras,
                ratesNow = contracts.ratesOn(lines.map { it.contractLineId }.toSet(), row.periodEnd),
                hoursNow = hoursOf(posts, row.periodStart, row.periodEnd),
            )
        return store.billResponse(row, store.billNames(listOf(row)), SalPermissions.SALE_READ in session.permissions, detail)
    }

    // ---- UC-BIL-007 -----------------------------------------------------------------------------------------------------------------

    @Transactional
    fun correct(
        id: UUID,
        expectedVersion: Long,
        patch: BillPatch,
        session: CurrentSession,
    ): BillResponse {
        val row = lockEditable(id, expectedVersion)
        val lines = store.lines(id)
        val byNo = lines.associateBy { it.lineNo }
        val errors = mutableListOf<FieldError>()
        patch.lines?.forEachIndexed { index, p ->
            val line = byNo[p.lineNo]
            when {
                line == null -> errors += FieldError("$LINES[$index].lineNo", FieldErrorCode.REFERENCE_NOT_FOUND)
                line.kind == BillLineKind.RENTA -> errors += FieldError("$LINES[$index].billableHours", FieldErrorCode.NOT_ALLOWED_VALUE)
            }
        }
        val month = YearMonth.from(row.periodEnd)
        patch.invoiceDate?.let {
            if (YearMonth.from(it) != month) {
                errors +=
                    FieldError(
                        INVOICE_DATE,
                        FieldErrorCode.OUT_OF_RANGE,
                        mapOf("min" to month.atDay(1).toString(), "max" to month.atEndOfMonth().toString()),
                    )
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        // E4: BR-BIL-009's bound, a post's lesser of its verified and contracted hours (decided 2026-12-11 under the user's standing
        // decision: above the contract only the extras line bills), an extras line's own bound (BR-BIL-007).
        patch.lines?.forEach { p ->
            val line = byNo.getValue(p.lineNo)
            val max =
                if (line.kind == BillLineKind.ADICIONAL) {
                    BillingMath.extrasBound(
                        checkNotNull(line.extraHours),
                        checkNotNull(line.verifiedHours),
                        checkNotNull(line.contractedHours),
                    )
                } else {
                    minOf(checkNotNull(line.verifiedHours), checkNotNull(line.contractedHours))
                }
            if (p.billableHours > max) throw ApiException(BilErrorCode.BIL_HOURS_ABOVE_VERIFIED, mapOf("line" to p.lineNo, "max" to max))
        }
        val invoiceDate = patch.invoiceDate ?: row.invoiceDate
        val contract = contracts.contracts(listOf(row.contractId)).getValue(row.contractId)
        val vatRate = vatRate(invoiceDate)
        val exempt = exempt(contract, invoiceDate)
        val patched = patch.lines.orEmpty().associateBy { it.lineNo }
        val after =
            lines.map { line ->
                val p = patched[line.lineNo]
                val billable = p?.billableHours ?: line.billableHours
                val amount = BillingMath.amount(billable, line.rate)
                val (base, vat) = BillingMath.split(amount, vatRate, exempt)
                line.copy(
                    billableHours = billable,
                    amount = amount,
                    base = base,
                    vat = vat,
                    correctionReason =
                        p?.reason ?: line.correctionReason,
                )
            }
        val now = clock.instant()
        updateDraft(row, invoiceDate, patch.description ?: row.description, after.sumOf { it.amount }, session.userId, now)
        after.zip(lines).filter { (a, b) -> a != b }.forEach { (line, _) ->
            jdbc
                .sql(
                    "UPDATE billing_bill_line SET billable_hours = :billable, amount = :amount, base = :base, vat = :vat, " +
                        "correction_reason = :reason WHERE tenant_id = :tenant AND id = :id",
                ).param("billable", line.billableHours)
                .param("amount", line.amount)
                .param("base", line.base)
                .param("vat", line.vat)
                .param("reason", line.correctionReason)
                .param("tenant", TenantContext.require())
                .param("id", line.id)
                .update()
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "billing_bill.correct",
                entityType = BILL,
                entityId = id,
                before =
                    mapOf(
                        "status" to row.status.name,
                        "invoiceDate" to row.invoiceDate.toString(),
                        "description" to row.description,
                        "total" to row.total,
                        "lines" to
                            patch.lines.orEmpty().map {
                                mapOf(
                                    "lineNo" to it.lineNo,
                                    "billableHours" to byNo.getValue(it.lineNo).billableHours,
                                )
                            },
                    ),
                after =
                    mapOf(
                        "status" to BillStatus.BORRADOR.name,
                        "invoiceDate" to invoiceDate.toString(),
                        "description" to (patch.description ?: row.description),
                        "total" to after.sumOf { it.amount },
                        "lines" to
                            patch.lines.orEmpty().map {
                                mapOf(
                                    "lineNo" to it.lineNo,
                                    "billableHours" to it.billableHours,
                                    "reason" to it.reason,
                                )
                            },
                    ),
            ),
        )
        return detail(checkNotNull(store.bill(id, lock = false)), session)
    }

    /** The pre-invoice `FOR UPDATE`, at [expectedVersion], `BORRADOR` or `REVISADA` (UC-BIL-007, UC-BIL-008 and UC-BIL-011 E3). */
    private fun lockEditable(
        id: UUID,
        expectedVersion: Long,
    ): BillRow {
        val row = store.bill(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        if (row.status != BillStatus.BORRADOR && row.status != BillStatus.REVISADA) {
            throw ApiException(BilErrorCode.BIL_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        return row
    }

    /**
     * The one update of a correction or a rebuild, before any line or extra is written (the line guard wants the pre-invoice written
     * by the same transaction): back to `BORRADOR` with the review cleared, the person in `changed_by` (BR-BIL-009).
     */
    private fun updateDraft(
        row: BillRow,
        invoiceDate: LocalDate,
        description: String,
        total: Long,
        user: UUID,
        now: Instant,
    ) {
        jdbc
            .sql(
                "UPDATE billing_bill SET invoice_date = :date, description = :description, total = :total, status = 'BORRADOR', " +
                    "reviewed_by = NULL, reviewed_at = NULL, changed_by = CASE WHEN CAST(:user AS uuid) = ANY (changed_by) " +
                    "THEN changed_by ELSE array_append(changed_by, CAST(:user AS uuid)) END, updated_at = :now, updated_by = :user, " +
                    "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
            ).param("date", invoiceDate)
            .param("description", description)
            .param("total", total)
            .param("user", user)
            .param("now", now.toSqlTimestamp())
            .param("tenant", TenantContext.require())
            .param("id", row.id)
            .param("version", row.version)
            .update()
            .also { check(it == 1) { "the pre-invoice is locked" } }
    }

    // ---- UC-BIL-008 -----------------------------------------------------------------------------------------------------------------

    @Transactional
    fun rebuild(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): BillResponse {
        val row = lockEditable(id, expectedVersion)
        val period = row.period
        val first = Snapshot(period, contracts.contractLines(listOf(row.contractId)))
        val posts = first.posts(row.contractId).map { it.id }.toSet()
        val hours = readHours(posts, period)
        val contract = contracts.shareContracts(listOf(row.contractId)).getValue(row.contractId)
        val second = Snapshot(period, contracts.contractLines(listOf(row.contractId)))
        // A contract that can no longer be billed for the period (the decision of 2026-12-11): refused as UC-BIL-004 E4.
        reason(contract, second, emptyMap(), named = false)?.let {
            throw ApiException(BilErrorCode.BIL_CONTRACT_NOT_BILLABLE, mapOf("reason" to it.name, "contract" to contract.reference))
        }
        val billedPosts = second.posts(row.contractId).map { it.id }.toSet()
        if (!posts.containsAll(billedPosts)) throw ApiException(GenericErrorCode.SERVICE_UNAVAILABLE)
        // Its own extras and the period's pending ones, locked in id order (BR-BIL-007).
        val extras = lockPendingExtras(billedPosts, period, billId = id)
        val taken = extras.filter { it.contractLineId in billedPosts }
        val computed =
            BillingMath.lines(
                period,
                second.inForce(row.contractId),
                second.rates,
                hours,
                taken.groupBy { it.contractLineId }.mapValues { (_, l) -> l.sumOf { it.hours } },
                vatRate(row.invoiceDate),
                exempt(contract, row.invoiceDate),
            )
        val now = clock.instant()
        val total = computed.sumOf { it.amount }
        updateDraft(row, row.invoiceDate, row.description, total, session.userId, now)
        jdbc
            .sql("DELETE FROM billing_bill_line WHERE tenant_id = :tenant AND bill_id = :bill")
            .param("tenant", TenantContext.require())
            .param("bill", id)
            .update()
        insertLines(id, computed, now)
        // Its extras given back first, then the ones it bills now marked (the guard's two moves).
        giveBack(extras.filter { it.billId == id }.map { it.id }, session.userId, now)
        markBilled(taken.map { it.id }, id, session.userId, now)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "billing_bill.rebuild",
                entityType = BILL,
                entityId = id,
                before = mapOf("status" to row.status.name, "total" to row.total),
                after = mapOf("status" to BillStatus.BORRADOR.name, "total" to total, "extras" to taken.size),
            ),
        )
        return detail(checkNotNull(store.bill(id, lock = false)), session)
    }

    // ---- UC-BIL-009 -----------------------------------------------------------------------------------------------------------------

    /**
     * Each pre-invoice on its own, in one transaction: its version, status and author are checked here before its update, so a
     * refusal never reaches the database's guard (whose raise would abort every other one).
     */
    @Transactional
    fun review(
        items: List<BillVersionRef>,
        session: CurrentSession,
    ): ReviewResponse {
        val locked = store.lockBills(items.map { it.id })
        val now = clock.instant()
        val results =
            items.map { item ->
                val row = locked[item.id]
                val user = session.userId
                when {
                    row == null -> failed(item.id, GenericErrorCode.RESOURCE_NOT_FOUND.code, emptyMap())
                    row.version != item.version -> failed(item.id, GenericErrorCode.VERSION_CONFLICT.code, mapOf("current" to row.version))
                    row.status != BillStatus.BORRADOR ->
                        failed(
                            item.id,
                            BilErrorCode.BIL_STATUS_INVALID.code,
                            mapOf(
                                "status" to row.status.name,
                            ),
                        )
                    row.generatedBy == user || user in row.changedBy ->
                        failed(
                            item.id,
                            BilErrorCode.BIL_REVIEWER_IS_AUTHOR.code,
                            emptyMap(),
                        )
                    else -> {
                        jdbc
                            .sql(
                                "UPDATE billing_bill SET status = 'REVISADA', reviewed_by = :user, reviewed_at = :now, updated_at = " +
                                    ":now, " +
                                    "updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                            ).param("user", user)
                            .param("now", now.toSqlTimestamp())
                            .param("tenant", TenantContext.require())
                            .param("id", row.id)
                            .param("version", row.version)
                            .update()
                            .also { check(it == 1) { "the pre-invoice is locked" } }
                        audit.write(
                            AuditEvent(
                                actor = AuditActor.User(user),
                                action = "billing_bill.review",
                                entityType = BILL,
                                entityId = row.id,
                                before = mapOf("status" to row.status.name),
                                after = mapOf("status" to BillStatus.REVISADA.name, "total" to row.total),
                            ),
                        )
                        BillResult(row.id, BillStatus.REVISADA, row.version + 1, null)
                    }
                }
            }
        return ReviewResponse(results)
    }

    private fun failed(
        id: UUID,
        code: String,
        params: Map<String, Any?>,
    ) = BillResult(id, null, null, BillResultError(code, params))

    // ---- UC-BIL-011 -----------------------------------------------------------------------------------------------------------------

    @Transactional
    fun discard(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): BillResponse {
        val row = lockEditable(id, expectedVersion)
        val now = clock.instant()
        jdbc
            .sql(
                "UPDATE billing_bill SET status = 'DESCARTADA', discard_reason = :reason, updated_at = :now, updated_by = :user, " +
                    "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
            ).param("reason", reason)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .param("tenant", TenantContext.require())
            .param("id", id)
            .param("version", row.version)
            .update()
            .also { check(it == 1) { "the pre-invoice is locked" } }
        val extras =
            jdbc
                .sql("SELECT id FROM billing_extra_service WHERE tenant_id = :tenant AND bill_id = :bill ORDER BY id FOR UPDATE")
                .param("tenant", TenantContext.require())
                .param("bill", id)
                .query(UUID::class.java)
                .list()
                .filterNotNull()
        giveBack(extras, session.userId, now)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "billing_bill.discard",
                entityType = BILL,
                entityId = id,
                before = mapOf("status" to row.status.name, "total" to row.total),
                after = mapOf("status" to BillStatus.DESCARTADA.name, "reason" to reason, "extras" to extras.size),
                severity = AuditSeverity.WARNING,
            ),
        )
        return detail(checkNotNull(store.bill(id, lock = false)), session)
    }

    // ---- UC-BIL-012 -----------------------------------------------------------------------------------------------------------------

    /** Read-write: `VerifiedHours` holds payroll's periods `FOR SHARE`. */
    @Transactional
    fun coverage(
        from: LocalDate,
        to: LocalDate,
        customerId: UUID?,
    ): CoverageResponse {
        val posts = contracts.postsInForce(from, to, customerId)
        val pendingDays = verified.pendingDays(from, to).size
        val hours = hoursOf(posts.map { it.id }.toSet(), from, to)
        val refs = contracts.contracts(posts.map { it.contractId }.toSet())
        val days = (to.toEpochDay() - from.toEpochDay() + 1).toInt()
        val daysInMonth = YearMonth.from(from).lengthOfMonth()
        val byContract =
            posts.groupBy { it.contractId }.map { (contractId, lines) ->
                val contract = refs.getValue(contractId)
                val rows =
                    lines.sortedBy { it.number }.map { line ->
                        val contracted = BillingMath.prorated(checkNotNull(line.monthlyHours), days, daysInMonth)
                        val h = hours[line.id] ?: PostHours(0, 0)
                        CoveragePost(
                            BillContractLineRef(line.id, line.number, line.description, line.schedule),
                            contracted,
                            h.verified,
                            h.relief,
                            BillingMath.coverageBp(h.verified, contracted),
                        )
                    }
                val contracted = rows.sumOf { it.contractedHours }
                val verifiedSum = rows.sumOf { it.verifiedHours }
                CoverageContract(
                    BillContractRef(contract.id, contract.reference, contract.unit),
                    BillCustomerRef(contract.customerId, contract.customerCode, contract.customerLegalName, contract.customerNit),
                    rows,
                    CoverageTotals(contracted, verifiedSum, rows.sumOf { it.reliefHours }, BillingMath.coverageBp(verifiedSum, contracted)),
                )
            }
        val sorted =
            byContract.sortedWith(
                compareBy<CoverageContract> { it.customer.legalName }.thenBy { it.contract.reference }.thenBy { it.contract.id },
            )
        return CoverageResponse(from, to, pendingDays, sorted)
    }

    // ---- shared ---------------------------------------------------------------------------------------------------------------------

    private fun vatRate(date: LocalDate): Int =
        checkNotNull(taxRates.vatRateBp(date)) { "a billing period starts on or after the first rate" }

    /** BR-SAL-007: the customer's exemption valid on the invoice date; an ended one is taxed (the emission refuses it, 21b). */
    private fun exempt(
        contract: ContractRef,
        date: LocalDate,
    ): Boolean {
        val until = contract.customerExemptionValidUntil
        return contract.customerVatExempt && (until == null || !until.isBefore(date))
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val SERIES = "FM"
        const val BATCH = "billing_batch"
        const val BILL = "billing_bill"
        const val ACTIVO = "ACTIVO"
        const val CONTRACT_IDS = "contractIds"
        const val LINES = "lines"
        const val INVOICE_DATE = "invoiceDate"
    }
}
