package com.bbacore.sales.sal

import com.bbacore.partners.api.StoreCreditMatrices
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** Why an invoice, or its Souvenirs part, is held out of the monthly batch (BR-SAL-047). */
internal enum class StoreCreditHoldReason(
    val liftable: Boolean,
) {
    /** `other` is not 0: the invoice is collected by ordinary receipts (not liftable). */
    OTHER(false),

    /** A live receipt, abono or other movement outside the batch applies to the invoice and the last reconciliation does not cover it. */
    OUTSIDE_PAYMENT(true),

    /** A live fiscal note dated after the sale changed the invoice and the last reconciliation does not cover it. */
    CHANGED(true),

    /** The Souvenirs wait for a matrix in force (UC-SAL-057 sets their instalments). */
    NO_MATRIX(true),

    /** The Souvenirs amount is above the last ceiling of the matrix in force. */
    OUT_OF_RANGE(true),

    /** A third purchase: the matrix has no instalments for it. */
    THIRD_PURCHASE(true),
}

/** One instalment of an invoice's schedule with what has been paid on it and what is left. */
internal data class DueInstalment(
    val group: String,
    val no: Int,
    val of: Int,
    val month: YearMonth,
    val scheduled: Long,
    val paid: Long,
    /** Cents of the instalment the invoice's outstanding receivable cannot cover (A2 constraint (a)). */
    val cut: Long = 0,
) {
    val left: Long get() = scheduled - paid - cut
}

/** What an invoice owes the batch of a month. [due] is empty while the whole invoice is [heldReasons]-held. */
internal data class SaleDue(
    val saleId: UUID,
    val number: String,
    val saleDate: LocalDate,
    val customerId: UUID,
    val groceries: Long,
    val souvenirs: Long,
    val other: Long,
    val turn: Int?,
    val instalments: Int?,
    val planVersion: Long,
    val schedule: List<DueInstalment>,
    /** What the monthly batch collects now: due on or before the month, unpaid, within the invoice's outstanding receivable. */
    val due: List<DueInstalment>,
    /** The whole invoice is held out of the batch for these reasons (BR-SAL-047). */
    val wholeHolds: List<StoreCreditHoldReason>,
    /** The Souvenirs wait for these (only when the whole invoice is not held). */
    val souvenirHolds: List<StoreCreditHoldReason>,
    val outsideFingerprint: String,
    val outstanding: Long,
    /** What was collected outside the batches (receipts, notes, deductions): the most a reconciliation may declare outside (UC-SAL-057). */
    val outsideMax: Long = 0,
    /** Pending Souvenirs resolved by the matrix in force now (B3): what the emission stamps on the plan, once. */
    val resolution: Resolution? = null,
)

/** The version, turn and instalments a pending plan receives at the emission (BR-SAL-046, BR-SAL-048). */
internal data class Resolution(
    val matrixId: UUID,
    val turn: Int,
    val instalments: Int,
)

internal data class AssociateRef(
    val id: UUID,
    val code: String,
    val employeeCode: String?,
    val legalName: String,
)

internal data class DueResult(
    val sales: List<SaleDue>,
    val associates: Map<UUID, AssociateRef>,
)

/**
 * BR-SAL-047 and BR-SAL-048: what the store-credit plans owe a month's batch. Plain SQL under the caller's transaction and tenant.
 * It works from each invoice's outstanding receivable, never from the plan's split alone (a plan is written for every live `SOCIO`
 * credit sale, those already paid or recovered by slice 20f's payroll deduction included): the instalments due are cut to what the
 * invoice still owes, and an invoice with a 20f plan or a live deduction is left out until slice A3 (BR-SAL-048).
 */
@Component
internal class StoreCreditDue(
    private val jdbc: JdbcClient,
    private val collections: SaleCollections,
    private val matrices: StoreCreditMatrices,
    private val plans: StoreCreditPlanService,
) {
    private class Candidate(
        val saleId: UUID,
        val number: String,
        val saleDate: LocalDate,
        val total: Long,
        val customerId: UUID,
        val groceries: Long,
        val souvenirs: Long,
        val other: Long,
        val turn: Int?,
        val instalments: Int?,
        val firstMonth: LocalDate,
        val planVersion: Long,
    )

    private class Reconciliation(
        val kind: String,
        val groceriesOutside: Long?,
        val souvenirsOutside: Long?,
        val fingerprint: String,
    )

    /**
     * Locks, `FOR SHARE` in id order, the invoices a batch of [month] may collect (an emission, UC-SAL-053; backend/CLAUDE.md, lock
     * orders), before [compute] reads their figures.
     */
    fun lockCandidates(month: YearMonth) {
        jdbc
            .sql(
                "SELECT s.id FROM sale_store_credit q JOIN sale s ON s.tenant_id = q.tenant_id AND s.id = q.sale_id " +
                    "WHERE $CANDIDATE_FILTER ORDER BY s.id FOR SHARE OF s",
            ).param("tenant", TenantContext.require())
            .param("month", month.atDay(1))
            .param("customer", null as UUID?)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()
    }

    /**
     * Every candidate invoice of the company (or of [customerId]) with its first month on or before [month], in customer-code, sale
     * date and id order.
     */
    fun compute(
        month: YearMonth,
        customerId: UUID?,
    ): DueResult {
        val tenant = TenantContext.require()
        val candidates =
            jdbc
                .sql(
                    "SELECT s.id, s.number, s.sale_date, s.total, s.customer_id, q.groceries, q.souvenirs, q.other, q.turn, " +
                        "q.instalments, q.first_month, q.version FROM sale_store_credit q " +
                        "JOIN sale s ON s.tenant_id = q.tenant_id AND s.id = q.sale_id " +
                        "JOIN customer c ON c.tenant_id = s.tenant_id AND c.id = s.customer_id " +
                        "WHERE $CANDIDATE_FILTER ORDER BY c.code, s.sale_date, s.id",
                ).param("tenant", tenant)
                .param("month", month.atDay(1))
                .param("customer", customerId)
                .query { rs, _ ->
                    Candidate(
                        saleId = rs.getObject("id", UUID::class.java),
                        number = rs.getString("number"),
                        saleDate = rs.getObject("sale_date", LocalDate::class.java),
                        total = rs.getLong("total"),
                        customerId = rs.getObject("customer_id", UUID::class.java),
                        groceries = rs.getLong("groceries"),
                        souvenirs = rs.getLong("souvenirs"),
                        other = rs.getLong("other"),
                        turn = (rs.getObject("turn") as Number?)?.toInt(),
                        instalments = (rs.getObject("instalments") as Number?)?.toInt(),
                        firstMonth = rs.getObject("first_month", LocalDate::class.java),
                        planVersion = rs.getLong("version"),
                    )
                }.list()
        if (candidates.isEmpty()) return DueResult(emptyList(), emptyMap())
        val ids = candidates.map { it.saleId }
        val idsParam = SqlArrayValue("uuid", *ids.toTypedArray())
        val customerIds = candidates.map { it.customerId }.distinct()
        val associates =
            jdbc
                .sql(
                    "SELECT id, code, employee_code, legal_name FROM customer WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                        "ORDER BY code, id",
                ).param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *customerIds.toTypedArray()))
                .query { rs, _ ->
                    AssociateRef(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("code"),
                        rs.getString("employee_code"),
                        rs.getString("legal_name"),
                    )
                }.list()
                .associateBy { it.id }
        // What the batches have applied, by sale and group, from the live receipts.
        val applied = mutableMapOf<Pair<UUID, String>, Long>()
        jdbc
            .sql(
                "SELECT l.sale_id, l.grp, sum(a.amount) AS amount FROM store_credit_application a " +
                    "JOIN store_credit_batch_line l ON l.tenant_id = a.tenant_id AND l.batch_id = a.batch_id AND l.line_no = a.line_no " +
                    "JOIN receipt r ON r.tenant_id = a.tenant_id AND r.id = a.receipt_id AND r.status = 'CONTABILIZADO' " +
                    "WHERE a.tenant_id = :tenant AND l.sale_id = ANY(:ids) GROUP BY l.sale_id, l.grp ORDER BY l.sale_id, l.grp",
            ).param("tenant", tenant)
            .param("ids", idsParam)
            .query { rs, _ -> Triple(rs.getObject("sale_id", UUID::class.java), rs.getString("grp"), rs.getLong("amount")) }
            .list()
            .forEach { (sale, group, amount) -> applied[sale to group] = amount }
        // The movements outside the batch: the live receipts that are not a batch's, the abonos and the later fiscal notes.
        val outside = mutableMapOf<UUID, MutableList<String>>()
        val changed = mutableMapOf<UUID, MutableList<String>>()
        jdbc
            .sql(
                "SELECT x.sale_id, 'R:' || x.receipt_id || ':' || x.amount AS item, false AS changed FROM receipt_application x " +
                    "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                    "WHERE x.tenant_id = :tenant AND x.sale_id = ANY(:ids) AND r.status = 'CONTABILIZADO' " +
                    "AND r.store_credit_batch_id IS NULL " +
                    "UNION ALL " +
                    "SELECT a.sale_id, 'A:' || a.note_id || ':' || a.line_no || ':' || a.amount, false FROM customer_note_application a " +
                    "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id " +
                    "WHERE a.tenant_id = :tenant AND a.sale_id = ANY(:ids) AND n.status = 'CONTABILIZADA' " +
                    "UNION ALL " +
                    "SELECT t.sale_id, 'N:' || t.id || ':' || t.total, true FROM sale_note t " +
                    "JOIN sale s ON s.tenant_id = t.tenant_id AND s.id = t.sale_id " +
                    "WHERE t.tenant_id = :tenant AND t.sale_id = ANY(:ids) AND t.status = 'AUTORIZADA' AND t.note_date > s.sale_date " +
                    "ORDER BY 1, 2",
            ).param("tenant", tenant)
            .param("ids", idsParam)
            .query { rs, _ -> Triple(rs.getObject("sale_id", UUID::class.java), rs.getString("item"), rs.getBoolean("changed")) }
            .list()
            .forEach { (sale, item, isChange) ->
                (if (isChange) changed else outside).getOrPut(sale) { mutableListOf() }.add(item)
            }
        val reconciliations =
            jdbc
                .sql(
                    "SELECT DISTINCT ON (sale_id) sale_id, kind, groceries_outside, souvenirs_outside, fingerprint " +
                        "FROM sale_store_credit_reconciliation WHERE tenant_id = :tenant AND sale_id = ANY(:ids) " +
                        "ORDER BY sale_id, created_at DESC, id DESC",
                ).param("tenant", tenant)
                .param("ids", idsParam)
                .query { rs, _ ->
                    rs.getObject("sale_id", UUID::class.java) to
                        Reconciliation(
                            rs.getString("kind"),
                            (rs.getObject("groceries_outside") as Number?)?.toLong(),
                            (rs.getObject("souvenirs_outside") as Number?)?.toLong(),
                            rs.getString("fingerprint"),
                        )
                }.list()
                .toMap()
        val collected = collections.collected(ids)
        val matrix = matrices.inForce()
        val sales =
            candidates.map { c ->
                val fingerprint = fingerprintOf(outside[c.saleId], changed[c.saleId])
                val reconciliation = reconciliations[c.saleId]
                val movements = outside[c.saleId].orEmpty().isNotEmpty() || changed[c.saleId].orEmpty().isNotEmpty()
                val covered = reconciliation != null && reconciliation.fingerprint == fingerprint
                val outstanding = (c.total - (collected[c.saleId] ?: 0L)).coerceAtLeast(0L)
                // An invoice with nothing left to collect is settled: nothing is sent and nothing is held (constraint (a)).
                val settled = outstanding == 0L
                val wholeHolds = mutableListOf<StoreCreditHoldReason>()
                if (!settled && c.other != 0L) wholeHolds += StoreCreditHoldReason.OTHER
                if (!settled && movements && !covered) {
                    if (outside[c.saleId].orEmpty().isNotEmpty()) wholeHolds += StoreCreditHoldReason.OUTSIDE_PAYMENT
                    if (changed[c.saleId].orEmpty().isNotEmpty()) wholeHolds += StoreCreditHoldReason.CHANGED
                }
                val lifted = if (covered) reconciliation else null
                val outsideAb = lifted?.groceriesOutside ?: 0L
                val outsideSo = lifted?.souvenirsOutside ?: 0L
                val souvenirHolds = mutableListOf<StoreCreditHoldReason>()
                var resolution: Resolution? = null
                if (!settled && c.souvenirs > 0 && c.instalments == null) {
                    val candidateTurn = plans.openSouvenirPlans(c.customerId, c.saleDate, c.saleId) + 1
                    val counted = matrix?.instalmentsFor(c.souvenirs, candidateTurn)
                    when {
                        matrix == null -> souvenirHolds += StoreCreditHoldReason.NO_MATRIX
                        counted != null -> resolution = Resolution(matrix.id, candidateTurn, counted)
                        candidateTurn >= 3 -> souvenirHolds += StoreCreditHoldReason.THIRD_PURCHASE
                        else -> souvenirHolds += StoreCreditHoldReason.OUT_OF_RANGE
                    }
                }
                val instalments = c.instalments ?: resolution?.instalments
                val scheduled = StoreCreditPlanMath.schedule(c.groceries, c.souvenirs, instalments, YearMonth.from(c.firstMonth))
                val schedule = mutableListOf<DueInstalment>()
                for (group in listOf(StoreCreditPlanMath.AB, StoreCreditPlanMath.SO)) {
                    var remaining = (applied[c.saleId to group] ?: 0L) + if (group == StoreCreditPlanMath.AB) outsideAb else outsideSo
                    scheduled.filter { it.group == group }.forEach { line ->
                        val paid = minOf(remaining, line.amount)
                        remaining -= paid
                        schedule += DueInstalment(group, line.no, line.of, line.month, line.amount, paid)
                    }
                }
                val due = if (wholeHolds.isEmpty()) cap(schedule.filter { it.month <= month && it.left > 0 }, outstanding) else emptyList()
                SaleDue(
                    saleId = c.saleId,
                    number = c.number,
                    saleDate = c.saleDate,
                    customerId = c.customerId,
                    groceries = c.groceries,
                    souvenirs = c.souvenirs,
                    other = c.other,
                    turn = c.turn ?: resolution?.turn,
                    instalments = instalments,
                    planVersion = c.planVersion,
                    schedule = schedule,
                    due = due,
                    wholeHolds = wholeHolds,
                    souvenirHolds = if (wholeHolds.isEmpty()) souvenirHolds else emptyList(),
                    outsideFingerprint = fingerprint,
                    outstanding = outstanding,
                    outsideMax =
                        (
                            (collected[c.saleId] ?: 0L) - (applied[c.saleId to StoreCreditPlanMath.AB] ?: 0L) -
                                (applied[c.saleId to StoreCreditPlanMath.SO] ?: 0L)
                        ).coerceAtLeast(0L),
                    resolution = if (wholeHolds.isEmpty()) resolution else null,
                )
            }
        return DueResult(sales, associates)
    }

    private fun fingerprintOf(
        outside: List<String>?,
        changed: List<String>?,
    ): String = (outside.orEmpty() + changed.orEmpty()).sorted().joinToString("|")

    companion object {
        /** The invoice's due instalments cut to what it still owes, the newest instalments first (decision of the A2 constraint (a)). */
        internal fun cap(
            due: List<DueInstalment>,
            outstanding: Long,
        ): List<DueInstalment> {
            var excess = due.sumOf { it.left } - outstanding
            if (excess <= 0) return due
            val trimmed = due.toMutableList()
            var index = trimmed.size - 1
            while (excess > 0 && index >= 0) {
                val cut = minOf(excess, trimmed[index].left)
                trimmed[index] = trimmed[index].copy(cut = trimmed[index].cut + cut)
                excess -= cut
                index--
            }
            return trimmed.filter { it.left > 0 }
        }

        private const val CANDIDATE_FILTER =
            "q.tenant_id = :tenant AND s.status = 'EMITIDA' AND s.condition = 'CREDITO' " +
                "AND s.fel_status = 'CERTIFICADO' AND q.first_month <= :month " +
                "AND (CAST(:customer AS uuid) IS NULL OR s.customer_id = CAST(:customer AS uuid)) " +
                "AND NOT EXISTS (SELECT 1 FROM sale_payroll_plan p WHERE p.tenant_id = s.tenant_id AND p.sale_id = s.id) " +
                "AND NOT EXISTS (SELECT 1 FROM sale_payroll_deduction d WHERE d.tenant_id = s.tenant_id AND d.sale_id = s.id " +
                "AND d.released_at IS NULL)"

        /** The group labels of a hold's `part`. */
        const val WHOLE = "WHOLE"
        const val SOUVENIRS = "SOUVENIRS"
    }
}
