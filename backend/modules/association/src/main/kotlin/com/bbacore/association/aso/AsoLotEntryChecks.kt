package com.bbacore.association.aso

import com.bbacore.ledger.api.Postings
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/**
 * The checks of a payroll entry against the loans of a lot, shared by the return's confirm (UC-ASO-065) and the apply (UC-ASO-066), which
 * repeats them (BR-ASO-022, BR-ASO-025, BR-ASO-026). Plain reads: the caller holds the locks that make them stand.
 */
@Component
internal class AsoLotEntryChecks(
    private val jdbc: JdbcClient,
    private val postings: Postings,
) {
    /**
     * BR-ASO-029 (the user, 2026-12-21): the payroll entry's date is the lot's posting date, so a month the ledger does not take is refused
     * where it is recorded and again where it is applied, never left for the queue: `JRN_PERIOD_CLOSED`, `JRN_PERIOD_MISSING` or
     * `JRN_PERIOD_FUTURE`, read through the ledger's api (the month locked shared until the end of the transaction).
     */
    fun period(date: LocalDate) = postings.checkPeriod(date)

    /** E9: the entry's date is not before the last movement of any loan; the first loan in the lot's order is named. */
    fun date(
        loanIds: List<UUID>,
        date: LocalDate,
    ) {
        val moved =
            jdbc
                .sql(
                    "SELECT l.id, greatest(l.disbursement_date, coalesce(max(p.paid_on) FILTER " +
                        "(WHERE p.status = 'REGISTRADO'), l.disbursement_date)) AS moved " +
                        "FROM association_loan l LEFT JOIN association_loan_payment p ON p.tenant_id = l.tenant_id AND p.loan_id = l.id " +
                        "WHERE l.tenant_id = :tenant AND l.id IN (:ids) GROUP BY l.id, l.disbursement_date",
                ).param("tenant", TenantContext.require())
                .param("ids", loanIds)
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getObject("moved", LocalDate::class.java) }
                .list()
                .toMap()
        for (loan in loanIds) {
            val last = moved[loan] ?: continue
            if (date.isBefore(last)) {
                throw ApiException(AsoErrorCode.ASO_PAYMENT_DATE_BACKWARDS, mapOf("loanId" to loan, "lastOn" to last.toString()))
            }
        }
    }

    /** E10: no live payment or disbursement of a loan of the lot, and no applied lot's entry, carries the reference (case and spaces ignored). */
    fun reference(
        lotId: UUID,
        loanIds: List<UUID>,
        reference: String,
    ) {
        val tenant = TenantContext.require()
        val used =
            jdbc
                .sql(
                    "SELECT loan_id FROM (SELECT loan_id, reference FROM association_loan_payment WHERE tenant_id = :tenant " +
                        "AND status = 'REGISTRADO' AND loan_id IN (:ids) " +
                        "UNION ALL SELECT loan_id, reference FROM association_disbursement WHERE tenant_id = :tenant " +
                        "AND status = 'REGISTRADO' AND loan_id IN (:ids)) x " +
                        "WHERE lower(regexp_replace(reference, '[[:space:]]+', ' ', 'g')) = " +
                        "lower(regexp_replace(CAST(:reference AS text), '[[:space:]]+', ' ', 'g'))",
                ).param("tenant", tenant)
                .param("ids", loanIds)
                .param("reference", reference)
                .query(UUID::class.java)
                .set()
        loanIds.firstOrNull { it in used }?.let { throw ApiException(AsoErrorCode.ASO_PAYMENT_REFERENCE_DUPLICATE, mapOf("loanId" to it)) }
        val lot =
            jdbc
                .sql(
                    "SELECT l.number FROM association_lot l JOIN association_lot_return r ON r.tenant_id = l.tenant_id " +
                        "AND r.id = l.applied_return_id WHERE l.tenant_id = :tenant AND l.status = 'APLICADO' AND l.id <> :lot " +
                        "AND lower(regexp_replace(r.payroll_entry_reference, '[[:space:]]+', ' ', 'g')) = " +
                        "lower(regexp_replace(CAST(:reference AS text), '[[:space:]]+', ' ', 'g')) ORDER BY l.number LIMIT 1",
                ).param("tenant", tenant)
                .param("lot", lotId)
                .param("reference", reference)
                .query(String::class.java)
                .optional()
                .orElse(null)
        if (lot != null) throw ApiException(AsoErrorCode.ASO_PAYMENT_REFERENCE_DUPLICATE, mapOf("lot" to lot))
    }

    /** E11: no applied lot has this file's SHA-256 (the unique index on `applied_sha256` holds the same). */
    fun hash(
        lotId: UUID,
        hash: String,
    ) {
        val lot =
            jdbc
                .sql(
                    "SELECT number FROM association_lot WHERE tenant_id = :tenant AND applied_sha256 = :hash AND id <> :lot " +
                        "ORDER BY number LIMIT 1",
                ).param("tenant", TenantContext.require())
                .param("hash", hash)
                .param("lot", lotId)
                .query(String::class.java)
                .optional()
                .orElse(null)
        if (lot != null) throw ApiException(AsoErrorCode.ASO_LOT_FILE_ALREADY_APPLIED, mapOf("lot" to lot))
    }
}
