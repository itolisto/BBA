package com.bbacore.sales.sal

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.OpenRound
import com.bbacore.approval.api.PendingCount
import com.bbacore.approval.api.RoundRole
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.barredFor
import com.bbacore.approval.api.pending
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.kernel.SortKey
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.Postings
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.sales.api.CustomerRefundsToApprove
import com.bbacore.sales.rec.SaleMoneyReceived
import com.bbacore.treasury.api.BankAccounts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.math.max

/** A refund as it is stored. */
internal class RefundRow(
    val id: UUID,
    val number: String,
    val customerId: UUID,
    val saleId: UUID,
    val amount: Long,
    val refundDate: LocalDate,
    val method: CustomerRefundMethod,
    val bankAccountId: UUID,
    val bankLedgerAccountId: UUID,
    val reference: String,
    val payableAccountId: UUID,
    val payeeName: String,
    val chequeConfirmers: Set<UUID>,
    val status: CustomerRefundStatus,
    val roundId: UUID,
    val approvedBy: UUID?,
    val entryId: UUID?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: UUID?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID,
) {
    /**
     * BR-SAL-053 (V344:Q3h): [userId] confirmed a cheque counted in the refund, at its preparation or now ([confirmedNow], its sale's),
     * and so never approves it. The one rule of the approval, the list's `barred` and "Por atender"'s count.
     */
    fun countsChequeConfirmedBy(
        userId: UUID,
        confirmedNow: Set<UUID>,
    ): Boolean = userId in chequeConfirmers || userId in confirmedNow
}

/** What a refund reads of its sale. */
internal class RefundSale(
    val id: UUID,
    val number: String,
    val customerId: UUID,
    val condition: SaleCondition,
    val status: SaleStatus,
    val saleDate: LocalDate,
    val total: Long,
    val entryId: UUID,
    val debitAccountId: UUID,
)

/**
 * BR-SAL-051, BR-SAL-053: what can be refunded on one sale. [available] counts only money that is the company's (no cheque waiting for
 * treasury); [onceConfirmed] what it would be with those cheques confirmed; both less the live refunds.
 */
internal class RefundRoom(
    val owed: Long,
    val pending: Long,
    val available: Long,
    val onceConfirmed: Long,
    val waitingReceipts: List<RefundWaitingReceipt>,
    val latestFundsReleasedOn: LocalDate?,
    val confirmedBy: Set<UUID>,
)

/**
 * The reads of the refunds (UC-SAL-060, UC-SAL-061, UC-SAL-062) and the figures a refund's writes check under the sale's lock
 * (BR-SAL-051). Nothing here is stored: the room is summed from the receipts, abonos, notes and refunds on each read.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class CustomerRefundReads(
    private val jdbc: JdbcClient,
    private val collections: SaleCollections,
    private val money: SaleMoneyReceived,
    private val payables: SaleRefundPayables,
    private val customers: Customers,
    private val accounts: Accounts,
    private val bankAccounts: BankAccounts,
    private val approvals: Approvals,
    private val postings: Postings,
    private val actors: ActorDirectory,
) : CustomerRefundsToApprove {
    override fun toApprove(userId: UUID): PendingCount {
        val pending =
            jdbc
                // A literal status, so that customer_refund_pending_idx (a partial index) is read.
                .sql("SELECT $COLUMNS FROM customer_refund WHERE tenant_id = :tenant AND status = 'PENDIENTE' ORDER BY id")
                .param("tenant", TenantContext.require())
                .query { rs, _ -> row(rs) }
                .list()
        return openRounds(pending, userId).values.toList().pending(SubjectType.CUSTOMER_REFUND, StepKind.APPROVE)
    }

    /**
     * BR-APR-002, BR-SAL-053: the open rounds of the refunds [pending] as [userId] sees them: the engine's bars, then the module's own,
     * whoever confirmed a cheque counted in the refund. Three reads, whatever the number of refunds.
     */
    private fun openRounds(
        pending: List<RefundRow>,
        userId: UUID,
    ): Map<UUID, OpenRound> {
        if (pending.isEmpty()) return emptyMap()
        val confirmers = money.of(pending.map { it.saleId }.distinct()).mapValues { it.value.confirmedBy }
        val open = approvals.openAmong(pending.map { it.roundId }, userId)
        return pending
            .mapNotNull { row ->
                val round = open[row.roundId] ?: return@mapNotNull null
                val confirmed = row.countsChequeConfirmedBy(userId, confirmers[row.saleId].orEmpty())
                row.roundId to round.copy(barredAs = round.barredAs ?: RoundRole.CONFIRMER.takeIf { confirmed })
            }.toMap()
    }

    fun find(
        id: UUID,
        lock: Boolean,
    ): RefundRow? =
        jdbc
            .sql("SELECT $COLUMNS FROM customer_refund WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    /** The sale [id], locked `FOR NO KEY UPDATE` with [lock], which every writer of its money takes first. */
    fun sale(
        id: UUID,
        lock: Boolean,
    ): RefundSale? = sales(listOf(id), lock)[id]

    fun sales(
        ids: Collection<UUID>,
        lock: Boolean = false,
    ): Map<UUID, RefundSale> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, number, customer_id, condition, status, sale_date, total, entry_id, debit_account_id FROM sale " +
                    "WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id" + if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                RefundSale(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    customerId = rs.getObject("customer_id", UUID::class.java),
                    condition = SaleCondition.valueOf(rs.getString("condition")),
                    status = SaleStatus.valueOf(rs.getString("status")),
                    saleDate = rs.getObject("sale_date", LocalDate::class.java),
                    total = rs.getLong("total"),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    debitAccountId = rs.getObject("debit_account_id", UUID::class.java),
                )
            }.list()
            .associateBy { it.id }
    }

    /**
     * BR-SAL-051: the room of each of [sales], not counting the refund [excluding] among the live ones (the one being approved). Under
     * the sale's lock the figures are exact.
     */
    fun rooms(
        sales: Collection<RefundSale>,
        excluding: UUID? = null,
    ): Map<UUID, RefundRoom> {
        if (sales.isEmpty()) return emptyMap()
        val ids = sales.map { it.id }
        val paid = collections.collected(ids)
        val owed = collections.refundFigures(ids)
        val received = money.of(ids)
        val live = live(ids, excluding)
        return sales.associate { sale ->
            val calledFor = (paid[sale.id] ?: 0) - if (sale.status == SaleStatus.ANULADA) 0 else sale.total
            val cheques = received[sale.id]
            val unconfirmed = cheques?.let { it.received - it.confirmed } ?: 0
            val held = live[sale.id]
            val standing = (held?.first ?: 0) + (held?.second ?: 0)
            sale.id to
                RefundRoom(
                    owed = owed[sale.id]?.owed ?: 0,
                    pending = held?.first ?: 0,
                    available = max(max(calledFor - unconfirmed, 0) - standing, 0),
                    onceConfirmed = max(max(calledFor, 0) - standing, 0),
                    waitingReceipts = cheques?.waiting.orEmpty().map { RefundWaitingReceipt(it.id, it.number) },
                    latestFundsReleasedOn = cheques?.latestFundsReleasedOn,
                    confirmedBy = cheques?.confirmedBy.orEmpty(),
                )
        }
    }

    /** The pending and the posted refunds of each sale, cents. */
    private fun live(
        saleIds: Collection<UUID>,
        excluding: UUID?,
    ): Map<UUID, Pair<Long, Long>> =
        jdbc
            .sql(
                "SELECT sale_id, coalesce(sum(amount) FILTER (WHERE status = 'PENDIENTE'), 0) AS pending, " +
                    "coalesce(sum(amount) FILTER (WHERE status = 'CONTABILIZADO'), 0) AS posted FROM customer_refund " +
                    "WHERE tenant_id = :tenant AND sale_id = ANY(:ids) AND status IN ('PENDIENTE', 'CONTABILIZADO') " +
                    "AND id IS DISTINCT FROM :excluding GROUP BY sale_id ORDER BY sale_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *saleIds.distinct().toTypedArray()))
            .param("excluding", excluding, java.sql.Types.OTHER)
            .query { rs, _ -> rs.getObject("sale_id", UUID::class.java) to (rs.getLong("pending") to rs.getLong("posted")) }
            .list()
            .toMap()

    /** The numbers of the credit notes of each sale that wait for the certifier (BR-SAL-051). */
    fun pendingNotes(saleIds: Collection<UUID>): Map<UUID, List<String>> {
        if (saleIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT sale_id, number FROM sale_note WHERE tenant_id = :tenant AND sale_id = ANY(:ids) AND type = 'NCV' " +
                    "AND fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE') ORDER BY sale_id, number, id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *saleIds.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("sale_id", UUID::class.java) to rs.getString("number") }
            .list()
            .groupBy({ it.first }, { it.second })
    }

    // ---- UC-SAL-060, UC-SAL-061 ---------------------------------------------------------------------------------------------------

    fun list(
        request: ListRequest,
        filter: CustomerRefundFilter,
        session: CurrentSession,
    ): ListResponse<CustomerRefundResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        val statuses = filter.statuses.distinct()
        when {
            statuses.isEmpty() -> Unit
            // A literal, so the pending ones read customer_refund_pending_idx (a partial index needs its condition in the text).
            statuses == listOf(CustomerRefundStatus.PENDIENTE) -> conditions += "status = 'PENDIENTE'"
            else -> {
                conditions += "status = ANY(:statuses)"
                params["statuses"] = SqlArrayValue("text", *statuses.map { it.name }.toTypedArray())
            }
        }
        filter.customerId?.let {
            conditions += "customer_id = :customer"
            params["customer"] = it
        }
        filter.saleId?.let {
            conditions += "sale_id = :sale"
            params["sale"] = it
        }
        filter.from?.let {
            conditions += "refund_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "refund_date <= :to"
            params["to"] = it
        }
        filter.q?.let {
            conditions += "(number ILIKE :q ESCAPE '\\' OR reference ILIKE :q ESCAPE '\\')"
            params["q"] = like(it)
        }
        val order =
            order(request.sort) { field, direction ->
                when (field) {
                    "refundDate" -> "refund_date$direction, number$direction"
                    "number" -> "number$direction"
                    "amount" -> "amount$direction"
                    else -> error("not a sortable field: $field")
                }
            }
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM customer_refund WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size), session), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    fun get(
        id: UUID,
        session: CurrentSession,
    ): CustomerRefundResponse {
        val row = find(id, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        return responses(listOf(row), session).single()
    }

    // ---- UC-SAL-062 ---------------------------------------------------------------------------------------------------------------

    fun payables(
        request: ListRequest,
        filter: RefundPayableFilter,
    ): ListResponse<RefundPayableResponse> {
        val conditions = mutableListOf("m.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.customerId?.let {
            conditions += "s.customer_id = :customer"
            params["customer"] = it
        }
        filter.saleId?.let {
            conditions += "s.id = :sale"
            params["sale"] = it
        }
        filter.q?.let {
            conditions += "s.number ILIKE :q ESCAPE '\\'"
            params["q"] = like(it)
        }
        val order =
            order(request.sort, id = "s.id") { field, direction ->
                when (field) {
                    "saleDate" -> "s.sale_date$direction, s.number$direction"
                    "number" -> "s.number$direction"
                    "owed" -> "sum(m.amount)$direction"
                    else -> error("not a sortable field: $field")
                }
            }
        val ids =
            jdbc
                .sql(
                    "SELECT s.id FROM customer_refund_movement m JOIN sale s ON s.tenant_id = m.tenant_id AND s.id = m.sale_id " +
                        "WHERE ${conditions.joinToString(" AND ")} GROUP BY s.id HAVING sum(m.amount) > 0 " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> rs.getObject("id", UUID::class.java) }
                .list()
        val page = ids.take(request.size)
        val sales = sales(page)
        val rooms = rooms(sales.values)
        val pendingNotes = pendingNotes(page)
        val floors =
            payables.heldFrom(
                rooms.filterValues { it.available > 0 }.mapValues { it.value.available },
            )
        val customerIds = sales.values.map { it.customerId }.distinct()
        val customerMap = customers.find(customerIds)
        val balances = balances(customerIds)
        val settled = collections.settled(page)
        return ListResponse(
            page.map { id ->
                val sale = sales.getValue(id)
                val room = rooms.getValue(id)
                val customer = customerMap.getValue(sale.customerId)
                RefundPayableResponse(
                    sale = saleRef(sale, settled[id] ?: 0),
                    customer = RefundCustomerRef(customer.id, customer.code, customer.legalName, customer.nit),
                    owed = room.owed,
                    pending = room.pending,
                    available = room.available,
                    waitingReceipts = room.waitingReceipts,
                    pendingNotes = pendingNotes[id].orEmpty(),
                    earliestRefundDate =
                        floors[id]?.let { held -> listOfNotNull(held.byEvent, held.byEntry, room.latestFundsReleasedOn).max() },
                    customerBalance = balances[sale.customerId] ?: 0,
                )
            },
            PageInfo(size = request.size, hasNext = ids.size > request.size),
        )
    }

    private fun balances(customerIds: Collection<UUID>): Map<UUID, Long> {
        if (customerIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT customer_id, balance FROM customer_balance WHERE tenant_id = :tenant AND customer_id = ANY(:ids) ORDER BY customer_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *customerIds.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("customer_id", UUID::class.java) to rs.getLong("balance") }
            .list()
            .toMap()
    }

    // ---- the answers --------------------------------------------------------------------------------------------------------------

    private fun responses(
        rows: List<RefundRow>,
        session: CurrentSession,
    ): List<CustomerRefundResponse> {
        if (rows.isEmpty()) return emptyList()
        val saleIds = rows.map { it.saleId }.distinct()
        val sales = sales(saleIds)
        val settled = collections.settled(saleIds)
        val customerMap = customers.find(rows.map { it.customerId }.distinct())
        val accountMap = accounts.find(rows.map { it.payableAccountId }.distinct())
        val banks =
            if (SalPermissions.BANK_READ in session.permissions) bankAccounts.find(rows.map { it.bankAccountId }.distinct()) else emptyMap()
        val entries = postings.states(rows.mapNotNull { it.entryId })
        val rounds = approvals.summaries(rows.map { it.roundId })
        // BR-APR-008: a refund waiting for an approval the session may give, from which segregation bars it (`openRounds`).
        val mayApprove = SalPermissions.CUSTOMER_REFUND_APPROVE in session.permissions
        val pending = rows.filter { it.status == CustomerRefundStatus.PENDIENTE }
        val open = if (mayApprove) openRounds(pending, session.userId) else emptyMap()
        val people =
            actors.namesOf(
                (rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy } + rounds.values.mapNotNull { it.closedBy }).toSet(),
            )

        fun person(id: UUID) = RefundPerson(id, people[id])
        return rows.map { row ->
            val sale = sales.getValue(row.saleId)
            val customer = customerMap.getValue(row.customerId)
            val account = accountMap.getValue(row.payableAccountId)
            val round = checkNotNull(rounds[row.roundId]) { "a refund's round exists (a foreign key)" }
            val entry = row.entryId?.let { checkNotNull(entries[it]) { "a refund's entry exists (a foreign key)" } }
            CustomerRefundResponse(
                id = row.id,
                number = row.number,
                status = row.status,
                customer = RefundCustomerRef(customer.id, customer.code, customer.legalName, customer.nit),
                sale = saleRef(sale, settled[sale.id] ?: 0),
                amount = row.amount,
                refundDate = row.refundDate,
                method = row.method,
                bankAccount = banks[row.bankAccountId]?.let { RefundBankAccountRef(it.id, it.name, it.bankName) },
                reference = row.reference,
                payeeName = row.payeeName,
                payableAccount = RefundAccountRef(account.id, account.code, account.name),
                round =
                    RefundRoundRef(
                        id = round.id,
                        requestedBy = person(row.createdBy),
                        decidedBy = round.closedBy?.let { person(it) },
                        decidedAt = round.closedAt,
                        reason = round.reason,
                    ),
                barred = open.barredFor(row.roundId) { mayApprove },
                entry = entry?.let { RefundEntryRef(it.id, it.number, it.status) },
                reversal = entry?.reversalId?.let { RefundEntryRef(it, checkNotNull(entry.reversalNumber), "POSTED") },
                voidReason = row.voidReason,
                voidedAt = row.voidedAt,
                voidedBy = row.voidedBy?.let { person(it) },
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    private fun saleRef(
        sale: RefundSale,
        settled: Long,
    ) = RefundSaleRef(
        id = sale.id,
        number = sale.number,
        saleDate = sale.saleDate,
        total = sale.total,
        balance = (if (sale.status == SaleStatus.ANULADA) 0 else sale.total) - settled,
        status = sale.status,
    )

    private fun order(
        sort: List<SortKey>,
        id: String = "id",
        column: (String, String) -> String,
    ): String =
        sort.joinToString(", ") { column(it.field, if (it.descending) " DESC" else " ASC") } +
            ", " + id + if (sort.first().descending) " DESC" else " ASC"

    private fun like(text: String) = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    private fun row(rs: ResultSet): RefundRow =
        RefundRow(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            customerId = rs.getObject("customer_id", UUID::class.java),
            saleId = rs.getObject("sale_id", UUID::class.java),
            amount = rs.getLong("amount"),
            refundDate = rs.getObject("refund_date", LocalDate::class.java),
            method = CustomerRefundMethod.valueOf(rs.getString("method")),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            bankLedgerAccountId = rs.getObject("bank_ledger_account_id", UUID::class.java),
            reference = rs.getString("reference"),
            payableAccountId = rs.getObject("payable_account_id", UUID::class.java),
            payeeName = rs.getString("payee_name"),
            chequeConfirmers =
                (rs.getArray("cheque_confirmers").array as Array<*>).map { it as UUID }.toSet(),
            status = CustomerRefundStatus.valueOf(rs.getString("status")),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            approvedBy = rs.getObject("approved_by", UUID::class.java),
            entryId = rs.getObject("entry_id", UUID::class.java),
            voidReason = rs.getString("void_reason"),
            voidedAt = rs.instantOrNull("voided_at"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    private companion object {
        const val COLUMNS =
            "id, number, customer_id, sale_id, amount, refund_date, method, bank_account_id, bank_ledger_account_id, reference, " +
                "payable_account_id, payee_name, cheque_confirmers, status, current_round_id, approved_by, entry_id, void_reason, " +
                "voided_at, voided_by, version, created_at, created_by, updated_at, updated_by"
    }
}
