package com.bbacore.treasury.tre

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.ControlledAccounts
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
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
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankMovementHolds
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.VoucherKind
import com.bbacore.treasury.rec.LineClaims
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
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

// ---- models -----------------------------------------------------------------------------------------------------------------

/**
 * The bank's own movements (BR-TRE-004), with the entry type each posts and whether it brings money into the bank account it is
 * recorded on (BR-TRE-006). A transfer takes money out of its sending account and into its receiving one.
 */
internal enum class BankMovementKind(
    val entryType: String,
    val moneyIn: Boolean,
) {
    DEPOSITO("IN", true),
    NOTA_CREDITO_BANCARIA("IN", true),
    NOTA_DEBITO_BANCARIA("EG", false),
    TRANSFERENCIA("TB", false),
    ;

    /** BR-TRE-018: the kind of voucher its reference is unique within, on each bank account it touches. */
    val voucherKind: VoucherKind
        get() =
            when (this) {
                DEPOSITO -> VoucherKind.DEPOSITO
                NOTA_CREDITO_BANCARIA -> VoucherKind.NOTA_CREDITO
                NOTA_DEBITO_BANCARIA -> VoucherKind.NOTA_DEBITO
                TRANSFERENCIA -> VoucherKind.TRANSFERENCIA
            }
}

internal enum class BankMovementStatus { REGISTRADO, ANULADO }

@Schema(description = "A bank account as a movement shows it")
internal data class MovementBankAccountRef(
    val id: UUID,
    val name: String,
    val bankName: String,
    val active: Boolean,
)

@Schema(description = "The account on the other side of a deposit or a bank note")
internal data class MovementAccountRef(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "The movement's journal entry")
internal data class MovementEntryRef(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"]) val status: String,
)

@Schema(description = "The reversal of the movement's entry, once voided")
internal data class MovementReversalRef(
    val id: UUID,
    val number: String,
)

@Schema(description = "A bank movement of the company (UC-TRE-005..008)")
internal data class BankMovementResponse(
    val id: UUID,
    val kind: BankMovementKind,
    val bankAccount: MovementBankAccountRef,
    val destinationBankAccount: MovementBankAccountRef?,
    val counterpartAccount: MovementAccountRef?,
    val date: LocalDate,
    @field:Schema(description = "Cents, above zero") val amount: Long,
    val bankReference: String,
    val concept: String,
    val branch: DimensionRef?,
    val costCenter: DimensionRef?,
    val businessLine: DimensionRef?,
    val project: DimensionRef?,
    val status: BankMovementStatus,
    val entry: MovementEntryRef,
    val reversal: MovementReversalRef?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: UUID?,
    @field:Schema(description = "The name of the person who voided it, when known") val voidedByName: String?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    @field:Schema(description = "Only in the answer of UC-TRE-012: the match of the statement line it was recorded from")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val match: MovementMatchRef? = null,
)

@Schema(description = "The match a movement recorded from a statement line made (UC-TRE-012)")
internal data class MovementMatchRef(
    val id: UUID,
)

@Schema(description = "The body of UC-TRE-007")
internal data class BankMovementRequest(
    val kind: BankMovementKind,
    val bankAccountId: UUID,
    val date: LocalDate,
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000") val amount: Long,
    @field:Schema(maxLength = 30) val bankReference: String,
    @field:Schema(maxLength = 200) val concept: String,
    @field:Schema(description = "A deposit's or a bank note's other side (BR-TRE-005); not sent for a transfer") val counterpartAccountId:
        UUID?,
    @field:Schema(description = "A transfer's receiving bank account; sent for a transfer only") val destinationBankAccountId: UUID?,
    val branchId: UUID?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

@Schema(description = "The body of UC-TRE-008")
internal data class VoidBankMovementRequest(
    @field:Schema(maxLength = 200) val reason: String,
)

/** A valid body of UC-TRE-007. */
internal class BankMovementCommand(
    val kind: BankMovementKind,
    val bankAccountId: UUID,
    val date: LocalDate,
    val amount: Long,
    val bankReference: String,
    val concept: String,
    val counterpartAccountId: UUID?,
    val destinationBankAccountId: UUID?,
    val dimensions: Map<DimensionKind, UUID>,
    /** The statement line it is recorded from (UC-TRE-012, BR-TRE-016), null for UC-TRE-007. */
    val statementLineId: UUID? = null,
)

/** The filters of UC-TRE-005, already checked by the controller. */
internal class MovementFilter(
    val bankAccountId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val kinds: List<BankMovementKind>,
    val statuses: List<BankMovementStatus>,
)

// ---- service ----------------------------------------------------------------------------------------------------------------

/**
 * UC-TRE-005..008: the bank's own movements. Recording one posts its entry through `ledger.api.Postings` in the same transaction
 * (BR-TRE-006, ADR-0016); voiding one reverses it the same way. Lock order of a record: the bank accounts (`FOR NO KEY UPDATE`,
 * in id order: the first movement marks them), the other account (shared), then what the posting locks (accounts, dimension
 * values, the period shared, the number). Of a void: the movement, then the period shared and the entry (`Postings.voidFor`). A
 * close of the period takes it exclusively and so waits for both, or makes them wait.
 */
@Service
internal class BankMovementService(
    private val jdbc: JdbcClient,
    private val accounts: Accounts,
    /** Since slice 12a stage 3: the accounts of `inventory`'s nodes and products (BR-INV-015, BR-TRE-005 as widened). */
    private val controlled: List<ControlledAccounts>,
    private val dimensions: Dimensions,
    private val postings: Postings,
    private val claims: LineClaims,
    /** Since slice 14b: BR-TRE-018, the movement's reference on each bank account it touches. */
    private val references: BankReferences,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
    /** Since slice 15c: what an upper module holds against a void (BR-SAL-037); none in a module's own tests. */
    private val holds: ObjectProvider<BankMovementHolds>,
) {
    private class Row(
        val id: UUID,
        val kind: BankMovementKind,
        val bankAccountId: UUID,
        val destinationBankAccountId: UUID?,
        val counterpartAccountId: UUID?,
        val date: LocalDate,
        val amount: Long,
        val bankReference: String,
        val concept: String,
        val dimensions: Map<DimensionKind, UUID?>,
        val status: BankMovementStatus,
        val entryId: UUID,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID?,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    private class BankRow(
        val id: UUID,
        val name: String,
        val bankName: String,
        val ledgerAccountId: UUID,
        val active: Boolean,
        val hasMovements: Boolean,
    )

    /** UC-TRE-005. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: MovementFilter,
    ): ListResponse<BankMovementResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.bankAccountId?.let {
            conditions += "(bank_account_id = :account OR destination_bank_account_id = :account)"
            params["account"] = it
        }
        filter.from?.let {
            conditions += "movement_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "movement_date <= :to"
            params["to"] = it
        }
        // A single value goes to SQL as `=`; every value is no filter.
        filter.kinds.distinct().takeIf { it.size in 1 until BankMovementKind.entries.size }?.let {
            conditions += "kind = ANY(:kinds)"
            params["kinds"] = SqlArrayValue("text", *it.map { k -> k.name }.toTypedArray())
        }
        filter.statuses.distinct().singleOrNull()?.let {
            conditions += "status = :status"
            params["status"] = it.name
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "date" -> "movement_date"
                        "amount" -> "amount"
                        else -> error("not a sortable field: ${key.field}")
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM bank_movement WHERE ${conditions.joinToString(
                        " AND ",
                    )} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size)), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-TRE-006. */
    @Transactional(readOnly = true)
    fun get(id: UUID): BankMovementResponse = responses(listOf(find(id, lock = false) ?: throw notFound())).single()

    /** UC-TRE-007. Runs in the transaction of the idempotent request. */
    @Transactional
    fun record(
        command: BankMovementCommand,
        session: CurrentSession,
    ): BankMovementResponse {
        val transfer = command.kind == BankMovementKind.TRANSFERENCIA
        val errors = mutableListOf<FieldError>()
        // E3: the bank accounts, locked in id order; a transfer to the same account is refused before reading.
        if (transfer && command.destinationBankAccountId == command.bankAccountId) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(DESTINATION_BANK_ACCOUNT_ID, FieldErrorCode.NOT_ALLOWED_VALUE)),
            )
        }
        val banks = lockBankAccounts(listOfNotNull(command.bankAccountId, command.destinationBankAccountId))
        listOfNotNull(BANK_ACCOUNT_ID to command.bankAccountId, command.destinationBankAccountId?.let { DESTINATION_BANK_ACCOUNT_ID to it })
            .forEach { (field, id) ->
                val bank = banks[id]
                when {
                    bank == null -> errors += FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)
                    !bank.active -> errors += FieldError(field, FieldErrorCode.REFERENCE_INACTIVE)
                }
            }
        // E4: the other account (BR-TRE-005), read shared; then the dimension values the movement names.
        command.counterpartAccountId?.let { id -> counterpartError(id)?.let { errors += FieldError(COUNTERPART_ACCOUNT_ID, it) } }
        val found = dimensions.findAll(command.dimensions.mapValues { listOf(it.value) })
        command.dimensions.forEach { (kind, id) ->
            if (found.getValue(kind)[id] == null) errors += FieldError(DIMENSION_FIELD.getValue(kind), FieldErrorCode.REFERENCE_NOT_FOUND)
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val now = clock.instant()
        val id = UuidV7.generate(now)
        // E10, BR-TRE-018: the reference once per bank account and kind of voucher, claimed on each account the movement touches.
        listOfNotNull(command.bankAccountId, command.destinationBankAccountId).forEach { account ->
            references.claim(
                account,
                command.kind.voucherKind,
                command.bankReference,
                DocumentRef(DocumentType.BANK_MOVEMENT, id),
                session.userId,
            )
        }

        // Step 5: the entry; line 1 is always the bank account the movement is recorded on (BR-TRE-006).
        val bank = banks.getValue(command.bankAccountId)
        val other =
            command.destinationBankAccountId?.let { banks.getValue(it).ledgerAccountId } ?: checkNotNull(command.counterpartAccountId)

        fun line(
            account: UUID,
            debit: Boolean,
        ) = PostingLine(
            accountId = account,
            debit = if (debit) command.amount else 0,
            credit = if (debit) 0 else command.amount,
            branchId = command.dimensions[DimensionKind.BRANCH],
            costCenterId = command.dimensions[DimensionKind.COST_CENTER],
            businessLineId = command.dimensions[DimensionKind.BUSINESS_LINE],
            projectId = command.dimensions[DimensionKind.PROJECT],
        )
        // Slice 13b: a movement recorded from a statement line is matched with it in the line's month (BR-TRE-015), so it posts on
        // its own date or not at all; one typed by hand posts late when its month is closed (BR-JRN-018, Postings.post).
        if (command.statementLineId != null) postings.checkPeriod(command.date)
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.BANK_MOVEMENT, id),
                    purpose = PostingPurpose.MAIN,
                    type = command.kind.entryType,
                    date = command.date,
                    concept = command.concept,
                    reference = command.bankReference,
                    lines = listOf(line(bank.ledgerAccountId, command.kind.moneyIn), line(other, !command.kind.moneyIn)),
                    actor = session.userId,
                ),
            )
        // BR-TRE-002: the first movement of a bank account keeps its ledger account its own from now on.
        jdbc
            .sql(
                "UPDATE bank_account SET has_movements = true, updated_at = :now, updated_by = :user, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = ANY(:ids) AND NOT has_movements",
            ).param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *banks.keys.toTypedArray()))
            .update()
        jdbc
            .sql(
                "INSERT INTO bank_movement (id, tenant_id, kind, bank_account_id, destination_bank_account_id, counterpart_account_id, " +
                    "movement_date, amount, bank_reference, concept, branch_id, cost_center_id, business_line_id, project_id, entry_id, " +
                    "statement_line_id, created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :kind, :bank, :destination, " +
                    ":counterpart, :date, :amount, :reference, :concept, :branch, :costCenter, :businessLine, :project, :entry, :line, " +
                    ":now, :user, :now, :user)",
            ).param("id", id)
            .param("line", command.statementLineId)
            .param("tenant", TenantContext.require())
            .param("kind", command.kind.name)
            .param("bank", command.bankAccountId)
            .param("destination", command.destinationBankAccountId)
            .param("counterpart", command.counterpartAccountId)
            .param("date", command.date)
            .param("amount", command.amount)
            .param("reference", command.bankReference)
            .param("concept", command.concept)
            .param("branch", command.dimensions[DimensionKind.BRANCH])
            .param("costCenter", command.dimensions[DimensionKind.COST_CENTER])
            .param("businessLine", command.dimensions[DimensionKind.BUSINESS_LINE])
            .param("project", command.dimensions[DimensionKind.PROJECT])
            .param("entry", entry.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "bank_movement.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOfNotNull(
                        "kind" to command.kind.name,
                        "bankAccount" to bank.name,
                        "destinationBankAccount" to command.destinationBankAccountId?.let { banks.getValue(it).name },
                        "amount" to command.amount,
                        "bankReference" to command.bankReference,
                        "entry" to entry.number,
                    ),
            ),
        )
        return get(id)
    }

    /** UC-TRE-008. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): BankMovementResponse {
        val row = find(id, lock = true) ?: throw notFound() // E2
        refuseVoidByAuthor(DocumentType.BANK_MOVEMENT, row.createdBy, session.userId) // E8, BR-APR-007
        if (row.status != BankMovementStatus.REGISTRADO) {
            throw ApiException(TreErrorCode.TRE_MOVEMENT_STATUS_INVALID, mapOf("status" to row.status.name)) // E3
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E6
        holds.orderedStream().forEach { it.refuseVoid(id) } // E10, BR-SAL-037: a live fee note names it
        val voided = postings.voidFor(DocumentRef(DocumentType.BANK_MOVEMENT, id), reason, session.userId) // E4: a closed period
        check(voided.size == 1) { "a registered movement has exactly one live entry (the database checks it at commit)" }
        // BR-TRE-016: a movement recorded from a line frees it (the claim's row locked, never the line).
        claims.release(DocumentRef(DocumentType.BANK_MOVEMENT, id), session.userId)
        // BR-TRE-018: the void frees its reference.
        references.release(DocumentRef(DocumentType.BANK_MOVEMENT, id), session.userId)
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE bank_movement SET status = 'ANULADO', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'REGISTRADO'",
                ).param("reason", reason)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the movement was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "bank_movement.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to BankMovementStatus.REGISTRADO.name, "entry" to voided.single().number),
                after =
                    mapOf(
                        "status" to BankMovementStatus.ANULADO.name,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
            ),
        )
        return get(id)
    }

    /**
     * BR-TRE-005: an active posting account, not a bank account's, not named by any system role (since 2026-11-26, increment 7d, the
     * cash account included: cash reaches a bank only through a cash session's deposit, BR-POS-002), and not in the group of a
     * receivables, suppliers or inventory account; since slice 12a stage 3 not an account a catalogue node or a product names, nor one in
     * the group of one named as inventory (BR-INV-015; the application's alone, as the group clause). The database refuses a role's
     * account too (bank_movement_guard, V20261126100300).
     */
    private fun counterpartError(id: UUID): FieldErrorCode? {
        val account = accounts.find(listOf(id), forShare = true)[id] ?: return FieldErrorCode.REFERENCE_NOT_FOUND
        val bankLedger =
            jdbc
                .sql("SELECT count(*) FROM bank_account WHERE tenant_id = :tenant AND ledger_account_id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query(Long::class.java)
                .single() > 0
        val roleOrGroup = account.systemRoles.isNotEmpty() || account.subledgerGroup
        // Since slice 14c-3 (BR-TRE-005 as widened, BR-TRE-019): not a petty-cash fund's account either.
        val fundAccount =
            jdbc
                .sql("SELECT EXISTS (SELECT 1 FROM petty_cash_fund WHERE tenant_id = :tenant AND account_id = :id)")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query(Boolean::class.java)
                .single()
        // Since slice 12a stage 3 (BR-INV-015): not an account a node or a product names, nor in the group of one named as inventory.
        val itemAccount = controlled.any { id in it.controlledAmong(listOf(id)) }
        return when {
            account.role != "POSTING" || bankLedger || fundAccount || roleOrGroup || itemAccount -> FieldErrorCode.REFERENCE_NOT_ALLOWED
            account.status != "ACTIVE" -> FieldErrorCode.REFERENCE_INACTIVE
            else -> null
        }
    }

    private fun lockBankAccounts(ids: List<UUID>): Map<UUID, BankRow> =
        jdbc
            .sql(
                "SELECT id, name, bank_name, ledger_account_id, active, has_movements FROM bank_account " +
                    "WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ ->
                BankRow(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("name"),
                    rs.getString("bank_name"),
                    rs.getObject("ledger_account_id", UUID::class.java),
                    rs.getBoolean("active"),
                    rs.getBoolean("has_movements"),
                )
            }.list()
            .associateBy { it.id }

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM bank_movement WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            kind = BankMovementKind.valueOf(rs.getString("kind")),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            destinationBankAccountId = rs.getObject("destination_bank_account_id", UUID::class.java),
            counterpartAccountId = rs.getObject("counterpart_account_id", UUID::class.java),
            date = rs.getObject("movement_date", LocalDate::class.java),
            amount = rs.getLong("amount"),
            bankReference = rs.getString("bank_reference"),
            concept = rs.getString("concept"),
            dimensions = DIMENSION_COLUMN.mapValues { (_, column) -> rs.getObject(column, UUID::class.java) },
            status = BankMovementStatus.valueOf(rs.getString("status")),
            entryId = rs.getObject("entry_id", UUID::class.java),
            voidReason = rs.getString("void_reason"),
            voidedAt = rs.instantOrNull("voided_at"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    /** The page's rows with what they name, in one read per kind of reference. */
    private fun responses(rows: List<Row>): List<BankMovementResponse> {
        if (rows.isEmpty()) return emptyList()
        val bankIds = rows.flatMap { listOfNotNull(it.bankAccountId, it.destinationBankAccountId) }.distinct()
        val banks =
            jdbc
                .sql("SELECT id, name, bank_name, active FROM bank_account WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                .param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *bankIds.toTypedArray()))
                .query { rs, _ ->
                    MovementBankAccountRef(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("name"),
                        rs.getString("bank_name"),
                        rs.getBoolean("active"),
                    )
                }.list()
                .associateBy { it.id }
        val others = accounts.find(rows.mapNotNull { it.counterpartAccountId }.distinct())
        val values = dimensions.findAll(DIMENSION_COLUMN.keys.associateWith { kind -> rows.mapNotNull { it.dimensions[kind] }.distinct() })
        val entries = postings.states(rows.map { it.entryId })
        val people = actors.namesOf(rows.mapNotNull { it.voidedBy }.toSet())
        return rows.map { row ->
            val entry = checkNotNull(entries[row.entryId]) { "a movement's entry exists (a foreign key)" }

            fun value(kind: DimensionKind) = row.dimensions[kind]?.let { values.getValue(kind)[it] }
            BankMovementResponse(
                id = row.id,
                kind = row.kind,
                bankAccount = banks.getValue(row.bankAccountId),
                destinationBankAccount = row.destinationBankAccountId?.let { banks.getValue(it) },
                counterpartAccount =
                    row.counterpartAccountId?.let {
                        others.getValue(it).let { a ->
                            MovementAccountRef(a.id, a.code, a.name)
                        }
                    },
                date = row.date,
                amount = row.amount,
                bankReference = row.bankReference,
                concept = row.concept,
                branch = value(DimensionKind.BRANCH),
                costCenter = value(DimensionKind.COST_CENTER),
                businessLine = value(DimensionKind.BUSINESS_LINE),
                project = value(DimensionKind.PROJECT),
                status = row.status,
                entry = MovementEntryRef(entry.id, entry.number, entry.status),
                reversal = entry.reversalId?.let { MovementReversalRef(it, checkNotNull(entry.reversalNumber)) },
                voidReason = row.voidReason,
                voidedAt = row.voidedAt,
                voidedBy = row.voidedBy,
                voidedByName = row.voidedBy?.let { people[it] },
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun mapOfNotNull(vararg pairs: Pair<String, Any?>): Map<String, Any?> = pairs.filter { it.second != null }.toMap()

    companion object {
        const val ENTITY = "bank_movement"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val DESTINATION_BANK_ACCOUNT_ID = "destinationBankAccountId"
        const val COUNTERPART_ACCOUNT_ID = "counterpartAccountId"

        /** The body field of each dimension kind, in the order of the journal's lines. */
        val DIMENSION_FIELD =
            linkedMapOf(
                DimensionKind.BRANCH to "branchId",
                DimensionKind.COST_CENTER to "costCenterId",
                DimensionKind.BUSINESS_LINE to "businessLineId",
                DimensionKind.PROJECT to "projectId",
            )
        private val DIMENSION_COLUMN =
            linkedMapOf(
                DimensionKind.BRANCH to "branch_id",
                DimensionKind.COST_CENTER to "cost_center_id",
                DimensionKind.BUSINESS_LINE to "business_line_id",
                DimensionKind.PROJECT to "project_id",
            )
        private const val COLUMNS =
            "id, kind, bank_account_id, destination_bank_account_id, counterpart_account_id, movement_date, amount, bank_reference, " +
                "concept, branch_id, cost_center_id, business_line_id, project_id, status, entry_id, void_reason, voided_at, voided_by, " +
                "version, created_at, created_by, updated_at, updated_by"
    }
}

// ---- controller -------------------------------------------------------------------------------------------------------------

@RestController
@RequestMapping("/api/v1/bank-movements")
@Tag(name = "TRE")
internal class BankMovementController(
    private val movements: BankMovementService,
    private val idempotency: Idempotency,
) {
    // UC-TRE-005: offset paging, default `-date`, sortable by `date` and `amount`.
    private val listSpec =
        ListSpec(
            sortable = setOf("date", "amount"),
            defaultSort = listOf(SortKey("date", descending = true)),
            filters = setOf(BANK_ACCOUNT_ID, FROM, TO, KIND, STATUS),
        )

    @RequiresPermission(TrePermissions.BANK_READ)
    @GetMapping
    @Operation(operationId = "listBankMovements", summary = "UC-TRE-005: List the bank movements")
    @Parameter(
        name = BANK_ACCOUNT_ID,
        `in` = ParameterIn.QUERY,
        description = "Recorded on it, or a transfer into it",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = KIND, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = BankMovementKind::class)))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = BankMovementStatus::class)))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`date`, `amount`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<BankMovementResponse> {
        val list = listSpec.parse(request.parameterMap)
        if (list.offset + list.size > MAX_ROWS_DEEP) throw invalid("page")
        val account = single(list, BANK_ACCOUNT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BANK_ACCOUNT_ID) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val kinds = list.filter(KIND).map { value -> BankMovementKind.entries.firstOrNull { it.name == value } ?: throw invalid(KIND) }
        val statuses =
            list.filter(STATUS).map { value ->
                BankMovementStatus.entries.firstOrNull { it.name == value }
                    ?: throw invalid(STATUS)
            }
        return movements.list(list, MovementFilter(account, from, to, kinds, statuses))
    }

    @RequiresPermission(TrePermissions.BANK_READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getBankMovement", summary = "UC-TRE-006: See a bank movement")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<BankMovementResponse> = answer(movements.get(uuid(id)))

    @RequiresPermission(TrePermissions.BANK_MOVEMENT_CREATE)
    @PostMapping
    @Operation(
        operationId = "recordBankMovement",
        summary = "UC-TRE-007: Record a bank movement, which posts its entry",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new movement",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = BankMovementResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BankMovementRequest::class))])
    fun record(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        return idempotency
            .run(key, "POST", "/api/v1/bank-movements", body, session.userId) {
                val created = movements.record(command, session)
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/bank-movements/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(TrePermissions.BANK_MOVEMENT_VOID)
    @PostMapping("/{id}/void")
    @Operation(operationId = "voidBankMovement", summary = "UC-TRE-008: Void a bank movement, which reverses its entry")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = VoidBankMovementRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BankMovementResponse> {
        val movementId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = REASON_LENGTH, trim = true, singleLine = true)
        fields.validate()
        return answer(movements.void(movementId, version, reason.orEmpty(), session))
    }

    /** UC-TRE-007 E2: every fault of the body in one answer; the reference fields follow the kind. */
    private fun parse(body: JsonNode?): BankMovementCommand {
        val fields =
            JsonBody.of(
                body,
                KIND,
                BANK_ACCOUNT_ID,
                DATE,
                AMOUNT,
                BANK_REFERENCE,
                CONCEPT,
                COUNTERPART_ACCOUNT_ID,
                DESTINATION_BANK_ACCOUNT_ID,
                *BankMovementService.DIMENSION_FIELD.values.toTypedArray(),
            )
        val extra = mutableListOf<FieldError>()
        val kindText = fields.string(KIND, required = true, maxLength = 30)
        val kind =
            kindText?.let { value ->
                BankMovementKind.entries.firstOrNull { it.name == value }
                    ?: null.also {
                        extra +=
                            FieldError(
                                KIND,
                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                mapOf(
                                    "allowed" to BankMovementKind.entries.map { k -> k.name },
                                ),
                            )
                    }
            }
        val bankAccount = fields.uuid(BANK_ACCOUNT_ID)
        val date = fields.date(DATE)
        val amount = fields.integer(AMOUNT, 1, MAX_AMOUNT)
        val reference = fields.string(BANK_REFERENCE, required = true, maxLength = REFERENCE_LENGTH, trim = true, singleLine = true)
        val concept = fields.string(CONCEPT, required = true, maxLength = CONCEPT_LENGTH, trim = true, singleLine = true)
        var counterpart: UUID? = null
        var destination: UUID? = null
        if (kind != null) {
            val transfer = kind == BankMovementKind.TRANSFERENCIA
            val (wanted, refused) =
                if (transfer) {
                    DESTINATION_BANK_ACCOUNT_ID to COUNTERPART_ACCOUNT_ID
                } else {
                    COUNTERPART_ACCOUNT_ID to
                        DESTINATION_BANK_ACCOUNT_ID
                }
            if (fields.has(refused)) extra += FieldError(refused, FieldErrorCode.UNKNOWN_FIELD)
            val id = fields.uuid(wanted)
            if (transfer) destination = id else counterpart = id
        }
        val dimensions =
            BankMovementService.DIMENSION_FIELD
                .mapNotNull { (dimension, field) ->
                    fields.optionalUuid(field)?.let { dimension to it }
                }.toMap()
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return BankMovementCommand(
            kind = checkNotNull(kind),
            bankAccountId = checkNotNull(bankAccount),
            date = checkNotNull(date),
            amount = checkNotNull(amount),
            bankReference = checkNotNull(reference),
            concept = checkNotNull(concept),
            counterpartAccountId = counterpart,
            destinationBankAccountId = destination,
            dimensions = dimensions,
        )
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
    ): LocalDate? =
        single(list, name)?.let {
            if (!DATE_FORMAT.matches(it)) throw invalid(name)
            runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
        }

    private fun answer(movement: BankMovementResponse): ResponseEntity<BankMovementResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(movement.version)).body(movement)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val DESTINATION_BANK_ACCOUNT_ID = "destinationBankAccountId"
        const val COUNTERPART_ACCOUNT_ID = "counterpartAccountId"
        const val FROM = "from"
        const val TO = "to"
        const val KIND = "kind"
        const val STATUS = "status"
        const val DATE = "date"
        const val AMOUNT = "amount"
        const val BANK_REFERENCE = "bankReference"
        const val CONCEPT = "concept"
        const val REASON = "reason"
        const val REASON_LENGTH = 200
        const val REFERENCE_LENGTH = 30
        const val CONCEPT_LENGTH = 200
        const val MAX_AMOUNT = 1_000_000_000_000L
        const val MAX_ROWS_DEEP = 10_000
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
