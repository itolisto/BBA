package com.bbacore.reporting.fin

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.treasury.api.CashFlowActivity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** The CSV of UC-FIN-011 (A1) and UC-FIN-012 (A1); Spanish headers and labels like the other reports', each download audited. */
@Service
internal class CashFlowExports(
    private val cashFlow: CashFlowService,
    private val audit: AuditWriter,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun statement(
        year: Int,
        fromMonth: Int,
        toMonth: Int,
        session: CurrentSession,
    ): Csv {
        val report = cashFlow.statement(year, fromMonth, toMonth)
        val csv =
            Csv()
                .row("Estado de flujo de efectivo (método directo) · PRELIMINAR")
                .row("Mes", "Línea", "Actividad", "Rubro", "Entradas", "Salidas", "Neto")
        report.months.forEach { month ->
            val label = "%d-%02d".format(report.year, month.month)
            csv.row(label, "Saldo inicial", "", "", "", "", Csv.money(month.opening))
            month.activities.forEach { activity ->
                activity.rubros.forEach {
                    csv.row(
                        label,
                        "Rubro",
                        ACTIVITIES.getValue(activity.activity),
                        it.name,
                        m(it.inflow),
                        m(it.outflow),
                        m(it.net),
                    )
                }
                csv.row(
                    label,
                    "Total de la actividad",
                    ACTIVITIES.getValue(activity.activity),
                    "",
                    m(activity.inflow),
                    m(activity.outflow),
                    m(activity.net),
                )
            }
            csv.row(label, "Sin clasificar", "", "", m(month.unclassified.inflow), m(month.unclassified.outflow), m(month.unclassified.net))
            csv.row(
                label,
                "Saldos de apertura",
                "",
                "",
                m(month.openingEntries.inflow),
                m(month.openingEntries.outflow),
                m(month.openingEntries.net),
            )
            csv.row(label, "Variación neta", "", "", "", "", Csv.money(month.netChange))
            csv.row(label, "Saldo final", "", "", "", "", Csv.money(month.closing))
        }
        exported("cash-flow", session, "year" to year, "fromMonth" to fromMonth, "toMonth" to toMonth)
        return csv
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun lines(
        year: Int,
        month: Int,
        bucket: CashFlowBucket,
        session: CurrentSession,
    ): Csv {
        val entries = cashFlow.allLines(year, month, bucket)
        val csv = Csv().row("Fecha", "Partida", "Concepto", "Monto de caja", "Código", "Cuenta", "Rubro", "Entrada", "Salida")
        entries.forEach { entry ->
            entry.counterparts.forEach {
                csv.row(
                    entry.date.toString(),
                    entry.number,
                    entry.concept,
                    Csv.money(entry.cashAmount),
                    it.code,
                    it.name,
                    it.rubro?.name ?: "",
                    m(it.inflow),
                    m(it.outflow),
                )
            }
        }
        exported(
            "cash-flow-lines",
            session,
            "year" to year,
            "month" to month,
            "bucket" to bucket.name,
            "rubroId" to bucket.rubroId?.toString(),
            "direction" to bucket.direction,
        )
        return csv
    }

    private fun m(cents: Long) = Csv.money(cents)

    private fun exported(
        report: String,
        session: CurrentSession,
        vararg parameters: Pair<String, Any?>,
    ) {
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after = mapOf("report" to report, "format" to "csv") + parameters,
            ),
        )
    }

    private companion object {
        val ACTIVITIES =
            mapOf(
                CashFlowActivity.OPERACION to "Operación",
                CashFlowActivity.INVERSION to "Inversión",
                CashFlowActivity.FINANCIAMIENTO to "Financiamiento",
            )
    }
}
