package com.bbacore.sales.sal

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.platform.api.xlsx.MoneyCell
import com.bbacore.platform.api.xlsx.XlsxSheet
import com.bbacore.platform.api.xlsx.XlsxWriter
import com.bbacore.sales.rec.ApplicationCommand
import com.bbacore.sales.rec.ReceiptCommand
import com.bbacore.sales.rec.ReceiptForm
import com.bbacore.sales.rec.ReceiptService
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.VoucherKind
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * UC-SAL-050..056 (V270 build, track T-AR, slice A2; BR-SAL-047, BR-SAL-048, BR-TRE-018): the month's preview, the batches, the
 * emission, RR.HH.'s return and its application. Plain SQL under the caller's transaction and tenant, with `AuditWriter` in the same
 * transaction.
 *
 * Lock order (backend/CLAUDE.md): emission, the sales `FOR SHARE` in id order (the invoices' figures are read after them), then the
 * batch insert and the plans' stamps in sale-id order; apply, the batch `FOR NO KEY UPDATE`, the bank account, then each associate's receipt in customer-code order.
 */
@Service
internal class StoreCreditBatchService(
    private val jdbc: JdbcClient,
    private val due: StoreCreditDue,
    private val receipts: ReceiptService,
    private val bankReferences: BankReferences,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    // ---- UC-SAL-050 ---------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun preview(month: YearMonth): StoreCreditBatchPreviewResponse {
        val result = due.compute(month, null)
        val lines = result.sales.flatMap { sale -> sale.due.map { sale to it } }
        val associates =
            lines
                .groupBy { it.first.customerId }
                .map { (customerId, entries) ->
                    val ref = checkNotNull(result.associates[customerId])
                    val groceries = entries.filter { it.second.group == StoreCreditPlanMath.AB }.sumOf { it.second.left }
                    val souvenirs = entries.filter { it.second.group == StoreCreditPlanMath.SO }.sumOf { it.second.left }
                    StoreCreditBatchAssociate(
                        customerId = ref.id,
                        customerCode = ref.code,
                        employeeCode = ref.employeeCode,
                        legalName = ref.legalName,
                        groceries = groceries,
                        souvenirs = souvenirs,
                        total = groceries + souvenirs,
                        arrears = entries.filter { it.second.month < month }.sumOf { it.second.left },
                        lineCount = entries.size,
                    )
                }.sortedWith(compareBy({ it.customerCode }, { it.customerId }))
        val holds =
            result.sales.flatMap { sale ->
                val ref = checkNotNull(result.associates[sale.customerId])
                listOfNotNull(
                    sale.wholeHolds.takeIf { it.isNotEmpty() }?.let { hold(sale, ref, it, StoreCreditDue.WHOLE) },
                    sale.souvenirHolds.takeIf { it.isNotEmpty() }?.let { hold(sale, ref, it, StoreCreditDue.SOUVENIRS) },
                )
            }
        val existing = batchRef(month)
        val open =
            jdbc
                .sql("SELECT count(*) FROM store_credit_batch WHERE tenant_id = :t AND status = 'EMITIDA'")
                .param("t", TenantContext.require())
                .query(Int::class.java)
                .single() > 0
        val last = lastMonth()
        return StoreCreditBatchPreviewResponse(
            month = month.toString(),
            batch = existing,
            canEmit =
                existing == null &&
                    !open &&
                    (last == null || month > last) &&
                    month <= currentMonth() &&
                    associates.isNotEmpty(),
            associates = associates,
            totals =
                StoreCreditBatchTotals(
                    groceries = associates.sumOf { it.groceries },
                    souvenirs = associates.sumOf { it.souvenirs },
                    total = associates.sumOf { it.total },
                    associates = associates.size,
                ),
            holds = holds,
        )
    }

    private fun hold(
        sale: SaleDue,
        ref: AssociateRef,
        reasons: List<StoreCreditHoldReason>,
        part: String,
    ) = StoreCreditBatchHold(sale.saleId, sale.number, ref.id, ref.code, reasons, part, sale.planVersion, reasons.all { it.liftable })

    // ---- UC-SAL-051 ---------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        statuses: Set<StoreCreditBatchStatus>,
        request: ListRequest,
    ): StoreCreditBatchListResponse {
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "month" -> "b.month"
                        "total" -> "b.total"
                        else -> error("not a sortable field: ${key.field}")
                    }
                column + if (key.descending) " DESC" else ""
            }
        val rows =
            jdbc
                .sql(
                    "SELECT b.* FROM store_credit_batch b WHERE b.tenant_id = :tenant" +
                        (if (statuses.isNotEmpty()) " AND b.status = ANY(:statuses)" else "") +
                        " ORDER BY $order, b.id LIMIT :limit OFFSET :offset",
                ).param("tenant", TenantContext.require())
                .also {
                    if (statuses.isNotEmpty()) {
                        it.param(
                            "statuses",
                            SqlArrayValue(
                                "text",
                                *statuses
                                    .map { s ->
                                        s.name
                                    }.toTypedArray(),
                            ),
                        )
                    }
                }.param("limit", request.size + 1)
                .param("offset", request.offset)
                .query { rs, _ -> item(rs) }
                .list()
        return StoreCreditBatchListResponse(rows.take(request.size), PageInfo(request.size, rows.size > request.size))
    }

    private fun item(rs: ResultSet) =
        StoreCreditBatchItem(
            id = rs.getObject("id", UUID::class.java),
            month = YearMonth.from(rs.getObject("month", LocalDate::class.java)).toString(),
            status = StoreCreditBatchStatus.valueOf(rs.getString("status")),
            total = rs.getLong("total"),
            lineCount = rs.getInt("line_count"),
            associateCount = rs.getInt("associate_count"),
            emittedBy = rs.getObject("emitted_by", UUID::class.java),
            emittedAt = rs.getTimestamp("emitted_at").toInstant(),
            appliedBy = rs.getObject("applied_by", UUID::class.java),
            appliedAt = rs.getTimestamp("applied_at")?.toInstant(),
            received = (rs.getObject("received") as Number?)?.toLong(),
            version = rs.getLong("version"),
        )

    // ---- UC-SAL-052 ---------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun get(id: UUID): StoreCreditBatchResponse = detail(find(id, lock = false) ?: throw notFound())

    // ---- UC-SAL-053 ---------------------------------------------------------------------------------------------------------------

    /** The month's batch: its lines are what falls due on or before the month, taken under the invoices' `FOR SHARE` locks. */
    @Transactional
    fun emit(
        month: YearMonth,
        session: CurrentSession,
    ): StoreCreditBatchResponse {
        val tenant = TenantContext.require()
        // E2: an unapplied batch blocks the next (V270 L28875); E3: each month after the last, never after the current one.
        jdbc
            .sql("SELECT to_char(month, 'YYYY-MM') FROM store_credit_batch WHERE tenant_id = :t AND status = 'EMITIDA'")
            .param("t", tenant)
            .query(String::class.java)
            .list()
            .firstOrNull()
            ?.let {
                throw ApiException(SalErrorCode.SAL_STORE_CREDIT_BATCH_PENDING, mapOf("month" to it))
            }
        val last = lastMonth()
        if (month > currentMonth() || (last != null && month <= last)) {
            throw ApiException(SalErrorCode.SAL_STORE_CREDIT_MONTH_INVALID, last?.let { mapOf("last" to it.toString()) } ?: emptyMap())
        }
        val locked = due.lockCandidates(month)
        val result = due.compute(month, null)
        // Only an invoice this emission locked is sent: one certified after the lock waits for the next month's batch, so no void can
        // pass between the figures and the lines (UC-SAL-004 E21).
        val sales = result.sales.filter { it.saleId in locked }
        val lines = sales.flatMap { sale -> sale.due.map { sale to it } }
        if (lines.isEmpty()) throw ApiException(SalErrorCode.SAL_STORE_CREDIT_NOTHING_DUE) // E4
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val total = lines.sumOf { it.second.left }
        val associates = lines.map { it.first.customerId }.distinct().size
        try {
            jdbc
                .sql(
                    "INSERT INTO store_credit_batch (id, tenant_id, month, total, line_count, associate_count, emitted_by, emitted_at, " +
                        "created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :month, :total, :lines, :associates, " +
                        ":user, :now, :now, :user, :now, :user)",
                ).param("id", id)
                .param("tenant", tenant)
                .param("month", month.atDay(1))
                .param("total", total)
                .param("lines", lines.size)
                .param("associates", associates)
                .param("user", session.userId)
                .param("now", now.toSqlTimestamp())
                .update()
        } catch (_: DuplicateKeyException) {
            throw ApiException(SalErrorCode.SAL_STORE_CREDIT_BATCH_PENDING, mapOf("month" to month.toString()))
        }
        // B3 (BR-SAL-046): the pending Souvenirs of the invoices sent are resolved once, by the version in force now.
        sales.filter { it.resolution != null }.sortedBy { it.saleId }.forEach { sale ->
            val resolution = checkNotNull(sale.resolution)
            val stamped =
                jdbc
                    .sql(
                        "UPDATE sale_store_credit SET matrix_id = :matrix, turn = :turn, instalments = :instalments, " +
                            "updated_at = :now, updated_by = :user, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND sale_id = :sale AND instalments IS NULL AND version = :version",
                    ).param("matrix", resolution.matrixId)
                    .param("turn", resolution.turn)
                    .param("instalments", resolution.instalments)
                    .param("now", now.toSqlTimestamp())
                    .param("user", session.userId)
                    .param("tenant", tenant)
                    .param("sale", sale.saleId)
                    .param("version", sale.planVersion)
                    .update()
            if (stamped != 1) throw ApiException(GenericErrorCode.VERSION_CONFLICT)
        }
        lines.forEachIndexed { index, (sale, line) ->
            jdbc
                .sql(
                    "INSERT INTO store_credit_batch_line (tenant_id, batch_id, line_no, sale_id, customer_id, grp, instalment, " +
                        "of_instalments, due_month, scheduled, amount, created_at, created_by) VALUES (:tenant, :batch, :no, :sale, " +
                        ":customer, :grp, :instalment, :of, :due, :scheduled, :amount, :now, :user)",
                ).param("tenant", tenant)
                .param("batch", id)
                .param("no", index + 1)
                .param("sale", sale.saleId)
                .param("customer", sale.customerId)
                .param("grp", line.group)
                .param("instalment", line.no)
                .param("of", line.of)
                .param("due", line.month.atDay(1))
                .param("scheduled", line.scheduled)
                .param("amount", line.left)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "store_credit_batch.emit",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("month" to month.toString(), "total" to total, "lines" to lines.size, "associates" to associates),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    // ---- UC-SAL-054 ---------------------------------------------------------------------------------------------------------------

    /** The workbook sent to RR.HH., rebuilt from the batch's immutable lines (the same bytes every time). */
    @Transactional(readOnly = true)
    fun file(id: UUID): Pair<String, ByteArray> {
        val batch = find(id, lock = false) ?: throw notFound()
        val detail = detail(batch)
        val month = YearMonth.from(batch.month)
        val sheet = XlsxSheet("PLANILLA")
        sheet.widths[1] = 6
        sheet.widths[2] = 16
        sheet.widths[3] = 40
        sheet.widths[4] = 18
        for (column in 5..10) sheet.widths[column] = 16
        sheet.set("A1", "Descuentos por planilla: tienda de crédito para asociados")
        sheet.set("B3", "Planilla").set("C3", "Condensado para RR. HH.")
        sheet.set("B5", "Período").set("D5", month.toString())
        sheet.set("K7", "Planilla").set("L7", id.toString())
        listOf("No.", "Código SAP", "Asociado", "Código de cliente", "Facturas", "Atrasos", "", "Abarrotes", "Souvenirs", "Total")
            .forEachIndexed { index, title -> if (title.isNotEmpty()) sheet.set("${XlsxSheet.letters(index + 1)}9", title) }
        detail.associates.forEachIndexed { index, associate ->
            val row = 10 + index
            val arrears = associate.lines.filter { YearMonth.parse(it.dueMonth) < month }.sumOf { it.amount }
            sheet.set("A$row", index + 1)
            sheet.set("B$row", associate.employeeCode ?: associate.customerCode)
            sheet.set("C$row", associate.legalName)
            sheet.set("D$row", associate.customerCode)
            sheet.set(
                "E$row",
                associate.lines
                    .map { it.saleId }
                    .distinct()
                    .size,
            )
            sheet.set("F$row", MoneyCell(arrears))
            sheet.set("H$row", MoneyCell(associate.sentGroceries))
            sheet.set("I$row", MoneyCell(associate.sentSouvenirs))
            sheet.set("J$row", MoneyCell(associate.sentGroceries + associate.sentSouvenirs))
        }
        return "planilla-descuentos-$month.xlsx" to XlsxWriter.write(sheet)
    }

    // ---- UC-SAL-055 ---------------------------------------------------------------------------------------------------------------

    /** RR.HH.'s return, replaced whole while the batch is EMITIDA (C4). */
    @Transactional
    fun loadReturn(
        id: UUID,
        expectedVersion: Long,
        command: ReturnCommand,
        session: CurrentSession,
    ): StoreCreditBatchResponse {
        val batch = find(id, lock = true) ?: throw notFound()
        if (batch.status != StoreCreditBatchStatus.EMITIDA) {
            throw ApiException(SalErrorCode.SAL_STORE_CREDIT_STATUS_INVALID, mapOf("status" to batch.status.name)) // E3
        }
        if (batch.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to batch.version))
        val month = YearMonth.from(batch.month)
        // E2: the file names its batch and its period.
        if (command.batch != null && command.batch != id.toString()) throw returnInvalid(0, null, null, "BATCH")
        if (command.period != null && command.period != month.toString()) throw returnInvalid(0, null, null, "PERIOD")
        val lines = lines(id)
        // The file's column B is the SAP code, or the customer's code when it has none (UC-SAL-054): the return is read the same way.
        val byCode = lines.map { (it.employeeCode ?: it.customerCode) to it.customerId }.distinct().toMap()
        val sent =
            lines.groupBy { it.customerId }.mapValues { (_, own) ->
                own.filter { it.group == StoreCreditPlanMath.AB }.sumOf { it.amount } to
                    own.filter { it.group == StoreCreditPlanMath.SO }.sumOf { it.amount }
            }
        val seen = mutableSetOf<String>()
        val rows = mutableListOf<Triple<UUID, Long, Long>>()
        command.rows.forEachIndexed { index, row ->
            val number = index + 1
            val customer = byCode[row.sap] ?: throw returnInvalid(number, row.sap, null, "UNKNOWN")
            if (!seen.add(row.sap)) throw returnInvalid(number, row.sap, null, "REPEATED")
            val (sentAb, sentSo) = sent.getValue(customer)
            if (row.groceries < 0) throw returnInvalid(number, row.sap, StoreCreditPlanMath.AB, "NOT_CENTS")
            if (row.souvenirs < 0) throw returnInvalid(number, row.sap, StoreCreditPlanMath.SO, "NOT_CENTS")
            if (row.groceries > sentAb) throw returnInvalid(number, row.sap, StoreCreditPlanMath.AB, "ABOVE_SENT")
            if (row.souvenirs > sentSo) throw returnInvalid(number, row.sap, StoreCreditPlanMath.SO, "ABOVE_SENT")
            if (row.groceries + row.souvenirs > 0) rows += Triple(customer, row.groceries, row.souvenirs)
        }
        // E4 (BR-SAL-047): an invoice held since the batch was sent cannot be paid by it. A return that deducts nothing pays none, so
        // an invoice held or left out since never keeps the batch from being closed (BR-SAL-048).
        if (rows.isNotEmpty()) {
            val current = due.compute(month, null).sales.associateBy { it.saleId }
            lines.map { it.saleId }.distinct().forEach { saleId ->
                val sale = current[saleId]
                if (sale == null || sale.wholeHolds.isNotEmpty()) {
                    throw ApiException(
                        SalErrorCode.SAL_STORE_CREDIT_INVOICE_CHANGED,
                        mapOf("sale" to (sale?.number ?: lines.first { it.saleId == saleId }.saleNumber)),
                    )
                }
            }
        }
        val tenant = TenantContext.require()
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql("DELETE FROM store_credit_return_row WHERE tenant_id = :t AND batch_id = :b")
            .param("t", tenant)
            .param("b", id)
            .update()
        rows.forEach { (customer, groceries, souvenirs) ->
            jdbc
                .sql(
                    "INSERT INTO store_credit_return_row (tenant_id, batch_id, customer_id, groceries, souvenirs, created_at, " +
                        "created_by) " +
                        "VALUES (:t, :b, :c, :g, :s, :now, :user)",
                ).param("t", tenant)
                .param("b", id)
                .param("c", customer)
                .param("g", groceries)
                .param("s", souvenirs)
                .param("now", now)
                .param("user", session.userId)
                .update()
        }
        bump(id, expectedVersion, session, now)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "store_credit_batch.return",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("month" to month.toString(), "rows" to rows.size, "total" to rows.sumOf { it.second + it.third }),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    private fun returnInvalid(
        row: Int,
        sap: String?,
        group: String?,
        reason: String,
    ) = ApiException(
        SalErrorCode.SAL_STORE_CREDIT_RETURN_INVALID,
        buildMap {
            put("row", row)
            if (sap != null) put("sap", sap)
            if (group != null) put("group", group)
            put("reason", reason)
        },
    )

    // ---- UC-SAL-056 ---------------------------------------------------------------------------------------------------------------

    /**
     * Applies the return: the batch claims the reference once, one receipt per associate (in customer-code order), then APLICADA.
     * A return that deducts nothing has no deposit and closes the batch instead (A6).
     */
    @Transactional
    fun apply(
        id: UUID,
        expectedVersion: Long,
        command: ApplyCommand,
        session: CurrentSession,
    ): StoreCreditBatchResponse {
        val batch = find(id, lock = true) ?: throw notFound()
        if (batch.status != StoreCreditBatchStatus.EMITIDA) {
            throw ApiException(SalErrorCode.SAL_STORE_CREDIT_STATUS_INVALID, mapOf("status" to batch.status.name)) // E2
        }
        if (batch.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to batch.version))
        if (batch.emittedBy == session.userId) throw ApiException(SalErrorCode.SAL_STORE_CREDIT_EMITTER_NOT_APPLY) // E3, R-36
        val month = YearMonth.from(batch.month)
        val returned = returnRows(id)
        val fileTotal = returned.values.sumOf { it.first + it.second }
        if (command.received != fileTotal) {
            // E4
            throw ApiException(SalErrorCode.SAL_STORE_CREDIT_TOTAL_MISMATCH, mapOf("file" to fileTotal, "received" to command.received))
        }
        // The controller gives a deposit for every amount received above 0, and none for a confirmed 0.
        val deposit = command.deposit ?: return closeWithoutDeductions(batch, session)
        val lines = lines(id)
        // BR-SAL-047: an invoice held since the return was loaded (an outside receipt, a credit note) is not paid by it.
        val current = due.compute(month, null).sales.associateBy { it.saleId }
        lines.map { it.saleId }.distinct().forEach { saleId ->
            val sale = current[saleId]
            if (sale == null || sale.wholeHolds.isNotEmpty()) {
                val number = sale?.number ?: lines.first { it.saleId == saleId }.saleNumber
                throw ApiException(SalErrorCode.SAL_STORE_CREDIT_INVOICE_CHANGED, mapOf("sale" to number))
            }
        }
        val min = maxOf(month.atDay(1), lines.maxOf { it.saleDate })
        val max = BusinessDate.today(clock)
        if (deposit.payDate.isBefore(min) || deposit.payDate.isAfter(max)) {
            throw ApiException(
                SalErrorCode.SAL_STORE_CREDIT_PAY_DATE_INVALID,
                mapOf("min" to min.toString(), "max" to max.toString()),
            ) // E5
        }
        val allocation = allocate(lines, returned)
        val tenant = TenantContext.require()
        val now = clock.instant().toSqlTimestamp()
        val byCustomer = lines.filter { (allocation[it.lineNo] ?: 0L) > 0 }.groupBy { it.customerId }
        val order = byCustomer.keys.sortedBy { customer -> lines.first { it.customerId == customer }.customerCode }
        for (customer in order) {
            val own = byCustomer.getValue(customer)
            val sales = own.groupBy { it.saleId }.toSortedMap()
            for (chunk in sales.entries.chunked(MAX_RECEIPT_SALES)) {
                val applications =
                    chunk.map { (saleId, saleLines) ->
                        ApplicationCommand(saleId, saleLines.sumOf { allocation.getValue(it.lineNo) })
                    }
                val receipt =
                    receipts.recordForBatch(
                        ReceiptCommand(
                            customerId = customer,
                            receiptDate = deposit.payDate,
                            form = ReceiptForm.TRANSFERENCIA,
                            bankAccountId = deposit.bankAccountId,
                            reference = deposit.reference,
                            amount = applications.sumOf { it.amount },
                            notes = "Planilla de descuentos $month",
                            applications = applications,
                        ),
                        id,
                        session,
                    )
                chunk.flatMap { it.value }.forEach { line ->
                    jdbc
                        .sql(
                            "INSERT INTO store_credit_application (tenant_id, batch_id, line_no, receipt_id, amount, created_at, " +
                                "created_by) " +
                                "VALUES (:t, :b, :line, :r, :amount, :now, :user)",
                        ).param("t", tenant)
                        .param("b", id)
                        .param("line", line.lineNo)
                        .param("r", receipt.id)
                        .param("amount", allocation.getValue(line.lineNo))
                        .param("now", now)
                        .param("user", session.userId)
                        .update()
                }
            }
        }
        // BR-TRE-018: the batch claims RR.HH.'s one reference; its receipts claim none.
        bankReferences.claim(
            deposit.bankAccountId,
            VoucherKind.TRANSFERENCIA,
            deposit.reference,
            DocumentRef(DocumentType.STORE_CREDIT_BATCH, id),
            session.userId,
        )
        val updated =
            jdbc
                .sql(
                    "UPDATE store_credit_batch SET status = 'APLICADA', reference = :reference, pay_date = :payDate, " +
                        "bank_account_id = :bank, received = :received, applied_by = :user, applied_at = :now, updated_at = :now, " +
                        "updated_by = :user, version = version + 1 WHERE tenant_id = :t AND id = :id AND version = :version",
                ).param("reference", deposit.reference)
                .param("payDate", deposit.payDate)
                .param("bank", deposit.bankAccountId)
                .param("received", command.received)
                .param("user", session.userId)
                .param("now", now)
                .param("t", tenant)
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        if (updated != 1) throw ApiException(GenericErrorCode.VERSION_CONFLICT)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "store_credit_batch.apply",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "month" to month.toString(),
                        "reference" to deposit.reference,
                        "payDate" to deposit.payDate.toString(),
                        "received" to command.received,
                        "receipts" to order.size,
                    ),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    /**
     * UC-SAL-056 A6 (BR-SAL-048, V344:zero-return): RR.HH. deducted nothing. The batch is APLICADA with 0 received: no receipt,
     * claim, entry or number, so every line stays due for the next batch. The caller holds the batch's lock and has checked its
     * status, version, emitter and total.
     */
    private fun closeWithoutDeductions(
        batch: BatchRow,
        session: CurrentSession,
    ): StoreCreditBatchResponse {
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE store_credit_batch SET status = 'APLICADA', received = 0, applied_by = :user, applied_at = :now, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :t AND id = :id AND version = :version",
                ).param("user", session.userId)
                .param("now", now)
                .param("t", TenantContext.require())
                .param("id", batch.id)
                .param("version", batch.version)
                .update()
        if (updated != 1) throw ApiException(GenericErrorCode.VERSION_CONFLICT)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "store_credit_batch.apply",
                entityType = ENTITY,
                entityId = batch.id,
                after =
                    mapOf(
                        "month" to YearMonth.from(batch.month).toString(),
                        "received" to 0L,
                        "receipts" to 0,
                        "sent" to batch.total,
                        "closedWithoutDeductions" to true,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return detail(checkNotNull(find(batch.id, lock = false)))
    }

    // ---- reads ----------------------------------------------------------------------------------------------------------------------

    private class BatchRow(
        val id: UUID,
        val month: LocalDate,
        val status: StoreCreditBatchStatus,
        val total: Long,
        val lineCount: Int,
        val associateCount: Int,
        val emittedBy: UUID,
        val emittedAt: Instant,
        val reference: String?,
        val payDate: LocalDate?,
        val bankAccountId: UUID?,
        val received: Long?,
        val appliedBy: UUID?,
        val appliedAt: Instant?,
        val version: Long,
    )

    private class LineRow(
        val lineNo: Int,
        val saleId: UUID,
        val saleNumber: String,
        val saleDate: LocalDate,
        val customerId: UUID,
        val customerCode: String,
        val employeeCode: String?,
        val legalName: String,
        val group: String,
        val instalment: Int,
        val of: Int,
        val dueMonth: LocalDate,
        val scheduled: Long,
        val amount: Long,
    )

    private fun find(
        id: UUID,
        lock: Boolean,
    ): BatchRow? =
        jdbc
            .sql(
                "SELECT * FROM store_credit_batch WHERE tenant_id = :t AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "",
            ).param("t", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                BatchRow(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("month", LocalDate::class.java),
                    StoreCreditBatchStatus.valueOf(rs.getString("status")),
                    rs.getLong("total"),
                    rs.getInt("line_count"),
                    rs.getInt("associate_count"),
                    rs.getObject("emitted_by", UUID::class.java),
                    rs.getTimestamp("emitted_at").toInstant(),
                    rs.getString("reference"),
                    rs.getObject("pay_date", LocalDate::class.java),
                    rs.getObject("bank_account_id", UUID::class.java),
                    (rs.getObject("received") as Number?)?.toLong(),
                    rs.getObject("applied_by", UUID::class.java),
                    rs.getTimestamp("applied_at")?.toInstant(),
                    rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    /** The batch's lines in customer-code, due and line order (the allocation's order). */
    private fun lines(id: UUID): List<LineRow> =
        jdbc
            .sql(
                "SELECT l.line_no, l.sale_id, s.number, s.sale_date, l.customer_id, c.code, c.employee_code, c.legal_name, l.grp, " +
                    "l.instalment, l.of_instalments, l.due_month, l.scheduled, l.amount FROM store_credit_batch_line l " +
                    "JOIN sale s ON s.tenant_id = l.tenant_id AND s.id = l.sale_id " +
                    "JOIN customer c ON c.tenant_id = l.tenant_id AND c.id = l.customer_id " +
                    "WHERE l.tenant_id = :t AND l.batch_id = :b ORDER BY c.code, l.customer_id, l.due_month, l.line_no",
            ).param("t", TenantContext.require())
            .param("b", id)
            .query { rs, _ ->
                LineRow(
                    rs.getInt("line_no"),
                    rs.getObject("sale_id", UUID::class.java),
                    rs.getString("number"),
                    rs.getObject("sale_date", LocalDate::class.java),
                    rs.getObject("customer_id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("employee_code"),
                    rs.getString("legal_name"),
                    rs.getString("grp"),
                    rs.getInt("instalment"),
                    rs.getInt("of_instalments"),
                    rs.getObject("due_month", LocalDate::class.java),
                    rs.getLong("scheduled"),
                    rs.getLong("amount"),
                )
            }.list()

    /** The loaded return: per associate (groceries, souvenirs). */
    private fun returnRows(id: UUID): Map<UUID, Pair<Long, Long>> =
        jdbc
            .sql(
                "SELECT customer_id, groceries, souvenirs FROM store_credit_return_row WHERE tenant_id = :t AND batch_id = :b " +
                    "ORDER BY customer_id",
            ).param("t", TenantContext.require())
            .param("b", id)
            .query { rs, _ -> rs.getObject("customer_id", UUID::class.java) to (rs.getLong("groceries") to rs.getLong("souvenirs")) }
            .list()
            .toMap()

    /** What each line receives from the return: each group's amount oldest first (the lines' order), never above the line. */
    private fun allocate(
        lines: List<LineRow>,
        returned: Map<UUID, Pair<Long, Long>>,
    ): Map<Int, Long> {
        val out = mutableMapOf<Int, Long>()
        lines.groupBy { it.customerId }.forEach { (customer, own) ->
            val (groceries, souvenirs) = returned[customer] ?: return@forEach
            for ((group, amount) in listOf(StoreCreditPlanMath.AB to groceries, StoreCreditPlanMath.SO to souvenirs)) {
                var left = amount
                own.filter { it.group == group }.forEach { line ->
                    val take = minOf(left, line.amount)
                    left -= take
                    if (take > 0) out[line.lineNo] = take
                }
            }
        }
        return out
    }

    private fun detail(batch: BatchRow): StoreCreditBatchResponse {
        val lines = lines(batch.id)
        val returned = returnRows(batch.id)
        val tenant = TenantContext.require()
        val actual =
            jdbc
                .sql(
                    "SELECT a.line_no, sum(a.amount) AS amount FROM store_credit_application a WHERE a.tenant_id = :t " +
                        "AND a.batch_id = :b " +
                        "GROUP BY a.line_no ORDER BY a.line_no",
                ).param("t", tenant)
                .param("b", batch.id)
                .query { rs, _ -> rs.getInt("line_no") to rs.getLong("amount") }
                .list()
                .toMap()
        val planned = if (batch.status == StoreCreditBatchStatus.APLICADA) actual else allocate(lines, returned)
        // A return that deducts nothing is stored as no row: a batch closed at zero still says what it was answered (A6).
        val answered = returned.isNotEmpty() || (batch.status == StoreCreditBatchStatus.APLICADA && batch.received == 0L)
        val associates =
            lines.groupBy { it.customerId }.map { (customer, own) ->
                val first = own.first()
                val ret = returned[customer]
                val sentAb = own.filter { it.group == StoreCreditPlanMath.AB }.sumOf { it.amount }
                val sentSo = own.filter { it.group == StoreCreditPlanMath.SO }.sumOf { it.amount }
                StoreCreditBatchAssociateDetail(
                    customerId = customer,
                    customerCode = first.customerCode,
                    employeeCode = first.employeeCode,
                    legalName = first.legalName,
                    sentGroceries = sentAb,
                    sentSouvenirs = sentSo,
                    returnedGroceries = ret?.first,
                    returnedSouvenirs = ret?.second,
                    shortfall = if (!answered) null else sentAb + sentSo - (ret?.let { it.first + it.second } ?: 0L),
                    lines =
                        own.map {
                            StoreCreditBatchLineView(
                                lineNo = it.lineNo,
                                saleId = it.saleId,
                                saleNumber = it.saleNumber,
                                group = it.group,
                                instalment = it.instalment,
                                ofInstalments = it.of,
                                dueMonth = YearMonth.from(it.dueMonth).toString(),
                                scheduled = it.scheduled,
                                amount = it.amount,
                                allocated = planned[it.lineNo] ?: 0L,
                            )
                        },
                )
            }
        val receiptViews =
            jdbc
                .sql(
                    "SELECT r.id, r.number, r.customer_id, r.amount, r.status FROM receipt r WHERE r.tenant_id = :t AND " +
                        "r.store_credit_batch_id = :b ORDER BY r.number, r.id",
                ).param("t", tenant)
                .param("b", batch.id)
                .query { rs, _ ->
                    StoreCreditBatchReceiptView(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        rs.getObject("customer_id", UUID::class.java),
                        rs.getLong("amount"),
                        rs.getString("status"),
                    )
                }.list()
        return StoreCreditBatchResponse(
            id = batch.id,
            month = YearMonth.from(batch.month).toString(),
            status = batch.status,
            total = batch.total,
            lineCount = batch.lineCount,
            associateCount = batch.associateCount,
            emittedBy = batch.emittedBy,
            emittedAt = batch.emittedAt,
            reference = batch.reference,
            payDate = batch.payDate,
            bankAccountId = batch.bankAccountId,
            received = batch.received,
            appliedBy = batch.appliedBy,
            appliedAt = batch.appliedAt,
            version = batch.version,
            returnTotal = if (!answered) null else returned.values.sumOf { it.first + it.second },
            associates = associates,
            receipts = receiptViews,
        )
    }

    private fun batchRef(month: YearMonth): StoreCreditBatchRef? =
        jdbc
            .sql("SELECT id, status FROM store_credit_batch WHERE tenant_id = :t AND month = :m")
            .param("t", TenantContext.require())
            .param("m", month.atDay(1))
            .query {
                rs,
                _,
                ->
                StoreCreditBatchRef(rs.getObject("id", UUID::class.java), StoreCreditBatchStatus.valueOf(rs.getString("status")))
            }.optional()
            .orElse(null)

    private fun lastMonth(): YearMonth? =
        jdbc
            .sql("SELECT max(month) FROM store_credit_batch WHERE tenant_id = :t")
            .param("t", TenantContext.require())
            .query { rs, _ -> rs.getObject(1, LocalDate::class.java)?.let { YearMonth.from(it) } }
            .optional()
            .orElse(null)

    private fun bump(
        id: UUID,
        version: Long,
        session: CurrentSession,
        now: java.time.OffsetDateTime,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE store_credit_batch SET updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :t AND id = :id AND version = :version",
                ).param("now", now)
                .param("user", session.userId)
                .param("t", TenantContext.require())
                .param("id", id)
                .param("version", version)
                .update()
        if (updated != 1) throw ApiException(GenericErrorCode.VERSION_CONFLICT)
    }

    fun currentMonth(): YearMonth = YearMonth.from(BusinessDate.today(clock))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val ENTITY = "STORE_CREDIT_BATCH"

        /** `receipt_application_count_ck`: a receipt applies to at most 50 documents; a larger associate gets one receipt per 50 sales. */
        const val MAX_RECEIPT_SALES = 50
    }
}
