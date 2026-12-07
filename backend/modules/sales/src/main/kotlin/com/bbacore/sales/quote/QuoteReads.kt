package com.bbacore.sales.quote

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.inventory.api.Products
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.sales.sal.FelStatus
import com.bbacore.sales.sal.SaleStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** One stored quote, as the reads and the writes of `sales.quote` see it. [liveSaleId]: the EMITIDA sale that names it. */
internal class QuoteRow(
    val id: UUID,
    val number: String,
    val stored: String,
    val quoteDate: LocalDate,
    val validityDays: Int,
    val validUntil: LocalDate,
    val customerId: UUID?,
    val prospectName: String?,
    val prospectNit: String?,
    val prospectContact: String?,
    val branchId: UUID,
    val notes: String?,
    val currency: String,
    val vatRateBp: Int,
    val vatExempt: Boolean,
    val subtotal: Long,
    val discount: Long,
    val total: Long,
    val baseTotal: Long,
    val vatTotal: Long,
    val lineCount: Int,
    val cancelReason: String?,
    val cancelledAt: Instant?,
    val cancelledBy: UUID?,
    val liveSaleId: UUID?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
) {
    /** BR-SAL-030: the state as read on [today] (Guatemala). */
    fun state(today: LocalDate): QuoteStatus =
        when {
            stored == ANULADA -> QuoteStatus.ANULADA
            liveSaleId != null -> QuoteStatus.CONVERTIDA
            validUntil.isBefore(today) -> QuoteStatus.VENCIDA
            else -> QuoteStatus.ABIERTA
        }

    companion object {
        const val ANULADA = "ANULADA"
    }
}

internal class QuoteLineRow(
    val lineNo: Int,
    val productId: UUID,
    val productKind: String,
    val description: String?,
    val quantity: Long,
    val listPrice: Long,
    val unitPrice: Long,
    val amount: Long,
    val discount: Long,
    val base: Long,
    val vat: Long,
)

/** The reads of UC-SAL-020/021, shared by the writes for their answer. */
@Component
internal class QuoteReads(
    private val jdbc: JdbcClient,
    private val customers: Customers,
    private val products: Products,
    private val dimensions: Dimensions,
    private val actors: ActorDirectory,
) {
    /**
     * The quote [id] of the tenant, its row locked `FOR NO KEY UPDATE` when [lock]; null when it is not one. The lock is taken by a
     * statement of its own and the row read by the next one: in READ COMMITTED a statement keeps the snapshot it started with, so a
     * live sale committed while the lock was awaited (a concurrent conversion) is seen only by a statement started after it.
     */
    fun find(
        id: UUID,
        lock: Boolean,
    ): QuoteRow? {
        if (lock) {
            val locked =
                jdbc
                    .sql("SELECT id FROM quote WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE")
                    .param("tenant", TenantContext.require())
                    .param("id", id)
                    .query(UUID::class.java)
                    .optional()
            if (locked.isEmpty) return null
        }
        return jdbc
            .sql("SELECT $COLUMNS FROM quote q WHERE q.tenant_id = :tenant AND q.id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)
    }

    fun lines(quoteId: UUID): List<QuoteLineRow> =
        jdbc
            .sql(
                "SELECT line_no, product_id, product_kind, description, quantity, list_price, unit_price, amount, discount, base, vat " +
                    "FROM quote_line WHERE tenant_id = :tenant AND quote_id = :quote ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("quote", quoteId)
            .query { rs, _ ->
                QuoteLineRow(
                    lineNo = rs.getInt("line_no"),
                    productId = rs.getObject("product_id", UUID::class.java),
                    productKind = rs.getString("product_kind"),
                    description = rs.getString("description"),
                    quantity = rs.getLong("quantity"),
                    listPrice = rs.getLong("list_price"),
                    unitPrice = rs.getLong("unit_price"),
                    amount = rs.getLong("amount"),
                    discount = rs.getLong("discount"),
                    base = rs.getLong("base"),
                    vat = rs.getLong("vat"),
                )
            }.list()

    /** Every sale that names one of [quoteIds], newest first (sale date, number, id). */
    private fun sales(quoteIds: Collection<UUID>): Map<UUID, List<QuoteSaleRef>> {
        if (quoteIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT quote_id, id, number, status, fel_status, sale_date, total FROM sale " +
                    "WHERE tenant_id = :tenant AND quote_id IN (:quotes) ORDER BY sale_date DESC, number DESC, id DESC",
            ).param("tenant", TenantContext.require())
            .param("quotes", quoteIds)
            .query { rs, _ ->
                rs.getObject("quote_id", UUID::class.java) to
                    QuoteSaleRef(
                        id = rs.getObject("id", UUID::class.java),
                        number = rs.getString("number"),
                        status = SaleStatus.valueOf(rs.getString("status")),
                        felStatus = FelStatus.valueOf(rs.getString("fel_status")),
                        saleDate = rs.getObject("sale_date", LocalDate::class.java),
                        total = rs.getLong("total"),
                    )
            }.list()
            .groupBy({ it.first }, { it.second })
    }

    /** UC-SAL-021 and the writes: the quote with its lines and every sale that names it. */
    fun detail(
        row: QuoteRow,
        today: LocalDate,
    ): QuoteResponse {
        val stored = lines(row.id)
        val found = products.find(stored.map { it.productId }.distinct())
        val lines =
            stored.map { line ->
                val product = found.getValue(line.productId)
                QuoteLineView(
                    lineNo = line.lineNo,
                    product =
                        QuoteProductRef(
                            product.id,
                            product.code,
                            product.name,
                            product.unit,
                            line.productKind,
                            product.active,
                            product.sellable,
                        ),
                    description = line.description,
                    quantity = line.quantity,
                    listPrice = line.listPrice,
                    unitPrice = line.unitPrice,
                    amount = line.amount,
                    discount = line.discount,
                    base = line.base,
                    vat = line.vat,
                )
            }
        return responses(listOf(row), today, withSales = true).single().copy(lines = lines)
    }

    /** UC-SAL-020: the quotes of a page, with no lines. */
    fun responses(
        rows: List<QuoteRow>,
        today: LocalDate,
        withSales: Boolean = false,
    ): List<QuoteResponse> {
        if (rows.isEmpty()) return emptyList()
        val customerMap = customers.find(rows.mapNotNull { it.customerId }.distinct())
        val branches = dimensions.findAll(mapOf(DimensionKind.BRANCH to rows.map { it.branchId }.distinct())).getValue(DimensionKind.BRANCH)
        val people = actors.namesOf((rows.map { it.createdBy } + rows.mapNotNull { it.cancelledBy }).toSet())
        val sold = sales(rows.filter { withSales || it.liveSaleId != null }.map { it.id })
        return rows.map { row ->
            val customer = row.customerId?.let { customerMap.getValue(it) }
            val branch = branches.getValue(row.branchId)
            val all = sold[row.id].orEmpty()
            QuoteResponse(
                id = row.id,
                number = row.number,
                status = row.state(today),
                quoteDate = row.quoteDate,
                validityDays = row.validityDays,
                validUntil = row.validUntil,
                customer =
                    customer?.let {
                        QuoteCustomerRef(it.id, it.code, it.legalName, it.nit, it.status, it.finalConsumer)
                    },
                prospect = row.prospectName?.let { QuoteProspectView(it, row.prospectNit, row.prospectContact) },
                branch = QuoteDimensionRef(branch.id, branch.code, branch.name, branch.active),
                notes = row.notes,
                currency = row.currency,
                vatRate = row.vatRateBp,
                vatExempt = row.vatExempt,
                subtotal = row.subtotal,
                discount = row.discount,
                total = row.total,
                base = row.baseTotal,
                vat = row.vatTotal,
                lineCount = row.lineCount,
                sale = row.liveSaleId?.let { live -> all.first { it.id == live } },
                quotedBy = QuotePerson(row.createdBy, people[row.createdBy]),
                cancelReason = row.cancelReason,
                cancelledAt = row.cancelledAt,
                cancelledBy = row.cancelledBy?.let { QuotePerson(it, people[it]) },
                sales = if (withSales) all else null,
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    fun row(rs: ResultSet): QuoteRow =
        QuoteRow(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            stored = rs.getString("status"),
            quoteDate = rs.getObject("quote_date", LocalDate::class.java),
            validityDays = rs.getInt("validity_days"),
            validUntil = rs.getObject("valid_until", LocalDate::class.java),
            customerId = rs.getObject("customer_id", UUID::class.java),
            prospectName = rs.getString("prospect_name"),
            prospectNit = rs.getString("prospect_nit"),
            prospectContact = rs.getString("prospect_contact"),
            branchId = rs.getObject("branch_id", UUID::class.java),
            notes = rs.getString("notes"),
            currency = rs.getString("currency"),
            vatRateBp = rs.getInt("vat_rate_bp"),
            vatExempt = rs.getBoolean("vat_exempt"),
            subtotal = rs.getLong("subtotal"),
            discount = rs.getLong("discount"),
            total = rs.getLong("total"),
            baseTotal = rs.getLong("base_total"),
            vatTotal = rs.getLong("vat_total"),
            lineCount = rs.getInt("line_count"),
            cancelReason = rs.getString("cancel_reason"),
            cancelledAt = rs.instantOrNull("cancelled_at"),
            cancelledBy = rs.getObject("cancelled_by", UUID::class.java),
            liveSaleId = rs.getObject("live_sale_id", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = rs.instant("created_at"),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = rs.instant("updated_at"),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    companion object {
        /** The live sale of a quote, served by `sale_quote_live_key`. */
        private const val LIVE_SALE =
            "(SELECT s.id FROM sale s WHERE s.tenant_id = q.tenant_id AND s.quote_id = q.id AND s.status = 'EMITIDA')"

        const val COLUMNS =
            "q.id, q.number, q.status, q.quote_date, q.validity_days, q.valid_until, q.customer_id, q.prospect_name, q.prospect_nit, " +
                "q.prospect_contact, q.branch_id, q.notes, q.currency, q.vat_rate_bp, q.vat_exempt, q.subtotal, q.discount, q.total, " +
                "q.base_total, q.vat_total, q.line_count, q.cancel_reason, q.cancelled_at, q.cancelled_by, q.version, q.created_at, " +
                "q.created_by, q.updated_at, q.updated_by, $LIVE_SALE AS live_sale_id"

        /** BR-SAL-030: the state as read, in SQL, for UC-SAL-020's filter; `:today` is the Guatemala date. */
        const val STATE =
            "CASE WHEN q.status = 'ANULADA' THEN 'ANULADA' WHEN $LIVE_SALE IS NOT NULL THEN 'CONVERTIDA' " +
                "WHEN q.valid_until < :today THEN 'VENCIDA' ELSE 'ABIERTA' END"
    }
}
