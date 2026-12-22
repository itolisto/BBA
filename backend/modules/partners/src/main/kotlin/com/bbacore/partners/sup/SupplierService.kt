package com.bbacore.partners.sup

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundStatus
import com.bbacore.approval.api.RoundSummary
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.barredFor
import com.bbacore.approval.api.openedOn
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Accounts
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.SupplierAccounts
import com.bbacore.partners.api.SupplierHolds
import com.bbacore.partners.common.PartnerText.fold
import com.bbacore.partners.common.PartnerText.folded
import com.bbacore.partners.common.PartnerText.like
import com.bbacore.partners.common.PartnerText.normaliseNit
import com.bbacore.partners.common.RoundActor
import com.bbacore.partners.common.roundViews
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** The values a body gives, by field: every field on a create (defaults filled in), only the sent ones on a change. */
internal typealias SupplierValues = Map<SupplierField, Any?>

/** UC-SUP-001 filters; [origin] since slice T-SUP. */
internal class SupplierFilter(
    val text: String?,
    val statuses: Set<SupplierStatus>,
    val origin: String? = null,
)

/**
 * UC-SUP-001..009. Plain SQL: one table of hundreds of rows per company, writes that lock the supplier and then its round
 * (ADR-0017), and columns named by [SupplierField].
 */
@Service
internal class SupplierService(
    private val jdbc: JdbcClient,
    private val approvals: Approvals,
    private val accounts: Accounts,
    private val dimensions: Dimensions,
    private val numbers: NumberSequences,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val holds: List<SupplierHolds>,
    private val supplierAccounts: SupplierAccounts,
) {
    private class Row(
        val id: UUID,
        val code: String,
        val status: SupplierStatus,
        val roundId: UUID,
        val values: SupplierValues,
        val stopReason: String?,
        val stoppedAt: Instant?,
        val stoppedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID?,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    /** UC-SUP-001. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: SupplierFilter,
        session: CurrentSession,
    ): SupplierListResponse {
        val conditions = mutableListOf("s.tenant_id = :tenant")
        val params = mutableMapOf<String, Any>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += "s.status IN (:statuses)"
            params["statuses"] = filter.statuses.map { it.name }
        }
        filter.origin?.let {
            conditions += "s.origin = :origin"
            params["origin"] = it
        }
        filter.text?.let { text ->
            val searched =
                listOf(
                    "s.code",
                    "s.legal_name",
                    "s.trade_name",
                    "s.nit",
                    "s.foreign_tax_id",
                    "s.products",
                ).map { "${folded(it)} LIKE :q ESCAPE '\\'" }
            val nit = normaliseNit(text)
            // Since slice T-SUP the foreign tax id as stored, so "AB-123" finds "AB123".
            val foreignTaxId = SupplierField.normaliseForeignTaxId(text)
            conditions +=
                "(" +
                (
                    searched +
                        listOfNotNull(
                            "s.nit LIKE :nit ESCAPE '\\'".takeIf { nit.isNotEmpty() },
                            "s.foreign_tax_id LIKE :foreignTaxId ESCAPE '\\'".takeIf { foreignTaxId.isNotEmpty() },
                        )
                ).joinToString(" OR ") + ")"
            params["q"] = like(fold(text))
            if (nit.isNotEmpty()) params["nit"] = like(nit)
            if (foreignTaxId.isNotEmpty()) params["foreignTaxId"] = like(foreignTaxId)
        }
        val where = conditions.joinToString(" AND ")
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "legalName" -> "s.legal_name"
                        "code" -> "s.code"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", s.id"
        val rows =
            jdbc
                .sql("SELECT $COLUMNS FROM supplier s WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM supplier s WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val page = rows.take(request.size)
        return SupplierListResponse(
            responses(page, session),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
            payablesTotal(session.permissions),
        )
    }

    /** UC-SUP-002. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): SupplierResponse {
        val row = find(id, lock = false) ?: throw notFound()
        val history = approvals.history(Subject(SubjectType.SUPPLIER, row.id))
        val names = actors.namesOf(history.flatMap { round -> round.steps.map { it.actorId } }.toSet())
        val rounds = roundViews(history, names)
        return responses(listOf(row), session).single().copy(rounds = rounds)
    }

    /** UC-SUP-003. [values] holds every field. */
    @Transactional
    fun create(
        values: SupplierValues,
        session: CurrentSession,
    ): SupplierResponse {
        val origin = values.getValue(SupplierField.ORIGIN)
        val refErrors = checkReferences(values, origin) // E4
        val nit = values[SupplierField.NIT] as String?
        val errors = refErrors + identifierTaken(values, except = null) // E3
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)

        val now = clock.instant()
        val id = UuidV7.generate(now)
        val round = approvals.submit(Subject(SubjectType.SUPPLIER, id), session.userId)
        val code = numbers.next(SERIES, LocalDate.now(clock.withZone(GUATEMALA)).year)
        val fields = SupplierField.entries
        val columns =
            listOf("id", "tenant_id", "code", "status", "current_round_id") + fields.map { it.column } +
                listOf("created_at", "created_by", "updated_at", "updated_by")
        val params =
            mutableMapOf<String, Any?>(
                "id" to id,
                "tenant_id" to TenantContext.require(),
                "code" to code,
                "status" to SupplierStatus.PENDIENTE_VALIDACION.name,
                "current_round_id" to round.id,
                "created_at" to now.toSqlTimestamp(),
                "created_by" to session.userId,
                "updated_at" to now.toSqlTimestamp(),
                "updated_by" to session.userId,
            )
        fields.forEach { params[it.column] = values[it] }
        try {
            jdbc
                .sql("INSERT INTO supplier (${columns.joinToString()}) VALUES (${columns.joinToString { ":$it" }})")
                .params(params)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            // Two requests at once with one NIT, or one country and foreign tax id: the unique index decides (E3); the number goes
            // back with the rollback.
            throw duplicateOf(duplicate)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "code" to code,
                        "legalName" to values[SupplierField.LEGAL_NAME],
                        "nit" to nit,
                        "origin" to origin,
                        "country" to values[SupplierField.COUNTRY],
                        "foreignTaxId" to values[SupplierField.FOREIGN_TAX_ID],
                    ),
            ),
        )
        return responses(listOf(checkNotNull(find(id, lock = false))), session).single()
    }

    /** UC-SUP-004. [values] holds the fields the body sent. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        values: SupplierValues,
        session: CurrentSession,
    ): SupplierResponse {
        val row = locked(id, expectedVersion)
        // E3 (BR-SUP-022): the identifiers and the country the stored origin needs, with the sent values over the stored ones.
        val originErrors = SupplierField.originErrors(row.values + values)
        if (originErrors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = originErrors)
        val changed = values.filter { (field, value) -> row.values[field] != value }.toMutableMap()
        // BR-SUP-009: a verification clears when what it verified changes (the bank details and the payment method; the NIT and,
        // since 2026-11-24, the tax fields and the legal name), unless the same change marks it again. Marking it again is switching
        // it back on, a sensitive change (BR-SUP-001), so it restarts approval even when the field that cleared it (the legal name)
        // is not sensitive itself.
        val bankTouched = changed.keys.any { it.bankDetail } && row.values[SupplierField.BANK_VERIFIED] == true
        if (bankTouched && values[SupplierField.BANK_VERIFIED] != true) changed[SupplierField.BANK_VERIFIED] = false
        val fiscalTouched = changed.keys.any { it.fiscalDetail } && row.values[SupplierField.FISCAL_VERIFIED] == true
        if (fiscalTouched && values[SupplierField.FISCAL_VERIFIED] != true) changed[SupplierField.FISCAL_VERIFIED] = false
        val remarked =
            (bankTouched && values[SupplierField.BANK_VERIFIED] == true) ||
                (fiscalTouched && values[SupplierField.FISCAL_VERIFIED] == true)
        if (changed.isEmpty()) return responses(listOf(row), session).single() // A1

        val refErrors = checkReferences(changed, row.values[SupplierField.ORIGIN])
        val identifiers = setOf(SupplierField.NIT, SupplierField.COUNTRY, SupplierField.FOREIGN_TAX_ID)
        val taken = if (changed.keys.any { it in identifiers }) identifierTaken(row.values + changed, except = id) else emptyList()
        val errors = refErrors + taken
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E3

        // BR-SUP-001: a sensitive field changed, or a verification mark switched on (false to true, or marked again as it is
        // cleared; switched off it is not).
        val sensitive = remarked || changed.any { (field, value) -> field.sensitiveChange(value) }
        // E6: a stopped supplier comes back only through UC-SUP-009 and `supplier.block`; a sensitive change waits for that.
        if (row.status in STOPPED && sensitive) throw statusInvalid(row)
        // BR-SUP-001: a sensitive change, or any change of a rejected supplier, starts a new round.
        val restarts = row.status == SupplierStatus.RECHAZADO || sensitive
        var status = row.status
        var roundId = row.roundId
        if (restarts) {
            roundId = approvals.submit(Subject(SubjectType.SUPPLIER, id), session.userId).id
            status = SupplierStatus.PENDIENTE_VALIDACION
        } else if (row.status in UNDER_REVIEW) {
            approvals.recordEdit(row.roundId, session.userId) // BR-APR-002: the editor may not validate or approve this round
        }
        val sets = changed.keys.map { "${it.column} = :${it.column}" } + listOf("status = :status", "current_round_id = :round")
        val params = changed.mapKeys { it.key.column }.toMutableMap<String, Any?>()
        params += mapOf("status" to status.name, "round" to roundId)
        try {
            write(row, sets, params, session)
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate)
        }
        val names = referenceCodes(row.values + changed)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier.update",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("code" to row.code) + changed.keys.associate { it.json to display(it, row.values[it], names) },
                after =
                    mapOf("code" to row.code, "restartsApproval" to restarts) +
                        changed.entries.associate { (field, value) -> field.json to display(field, value, names) },
            ),
        )
        return responses(listOf(checkNotNull(find(id, lock = false))), session).single()
    }

    /** UC-SUP-005. */
    @Transactional
    fun validate(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): SupplierResponse {
        val row = locked(id, expectedVersion)
        requireStatus(row, SupplierStatus.PENDIENTE_VALIDACION) // E4
        val missing = missingQualifications(row.values)
        if (missing.isNotEmpty()) throw ApiException(SupErrorCode.SUP_NOT_QUALIFIED, mapOf("missing" to missing)) // E2
        approvals.validate(row.roundId, session.userId) // E3
        return transition(row, SupplierStatus.PENDIENTE_APROBACION, "supplier.validate", session)
    }

    /** UC-SUP-006. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): SupplierResponse {
        val row = locked(id, expectedVersion)
        requireStatus(row, SupplierStatus.PENDIENTE_APROBACION) // E2
        // E5 (BR-SUP-006): the qualification again, before the step is written: a mark may have been switched off in place during
        // the round.
        val missing = missingQualifications(row.values)
        if (missing.isNotEmpty()) throw ApiException(SupErrorCode.SUP_NOT_QUALIFIED, mapOf("missing" to missing))
        approvals.approve(row.roundId, session.userId) // E3
        return transition(row, SupplierStatus.ACTIVO, "supplier.approve", session)
    }

    /** UC-SUP-007. The permission depends on the status: review or approval (E1). */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SupplierResponse {
        // E1 first: a session with neither permission learns nothing about the supplier and locks nothing.
        if (SupPermissions.SUPPLIER_REVIEW !in session.permissions && SupPermissions.SUPPLIER_APPROVE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to SupPermissions.SUPPLIER_REVIEW))
        }
        val row = find(id, lock = true) ?: throw notFound()
        if (row.status !in UNDER_REVIEW) throw statusInvalid(row) // E4
        val needed =
            if (row.status ==
                SupplierStatus.PENDIENTE_VALIDACION
            ) {
                SupPermissions.SUPPLIER_REVIEW
            } else {
                SupPermissions.SUPPLIER_APPROVE
            }
        if (needed !in session.permissions) throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to needed))
        if (row.version != expectedVersion) throw versionConflict(row.version)
        approvals.reject(row.roundId, session.userId, reason) // E3
        return transition(
            row,
            SupplierStatus.RECHAZADO,
            "supplier.reject",
            session,
            extra = mapOf("reason" to reason),
            severity = AuditSeverity.WARNING,
        )
    }

    /** UC-SUP-008. [status] is INACTIVO or BLOQUEADO. */
    @Transactional
    fun deactivate(
        id: UUID,
        expectedVersion: Long,
        status: SupplierStatus,
        reason: String,
        session: CurrentSession,
    ): SupplierResponse {
        require(status in STOPPED)
        val row = locked(id, expectedVersion)
        requireStatus(row, SupplierStatus.ACTIVO) // E3
        // E5 (BR-SUP-002): the payables an upper module holds, read while the supplier's row is locked (an invoice locks it too).
        val balance = holds.sumOf { it.balance(id) }
        if (balance > 0) throw ApiException(SupErrorCode.SUP_HAS_BALANCE, mapOf("balance" to balance))
        // E6 (BR-SUP-002, slice T-SUP): the open orders and the invoices of its orders waiting for authorisation, read under the same
        // lock: an order's draft, change and actions and a revision's proposal share the supplier's row, an invoice locks it.
        val open = holds.map { it.openOrders(id) }
        val orders = open.sumOf { it.orders }
        val waitingInvoices = open.sumOf { it.waitingInvoices }
        if (orders > 0 || waitingInvoices > 0) {
            throw ApiException(SupErrorCode.SUP_HAS_OPEN_ORDERS, mapOf("orders" to orders, "waitingInvoices" to waitingInvoices))
        }
        // E7 (BR-SUP-002, slice 16c): its import files neither closed nor cancelled, read under the same lock.
        val imports = open.sumOf { it.imports }
        if (imports > 0) throw ApiException(SupErrorCode.SUP_HAS_OPEN_IMPORTS, mapOf("imports" to imports))
        write(
            row,
            listOf("status = :status", "stop_reason = :reason", "stopped_at = :now", "stopped_by = :user"),
            mapOf("status" to status.name, "reason" to reason, "now" to clock.instant().toSqlTimestamp(), "user" to session.userId),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier.deactivate",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("code" to row.code, "status" to row.status.name),
                after = mapOf("code" to row.code, "status" to status.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return responses(listOf(checkNotNull(find(id, lock = false))), session).single()
    }

    /** UC-SUP-009: INACTIVO comes back at once, BLOQUEADO through a new round (BR-SUP-005). */
    @Transactional
    fun reactivate(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): SupplierResponse {
        val row = locked(id, expectedVersion)
        if (row.status !in STOPPED) throw statusInvalid(row) // E2
        val (status, roundId) =
            if (row.status == SupplierStatus.INACTIVO) {
                SupplierStatus.ACTIVO to row.roundId
            } else {
                SupplierStatus.PENDIENTE_VALIDACION to approvals.submit(Subject(SubjectType.SUPPLIER, id), session.userId).id
            }
        write(
            row,
            listOf("status = :status", "current_round_id = :round") + STOP_CLEARED,
            mapOf("status" to status.name, "round" to roundId),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier.reactivate",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("code" to row.code, "status" to row.status.name),
                after = mapOf("code" to row.code, "status" to status.name),
            ),
        )
        return responses(listOf(checkNotNull(find(id, lock = false))), session).single()
    }

    /** A status change after the engine's step: the supplier follows the round (ADR-0017). */
    private fun transition(
        row: Row,
        status: SupplierStatus,
        action: String,
        session: CurrentSession,
        extra: Map<String, Any?> = emptyMap(),
        severity: AuditSeverity = AuditSeverity.INFO,
    ): SupplierResponse {
        write(row, listOf("status = :status"), mapOf("status" to status.name), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = action,
                entityType = ENTITY,
                entityId = row.id,
                before = mapOf("code" to row.code, "status" to row.status.name),
                after = mapOf("code" to row.code, "status" to status.name) + extra,
                severity = severity,
            ),
        )
        return responses(listOf(checkNotNull(find(row.id, lock = false))), session).single()
    }

    /** The row is locked, so the conditional update finds it; the version check stays as a second line. */
    private fun write(
        row: Row,
        sets: List<String>,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE supplier SET ${(
                        sets +
                            listOf(
                                "updated_at = :updatedAt",
                                "updated_by = :updatedBy",
                                "version = version + 1",
                            )
                    ).joinToString()} " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(
                    params +
                        mapOf(
                            "updatedAt" to clock.instant().toSqlTimestamp(),
                            "updatedBy" to session.userId,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                        ),
                ).update()
        check(updated == 1) { "the supplier was locked, so the conditional update must find it" }
    }

    private fun locked(
        id: UUID,
        expectedVersion: Long,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw versionConflict(row.version)
        return row
    }

    private fun requireStatus(
        row: Row,
        status: SupplierStatus,
    ) {
        if (row.status != status) throw statusInvalid(row)
    }

    /** BR-SUP-006, in the order of `params.missing`. */
    private fun missingQualifications(values: SupplierValues): List<String> =
        listOfNotNull(
            "FISCAL_VERIFIED".takeUnless { values[SupplierField.FISCAL_VERIFIED] == true },
            "LEGAL_DOCS".takeUnless { values[SupplierField.LEGAL_DOCS_REVIEWED] == true },
            "DUE_DILIGENCE".takeUnless { values[SupplierField.DUE_DILIGENCE_DONE] == true },
            "CONFLICT_OF_INTEREST".takeUnless { values[SupplierField.CONFLICT_OF_INTEREST_REVIEWED] == true },
            "BANK_VERIFIED".takeIf {
                values[SupplierField.PAYMENT_METHOD] in SupplierField.BANK_PAYMENTS && values[SupplierField.BANK_VERIFIED] != true
            },
            "DEBIT_ACCOUNT".takeIf {
                values[SupplierField.USUAL_PURCHASE_TYPE] != "INVENTARIO" &&
                    values[SupplierField.DEBIT_ACCOUNT] == null
            },
        )

    /**
     * The accounts and the cost centre among [values] that are set: each must exist in the company and be usable, read shared so a
     * change of its status waits for this transaction (BR-SUP-006); the payables account must also be its role's or stand beside
     * it, and the IVA credit account be its role's account (BR-SUP-010); since slice T-SUP an [origin] `EXTERIOR` supplier's
     * payables account is the role `SUPPLIERS_FOREIGN`'s account itself.
     */
    private fun checkReferences(
        values: SupplierValues,
        origin: Any?,
    ): List<FieldError> {
        val accountFields = values.filter { it.key.kind == FieldKind.ACCOUNT && it.value != null }
        val found = accounts.find(accountFields.values.map { it as UUID }, forShare = true)
        val errors =
            accountFields.mapNotNull { (field, value) ->
                val account = found[value as UUID]
                when {
                    account == null -> FieldError(field.json, FieldErrorCode.REFERENCE_NOT_FOUND)
                    account.role != "POSTING" -> FieldError(field.json, FieldErrorCode.REFERENCE_NOT_ALLOWED)
                    account.status != "ACTIVE" -> FieldError(field.json, FieldErrorCode.REFERENCE_INACTIVE)
                    field.supplierAccountFor(origin)?.let { !supplierAccounts.allowed(it, value) } == true ->
                        FieldError(field.json, FieldErrorCode.REFERENCE_NOT_ALLOWED)
                    else -> null
                }
            }
        val costCenter = values[SupplierField.SUGGESTED_COST_CENTER] as UUID? ?: return errors
        val center = dimensions.find(DimensionKind.COST_CENTER, listOf(costCenter), forShare = true)[costCenter]
        return errors +
            listOfNotNull(
                when {
                    center == null -> FieldError(SupplierField.SUGGESTED_COST_CENTER.json, FieldErrorCode.REFERENCE_NOT_FOUND)
                    !center.active -> FieldError(SupplierField.SUGGESTED_COST_CENTER.json, FieldErrorCode.REFERENCE_INACTIVE)
                    else -> null
                },
            )
    }

    /**
     * E3 (BR-SUP-007): `NOT_UNIQUE` on the NIT another supplier of the company has, and since slice T-SUP on the foreign tax id
     * another has in the same country; [values] are the supplier's as they would be stored.
     */
    private fun identifierTaken(
        values: SupplierValues,
        except: UUID?,
    ): List<FieldError> {
        val nit = values[SupplierField.NIT] as String?
        val foreignTaxId = values[SupplierField.FOREIGN_TAX_ID] as String?
        return listOfNotNull(
            FieldError(SupplierField.NIT.json, FieldErrorCode.NOT_UNIQUE).takeIf {
                nit != null && taken("nit = :nit", mapOf("nit" to nit), except)
            },
            FieldError(SupplierField.FOREIGN_TAX_ID.json, FieldErrorCode.NOT_UNIQUE).takeIf {
                foreignTaxId != null &&
                    taken(
                        "country = :country AND foreign_tax_id = :foreignTaxId",
                        mapOf("country" to values[SupplierField.COUNTRY], "foreignTaxId" to foreignTaxId),
                        except,
                    )
            },
        )
    }

    /** Whether another supplier of the company matches [condition] (a constant text; the values are bound). */
    private fun taken(
        condition: String,
        values: Map<String, Any?>,
        except: UUID?,
    ): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM supplier WHERE tenant_id = :tenant AND $condition AND id IS DISTINCT FROM :except)")
            .param("tenant", TenantContext.require())
            .params(values)
            .param("except", except)
            .query(Boolean::class.java)
            .single()

    /** E3 at the insert or the update: which unique index refused, told by its name (the NIT's unless the foreign tax id's). */
    private fun duplicateOf(duplicate: DuplicateKeyException): ApiException {
        val field =
            if (duplicate.mostSpecificCause.message?.contains(FOREIGN_TAX_ID_UNIQUE) == true) {
                SupplierField.FOREIGN_TAX_ID
            } else {
                SupplierField.NIT
            }
        return ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field.json, FieldErrorCode.NOT_UNIQUE)))
    }

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM supplier s WHERE s.tenant_id = :tenant AND s.id = :id" + if (lock) " FOR UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            code = rs.getString("code"),
            status = SupplierStatus.valueOf(rs.getString("status")),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            values = SupplierField.entries.associateWith { read(rs, it) },
            stopReason = rs.getString("stop_reason"),
            stoppedAt = rs.instantOrNull("stopped_at"),
            stoppedBy = rs.getObject("stopped_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    private fun read(
        rs: ResultSet,
        field: SupplierField,
    ): Any? =
        when (field.kind) {
            FieldKind.BOOLEAN -> rs.getBoolean(field.column)
            FieldKind.MONEY, FieldKind.DAYS -> rs.getLong(field.column)
            FieldKind.ACCOUNT, FieldKind.COST_CENTER -> rs.getObject(field.column, UUID::class.java)
            else -> rs.getString(field.column)
        }

    /**
     * The answers of [rows], with their accounts, cost centres, rounds and payables balances read in one call each. Every answer of
     * UC-SUP-001..009 comes through here, so the balance is shown, or null, by the same [permissions] on every endpoint.
     */
    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
    ): List<SupplierResponse> {
        val permissions = session.permissions
        val accountIds =
            rows.flatMap { row ->
                row.values
                    .filter { it.key.kind == FieldKind.ACCOUNT }
                    .values
                    .filterIsInstance<UUID>()
            }
        val found = accounts.find(accountIds)
        val centerIds = rows.mapNotNull { it.values[SupplierField.SUGGESTED_COST_CENTER] as UUID? }
        val centers = dimensions.find(DimensionKind.COST_CENTER, centerIds)
        val rounds = approvals.summaries(rows.map { it.roundId })
        val people = actors.namesOf(rounds.values.flatMap { listOfNotNull(it.submittedBy, it.validatedBy) }.toSet())
        // BR-APR-008 (UX-19): a row waiting for a decision the session holds the permission for, and may not take (BR-APR-002).
        val open = approvals.openAmong(rounds.values.filter { it.status == RoundStatus.OPEN }.map { it.id }, session.userId)
        val balances = payablesBalances(rows.map { it.id }, permissions)

        fun account(
            row: Row,
            field: SupplierField,
        ): SupplierRef? = (row.values[field] as UUID?)?.let { found[it] }?.let { SupplierRef(it.id, it.code, it.name, it.status) }

        return rows.map { row ->
            val v = row.values
            val round: RoundSummary = checkNotNull(rounds[row.roundId])
            SupplierResponse(
                id = row.id,
                code = row.code,
                status = row.status,
                legalName = v[SupplierField.LEGAL_NAME] as String,
                tradeName = v[SupplierField.TRADE_NAME] as String?,
                origin = v[SupplierField.ORIGIN] as String,
                country = v[SupplierField.COUNTRY] as String,
                nit = v[SupplierField.NIT] as String?,
                foreignTaxId = v[SupplierField.FOREIGN_TAX_ID] as String?,
                description = v[SupplierField.DESCRIPTION] as String?,
                products = v[SupplierField.PRODUCTS] as String?,
                contactName = v[SupplierField.CONTACT_NAME] as String?,
                email = v[SupplierField.EMAIL] as String?,
                phone = v[SupplierField.PHONE] as String?,
                address = v[SupplierField.ADDRESS] as String?,
                legalDocsReviewed = v[SupplierField.LEGAL_DOCS_REVIEWED] as Boolean,
                dueDiligenceDone = v[SupplierField.DUE_DILIGENCE_DONE] as Boolean,
                conflictOfInterestReviewed = v[SupplierField.CONFLICT_OF_INTEREST_REVIEWED] as Boolean,
                fiscalVerified = v[SupplierField.FISCAL_VERIFIED] as Boolean,
                bankVerified = v[SupplierField.BANK_VERIFIED] as Boolean,
                isrRegime = v[SupplierField.ISR_REGIME] as String,
                vatRegime = v[SupplierField.VAT_REGIME] as String,
                isrWithholdingMode = v[SupplierField.ISR_WITHHOLDING_MODE] as String,
                isrPaidDirectly = v[SupplierField.ISR_PAID_DIRECTLY] as Boolean,
                usualPurchaseType = v[SupplierField.USUAL_PURCHASE_TYPE] as String,
                suggestedCostCenter =
                    (v[SupplierField.SUGGESTED_COST_CENTER] as UUID?)?.let { centers[it] }?.let {
                        SupplierRef(it.id, it.code, it.name, if (it.active) "ACTIVE" else "INACTIVE")
                    },
                debitAccount = account(row, SupplierField.DEBIT_ACCOUNT),
                vatCreditAccount = account(row, SupplierField.VAT_CREDIT_ACCOUNT),
                payablesAccount = account(row, SupplierField.PAYABLES_ACCOUNT),
                isrWithheldAccount = account(row, SupplierField.ISR_WITHHELD_ACCOUNT),
                paymentAccount = account(row, SupplierField.PAYMENT_ACCOUNT),
                creditLimit = v[SupplierField.CREDIT_LIMIT] as Long,
                creditDays = (v[SupplierField.CREDIT_DAYS] as Long).toInt(),
                currency = v[SupplierField.CURRENCY] as String,
                paymentMethod = v[SupplierField.PAYMENT_METHOD] as String,
                bankName = v[SupplierField.BANK_NAME] as String?,
                bankCode = v[SupplierField.BANK_CODE] as String?,
                bankAccountType = v[SupplierField.BANK_ACCOUNT_TYPE] as String,
                bankAccountNumber = v[SupplierField.BANK_ACCOUNT_NUMBER] as String?,
                beneficiary = v[SupplierField.BENEFICIARY] as String?,
                stopReason = row.stopReason,
                stoppedAt = row.stoppedAt,
                stoppedBy = row.stoppedBy,
                round =
                    SupplierRound(
                        number = round.number,
                        status = round.status.name,
                        submittedBy = round.submittedBy?.let { RoundActor(it, people[it]) },
                        validatedBy = round.validatedBy?.let { RoundActor(it, people[it]) },
                        submittedAt = round.openedAt?.let(::openedOn),
                    ),
                waitingSince = round.openedAt?.takeIf { round.status == RoundStatus.OPEN }?.let(::openedOn),
                barred =
                    open.barredFor(row.roundId) { step ->
                        when (step) {
                            StepKind.VALIDATE -> SupPermissions.SUPPLIER_REVIEW in permissions
                            else -> SupPermissions.SUPPLIER_APPROVE in permissions
                        }
                    },
                payablesBalance = balances?.get(row.id),
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    /**
     * UC-SUP-001, UC-SUP-002: each supplier's payables, summed over the modules that hold them, or null when no module holds any
     * or one of them does not show its part to [permissions] (a partial sum would read as the whole).
     */
    private fun payablesBalances(
        ids: List<UUID>,
        permissions: Set<String>,
    ): Map<UUID, Long>? {
        if (holds.isEmpty()) return null
        val parts = holds.map { it.balances(ids, permissions) ?: return null }
        return ids.associateWith { id -> parts.sumOf { it[id] ?: 0L } }
    }

    /** UC-SUP-001: the company's payables, on the same terms as [payablesBalances]. */
    private fun payablesTotal(permissions: Set<String>): Long? {
        if (holds.isEmpty()) return null
        return holds.sumOf { it.total(permissions) ?: return null }
    }

    /** The codes of the accounts and the cost centre among [values], for the audit event (a code reads better than an id). */
    private fun referenceCodes(values: SupplierValues): Map<UUID, String> {
        val ids = values.filter { it.key.kind == FieldKind.ACCOUNT }.values.filterIsInstance<UUID>()
        val centerIds = listOfNotNull(values[SupplierField.SUGGESTED_COST_CENTER] as UUID?)
        return accounts.find(ids).mapValues { it.value.code } +
            dimensions.find(DimensionKind.COST_CENTER, centerIds).mapValues { it.value.code }
    }

    private fun display(
        field: SupplierField,
        value: Any?,
        codes: Map<UUID, String>,
    ): Any? =
        if (value is UUID &&
            (field.kind == FieldKind.ACCOUNT || field.kind == FieldKind.COST_CENTER)
        ) {
            codes[value] ?: value.toString()
        } else {
            value
        }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    private fun statusInvalid(row: Row) = ApiException(SupErrorCode.SUP_STATUS_INVALID, mapOf("status" to row.status.name))

    companion object {
        const val SERIES = "PRV"
        const val ENTITY = "supplier"
        private const val FOREIGN_TAX_ID_UNIQUE = "supplier_foreign_tax_id_uq"
        private val GUATEMALA: ZoneId = ZoneId.of("America/Guatemala")
        private val UNDER_REVIEW = setOf(SupplierStatus.PENDIENTE_VALIDACION, SupplierStatus.PENDIENTE_APROBACION)
        private val STOPPED = setOf(SupplierStatus.INACTIVO, SupplierStatus.BLOQUEADO)
        private val STOP_CLEARED = listOf("stop_reason = NULL", "stopped_at = NULL", "stopped_by = NULL")

        private val COLUMNS =
            (
                listOf("id", "code", "status", "current_round_id") + SupplierField.entries.map { it.column } +
                    listOf("stop_reason", "stopped_at", "stopped_by", "version", "created_at", "created_by", "updated_at", "updated_by")
            ).joinToString { "s.$it" }
    }
}
