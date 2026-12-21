package com.bbacore.association.aso

import com.bbacore.audit.api.AuditSeverity
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.VoucherKind
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** What UC-ASO-053's controller read from the body. */
internal class DisbursementCommand(
    val loanId: UUID,
    val method: String,
    val bankAccountId: UUID,
    val reference: String,
    val amount: Long,
    val disbursedOn: LocalDate,
    val receivableAccountId: UUID?,
)

/**
 * UC-ASO-053 and UC-ASO-054 (BR-ASO-021; BR-TRE-018, BR-APR-007, BR-JRN-014, BR-PAY-042's check copied): the disbursement of an authorised
 * loan, which posts its EG and moves the loan to `VIGENTE`, and its void. Plain SQL, the posting model of the payroll payment.
 *
 * Lock order (`V20261219060200__aso_disbursement`, the database's guards take the same): the disbursement: the loan `FOR NO KEY UPDATE`,
 * the member `FOR SHARE`, the bank account (`BankAccounts.markUsed`), the bank reference, the number `DS-` (the counter's own row
 * of the disbursement's year, after those row locks), `Postings.post`, the insert, then the loan's update. The void: the loan, the
 * disbursement `FOR NO KEY UPDATE`, `Postings.voidFor`, `BankReferences.release` (a transfer's), the disbursement's update, the loan's.
 * The member's identity and payee are compared with the loan's frozen fingerprints by the SAME functions the credit and the release use
 * ([fingerprint], [payeeFingerprintOf]): the database cannot recompute them. The account number is never read into a param, an audit
 * event, a log row, an error or the disbursement.
 */
@Service
internal class AssociationDisbursementService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val store: LoanStore,
    private val numbers: LoanNumbers,
    private val postings: Postings,
    private val accounts: Accounts,
    private val bankAccounts: BankAccounts,
    private val bankReferences: BankReferences,
    private val clock: Clock,
) {
    /** UC-ASO-053: records the disbursement, posts its EG and moves the loan to `VIGENTE`. */
    @Transactional
    fun create(
        request: DisbursementCommand,
        session: CurrentSession,
    ): DisbursementResponse {
        gate.require()
        val row = store.require(request.loanId, lock = true)
        // E5: the order exists while the loan is AUTORIZADO; a loan with a live disbursement is VIGENTE.
        if (row.status != AUTHORISED) throw loanStatusInvalid(row, DISBURSE)
        val loanNumber = checkNotNull(row.loanNumber) { "an authorised loan has its number" }
        val orderNumber = checkNotNull(row.orderNumber) { "an authorised loan has its order" }
        checkOrder(row, request)
        checkRecorder(row, session)
        val bank =
            bankAccounts.find(listOf(request.bankAccountId))[request.bankAccountId]
                ?: throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_NOT_FOUND)
        if (!bank.active) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_INACTIVE)
        if (bank.currency != CURRENCY) throw refuse(BANK_ACCOUNT, FieldErrorCode.NOT_ALLOWED_VALUE)
        val receivable = receivableAccount(request, row, bank.ledgerAccountId)

        // E8, E9, E10, E11, E12: the member as the money leaves now (BR-ASO-021); the loan's lock first, then the member's.
        val member = store.memberShared(row.memberId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (member.status != ACTIVE) throw ApiException(AsoErrorCode.ASO_MEMBER_NOT_ACTIVE, mapOf("status" to member.status))
        if (fingerprint(member) != store.identityFingerprint(row.id)) throw ApiException(AsoErrorCode.ASO_MEMBER_CHANGED)
        val frozenPayee = checkNotNull(store.frozenPayee(row.id)) { "an authorised loan has its payee's fingerprint" }

        // The bank account is locked here: what it says now (its currency, its bank code) is what the checks below use.
        val marked = checkNotNull(bankAccounts.markUsed(bank.id, bank.ledgerAccountId, session.userId)) { "a foreign key" }
        if (!marked.active) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_INACTIVE)
        if (marked.ledgerAccountId != bank.ledgerAccountId) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_NOT_FOUND)
        if (marked.currency != CURRENCY) throw refuse(BANK_ACCOUNT, FieldErrorCode.NOT_ALLOWED_VALUE)
        if (request.method != CHEQUE) checkTransfer(row, request.method, frozenPayee, marked.bankCode)

        // E13, BR-TRE-018: the bank reference, claimed as the method's kind.
        val id = UuidV7.generate(clock.instant())
        val document = DocumentRef(DocumentType.ASSOCIATION_DISBURSEMENT, id)
        bankReferences.claim(bank.id, VoucherKind.valueOf(request.method), request.reference, document, session.userId)
        val number = numbers.next(LoanSeries.DISBURSEMENT, row.disbursedOn)

        // E14: the planned date's month must be open (BR-JRN-004); BR-JRN-018's late posting does not apply, so the period is asked strictly.
        postings.checkPeriod(row.disbursedOn)
        val entry =
            postings.post(
                PostingCommand(
                    document = document,
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = row.disbursedOn,
                    concept = "Desembolso de préstamo $loanNumber · $number".take(MAX_CONCEPT),
                    reference = number,
                    lines =
                        listOf(
                            PostingLine(
                                accountId = receivable,
                                debit = row.amount,
                                credit = 0,
                                description = "$number · $loanNumber".take(MAX_CONCEPT),
                            ),
                            PostingLine(
                                accountId = bank.ledgerAccountId,
                                debit = 0,
                                credit = row.amount,
                                description = "${bank.name} · $number".take(MAX_CONCEPT),
                            ),
                        ),
                    actor = session.userId,
                ),
            )

        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO association_disbursement (id, tenant_id, number, loan_id, bank_account_id, method, reference, " +
                    "disbursement_date, amount, receivable_account_id, payee_fingerprint, entry_id, status, created_at, created_by, " +
                    "updated_at, updated_by) VALUES (:id, :tenant, :number, :loan, :bank, :method, :reference, :date, :amount, " +
                    ":receivable, :payee, :entry, 'REGISTRADO', :at, :by, :at, :by)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("number", number)
            .param("loan", row.id)
            .param("bank", bank.id)
            .param("method", request.method)
            .param("reference", request.reference)
            .param("date", row.disbursedOn)
            .param("amount", row.amount)
            .param("receivable", receivable)
            .param("payee", frozenPayee)
            .param("entry", entry.id)
            .param("at", now)
            .param("by", session.userId)
            .update()
        // E15: the loan moves on the version this transaction read under the lock; another version rolls everything back.
        val moved =
            jdbc
                .sql(
                    "UPDATE association_loan SET status = 'VIGENTE', balance = :amount, interest_due = 0, arrears = 0, " +
                        "updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'AUTORIZADO'",
                ).param("amount", row.amount)
                .param("at", now)
                .param("by", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", row.id)
                .param("version", row.version)
                .update()
        if (moved != 1) throw loanStatusInvalid(row, DISBURSE)
        journal.record(
            session.userId,
            "association_disbursement.create",
            SUBJECT,
            row.id,
            mapOf(
                "disbursementId" to id,
                "number" to number,
                "folio" to row.folio,
                "loanNumber" to loanNumber,
                "orderNumber" to orderNumber,
                "member" to row.memberNumber,
                "method" to request.method,
                "amount" to row.amount,
                "disbursedOn" to row.disbursedOn,
                "entry" to entry.number,
            ),
        )
        return response(id)
    }

    /** UC-ASO-054: voids a disbursement while no payment is applied, by another person than its recorder. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): DisbursementResponse {
        gate.require()
        // The loan first (its lock is the one every decision of the loan holds), so the disbursement's loan is read unlocked.
        val loanId =
            jdbc
                .sql("SELECT loan_id FROM association_disbursement WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query(UUID::class.java)
                .optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        val loan = store.require(loanId, lock = true)
        val disbursement = lockedDisbursement(id)
        if (disbursement.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to disbursement.version))
        }
        // E5: a voided disbursement (or a loan that is not VIGENTE) has nothing to void.
        if (disbursement.status != "REGISTRADO") throw voidStatusInvalid(disbursement.status)
        if (loan.status != "VIGENTE") throw voidStatusInvalid(loan.status)
        // E6, BR-APR-007: the recorder does not void, the administrator holding both permissions included.
        refuseVoidByAuthor(DocumentType.ASSOCIATION_DISBURSEMENT, disbursement.createdBy, session.userId)
        // E7: once a payment is applied (S5) the disbursement stays.
        val applied =
            jdbc
                .sql("SELECT payments_applied FROM association_loan WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", loan.id)
                .query(Int::class.java)
                .single()
        if (applied > 0) throw ApiException(AsoErrorCode.ASO_DISBURSEMENT_HAS_PAYMENTS)

        // E8, E9: the ledger reverses the entry (TRE_ENTRY_RECONCILED, JRN_PERIOD_*).
        val document = DocumentRef(DocumentType.ASSOCIATION_DISBURSEMENT, id)
        postings.voidFor(document, reason, session.userId)
        // A transfer's reference is released; a cheque's number stays claimed (BR-TRE-018, BR-PAY-016).
        if (disbursement.method != CHEQUE) bankReferences.release(document, VoucherKind.valueOf(disbursement.method), session.userId)
        val now = clock.instant().toSqlTimestamp()
        val voided =
            jdbc
                .sql(
                    "UPDATE association_disbursement SET status = 'ANULADO', void_reason = :reason, voided_at = :at, voided_by = :by, " +
                        "updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'REGISTRADO'",
                ).param("reason", reason)
                .param("at", now)
                .param("by", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(voided == 1) { "the disbursement was locked, so the conditional update must find it" }
        val back =
            jdbc
                .sql(
                    "UPDATE association_loan SET status = 'AUTORIZADO', balance = NULL, interest_due = NULL, arrears = NULL, " +
                        "updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'VIGENTE'",
                ).param("at", now)
                .param("by", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", loan.id)
                .param("version", loan.version)
                .update()
        check(back == 1) { "the loan was locked, so the conditional update must find it" }
        journal.record(
            session.userId,
            "association_disbursement.void",
            SUBJECT,
            loan.id,
            mapOf(
                "disbursementId" to id,
                "number" to disbursement.number,
                "folio" to loan.folio,
                "loanNumber" to loan.loanNumber,
                "orderNumber" to loan.orderNumber,
                "member" to loan.memberNumber,
                "method" to disbursement.method,
                "amount" to loan.amount,
            ),
            flag = true,
            severity = AuditSeverity.WARNING,
        )
        return response(id)
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** E6: the amount and the date are the order's, and the money does not leave before its date. */
    private fun checkOrder(
        row: LoanRow,
        request: DisbursementCommand,
    ) {
        val future = row.disbursedOn.isAfter(clock.today())
        if (request.amount != row.amount) throw mismatch("AMOUNT", false)
        if (request.disbursedOn != row.disbursedOn || future) throw mismatch("DATE", future)
    }

    /** E7: the recorder is neither of the release's two signers, whatever profile they hold. */
    private fun checkRecorder(
        row: LoanRow,
        session: CurrentSession,
    ) {
        val seat =
            jdbc
                .sql(
                    "SELECT seat FROM association_release_signature WHERE tenant_id = :tenant AND loan_id = :loan AND signer = :user " +
                        "ORDER BY signed_at, id LIMIT 1",
                ).param("tenant", TenantContext.require())
                .param("loan", row.id)
                .param("user", session.userId)
                .query(String::class.java)
                .optional()
                .orElse(null)
        if (seat != null) throw ApiException(AsoErrorCode.ASO_DISBURSER_NOT_INDEPENDENT, mapOf("seat" to seat))
    }

    /** E3: the account the entry debits: the body's, else the product's `LOAN_*` default; never the bank account's own. */
    private fun receivableAccount(
        request: DisbursementCommand,
        row: LoanRow,
        bankLedgerAccount: UUID,
    ): UUID {
        val named = request.receivableAccountId
        val id =
            named
                ?: jdbc
                    .sql("SELECT account_id FROM association_account_default WHERE tenant_id = :tenant AND key = :key")
                    .param("tenant", TenantContext.require())
                    .param("key", "LOAN_" + row.product)
                    .query(UUID::class.java)
                    .optional()
                    .orElseThrow { refuse(RECEIVABLE_ACCOUNT, FieldErrorCode.REQUIRED) }
        // V338's choice is the receivable group (112): an active posting account whose chart code starts with it, named or by default.
        val account = accounts.find(listOf(id))[id]
        if (account == null) {
            throw refuse(RECEIVABLE_ACCOUNT, if (named != null) FieldErrorCode.REFERENCE_NOT_FOUND else FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        if (!account.usable || !account.code.startsWith(RECEIVABLE_GROUP) || id == bankLedgerAccount) {
            throw refuse(RECEIVABLE_ACCOUNT, FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        return id
    }

    /**
     * E10, E11, E12 (BR-ASO-004, BR-ASO-021, BR-PAY-042): a transfer goes to bank details that exist, that another person verified, that
     * are still the release's and whose bank fits the method. The member is locked; the number is read only to hash it.
     */
    private fun checkTransfer(
        row: LoanRow,
        method: String,
        frozenPayee: String,
        payingBankCode: String?,
    ) {
        val (code, type, number, verified) =
            jdbc
                .sql(
                    "SELECT bank_code, bank_account_type, bank_account_number, bank_verified_by FROM association_member " +
                        "WHERE tenant_id = :tenant AND id = :id",
                ).param("tenant", TenantContext.require())
                .param("id", row.memberId)
                .query { rs, _ ->
                    Details(
                        rs.getString("bank_code"),
                        rs.getString("bank_account_type"),
                        rs.getString("bank_account_number"),
                        rs.getObject("bank_verified_by", UUID::class.java) != null,
                    )
                }.single()
        if (code == null) throw ApiException(AsoErrorCode.ASO_BANK_MISSING)
        if (!verified) throw ApiException(AsoErrorCode.ASO_BANK_NOT_VERIFIED)
        if (payeeFingerprintOf(code, type, number) != frozenPayee) throw ApiException(AsoErrorCode.ASO_PAYEE_CHANGED)
        // BR-PAY-042, copied: an ACH goes to another bank, an ELECTRONICO stays within one, a bank with no code fits neither.
        val reason =
            when {
                payingBankCode == null -> "UNKNOWN"
                method == "ACH" && payingBankCode == code -> "SAME"
                method == "ELECTRONICO" && payingBankCode != code -> "DIFFERENT"
                else -> null
            }
        if (reason != null) throw ApiException(AsoErrorCode.ASO_DESTINATION_BANK, mapOf("method" to method, "reason" to reason))
    }

    private data class Details(
        val code: String?,
        val type: String?,
        val number: String?,
        val verified: Boolean,
    )

    private class Locked(
        val number: String,
        val method: String,
        val status: String,
        val createdBy: UUID,
        val version: Long,
    )

    /** The disbursement `FOR NO KEY UPDATE`, after its loan. */
    private fun lockedDisbursement(id: UUID): Locked =
        jdbc
            .sql(
                "SELECT number, method, status, created_by, version FROM association_disbursement " +
                    "WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                Locked(
                    rs.getString("number"),
                    rs.getString("method"),
                    rs.getString("status"),
                    rs.getObject("created_by", UUID::class.java),
                    rs.getLong("version"),
                )
            }.optional()
            .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

    private fun response(id: UUID): DisbursementResponse =
        jdbc
            .sql(
                "SELECT d.id, d.number, d.loan_id, l.order_number, l.loan_number, l.member_id, m.member_number, m.name AS member_name, " +
                    "d.method, d.bank_account_id, d.reference, d.disbursement_date, d.amount, d.receivable_account_id, d.entry_id, " +
                    "d.status, d.void_reason, d.voided_at, d.voided_by, d.created_by, d.created_at, d.version, " +
                    "l.status AS loan_status, l.version AS loan_version " +
                    "FROM association_disbursement d JOIN association_loan l ON l.tenant_id = d.tenant_id AND l.id = d.loan_id " +
                    "JOIN association_member m ON m.tenant_id = l.tenant_id AND m.id = l.member_id " +
                    "WHERE d.tenant_id = :tenant AND d.id = :id",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                DisbursementResponse(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    loanId = rs.getObject("loan_id", UUID::class.java),
                    orderNumber = rs.getString("order_number"),
                    loanNumber = rs.getString("loan_number"),
                    memberId = rs.getObject("member_id", UUID::class.java),
                    memberNumber = rs.getString("member_number"),
                    memberName = rs.getString("member_name"),
                    method = rs.getString("method"),
                    bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
                    reference = rs.getString("reference"),
                    disbursedOn = rs.getObject("disbursement_date", LocalDate::class.java),
                    amount = rs.getLong("amount"),
                    receivableAccountId = rs.getObject("receivable_account_id", UUID::class.java),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    status = rs.getString("status"),
                    voidReason = rs.getString("void_reason"),
                    voidedAt = rs.instantOrNull("voided_at"),
                    voidedBy = rs.getObject("voided_by", UUID::class.java),
                    createdBy = rs.getObject("created_by", UUID::class.java),
                    createdAt = checkNotNull(rs.instantOrNull("created_at")),
                    version = rs.getLong("version"),
                    loanStatus = rs.getString("loan_status"),
                    loanVersion = rs.getLong("loan_version"),
                )
            }.single()

    private fun mismatch(
        field: String,
        future: Boolean,
    ) = ApiException(
        AsoErrorCode.ASO_DISBURSEMENT_MISMATCH,
        if (future && field == "DATE") mapOf("field" to field, "reason" to "FUTURE") else mapOf("field" to field),
    )

    private fun voidStatusInvalid(status: String) =
        ApiException(AsoErrorCode.ASO_LOAN_STATUS_INVALID, mapOf("status" to status, "action" to "VOID_DISBURSEMENT"))

    private fun refuse(
        field: String,
        code: FieldErrorCode,
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, code)))

    private companion object {
        const val AUTHORISED = "AUTORIZADO"
        const val ACTIVE = "ACTIVO"
        const val DISBURSE = "DISBURSE"
        const val CHEQUE = "CHEQUE"
        const val CURRENCY = "GTQ"
        const val RECEIVABLE_GROUP = "112"
        const val ENTRY_TYPE = "EG"
        const val SUBJECT = "ASSOCIATION_LOAN"
        const val BANK_ACCOUNT = "bankAccountId"
        const val RECEIVABLE_ACCOUNT = "receivableAccountId"
        const val MAX_CONCEPT = 200
    }
}
