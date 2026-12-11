package com.bbacore.sales.bil

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.partners.api.ContractLineRef
import com.bbacore.partners.api.ContractRef
import com.bbacore.partners.api.CustomerContracts
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

internal data class BillRow(
    val id: UUID,
    val batchId: UUID,
    val batchNumber: String,
    val contractId: UUID,
    val customerId: UUID,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val invoiceDate: LocalDate,
    val description: String,
    val status: BillStatus,
    val total: Long,
    val base: Long,
    val vat: Long,
    val generatedBy: UUID,
    val changedBy: List<UUID>,
    val reviewedBy: UUID?,
    val reviewedAt: Instant?,
    val saleId: UUID?,
    val saleNumber: String?,
    val saleFelStatus: String?,
    val discardReason: String?,
    val version: Long,
) {
    val period: BillingPeriod get() = BillingPeriod.stored(periodStart, periodEnd)
}

internal data class LineRow(
    val id: UUID,
    val lineNo: Int,
    val contractLineId: UUID,
    val kind: BillLineKind,
    val contractedHours: Long?,
    val verifiedHours: Long?,
    val reliefHours: Long?,
    val extraHours: Long?,
    val billableHours: Long,
    val rate: Long,
    val amount: Long,
    val base: Long,
    val vat: Long,
    val correctionReason: String?,
)

internal data class ExtraRow(
    val id: UUID,
    val contractLineId: UUID,
    val workDate: LocalDate,
    val hours: Long,
    val reference: String,
    val status: ExtraStatus,
    val billId: UUID?,
    val billStatus: BillStatus?,
    val cancelReason: String?,
    val recordedBy: UUID,
    val version: Long,
)

/**
 * The rows of batch billing's own tables (migration `bil_billing`) and their answers' shapes (UseCase-BIL.md, "The pre-invoice's
 * shape"): the contracts' and customers' names come from `partners.api.CustomerContracts`, the people's from `ActorDirectory`; the
 * SQL here reads only `sales`' own tables (the pre-invoices, their lines and batches, the extras, and the sale an emitted one names).
 */
@Component
internal class BillingStore(
    private val jdbc: JdbcClient,
    private val contracts: CustomerContracts,
    private val actors: ActorDirectory,
) {
    // ---- pre-invoices ---------------------------------------------------------------------------------------------------------------

    /** One pre-invoice of the company, `FOR UPDATE` when [lock] (its row only: `OF b`). */
    fun bill(
        id: UUID,
        lock: Boolean,
    ): BillRow? = bills("b.id = :id", mapOf("id" to id), if (lock) "ORDER BY b.id FOR UPDATE OF b" else "ORDER BY b.id").firstOrNull()

    /** The pre-invoices of [ids] locked `FOR UPDATE` in id order (UC-BIL-009 step 3). */
    fun lockBills(ids: Collection<UUID>): Map<UUID, BillRow> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            bills("b.id IN (:ids)", mapOf("ids" to ids.toSet()), "ORDER BY b.id FOR UPDATE OF b").associateBy { it.id }
        }

    /** The rows matching [condition] (over `billing_bill b`), in [order]; the totals of base and IVA summed from the lines. */
    fun bills(
        condition: String,
        params: Map<String, Any?>,
        order: String,
    ): List<BillRow> =
        jdbc
            .sql(
                "SELECT $BILL_COLUMNS FROM billing_bill b JOIN billing_batch bt ON bt.tenant_id = b.tenant_id AND bt.id = b.batch_id " +
                    "LEFT JOIN sale s ON s.tenant_id = b.tenant_id AND s.id = b.sale_id " +
                    "WHERE b.tenant_id = :tenant AND $condition $order",
            ).param("tenant", TenantContext.require())
            .params(params)
            .query { rs, _ -> billRow(rs) }
            .list()

    fun lines(billId: UUID): List<LineRow> =
        jdbc
            .sql(
                "SELECT id, line_no, contract_line_id, kind, contracted_hours, verified_hours, relief_hours, " +
                    "extra_hours, billable_hours, " +
                    "rate, amount, base, vat, correction_reason FROM billing_bill_line WHERE tenant_id = :tenant AND bill_id = :bill " +
                    "ORDER BY line_no, id",
            ).param("tenant", TenantContext.require())
            .param("bill", billId)
            .query { rs, _ ->
                LineRow(
                    id = rs.getObject("id", UUID::class.java),
                    lineNo = rs.getInt("line_no"),
                    contractLineId = rs.getObject("contract_line_id", UUID::class.java),
                    kind = BillLineKind.valueOf(rs.getString("kind")),
                    contractedHours = rs.longOrNull("contracted_hours"),
                    verifiedHours = rs.longOrNull("verified_hours"),
                    reliefHours = rs.longOrNull("relief_hours"),
                    extraHours = rs.longOrNull("extra_hours"),
                    billableHours = rs.getLong("billable_hours"),
                    rate = rs.getLong("rate"),
                    amount = rs.getLong("amount"),
                    base = rs.getLong("base"),
                    vat = rs.getLong("vat"),
                    correctionReason = rs.getString("correction_reason"),
                )
            }.list()

    // ---- extras ---------------------------------------------------------------------------------------------------------------------

    fun extras(
        condition: String,
        params: Map<String, Any?>,
        order: String,
    ): List<ExtraRow> =
        jdbc
            .sql(
                "SELECT e.id, e.contract_line_id, e.work_date, e.hours, e.reference, e.status, e.bill_id, b.status AS bill_status, " +
                    "e.cancel_reason, e.recorded_by, e.version FROM billing_extra_service e " +
                    "LEFT JOIN billing_bill b ON b.tenant_id = e.tenant_id AND b.id = e.bill_id " +
                    "WHERE e.tenant_id = :tenant AND $condition $order",
            ).param("tenant", TenantContext.require())
            .params(params)
            .query { rs, _ ->
                ExtraRow(
                    id = rs.getObject("id", UUID::class.java),
                    contractLineId = rs.getObject("contract_line_id", UUID::class.java),
                    workDate = rs.getObject("work_date", LocalDate::class.java),
                    hours = rs.getLong("hours"),
                    reference = rs.getString("reference"),
                    status = ExtraStatus.valueOf(rs.getString("status")),
                    billId = rs.getObject("bill_id", UUID::class.java),
                    billStatus = rs.getString("bill_status")?.let { BillStatus.valueOf(it) },
                    cancelReason = rs.getString("cancel_reason"),
                    recordedBy = rs.getObject("recorded_by", UUID::class.java),
                    version = rs.getLong("version"),
                )
            }.list()

    // ---- answers --------------------------------------------------------------------------------------------------------------------

    /** The names an answer needs: contracts with their customers, contract lines, people. */
    inner class Names(
        contractIds: Collection<UUID>,
        people: Collection<UUID>,
    ) {
        val contracts: Map<UUID, ContractRef> = this@BillingStore.contracts.contracts(contractIds)
        val lines: Map<UUID, ContractLineRef> = this@BillingStore.contracts.contractLines(contractIds).associateBy { it.id }
        private val names: Map<UUID, String> = if (people.isEmpty()) emptyMap() else actors.namesOf(people.toSet())

        fun person(id: UUID) = BillPerson(id, names[id])

        fun contract(id: UUID): BillContractRef = contracts.getValue(id).let { BillContractRef(it.id, it.reference, it.unit) }

        fun customer(contractId: UUID): BillCustomerRef =
            contracts.getValue(contractId).let { BillCustomerRef(it.customerId, it.customerCode, it.customerLegalName, it.customerNit) }

        fun line(id: UUID): BillContractLineRef =
            lines.getValue(id).let { BillContractLineRef(it.id, it.number, it.description, it.schedule) }
    }

    /** The extras' contracts (through their lines) and people, for [extraResponses]. */
    fun extraNames(rows: List<ExtraRow>): Names {
        val lineContracts = contracts.lines(rows.map { it.contractLineId }.toSet()).values.map { it.contractId }
        return Names(lineContracts.toSet(), rows.map { it.recordedBy }.toSet())
    }

    fun extraResponse(
        row: ExtraRow,
        names: Names,
    ): ExtraServiceResponse {
        val line = names.lines.getValue(row.contractLineId)
        return ExtraServiceResponse(
            id = row.id,
            contract = names.contract(line.contractId),
            line = names.line(line.id),
            customer = names.customer(line.contractId),
            workDate = row.workDate,
            hours = row.hours,
            reference = row.reference,
            status = row.status,
            bill = row.billId?.let { ExtraBillRef(it, checkNotNull(row.billStatus)) },
            cancelReason = row.cancelReason,
            recordedBy = names.person(row.recordedBy),
            version = row.version,
        )
    }

    fun extraResponses(rows: List<ExtraRow>): List<ExtraServiceResponse> {
        if (rows.isEmpty()) return emptyList()
        val names = extraNames(rows)
        return rows.map { extraResponse(it, names) }
    }

    fun billNames(rows: List<BillRow>): Names =
        Names(
            rows.map { it.contractId }.toSet(),
            rows.flatMap { listOfNotNull(it.generatedBy, it.reviewedBy) + it.changedBy }.toSet(),
        )

    /** A pre-invoice's answer; [mayReadSale] shows its sale's number (`sale.read`). [detail] adds the lines and extras. */
    fun billResponse(
        row: BillRow,
        names: Names,
        mayReadSale: Boolean,
        detail: BillDetail?,
    ): BillResponse =
        BillResponse(
            id = row.id,
            batch = BillBatchRef(row.batchId, row.batchNumber),
            contract = names.contract(row.contractId),
            customer = names.customer(row.contractId),
            periodStart = row.periodStart,
            periodEnd = row.periodEnd,
            invoiceDate = row.invoiceDate,
            description = row.description,
            status = row.status,
            total = row.total,
            base = row.base,
            vat = row.vat,
            generatedBy = names.person(row.generatedBy),
            changedBy = row.changedBy.map { names.person(it) },
            reviewedBy = row.reviewedBy?.let { names.person(it) },
            reviewedAt = row.reviewedAt,
            sale = row.saleId?.let { BillSaleRef(it, if (mayReadSale) row.saleNumber else null, checkNotNull(row.saleFelStatus)) },
            discardReason = row.discardReason,
            version = row.version,
            lines =
                detail?.lines?.map { line ->
                    BillLineView(
                        lineNo = line.lineNo,
                        kind = line.kind,
                        contractLine = names.line(line.contractLineId),
                        contractedHours = line.contractedHours,
                        verifiedHours = line.verifiedHours,
                        reliefHours = line.reliefHours,
                        extraHours = line.extraHours,
                        billableHours = line.billableHours,
                        verifiedHoursNow =
                            if (line.kind ==
                                BillLineKind.RENTA
                            ) {
                                null
                            } else {
                                detail.hoursNow[line.contractLineId]?.verified ?: 0L
                            },
                        rate = line.rate,
                        rateNow = detail.ratesNow[line.contractLineId],
                        amount = line.amount,
                        base = line.base,
                        vat = line.vat,
                        correctionReason = line.correctionReason,
                    )
                },
            extras = detail?.extras,
        )

    private fun billRow(rs: ResultSet): BillRow =
        BillRow(
            id = rs.getObject("id", UUID::class.java),
            batchId = rs.getObject("batch_id", UUID::class.java),
            batchNumber = rs.getString("batch_number"),
            contractId = rs.getObject("contract_id", UUID::class.java),
            customerId = rs.getObject("customer_id", UUID::class.java),
            periodStart = rs.getObject("period_start", LocalDate::class.java),
            periodEnd = rs.getObject("period_end", LocalDate::class.java),
            invoiceDate = rs.getObject("invoice_date", LocalDate::class.java),
            description = rs.getString("description"),
            status = BillStatus.valueOf(rs.getString("status")),
            total = rs.getLong("total"),
            base = rs.getLong("base"),
            vat = rs.getLong("vat"),
            generatedBy = rs.getObject("generated_by", UUID::class.java),
            changedBy = (rs.getArray("changed_by").array as Array<*>).map { it as UUID },
            reviewedBy = rs.getObject("reviewed_by", UUID::class.java),
            reviewedAt = rs.getObject("reviewed_at", OffsetDateTime::class.java)?.toInstant(),
            saleId = rs.getObject("sale_id", UUID::class.java),
            saleNumber = rs.getString("sale_number"),
            saleFelStatus = rs.getString("sale_fel_status"),
            discardReason = rs.getString("discard_reason"),
            version = rs.getLong("version"),
        )

    private fun ResultSet.longOrNull(column: String): Long? = getLong(column).takeUnless { wasNull() }

    companion object {
        const val LIVE = "('BORRADOR', 'REVISADA', 'EMITIDA')"

        private const val BILL_COLUMNS =
            "b.id, b.batch_id, bt.number AS batch_number, b.contract_id, b.customer_id, b.period_start, b.period_end, b.invoice_date, " +
                "b.description, b.status, b.total, b.generated_by, b.changed_by, b.reviewed_by, b.reviewed_at, b.sale_id, " +
                "s.number AS sale_number, s.fel_status AS sale_fel_status, b.discard_reason, b.version, " +
                "(SELECT coalesce(sum(l.base), 0) FROM billing_bill_line l WHERE l.tenant_id = b.tenant_id AND " +
                "l.bill_id = b.id) AS base, " +
                "(SELECT coalesce(sum(l.vat), 0) FROM billing_bill_line l WHERE l.tenant_id = b.tenant_id AND l.bill_id = b.id) AS vat"
    }
}

/** What a single pre-invoice's answer adds (UC-BIL-006): its lines, its extras, and the rates and verified hours now. */
internal class BillDetail(
    val lines: List<LineRow>,
    val extras: List<ExtraServiceResponse>,
    val ratesNow: Map<UUID, Long>,
    val hoursNow: Map<UUID, PostHours>,
)
