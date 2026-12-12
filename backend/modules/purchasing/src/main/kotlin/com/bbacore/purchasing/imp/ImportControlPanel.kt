package com.bbacore.purchasing.imp

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.math.BigInteger
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PUR-018: the seven checks of the close, in the order the control panel shows them. A close is refused while one fails; the
 * checks run at the request and again at the approval.
 */
internal enum class ImportCheck {
    /** 1: a live document of the file waits for the authorisation of its differences or has them rejected (BR-PAY-021). */
    DOCUMENTS_WAITING,

    /** 2: an attached advance with an open balance that is not detached (BR-PUR-021). */
    ADVANCES_OPEN,

    /** 3: a non-FEL document whose support is not reviewed by another person (BR-PAY-041). */
    DOCUMENT_EVIDENCE,

    /** 4: the merchandise invoiced is not the file's lines, in quantity and dollars. */
    MERCHANDISE,

    /** 5: the DUCA is not recorded (decision 3: recorded is enough; its payment is Treasury's). */
    DUCA_MISSING,

    /** 6: a cost rubro with no document that is not ticked reviewed (BR-PUR-016). */
    RUBROS_UNREVIEWED,

    /** 7: no capitalisable cost, or a document dated after the close. */
    COST_OR_DATE,
}

internal data class ImportCheckResult(
    val code: ImportCheck,
    val passed: Boolean,
    /** What fails: document numbers, advance numbers, product codes, rubros, or `NO_COST` / `DATE`. */
    val detail: List<String>,
)

internal data class ImportAllocationLine(
    val lineNo: Int,
    val productId: UUID,
    val baseGtq: Long,
    val allocated: Long,
) {
    val landedTotal: Long get() = baseGtq + allocated
}

/** The control's reading of a file at one moment: the checks, the allocation they would make and the fingerprint that proves no change. */
internal class ImportControl(
    val checks: List<ImportCheckResult>,
    val allocation: List<ImportAllocationLine>,
    val merchandiseGtq: Long,
    val costsGtq: Long,
    val closeDate: LocalDate,
    val fingerprint: String,
    /** BR-PAY-032 (slice 16f-a): what the live documents applied of the file's advances, attached or since detached. */
    val advancesApplied: Long = 0,
) {
    val failed: List<ImportCheck> get() = checks.filter { !it.passed }.map { it.code }
    val passed: Boolean get() = failed.isEmpty()
}

/**
 * BR-PUR-018, BR-PUR-020: reads a file's documents and computes the control and the allocation, in the caller's transaction. A read
 * only: the request and the approval hold their locks first. The allocation is BR-PUR-020's: each cost cent spread by the lines' GTQ
 * base (what the live invoices booked for the product), the floor share first, then the remaining cents one at a time to the largest
 * remainders, ties to the lower line; the database proves it again at commit (`import_file_close_agrees`).
 */
@Component
internal class ImportControlPanel(
    private val jdbc: JdbcClient,
) {
    private class Billed(
        val gtq: Long,
        val quantity: Long,
        val usd: Long,
    )

    fun compute(
        fileId: UUID,
        today: LocalDate,
    ): ImportControl {
        val tenant = TenantContext.require()
        val reviewed =
            jdbc
                .sql("SELECT rubros_reviewed FROM import_file WHERE tenant_id = :tenant AND id = :file")
                .param("tenant", tenant)
                .param("file", fileId)
                .query { rs, _ -> (rs.getArray("rubros_reviewed").array as Array<*>).map { it as String } }
                .single()
                .toSet()
        val lines =
            jdbc
                .sql(
                    "SELECT l.line_no, l.product_id, p.code, l.quantity, l.amount_usd FROM import_file_line l " +
                        "JOIN product p ON p.tenant_id = l.tenant_id AND p.id = l.product_id " +
                        "WHERE l.tenant_id = :tenant AND l.file_id = :file ORDER BY l.line_no",
                ).param("tenant", tenant)
                .param("file", fileId)
                .query { rs, _ ->
                    arrayOf<Any>(
                        rs.getInt("line_no"),
                        rs.getObject("product_id", UUID::class.java),
                        rs.getString("code"),
                        rs.getLong("quantity"),
                        rs.getLong("amount_usd"),
                    )
                }.list()
        val invoices =
            jdbc
                .sql(
                    "SELECT id, number, status, invoice_date, dte_type, support_reviewed_at IS NOT NULL AS reviewed, version, total, " +
                        "advance_applied " +
                        "FROM supplier_invoice WHERE tenant_id = :tenant AND import_file_id = :file ORDER BY id",
                ).param("tenant", tenant)
                .param("file", fileId)
                .query { rs, _ ->
                    arrayOf<Any>(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        rs.getString("status"),
                        rs.getObject("invoice_date", LocalDate::class.java),
                        rs.getString("dte_type"),
                        rs.getBoolean("reviewed"),
                        rs.getLong("version"),
                        rs.getLong("total"),
                        rs.getLong("advance_applied"),
                    )
                }.list()
        // The live (posted) documents' lines by rubro and product: the base of the allocation and the cost.
        val billedLines =
            jdbc
                .sql(
                    "SELECT l.rubro, l.product_id, coalesce(sum(l.amount), 0) AS gtq, coalesce(sum(l.quantity), 0) AS quantity, " +
                        "coalesce(sum(l.amount_foreign), 0) AS usd FROM supplier_invoice i " +
                        "JOIN supplier_invoice_line l ON l.tenant_id = i.tenant_id AND l.invoice_id = i.id " +
                        "WHERE i.tenant_id = :tenant AND i.import_file_id = :file AND i.status = 'CONTABILIZADA' AND l.rubro IS NOT NULL " +
                        "GROUP BY l.rubro, l.product_id",
                ).param("tenant", tenant)
                .param("file", fileId)
                .query { rs, _ ->
                    Triple(
                        rs.getString("rubro"),
                        rs.getObject("product_id", UUID::class.java),
                        Billed(rs.getLong("gtq"), rs.getLong("quantity"), rs.getLong("usd")),
                    )
                }.list()
        val duca =
            jdbc
                .sql(
                    "SELECT id, version, duca_date, dai, iva FROM import_duca " +
                        "WHERE tenant_id = :tenant AND file_id = :file AND status = 'CONTABILIZADA'",
                ).param("tenant", tenant)
                .param("file", fileId)
                .query { rs, _ ->
                    arrayOf<Any>(
                        rs.getObject("id", UUID::class.java),
                        rs.getLong("version"),
                        rs.getObject("duca_date", LocalDate::class.java),
                        rs.getLong("dai"),
                        rs.getLong("iva"),
                    )
                }.optional()
                .orElse(null)
        val advances =
            jdbc
                .sql(
                    "SELECT a.id, a.number, advance_balance(a.tenant_id, a.id) AS balance FROM import_file_advance x " +
                        "JOIN advance a ON a.tenant_id = x.tenant_id AND a.id = x.advance_id " +
                        "WHERE x.tenant_id = :tenant AND x.file_id = :file AND x.detached_at IS NULL ORDER BY a.id",
                ).param("tenant", tenant)
                .param("file", fileId)
                .query { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getString("number"), rs.getLong("balance")) }
                .list()

        val merchandise = billedLines.filter { it.first == MERCADERIA }.associate { it.second!! to it.third }
        val costLines = billedLines.filter { it.first != MERCADERIA }
        val dai = (duca?.get(3) as Long?) ?: 0L
        val costs = costLines.sumOf { it.third.gtq } + dai

        // 1: documents waiting for the authorisation of their differences.
        val waiting = invoices.filter { it[2] == "PENDIENTE_AUTORIZACION" || it[2] == "DIFERENCIA_RECHAZADA" }.map { it[1] as String }
        // 2: an attached advance with an open balance.
        val advancesOpen = advances.filter { it.third > 0 }.map { it.second }
        // 3: a non-FEL document's support reviewed (the FEL link of a local supplier's document is slice 16d's second part).
        val noEvidence = invoices.filter { it[2] == "CONTABILIZADA" && it[4] == "NOFEL" && it[5] == false }.map { it[1] as String }
        // 4: the merchandise is the file's lines: quantity and dollars, product by product.
        val mismatched =
            lines
                .filter { line ->
                    val billed = merchandise[line[1] as UUID]
                    billed == null || billed.quantity != line[3] as Long || billed.usd != line[4] as Long
                }.map { it[2] as String }
        // 5: the DUCA.
        val ducaMissing = if (duca == null) listOf("DUCA") else emptyList()
        // 6: a cost rubro with no document, no DAI and no tick.
        val covered = costLines.map { it.first }.toSet() + (if (dai > 0) setOf("DAI") else emptySet())
        val unreviewed = ImportRubro.COSTS.map { it.name }.filter { it !in covered && it !in reviewed }
        // 7: a capitalisable cost, and no document dated after the close.
        val latest =
            (
                invoices
                    .filter {
                        it[2] == "CONTABILIZADA"
                    }.map { it[3] as LocalDate } + listOfNotNull(duca?.get(2) as LocalDate?)
            ).maxOrNull()
        val costOrDate = listOfNotNull("NO_COST".takeIf { costs <= 0 }, "DATE".takeIf { latest != null && latest.isAfter(today) })

        val checks =
            listOf(
                ImportCheckResult(ImportCheck.DOCUMENTS_WAITING, waiting.isEmpty(), waiting),
                ImportCheckResult(ImportCheck.ADVANCES_OPEN, advancesOpen.isEmpty(), advancesOpen),
                ImportCheckResult(ImportCheck.DOCUMENT_EVIDENCE, noEvidence.isEmpty(), noEvidence),
                ImportCheckResult(ImportCheck.MERCHANDISE, mismatched.isEmpty(), mismatched),
                ImportCheckResult(ImportCheck.DUCA_MISSING, ducaMissing.isEmpty(), ducaMissing),
                ImportCheckResult(ImportCheck.RUBROS_UNREVIEWED, unreviewed.isEmpty(), unreviewed),
                ImportCheckResult(ImportCheck.COST_OR_DATE, costOrDate.isEmpty(), costOrDate),
            )

        val bases = lines.map { merchandise[it[1] as UUID]?.gtq ?: 0L }
        val shares = allocate(bases, costs)
        val allocation =
            lines.mapIndexed { i, line -> ImportAllocationLine(line[0] as Int, line[1] as UUID, bases[i], shares[i]) }

        // What the approval must find as the request did: the figures the close would move and the state of every thing it reads.
        val canonical =
            buildString {
                append("rubros=").append(reviewed.sorted().joinToString(","))
                lines.forEach {
                    append("|L")
                        .append(it[0])
                        .append(':')
                        .append(it[1])
                        .append(':')
                        .append(it[3])
                        .append(':')
                        .append(it[4])
                }
                invoices.forEach {
                    append(
                        "|I",
                    ).append(it[0]).append(':').append(it[2]).append(':').append(it[6]).append(':').append(it[7])
                    // Slice 16f-a: an application is part of what the approval must find (only when there is one, so a fingerprint
                    // stored before the slice stays valid).
                    if (it[8] as Long > 0) append(':').append(it[8])
                }
                if (duca !=
                    null
                ) {
                    append("|D")
                        .append(duca[0])
                        .append(':')
                        .append(duca[1])
                        .append(':')
                        .append(duca[3])
                        .append(':')
                        .append(duca[4])
                }
                advances.forEach { append("|A").append(it.first).append(':').append(it.third) }
                allocation.forEach {
                    append("|C")
                        .append(it.lineNo)
                        .append(':')
                        .append(it.baseGtq)
                        .append(':')
                        .append(it.allocated)
                }
            }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray()).joinToString("") { "%02x".format(it) }
        val applied = invoices.filter { it[2] == "CONTABILIZADA" }.sumOf { it[8] as Long }
        return ImportControl(checks, allocation, bases.sum(), costs, today, fingerprint, applied)
    }

    companion object {
        private const val MERCADERIA = "MERCADERIA"

        /**
         * BR-PUR-020 (a-50 a): [costs] cents spread by [bases]: the floor share of each, then the remaining cents one at a time to
         * the largest remainders, ties to the lower line. Nothing to spread over a zero total: every share 0.
         */
        fun allocate(
            bases: List<Long>,
            costs: Long,
        ): List<Long> {
            val total = bases.sumOf { BigInteger.valueOf(it) }
            if (bases.isEmpty() || total.signum() == 0 || costs <= 0) return bases.map { 0L }
            val cost = BigInteger.valueOf(costs)
            val products = bases.map { cost.multiply(BigInteger.valueOf(it)) }
            val floors = products.map { it.divide(total) }
            val remainders = products.map { it.mod(total) }
            var leftover = (cost - floors.fold(BigInteger.ZERO) { a, b -> a + b }).toInt()
            val bumped = mutableSetOf<Int>()
            remainders.indices
                .sortedWith(compareByDescending<Int> { remainders[it] }.thenBy { it })
                .forEach { index ->
                    if (leftover > 0) {
                        bumped += index
                        leftover--
                    }
                }
            return floors.mapIndexed { i, floor -> floor.toLong() + if (i in bumped) 1 else 0 }
        }
    }
}

internal fun ImportControl.toResponse() =
    ImportControlResponse(
        checks = checks.map { ImportCheckResponse(it.code, it.passed, it.detail) },
        allocation = allocation.map { ImportAllocationResponse(it.lineNo, it.productId, it.baseGtq, it.allocated, it.landedTotal) },
        merchandiseGtq = merchandiseGtq,
        costsGtq = costsGtq,
        closeDate = closeDate,
        canClose = passed,
        advancesApplied = advancesApplied,
    )
