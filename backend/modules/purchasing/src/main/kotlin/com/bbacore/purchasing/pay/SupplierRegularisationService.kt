package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundStatus
import com.bbacore.approval.api.RoundSummary
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.barredFor
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PAY-054..059 (slice 14d-2; BR-PAY-051, BR-PAY-052; c-69 c, c-84 a): a supplier's regularisation note. A `CARGO` note is what
 * the supplier owes the company (a debit balance on the role `SUPPLIER_DEBIT_BALANCES`, offset by a payment's `COMPENSACION`
 * line); an `ABONO` note is what the company owes the supplier (it adds to the payables, C-004, once approved, and a payment pays it
 * with a `REGULARIZACION` line). A note is requested by one person and approved or rejected by another through the approval
 * engine's one-step round (BR-APR-002), which posts its `AJ` entry through `ledger.api.Postings` in the same transaction
 * (ADR-0016); a posted one is voided by another person than its requester (BR-APR-007). Plain SQL with a lock and a conditional
 * update; the database keeps the same rules (migration `pay_supplier_regularisation`: `supplier_regularisation_guard` and the
 * deferred `supplier_regularisation_agrees`).
 *
 * Lock order (UseCase-PAY.md, "The payments' lock order"). Request: the supplier, the dimension values and the account `FOR SHARE`,
 * the `REG` counter. Approve and reject: the note, its round, the supplier, the accounts `FOR SHARE`, the posting. Void: the note,
 * the supplier, the void of the entry. A payment that names a note locks it before its invoices (the note, then its supplier).
 */
@Service
internal class SupplierRegularisationService(
    private val jdbc: JdbcClient,
    private val suppliers: Suppliers,
    private val accounts: Accounts,
    private val dimensions: Dimensions,
    private val approvals: Approvals,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val systemAccounts: SystemAccounts,
    private val noteAccounts: NoteAccountChecks,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val supplierId: UUID,
        val kind: RegularisationKind,
        val noteDate: LocalDate,
        val branchId: UUID,
        val accountId: UUID,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        val amount: Long,
        val reason: String,
        val status: RegularisationStatus,
        val roundId: UUID,
        val sideAccountId: UUID?,
        val entryId: UUID?,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    // ---- UC-PAY-057, UC-PAY-058 ---------------------------------------------------------------------------------------------------

    /** UC-PAY-057. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: RegularisationFilter,
        session: CurrentSession,
    ): ListResponse<SupplierRegularisationResponse> {
        val conditions = mutableListOf("n.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.supplierId?.let {
            conditions += "n.supplier_id = :supplier"
            params["supplier"] = it
        }
        filter.kind?.let {
            conditions += "n.kind = :kind"
            params["kind"] = it.name
        }
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "n.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *it.map { s -> s.name }.toTypedArray())
        }
        filter.from?.let {
            conditions += "n.note_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "n.note_date <= :to"
            params["to"] = it
        }
        if (filter.offsettable) {
            conditions += "n.status = 'CONTABILIZADA' AND n.amount > $HELD_SQL"
        }
        filter.q?.let {
            conditions += "(n.number ILIKE :q ESCAPE '\\' OR n.reason ILIKE :q ESCAPE '\\')"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        val direction = if (request.sort.first().descending) " DESC" else " ASC"
        val order =
            request.sort.joinToString(", ") { key: SortKey ->
                val d = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "noteDate" -> "n.note_date$d, n.number$d"
                    "number" -> "n.number$d"
                    "amount" -> "n.amount$d"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", n.id$direction"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM supplier_regularisation n WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size), session), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-PAY-058. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): SupplierRegularisationResponse = responses(listOf(find(id, lock = false) ?: throw notFound()), session).single()

    // ---- UC-PAY-054 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-054, in the transaction of the idempotent request. The step and flow numbers are the use case's. */
    @Transactional
    fun request(
        command: RegularisationCommand,
        session: CurrentSession,
    ): SupplierRegularisationResponse {
        val tenant = TenantContext.require()
        // Step 3: the supplier, locked (E3); a supplier from abroad has no notes until slice 16 (E4).
        val supplier =
            suppliers.lock(command.supplierId)
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(SUPPLIER_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        if (supplier.origin != SUPPLIER_LOCAL) throw ApiException(PayErrorCode.PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE)
        // Step 4: the date (E5), the dimension values and the account, shared (E6, E7, E8).
        val errors = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        if (command.noteDate.isAfter(today)) {
            errors += FieldError(NOTE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
        }
        if (command.noteDate.isBefore(MIN_NOTE_DATE)) {
            errors += FieldError(NOTE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_NOTE_DATE.toString()))
        }
        val dims = noteAccounts.dimensionsOf(command.branchId, command.costCenterId, command.businessLineId, command.projectId, errors)
        if (dims != null) noteAccounts.account(command.accountId, dims, errors)
        noteAccounts.throwIfAny(errors)
        // Step 5: the number, the round, the note.
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val number = numbers.next(SERIES, command.noteDate.year)
        val round = approvals.submit(Subject(SubjectType.SUPPLIER_REGULARISATION, id), session.userId)
        jdbc
            .sql(
                "INSERT INTO supplier_regularisation (id, tenant_id, number, supplier_id, kind, note_date, branch_id, account_id, " +
                    "cost_center_id, business_line_id, project_id, amount, reason, current_round_id, created_at, created_by, " +
                    "updated_at, updated_by) VALUES (:id, :tenant, :number, :supplier, :kind, :date, :branch, :account, :costCenter, " +
                    ":businessLine, :project, :amount, :reason, :round, :now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to tenant,
                    "number" to number,
                    "supplier" to command.supplierId,
                    "kind" to command.kind.name,
                    "date" to command.noteDate,
                    "branch" to command.branchId,
                    "account" to command.accountId,
                    "costCenter" to command.costCenterId,
                    "businessLine" to command.businessLineId,
                    "project" to command.projectId,
                    "amount" to command.amount,
                    "reason" to command.reason,
                    "round" to round.id,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_regularisation.request",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to RegularisationStatus.PENDIENTE_APROBACION.name,
                        "kind" to command.kind.name,
                        "supplier" to supplier.code,
                        "noteDate" to command.noteDate.toString(),
                        "amount" to command.amount,
                        "reason" to command.reason,
                    ),
            ),
        )
        return get(id, session)
    }

    // ---- UC-PAY-055 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-055. The step and flow numbers are the use case's. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): SupplierRegularisationResponse {
        // Step 3: the note, pending and at the version (E2, E3).
        val row = pending(id, expectedVersion)
        // Step 4: the engine applies BR-APR-002 and closes the one-step round (E4).
        approvals.approve(row.roundId, session.userId)
        // Step 5: the supplier, locked, then the accounts, shared: the chosen account is still usable with its dimensions and the
        // supplier-side account is the role's or the supplier's payables (E5, E6).
        val supplier = checkNotNull(suppliers.lock(row.supplierId)) { "a foreign key" }
        val side =
            when (row.kind) {
                RegularisationKind.CARGO -> sideRole(ROLE_DEBIT_BALANCES)
                RegularisationKind.ABONO -> supplier.payablesAccountId ?: sideRole(ROLE_SUPPLIERS)
            }
        val found = accounts.find(listOf(row.accountId, side).distinct(), forShare = true)
        val chosen = found[row.accountId]
        val sideAccount = found[side]
        if (chosen == null ||
            !chosen.usable ||
            chosen.requiredDimensions.any { required ->
                (required == "COST_CENTER" && row.costCenterId == null) ||
                    (required == "BUSINESS_LINE" && row.businessLineId == null) ||
                    (required == "PROJECT" && row.projectId == null)
            }
        ) {
            throw ApiException(PayErrorCode.PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED, mapOf("reason" to "INACTIVE"))
        }
        if (sideAccount == null || !sideAccount.usable) {
            throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to sideRoleName(row.kind)))
        }
        // Step 6: the entry, two lines for the amount: a CARGO note debits the supplier-side account and credits the chosen one, an
        // ABONO note the reverse; the supplier-side line carries the branch alone.
        val chosenLine = { debit: Long, credit: Long ->
            PostingLine(
                accountId = row.accountId,
                debit = debit,
                credit = credit,
                description = "Regularización ${row.number} · ${row.reason}".take(MAX_LINE_TEXT),
                branchId = row.branchId,
                costCenterId = row.costCenterId,
                businessLineId = row.businessLineId,
                projectId = row.projectId,
            )
        }
        val sideLine = { debit: Long, credit: Long ->
            PostingLine(
                accountId = side,
                debit = debit,
                credit = credit,
                description = "Regularización ${row.number} · ${supplier.code}".take(MAX_LINE_TEXT),
                branchId = row.branchId,
            )
        }
        val lines =
            when (row.kind) {
                RegularisationKind.CARGO -> listOf(sideLine(row.amount, 0), chosenLine(0, row.amount))
                RegularisationKind.ABONO -> listOf(chosenLine(row.amount, 0), sideLine(0, row.amount))
            }
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.SUPPLIER_REGULARISATION, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = row.noteDate,
                    concept = "Regularización ${row.number} · ${supplier.code} · ${row.reason}".take(MAX_CONCEPT),
                    reference = row.number,
                    lines = lines,
                    actor = session.userId,
                ),
            )
        setStatus(
            row,
            "status = 'CONTABILIZADA', entry_id = :entry, side_account_id = :side",
            mapOf("entry" to entry.id, "side" to side),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_regularisation.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to RegularisationStatus.CONTABILIZADA.name,
                        "kind" to row.kind.name,
                        "amount" to row.amount,
                        "entry" to entry.number,
                    ),
            ),
        )
        return get(id, session)
    }

    // ---- UC-PAY-056 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-056. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SupplierRegularisationResponse {
        val row = pending(id, expectedVersion)
        approvals.reject(row.roundId, session.userId, reason) // E3
        setStatus(row, "status = 'RECHAZADA'", emptyMap(), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_regularisation.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to RegularisationStatus.RECHAZADA.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id, session)
    }

    // ---- UC-PAY-059 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-059. The step and flow numbers are the use case's. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SupplierRegularisationResponse {
        val row = find(id, lock = true) ?: throw notFound()
        refuseVoidByAuthor(DocumentType.SUPPLIER_REGULARISATION, row.createdBy, session.userId) // E2, BR-APR-007: the requester
        if (row.status != RegularisationStatus.CONTABILIZADA) {
            throw ApiException(PayErrorCode.PAY_REGULARISATION_STATUS_INVALID, mapOf("status" to row.status.name)) // E3
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        checkNotNull(suppliers.lock(row.supplierId)) { "a foreign key" }
        // E4, BR-PAY-052: a payment pending approval or posted names the note.
        heldBy(row.id)?.let { throw ApiException(PayErrorCode.PAY_NOTE_HELD, mapOf("note" to row.number, "payment" to it)) }
        val voided = postings.voidFor(DocumentRef(DocumentType.SUPPLIER_REGULARISATION, id), reason, session.userId) // E5, E6
        check(voided.size == 1) { "a posted note has exactly one live entry (the database checks it at commit)" }
        setStatus(
            row,
            "status = 'ANULADA', void_reason = :reason, voided_at = :now, voided_by = :user",
            mapOf("reason" to reason),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_regularisation.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name, "entry" to voided.single().number),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to RegularisationStatus.ANULADA.name,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
            ),
        )
        return get(id, session)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** The number of a live payment that names the note, if any. */
    private fun heldBy(noteId: UUID): String? =
        jdbc
            .sql(
                "SELECT p.number FROM supplier_payment_line l JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND " +
                    "p.id = l.payment_id WHERE l.tenant_id = :tenant AND l.regularisation_id = :note AND " +
                    "p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') ORDER BY p.number LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("note", noteId)
            .query(String::class.java)
            .optional()
            .orElse(null)

    private fun sideRole(role: String): UUID =
        systemAccounts.accountForShare(role) ?: throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role))

    private fun sideRoleName(kind: RegularisationKind) = if (kind == RegularisationKind.CARGO) ROLE_DEBIT_BALANCES else ROLE_SUPPLIERS

    /** The note [id] locked, pending and at [expectedVersion] (UC-PAY-055 E2, E3; UC-PAY-056 E2, E4). */
    private fun pending(
        id: UUID,
        expectedVersion: Long,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.status != RegularisationStatus.PENDIENTE_APROBACION) {
            throw ApiException(PayErrorCode.PAY_REGULARISATION_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        return row
    }

    /** The status change of [row], which was locked; the version one higher. */
    private fun setStatus(
        row: Row,
        assignments: String,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE supplier_regularisation SET $assignments, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = :status",
                ).params(
                    params +
                        mapOf(
                            "now" to clock.instant().toSqlTimestamp(),
                            "user" to session.userId,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                            "status" to row.status.name,
                        ),
                ).update()
        check(updated == 1) { "the note was locked, so the conditional update must find it" }
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM supplier_regularisation n WHERE n.tenant_id = :tenant AND n.id = :id" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            supplierId = rs.getObject("supplier_id", UUID::class.java),
            kind = RegularisationKind.valueOf(rs.getString("kind")),
            noteDate = rs.getObject("note_date", LocalDate::class.java),
            branchId = rs.getObject("branch_id", UUID::class.java),
            accountId = rs.getObject("account_id", UUID::class.java),
            costCenterId = rs.getObject("cost_center_id", UUID::class.java),
            businessLineId = rs.getObject("business_line_id", UUID::class.java),
            projectId = rs.getObject("project_id", UUID::class.java),
            amount = rs.getLong("amount"),
            reason = rs.getString("reason"),
            status = RegularisationStatus.valueOf(rs.getString("status")),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            sideAccountId = rs.getObject("side_account_id", UUID::class.java),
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

    /** What live payments hold of each note of [ids] (their `COMPENSACION` and `REGULARIZACION` lines). */
    private fun heldOf(ids: Collection<UUID>): Map<UUID, Long> =
        jdbc
            .sql(
                "SELECT l.regularisation_id AS id, sum(l.amount) AS held FROM supplier_payment_line l JOIN supplier_payment p " +
                    "ON p.tenant_id = l.tenant_id AND p.id = l.payment_id WHERE l.tenant_id = :tenant AND " +
                    "l.regularisation_id = ANY(:ids) AND p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') " +
                    "GROUP BY l.regularisation_id ORDER BY l.regularisation_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getLong("held") }
            .list()
            .toMap()

    /** The answers of [rows], with what they name read in one call per kind of reference. */
    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
    ): List<SupplierRegularisationResponse> {
        if (rows.isEmpty()) return emptyList()
        val supplierMap = suppliers.find(rows.map { it.supplierId }.distinct())
        val accountMap = accounts.find((rows.map { it.accountId } + rows.mapNotNull { it.sideAccountId }).distinct())

        fun dimensionsOf(
            kind: DimensionKind,
            pick: (Row) -> UUID?,
        ) = dimensions.find(kind, rows.mapNotNull(pick).distinct())
        val branches = dimensionsOf(DimensionKind.BRANCH) { it.branchId }
        val costCenters = dimensionsOf(DimensionKind.COST_CENTER) { it.costCenterId }
        val businessLines = dimensionsOf(DimensionKind.BUSINESS_LINE) { it.businessLineId }
        val projects = dimensionsOf(DimensionKind.PROJECT) { it.projectId }
        val rounds: Map<UUID, RoundSummary> = approvals.summaries(rows.map { it.roundId })

        // BR-APR-008 (UX-19): a note waiting for an approval the session may give, from which segregation bars it (BR-APR-002).
        val open = approvals.openAmong(rounds.values.filter { it.status == RoundStatus.OPEN }.map { it.id }, session.userId)
        val mayApprove = PayPermissions.SUPPLIER_REGULARISATION_APPROVE in session.permissions
        val entries = postings.states(rows.mapNotNull { it.entryId })
        val held = heldOf(rows.filter { it.status == RegularisationStatus.CONTABILIZADA }.map { it.id })
        val people =
            actors.namesOf(
                (rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy } + rounds.values.mapNotNull { it.closedBy }).toSet(),
            )

        fun ref(value: com.bbacore.org.api.DimensionRef?) = value?.let { InvoiceDimensionRef(it.id, it.code, it.name, it.active) }
        return rows.map { row ->
            val supplier = supplierMap.getValue(row.supplierId)
            val account = accountMap.getValue(row.accountId)
            val round = checkNotNull(rounds[row.roundId]) { "a note's round exists (a foreign key)" }
            val decided = round.status == RoundStatus.APPROVED || round.status == RoundStatus.REJECTED
            val entry = row.entryId?.let { checkNotNull(entries[it]) { "a note's entry exists (a foreign key)" } }
            val heldNow = held[row.id] ?: 0L
            SupplierRegularisationResponse(
                id = row.id,
                number = row.number,
                kind = row.kind,
                status = row.status,
                supplier = InvoiceSupplierRef(supplier.id, supplier.code, supplier.legalName, supplier.nit, supplier.status),
                noteDate = row.noteDate,
                branch = checkNotNull(ref(branches[row.branchId])) { "a foreign key" },
                account = InvoiceAccountRef(account.id, account.code, account.name),
                costCenter = ref(row.costCenterId?.let { costCenters[it] }),
                businessLine = ref(row.businessLineId?.let { businessLines[it] }),
                project = ref(row.projectId?.let { projects[it] }),
                amount = row.amount,
                held = heldNow,
                open = if (row.status == RegularisationStatus.CONTABILIZADA) row.amount - heldNow else 0,
                reason = row.reason,
                sideAccount = row.sideAccountId?.let { accountMap.getValue(it) }?.let { InvoiceAccountRef(it.id, it.code, it.name) },
                round =
                    PaymentRoundRef(
                        number = round.number,
                        status = round.status.name,
                        stepCount = round.stepCount,
                        submittedBy = round.submittedBy,
                        closedBy = round.closedBy,
                        rejectionReason = round.reason,
                    ),
                requestedBy = InvoicePerson(row.createdBy, people[row.createdBy]),
                decidedBy = if (decided) round.closedBy?.let { InvoicePerson(it, people[it]) } else null,
                decidedAt = if (decided) round.closedAt else null,
                barred = open.barredFor(row.roundId) { mayApprove },
                entry = entry?.let { InvoiceEntryRef(it.id, it.number, it.status) },
                reversal = entry?.reversalId?.let { InvoiceReversalRef(it, checkNotNull(entry.reversalNumber)) },
                voidReason = row.voidReason,
                voidedAt = row.voidedAt,
                voidedBy = row.voidedBy?.let { InvoicePerson(it, people[it]) },
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    companion object {
        const val ENTITY = "supplier_regularisation"
        const val SERIES = "REG"
        const val ENTRY_TYPE = "AJ"
        const val SUPPLIER_ID = "supplierId"
        const val NOTE_DATE = "noteDate"
        private const val SUPPLIER_LOCAL = "LOCAL"
        private const val ROLE_DEBIT_BALANCES = "SUPPLIER_DEBIT_BALANCES"
        private const val ROLE_SUPPLIERS = "SUPPLIERS"
        private const val MAX_CONCEPT = 200
        private const val MAX_LINE_TEXT = 200
        private val MIN_NOTE_DATE = LocalDate.of(2026, 1, 1)

        /** What live payments hold of the note `n`: a correlated subquery, for the `offsettable` filter. */
        private const val HELD_SQL =
            "coalesce((SELECT sum(l.amount) FROM supplier_payment_line l JOIN supplier_payment p ON p.tenant_id = l.tenant_id " +
                "AND p.id = l.payment_id WHERE l.tenant_id = n.tenant_id AND l.regularisation_id = n.id AND " +
                "p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')), 0)"

        private const val COLUMNS =
            "n.id, n.number, n.supplier_id, n.kind, n.note_date, n.branch_id, n.account_id, n.cost_center_id, n.business_line_id, " +
                "n.project_id, n.amount, n.reason, n.status, n.current_round_id, n.side_account_id, n.entry_id, n.void_reason, " +
                "n.voided_at, n.voided_by, n.version, n.created_at, n.created_by, n.updated_at, n.updated_by"
    }
}
