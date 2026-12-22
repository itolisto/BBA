package com.bbacore.partners.cli

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundStatus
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
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.CustomerHolds
import com.bbacore.partners.common.PartnerText
import com.bbacore.partners.common.PartnerText.fold
import com.bbacore.partners.common.PartnerText.folded
import com.bbacore.partners.common.PartnerText.like
import com.bbacore.partners.common.PartnerText.normaliseNit
import com.bbacore.partners.common.RoleSiblingAccounts
import com.bbacore.partners.common.RoundActor
import com.bbacore.partners.common.roundViews
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.Constraints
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
internal typealias CustomerValues = Map<CustomerField, Any?>

/** UC-CLI-001 filters. */
internal class CustomerFilter(
    val text: String?,
    val statuses: Set<CustomerStatus>,
    /** BR-CLI-013 (T-AR): the segments, ANTERIOR among them. */
    val segments: Set<String> = emptySet(),
)

/**
 * UC-CLI-001..009, the supplier's service (`partners.sup`) for the sales side. Plain SQL: one table of hundreds of rows per
 * company, writes that lock the customer `FOR UPDATE` and then its round (ADR-0017), and columns named by [CustomerField]. `FOR UPDATE`
 * rather than `FOR NO KEY UPDATE` (db-reviewer 2026-11-24, INFO-1): a change of the NIT, a column of a unique index, is a key
 * update, so a row that references the customer (a sale, 7b) waits for the whole change instead of deadlocking with it; it still
 * conflicts with the `FOR NO KEY UPDATE` a credit sale will take, so a stop and a sale run one after the other (BR-CLI-009).
 * The consumer final (BR-CLI-007) has no round and takes only its contact details.
 */
@Service
internal class CustomerService(
    private val jdbc: JdbcClient,
    private val approvals: Approvals,
    private val accounts: Accounts,
    private val dimensions: Dimensions,
    private val numbers: NumberSequences,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val holds: List<CustomerHolds>,
    private val siblings: RoleSiblingAccounts,
    private val contracts: CustomerContractStore,
) {
    private class Row(
        val id: UUID,
        val code: String,
        val status: CustomerStatus,
        val finalConsumer: Boolean,
        val roundId: UUID?,
        val batchId: UUID?,
        val values: CustomerValues,
        val stopReason: String?,
        val stoppedAt: Instant?,
        val stoppedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID?,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    /** UC-CLI-001. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: CustomerFilter,
        session: CurrentSession,
    ): CustomerListResponse {
        val conditions = mutableListOf("c.tenant_id = :tenant")
        val params = mutableMapOf<String, Any>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += "c.status IN (:statuses)"
            params["statuses"] = filter.statuses.map { it.name }
        }
        if (filter.segments.isNotEmpty()) {
            conditions += "c.segment IN (:segments)"
            params["segments"] = filter.segments.toList()
        }
        filter.text?.let { text ->
            // The NIT column holds a CUI too (BR-CLI-002 as revised); the employee code since T-AR (BR-CLI-013).
            val searched =
                listOf("c.code", "c.legal_name", "c.trade_name", "c.nit", "c.employee_code").map { "${folded(it)} LIKE :q ESCAPE '\\'" }
            val nit = normaliseNit(text)
            conditions +=
                "(" + (searched + listOfNotNull("c.nit LIKE :nit ESCAPE '\\'".takeIf { nit.isNotEmpty() })).joinToString(" OR ") + ")"
            params["q"] = like(fold(text))
            if (nit.isNotEmpty()) params["nit"] = like(nit)
        }
        val where = conditions.joinToString(" AND ")
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "legalName" -> "c.legal_name"
                        "code" -> "c.code"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", c.id"
        val rows =
            jdbc
                .sql("SELECT $COLUMNS FROM customer c WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM customer c WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        return CustomerListResponse(
            responses(rows.take(request.size), session),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
            receivablesTotal(session.permissions),
        )
    }

    /** UC-CLI-002. The consumer final has no round, so its history is empty (A2). */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): CustomerResponse {
        val row = find(id, lock = false) ?: throw notFound()
        val history = if (row.roundId == null) emptyList() else approvals.history(Subject(SubjectType.CUSTOMER, row.id))
        val names = actors.namesOf(history.flatMap { round -> round.steps.map { it.actorId } }.toSet())
        return responses(listOf(row), session).single().copy(rounds = roundViews(history, names), contracts = contracts.of(row.id))
    }

    /**
     * UC-CLI-015 (BR-CLI-016): an institutional customer's contracts replaced whole, in place, outside the approval round (not a
     * sensitive change, BR-CLI-004). The customer is locked `FOR UPDATE` first, as UC-CLI-004 locks it; its version rises.
     */
    @Transactional
    fun replaceContracts(
        id: UUID,
        expectedVersion: Long,
        items: List<ContractInput>,
        session: CurrentSession,
    ): CustomerResponse {
        val row = locked(id, expectedVersion) // E4
        val segment = row.values[CustomerField.SEGMENT] as String
        if (segment != INSTITUTIONAL) {
            // E3: a customer of another segment has no contracts to change; one that left INSTITUCIONAL keeps its own, read only.
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(CustomerContractStore.CONTRACTS, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("segment" to segment)),
                    ),
            )
        }
        if (row.status !in CONTRACT_STATUSES) throw statusInvalid(row) // E5
        val change = contracts.replace(id, items, session) // E2 (the dimensions), E6, A2
        write(row, emptyList(), emptyMap(), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer.contracts",
                entityType = ENTITY,
                entityId = id,
                // A2: a deleted contract is named in `before` only (gone after); an ended one in `after`, with its new end.
                before =
                    mapOf("code" to row.code, "contracts" to change.before) +
                        listOfNotNull(("deleted" to change.deleted).takeIf { change.deleted.isNotEmpty() }),
                after =
                    mapOf("code" to row.code, "contracts" to change.after) +
                        listOfNotNull(("ended" to change.ended).takeIf { change.ended.isNotEmpty() }),
            ),
        )
        return get(id, session)
    }

    /**
     * UC-CLI-023 (BR-BIL-005): one contract's lines replaced whole, in place, under the customer's lock and version (as UC-CLI-015);
     * the customer's version rises. Answers the contract and the customer's new version.
     */
    @Transactional
    fun replaceContractLines(
        id: UUID,
        contractId: UUID,
        expectedVersion: Long,
        items: List<ContractLineInput>,
        session: CurrentSession,
    ): Pair<CustomerContractView, Long> {
        val row = locked(id, expectedVersion) // E6
        institutional(row, CustomerContractStore.LINES) // E2
        if (row.status !in CONTRACT_STATUSES) throw statusInvalid(row) // E3
        val contract = contracts.contract(id, contractId) ?: throw notFound() // E6
        if (CustomerContractStore.ended(contract.validTo, contracts.today())) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("contractId", FieldErrorCode.REFERENCE_INACTIVE)),
            )
        }
        val change = contracts.replaceLines(contract, items, session) // E2, E4, E5, A1
        write(row, emptyList(), emptyMap(), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer.contract_lines",
                entityType = ENTITY,
                entityId = id,
                before =
                    mapOf("code" to row.code, "contract" to contract.reference, "lines" to change.before) +
                        listOfNotNull(("deleted" to change.deleted).takeIf { change.deleted.isNotEmpty() }),
                after =
                    mapOf("code" to row.code, "contract" to contract.reference, "lines" to change.after) +
                        listOfNotNull(("ended" to change.ended).takeIf { change.ended.isNotEmpty() }),
            ),
        )
        val view = contracts.of(id).single { it.id == contractId }
        return view to row.version + 1
    }

    /**
     * UC-CLI-024 (BR-BIL-006): a line's rate from a date, appended under the customer's lock; needs `sale_price.update` besides the
     * endpoint's `customer.update` (E1). The customer's version does not change.
     */
    @Transactional
    fun addContractRate(
        id: UUID,
        contractId: UUID,
        lineId: UUID,
        validFrom: LocalDate,
        rate: Long,
        session: CurrentSession,
    ): ContractLineRatesResponse {
        if (SALE_PRICE_UPDATE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to SALE_PRICE_UPDATE)) // E1
        }
        val row = find(id, lock = true) ?: throw notFound() // E5
        if (row.status !in CONTRACT_STATUSES) throw statusInvalid(row) // E3
        institutional(row, "lineId") // E3
        val contract = contracts.contract(id, contractId) ?: throw notFound() // E5
        val line = contracts.line(contract.id, lineId) ?: throw notFound() // E5
        val today = contracts.today()
        val errors =
            listOfNotNull(
                FieldError("lineId", FieldErrorCode.REFERENCE_INACTIVE).takeIf {
                    CustomerContractStore.ended(line.validTo, today) || CustomerContractStore.ended(contract.validTo, today)
                },
                line.validFrom?.takeIf { validFrom.isBefore(it) }?.let {
                    FieldError("validFrom", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to it.toString()))
                },
                line.validTo?.takeIf { validFrom.isAfter(it) }?.let {
                    FieldError("validFrom", FieldErrorCode.OUT_OF_RANGE, mapOf("max" to it.toString()))
                },
                FieldError("validFrom", FieldErrorCode.NOT_UNIQUE).takeIf { contracts.rateExists(line.id, validFrom) },
            )
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E2
        contracts.billedThrough(line.id)?.takeIf { !validFrom.isAfter(it) }?.let {
            throw ApiException(CliErrorCode.CLI_RATE_BEFORE_BILLED, mapOf("billedThrough" to it.toString())) // E4
        }
        val before = contracts.addRate(line.id, validFrom, rate, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer.contract_rate",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("code" to row.code, "contract" to contract.reference, "line" to line.number, "rate" to before),
                after =
                    mapOf(
                        "code" to row.code,
                        "contract" to contract.reference,
                        "line" to line.number,
                        "validFrom" to validFrom.toString(),
                        "rate" to rate,
                    ),
            ),
        )
        return contracts.lineWithRates(line.id)
    }

    /** UC-CLI-023 E2, UC-CLI-024 E3: a customer no longer `INSTITUCIONAL` keeps its contracts, read only. */
    private fun institutional(
        row: Row,
        field: String,
    ) {
        val segment = row.values[CustomerField.SEGMENT] as String
        if (segment != INSTITUTIONAL) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("segment" to segment))),
            )
        }
    }

    /** UC-CLI-003. [values] holds every field. */
    @Transactional
    fun create(
        values: CustomerValues,
        session: CurrentSession,
    ): CustomerResponse {
        val (complete, checkErrors) = checkNew(values) // E2
        val identityErrors = checkErrors.filter { it.field in IDENTITY_FIELDS }
        val termErrors = checkErrors - identityErrors.toSet()
        val nit = complete[CustomerField.NIT] as String?
        val kind = complete.getValue(CustomerField.ID_KIND) as String
        val employeeCode = complete[CustomerField.EMPLOYEE_CODE] as String?
        val errors =
            identityErrors + termErrors + checkReferences(complete) + // E4
                listOfNotNull(
                    FieldError(CustomerField.NIT.json, FieldErrorCode.NOT_UNIQUE).takeIf {
                        identityErrors.isEmpty() && nit != null && nitTaken(nit, kind, except = null)
                    },
                    FieldError(CustomerField.EMPLOYEE_CODE.json, FieldErrorCode.NOT_UNIQUE).takeIf {
                        employeeCode != null && codeTaken(employeeCode, except = null)
                    },
                ) // E3
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val id = insert(complete, batchId = null, session)
        return responses(listOf(checkNotNull(find(id, lock = false))), session).single()
    }

    /**
     * UC-CLI-003's and UC-CLI-010's checks of a new customer's record, every field present: BR-CLI-002 as revised and BR-CLI-013
     * ([withSegment]), then BR-CLI-003 and BR-SAL-007 ([withTerms]). The record to store, the NIT normalised, and the field errors.
     */
    fun checkNew(values: CustomerValues): Pair<CustomerValues, List<FieldError>> {
        val (identified, identityErrors) = withSegment(values, values, create = true)
        val (complete, termErrors) = withTerms(identified, identified)
        return complete to identityErrors + termErrors
    }

    /**
     * UC-CLI-003 step 4, and each member of a roster batch (UC-CLI-010, [batchId]): the customer's first round, its `CLI` number,
     * the row and its `audit_event`, on a record [checkNew] passed and whose uniqueness the caller checked. A unique index's
     * refusal is the caller's to answer ([notUnique]).
     */
    fun insert(
        complete: CustomerValues,
        batchId: UUID?,
        session: CurrentSession,
    ): UUID {
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val round = approvals.submit(Subject(SubjectType.CUSTOMER, id), session.userId)
        val code = numbers.next(SERIES, today().year)
        val fields = CustomerField.entries
        val columns =
            listOf("id", "tenant_id", "code", "status", "current_round_id", "batch_id") + fields.map { it.column } +
                listOf("created_at", "created_by", "updated_at", "updated_by")
        val params =
            mutableMapOf<String, Any?>(
                "id" to id,
                "tenant_id" to TenantContext.require(),
                "code" to code,
                "status" to CustomerStatus.PENDIENTE_VALIDACION.name,
                "current_round_id" to round.id,
                "batch_id" to batchId,
                "created_at" to now.toSqlTimestamp(),
                "created_by" to session.userId,
                "updated_at" to now.toSqlTimestamp(),
                "updated_by" to session.userId,
            )
        fields.forEach { params[it.column] = complete[it] }
        try {
            jdbc
                .sql("INSERT INTO customer (${columns.joinToString()}) VALUES (${columns.joinToString { ":$it" }})")
                .params(params)
                .update()
        } catch (refused: DuplicateKeyException) {
            // Two requests at once with one NIT or one employee code: the unique index decides (E3); the number goes back with the
            // rollback.
            throw notUnique(refused)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "code" to code,
                        "legalName" to complete[CustomerField.LEGAL_NAME],
                        "nit" to complete[CustomerField.NIT],
                        "idKind" to complete[CustomerField.ID_KIND],
                        "segment" to complete[CustomerField.SEGMENT],
                    ) + (if (batchId == null) emptyMap() else mapOf("batchId" to batchId)),
            ),
        )
        return id
    }

    /** UC-CLI-004. [values] holds the fields the body sent. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        values: CustomerValues,
        session: CurrentSession,
    ): CustomerResponse {
        val row = locked(id, expectedVersion)
        // E7 (BR-CLI-007): the consumer final takes only its trade name and contact details; nothing else it is sent may differ.
        if (row.finalConsumer) {
            val fixed = values.filter { (field, value) -> !field.contactDetail && row.values[field] != value }.keys
            if (fixed.isNotEmpty()) {
                throw ApiException(
                    CliErrorCode.CLI_FINAL_CONSUMER_FIXED,
                    mapOf("fields" to CustomerField.entries.filter { it in fixed }.map { it.json }),
                )
            }
        }
        // BR-CLI-003, BR-SAL-007 on the stored customer with the change applied (A3: switching credit or the exemption off clears).
        val (identified, identityErrors) = withSegment(row.values, values, create = false)
        val (applied, appliedErrors) = withTerms(row.values, identified)
        val termErrors = identityErrors + appliedErrors
        val changed = applied.filter { (field, value) -> row.values[field] != value }.toMutableMap()
        // BR-CLI-011: a change of the NIT or (since 2026-11-24) the legal name clears the fiscal mark unless the same change marks it
        // again. Marking it again is switching it back on, a sensitive change (BR-CLI-004), so it restarts approval even when the
        // field that cleared it (the legal name) is not sensitive itself.
        val fiscalTouched = changed.keys.any { it.fiscalDetail } && row.values[CustomerField.FISCAL_VERIFIED] == true
        if (fiscalTouched && values[CustomerField.FISCAL_VERIFIED] != true) changed[CustomerField.FISCAL_VERIFIED] = false
        val remarked = fiscalTouched && values[CustomerField.FISCAL_VERIFIED] == true
        if (changed.isEmpty() && termErrors.isEmpty()) return responses(listOf(row), session).single() // A1

        // BR-CLI-002: unique per kind, so a change of either the NIT or its kind is checked; BR-CLI-013: the employee code.
        val nitTaken =
            identityErrors.isEmpty() &&
                (CustomerField.NIT in changed || CustomerField.ID_KIND in changed) &&
                nitTaken(
                    (applied[CustomerField.NIT] ?: row.values[CustomerField.NIT]) as String,
                    (applied[CustomerField.ID_KIND] ?: row.values[CustomerField.ID_KIND]) as String,
                    except = id,
                )
        val codeTaken = (changed[CustomerField.EMPLOYEE_CODE] as String?)?.let { codeTaken(it, except = id) } == true
        val errors =
            termErrors + checkReferences(changed) +
                listOfNotNull(
                    FieldError(CustomerField.NIT.json, FieldErrorCode.NOT_UNIQUE).takeIf { nitTaken },
                    FieldError(CustomerField.EMPLOYEE_CODE.json, FieldErrorCode.NOT_UNIQUE).takeIf { codeTaken },
                )
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E3

        // BR-CLI-004: a sensitive field changed, or the fiscal mark switched on (false to true, or marked again as it is cleared;
        // switched off it is not).
        val sensitive = remarked || changed.any { (field, value) -> field.sensitiveChange(value) }
        // E6: a stopped customer comes back only through UC-CLI-009 and `customer.block`; a sensitive change waits for that.
        if (row.status in STOPPED && sensitive) throw statusInvalid(row)
        // BR-CLI-004: a sensitive change, or any change of a rejected customer, starts a new round.
        val restarts = row.status == CustomerStatus.RECHAZADO || sensitive
        val sets = changed.keys.map { "${it.column} = :${it.column}" }.toMutableList()
        val params = changed.mapKeys { it.key.column }.toMutableMap<String, Any?>()
        if (restarts) {
            val round = approvals.submit(Subject(SubjectType.CUSTOMER, id), session.userId)
            sets += listOf("status = :status", "current_round_id = :round")
            params += mapOf("status" to CustomerStatus.PENDIENTE_VALIDACION.name, "round" to round.id)
        } else if (row.status in UNDER_REVIEW) {
            approvals.recordEdit(checkNotNull(row.roundId), session.userId) // BR-APR-002: the editor may not validate or approve it
        }
        try {
            write(row, sets, params, session)
        } catch (refused: DuplicateKeyException) {
            throw notUnique(refused)
        }
        val names = referenceCodes(row.values + changed)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer.update",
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

    /** UC-CLI-005. */
    @Transactional
    fun validate(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): CustomerResponse {
        val row = locked(id, expectedVersion)
        requireStatus(row, CustomerStatus.PENDIENTE_VALIDACION) // E4
        val missing = missingQualifications(row.values)
        if (missing.isNotEmpty()) throw ApiException(CliErrorCode.CLI_NOT_QUALIFIED, mapOf("missing" to missing)) // E2
        approvals.validate(checkNotNull(row.roundId), session.userId) // E3
        return transition(row, CustomerStatus.PENDIENTE_APROBACION, "customer.validate", session)
    }

    /** UC-CLI-006. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): CustomerResponse {
        val row = locked(id, expectedVersion)
        requireStatus(row, CustomerStatus.PENDIENTE_APROBACION) // E2
        // E5 (BR-CLI-010): the qualification again, before the step is written: the mark may have been switched off in place during
        // the round, or the exemption may have ended since the validation.
        val missing = missingQualifications(row.values)
        if (missing.isNotEmpty()) throw ApiException(CliErrorCode.CLI_NOT_QUALIFIED, mapOf("missing" to missing))
        approvals.approve(checkNotNull(row.roundId), session.userId) // E3
        return transition(row, CustomerStatus.ACTIVO, "customer.approve", session)
    }

    /** UC-CLI-007. The permission depends on the status: review or approval (E1). */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): CustomerResponse {
        // E1 first: a session with neither permission learns nothing about the customer and locks nothing.
        if (CliPermissions.CUSTOMER_REVIEW !in session.permissions && CliPermissions.CUSTOMER_APPROVE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to CliPermissions.CUSTOMER_REVIEW))
        }
        val row = find(id, lock = true) ?: throw notFound()
        if (row.status !in UNDER_REVIEW) throw statusInvalid(row) // E4
        val needed =
            if (row.status == CustomerStatus.PENDIENTE_VALIDACION) CliPermissions.CUSTOMER_REVIEW else CliPermissions.CUSTOMER_APPROVE
        if (needed !in session.permissions) throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to needed))
        if (row.version != expectedVersion) throw versionConflict(row.version)
        approvals.reject(checkNotNull(row.roundId), session.userId, reason) // E3
        return transition(
            row,
            CustomerStatus.RECHAZADO,
            "customer.reject",
            session,
            extra = mapOf("reason" to reason),
            severity = AuditSeverity.WARNING,
        )
    }

    /** UC-CLI-008. [status] is INACTIVO or BLOQUEADO. */
    @Transactional
    fun stop(
        id: UUID,
        expectedVersion: Long,
        status: CustomerStatus,
        reason: String,
        session: CurrentSession,
    ): CustomerResponse {
        require(status in STOPPED)
        val row = locked(id, expectedVersion)
        if (row.finalConsumer) throw ApiException(CliErrorCode.CLI_FINAL_CONSUMER_FIXED) // E6 (BR-CLI-007)
        requireStatus(row, CustomerStatus.ACTIVO) // E3
        // E5 (BR-CLI-009): the receivables an upper module holds, read while the customer's row is locked (a credit sale locks it
        // too, UC-SAL); with no holder the balance is 0.
        val balance = holds.sumOf { it.balance(id) }
        if (balance > 0) throw ApiException(CliErrorCode.CLI_HAS_BALANCE, mapOf("balance" to balance))
        write(
            row,
            listOf("status = :status", "stop_reason = :reason", "stopped_at = :now", "stopped_by = :user"),
            mapOf("status" to status.name, "reason" to reason, "now" to clock.instant().toSqlTimestamp(), "user" to session.userId),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer.stop",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("code" to row.code, "status" to row.status.name),
                after = mapOf("code" to row.code, "status" to status.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return responses(listOf(checkNotNull(find(id, lock = false))), session).single()
    }

    /** UC-CLI-009: INACTIVO comes back at once, BLOQUEADO through a new round (BR-CLI-008). */
    @Transactional
    fun reactivate(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): CustomerResponse {
        val row = locked(id, expectedVersion)
        if (row.status !in STOPPED) throw statusInvalid(row) // E2
        val (status, roundId) =
            if (row.status == CustomerStatus.INACTIVO) {
                CustomerStatus.ACTIVO to checkNotNull(row.roundId)
            } else {
                CustomerStatus.PENDIENTE_VALIDACION to approvals.submit(Subject(SubjectType.CUSTOMER, id), session.userId).id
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
                action = "customer.reactivate",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("code" to row.code, "status" to row.status.name),
                after = mapOf("code" to row.code, "status" to status.name),
            ),
        )
        return responses(listOf(checkNotNull(find(id, lock = false))), session).single()
    }

    /** A status change after the engine's step: the customer follows the round (ADR-0017). */
    private fun transition(
        row: Row,
        status: CustomerStatus,
        action: String,
        session: CurrentSession,
        extra: Map<String, Any?> = emptyMap(),
        severity: AuditSeverity = AuditSeverity.INFO,
    ): CustomerResponse {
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
        val all = sets + listOf("updated_at = :updatedAt", "updated_by = :updatedBy", "version = version + 1")
        val updated =
            jdbc
                .sql("UPDATE customer SET ${all.joinToString()} WHERE tenant_id = :tenant AND id = :id AND version = :version")
                .params(
                    params +
                        mapOf(
                            "updatedAt" to clock.instant().toSqlTimestamp(),
                            "updatedBy" to session.userId,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                        ),
                ).update()
        check(updated == 1) { "the customer was locked, so the conditional update must find it" }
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
        status: CustomerStatus,
    ) {
        if (row.status != status) throw statusInvalid(row)
    }

    /** BR-CLI-010, in the order of `params.missing`. */
    fun missingQualifications(values: CustomerValues): List<String> =
        listOfNotNull(
            "FISCAL_VERIFIED".takeUnless { values[CustomerField.FISCAL_VERIFIED] == true },
            "EXEMPTION_EXPIRED".takeIf {
                values[CustomerField.VAT_EXEMPT] == true &&
                    (values[CustomerField.EXEMPTION_VALID_UNTIL] as LocalDate?)?.isBefore(today()) == true
            },
        )

    /**
     * BR-CLI-002 as revised and BR-CLI-013 on the record as it will be stored ([sent] applied to [stored]; on a create both are the
     * whole record): the NIT or CUI read by the kind the customer will have (a change of the kind alone reads the stored text
     * again), a CUI only for a PERSONA, the segment ANTERIOR kept but never chosen, credit only in a segment that allows it, and a
     * SOCIO's employee code when the segment or the code is sent. [sent] with the NIT normalised, and the field errors.
     */
    private fun withSegment(
        stored: CustomerValues,
        sent: CustomerValues,
        create: Boolean,
    ): Pair<CustomerValues, List<FieldError>> {
        val out = sent.toMutableMap()
        val errors = mutableListOf<FieldError>()

        fun merged(field: CustomerField): Any? = if (field in out) out[field] else stored[field]
        val kind = merged(CustomerField.ID_KIND) as String
        val kindChanged = !create && CustomerField.ID_KIND in sent && sent[CustomerField.ID_KIND] != stored[CustomerField.ID_KIND]
        if (CustomerField.NIT in sent || kindChanged) {
            val text = merged(CustomerField.NIT) as String
            val parsed = if (kind == CUI) PartnerText.parseCui(text) else PartnerText.parseNit(text)
            if (parsed == null) {
                errors += FieldError(CustomerField.NIT.json, FieldErrorCode.INVALID_FORMAT, mapOf("format" to kind.lowercase()))
            } else {
                out[CustomerField.NIT] = parsed
            }
        }
        if (kind == CUI && merged(CustomerField.CUSTOMER_TYPE) != PERSON) {
            errors += FieldError(CustomerField.ID_KIND.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(NIT)))
        }
        val segment = merged(CustomerField.SEGMENT) as String
        val kept = CustomerField.SEGMENT.kept
        if (sent[CustomerField.SEGMENT] == kept && (create || stored[CustomerField.SEGMENT] != kept)) {
            errors +=
                FieldError(CustomerField.SEGMENT.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to CustomerField.SEGMENT.allowed))
        }
        // BR-CLI-013 (the user's decision 6, 2026-12-08): an ANTERIOR customer keeps the credit it had until it is classified, but
        // gains none while it is ANTERIOR.
        val credit = merged(CustomerField.CREDIT_ENABLED) == true
        if (credit && (segment !in CREDIT_SEGMENTS || (segment == kept && stored[CustomerField.CREDIT_ENABLED] != true))) {
            errors += FieldError(CustomerField.CREDIT_ENABLED.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("segment" to segment))
        }
        if (segment == SOCIO &&
            (CustomerField.SEGMENT in sent || CustomerField.EMPLOYEE_CODE in sent) &&
            merged(CustomerField.EMPLOYEE_CODE) == null
        ) {
            errors += FieldError(CustomerField.EMPLOYEE_CODE.json, FieldErrorCode.REQUIRED)
        }
        return out to errors
    }

    /**
     * [sent] applied to [stored] with the credit terms (BR-CLI-003) and the exemption (BR-SAL-007) checked on the result: the
     * values to store (credit off zeroes the limit and the days, the exemption off clears its document and date, A3) and the
     * field errors. On a create both are the whole record.
     */
    private fun withTerms(
        stored: CustomerValues,
        sent: CustomerValues,
    ): Pair<CustomerValues, List<FieldError>> {
        val out = sent.toMutableMap()
        val errors = mutableListOf<FieldError>()

        fun merged(field: CustomerField): Any? = if (field in out) out[field] else stored[field]
        val terms = listOf(CustomerField.CREDIT_LIMIT, CustomerField.CREDIT_DAYS)
        if (merged(CustomerField.CREDIT_ENABLED) == true) {
            terms.forEach { field ->
                if ((merged(field) as Long) < 1) errors += FieldError(field.json, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1))
            }
        } else {
            terms.forEach { field ->
                if (((sent[field] as Long?) ?: 0L) > 0) {
                    errors += FieldError(field.json, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to 0))
                } else {
                    out[field] = 0L
                }
            }
        }
        val exemption = listOf(CustomerField.EXEMPTION_DOCUMENT, CustomerField.EXEMPTION_VALID_UNTIL)
        if (merged(CustomerField.VAT_EXEMPT) == true) {
            exemption.forEach { field -> if (merged(field) == null) errors += FieldError(field.json, FieldErrorCode.REQUIRED) }
        } else {
            exemption.forEach { field ->
                if (sent[field] != null) errors += FieldError(field.json, FieldErrorCode.NOT_ALLOWED_VALUE) else out[field] = null
            }
        }
        return out to errors
    }

    /**
     * The accounts and dimensions among [values] that are set: each must exist in the company and be usable, read shared so a
     * change of its status waits for this transaction; each account must also be its role's account or, for the receivables and
     * sales accounts, stand beside it (BR-CLI-012).
     */
    private fun checkReferences(values: CustomerValues): List<FieldError> {
        val accountFields = values.filter { it.key.kind == CustomerFieldKind.ACCOUNT && it.value != null }
        val found = accounts.find(accountFields.values.map { it as UUID }, forShare = true)
        val accountErrors =
            accountFields.mapNotNull { (field, value) ->
                val account = found[value as UUID]
                when {
                    account == null -> FieldError(field.json, FieldErrorCode.REFERENCE_NOT_FOUND)
                    account.role != "POSTING" -> FieldError(field.json, FieldErrorCode.REFERENCE_NOT_ALLOWED)
                    account.status != "ACTIVE" -> FieldError(field.json, FieldErrorCode.REFERENCE_INACTIVE)
                    !siblings.allowed(checkNotNull(field.role), value) -> FieldError(field.json, FieldErrorCode.REFERENCE_NOT_ALLOWED)
                    else -> null
                }
            }
        val dimensionFields = values.filter { it.key.kind == CustomerFieldKind.DIMENSION && it.value != null }
        if (dimensionFields.isEmpty()) return accountErrors
        val foundDimensions =
            dimensions.findAll(
                dimensionFields.entries.groupBy({ checkNotNull(it.key.dimension) }, { it.value as UUID }),
                forShare = true,
            )
        return accountErrors +
            dimensionFields.mapNotNull { (field, value) ->
                val dimension = foundDimensions[field.dimension]?.get(value as UUID)
                when {
                    dimension == null -> FieldError(field.json, FieldErrorCode.REFERENCE_NOT_FOUND)
                    !dimension.active -> FieldError(field.json, FieldErrorCode.REFERENCE_INACTIVE)
                    else -> null
                }
            }
    }

    /** BR-CLI-002 as revised: unique per kind, a NIT among the NITs and a CUI among the CUIs. */
    private fun nitTaken(
        nit: String,
        kind: String,
        except: UUID?,
    ): Boolean =
        jdbc
            .sql(
                "SELECT count(*) FROM customer WHERE tenant_id = :tenant AND id_kind = :kind AND nit = :nit AND id IS DISTINCT FROM :except",
            ).param("tenant", TenantContext.require())
            .param("kind", kind)
            .param("nit", nit)
            .param("except", except)
            .query(Long::class.java)
            .single() > 0

    /** BR-CLI-013: one employee code per company (`customer_employee_code_uq`). */
    private fun codeTaken(
        code: String,
        except: UUID?,
    ): Boolean =
        jdbc
            .sql(
                "SELECT count(*) FROM customer WHERE tenant_id = :tenant AND employee_code = :code AND id IS DISTINCT FROM :except",
            ).param("tenant", TenantContext.require())
            .param("code", code)
            .param("except", except)
            .query(Long::class.java)
            .single() > 0

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM customer c WHERE c.tenant_id = :tenant AND c.id = :id" + if (lock) " FOR UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            code = rs.getString("code"),
            status = CustomerStatus.valueOf(rs.getString("status")),
            finalConsumer = rs.getBoolean("final_consumer"),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            batchId = rs.getObject("batch_id", UUID::class.java),
            values = CustomerField.entries.associateWith { read(rs, it) },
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
        field: CustomerField,
    ): Any? =
        when (field.kind) {
            CustomerFieldKind.BOOLEAN -> rs.getBoolean(field.column)
            CustomerFieldKind.MONEY, CustomerFieldKind.DAYS -> rs.getLong(field.column)
            CustomerFieldKind.DATE -> rs.getObject(field.column, LocalDate::class.java)
            CustomerFieldKind.ACCOUNT, CustomerFieldKind.DIMENSION -> rs.getObject(field.column, UUID::class.java)
            else -> rs.getString(field.column)
        }

    /** The answers of [rows], with their accounts, dimensions and rounds read in one call each. */
    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
    ): List<CustomerResponse> {
        val permissions = session.permissions
        val accountIds =
            rows.flatMap { row ->
                row.values
                    .filter { it.key.kind == CustomerFieldKind.ACCOUNT }
                    .values
                    .filterIsInstance<UUID>()
            }
        val found = accounts.find(accountIds)
        val dimensionIds =
            rows
                .flatMap { row -> row.values.filter { it.key.kind == CustomerFieldKind.DIMENSION && it.value != null }.entries }
                .groupBy({ checkNotNull(it.key.dimension) }, { it.value as UUID })
        val values = if (dimensionIds.isEmpty()) emptyMap() else dimensions.findAll(dimensionIds)
        val rounds = approvals.summaries(rows.mapNotNull { it.roundId })
        val people = actors.namesOf(rounds.values.flatMap { listOfNotNull(it.submittedBy, it.validatedBy) }.toSet())
        // BR-APR-008 (UX-19): a row waiting for a decision the session holds the permission for, and may not take (BR-APR-002).
        val open = approvals.openAmong(rounds.values.filter { it.status == RoundStatus.OPEN }.map { it.id }, session.userId)
        val balances = receivablesBalances(rows.map { it.id }, permissions)

        fun account(
            row: Row,
            field: CustomerField,
        ): CustomerAccountRef? =
            (row.values[field] as UUID?)?.let { found[it] }?.let { CustomerAccountRef(it.id, it.code, it.name, it.status) }

        fun dimension(
            row: Row,
            field: CustomerField,
        ): CustomerDimensionRef? =
            (row.values[field] as UUID?)?.let { values[field.dimension]?.get(it) }?.let {
                CustomerDimensionRef(it.id, it.code, it.name, it.active)
            }

        return rows.map { row ->
            val v = row.values
            CustomerResponse(
                id = row.id,
                code = row.code,
                status = row.status,
                finalConsumer = row.finalConsumer,
                legalName = v[CustomerField.LEGAL_NAME] as String,
                tradeName = v[CustomerField.TRADE_NAME] as String?,
                nit = v[CustomerField.NIT] as String,
                idKind = v[CustomerField.ID_KIND] as String,
                customerType = v[CustomerField.CUSTOMER_TYPE] as String,
                segment = v[CustomerField.SEGMENT] as String,
                employeeCode = v[CustomerField.EMPLOYEE_CODE] as String?,
                contactName = v[CustomerField.CONTACT_NAME] as String?,
                email = v[CustomerField.EMAIL] as String?,
                phone = v[CustomerField.PHONE] as String?,
                address = v[CustomerField.ADDRESS] as String?,
                fiscalVerified = v[CustomerField.FISCAL_VERIFIED] as Boolean,
                creditEnabled = v[CustomerField.CREDIT_ENABLED] as Boolean,
                creditLimit = v[CustomerField.CREDIT_LIMIT] as Long,
                creditDays = (v[CustomerField.CREDIT_DAYS] as Long).toInt(),
                vatExempt = v[CustomerField.VAT_EXEMPT] as Boolean,
                exemptionDocument = v[CustomerField.EXEMPTION_DOCUMENT] as String?,
                exemptionValidUntil = v[CustomerField.EXEMPTION_VALID_UNTIL] as LocalDate?,
                vatWithholdingAgent = v[CustomerField.VAT_WITHHOLDING_AGENT] as Boolean,
                associate = v[CustomerField.SEGMENT] == SOCIO,
                receivablesAccount = account(row, CustomerField.RECEIVABLES_ACCOUNT),
                salesAccount = account(row, CustomerField.SALES_ACCOUNT),
                vatDebitAccount = account(row, CustomerField.VAT_DEBIT_ACCOUNT),
                defaultBranch = dimension(row, CustomerField.DEFAULT_BRANCH),
                costCenter = dimension(row, CustomerField.COST_CENTER),
                businessLine = dimension(row, CustomerField.BUSINESS_LINE),
                project = dimension(row, CustomerField.PROJECT),
                stopReason = row.stopReason,
                stoppedAt = row.stoppedAt,
                stoppedBy = row.stoppedBy,
                round =
                    row.roundId?.let { roundId ->
                        checkNotNull(rounds[roundId]).let {
                            CustomerRound(
                                number = it.number,
                                status = it.status.name,
                                submittedBy = it.submittedBy?.let { id -> RoundActor(id, people[id]) },
                                validatedBy = it.validatedBy?.let { id -> RoundActor(id, people[id]) },
                                submittedAt = it.openedAt?.let(::openedOn),
                            )
                        }
                    },
                waitingSince =
                    row.roundId
                        ?.let { rounds[it] }
                        ?.takeIf { it.status == RoundStatus.OPEN }
                        ?.openedAt
                        ?.let(::openedOn),
                barred =
                    open.barredFor(row.roundId) { step ->
                        when (step) {
                            StepKind.VALIDATE -> CliPermissions.CUSTOMER_REVIEW in permissions
                            else -> CliPermissions.CUSTOMER_APPROVE in permissions
                        }
                    },
                receivablesBalance = balances?.get(row.id),
                batchId = row.batchId,
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    /**
     * UC-CLI-001 A3, UC-CLI-002 A3 (7b-1): each customer's receivables, summed over the modules that hold them, or null when no
     * module holds any or one of them does not show its part to [permissions] (a partial sum would read as the whole).
     */
    private fun receivablesBalances(
        ids: List<UUID>,
        permissions: Set<String>,
    ): Map<UUID, Long>? {
        if (holds.isEmpty()) return null
        val parts = holds.map { it.balances(ids, permissions) ?: return null }
        return ids.associateWith { id -> parts.sumOf { it[id] ?: 0L } }
    }

    /** UC-CLI-001 A3: the company's receivables, on the same terms as [receivablesBalances]. */
    private fun receivablesTotal(permissions: Set<String>): Long? {
        if (holds.isEmpty()) return null
        return holds.sumOf { it.total(permissions) ?: return null }
    }

    /** The codes of the accounts and dimensions among [values], for the audit event (a code reads better than an id). */
    private fun referenceCodes(values: CustomerValues): Map<UUID, String> {
        val ids = values.filter { it.key.kind == CustomerFieldKind.ACCOUNT }.values.filterIsInstance<UUID>()
        val dimensionIds =
            values.entries
                .filter { it.key.kind == CustomerFieldKind.DIMENSION && it.value != null }
                .groupBy({ checkNotNull(it.key.dimension) }, { it.value as UUID })
        val dimensionCodes =
            if (dimensionIds.isEmpty()) {
                emptyMap()
            } else {
                dimensions.findAll(dimensionIds).values.flatMap { it.values }.associate {
                    it.id to
                        it.code
                }
            }
        return accounts.find(ids).mapValues { it.value.code } + dimensionCodes
    }

    private fun display(
        field: CustomerField,
        value: Any?,
        codes: Map<UUID, String>,
    ): Any? =
        when (value) {
            is UUID -> codes[value] ?: value.toString()
            is LocalDate -> value.toString()
            else -> value
        }

    /** Today's business date (Guatemala), from the application's clock whatever zone the clock carries. */
    private fun today(): LocalDate = clock.instant().atZone(GUATEMALA).toLocalDate()

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    /** E3 decided by a unique index when two requests run at once: the NIT's or the employee code's, by the index's name. */
    fun notUnique(refused: DuplicateKeyException): ApiException {
        val field =
            when (Constraints.violated(refused)) {
                "customer_nit_uq" -> CustomerField.NIT
                "customer_employee_code_uq" -> CustomerField.EMPLOYEE_CODE
                else -> throw refused
            }
        return ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field.json, FieldErrorCode.NOT_UNIQUE)))
    }

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    private fun statusInvalid(row: Row) = ApiException(CliErrorCode.CLI_STATUS_INVALID, mapOf("status" to row.status.name))

    companion object {
        const val SERIES = "CLI"
        const val ENTITY = "customer"
        private val GUATEMALA: ZoneId = ZoneId.of("America/Guatemala")
        private val UNDER_REVIEW = setOf(CustomerStatus.PENDIENTE_VALIDACION, CustomerStatus.PENDIENTE_APROBACION)
        private val STOPPED = setOf(CustomerStatus.INACTIVO, CustomerStatus.BLOQUEADO)
        private const val NIT = "NIT"
        private const val CUI = "CUI"
        private const val PERSON = "PERSONA"
        private const val SOCIO = "SOCIO"
        private const val INSTITUTIONAL = "INSTITUCIONAL"

        /** UC-CLI-024 E1: a rate is a price (c-64 a); the code is `inventory`'s, checked here by its text. */
        private const val SALE_PRICE_UPDATE = "sale_price.update"

        /** UC-CLI-015 E5: contracts change while the customer is under review or active, never once stopped or rejected. */
        private val CONTRACT_STATUSES = UNDER_REVIEW + CustomerStatus.ACTIVO

        /** BR-CLI-013: EMPLEADO and PUBLICO are cash only. */
        private val CREDIT_SEGMENTS = setOf(SOCIO, "INSTITUCIONAL", "ANTERIOR")

        /** The fields [withSegment] checks: their errors come first, and a NIT refused there is not looked up (UC-CLI-003 E3). */
        private val IDENTITY_FIELDS =
            setOf(
                CustomerField.NIT,
                CustomerField.ID_KIND,
                CustomerField.SEGMENT,
                CustomerField.CREDIT_ENABLED,
                CustomerField.EMPLOYEE_CODE,
            ).map { it.json }
                .toSet()
        private val STOP_CLEARED = listOf("stop_reason = NULL", "stopped_at = NULL", "stopped_by = NULL")

        private val COLUMNS =
            (
                listOf("id", "code", "status", "final_consumer", "current_round_id", "batch_id") + CustomerField.entries.map { it.column } +
                    listOf("stop_reason", "stopped_at", "stopped_by", "version", "created_at", "created_by", "updated_at", "updated_by")
            ).joinToString { "c.$it" }
    }
}
