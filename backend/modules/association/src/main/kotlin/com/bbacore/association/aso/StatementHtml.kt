package com.bbacore.association.aso

import java.time.LocalDate

/**
 * UC-ASO-084 (BR-ASO-034): the statement as one self-contained HTML file in Spanish (ADR-0024: the server renders no PDF; this file is data a
 * person keeps). No script, no external resource (a policy meta forbids them), every stored text escaped, a layout that reads at 430 px.
 * The labels are the builder's own (the list's "V338's texts" could not be read: the prototype is private); flagged in UC-ASO-084.
 */
internal object StatementHtml {
    fun render(statement: StatementResponse): String {
        val out = StringBuilder()
        out.append("<!DOCTYPE html>\n<html lang=\"es-GT\">\n<head>\n<meta charset=\"utf-8\">\n")
        out.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        out.append("<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'\">\n")
        out.append("<title>Estado de cuenta individual</title>\n<style>$CSS</style>\n</head>\n<body>\n")
        out.append("<h1>${escape(statement.association)}</h1>\n")
        out.append("<h2>Saldos al ${date(statement.asOf)}</h2>\n")
        member(out, statement.member)
        totals(out, statement.totals)
        savings(out, statement.savings)
        statement.loans.forEach { loan(out, it) }
        if (statement.loans.isEmpty()) out.append("<p class=\"muted\">Sin préstamos vigentes registrados.</p>\n")
        out.append("<p class=\"muted\">Copia de solo lectura hecha por el personal de la asociación; no es un documento firmado.</p>\n")
        out.append("</body>\n</html>\n")
        return out.toString()
    }

    private fun member(
        out: StringBuilder,
        member: StatementMember,
    ) {
        out.append("<h3>Asociado</h3>\n<table class=\"kv\">\n")
        row(out, "Número", member.number)
        row(out, "Código del empleador", member.employerCode)
        row(out, "Nombre", member.name)
        member.position?.let { row(out, "Puesto", it) }
        member.area?.let { row(out, "Área", it) }
        row(out, "Estado", member.status)
        member.affiliatedOn?.let { row(out, "Afiliación", date(it)) }
        member.leftOn?.let { row(out, "Retiro", date(it)) }
        out.append("</table>\n")
    }

    private fun totals(
        out: StringBuilder,
        totals: MemberStatementTotals,
    ) {
        out.append("<h3>Resumen</h3>\n<table class=\"kv\">\n")
        row(out, "Ahorro propio", money(totals.savingsOwn))
        row(out, "Ahorro total (con aporte patronal)", money(totals.savingsTotal))
        row(out, "Capital pendiente", money(totals.loanBalance))
        row(out, "Intereses por pagar", money(totals.interestDue))
        row(out, "Mora", money(totals.arrears))
        out.append("</table>\n")
    }

    private fun savings(
        out: StringBuilder,
        savings: StatementSavings,
    ) {
        out.append("<h3>Ahorros y aporte patronal</h3>\n")
        if (savings.items.isEmpty()) {
            out.append("<p class=\"muted\">Sin movimientos registrados a la fecha.</p>\n")
            return
        }
        out.append("<table>\n<tr><th>Fecha</th><th>Número</th><th>Tipo</th><th>Referencia</th>")
        out.append(
            "<th class=\"n\">Ordinario</th><th class=\"n\">Extraordinario</th><th class=\"n\">Patronal</th><th class=\"n\">Saldo total</th></tr>\n",
        )
        savings.items.forEach {
            out.append("<tr><td>${date(it.date)}</td><td>${escape(it.number)}</td><td>${escape(SAVING_KIND[it.kind] ?: it.kind)}</td>")
            out.append(
                "<td>${escape(it.reference)}</td><td class=\"n\">${money(it.ordinary)}</td><td class=\"n\">${money(it.extraordinary)}</td>",
            )
            out.append("<td class=\"n\">${money(it.employer)}</td><td class=\"n\">${money(it.balance.total)}</td></tr>\n")
        }
        out.append("</table>\n<table class=\"kv\">\n")
        row(out, "Saldo ordinario", money(savings.balances.ordinary))
        row(out, "Saldo extraordinario", money(savings.balances.extraordinary))
        row(out, "Aporte patronal", money(savings.balances.employer))
        out.append("</table>\n")
    }

    private fun loan(
        out: StringBuilder,
        loan: StatementLoan,
    ) {
        out.append("<h3>Préstamo ${escape(loan.loanNumber)}</h3>\n<table class=\"kv\">\n")
        row(out, "Producto", PRODUCT[loan.product] ?: loan.product)
        loan.contractNumber?.let { row(out, "Contrato", it) }
        row(out, "Monto", money(loan.amount))
        row(out, "Tasa anual", percent(loan.rateBps))
        loan.termMonths?.let { row(out, "Plazo", "$it meses") }
        row(out, "Desembolso", "${date(loan.disbursement.date)} (${loan.disbursement.number})")
        loan.maturityOn?.let { row(out, "Vencimiento", date(it)) }
        row(out, "Estado a la fecha", if (loan.status == "PAGADO") "Pagado" else "Vigente")
        row(out, "Saldo", money(loan.standing.balance))
        row(out, "Intereses por pagar", money(loan.standing.interestDue))
        row(out, "Mora", money(loan.standing.arrears))
        row(out, "Cuotas tomadas", loan.standing.instalmentsTaken.toString())
        out.append("</table>\n")
        if (loan.owed.isNotEmpty()) {
            out.append(
                "<h4>Cuotas con saldo pendiente</h4>\n<table>\n<tr><th>Cuota</th><th>Vence</th><th class=\"n\">Interés</th><th class=\"n\">Capital</th></tr>\n",
            )
            loan.owed.forEach {
                out.append("<tr><td>${it.instalment}</td><td>${date(it.dueOn)}</td><td class=\"n\">${money(it.interest)}</td>")
                out.append("<td class=\"n\">${money(it.capital)}</td></tr>\n")
            }
            out.append("</table>\n")
        }
        out.append("<h4>Aplicación de pagos</h4>\n")
        if (loan.payments.isEmpty()) {
            out.append("<p class=\"muted\">Sin pagos a esta fecha.</p>\n")
        } else {
            out.append("<table>\n<tr><th>Fecha</th><th>Recibo</th><th>Tipo</th><th>Referencia</th><th class=\"n\">Monto</th>")
            out.append("<th class=\"n\">Interés</th><th class=\"n\">Capital</th><th class=\"n\">Saldo</th></tr>\n")
            loan.payments.forEach {
                out.append(
                    "<tr><td>${date(it.paidOn)}</td><td>${escape(it.number)}</td><td>${escape(PAYMENT_KIND[it.kind] ?: it.kind)}</td>",
                )
                out.append(
                    "<td>${escape(it.reference)}</td><td class=\"n\">${money(it.amount)}</td><td class=\"n\">${money(it.interest)}</td>",
                )
                out.append("<td class=\"n\">${money(it.capital)}</td><td class=\"n\">${money(it.balanceAfter)}</td></tr>\n")
            }
            out.append("</table>\n")
        }
        if (loan.nextInstalments.isNotEmpty()) {
            out.append("<h4>Próxima cuota por préstamo</h4>\n<table>\n<tr><th>Cuota</th><th>Vence</th><th class=\"n\">Interés</th>")
            out.append("<th class=\"n\">Capital</th><th class=\"n\">Cuota</th><th class=\"n\">Saldo</th></tr>\n")
            loan.nextInstalments.forEach {
                out.append("<tr><td>${it.number}</td><td>${date(it.dueOn)}</td><td class=\"n\">${money(it.interest)}</td>")
                out.append(
                    "<td class=\"n\">${money(
                        it.capital,
                    )}</td><td class=\"n\">${money(it.payment)}</td><td class=\"n\">${money(it.closing)}</td></tr>\n",
                )
            }
            out.append("</table>\n")
        }
    }

    private fun row(
        out: StringBuilder,
        label: String,
        value: String,
    ) {
        out.append("<tr><th>${escape(label)}</th><td>${escape(value)}</td></tr>\n")
    }

    /** The five characters that end a text in HTML, and the control characters (never in a stored text, but never trusted). */
    internal fun escape(text: String): String =
        buildString {
            for (c in text) {
                when {
                    c == '&' -> append("&amp;")
                    c == '<' -> append("&lt;")
                    c == '>' -> append("&gt;")
                    c == '"' -> append("&quot;")
                    c == '\'' -> append("&#39;")
                    c < ' ' && c != '\n' -> append(' ')
                    else -> append(c)
                }
            }
        }

    /** `DD/MM/YYYY`. */
    internal fun date(date: LocalDate): String = "%02d/%02d/%04d".format(date.dayOfMonth, date.monthValue, date.year)

    /** Cents as `Q1,234.56` (a negative amount `-Q1,234.56`): integer arithmetic only. */
    internal fun money(cents: Long): String {
        val abs = if (cents < 0) -cents else cents
        val whole =
            (abs / 100)
                .toString()
                .reversed()
                .chunked(3)
                .joinToString(",")
                .reversed()
        return (if (cents < 0) "-Q" else "Q") + whole + "." + (abs % 100).toString().padStart(2, '0')
    }

    /** Basis points as a percentage with two decimals. */
    private fun percent(bps: Int): String = "${bps / 100}.${(bps % 100).toString().padStart(2, '0')} %"

    private val SAVING_KIND = mapOf("PLANILLA" to "Planilla", "DEPOSITO" to "Depósito", "RETIRO" to "Retiro")
    private val PAYMENT_KIND =
        mapOf(
            "CUOTA" to "Cuota",
            "RECUPERACION" to "Recuperación de mora",
            "ABONO_CAPITAL" to "Abono a capital",
            "LOTE" to "Descuento en planilla",
        )
    private val PRODUCT =
        mapOf(
            "FINANCIAMIENTO" to "Financiamiento",
            "EXTRAFINANCIAMIENTO" to "Extrafinanciamiento",
            "BONO14" to "Bono 14",
            "AGUINALDO" to "Aguinaldo",
        )

    private const val CSS =
        "body{font-family:system-ui,sans-serif;margin:16px;max-width:900px;color:#1a1a1a}" +
            "h1{font-size:1.3rem;margin:0}h2{font-size:1.1rem;margin:4px 0 16px;font-weight:600}" +
            "h3{font-size:1rem;margin:20px 0 6px;border-bottom:1px solid #999}h4{font-size:.95rem;margin:12px 0 4px}" +
            "table{border-collapse:collapse;width:100%;font-size:.85rem;margin-bottom:8px}" +
            "th,td{border-bottom:1px solid #ddd;padding:4px 6px;text-align:left;vertical-align:top}" +
            ".n{text-align:right;font-variant-numeric:tabular-nums}table.kv th{width:45%;font-weight:600}" +
            ".muted{color:#666;font-size:.85rem}@media(max-width:480px){table{font-size:.78rem}th,td{padding:3px 4px}}"
}
