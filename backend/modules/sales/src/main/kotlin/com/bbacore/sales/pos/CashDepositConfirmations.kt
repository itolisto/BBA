package com.bbacore.sales.pos

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.BookLineRef
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.sal.SalErrorCode
import com.bbacore.sales.sal.SalPermissions
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReconciliations
import com.bbacore.treasury.api.StatementPostings
import com.bbacore.treasury.api.lineAmountMismatch
import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** BR-POS-015: how a deposit in transit is confirmed, and the entry type each kind posts (BR-NUM-001). */
internal enum class ConfirmationKind(
    val entryType: String,
) {
    /** The bank credited it: from an unmatched credit line of an imported statement, matched in the same act; `TB`. */
    ACREDITADO("TB"),

    /** The bank never credited it: settled without a line, the whole amount a shortage (BR-POS-016); `EG`. */
    NO_ACREDITADO("EG"),
}

/** BR-POS-015: a confirmation's state. */
internal enum class ConfirmationStatus { REGISTRADA, ANULADA }

/** UC-POS-021's body, parsed. */
internal class ConfirmationCommand(
    val kind: ConfirmationKind,
    val statementLineId: UUID?,
    /** ACREDITADO only: a day of the line's window, not before the deposit; by default the first such day. */
    val date: LocalDate?,
    val shortageBearer: ShortageBearer?,
    val reason: String?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

@Schema(description = "A deposit's confirmation (UC-POS-021, UC-POS-022): what the bank credited, or that it never did")
internal data class CashDepositConfirmationResponse(
    val id: UUID,
    @field:Schema(description = "The If-Match of UC-POS-022") val version: Long,
    val kind: ConfirmationKind,
    val confirmationDate: LocalDate,
    @field:Schema(description = "Cents: the statement line's amount; 0 when never credited") val creditedAmount: Long,
    @field:Schema(description = "Cents, signed: credited less deposited (an overage above 0, a shortage below)") val difference: Long,
    @field:Schema(description = "Who bears a shortage (BR-POS-016); null without one") val shortageBearer: ShortageBearer?,
    val reason: String?,
    val status: ConfirmationStatus,
    @field:Schema(description = "ACREDITADO: the bank account the bank credited; named only for bank.read or bank.reconcile")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val bankAccount: CashBankAccountRef?,
    @field:Schema(description = "ACREDITADO: the statement line's statement; named only for bank.read or bank.reconcile")
    val statementLine: CorrectionLineRef?,
    val entry: CashEntryRef,
    val reversal: CashReversalRef?,
    @field:Schema(description = "The live match of its entry's line 1 (treasury.api.BankReconciliations); null while none")
    val reconciliation: CashDepositReconciliation?,
    val createdAt: Instant,
    val createdBy: CashPerson,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: CashPerson?,
)

@Schema(description = "The deposit's session (UC-POS-023)")
internal data class CashDepositSessionRef(
    val id: UUID,
    val number: String,
    val branchId: UUID,
    val cashier: CashPerson,
)

@Schema(description = "A cash session's deposit in the company's list (UC-POS-023), with its confirmation")
internal data class CashDepositListItem(
    val id: UUID,
    @field:Schema(description = "The deposit's version (UC-POS-006's If-Match)") val version: Long,
    val session: CashDepositSessionRef,
    val depositDate: LocalDate,
    @field:Schema(description = "Days since its date while EN_TRANSITO; null otherwise") val ageDays: Long?,
    @field:Schema(description = "Cents") val amount: Long,
    val slipReference: String,
    val status: CashDepositStatus,
    @field:Schema(description = "Made from slice 14e on: posted to transit until its confirmation (BR-POS-015)") val inTransit: Boolean,
    @field:Schema(description = "The bank account it names (the confirmation's default); named only for bank.read or bank.reconcile")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val bankAccount: CashBankAccountRef?,
    val entry: CashEntryRef,
    @field:Schema(description = "Its live confirmation; null while none")
    val confirmation: CashDepositConfirmationResponse?,
)

/** The body of UC-POS-021. */
internal data class ConfirmCashDepositRequest(
    @field:Schema(allowableValues = ["ACREDITADO", "NO_ACREDITADO"]) val kind: String,
    @field:Schema(description = "ACREDITADO only: an unmatched credit line of an open statement of an active GTQ bank account")
    val statementLineId: UUID?,
    @field:Schema(description = "ACREDITADO only: a day of the line's window, not before the deposit; by default the first such day")
    val date: LocalDate?,
    @field:Schema(allowableValues = ["CASHIER", "COMPANY"], description = "Exactly when the bank credited less than the deposit")
    val shortageBearer: String?,
    @field:Schema(description = "1 to 500 characters; required when the bank's amount differs from the deposit's") val reason: String?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

/** The body of UC-POS-022. */
internal data class VoidCashDepositConfirmationRequest(
    val reason: String,
)

/** UC-POS-023's filters. */
internal class DepositFilter(
    val statuses: List<CashDepositStatus>,
    val branchId: UUID?,
    val bankAccountId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val minAgeDays: Int?,
)

/**
 * A deposit's confirmations as stored, read for the session's page (UC-POS-002) and the deposits' list (UC-POS-023), newest first
 * through `cash_deposit_confirmation_deposit_idx`; bank detail only for `bank.read` or `bank.reconcile`.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class DepositConfirmations(
    private val jdbc: JdbcClient,
    private val bankAccounts: BankAccounts,
    private val statementPostings: StatementPostings,
    private val postings: Postings,
    private val reconciliations: BankReconciliations,
    private val actors: ActorDirectory,
) {
    /** The rows of [depositIds] (all of their confirmations). */
    private fun read(depositIds: Collection<UUID>): List<Row> =
        jdbc
            .sql(
                "SELECT id, cash_deposit_id, version, kind, confirmation_date, credited_amount, difference, shortage_bearer, reason, " +
                    "status, bank_account_id, statement_line_id, entry_id, created_at, created_by, void_reason, voided_at, voided_by " +
                    "FROM cash_deposit_confirmation WHERE tenant_id = :tenant AND cash_deposit_id = ANY(:ids) " +
                    "ORDER BY cash_deposit_id, created_at DESC, id DESC",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *depositIds.distinct().toTypedArray()))
            .query { rs, _ -> row(rs) }
            .list()

    /** Every confirmation of [depositIds], each deposit's newest first. */
    fun of(
        depositIds: Collection<UUID>,
        session: CurrentSession,
    ): Map<UUID, List<CashDepositConfirmationResponse>> {
        if (depositIds.isEmpty()) return emptyMap()
        return responses(read(depositIds).groupBy { it.depositId }, session)
    }

    private fun responses(
        byDeposit: Map<UUID, List<Row>>,
        session: CurrentSession,
    ): Map<UUID, List<CashDepositConfirmationResponse>> {
        val rows = byDeposit.values.flatten()
        if (rows.isEmpty()) return emptyMap()
        val bankDetail = seesBanks(session)
        val banks = if (bankDetail) bankAccounts.find(rows.mapNotNull { it.bankAccountId }.distinct()) else emptyMap()
        val lines = if (bankDetail) statementPostings.lines(rows.mapNotNull { it.statementLineId }) else emptyMap()
        val entries = postings.states(rows.map { it.entryId })
        val reconciled = reconciliations.matches(rows.map { it.entryId })
        val people = actors.namesOf((rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy }).toSet())
        return byDeposit.mapValues { (_, list) ->
            list.map { k ->
                val entry = checkNotNull(entries[k.entryId]) { "a confirmation's entry exists (a foreign key)" }
                CashDepositConfirmationResponse(
                    id = k.id,
                    version = k.version,
                    kind = k.kind,
                    confirmationDate = k.date,
                    creditedAmount = k.credited,
                    difference = k.difference,
                    shortageBearer = k.bearer,
                    reason = k.reason,
                    status = k.status,
                    bankAccount = k.bankAccountId?.let { banks[it] }?.let { CashBankAccountRef(it.id, it.name, it.bankName) },
                    statementLine = k.statementLineId?.let { lines[it] }?.let { CorrectionLineRef(it.statementId, it.year, it.month) },
                    entry = CashEntryRef(entry.id, entry.number, entry.status),
                    reversal = entry.reversalId?.let { CashReversalRef(it, checkNotNull(entry.reversalNumber)) },
                    reconciliation =
                        reconciled[k.entryId]?.let {
                            CashDepositReconciliation(it.year, it.month, CashReconciliationStatus.valueOf(it.statementStatus))
                        },
                    createdAt = k.createdAt,
                    createdBy = CashPerson(k.createdBy, people[k.createdBy]),
                    voidReason = k.voidReason,
                    voidedAt = k.voidedAt,
                    voidedBy = k.voidedBy?.let { CashPerson(it, people[it]) },
                )
            }
        }
    }

    internal class Row(
        val id: UUID,
        val depositId: UUID,
        val version: Long,
        val kind: ConfirmationKind,
        val date: LocalDate,
        val credited: Long,
        val difference: Long,
        val bearer: ShortageBearer?,
        val reason: String?,
        val status: ConfirmationStatus,
        val bankAccountId: UUID?,
        val statementLineId: UUID?,
        val entryId: UUID,
        val createdAt: Instant,
        val createdBy: UUID,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
    )

    private fun row(rs: ResultSet) =
        Row(
            id = rs.getObject("id", UUID::class.java),
            depositId = rs.getObject("cash_deposit_id", UUID::class.java),
            version = rs.getLong("version"),
            kind = ConfirmationKind.valueOf(rs.getString("kind")),
            date = rs.getObject("confirmation_date", LocalDate::class.java),
            credited = rs.getLong("credited_amount"),
            difference = rs.getLong("difference"),
            bearer = rs.getString("shortage_bearer")?.let { ShortageBearer.valueOf(it) },
            reason = rs.getString("reason"),
            status = ConfirmationStatus.valueOf(rs.getString("status")),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            statementLineId = rs.getObject("statement_line_id", UUID::class.java),
            entryId = rs.getObject("entry_id", UUID::class.java),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            voidReason = rs.getString("void_reason"),
            voidedAt = rs.instantOrNull("voided_at"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
        )

    companion object {
        const val BANK_RECONCILE = "bank.reconcile"

        /** Bank detail (UC-POS-002 A4, UC-POS-023): for a holder of `bank.read` or `bank.reconcile`. */
        fun seesBanks(session: CurrentSession) = SalPermissions.BANK_READ in session.permissions || BANK_RECONCILE in session.permissions

        /** UC-POS-023: a deposit's age in days while in transit, today in Guatemala less its date; null otherwise. */
        fun ageDays(
            status: CashDepositStatus,
            depositDate: LocalDate,
            today: LocalDate,
        ): Long? = if (status == CashDepositStatus.EN_TRANSITO) maxOf(0, ChronoUnit.DAYS.between(depositDate, today)) else null
    }
}

/**
 * UC-POS-021, UC-POS-022 and UC-POS-023 (slice 14e, BR-POS-015, BR-POS-016): the confirmation of a cash deposit in transit. A
 * confirmation posts its entry through `ledger.api.Postings` in its own transaction (ADR-0016); credited from a bank statement line it
 * is matched with it and claims it through `treasury.api.StatementPostings` (BR-TRE-015, BR-TRE-016), as a deposit's correction is.
 * Plain SQL with a lock and a conditional update; the database keeps the same rules (migration `pos_cash_deposit_confirmation`).
 *
 * Lock order (UseCase-POS.md, "Deposits in transit"): the deposit's session id read without a lock (it never changes), the session
 * `FOR SHARE`, the deposit `FOR NO KEY UPDATE` (the session before the deposit, as every other writer of a deposit: its void, its
 * corrections, the close), from a line the line's bank account (`markUsed` on its first movement, else `FOR SHARE`) then
 * `StatementPostings.lockLine`, the dimensions `FOR SHARE`, the shortage's cashier's advisory lock (15b's), `Postings.post`,
 * `claimAndMatch`, the insert and the deposit's status. Its void: the session `FOR SHARE`, the deposit and the confirmation `FOR NO KEY
 * UPDATE`, the cashier's advisory lock for a shortage put on them, `Postings.voidFor` (`EntryVoidHolds`), `StatementPostings.release`,
 * the updates.
 */
@Service
internal class CashDepositConfirmationService(
    private val jdbc: JdbcClient,
    private val reader: DepositConfirmations,
    private val bankAccounts: BankAccounts,
    private val statementPostings: StatementPostings,
    private val systemAccounts: SystemAccounts,
    private val dimensions: Dimensions,
    private val postings: Postings,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Locked(
        val sessionNumber: String,
        val sessionStatus: CashSessionStatus,
        val cashierId: UUID,
        val branchId: UUID,
        val depositId: UUID,
        val transitAccountId: UUID,
        val amount: Long,
        val slipReference: String,
        val status: CashDepositStatus,
        val inTransit: Boolean,
        val depositDate: LocalDate,
        val createdBy: UUID,
        val version: Long,
    )

    private class SessionRow(
        val number: String,
        val status: CashSessionStatus,
        val cashierId: UUID,
        val branchId: UUID,
    )

    private class VoidRow(
        val createdBy: UUID,
        val cashierId: UUID,
        val kind: ConfirmationKind,
        val status: ConfirmationStatus,
        val version: Long,
        val difference: Long,
        val bearer: ShortageBearer?,
    )

    /** UC-POS-021 steps 3 to 9, in the transaction of the idempotent request. */
    @Transactional
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    fun confirm(
        depositId: UUID,
        command: ConfirmationCommand,
        session: CurrentSession,
    ): CashDepositListItem {
        requireReconcile(session) // E1
        val locked = lock(depositId) ?: throw notFound() // E2
        // E4 (BR-POS-015, BR-APR-002): neither the session's cashier nor the deposit's author confirms it.
        if (locked.cashierId == session.userId) throw samePerson(ROLE_CASHIER)
        if (locked.createdBy == session.userId) throw samePerson(ROLE_DEPOSITOR)
        // E5: a deposit in transit, not yet confirmed; E6: its session open or closed, not in review.
        if (!locked.inTransit || locked.status != CashDepositStatus.EN_TRANSITO) {
            throw ApiException(PosErrorCode.POS_DEPOSIT_NOT_IN_TRANSIT, mapOf("status" to locked.status.name))
        }
        if (locked.sessionStatus == CashSessionStatus.EN_REVISION) {
            throw ApiException(PosErrorCode.POS_SESSION_NOT_CLOSED, mapOf("status" to locked.sessionStatus.name))
        }

        // A1 (ACREDITADO): the line read before any lock of it, its bank account checked and locked first (treasury's order).
        val held =
            command.statementLineId?.let { lineId ->
                val seen =
                    statementPostings.lines(listOf(lineId))[lineId] ?: throw field(STATEMENT_LINE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
                val bank = bankAccounts.find(listOf(seen.bankAccountId))[seen.bankAccountId]
                // E7: the line's bank account in GTQ and active.
                if (bank == null || bank.currency != CURRENCY) throw field(STATEMENT_LINE_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)
                if (!bank.active) throw field(STATEMENT_LINE_ID, FieldErrorCode.REFERENCE_INACTIVE)
                val lockedBank =
                    if (!bank.hasMovements) {
                        bankAccounts.markUsed(bank.id, bank.ledgerAccountId, session.userId)
                    } else {
                        bankAccounts.find(listOf(bank.id), forShare = true)[bank.id]
                    }
                if (lockedBank == null || !lockedBank.active || lockedBank.ledgerAccountId != bank.ledgerAccountId) {
                    throw field(STATEMENT_LINE_ID, FieldErrorCode.REFERENCE_INACTIVE)
                }
                // E8: the line unmatched, unclaimed, of an open statement (treasury's codes); a credit line (above zero).
                val line = statementPostings.lockLine(seen.id)
                if (line.amount <= 0) throw lineAmountMismatch(line.amount, locked.amount, command.kind.name)
                line to lockedBank
            }
        val credited = held?.first?.amount ?: 0L
        val difference = credited - locked.amount

        // E3, continued: the bearer exactly for a shortage, a reason for any difference (known once the line is held).
        val errors = mutableListOf<FieldError>()
        if (difference < 0 && command.shortageBearer == null) errors += FieldError(SHORTAGE_BEARER, FieldErrorCode.REQUIRED)
        if (difference >= 0 && command.shortageBearer != null) errors += FieldError(SHORTAGE_BEARER, FieldErrorCode.NOT_ALLOWED_VALUE)
        if (difference != 0L && command.reason == null) errors += FieldError(REASON, FieldErrorCode.REQUIRED)
        // E9: from a line, a day of its window (BR-TRE-015) not before the deposit; never credited, today in Guatemala.
        val date =
            if (held == null) {
                BusinessDate.today(clock)
            } else {
                val line = held.first
                val start = maxOf(line.windowStart, locked.depositDate)
                val chosen = command.date ?: start
                if (chosen.isBefore(start) || chosen.isAfter(line.windowEnd)) {
                    errors +=
                        FieldError(DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to start.toString(), "max" to line.windowEnd.toString()))
                }
                chosen
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        checkDimensions(command) // E3: active values of the company, shared until the commit

        // E10 (BR-POS-016): the difference's account, the role's now.
        val differenceRole =
            when {
                difference > 0 -> ROLE_CASH_OVERAGE
                difference < 0 && command.shortageBearer == ShortageBearer.CASHIER -> ROLE_SHORTAGE_RECEIVABLE
                difference < 0 -> ROLE_CASH_DIFFERENCE
                else -> null
            }
        val differenceAccount =
            differenceRole?.let { role ->
                systemAccounts.accountFor(role) ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role))
            }
        // BR-POS-014: a shortage put on the cashier is written under the cashier's lock, as a close's and a repayment's.
        if (command.shortageBearer == ShortageBearer.CASHIER) lockCashier(locked.cashierId)

        // Step 7: the entry. One from a line is matched in the line's month (BR-TRE-015), so it posts on its own date or not at all
        // (E11); one never credited is dated today.
        if (held != null) postings.checkPeriod(date)
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val document = DocumentRef(DocumentType.CASH_DEPOSIT_CONFIRMATION, id)

        fun line(
            account: UUID,
            debit: Long,
            credit: Long,
            description: String,
        ) = PostingLine(
            accountId = account,
            debit = debit,
            credit = credit,
            description = description.take(MAX_CONCEPT),
            branchId = locked.branchId,
            costCenterId = command.costCenterId,
            businessLineId = command.businessLineId,
            projectId = command.projectId,
        )
        val lines =
            listOfNotNull(
                held?.let { (_, bank) ->
                    line(bank.ledgerAccountId, credited, 0, "Boleta ${locked.slipReference} acreditada en ${bank.name}")
                },
                differenceAccount?.let {
                    line(
                        it,
                        maxOf(-difference, 0),
                        maxOf(difference, 0),
                        "${WORDS.getValue(checkNotNull(differenceRole))} boleta ${locked.slipReference}",
                    )
                },
                line(locked.transitAccountId, 0, locked.amount, "Boleta ${locked.slipReference} en tránsito"),
            )
        val concept =
            "Confirmación del depósito ${locked.slipReference} de la caja ${locked.sessionNumber}" +
                if (command.kind == ConfirmationKind.NO_ACREDITADO) " · no acreditado" else ""
        val entry =
            postings.post(
                PostingCommand(
                    document = document,
                    purpose = PostingPurpose.MAIN,
                    type = command.kind.entryType,
                    date = date,
                    concept = concept.take(MAX_CONCEPT),
                    reference = locked.slipReference,
                    lines = lines,
                    actor = session.userId,
                ),
            )
        // A1 step 4: the line matched with the entry's line 1 (the bank's), and the line's claim.
        held?.let { (line, _) ->
            statementPostings.claimAndMatch(line.id, document, entry.id, listOf(BookLineRef(entry.id, 1)), session.userId)
        }

        // Step 8: the confirmation (its guard checks the people, the difference and the accounts once more), the deposit, the audit.
        val nowTs = now.toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO cash_deposit_confirmation (id, tenant_id, cash_deposit_id, cashier_id, kind, statement_line_id, " +
                    "bank_account_id, bank_ledger_account_id, confirmation_date, credited_amount, difference, shortage_bearer, " +
                    "difference_account_id, reason, cost_center_id, business_line_id, project_id, entry_id, created_at, created_by, " +
                    "updated_at, updated_by) VALUES (:id, :tenant, :deposit, :cashier, :kind, :line, :bank, :bankLedger, :date, " +
                    ":credited, :difference, :bearer, :differenceAccount, :reason, :costCenter, :businessLine, :project, :entry, :now, " +
                    ":user, :now, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("deposit", locked.depositId)
            .param("cashier", locked.cashierId)
            .param("kind", command.kind.name)
            .param("line", held?.first?.id)
            .param("bank", held?.second?.id)
            .param("bankLedger", held?.second?.ledgerAccountId)
            .param("date", date)
            .param("credited", credited)
            .param("difference", difference)
            .param("bearer", command.shortageBearer?.name)
            .param("differenceAccount", differenceAccount)
            .param("reason", command.reason)
            .param("costCenter", command.costCenterId)
            .param("businessLine", command.businessLineId)
            .param("project", command.projectId)
            .param("entry", entry.id)
            .param("now", nowTs)
            .param("user", session.userId)
            .update()
        setDepositStatus(locked, CashDepositStatus.EN_TRANSITO, CashDepositStatus.CONFIRMADO, nowTs, session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_deposit.confirm",
                entityType = ENTITY,
                entityId = locked.depositId,
                before = mapOf("status" to CashDepositStatus.EN_TRANSITO.name),
                after =
                    linkedMapOf(
                        "session" to locked.sessionNumber,
                        "slipReference" to locked.slipReference,
                        "status" to CashDepositStatus.CONFIRMADO.name,
                        "kind" to command.kind.name,
                        "amount" to locked.amount,
                        "creditedAmount" to credited,
                        "difference" to difference,
                        "shortageBearer" to command.shortageBearer?.name,
                        "bankAccount" to held?.second?.name,
                        "confirmationDate" to date.toString(),
                        "reason" to command.reason,
                        "entry" to entry.number,
                    ),
                // BR-AUD-002: a difference or a deposit never credited is critical; one credited in full is not.
                severity = severityOf(command.kind, difference),
            ),
        )
        return item(locked.depositId, session)
    }

    /** UC-POS-022 step 4. */
    @Transactional
    @Suppress("LongMethod")
    fun void(
        confirmationId: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): CashDepositListItem {
        requireReconcile(session) // E1
        val depositId =
            jdbc
                .sql("SELECT cash_deposit_id FROM cash_deposit_confirmation WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", confirmationId)
                .query(UUID::class.java)
                .optional()
                .orElse(null) ?: throw notFound() // E2
        val locked = checkNotNull(lock(depositId)) { "a confirmation's deposit exists (a foreign key)" }
        val row =
            jdbc
                .sql(
                    "SELECT created_by, cashier_id, kind, status, version, difference, shortage_bearer FROM cash_deposit_confirmation " +
                        "WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
                ).param("tenant", TenantContext.require())
                .param("id", confirmationId)
                .query { rs, _ ->
                    VoidRow(
                        createdBy = rs.getObject("created_by", UUID::class.java),
                        cashierId = rs.getObject("cashier_id", UUID::class.java),
                        kind = ConfirmationKind.valueOf(rs.getString("kind")),
                        status = ConfirmationStatus.valueOf(rs.getString("status")),
                        version = rs.getLong("version"),
                        difference = rs.getLong("difference"),
                        bearer = rs.getString("shortage_bearer")?.let { ShortageBearer.valueOf(it) },
                    )
                }.single()
        refuseVoidByAuthor(DocumentType.CASH_DEPOSIT_CONFIRMATION, row.createdBy, session.userId) // E4, BR-APR-007
        if (row.cashierId == session.userId) throw samePerson(ROLE_CASHIER) // E4 (BR-POS-014: never the debtor)
        if (row.status != ConfirmationStatus.REGISTRADA) {
            throw ApiException(PosErrorCode.POS_CONFIRMATION_STATUS_INVALID, mapOf("status" to row.status.name)) // E5
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E8
        // E6 (BR-POS-014): a shortage put on the cashier leaves what they owe only while that covers it, under the cashier's lock.
        if (row.bearer == ShortageBearer.CASHIER) {
            lockCashier(row.cashierId)
            val owed =
                jdbc
                    .sql("SELECT cash_shortage_owed(:tenant, :cashier)")
                    .param("tenant", TenantContext.require())
                    .param("cashier", row.cashierId)
                    .query(Long::class.java)
                    .single()
            if (owed + row.difference < 0) {
                throw ApiException(PosErrorCode.POS_CONFIRMATION_SHORTAGE_REPAID, mapOf("owed" to owed, "shortage" to -row.difference))
            }
        }
        val document = DocumentRef(DocumentType.CASH_DEPOSIT_CONFIRMATION, confirmationId)
        val voided = postings.voidFor(document, reason, session.userId) // E7 (BR-TRE-013), the period (BR-JRN-019)
        check(voided.size == 1) { "a registered confirmation has exactly one live entry (the database checks it at commit)" }
        // BR-TRE-016: one credited from a line frees it (the claim's row, never the line); its match stays (UC-TRE-011 A2).
        if (row.kind == ConfirmationKind.ACREDITADO) check(statementPostings.release(document, session.userId)) { "it holds its claim" }
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE cash_deposit_confirmation SET status = 'ANULADA', " +
                        "void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'REGISTRADA'",
                ).param("reason", reason)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", confirmationId)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the confirmation was locked, so the conditional update must find it" }
        setDepositStatus(locked, CashDepositStatus.CONFIRMADO, CashDepositStatus.EN_TRANSITO, now, session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_deposit.confirm_void",
                entityType = ENTITY,
                entityId = locked.depositId,
                before = mapOf("status" to CashDepositStatus.CONFIRMADO.name, "entry" to voided.single().number),
                after =
                    linkedMapOf(
                        "session" to locked.sessionNumber,
                        "slipReference" to locked.slipReference,
                        "status" to CashDepositStatus.EN_TRANSITO.name,
                        "kind" to row.kind.name,
                        "difference" to row.difference,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
                severity = severityOf(row.kind, row.difference),
            ),
        )
        return item(locked.depositId, session)
    }

    /** UC-POS-023: the company's deposits for `cash.read` or `bank.reconcile`. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: DepositFilter,
        session: CurrentSession,
    ): ListResponse<CashDepositListItem> {
        if (PosPermissions.CASH_READ !in session.permissions && DepositConfirmations.BANK_RECONCILE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PosPermissions.CASH_READ)) // E1
        }
        val today = BusinessDate.today(clock)
        val conditions = mutableListOf("d.tenant_id = :tenant", "d.status = ANY(:statuses)")
        val statuses =
            filter.statuses
                .ifEmpty { listOf(CashDepositStatus.EN_TRANSITO) }
                .distinct()
                .map { it.name }
        val params =
            mutableMapOf<String, Any?>(
                "tenant" to TenantContext.require(),
                "statuses" to SqlArrayValue("text", *statuses.toTypedArray()),
            )
        filter.branchId?.let {
            conditions += "s.branch_id = :branch"
            params["branch"] = it
        }
        filter.bankAccountId?.let {
            conditions += "d.bank_account_id = :bank"
            params["bank"] = it
        }
        filter.from?.let {
            conditions += "d.deposit_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "d.deposit_date <= :to"
            params["to"] = it
        }
        filter.minAgeDays?.let {
            conditions += "d.deposit_date <= :oldest"
            params["oldest"] = today.minusDays(it.toLong())
        }
        val keys =
            request.sort.map { key ->
                val column =
                    when (key.field) {
                        "depositDate" -> "d.deposit_date"
                        "amount" -> "d.amount"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            }
        val tie = if (request.sort.first().descending) "d.id DESC" else "d.id ASC"
        val ids =
            jdbc
                .sql(
                    "SELECT d.id FROM cash_deposit d JOIN cash_session s ON s.tenant_id = d.tenant_id AND s.id = d.cash_session_id " +
                        "WHERE ${conditions.joinToString(" AND ")} ORDER BY ${(keys + tie).joinToString(", ")} " +
                        "LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> rs.getObject("id", UUID::class.java) }
                .list()
        val page = ids.take(request.size)
        val items = items(page, session).associateBy { it.id }
        return ListResponse(page.map { items.getValue(it) }, PageInfo(size = request.size, hasNext = ids.size > request.size))
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** The deposit [depositId]'s session `FOR SHARE`, then the deposit `FOR NO KEY UPDATE`; null when it is no deposit of the tenant. */
    private fun lock(depositId: UUID): Locked? {
        val tenant = TenantContext.require()
        val sessionId =
            jdbc
                .sql("SELECT cash_session_id FROM cash_deposit WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant)
                .param("id", depositId)
                .query(UUID::class.java)
                .optional()
                .orElse(null) ?: return null
        val s =
            jdbc
                .sql("SELECT number, status, cashier_id, branch_id FROM cash_session WHERE tenant_id = :tenant AND id = :id FOR SHARE")
                .param("tenant", tenant)
                .param("id", sessionId)
                .query { rs, _ ->
                    SessionRow(
                        number = rs.getString("number"),
                        status = CashSessionStatus.valueOf(rs.getString("status")),
                        cashierId = rs.getObject("cashier_id", UUID::class.java),
                        branchId = rs.getObject("branch_id", UUID::class.java),
                    )
                }.single()
        return jdbc
            .sql(
                "SELECT debit_account_id, amount, slip_reference, status, in_transit, deposit_date, created_by, version " +
                    "FROM cash_deposit WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
            ).param("tenant", tenant)
            .param("id", depositId)
            .query { rs, _ ->
                Locked(
                    sessionNumber = s.number,
                    sessionStatus = s.status,
                    cashierId = s.cashierId,
                    branchId = s.branchId,
                    depositId = depositId,
                    transitAccountId = rs.getObject("debit_account_id", UUID::class.java),
                    amount = rs.getLong("amount"),
                    slipReference = rs.getString("slip_reference"),
                    status = CashDepositStatus.valueOf(rs.getString("status")),
                    inTransit = rs.getBoolean("in_transit"),
                    depositDate = rs.getObject("deposit_date", LocalDate::class.java),
                    createdBy = rs.getObject("created_by", UUID::class.java),
                    version = rs.getLong("version"),
                )
            }.single()
    }

    private fun setDepositStatus(
        locked: Locked,
        from: CashDepositStatus,
        to: CashDepositStatus,
        now: java.time.OffsetDateTime,
        user: UUID,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE cash_deposit SET status = :to, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = :from",
                ).param("to", to.name)
                .param("now", now)
                .param("user", user)
                .param("tenant", TenantContext.require())
                .param("id", locked.depositId)
                .param("version", locked.version)
                .param("from", from.name)
                .update()
        check(updated == 1) { "the deposit was locked, so the conditional update must find it" }
    }

    /** 15b's transaction-level advisory lock on (tenant, cashier): what a cashier owes is written and read under it. */
    private fun lockCashier(cashier: UUID) {
        jdbc
            .sql("SELECT pg_advisory_xact_lock(hashtextextended('sales.shortage-repayment:' || :tenant || ':' || :cashier, 0))")
            .param("tenant", TenantContext.require().toString())
            .param("cashier", cashier.toString())
            .query { _, _ -> 1 }
            .single()
    }

    private class Raw(
        val id: UUID,
        val version: Long,
        val sessionId: UUID,
        val sessionNumber: String,
        val branchId: UUID,
        val cashierId: UUID,
        val depositDate: LocalDate,
        val amount: Long,
        val slip: String,
        val status: CashDepositStatus,
        val inTransit: Boolean,
        val bankAccountId: UUID,
        val entryId: UUID,
    )

    /** The list's shape of [ids], in no particular order. */
    private fun items(
        ids: List<UUID>,
        session: CurrentSession,
    ): List<CashDepositListItem> {
        if (ids.isEmpty()) return emptyList()
        val raws =
            jdbc
                .sql(
                    "SELECT d.id, d.version, d.cash_session_id, s.number, s.branch_id, s.cashier_id, d.deposit_date, d.amount, " +
                        "d.slip_reference, d.status, d.in_transit, d.bank_account_id, d.entry_id FROM cash_deposit d " +
                        "JOIN cash_session s ON s.tenant_id = d.tenant_id AND s.id = d.cash_session_id " +
                        "WHERE d.tenant_id = :tenant AND d.id = ANY(:ids) ORDER BY d.id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    Raw(
                        id = rs.getObject("id", UUID::class.java),
                        version = rs.getLong("version"),
                        sessionId = rs.getObject("cash_session_id", UUID::class.java),
                        sessionNumber = rs.getString("number"),
                        branchId = rs.getObject("branch_id", UUID::class.java),
                        cashierId = rs.getObject("cashier_id", UUID::class.java),
                        depositDate = rs.getObject("deposit_date", LocalDate::class.java),
                        amount = rs.getLong("amount"),
                        slip = rs.getString("slip_reference"),
                        status = CashDepositStatus.valueOf(rs.getString("status")),
                        inTransit = rs.getBoolean("in_transit"),
                        bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
                        entryId = rs.getObject("entry_id", UUID::class.java),
                    )
                }.list()
        val today = BusinessDate.today(clock)
        val banks =
            if (DepositConfirmations.seesBanks(session)) bankAccounts.find(raws.map { it.bankAccountId }.distinct()) else emptyMap()
        val entries = postings.states(raws.map { it.entryId })
        val people = actors.namesOf(raws.map { it.cashierId }.toSet())
        val confirmed = reader.of(raws.map { it.id }, session)
        return raws.map { r ->
            val entry = checkNotNull(entries[r.entryId]) { "a deposit's entry exists (a foreign key)" }
            CashDepositListItem(
                id = r.id,
                version = r.version,
                session = CashDepositSessionRef(r.sessionId, r.sessionNumber, r.branchId, CashPerson(r.cashierId, people[r.cashierId])),
                depositDate = r.depositDate,
                ageDays = DepositConfirmations.ageDays(r.status, r.depositDate, today),
                amount = r.amount,
                slipReference = r.slip,
                status = r.status,
                inTransit = r.inTransit,
                bankAccount = banks[r.bankAccountId]?.let { CashBankAccountRef(it.id, it.name, it.bankName) },
                entry = CashEntryRef(entry.id, entry.number, entry.status),
                confirmation = confirmed[r.id].orEmpty().firstOrNull { it.status == ConfirmationStatus.REGISTRADA },
            )
        }
    }

    private fun item(
        depositId: UUID,
        session: CurrentSession,
    ): CashDepositListItem = items(listOf(depositId), session).single()

    /** E3: each named dimension an active value of the company, shared until the commit (as a close's, UC-POS-005 E9). */
    private fun checkDimensions(command: ConfirmationCommand) {
        val wanted =
            listOfNotNull(
                command.costCenterId?.let { DimensionKind.COST_CENTER to it },
                command.businessLineId?.let { DimensionKind.BUSINESS_LINE to it },
                command.projectId?.let { DimensionKind.PROJECT to it },
            )
        if (wanted.isEmpty()) return
        val values = dimensions.findAll(wanted.associate { (kind, value) -> kind to listOf(value) }, forShare = true)
        val errors =
            wanted.mapNotNull { (kind, value) ->
                val found = values[kind]?.get(value)
                val name = CashSessionService.DIMENSION_FIELD.getValue(kind)
                when {
                    found == null -> FieldError(name, FieldErrorCode.REFERENCE_NOT_FOUND)
                    !found.active -> FieldError(name, FieldErrorCode.REFERENCE_INACTIVE)
                    else -> null
                }
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    private fun requireReconcile(session: CurrentSession) {
        if (DepositConfirmations.BANK_RECONCILE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to DepositConfirmations.BANK_RECONCILE))
        }
    }

    private fun severityOf(
        kind: ConfirmationKind,
        difference: Long,
    ) = if (kind == ConfirmationKind.NO_ACREDITADO || difference != 0L) AuditSeverity.CRITICAL else AuditSeverity.INFO

    private fun samePerson(role: String) = ApiException(PosErrorCode.POS_CONFIRMATION_SAME_PERSON, mapOf("role" to role))

    private fun field(
        name: String,
        code: FieldErrorCode,
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(name, code)))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val ENTITY = "cash_deposit"
        const val CURRENCY = "GTQ"
        const val ROLE_CASHIER = "CASHIER"
        const val ROLE_DEPOSITOR = "DEPOSITOR"
        const val ROLE_CASH_OVERAGE = "CASH_OVERAGE"
        const val ROLE_SHORTAGE_RECEIVABLE = "CASH_SHORTAGE_RECEIVABLE"
        const val ROLE_CASH_DIFFERENCE = "CASH_DIFFERENCE"
        const val STATEMENT_LINE_ID = "statementLineId"
        const val SHORTAGE_BEARER = "shortageBearer"
        const val REASON = "reason"
        const val DATE = "date"
        const val MAX_CONCEPT = 200
        val WORDS =
            mapOf(
                ROLE_CASH_OVERAGE to "Sobrante",
                ROLE_SHORTAGE_RECEIVABLE to "Faltante a cargo del cajero",
                ROLE_CASH_DIFFERENCE to "Faltante a cargo de la empresa",
            )
    }
}

@RestController
@Tag(name = "POS")
internal class CashDepositConfirmationController(
    private val service: CashDepositConfirmationService,
    private val idempotency: Idempotency,
) {
    // UC-POS-023: offset paging, default `depositDate` ascending (oldest first), then the id.
    private val listSpec =
        ListSpec(
            sortable = setOf("depositDate", "amount"),
            defaultSort = listOf(SortKey("depositDate")),
            filters = setOf(STATUS, BRANCH_ID, BANK_ACCOUNT_ID, FROM, TO, MIN_AGE_DAYS),
        )

    @AuthenticatedOnly
    @PostMapping("$DEPOSITS/{id}/confirmations")
    @Operation(
        operationId = "confirmCashDeposit",
        summary =
            "UC-POS-021: Confirm a deposit in transit from a bank statement's credit line (matched in the same act) or as never " +
                "credited, which posts its entry (bank.reconcile; never the deposit's author nor the session's cashier)",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The deposit, confirmed",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = CashDepositListItem::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ConfirmCashDepositRequest::class))])
    fun confirm(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val deposit = uuid(id)
        val command = parse(body)
        return idempotency
            .run(key, "POST", "$DEPOSITS/$deposit/confirmations", body, session.userId) {
                val confirmed = service.confirm(deposit, command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$DEPOSITS?status=CONFIRMADO", HttpHeaders.ETAG to IfMatch.etag(confirmed.version)),
                    confirmed,
                )
            }.toResponseEntity()
    }

    @AuthenticatedOnly
    @PostMapping("$CONFIRMATIONS/{id}/void")
    @Operation(
        operationId = "voidCashDepositConfirmation",
        summary =
            "UC-POS-022: Void a deposit's confirmation, which reverses its entry and puts the deposit back in transit " +
                "(bank.reconcile; neither its author nor the session's cashier)",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = VoidCashDepositConfirmationRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The confirmation's version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashDepositListItem> {
        val confirmation = uuid(id)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true)
        fields.validate() // E3
        val version = IfMatch.parse(ifMatch) // E8
        val answer = service.void(confirmation, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(answer.version)).body(answer)
    }

    @AuthenticatedOnly
    @GetMapping(DEPOSITS)
    @Operation(
        operationId = "listCashDeposits",
        summary = "UC-POS-023: List the company's cash deposits, by default those in transit oldest first (cash.read or bank.reconcile)",
    )
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = CashDepositStatus::class)))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BANK_ACCOUNT_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = MIN_AGE_DAYS, `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "0", maximum = "3650"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`depositDate`, `amount`, with `-` for descending; default `depositDate`",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<CashDepositListItem> {
        val list = listSpec.parse(request.parameterMap)
        val statuses =
            list.filter(STATUS).map { value -> CashDepositStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val branch = single(list, BRANCH_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }
        val bank = single(list, BANK_ACCOUNT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BANK_ACCOUNT_ID) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val minAge =
            single(list, MIN_AGE_DAYS)?.let { text -> text.toIntOrNull()?.takeIf { it in 0..MAX_AGE_DAYS } ?: throw invalid(MIN_AGE_DAYS) }
        return service.list(list, DepositFilter(statuses, branch, bank, from, to, minAge), session)
    }

    /** UC-POS-021 E3: every fault of the body in one answer (the bearer and the reason against the line's amount come later). */
    private fun parse(body: JsonNode?): ConfirmationCommand {
        val fields = JsonBody.of(body, KIND, LINE, DATE, BEARER, REASON, COST_CENTER_ID, BUSINESS_LINE_ID, PROJECT_ID)
        val extra = mutableListOf<FieldError>()
        val kindText = fields.string(KIND, required = true, maxLength = MAX_ENUM)
        val kind = kindText?.let { text -> ConfirmationKind.entries.firstOrNull { it.name == text } }
        if (kindText != null && kind == null) {
            extra += FieldError(KIND, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to ConfirmationKind.entries.map { it.name }))
        }
        val lineSent = body?.get(LINE)?.isNull == false
        val dateSent = body?.get(DATE)?.isNull == false
        // The line and its date: ACREDITADO only, the line required there.
        val line =
            when {
                kind == ConfirmationKind.NO_ACREDITADO && lineSent ->
                    null.also {
                        extra +=
                            FieldError(LINE, FieldErrorCode.NOT_ALLOWED_VALUE)
                    }
                kind == ConfirmationKind.ACREDITADO -> fields.uuid(LINE)
                else -> fields.optionalUuid(LINE)
            }
        val date =
            when {
                kind == ConfirmationKind.NO_ACREDITADO && dateSent ->
                    null.also {
                        extra +=
                            FieldError(DATE, FieldErrorCode.NOT_ALLOWED_VALUE)
                    }
                dateSent -> fields.date(DATE)
                else -> null
            }
        val bearerText = fields.string(BEARER, required = false, maxLength = MAX_ENUM)
        val bearer = bearerText?.let { text -> ShortageBearer.entries.firstOrNull { it.name == text } }
        if (bearerText != null && bearer == null) {
            extra += FieldError(BEARER, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to ShortageBearer.entries.map { it.name }))
        }
        val reason = fields.string(REASON, required = false, maxLength = MAX_REASON, trim = true, singleLine = true)
        val costCenter = fields.optionalUuid(COST_CENTER_ID)
        val businessLine = fields.optionalUuid(BUSINESS_LINE_ID)
        val project = fields.optionalUuid(PROJECT_ID)
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return ConfirmationCommand(checkNotNull(kind), line, date, bearer, reason, costCenter, businessLine, project)
    }

    private fun single(
        list: ListRequest,
        name: String,
    ): String? =
        list.filter(name).let {
            if (it.size > 1) throw invalid(name)
            it.firstOrNull()
        }

    private fun date(
        list: ListRequest,
        name: String,
    ): LocalDate? = single(list, name)?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name) }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val DEPOSITS = "/api/v1/cash-deposits"
        const val CONFIRMATIONS = "/api/v1/cash-deposit-confirmations"
        const val STATUS = "status"
        const val BRANCH_ID = "branchId"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val FROM = "from"
        const val TO = "to"
        const val MIN_AGE_DAYS = "minAgeDays"
        const val KIND = "kind"
        const val LINE = "statementLineId"
        const val DATE = "date"
        const val BEARER = "shortageBearer"
        const val REASON = "reason"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val PROJECT_ID = "projectId"
        const val MAX_ENUM = 20
        const val MAX_REASON = 500
        const val MAX_AGE_DAYS = 3650
    }
}
