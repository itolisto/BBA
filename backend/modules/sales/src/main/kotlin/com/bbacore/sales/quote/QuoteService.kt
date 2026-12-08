package com.bbacore.sales.quote

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.Products
import com.bbacore.inventory.api.productNotForSale
import com.bbacore.kernel.UuidV7
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.CustomerTerms
import com.bbacore.partners.api.Customers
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
import com.bbacore.sales.sal.SalErrorCode
import com.bbacore.sales.sal.SaleMoney
import com.bbacore.tax.api.TaxRates
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * UC-SAL-020..024: quotes (BR-SAL-030), and the check a sale makes of the quote it converts (BR-SAL-031, UC-SAL-003 E24 and E25).
 * Plain SQL with a lock and a conditional update for every write, as the other guarded documents (backend/CLAUDE.md,
 * "Persistence"); the database keeps the same rules (migration `sal_quote`).
 *
 * Lock order: a change or a cancel locks the quote `FOR NO KEY UPDATE`, then shares the customer and the branch, then reads the
 * products; a creation shares the customer and the branch before its insert; a conversion locks the quote, then UC-SAL-003 takes
 * its own locks (the customer first). Always the quote before the customer (migration `sal_quote`, header).
 */
@Service
internal class QuoteService(
    private val jdbc: JdbcClient,
    private val reads: QuoteReads,
    private val customers: Customers,
    private val products: Products,
    private val dimensions: Dimensions,
    private val taxRates: TaxRates,
    private val numbers: NumberSequences,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    // ---- UC-SAL-020, UC-SAL-021 ---------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: QuoteFilter,
    ): ListResponse<QuoteResponse> {
        val today = BusinessDate.today(clock)
        val conditions = mutableListOf("q.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require(), "today" to today)
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "(${QuoteReads.STATE}) IN (:statuses)"
            params["statuses"] = it.map { s -> s.name }
        }
        filter.customerId?.let {
            conditions += "q.customer_id = :customer"
            params["customer"] = it
        }
        filter.from?.let {
            conditions += "q.quote_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "q.quote_date <= :to"
            params["to"] = it
        }
        filter.q?.let { text ->
            // The COT number, or the prospect's name (any case and accents) or NIT; a customer's quotes are found by customerId.
            val searched =
                mutableListOf(
                    "q.number ILIKE :q ESCAPE '\\'",
                    "translate(lower(q.prospect_name), 'áéíóúüñ', 'aeiouun') LIKE :folded ESCAPE '\\'",
                )
            params["q"] = like(text)
            params["folded"] = like(fold(text))
            val nit = text.uppercase().filter { it.isDigit() || it == 'K' }.trimStart('0')
            if (nit.length >= 2 && nit.length == text.count { it.isLetterOrDigit() }) {
                searched += "q.prospect_nit LIKE :nit ESCAPE '\\'"
                params["nit"] = like(nit)
            }
            conditions += searched.joinToString(" OR ", "(", ")")
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "quoteDate" -> "q.quote_date$direction, q.number$direction"
                    "number" -> "q.number$direction"
                    "total" -> "q.total$direction"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", q.id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT ${QuoteReads.COLUMNS} FROM quote q WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> reads.row(rs) }
                .list()
        return ListResponse(
            reads.responses(rows.take(request.size), today),
            PageInfo(
                size = request.size,
                hasNext =
                    rows.size > request.size,
            ),
        )
    }

    @Transactional(readOnly = true)
    fun get(id: UUID): QuoteResponse = reads.detail(reads.find(id, lock = false) ?: throw notFound(), BusinessDate.today(clock))

    // ---- UC-SAL-022 ---------------------------------------------------------------------------------------------------------------

    @Transactional
    fun create(
        command: QuoteCommand,
        session: CurrentSession,
    ): QuoteResponse {
        val customer = command.customerId?.let { party(it) }
        checkBranch(command.branchId, sent = true)
        val priced = price(command, customer, stored = null, linesSent = true)
        val now = clock.instant()
        val number = numbers.next(SERIES, command.quoteDate.year)
        val id = UuidV7.generate(now)
        val tenant = TenantContext.require()
        jdbc
            .sql(
                "INSERT INTO quote (id, tenant_id, number, quote_date, validity_days, customer_id, prospect_name, prospect_nit, " +
                    "prospect_contact, branch_id, notes, vat_rate_bp, vat_exempt, subtotal, discount, total, base_total, vat_total, " +
                    "line_count, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, :date, :validity, " +
                    ":customer, :prospectName, :prospectNit, :prospectContact, :branch, :notes, :rate, :exempt, :subtotal, :discount, " +
                    ":total, :base, :vat, :lineCount, :now, :user, :now, :user)",
            ).params(figures(command, priced) + mapOf("id" to id, "tenant" to tenant, "number" to number, "now" to now.toSqlTimestamp()))
            .param("user", session.userId)
            .update()
        insertLines(id, priced)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "quote.create",
                entityType = ENTITY,
                entityId = id,
                after = summary(number, command, customer?.code, priced),
            ),
        )
        return reads.detail(checkNotNull(reads.find(id, lock = false)), BusinessDate.today(clock))
    }

    // ---- UC-SAL-023 ---------------------------------------------------------------------------------------------------------------

    /** [patch] merges over the stored quote ([QuotePatch.merge]); the lines are replaced whole, and kept when not sent. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        patch: QuotePatch,
        session: CurrentSession,
    ): QuoteResponse {
        val row = reads.find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        refuseUnlessOpen(row) // E4
        val stored = reads.lines(id)
        val command = patch.merge(row, stored)
        // The number's year is the quote date's (BR-NUM-002) and the number never changes: a new date stays in the same year.
        if (command.quoteDate.year != row.quoteDate.year) {
            val first = LocalDate.of(row.quoteDate.year, 1, 1)
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(
                            QUOTE_DATE,
                            FieldErrorCode.OUT_OF_RANGE,
                            mapOf(
                                "min" to first.toString(),
                                "max" to first.withDayOfYear(first.lengthOfYear()).toString(),
                            ),
                        ),
                    ),
            )
        }
        val customer = command.customerId?.let { party(it) }
        checkBranch(command.branchId, sent = patch.branchId != null)
        val priced = price(command, customer, stored.takeUnless { patch.lines != null }, linesSent = patch.lines != null)
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE quote SET quote_date = :date, validity_days = :validity, customer_id = :customer, " +
                        "prospect_name = :prospectName, prospect_nit = :prospectNit, prospect_contact = :prospectContact, " +
                        "branch_id = :branch, notes = :notes, vat_rate_bp = :rate, vat_exempt = :exempt, subtotal = :subtotal, " +
                        "discount = :discount, total = :total, base_total = :base, vat_total = :vat, line_count = :lineCount, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'ABIERTA'",
                ).params(
                    figures(command, priced) +
                        mapOf(
                            "tenant" to TenantContext.require(),
                            "id" to id,
                            "version" to expectedVersion,
                            "now" to now.toSqlTimestamp(),
                            "user" to session.userId,
                        ),
                ).update()
        check(updated == 1) { "the quote is locked and its version checked" }
        jdbc
            .sql("DELETE FROM quote_line WHERE tenant_id = :tenant AND quote_id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .update()
        insertLines(id, priced)
        val before =
            summary(
                row.number,
                patch.unchanged(row, stored),
                row.customerId?.let { customers.find(listOf(it)).getValue(it).code },
                null,
                row,
            )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "quote.update",
                entityType = ENTITY,
                entityId = id,
                before = before,
                after = summary(row.number, command, customer?.code, priced),
            ),
        )
        return reads.detail(checkNotNull(reads.find(id, lock = false)), BusinessDate.today(clock))
    }

    // ---- UC-SAL-024 ---------------------------------------------------------------------------------------------------------------

    @Transactional
    fun cancel(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): QuoteResponse {
        val row = reads.find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        refuseUnlessOpen(row) // E3
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE quote SET status = 'ANULADA', cancel_reason = :reason, cancelled_at = :now, cancelled_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'ABIERTA'",
                ).param("reason", reason)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the quote is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "quote.cancel",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.state(BusinessDate.today(clock)).name),
                after = mapOf("number" to row.number, "status" to QuoteStatus.ANULADA.name, "reason" to reason),
            ),
        )
        return reads.detail(checkNotNull(reads.find(id, lock = false)), BusinessDate.today(clock))
    }

    // ---- UC-SAL-003 (revision 15a) -------------------------------------------------------------------------------------------------

    /**
     * BR-SAL-031, UC-SAL-003 step 3a: the quote [quoteId] a sale for [customerId] converts, locked `FOR NO KEY UPDATE` before the
     * sale's own locks. Not a quote of the tenant: `quoteId` `REFERENCE_NOT_FOUND`; cancelled or named by a live sale: E24; for
     * another customer: E25. An `ABIERTA` quote whose validity ended converts (the issue page prices it at the day's prices).
     */
    fun lockForSale(
        quoteId: UUID,
        customerId: UUID,
    ): String {
        val row =
            reads.find(quoteId, lock = true)
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(QUOTE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        refuseUnlessOpen(row)
        if (row.customerId != null && row.customerId != customerId) {
            val code = customers.find(listOf(row.customerId)).getValue(row.customerId).code
            throw ApiException(SalErrorCode.SAL_QUOTE_CUSTOMER_MISMATCH, mapOf("customer" to code))
        }
        return row.number
    }

    // ---- shared -------------------------------------------------------------------------------------------------------------------

    /** A line priced and split. */
    private class Priced(
        val line: QuoteLineCommand,
        val kind: String,
        val listPrice: Long,
        val unitPrice: Long,
        val discount: Long,
        val base: Long,
        val vat: Long,
    )

    private class Figures(
        val lines: List<Priced>,
        val rate: Int,
        val exempt: Boolean,
        val subtotal: Long,
    )

    /** E3 (BR-CLI-001): the customer shared until the commit, `ACTIVO`. */
    private fun party(id: UUID): CustomerTerms {
        val customer =
            customers.share(id)
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(CUSTOMER_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        if (customer.status != CUSTOMER_ACTIVE) {
            throw ApiException(SalErrorCode.SAL_CUSTOMER_NOT_ACTIVE, mapOf("customer" to customer.code, "status" to customer.status))
        }
        return customer
    }

    /** The branch shared; an inactive one is refused when it is sent (a quote keeps a branch deactivated since). */
    private fun checkBranch(
        id: UUID,
        sent: Boolean,
    ) {
        val value = dimensions.findAll(mapOf(DimensionKind.BRANCH to listOf(id)), forShare = true)[DimensionKind.BRANCH]?.get(id)
        val error =
            when {
                value == null -> FieldErrorCode.REFERENCE_NOT_FOUND
                sent && !value.active -> FieldErrorCode.REFERENCE_INACTIVE
                else -> null
            }
        if (error != null) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(BRANCH_ID, error)))
    }

    /**
     * The list prices at the quote's branch (BR-INV-024, else the tier, BR-INV-006), the rate (BR-TAX-001), the exemption (BR-SAL-007) and the split (BR-SAL-005, BR-SAL-006). When
     * the lines are sent, each product must exist, be active and for sale (E5, BR-INV-017); kept lines keep their list price.
     */
    private fun price(
        command: QuoteCommand,
        customer: CustomerTerms?,
        stored: List<QuoteLineRow>?,
        linesSent: Boolean,
    ): Figures {
        val found = products.find(command.lines.map { it.productId }.distinct())
        if (linesSent) {
            val errors = mutableListOf<FieldError>()
            command.lines.forEachIndexed { index, line ->
                val product = found[line.productId]
                when {
                    product == null -> errors += FieldError("lines[$index].productId", FieldErrorCode.REFERENCE_NOT_FOUND)
                    !product.active -> errors += FieldError("lines[$index].productId", FieldErrorCode.REFERENCE_INACTIVE)
                }
            }
            if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
            command.lines.forEachIndexed { index, line ->
                val product = checkNotNull(found[line.productId])
                if (!product.sellable) throw productNotForSale(product.code, index + 1)
            }
        }
        // Slice 12d (BR-INV-024): the list price at the quote's branch, the branch's price or else the tier (BR-INV-006).
        val listPrices =
            if (stored == null) {
                products.salePrices(command.branchId, command.lines.map { it.productId to it.quantity }).lines.map { it?.unitPrice }
            } else {
                stored.map { it.listPrice }
            }
        val priceErrors = mutableListOf<FieldError>()
        val prices =
            command.lines.mapIndexed { index, line ->
                val tier = checkNotNull(listPrices[index]) { "every product has the tier from 0" }
                val price = line.unitPrice ?: tier
                if (line.unitPrice == null && price < 1) {
                    priceErrors += FieldError("lines[$index].unitPrice", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1))
                } else if (SaleMoney.amountOf(line.quantity, price).toLong() !in 1..MAX_AMOUNT) {
                    priceErrors += FieldError("lines[$index]", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_AMOUNT))
                }
                tier to price
            }
        if (priceErrors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = priceErrors)
        val amounts = command.lines.mapIndexed { index, line -> SaleMoney.amountOf(line.quantity, prices[index].second).toLong() }
        val subtotal = amounts.sum()
        if (command.discount > subtotal) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(DISCOUNT, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to subtotal))),
            )
        }
        if (command.discount == subtotal) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1))), // a total of 0
            )
        }
        val rate = checkNotNull(taxRates.vatRateBp(command.quoteDate)) { "the controller refuses a date before the first rate" }
        // BR-SAL-007: the customer's exemption valid on the quote date; an ended one is not refused, the quote is taxed.
        val until = customer?.exemptionValidUntil
        val exempt = customer != null && customer.vatExempt && (until == null || !until.isBefore(command.quoteDate))
        val split = SaleMoney.split(amounts, command.discount, rate, exempt)
        val kinds = stored?.associate { it.productId to it.productKind }.orEmpty()
        return Figures(
            lines =
                command.lines.mapIndexed { index, line ->
                    val kind = found[line.productId]?.kind ?: kinds.getValue(line.productId)
                    Priced(
                        line,
                        kind,
                        prices[index].first,
                        prices[index].second,
                        split[index].discount,
                        split[index].base,
                        split[index].vat,
                    )
                },
            rate = rate,
            exempt = exempt,
            subtotal = subtotal,
        )
    }

    private fun figures(
        command: QuoteCommand,
        priced: Figures,
    ): Map<String, Any?> {
        val base = priced.lines.sumOf { it.base }
        val vat = priced.lines.sumOf { it.vat }
        return mapOf(
            "date" to command.quoteDate,
            "validity" to command.validityDays,
            "customer" to command.customerId,
            "prospectName" to command.prospect?.name,
            "prospectNit" to command.prospect?.nit,
            "prospectContact" to command.prospect?.contact,
            "branch" to command.branchId,
            "notes" to command.notes,
            "rate" to priced.rate,
            "exempt" to priced.exempt,
            "subtotal" to priced.subtotal,
            "discount" to command.discount,
            "total" to priced.subtotal - command.discount,
            "base" to base,
            "vat" to vat,
            "lineCount" to priced.lines.size,
        )
    }

    private fun insertLines(
        quoteId: UUID,
        priced: Figures,
    ) {
        val tenant = TenantContext.require()
        priced.lines.forEachIndexed { index, line ->
            jdbc
                .sql(
                    "INSERT INTO quote_line (tenant_id, quote_id, line_no, product_id, product_kind, description, quantity, list_price, " +
                        "unit_price, discount, base, vat) VALUES (:tenant, :quote, :lineNo, :product, :kind, :description, :quantity, " +
                        ":listPrice, :unitPrice, :discount, :base, :vat)",
                ).params(
                    mapOf(
                        "tenant" to tenant,
                        "quote" to quoteId,
                        "lineNo" to index + 1,
                        "product" to line.line.productId,
                        "kind" to line.kind,
                        "description" to line.line.description,
                        "quantity" to line.line.quantity,
                        "listPrice" to line.listPrice,
                        "unitPrice" to line.unitPrice,
                        "discount" to line.discount,
                        "base" to line.base,
                        "vat" to line.vat,
                    ),
                ).update()
        }
    }

    /** The audit's view of a quote: its number, party, date, validity and totals (no lines, ADR-0010). */
    private fun summary(
        number: String,
        command: QuoteCommand,
        customer: String?,
        priced: Figures?,
        row: QuoteRow? = null,
    ): Map<String, Any?> =
        mapOf(
            "number" to number,
            "customer" to customer,
            "prospect" to command.prospect?.name,
            "quoteDate" to command.quoteDate.toString(),
            "validityDays" to command.validityDays,
            "discount" to command.discount,
            "total" to (priced?.let { it.subtotal - command.discount } ?: row?.total),
            "lineCount" to (priced?.lines?.size ?: row?.lineCount),
        )

    /** E3/E4 of UC-SAL-023/024, E24 of UC-SAL-003: only an `ABIERTA` quote no live sale names. */
    private fun refuseUnlessOpen(row: QuoteRow) {
        if (row.stored == QuoteRow.ANULADA) {
            throw ApiException(SalErrorCode.SAL_QUOTE_STATUS_INVALID, mapOf("status" to QuoteStatus.ANULADA.name))
        }
        if (row.liveSaleId != null) {
            val sale =
                jdbc
                    .sql("SELECT number FROM sale WHERE tenant_id = :tenant AND id = :id")
                    .param("tenant", TenantContext.require())
                    .param("id", row.liveSaleId)
                    .query(String::class.java)
                    .single()
            throw ApiException(SalErrorCode.SAL_QUOTE_STATUS_INVALID, mapOf("status" to QuoteStatus.CONVERTIDA.name, "sale" to sale))
        }
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun like(text: String) = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    private fun fold(text: String): String = text.lowercase().map { ACCENTS[it] ?: it }.joinToString("")

    companion object {
        const val ENTITY = "quote"
        const val SERIES = "COT"
        const val MAX_AMOUNT = 1_000_000_000_000L
        const val QUOTE_ID = "quoteId"
        private const val CUSTOMER_ID = "customerId"
        private const val QUOTE_DATE = "quoteDate"
        private const val BRANCH_ID = "branchId"
        private const val DISCOUNT = "discount"
        private const val LINES = "lines"
        private const val CUSTOMER_ACTIVE = "ACTIVO"
        private val ACCENTS = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u', 'ñ' to 'n')
    }
}

/**
 * UC-SAL-023's merge patch: a field not sent is null here and keeps the stored value. [party] is sent when `customerId` or
 * `prospect` is in the body (the other is then cleared); [lines], when sent, replace the stored lines whole.
 */
internal class QuotePatch(
    val quoteDate: LocalDate?,
    val validityDays: Int?,
    val party: Pair<UUID?, Prospect?>?,
    val branchId: UUID?,
    val discount: Long?,
    val notes: Pair<String?, Unit>?,
    val lines: List<QuoteLineCommand>?,
) {
    fun merge(
        row: QuoteRow,
        stored: List<QuoteLineRow>,
    ): QuoteCommand =
        QuoteCommand(
            quoteDate = quoteDate ?: row.quoteDate,
            validityDays = validityDays ?: row.validityDays,
            customerId = if (party != null) party.first else row.customerId,
            prospect =
                if (party != null) {
                    party.second
                } else {
                    row.prospectName?.let { Prospect(it, row.prospectNit, row.prospectContact) }
                },
            branchId = branchId ?: row.branchId,
            discount = discount ?: row.discount,
            notes = if (notes != null) notes.first else row.notes,
            lines = lines ?: stored.map { QuoteLineCommand(it.productId, it.description, it.quantity, it.unitPrice) },
        )

    /** The stored quote as a command, for the audit's `before`. */
    fun unchanged(
        row: QuoteRow,
        stored: List<QuoteLineRow>,
    ): QuoteCommand = QuotePatch(null, null, null, null, null, null, null).merge(row, stored)
}
