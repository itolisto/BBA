package com.bbacore.sales.sal

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.platform.api.xlsx.MoneyCell
import com.bbacore.platform.api.xlsx.XlsxSheet
import com.bbacore.platform.api.xlsx.XlsxWriter
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** UC-SAL-057's answer: the plan as it stands after the hold was lifted. */
internal data class StoreCreditReconcileResponse(
    val saleId: UUID,
    val saleNumber: String,
    val kind: String,
    val planVersion: Long,
    val instalments: Int?,
    val groceriesOutside: Long?,
    val souvenirsOutside: Long?,
)

/**
 * UC-SAL-057 (BR-SAL-047), UC-SAL-058 and UC-SAL-059 (BR-SAL-049): reconcile a held invoice and read an associate's ledger. Plain SQL
 * under the caller's transaction; the plan row is locked before anything is changed.
 */
@Service
internal class StoreCreditLedgerService(
    private val jdbc: JdbcClient,
    private val due: StoreCreditDue,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    // ---- UC-SAL-057 ---------------------------------------------------------------------------------------------------------------

    @Transactional
    fun reconcile(
        saleId: UUID,
        expectedVersion: Long,
        command: ReconcileCommand,
        session: CurrentSession,
    ): StoreCreditReconcileResponse {
        val tenant = TenantContext.require()
        val plan =
            jdbc
                .sql(
                    "SELECT q.customer_id, q.version, q.groceries, q.souvenirs, s.number FROM sale_store_credit q " +
                        "JOIN sale s ON s.tenant_id = q.tenant_id AND s.id = q.sale_id " +
                        "WHERE q.tenant_id = :t AND q.sale_id = :sale FOR UPDATE OF q",
                ).param("t", tenant)
                .param("sale", saleId)
                .query { rs, _ ->
                    arrayOf<Any>(
                        rs.getObject("customer_id", UUID::class.java),
                        rs.getLong("version"),
                        rs.getLong("groceries"),
                        rs.getLong("souvenirs"),
                        rs.getString("number"),
                    )
                }.optional()
                .orElse(null) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val customerId = plan[0] as UUID
        val version = plan[1] as Long
        val groceries = plan[2] as Long
        val souvenirs = plan[3] as Long
        val number = plan[4] as String
        if (version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to version))
        val sale =
            due.compute(YearMonth.from(BusinessDate.today(clock)), customerId).sales.firstOrNull { it.saleId == saleId }
                ?: throw holdInvalid("NOT_HELD") // E3: voided, uncertified, recovered by payroll or not yet falling due
        val outsideKind = command.kind == OUTSIDE_PAYMENT || command.kind == CHANGED
        if (outsideKind) {
            if (sale.wholeHolds.any { !it.liftable }) throw holdInvalid("NOT_LIFTABLE")
            if (sale.wholeHolds.isEmpty()) throw holdInvalid("NOT_HELD")
            val ab = command.groceriesOutside
            val so = command.souvenirsOutside
            if (ab == null || so == null || ab !in 0..groceries || so !in 0..souvenirs || command.instalments != null) {
                throw holdInvalid("AMOUNTS")
            }
            // An outside payment's split adds to what was collected outside the batches; a changed invoice's at most to it.
            val declared = ab + so
            if (if (command.kind == OUTSIDE_PAYMENT) declared != sale.outsideMax else declared > sale.outsideMax) {
                throw holdInvalid("OUTSIDE_TOTAL")
            }
        } else {
            if (sale.wholeHolds.isNotEmpty()) throw holdInvalid("WHOLE_HOLD")
            if (sale.souvenirHolds.isEmpty()) throw holdInvalid("NOT_HELD")
            val instalments = command.instalments
            if (instalments == null ||
                instalments !in 1..MAX_INSTALMENTS ||
                command.groceriesOutside != null ||
                command.souvenirsOutside != null
            ) {
                throw holdInvalid("INSTALMENTS")
            }
        }
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO sale_store_credit_reconciliation (id, tenant_id, sale_id, kind, groceries_outside, souvenirs_outside, " +
                    "instalments, fingerprint, reason, created_at, created_by) VALUES (:id, :t, :sale, :kind, :ab, :so, :n, :fp, " +
                    ":reason, :now, :user)",
            ).param("id", UuidV7.generate(clock.instant()))
            .param("t", tenant)
            .param("sale", saleId)
            .param("kind", command.kind)
            .param("ab", command.groceriesOutside)
            .param("so", command.souvenirsOutside)
            .param("n", command.instalments)
            .param("fp", sale.outsideFingerprint)
            .param("reason", command.reason)
            .param("now", now)
            .param("user", session.userId)
            .update()
        val updated =
            jdbc
                .sql(
                    "UPDATE sale_store_credit SET " + (if (!outsideKind) "instalments = :n, " else "") +
                        "updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :t AND sale_id = :sale " +
                        "AND version = :version",
                ).also { if (!outsideKind) it.param("n", command.instalments) }
                .param("now", now)
                .param("user", session.userId)
                .param("t", tenant)
                .param("sale", saleId)
                .param("version", expectedVersion)
                .update()
        if (updated != 1) throw ApiException(GenericErrorCode.VERSION_CONFLICT)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sale_store_credit.reconcile",
                entityType = "SALE_STORE_CREDIT",
                entityId = saleId,
                after =
                    mapOf(
                        "sale" to number,
                        "kind" to command.kind,
                        "groceriesOutside" to command.groceriesOutside,
                        "souvenirsOutside" to command.souvenirsOutside,
                        "instalments" to command.instalments,
                        "reason" to command.reason,
                    ),
            ),
        )
        return StoreCreditReconcileResponse(
            saleId,
            number,
            command.kind,
            expectedVersion + 1,
            command.instalments,
            command.groceriesOutside,
            command.souvenirsOutside,
        )
    }

    private fun holdInvalid(reason: String) = ApiException(SalErrorCode.SAL_STORE_CREDIT_HOLD_INVALID, mapOf("reason" to reason))

    // ---- UC-SAL-058 ---------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun ledger(
        month: YearMonth,
        customerId: UUID,
    ): StoreCreditLedgerResponse {
        val tenant = TenantContext.require()
        val customer =
            jdbc
                .sql("SELECT code, employee_code, legal_name FROM customer WHERE tenant_id = :t AND id = :id AND segment = 'SOCIO'")
                .param("t", tenant)
                .param("id", customerId)
                .query { rs, _ -> Triple(rs.getString("code"), rs.getString("employee_code"), rs.getString("legal_name")) }
                .optional()
                .orElse(null) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val sales = due.compute(month, customerId).sales
        val plans =
            sales.map { sale ->
                val purchase =
                    when {
                        sale.souvenirs <= 0 -> null
                        sale.turn == 1 -> "PRIMERA"
                        sale.turn == 2 -> "SEGUNDA"
                        sale.turn != null -> "NUMBER"
                        sale.instalments != null -> "PLAZO_ANTERIOR"
                        else -> null
                    }
                StoreCreditLedgerPlan(
                    saleId = sale.saleId,
                    saleNumber = sale.number,
                    saleDate = sale.saleDate,
                    purchase = purchase,
                    turn = sale.turn,
                    groceries = sale.groceries,
                    souvenirs = sale.souvenirs,
                    other = sale.other,
                    instalments = sale.instalments,
                    held = sale.wholeHolds + sale.souvenirHolds,
                    lines =
                        sale.schedule.map {
                            StoreCreditLedgerLine(
                                it.group,
                                it.no,
                                it.of,
                                it.month.toString(),
                                it.scheduled,
                                it.paid,
                                it.scheduled - it.paid,
                            )
                        },
                )
            }
        val payments =
            jdbc
                .sql(
                    "SELECT a.batch_id, b.month, a.receipt_id, r.number AS receipt_number, r.receipt_date, r.status, l.sale_id, " +
                        "s.number AS sale_number, l.grp, a.amount FROM store_credit_application a " +
                        "JOIN store_credit_batch_line l ON l.tenant_id = a.tenant_id AND l.batch_id = a.batch_id " +
                        "AND l.line_no = a.line_no " +
                        "JOIN store_credit_batch b ON b.tenant_id = a.tenant_id AND b.id = a.batch_id " +
                        "JOIN receipt r ON r.tenant_id = a.tenant_id AND r.id = a.receipt_id " +
                        "JOIN sale s ON s.tenant_id = l.tenant_id AND s.id = l.sale_id " +
                        "WHERE a.tenant_id = :t AND l.customer_id = :c ORDER BY b.month, r.number, s.number, l.grp, a.line_no",
                ).param("t", tenant)
                .param("c", customerId)
                .query { rs, _ ->
                    StoreCreditLedgerPayment(
                        batchId = rs.getObject("batch_id", UUID::class.java),
                        batchMonth = YearMonth.from(rs.getObject("month", LocalDate::class.java)).toString(),
                        receiptId = rs.getObject("receipt_id", UUID::class.java),
                        receiptNumber = rs.getString("receipt_number"),
                        receiptDate = rs.getObject("receipt_date", LocalDate::class.java),
                        receiptStatus = rs.getString("status"),
                        saleId = rs.getObject("sale_id", UUID::class.java),
                        saleNumber = rs.getString("sale_number"),
                        group = rs.getString("grp"),
                        amount = rs.getLong("amount"),
                    )
                }.list()

        fun total(
            group: String,
            pick: (StoreCreditLedgerLine) -> Long,
        ) = plans.sumOf { plan -> plan.lines.filter { it.group == group }.sumOf(pick) }
        val cutoff = month.toString()

        fun dueTotal(group: String) =
            plans.sumOf { plan -> plan.lines.filter { it.group == group && it.month <= cutoff }.sumOf { it.left } }
        return StoreCreditLedgerResponse(
            month = month.toString(),
            customerId = customerId,
            customerCode = customer.first,
            employeeCode = customer.second,
            legalName = customer.third,
            plans = plans,
            payments = payments,
            totals =
                StoreCreditLedgerTotals(
                    groceriesScheduled = total(StoreCreditPlanMath.AB) { it.scheduled },
                    groceriesPaid = total(StoreCreditPlanMath.AB) { it.paid },
                    groceriesDue = dueTotal(StoreCreditPlanMath.AB),
                    souvenirsScheduled = total(StoreCreditPlanMath.SO) { it.scheduled },
                    souvenirsPaid = total(StoreCreditPlanMath.SO) { it.paid },
                    souvenirsDue = dueTotal(StoreCreditPlanMath.SO),
                ),
        )
    }

    // ---- UC-SAL-059 ---------------------------------------------------------------------------------------------------------------

    /** The ledger as a workbook (sheet `CEDULA`): the plans' lines per group, then the payments applied. */
    @Transactional(readOnly = true)
    fun ledgerFile(
        month: YearMonth,
        customerId: UUID,
    ): Pair<String, ByteArray> {
        val ledger = ledger(month, customerId)
        val sheet = XlsxSheet("CEDULA")
        sheet.widths[1] = 18
        sheet.widths[2] = 16
        for (column in 3..8) sheet.widths[column] = 18
        sheet.set("A1", "Cédula analítica de descuentos por planilla")
        sheet.set("A2", "Asociado").set("B2", ledger.legalName)
        sheet.set("A3", "Código SAP").set("B3", ledger.employeeCode ?: ledger.customerCode)
        sheet.set("A4", "Hasta el mes").set("B4", ledger.month)
        var row = 6
        for ((group, title) in listOf(StoreCreditPlanMath.AB to "Abarrotes", StoreCreditPlanMath.SO to "Souvenirs")) {
            sheet.set("A$row", title)
            row++
            listOf("Factura", "Fecha de compra", "Compra", "Cuota", "Vencimiento", "Cuota programada", "Pagado", "Pendiente")
                .forEachIndexed { index, text -> sheet.set("${XlsxSheet.letters(index + 1)}$row", text) }
            row++
            for (plan in ledger.plans) {
                for (line in plan.lines.filter { it.group == group }) {
                    sheet.set("A$row", plan.saleNumber)
                    sheet.set("B$row", plan.saleDate.toString())
                    sheet.set("C$row", if (group == StoreCreditPlanMath.AB) null else plan.purchase?.let { purchaseText(it, plan.turn) })
                    sheet.set("D$row", "${line.instalment} de ${line.ofInstalments}")
                    sheet.set("E$row", line.month)
                    sheet.set("F$row", MoneyCell(line.scheduled))
                    sheet.set("G$row", MoneyCell(line.paid))
                    sheet.set("H$row", MoneyCell(line.left))
                    row++
                }
            }
            row++
        }
        sheet.set("A$row", "Pagos aplicados")
        row++
        listOf("Planilla", "Recibo", "Fecha", "Factura", "Rubro", "Importe", "Estado").forEachIndexed { index, text ->
            sheet.set("${XlsxSheet.letters(index + 1)}$row", text)
        }
        row++
        for (payment in ledger.payments) {
            sheet.set("A$row", payment.batchMonth)
            sheet.set("B$row", payment.receiptNumber)
            sheet.set("C$row", payment.receiptDate.toString())
            sheet.set("D$row", payment.saleNumber)
            sheet.set("E$row", if (payment.group == StoreCreditPlanMath.AB) "Abarrotes" else "Souvenirs")
            sheet.set("F$row", MoneyCell(payment.amount))
            sheet.set("G$row", payment.receiptStatus)
            row++
        }
        return "cedula-${ledger.employeeCode ?: ledger.customerCode}-$month.xlsx" to XlsxWriter.write(sheet)
    }

    private fun purchaseText(
        purchase: String,
        turn: Int?,
    ) = when (purchase) {
        "PRIMERA" -> "Primera"
        "SEGUNDA" -> "Segunda"
        "NUMBER" -> "${turn}ª"
        else -> "Plazo anterior"
    }

    private companion object {
        const val OUTSIDE_PAYMENT = "OUTSIDE_PAYMENT"
        const val CHANGED = "CHANGED"
        const val MAX_INSTALMENTS = 120
    }
}
