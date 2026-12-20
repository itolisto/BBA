package com.bbacore.partners.emp

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.partners.common.PartnerText.fold
import com.bbacore.partners.common.PartnerText.folded
import com.bbacore.partners.common.PartnerText.like
import com.bbacore.partners.common.PartnerText.normaliseNit
import com.bbacore.partners.sup.SupErrorCode
import com.bbacore.partners.sup.SupPermissions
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

/** The fields a body may send, with their columns (UC-SUP-012, UC-SUP-013). */
internal enum class EmployeeField(
    val json: String,
    val column: String,
    val bankDetail: Boolean = false,
) {
    NAME("name", "name"),
    CUI("cui", "cui"),
    NIT("nit", "nit"),
    BANK_NAME("bankName", "bank_name", bankDetail = true),
    BANK_ACCOUNT_TYPE("bankAccountType", "bank_account_type", bankDetail = true),
    BANK_ACCOUNT_NUMBER("bankAccountNumber", "bank_account_number", bankDetail = true),
    USER("userId", "user_id"),
    ;

    companion object {
        val ACCOUNT_TYPES = listOf("MONETARIA", "AHORRO")
    }
}

/** The values a body gives, by field: every field on a create (absent ones null), only the sent ones on a change. */
internal typealias EmployeeValues = Map<EmployeeField, Any?>

/** UC-SUP-010 filters. */
internal class EmployeeFilter(
    val text: String?,
    val statuses: Set<EmployeeStatus>,
    val bankVerified: Boolean?,
)

/**
 * UC-SUP-010..015 (BR-SUP-023). Plain SQL: one table of hundreds of rows per company, each write locking the employee `FOR UPDATE`
 * where the id and the version match, and the database's guard stamping who set and who verified the bank details.
 */
@Service
internal class EmployeeService(
    private val jdbc: JdbcClient,
    private val numbers: NumberSequences,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val code: String,
        val status: EmployeeStatus,
        val values: EmployeeValues,
        val statusReason: String?,
        val statusChangedAt: Instant?,
        val statusChangedBy: UUID?,
        val bankCode: String?,
        val bankDetailsSetBy: UUID?,
        val bankDetailsSetAt: Instant?,
        val bankVerified: Boolean,
        val bankVerifiedBy: UUID?,
        val bankVerifiedAt: Instant?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID?,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    ) {
        val hasBank: Boolean get() = values[EmployeeField.BANK_ACCOUNT_NUMBER] != null
    }

    /** UC-SUP-010. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: EmployeeFilter,
        session: CurrentSession,
    ): EmployeeListResponse {
        val conditions = mutableListOf("e.tenant_id = :tenant")
        val params = mutableMapOf<String, Any>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += "e.status IN (:statuses)"
            params["statuses"] = filter.statuses.map { it.name }
        }
        filter.bankVerified?.let {
            conditions += "e.bank_verified = :verified"
            params["verified"] = it
        }
        filter.text?.let { text ->
            val searched = listOf("e.code", "e.name").map { "${folded(it)} LIKE :q ESCAPE '\\'" }
            val digits = text.filter { it in '0'..'9' }
            val nit = normaliseNit(text)
            conditions +=
                "(" +
                (
                    searched +
                        listOfNotNull(
                            "e.cui LIKE :cui ESCAPE '\\'".takeIf { digits.isNotEmpty() },
                            "e.nit LIKE :nit ESCAPE '\\'".takeIf { nit.isNotEmpty() },
                        )
                ).joinToString(" OR ") + ")"
            params["q"] = like(fold(text))
            if (digits.isNotEmpty()) params["cui"] = like(digits)
            if (nit.isNotEmpty()) params["nit"] = like(nit)
        }
        val where = conditions.joinToString(" AND ")
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "name" -> "e.name"
                        "code" -> "e.code"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", e.id"
        val rows =
            jdbc
                .sql("SELECT $COLUMNS FROM employee e WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM employee e WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        return EmployeeListResponse(
            responses(rows.take(request.size), session),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** UC-SUP-011; the account number whole only for [session] holding `employee.update` or `employee.verify` (BR-SUP-023). */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): EmployeeResponse = responses(listOf(find(id, lock = false) ?: throw notFound()), session).single()

    /** UC-SUP-012. [values] holds every field (null when absent). */
    @Transactional
    fun create(
        values: EmployeeValues,
        session: CurrentSession,
    ): EmployeeResponse = get(insert(values, session.userId), session)

    /**
     * `Employees.register` (V338 HR-1, UC-PRL-100): UC-SUP-012's create for payroll's Alta, written by [actor], with the bank details
     * as the three texts (or none) and no NIT or linked user.
     */
    @Transactional
    fun registerFor(
        name: String,
        cui: String,
        bank: Triple<String, String, String>?,
        actor: UUID,
    ): UUID =
        insert(
            EmployeeField.entries.associateWith { null as Any? } +
                mapOf(
                    EmployeeField.NAME to name,
                    EmployeeField.CUI to cui,
                    EmployeeField.BANK_NAME to bank?.first,
                    EmployeeField.BANK_ACCOUNT_TYPE to bank?.second,
                    EmployeeField.BANK_ACCOUNT_NUMBER to bank?.third,
                ),
            actor,
        )

    /** The insert of UC-SUP-012 and `register`: the checks (E2, E3), the row, the number and the audit event; the new employee's id. */
    private fun insert(
        values: EmployeeValues,
        actor: UUID,
    ): UUID {
        val errors = bankIncomplete(values) + references(values, except = null)
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E2, E3

        val now = clock.instant()
        val id = UuidV7.generate(now)
        val code = numbers.next(SERIES, LocalDate.now(clock.withZone(GUATEMALA)).year)
        val fields = EmployeeField.entries
        val columns =
            listOf("id", "tenant_id", "code", "status") + fields.map { it.column } +
                listOf("created_at", "created_by", "updated_at", "updated_by")
        val params =
            mutableMapOf<String, Any?>(
                "id" to id,
                "tenant_id" to TenantContext.require(),
                "code" to code,
                "status" to EmployeeStatus.ACTIVO.name,
                "created_at" to now.toSqlTimestamp(),
                "created_by" to actor,
                "updated_at" to now.toSqlTimestamp(),
                "updated_by" to actor,
            )
        fields.forEach { params[it.column] = values[it] }
        try {
            jdbc
                .sql("INSERT INTO employee (${columns.joinToString()}) VALUES (${columns.joinToString { ":$it" }})")
                .params(params)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            // Two requests at once with one CUI or one user: the unique index decides (E3); the number goes back with the rollback.
            throw duplicateOf(duplicate)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = "employee.create",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("code" to code) + fields.associate { it.json to display(it, values[it]) },
            ),
        )
        return id
    }

    /** UC-SUP-013. [values] holds the fields the body sent. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        values: EmployeeValues,
        session: CurrentSession,
    ): EmployeeResponse {
        val row = locked(id, expectedVersion)
        if (!change(row, values, session.userId, via = null)) return responses(listOf(row), session).single() // A1
        return get(id, session)
    }

    /**
     * The change UC-SUP-013 makes and `Employees.updateIdentity` and `setBank` make for payroll (UC-PRL-117): [row] is locked, [actor]
     * is stamped as the writer (and so as who set the bank details, BR-SUP-023), and the audit event names [via] when another module
     * asked. False when nothing changes.
     */
    private fun change(
        row: Row,
        values: EmployeeValues,
        actor: UUID,
        via: String?,
    ): Boolean {
        val merged = row.values + values
        val incomplete = bankIncomplete(merged)
        if (incomplete.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = incomplete) // E2
        val changed = values.filter { (field, value) -> row.values[field] != value }
        if (changed.isEmpty()) return false // A1

        val taken = references(changed, except = row.id)
        if (taken.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = taken) // E3
        // BR-SUP-023: the guard stamps the writer as who set the bank details and clears their verification (A2).
        val bankChanged = changed.keys.any { it.bankDetail }
        // A change of the linked user clears the verification too (A3); the guard wants the flag cleared by this very update.
        val linkChanged = EmployeeField.USER in changed
        val sets = changed.keys.map { "${it.column} = :${it.column}" } + listOfNotNull("bank_verified = false".takeIf { linkChanged })
        try {
            write(row, sets, changed.mapKeys { it.key.column }, actor)
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = "employee.update",
                entityType = ENTITY,
                entityId = row.id,
                before = mapOf("code" to row.code) + changed.keys.associate { it.json to display(it, row.values[it]) },
                after =
                    mapOf("code" to row.code, "bankVerificationCleared" to ((bankChanged || linkChanged) && row.bankVerified)) +
                        changed.entries.associate { (field, value) -> field.json to display(field, value) } +
                        listOfNotNull(via?.let { "via" to it }),
            ),
        )
        return true
    }

    /** `Employees.updateIdentity`: the employee's name and CUI, as UC-SUP-013 changes them, written by [actor]. */
    @Transactional
    fun changeIdentity(
        id: UUID,
        name: String,
        cui: String,
        actor: UUID,
        via: String,
    ) {
        val row = find(id, lock = true) ?: throw notFound()
        change(row, mapOf(EmployeeField.NAME to name, EmployeeField.CUI to cui), actor, via)
    }

    /** `Employees.setBank`: the three bank details, or all cleared when [details] is null, written by [actor] (BR-SUP-023). */
    @Transactional
    fun changeBank(
        id: UUID,
        details: Triple<String, String, String>?,
        actor: UUID,
        via: String,
    ) {
        val row = find(id, lock = true) ?: throw notFound()
        val values =
            mapOf(
                EmployeeField.BANK_NAME to details?.first,
                EmployeeField.BANK_ACCOUNT_TYPE to details?.second,
                EmployeeField.BANK_ACCOUNT_NUMBER to details?.third,
            )
        change(row, values, actor, via)
    }

    /**
     * `Employees.verifyBank`: verifies the bank details as [actor] when UC-SUP-014's bars allow it; true when they are verified now.
     * Where UC-SUP-014 answers an error (no details, an `INACTIVO` employee, the employee's own user, whoever set the details) this
     * leaves them unverified and answers false, so the authorisation of a payment method does not fail on it.
     */
    @Transactional
    fun verifyBankFor(
        id: UUID,
        actor: UUID,
        mayVerify: Boolean,
    ): Boolean {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.bankVerified) return true
        val own = row.values[EmployeeField.USER] == actor
        val barred = !mayVerify || row.status != EmployeeStatus.ACTIVO || !row.hasBank || own || row.bankDetailsSetBy == actor
        if (barred) return false
        write(row, listOf("bank_verified = true"), emptyMap(), actor)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = "employee.verify_bank",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "code" to row.code,
                        "bankName" to row.values[EmployeeField.BANK_NAME],
                        "bankAccountNumber" to mask(row.values[EmployeeField.BANK_ACCOUNT_NUMBER] as String?),
                        "bankDetailsSetBy" to row.bankDetailsSetBy,
                    ),
            ),
        )
        return true
    }

    /** UC-SUP-014 (BR-SUP-023, BR-APR-002). */
    @Transactional
    fun verifyBank(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): EmployeeResponse {
        val row = locked(id, expectedVersion)
        if (row.status != EmployeeStatus.ACTIVO) throw statusInvalid(row) // E2
        if (!row.hasBank) throw ApiException(SupErrorCode.SUP_EMPLOYEE_BANK_MISSING) // E3
        if (row.bankVerified) throw ApiException(SupErrorCode.SUP_EMPLOYEE_BANK_ALREADY_VERIFIED) // E4
        // E5: never the employee's own user, nor whoever last set the details (BR-SUP-023, BR-APR-002).
        if (row.values[EmployeeField.USER] == session.userId) {
            throw ApiException(SupErrorCode.SUP_EMPLOYEE_BANK_SELF_VERIFY, mapOf("reason" to "self"))
        }
        if (row.bankDetailsSetBy == session.userId) {
            throw ApiException(SupErrorCode.SUP_EMPLOYEE_BANK_SELF_VERIFY, mapOf("reason" to "setBy", "setBy" to row.bankDetailsSetBy))
        }
        write(row, listOf("bank_verified = true"), emptyMap(), session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "employee.verify_bank",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "code" to row.code,
                        "bankName" to row.values[EmployeeField.BANK_NAME],
                        "bankAccountNumber" to mask(row.values[EmployeeField.BANK_ACCOUNT_NUMBER] as String?),
                        "bankDetailsSetBy" to row.bankDetailsSetBy,
                    ),
            ),
        )
        return get(id, session)
    }

    /** UC-SUP-015. */
    @Transactional
    fun changeStatus(
        id: UUID,
        expectedVersion: Long,
        status: EmployeeStatus,
        reason: String,
        session: CurrentSession,
    ): EmployeeResponse {
        val row = locked(id, expectedVersion)
        if (row.status == status) throw statusInvalid(row) // E3
        if (reason == row.statusReason) { // E2: the database wants a reason of its own for each change (BR-SUP-023)
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError("reason", FieldErrorCode.NOT_UNIQUE)))
        }
        write(
            row,
            listOf("status = :status", "status_reason = :reason"),
            mapOf("status" to status.name, "reason" to reason),
            session.userId,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = if (status == EmployeeStatus.INACTIVO) "employee.deactivate" else "employee.reactivate",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("code" to row.code, "status" to row.status.name),
                after = mapOf("code" to row.code, "status" to status.name, "reason" to reason),
                severity = if (status == EmployeeStatus.INACTIVO) AuditSeverity.WARNING else AuditSeverity.INFO,
            ),
        )
        return get(id, session)
    }

    /** The row is locked, so the conditional update finds it; the version check stays as a second line. */
    private fun write(
        row: Row,
        sets: List<String>,
        params: Map<String, Any?>,
        actor: UUID,
    ) {
        val all = sets + listOf("updated_at = :updatedAt", "updated_by = :updatedBy", "version = version + 1")
        val updated =
            jdbc
                .sql("UPDATE employee SET ${all.joinToString()} WHERE tenant_id = :tenant AND id = :id AND version = :version")
                .params(
                    params +
                        mapOf(
                            "updatedAt" to clock.instant().toSqlTimestamp(),
                            "updatedBy" to actor,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                        ),
                ).update()
        check(updated == 1) { "the employee was locked, so the conditional update must find it" }
    }

    private fun locked(
        id: UUID,
        expectedVersion: Long,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        return row
    }

    /** E2: the bank details are all three or none (BR-SUP-023); `REQUIRED` on each missing one when another is there. */
    private fun bankIncomplete(values: EmployeeValues): List<FieldError> {
        val bank = EmployeeField.entries.filter { it.bankDetail }
        if (bank.all { values[it] == null }) return emptyList()
        return bank.filter { values[it] == null }.map { FieldError(it.json, FieldErrorCode.REQUIRED) }
    }

    /**
     * E3: `NOT_UNIQUE` on a CUI another employee of the company has (BR-SUP-023); on `userId`, `REFERENCE_NOT_FOUND` for an id that
     * is not a user of the company and `NOT_UNIQUE` for a user another employee is. [values] are the ones being written.
     */
    private fun references(
        values: EmployeeValues,
        except: UUID?,
    ): List<FieldError> {
        val cui = values[EmployeeField.CUI] as String?
        val user = values[EmployeeField.USER] as UUID?
        return listOfNotNull(
            FieldError(EmployeeField.CUI.json, FieldErrorCode.NOT_UNIQUE).takeIf { cui != null && taken("cui = :value", cui, except) },
            user?.let {
                when {
                    actors.namesOf(listOf(it))[it] == null -> FieldError(EmployeeField.USER.json, FieldErrorCode.REFERENCE_NOT_FOUND)
                    taken("user_id = :value", it, except) -> FieldError(EmployeeField.USER.json, FieldErrorCode.NOT_UNIQUE)
                    else -> null
                }
            },
        )
    }

    /** Whether another employee of the company matches [condition] (a constant text; the value is bound). */
    private fun taken(
        condition: String,
        value: Any,
        except: UUID?,
    ): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM employee WHERE tenant_id = :tenant AND $condition AND id IS DISTINCT FROM :except)")
            .param("tenant", TenantContext.require())
            .param("value", value)
            .param("except", except)
            .query(Boolean::class.java)
            .single()

    /** E3 at the insert or the update: which unique index refused, told by its name. */
    private fun duplicateOf(duplicate: DuplicateKeyException): ApiException {
        val message = duplicate.mostSpecificCause.message ?: ""
        val field =
            when {
                message.contains(CUI_UNIQUE) -> EmployeeField.CUI
                message.contains(USER_UNIQUE) -> EmployeeField.USER
                else -> throw duplicate
            }
        return ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field.json, FieldErrorCode.NOT_UNIQUE)))
    }

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM employee e WHERE e.tenant_id = :tenant AND e.id = :id" + if (lock) " FOR UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            code = rs.getString("code"),
            status = EmployeeStatus.valueOf(rs.getString("status")),
            values =
                EmployeeField.entries.associateWith {
                    if (it == EmployeeField.USER) rs.getObject(it.column, UUID::class.java) else rs.getString(it.column)
                },
            statusReason = rs.getString("status_reason"),
            statusChangedAt = rs.instantOrNull("status_changed_at"),
            statusChangedBy = rs.getObject("status_changed_by", UUID::class.java),
            bankCode = rs.getString("bank_code"),
            bankDetailsSetBy = rs.getObject("bank_details_set_by", UUID::class.java),
            bankDetailsSetAt = rs.instantOrNull("bank_details_set_at"),
            bankVerified = rs.getBoolean("bank_verified"),
            bankVerifiedBy = rs.getObject("bank_verified_by", UUID::class.java),
            bankVerifiedAt = rs.instantOrNull("bank_verified_at"),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    /**
     * The answers of [rows], with the linked users' names read in one call. The account number goes whole only to [session] holding
     * `employee.update` or `employee.verify`; to a reader alone it goes masked as the audit's (BR-SUP-023, decided 2026-12-11).
     */
    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
    ): List<EmployeeResponse> {
        val names = actors.namesOf(rows.mapNotNull { it.values[EmployeeField.USER] as UUID? }.toSet())
        val whole = session.permissions.any { it == SupPermissions.EMPLOYEE_UPDATE || it == SupPermissions.EMPLOYEE_VERIFY }
        return rows.map { row ->
            val v = row.values
            EmployeeResponse(
                id = row.id,
                code = row.code,
                name = v[EmployeeField.NAME] as String,
                cui = v[EmployeeField.CUI] as String,
                nit = v[EmployeeField.NIT] as String?,
                status = row.status,
                statusReason = row.statusReason,
                statusChangedAt = row.statusChangedAt,
                statusChangedBy = row.statusChangedBy,
                bankCode = row.bankCode,
                bankName = v[EmployeeField.BANK_NAME] as String?,
                bankAccountType = v[EmployeeField.BANK_ACCOUNT_TYPE] as String?,
                bankAccountNumber = (v[EmployeeField.BANK_ACCOUNT_NUMBER] as String?).let { if (whole) it else mask(it) },
                bankDetailsSetBy = row.bankDetailsSetBy,
                bankDetailsSetAt = row.bankDetailsSetAt,
                bankVerified = row.bankVerified,
                bankVerifiedBy = row.bankVerifiedBy,
                bankVerifiedAt = row.bankVerifiedAt,
                user = (v[EmployeeField.USER] as UUID?)?.let { EmployeeUser(it, names[it]) },
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    /** The audit event's value of a field: the account number masked to its last four characters, every other as it is. */
    private fun display(
        field: EmployeeField,
        value: Any?,
    ): Any? = if (field == EmployeeField.BANK_ACCOUNT_NUMBER) mask(value as String?) else value?.toString()

    private fun mask(number: String?): String? = number?.let { "****" + it.takeLast(4) }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun statusInvalid(row: Row) = ApiException(SupErrorCode.SUP_EMPLOYEE_STATUS_INVALID, mapOf("status" to row.status.name))

    companion object {
        const val SERIES = "EMP"
        const val ENTITY = "employee"
        private const val CUI_UNIQUE = "employee_cui_uq"
        private const val USER_UNIQUE = "employee_user_uq"
        private val GUATEMALA: ZoneId = ZoneId.of("America/Guatemala")

        private val COLUMNS =
            (
                listOf("id", "code", "status") + EmployeeField.entries.map { it.column } +
                    listOf(
                        "status_reason",
                        "status_changed_at",
                        "status_changed_by",
                        "bank_code",
                        "bank_details_set_by",
                        "bank_details_set_at",
                        "bank_verified",
                        "bank_verified_by",
                        "bank_verified_at",
                        "version",
                        "created_at",
                        "created_by",
                        "updated_at",
                        "updated_by",
                    )
            ).joinToString { "e.$it" }
    }
}
