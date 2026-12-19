package com.bbacore.reporting.fin

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.security.CurrentSession
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * The CSV of each report (UseCase-FIN.md, "Common to every report"). The headers and the fixed labels are Spanish: these are files the
 * server makes for a person, the one place where the API writes text (`backend/CLAUDE.md`, the open point on server-produced documents).
 * Every download is audited as `report.export`, in the transaction that read the data.
 */
@Service
internal class ReportExports(
    private val statements: StatementService,
    private val books: BookService,
    private val ledgerBook: GeneralLedgerBookService,
    private val audit: AuditWriter,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun trialBalance(
        from: LocalDate,
        to: LocalDate,
        level: Int,
        session: CurrentSession,
        filter: DimensionFilter = DimensionFilter.NONE,
        allAccounts: Boolean = false,
    ): Csv {
        val report = statements.trialBalance(from, to, level, filter, allAccounts)
        val csv =
            Csv().row(
                "Código",
                "Cuenta",
                "Inicial deudor",
                "Inicial acreedor",
                "Debe",
                "Haber",
                "Cierre deudor",
                "Cierre acreedor",
                "Final deudor",
                "Final acreedor",
            )
        report.rows.forEach {
            csv.row(
                it.code,
                it.name,
                m(it.openingDebit),
                m(it.openingCredit),
                m(it.debit),
                m(it.credit),
                m(it.closingEntryDebit),
                m(it.closingEntryCredit),
                m(it.closingDebit),
                m(it.closingCredit),
            )
        }
        report.priorYearsResult.let {
            csv.row(
                "",
                PRIOR_YEARS,
                m(it.openingDebit),
                m(it.openingCredit),
                m(0),
                m(0),
                m(0),
                m(0),
                m(it.closingDebit),
                m(it.closingCredit),
            )
        }
        report.totals.let {
            csv.row(
                "",
                "Totales",
                m(it.openingDebit),
                m(it.openingCredit),
                m(it.debit),
                m(it.credit),
                m(it.closingEntryDebit),
                m(it.closingEntryCredit),
                m(it.closingDebit),
                m(it.closingCredit),
            )
        }
        exported(
            "trial-balance",
            session,
            "from" to from.toString(),
            "to" to to.toString(),
            "level" to level,
            "accounts" to if (allAccounts) ALL else null,
            *filterParameters(filter),
        )
        return csv
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun journalBook(
        from: LocalDate,
        to: LocalDate,
        session: CurrentSession,
        filter: DimensionFilter = DimensionFilter.NONE,
    ): Csv {
        val csv =
            Csv().row(
                "Número",
                "Fecha",
                "Concepto",
                "Referencia",
                "Estado",
                "Línea",
                "Código",
                "Cuenta",
                "Descripción",
                "Debe",
                "Haber",
            )
        books.journalBookLines(from, to, filter).forEach {
            csv.row(
                it.number,
                it.date.toString(),
                it.concept,
                it.reference,
                STATUS[it.status] ?: it.status,
                it.line.lineNo,
                it.line.accountCode,
                it.line.accountName,
                it.line.description,
                m(it.line.debit),
                m(it.line.credit),
            )
        }
        exported("journal-book", session, "from" to from.toString(), "to" to to.toString(), *filterParameters(filter))
        return csv
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun generalLedger(
        accountId: UUID,
        from: LocalDate,
        to: LocalDate,
        session: CurrentSession,
        filter: DimensionFilter = DimensionFilter.NONE,
    ): Csv {
        val report = books.generalLedger(accountId, from, to, cursor = null, size = null, filter = filter)
        val csv =
            Csv()
                .row(
                    "Cuenta",
                    report.account.code,
                    report.account.name,
                ).row("Fecha", "Partida", "Descripción", "Sucursal", "Línea de negocio", "Debe", "Haber", "Saldo")
        csv.row(from.toString(), "", "Saldo anterior", "", "", m(0), m(0), m(report.opening))
        report.items.forEach {
            csv.row(
                it.date.toString(),
                it.number,
                it.description,
                it.branch.label(),
                it.businessLine.label(),
                m(it.debit),
                m(it.credit),
                m(it.balance),
            )
        }
        csv.row(to.toString(), "", "Totales", "", "", m(report.totals.debit), m(report.totals.credit), m(report.totals.closing))
        exported(
            "general-ledger",
            session,
            "accountId" to accountId.toString(),
            "from" to from.toString(),
            "to" to to.toString(),
            *filterParameters(filter),
        )
        return csv
    }

    /** A ledger line's dimension as "code · name", or "Sin asignar" (BR-FIN-016). */
    private fun LedgerDimension?.label(): String = this?.let { "${it.code} · ${it.name}" } ?: UNASSIGNED

    /** The filter's ids for the audit event of an export: only those given. */
    private fun filterParameters(filter: DimensionFilter): Array<Pair<String, Any?>> =
        listOf<Pair<String, Any?>>(
            "regionId" to filter.regionId,
            "branchId" to filter.branchId,
            "costCenterId" to filter.costCenterId,
            "businessLineId" to filter.businessLineId,
        ).filter { it.second != null }
            .map { it.first to it.second.toString() }
            .toTypedArray()

    /** UC-FIN-010 A4: account by account, its opening row, its lines with their balance and its totals row. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun generalLedgerBook(
        from: LocalDate,
        to: LocalDate,
        accountFrom: String?,
        accountTo: String?,
        session: CurrentSession,
        filter: DimensionFilter = DimensionFilter.NONE,
        allAccounts: Boolean = false,
    ): Csv {
        val csv = Csv().row("Código", "Cuenta", "Fecha", "Partida", "Descripción", "Sucursal", "Línea de negocio", "Debe", "Haber", "Saldo")
        ledgerBook.all(from, to, accountFrom, accountTo, filter, allAccounts).forEach { block ->
            val account = block.account
            if (block.idle) {
                // BR-FIN-011: an account with nothing in the range is one row, its zero opening being its closing.
                csv.row(account.code, account.name, from.toString(), "", "Sin movimiento", "", "", m(0), m(0), m(block.opening))
                return@forEach
            }
            csv.row(account.code, account.name, from.toString(), "", "Saldo anterior", "", "", m(0), m(0), m(block.opening))
            block.lines.forEach {
                csv.row(
                    account.code,
                    account.name,
                    it.date.toString(),
                    it.number,
                    it.description,
                    it.branch.label(),
                    it.businessLine.label(),
                    m(it.debit),
                    m(it.credit),
                    m(it.balance),
                )
            }
            block.totals?.let {
                csv.row(account.code, account.name, to.toString(), "", "Totales", "", "", m(it.debit), m(it.credit), m(it.closing))
            }
        }
        exported(
            "general-ledger-book",
            session,
            "from" to from.toString(),
            "to" to to.toString(),
            "accountFrom" to accountFrom,
            "accountTo" to accountTo,
            "accounts" to if (allAccounts) ALL else null,
            *filterParameters(filter),
        )
        return csv
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun incomeStatement(
        from: YearMonth,
        to: YearMonth,
        compare: Pair<YearMonth, YearMonth>?,
        session: CurrentSession,
        filter: DimensionFilter = DimensionFilter.NONE,
    ): Csv {
        val report = statements.incomeStatement(from, to, compare, filter)
        val with = compare != null
        val csv = Csv().row(*header(with, "Sección", "Código", "Cuenta", "Importe"))
        report.sections.forEach { section ->
            csv.row(*cells(with, section.compare, SECTIONS[section.key] ?: section.key, "", "", m(section.amount)))
            // BR-FIN-017's named rows come first, as on the screen, then the section's accounts.
            section.groups.orEmpty().forEach { csv.row(*cells(with, it.compare, "", "", GROUPS[it.key] ?: it.key, m(it.amount))) }
            section.rows.forEach { csv.row(*cells(with, it.compare, "", it.code, it.name, m(it.amount))) }
        }
        // BR-FIN-019: the posting accounts under 612 with movement, after the sections; no comparative column on them.
        report.operatingExpenseAccounts.forEach { csv.row(*cells(with, null, OPERATING_ACCOUNTS, it.code, it.name, m(it.amount))) }
        val parameters =
            filterParameters(filter).toList() +
                listOf("from" to from.toString(), "to" to to.toString()) +
                if (compare ==
                    null
                ) {
                    emptyList()
                } else {
                    listOf("compareFrom" to compare.first.toString(), "compareTo" to compare.second.toString())
                }
        exported("income-statement", session, *parameters.toTypedArray())
        return csv
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun balanceSheet(
        asOf: YearMonth,
        level: Int,
        compareAsOf: YearMonth?,
        session: CurrentSession,
        filter: DimensionFilter = DimensionFilter.NONE,
    ): Csv {
        val report = statements.balanceSheet(asOf, level, compareAsOf, filter)
        val with = compareAsOf != null
        val other = report.comparative
        val csv = Csv().row(*header(with, "Grupo", "Código", "Cuenta", "Importe"))
        report.groups.forEach { group ->
            csv.row(*cells(with, group.compare, SECTIONS[group.key] ?: group.key, "", "", m(group.amount)))
            group.rows.forEach { csv.row(*cells(with, it.compare, "", it.code, it.name, m(it.amount))) }
        }
        csv.row(*cells(with, other?.yearResult, "Resultado del ejercicio", "", "", m(report.yearResult)))
        csv.row(*cells(with, other?.priorYearsResult, PRIOR_YEARS, "", "", m(report.priorYearsResult)))
        csv.row(*cells(with, other?.totalAssets, "Total activo", "", "", m(report.totalAssets)))
        csv.row(*cells(with, other?.totalLiabilitiesAndEquity, "Total pasivo y patrimonio", "", "", m(report.totalLiabilitiesAndEquity)))
        csv.row(*cells(with, other?.difference, "Diferencia", "", "", m(report.difference)))
        val parameters =
            listOf<Pair<String, Any?>>("asOf" to asOf.toString(), "level" to level) +
                (if (compareAsOf == null) emptyList() else listOf("compareAsOf" to compareAsOf.toString())) +
                filterParameters(filter)
        exported("balance-sheet", session, *parameters.toTypedArray())
        return csv
    }

    /** A statement's header, with the comparative's three columns when one was asked (BR-FIN-010). */
    private fun header(
        with: Boolean,
        vararg columns: String,
    ): Array<Any?> = if (with) arrayOf(*columns, "Comparativo", "Variación", "Variación %") else arrayOf(*columns)

    /**
     * A statement's row, with the comparative's three cells when one was asked: empty without data, and the percentage empty on a
     * zero base, written with two decimals (basis points over 100).
     */
    private fun cells(
        with: Boolean,
        compare: Compared?,
        vararg cells: Any?,
    ): Array<Any?> =
        if (with) {
            arrayOf(*cells, compare?.amount?.let(::m), compare?.variation?.let(::m), compare?.variationBp?.let(::m))
        } else {
            arrayOf(*cells)
        }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun equityChanges(
        from: YearMonth,
        to: YearMonth,
        session: CurrentSession,
        filter: DimensionFilter = DimensionFilter.NONE,
    ): Csv {
        val report = statements.equityChanges(from, to, filter)
        val csv = Csv().row("Concepto", "Código", "Cuenta", "Importe")
        csv.row("Patrimonio inicial", "", "", m(report.openingEquity))
        report.movements.forEach { csv.row("Movimiento", it.code, it.name, m(it.amount)) }
        csv.row("Resultado del período", "", "", m(report.periodResult))
        csv.row("Patrimonio final", "", "", m(report.closingEquity))
        exported("equity-changes", session, "from" to from.toString(), "to" to to.toString(), *filterParameters(filter))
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
        /** The `accounts` value that lists every posting account (BR-FIN-003, BR-FIN-011). */
        const val ALL = "ALL"
        const val PRIOR_YEARS = "Resultados de ejercicios anteriores"
        const val UNASSIGNED = "Sin asignar"
        const val OPERATING_ACCOUNTS = "Cuentas de gastos de operación (612)"

        /** BR-FIN-017's named rows (provisional P9). */
        val GROUPS =
            mapOf(
                "GOODS_SALES" to "Ventas de bienes y productos",
                "SERVICE_INCOME" to "Ingresos por servicios y arrendamientos",
                "OTHER_SALES" to "Otras ventas",
                "PRODUCT_COSTS" to "Costos de productos",
                "SERVICE_COSTS" to "Costos de servicios y arrendamientos",
                "OTHER_COSTS" to "Otros costos comerciales",
                "OPERATING_612" to "Gastos de operación (612)",
                "OTHER_EXPENSES" to "Otros gastos clasificados en 6",
            )
        val STATUS = mapOf("POSTED" to "Contabilizada", "VOIDED" to "Anulada")
        val SECTIONS =
            mapOf(
                "GROSS_SALES" to "Ventas brutas",
                "SALES_DISCOUNTS" to "Descuentos y devoluciones sobre ventas",
                "NET_SALES" to "Ventas netas",
                "COST_OF_SALES" to "Costo de ventas",
                "GROSS_PROFIT" to "Utilidad bruta",
                "OPERATING_EXPENSES" to "Gastos de operación",
                "OPERATING_RESULT" to "Resultado de operación",
                "OTHER_INCOME" to "Otros ingresos",
                "FINANCIAL_INCOME" to "Productos financieros",
                "FINANCIAL_EXPENSES" to "Gastos financieros",
                "RESULT_BEFORE_TAX" to "Resultado antes de ISR",
                "CURRENT_ASSETS" to "Activo corriente",
                "NON_CURRENT_ASSETS" to "Activo no corriente",
                "CURRENT_LIABILITIES" to "Pasivo corriente",
                "NON_CURRENT_LIABILITIES" to "Pasivo no corriente",
                "EQUITY" to "Patrimonio",
            )
    }
}
