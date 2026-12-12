package com.bbacore.reporting.rep

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.reporting.fin.RepPermissions
import io.swagger.v3.oas.annotations.Hidden
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** The source of an IVA withholding the company suffered (UC-REP-026). */
internal enum class VatWithheldSource { RECEIPT, CARD_SETTLEMENT }

@Schema(description = "A sale a receipt's withholding is on (UC-REP-026)")
internal data class VatWithheldSale(
    val id: UUID,
    @field:Schema(description = "VTA-YYYY-NNNNNN") val number: String,
)

@Schema(
    description =
        "One IVA withholding the company suffered in the month (UC-REP-026, BR-SAL-035, BR-TRE-014): an agent customer's on a live " +
            "receipt's application to a sale, or a card processor's on a live settlement",
)
internal data class VatWithheldRow(
    val source: VatWithheldSource,
    @field:Schema(description = "The receipt's date, or the settlement's") val date: LocalDate,
    @field:Schema(description = "The receipt's id, or the settlement's") val documentId: UUID,
    @field:Schema(description = "The receipt's REC number, or the processor's reference of the settlement") val reference: String,
    @field:Schema(description = "The customer's legal name, or the card processor") val party: String,
    @field:Schema(description = "The customer's NIT or CUI; null for a settlement") val partyTaxId: String?,
    @field:Schema(description = "The sale the receipt's application is on; null for a settlement") val sale: VatWithheldSale?,
    @field:Schema(description = "The withholding certificate's number; null for a settlement") val certificateNumber: String?,
    @field:Schema(description = "The withholding certificate's date; null for a settlement") val certificateDate: LocalDate?,
    @field:Schema(description = "Cents") val amount: Long,
)

@Schema(description = "The month's totals by source (UC-REP-026)")
internal data class VatWithheldTotals(
    @field:Schema(description = "Cents: the receipts' withholdings") val receipts: Long,
    @field:Schema(description = "Cents: the card settlements' withholdings") val cardSettlements: Long,
    @field:Schema(description = "Cents") val total: Long,
)

@Schema(description = "UC-REP-026: the IVA withheld from the company in a month")
internal data class VatWithheldResponse(
    @field:Schema(description = "YYYY-MM") val month: String,
    val items: List<VatWithheldRow>,
    val totals: VatWithheldTotals,
)

/**
 * UC-REP-026 (slice 14f stage 4; BR-SAL-035, BR-TRE-014): the IVA withheld from the company in a month, read from sales' live
 * receipts (`CONTABILIZADO`; a voided or returned receipt freed its withholding) by their date and treasury's live card settlements
 * (`REGISTRADA`) by theirs, as the books read their documents (backend/CLAUDE.md, "Modules"). Not paged: a month holds few.
 */
@Service
internal class VatWithheldService(
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun month(month: YearMonth): VatWithheldResponse {
        val items =
            jdbc
                .sql(ROWS_SQL)
                .params(mapOf("tenant" to TenantContext.require(), "first" to month.atDay(1), "last" to month.atEndOfMonth()))
                .query { rs, _ ->
                    val saleId = rs.getObject("sale_id", UUID::class.java)
                    VatWithheldRow(
                        source = VatWithheldSource.valueOf(rs.getString("source")),
                        date = rs.getObject("date", LocalDate::class.java),
                        documentId = rs.getObject("document_id", UUID::class.java),
                        reference = rs.getString("reference"),
                        party = rs.getString("party"),
                        partyTaxId = rs.getString("party_tax_id"),
                        sale = saleId?.let { VatWithheldSale(it, rs.getString("sale_number")) },
                        certificateNumber = rs.getString("certificate_number"),
                        certificateDate = rs.getObject("certificate_date", LocalDate::class.java),
                        amount = rs.getLong("amount"),
                    )
                }.list()
        val receipts = items.filter { it.source == VatWithheldSource.RECEIPT }.sumOf { it.amount }
        val cards = items.filter { it.source == VatWithheldSource.CARD_SETTLEMENT }.sumOf { it.amount }
        return VatWithheldResponse(month.toString(), items, VatWithheldTotals(receipts, cards, receipts + cards))
    }

    private companion object {
        /**
         * By date, receipts before settlements on a day, then the reference, the document and the application's line. The receipt's
         * own `vat_withheld > 0` (the sum of its applications', `receipt_applications_agree`) reads through
         * `receipt_vat_withheld_idx`; the application's keeps only the lines that withhold.
         */
        const val ROWS_SQL =
            """
            SELECT * FROM (
              SELECT 'RECEIPT' AS source, r.receipt_date AS date, r.id AS document_id, r.number AS reference, c.legal_name AS party,
                     c.nit AS party_tax_id, s.id AS sale_id, s.number AS sale_number, a.vat_certificate_number AS certificate_number,
                     a.vat_certificate_date AS certificate_date, a.vat_withheld AS amount, a.line_no AS line_no, 1 AS source_order
                FROM receipt r
                JOIN receipt_application a ON a.tenant_id = r.tenant_id AND a.receipt_id = r.id
                JOIN sale s ON s.tenant_id = a.tenant_id AND s.id = a.sale_id
                JOIN customer c ON c.tenant_id = r.tenant_id AND c.id = r.customer_id
               WHERE r.tenant_id = :tenant AND r.receipt_date BETWEEN :first AND :last AND r.status = 'CONTABILIZADO'
                 AND r.vat_withheld > 0 AND a.vat_withheld > 0
              UNION ALL
              SELECT 'CARD_SETTLEMENT', cs.settlement_date, cs.id, cs.processor_reference, cs.processor, NULL, NULL, NULL, NULL, NULL,
                     cs.vat_withheld, 0, 2
                FROM card_settlement cs
               WHERE cs.tenant_id = :tenant AND cs.settlement_date BETWEEN :first AND :last AND cs.status = 'REGISTRADA'
                 AND cs.vat_withheld > 0
            ) w
            ORDER BY w.date, w.source_order, w.reference, w.document_id, w.line_no
            """
    }
}

/** UC-REP-026 A1 as a file, audited as `report.export` in the transaction that read it. */
@Service
internal class VatWithheldExport(
    private val report: VatWithheldService,
    private val audit: AuditWriter,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun month(
        month: YearMonth,
        session: CurrentSession,
    ): Csv {
        val answer = report.month(month)
        val csv = Csv()
        csv.row("Fecha", "Origen", "Documento", "Agente", "NIT", "Factura", "Constancia", "Fecha constancia", "IVA retenido")
        answer.items.forEach {
            csv.row(
                it.date.toString(),
                if (it.source == VatWithheldSource.RECEIPT) "Cobro" else "Liquidación de tarjeta",
                it.reference,
                it.party,
                it.partyTaxId,
                it.sale?.number,
                it.certificateNumber,
                it.certificateDate?.toString(),
                Csv.money(it.amount),
            )
        }
        val t = answer.totals
        csv.row("Total cobros", null, null, null, null, null, null, null, Csv.money(t.receipts))
        csv.row("Total liquidaciones", null, null, null, null, null, null, null, Csv.money(t.cardSettlements))
        csv.row("Total", null, null, null, null, null, null, null, Csv.money(t.total))
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after = mapOf("report" to "vat-withheld", "format" to "csv", "year" to month.year, "month" to month.monthValue),
            ),
        )
        return csv
    }
}

/** UC-REP-026. */
@RestController
@Tag(name = "REP")
internal class VatWithheldController(
    private val report: VatWithheldService,
    private val exports: VatWithheldExport,
    private val clock: Clock,
) {
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(PATH, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getVatWithheld", summary = "UC-REP-026: IVA withheld from the company in a month")
    @Parameter(
        name = RepQuery.MONTH,
        `in` = ParameterIn.QUERY,
        required = true,
        schema = Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-12"),
    )
    fun month(request: HttpServletRequest): VatWithheldResponse =
        report.month(RepQuery(request, RepQuery.MONTH).yearMonth(RepQuery.MONTH, clock))

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(PATH, produces = [Csv.MEDIA_TYPE_VALUE])
    fun monthCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val month = RepQuery(request, RepQuery.MONTH).yearMonth(RepQuery.MONTH, clock)
        return exports.month(month, session).toResponse("retenciones-iva-recibidas-$month.csv")
    }

    private companion object {
        const val PATH = "/api/v1/reports/vat-withheld"
    }
}
