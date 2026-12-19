package com.bbacore.association.aso

import com.bbacore.kernel.UuidV7
import com.bbacore.org.api.BankInstitutions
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
import java.time.LocalDate
import java.util.UUID

/** The columns a member's body may send (UC-ASO-005, UC-ASO-006); dates are [LocalDate], the rest text. */
internal enum class MemberField(
    val json: String,
    val column: String,
    val date: Boolean = false,
) {
    EMPLOYER_CODE("employerCode", "employer_code"),
    LEGACY_CODE("legacyCode", "legacy_code"),
    NAME("name", "name"),
    POSITION("position", "position"),
    AREA("area", "area"),
    WORK_EMAIL("workEmail", "work_email"),
    PHONE("phone", "phone"),
    ADDRESS("address", "address"),
    HIRED_ON("hiredOn", "hired_on", date = true),
    AFFILIATED_ON("affiliatedOn", "affiliated_on", date = true),
    LEFT_ON("leftOn", "left_on", date = true),
    STATUS("status", "status"),
}

internal typealias MemberValues = Map<MemberField, Any?>

internal class MemberFilter(
    val text: String?,
    val statuses: Set<String>,
)

/** The values of UC-ASO-009's body. */
internal class InstructionValues(
    val effectiveMonth: String,
    val state: String,
    val baseSalary: Long,
    val ordinaryBps: Int,
    val extraMode: String,
    val extraBps: Int?,
    val extraAmount: Long?,
    val otherAmount: Long,
    val otherLabel: String?,
)

/**
 * UC-ASO-003..010 (BR-ASO-003..006). Plain SQL, each write locking the member `FOR UPDATE` where the id and the version match; the
 * database's guards (`association_member_guard`, `association_instruction_guard`) keep the same rules.
 */
@Service
internal class AssociationMemberService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val values: MemberValues,
        val bankCode: String?,
        val bankName: String?,
        val bankType: String?,
        val bankNumber: String?,
        val bankSetBy: UUID?,
        val bankSetAt: java.time.Instant?,
        val bankVerifiedBy: UUID?,
        val bankVerifiedAt: java.time.Instant?,
        val version: Long,
        val createdAt: java.time.Instant,
        val createdBy: UUID?,
        val updatedAt: java.time.Instant,
        val updatedBy: UUID?,
    )

    /** UC-ASO-003. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: MemberFilter,
        session: CurrentSession,
    ): MemberListResponse {
        gate.require()
        val conditions = mutableListOf("m.tenant_id = :tenant")
        val params = mutableMapOf<String, Any>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += "m.status IN (:statuses)"
            params["statuses"] = filter.statuses.toList()
        }
        filter.text?.let {
            conditions +=
                "(lower(m.name) LIKE :q ESCAPE '\\' OR lower(m.employer_code) LIKE :q ESCAPE '\\' " +
                "OR lower(m.member_number) LIKE :q ESCAPE '\\' OR lower(coalesce(m.legacy_code, '')) LIKE :q ESCAPE '\\')"
            params["q"] = "%" +
                it
                    .lowercase()
                    .replace("\\", "\\\\")
                    .replace("%", "\\%")
                    .replace("_", "\\_") + "%"
        }
        val where = conditions.joinToString(" AND ")
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "name" -> "m.name"
                        "number" -> "m.member_number"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", m.id"
        val rows =
            jdbc
                .sql("SELECT $COLUMNS FROM association_member m WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM association_member m WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        return MemberListResponse(
            rows.take(request.size).map { respond(it, session) },
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** UC-ASO-004. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): MemberResponse {
        gate.require()
        return respond(find(id, lock = false) ?: throw notFound(), session)
    }

    /** UC-ASO-005. [values] holds every field (null when absent). */
    @Transactional
    fun create(
        values: MemberValues,
        session: CurrentSession,
    ): MemberResponse {
        gate.require()
        checkDates(values)
        val taken = taken(values, except = null)
        if (taken != null) throw ApiException(AsoErrorCode.ASO_EMPLOYER_CODE_DUPLICATE, mapOf("field" to taken.json))
        val now = clock.instant()
        val id = UuidV7.generate(now)
        // One numbering at a time per company: the next number is one more than the highest (BR-NUM-002's exception, conflict #55).
        jdbc
            .sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
            .param("key", "association.member:" + TenantContext.require())
            .query()
            .singleRow()
        val number =
            jdbc
                .sql(
                    "SELECT 'ASO-' || lpad((coalesce(max(substring(member_number FROM 5)::bigint), 0) + 1)::text, 6, '0') " +
                        "FROM association_member WHERE tenant_id = :tenant",
                ).param("tenant", TenantContext.require())
                .query(String::class.java)
                .single()
        val fields = MemberField.entries
        val columns =
            listOf("id", "tenant_id", "member_number") + fields.map { it.column } +
                listOf("created_at", "created_by", "updated_at", "updated_by")
        val params =
            mutableMapOf<String, Any?>(
                "id" to id,
                "tenant_id" to TenantContext.require(),
                "member_number" to number,
                "created_at" to now.toSqlTimestamp(),
                "created_by" to session.userId,
                "updated_at" to now.toSqlTimestamp(),
                "updated_by" to session.userId,
            )
        fields.forEach { params[it.column] = values[it] ?: if (it == MemberField.STATUS) "POR_CONFIRMAR" else null }
        try {
            jdbc
                .sql("INSERT INTO association_member (${columns.joinToString()}) VALUES (${columns.joinToString { ":$it" }})")
                .params(params)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate)
        }
        journal.record(
            session.userId,
            "association_member.create",
            "ASSOCIATION_MEMBER",
            id,
            mapOf("number" to number, "status" to (values[MemberField.STATUS] ?: "POR_CONFIRMAR")),
        )
        return get(id, session)
    }

    /** UC-ASO-006. [values] holds the fields the body sent. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        values: MemberValues,
        session: CurrentSession,
    ): MemberResponse {
        gate.require()
        val row = locked(id, expectedVersion)
        val changed = values.filter { (field, value) -> row.values[field] != value }
        if (changed.isEmpty()) return respond(row, session)
        val merged = row.values + changed
        checkDates(merged)
        val taken = taken(changed, except = id)
        if (taken != null) throw ApiException(AsoErrorCode.ASO_EMPLOYER_CODE_DUPLICATE, mapOf("field" to taken.json))
        try {
            write(row, changed.keys.map { "${it.column} = :${it.column}" }, changed.mapKeys { it.key.column }, session)
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate)
        }
        val leaving = changed[MemberField.STATUS] == "INACTIVO" && row.values[MemberField.STATUS] != "INACTIVO"
        if (leaving) suspendInstruction(id, merged[MemberField.LEFT_ON] as LocalDate, session)
        journal.record(
            session.userId,
            "association_member.update",
            "ASSOCIATION_MEMBER",
            id,
            mapOf("number" to row.number, "fields" to changed.keys.map { it.json }),
        )
        return get(id, session)
    }

    /** UC-ASO-007: all three fields set, or all three null to clear the details (BR-ASO-004). */
    @Transactional
    fun setBank(
        id: UUID,
        expectedVersion: Long,
        bankCode: String?,
        accountType: String?,
        accountNumber: String?,
        session: CurrentSession,
    ): MemberResponse {
        gate.require()
        val row = locked(id, expectedVersion)
        val bankName = bankCode?.let { code -> BankInstitutions.all.firstOrNull { it.code == code }?.name }
        if (bankCode != null && bankName == null) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError("bankCode", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to BankInstitutions.all.map { it.code })),
                    ),
            )
        }
        if (bankCode == row.bankCode && accountType == row.bankType && accountNumber == row.bankNumber) return respond(row, session)
        write(
            row,
            listOf(
                "bank_code = :bank_code",
                "bank_name = :bank_name",
                "bank_account_type = :bank_type",
                "bank_account_number = :bank_number",
            ),
            mapOf("bank_code" to bankCode, "bank_name" to bankName, "bank_type" to accountType, "bank_number" to accountNumber),
            session,
        )
        journal.record(
            session.userId,
            "association_member.bank_set",
            "ASSOCIATION_MEMBER",
            id,
            mapOf(
                "number" to row.number,
                "bankCode" to bankCode,
                "accountNumber" to mask(accountNumber),
                "verificationCleared" to (row.bankVerifiedBy != null),
            ),
        )
        return get(id, session)
    }

    /** UC-ASO-008 (BR-ASO-004, BR-APR-002). */
    @Transactional
    fun verifyBank(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): MemberResponse {
        gate.require()
        val row = locked(id, expectedVersion)
        if (row.values[MemberField.STATUS] == "INACTIVO") {
            throw ApiException(AsoErrorCode.ASO_MEMBER_NOT_ACTIVE, mapOf("status" to "INACTIVO"))
        }
        if (row.bankCode == null) throw ApiException(AsoErrorCode.ASO_BANK_MISSING)
        if (row.bankVerifiedBy != null) throw ApiException(AsoErrorCode.ASO_BANK_ALREADY_VERIFIED)
        if (row.bankSetBy == session.userId) {
            throw ApiException(AsoErrorCode.ASO_BANK_VERIFIER_NOT_INDEPENDENT, mapOf("reason" to "setBy", "setBy" to row.bankSetBy))
        }
        write(
            row,
            listOf("bank_verified_by = :by", "bank_verified_at = :at"),
            mapOf("by" to session.userId, "at" to clock.instant().toSqlTimestamp()),
            session,
        )
        journal.record(
            session.userId,
            "association_member.bank_verify",
            "ASSOCIATION_MEMBER",
            id,
            mapOf("number" to row.number, "bankCode" to row.bankCode, "accountNumber" to mask(row.bankNumber), "setBy" to row.bankSetBy),
        )
        return get(id, session)
    }

    /** UC-ASO-009 (BR-ASO-005, BR-ASO-006). */
    @Transactional
    fun addInstruction(
        id: UUID,
        values: InstructionValues,
        session: CurrentSession,
    ): InstructionResponse {
        gate.require()
        val row = find(id, lock = true) ?: throw notFound()
        val status = row.values[MemberField.STATUS] as String
        val affiliated = row.values[MemberField.AFFILIATED_ON] as LocalDate?
        if (values.state == "HABILITADA") {
            if (status != "ACTIVO") throw ApiException(AsoErrorCode.ASO_MEMBER_NOT_ACTIVE, mapOf("status" to status))
            if (affiliated != null && values.effectiveMonth < affiliated.toString().take(MONTH_LENGTH)) {
                throw ApiException(AsoErrorCode.ASO_MEMBER_DATES_INVALID, mapOf("rule" to "MONTH_BEFORE_AFFILIATION"))
            }
            limits(values)
        }
        val last = lastMonth(id)
        if (last != null &&
            values.effectiveMonth < last
        ) {
            throw ApiException(AsoErrorCode.ASO_INSTRUCTION_MONTH_BACKWARDS, mapOf("last" to last))
        }
        val newId = UuidV7.generate(clock.instant())
        insertInstruction(newId, id, values, session)
        journal.record(
            session.userId,
            "association_instruction.create",
            "ASSOCIATION_MEMBER",
            id,
            mapOf("number" to row.number, "month" to values.effectiveMonth, "state" to values.state),
        )
        return instructionOf(newId)
    }

    /** UC-ASO-010: the member's history, the latest month first. */
    @Transactional(readOnly = true)
    fun instructions(id: UUID): InstructionListResponse {
        gate.require()
        find(id, lock = false) ?: throw notFound()
        val items =
            jdbc
                .sql(
                    "SELECT $INSTRUCTION_COLUMNS FROM association_payroll_instruction i " +
                        "WHERE i.tenant_id = :tenant AND i.member_id = :member " +
                        "ORDER BY i.effective_month DESC, i.seq DESC",
                ).param("tenant", TenantContext.require())
                .param("member", id)
                .query { rs, _ -> instruction(rs) }
                .list()
        return InstructionListResponse(items)
    }

    private fun limits(v: InstructionValues) {
        fun refuse(limit: String): Nothing = throw ApiException(AsoErrorCode.ASO_INSTRUCTION_LIMITS, mapOf("limit" to limit))
        if (v.ordinaryBps < ORDINARY_MIN_BPS) refuse("ORDINARY_MIN")
        val extra = extraAmount(v)
        if (extra > halfUpBps(v.baseSalary, EXTRA_CAP_BPS)) refuse("EXTRA_CAP")
        if (v.otherAmount > 0 && v.otherLabel == null) refuse("OTHER_LABEL")
        if (halfUpBps(v.baseSalary, v.ordinaryBps) + extra + v.otherAmount > v.baseSalary) refuse("TOTAL_OVER_SALARY")
    }

    private fun extraAmount(v: InstructionValues): Long =
        when (v.extraMode) {
            "PORCENTAJE" -> halfUpBps(v.baseSalary, checkNotNull(v.extraBps))
            "MONTO_FIJO" -> checkNotNull(v.extraAmount)
            else -> 0
        }

    private fun insertInstruction(
        newId: UUID,
        memberId: UUID,
        v: InstructionValues,
        session: CurrentSession,
    ) {
        jdbc
            .sql(
                "INSERT INTO association_payroll_instruction (id, tenant_id, member_id, effective_month, state, base_salary, " +
                    "ordinary_bps, " +
                    "extra_mode, extra_bps, extra_amount, other_amount, other_label, created_at, created_by) " +
                    "VALUES (:id, :tenant, :member, :month, :state, :base, :ordinary, :mode, :extraBps, :extraAmount, :other, :label, :at, :by)",
            ).param("id", newId)
            .param("tenant", TenantContext.require())
            .param("member", memberId)
            .param("month", v.effectiveMonth)
            .param("state", v.state)
            .param("base", v.baseSalary)
            .param("ordinary", v.ordinaryBps)
            .param("mode", v.extraMode)
            .param("extraBps", v.extraBps)
            .param("extraAmount", v.extraAmount)
            .param("other", v.otherAmount)
            .param("label", v.otherLabel)
            .param("at", clock.instant().toSqlTimestamp())
            .param("by", session.userId)
            .update()
    }

    /** A member that becomes `INACTIVO` is suspended from its leaving month (or its last instruction's, if later) (BR-ASO-005). */
    private fun suspendInstruction(
        memberId: UUID,
        left: LocalDate,
        session: CurrentSession,
    ) {
        val latest = latestInstruction(memberId) ?: return
        if (latest.state == "SUSPENDIDA") return
        val month = maxOf(left.toString().take(MONTH_LENGTH), latest.effectiveMonth)
        insertInstruction(
            UuidV7.generate(clock.instant()),
            memberId,
            InstructionValues(
                month,
                "SUSPENDIDA",
                latest.baseSalary,
                latest.ordinaryBps,
                latest.extraMode,
                latest.extraBps,
                latest.extraAmount,
                latest.otherAmount,
                latest.otherLabel,
            ),
            session,
        )
    }

    private fun latestInstruction(memberId: UUID): InstructionResponse? =
        jdbc
            .sql(
                "SELECT $INSTRUCTION_COLUMNS FROM association_payroll_instruction i " +
                    "WHERE i.tenant_id = :tenant AND i.member_id = :member " +
                    "ORDER BY i.effective_month DESC, i.seq DESC LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("member", memberId)
            .query { rs, _ -> instruction(rs) }
            .optional()
            .orElse(null)

    private fun instructionOf(id: UUID): InstructionResponse =
        jdbc
            .sql("SELECT $INSTRUCTION_COLUMNS FROM association_payroll_instruction i WHERE i.tenant_id = :tenant AND i.id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> instruction(rs) }
            .single()

    private fun lastMonth(memberId: UUID): String? =
        jdbc
            .sql("SELECT max(effective_month) FROM association_payroll_instruction WHERE tenant_id = :tenant AND member_id = :member")
            .param("tenant", TenantContext.require())
            .param("member", memberId)
            .query(String::class.java)
            .optional()
            .orElse(null)

    private fun instruction(rs: ResultSet): InstructionResponse {
        val base = rs.getLong("base_salary")
        val ordinaryBps = rs.getInt("ordinary_bps")
        val mode = rs.getString("extra_mode")
        val extraBps = rs.getObject("extra_bps") as Int?
        val extraAmount = rs.getObject("extra_amount") as Long?
        val other = rs.getLong("other_amount")
        val ordinary = halfUpBps(base, ordinaryBps)
        val extraordinary =
            when (mode) {
                "PORCENTAJE" -> halfUpBps(base, checkNotNull(extraBps))
                "MONTO_FIJO" -> checkNotNull(extraAmount)
                else -> 0L
            }
        return InstructionResponse(
            id = rs.getObject("id", UUID::class.java),
            effectiveMonth = rs.getString("effective_month"),
            state = rs.getString("state"),
            baseSalary = base,
            ordinaryBps = ordinaryBps,
            extraMode = mode,
            extraBps = extraBps,
            extraAmount = extraAmount,
            otherAmount = other,
            otherLabel = rs.getString("other_label"),
            ordinary = ordinary,
            extraordinary = extraordinary,
            deduction = ordinary + extraordinary + other,
            employerContribution = halfUpBps(base, EMPLOYER_BPS),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
        )
    }

    /** BR-ASO-003: the status and the dates agree (the database's guard says the same). */
    private fun checkDates(values: MemberValues) {
        val status = (values[MemberField.STATUS] as String?) ?: "POR_CONFIRMAR"
        val hired = values[MemberField.HIRED_ON] as LocalDate?
        val affiliated = values[MemberField.AFFILIATED_ON] as LocalDate?
        val left = values[MemberField.LEFT_ON] as LocalDate?
        val today = clock.today()

        fun refuse(rule: String): Nothing = throw ApiException(AsoErrorCode.ASO_MEMBER_DATES_INVALID, mapOf("rule" to rule))
        if (status == "ACTIVO") {
            if (affiliated == null) refuse("AFFILIATION_REQUIRED")
            if (affiliated.isAfter(today) || (hired != null && hired.isAfter(affiliated))) refuse("AFFILIATION_RANGE")
        }
        if (status == "INACTIVO") {
            if (left == null) refuse("LEAVING_REQUIRED")
            if (left.isAfter(today) || (affiliated != null && left.isBefore(affiliated))) refuse("LEAVING_RANGE")
        }
        if (left != null && status != "INACTIVO") refuse("LEAVING_ONLY_INACTIVE")
    }

    /** The first of the employer code and the legacy code that another member has. */
    private fun taken(
        values: MemberValues,
        except: UUID?,
    ): MemberField? =
        listOf(MemberField.EMPLOYER_CODE, MemberField.LEGACY_CODE).firstOrNull { field ->
            val value = values[field] as String?
            value != null &&
                jdbc
                    .sql(
                        "SELECT EXISTS (SELECT 1 FROM association_member WHERE tenant_id = :tenant AND ${field.column} = :value " +
                            "AND id IS DISTINCT FROM :except)",
                    ).param("tenant", TenantContext.require())
                    .param("value", value)
                    .param("except", except)
                    .query(Boolean::class.java)
                    .single()
        }

    private fun duplicateOf(duplicate: DuplicateKeyException): ApiException {
        val message = duplicate.mostSpecificCause.message ?: ""
        val field =
            when {
                message.contains("association_member_employer_code_uq") -> MemberField.EMPLOYER_CODE
                message.contains("association_member_legacy_code_uq") -> MemberField.LEGACY_CODE
                else -> throw duplicate
            }
        return ApiException(AsoErrorCode.ASO_EMPLOYER_CODE_DUPLICATE, mapOf("field" to field.json))
    }

    private fun write(
        row: Row,
        sets: List<String>,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val all = sets + listOf("updated_at = :updatedAt", "updated_by = :updatedBy", "version = version + 1")
        val updated =
            jdbc
                .sql("UPDATE association_member SET ${all.joinToString()} WHERE tenant_id = :tenant AND id = :id AND version = :version")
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
        check(updated == 1) { "the member was locked, so the conditional update must find it" }
    }

    private fun locked(
        id: UUID,
        expectedVersion: Long,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        return row
    }

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM association_member m WHERE m.tenant_id = :tenant AND m.id = :id" + if (lock) " FOR UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("member_number"),
            values =
                MemberField.entries.associateWith {
                    if (it.date) rs.getObject(it.column, LocalDate::class.java) else rs.getString(it.column)
                },
            bankCode = rs.getString("bank_code"),
            bankName = rs.getString("bank_name"),
            bankType = rs.getString("bank_account_type"),
            bankNumber = rs.getString("bank_account_number"),
            bankSetBy = rs.getObject("bank_set_by", UUID::class.java),
            bankSetAt = rs.instantOrNull("bank_set_at"),
            bankVerifiedBy = rs.getObject("bank_verified_by", UUID::class.java),
            bankVerifiedAt = rs.instantOrNull("bank_verified_at"),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    /** The answer; the account number whole only to a holder of `association_member.bank_read` (BR-ASO-004). */
    private fun respond(
        row: Row,
        session: CurrentSession,
    ): MemberResponse {
        val v = row.values
        val whole = AsoPermissions.MEMBER_BANK_READ in session.permissions
        return MemberResponse(
            id = row.id,
            number = row.number,
            employerCode = v[MemberField.EMPLOYER_CODE] as String,
            legacyCode = v[MemberField.LEGACY_CODE] as String?,
            name = v[MemberField.NAME] as String,
            position = v[MemberField.POSITION] as String?,
            area = v[MemberField.AREA] as String?,
            workEmail = v[MemberField.WORK_EMAIL] as String?,
            phone = v[MemberField.PHONE] as String?,
            address = v[MemberField.ADDRESS] as String?,
            hiredOn = v[MemberField.HIRED_ON] as LocalDate?,
            affiliatedOn = v[MemberField.AFFILIATED_ON] as LocalDate?,
            leftOn = v[MemberField.LEFT_ON] as LocalDate?,
            status = v[MemberField.STATUS] as String,
            bank =
                row.bankCode?.let {
                    BankView(
                        bankCode = it,
                        bankName = checkNotNull(row.bankName),
                        accountType = checkNotNull(row.bankType),
                        accountNumber =
                            checkNotNull(row.bankNumber).let { number ->
                                if (whole) {
                                    number
                                } else {
                                    masked(number)
                                }
                            },
                        setBy = row.bankSetBy,
                        setAt = row.bankSetAt,
                        verified = row.bankVerifiedBy != null,
                        verifiedBy = row.bankVerifiedBy,
                        verifiedAt = row.bankVerifiedAt,
                    )
                },
            instruction = latestInstruction(row.id),
            version = row.version,
            createdAt = row.createdAt,
            createdBy = row.createdBy,
            updatedAt = row.updatedAt,
            updatedBy = row.updatedBy,
        )
    }

    private fun mask(number: String?): String? = number?.let { masked(it) }

    /** At most the last [MASK_TAIL] characters, and never any of the first four: a short number shows nothing (BR-ASO-004). */
    private fun masked(number: String): String = "****" + number.takeLast(minOf(MASK_TAIL, maxOf(0, number.length - MASK_TAIL)))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        private const val ORDINARY_MIN_BPS = 300
        private const val EXTRA_CAP_BPS = 2_700
        private const val EMPLOYER_BPS = 300
        private const val MONTH_LENGTH = 7
        private const val MASK_TAIL = 4

        private val COLUMNS =
            (
                listOf("id", "member_number") + MemberField.entries.map { it.column } +
                    listOf(
                        "bank_code",
                        "bank_name",
                        "bank_account_type",
                        "bank_account_number",
                        "bank_set_by",
                        "bank_set_at",
                        "bank_verified_by",
                        "bank_verified_at",
                        "version",
                        "created_at",
                        "created_by",
                        "updated_at",
                        "updated_by",
                    )
            ).joinToString { "m.$it" }

        private val INSTRUCTION_COLUMNS =
            listOf(
                "id",
                "effective_month",
                "state",
                "base_salary",
                "ordinary_bps",
                "extra_mode",
                "extra_bps",
                "extra_amount",
                "other_amount",
                "other_label",
                "created_at",
                "created_by",
            ).joinToString { "i.$it" }
    }
}
