package com.bbacore.payroll.prl

import com.bbacore.approval.api.RoundRole
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.segregationOfDuties
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** What a recording carries once its body is read (UC-PRL-056). */
internal class StaffDocumentInput(
    val kind: DocumentKind,
    val dateFrom: LocalDate,
    val dateTo: LocalDate?,
    val reference: String,
    /** The backed adjustment of an `AUSENCIA_SIN_GOCE`, cents, 0 to the salary in force (BR-PRL-073; UC-PRL-056, UC-PRL-123). */
    val salaryAdjustment: Long? = null,
)

/** The days of one approved absence document that fall inside a period (UC-PRL-015, UC-PRL-017). */
internal class DocumentDays(
    val documentId: UUID,
    val fileId: UUID,
    val days: Long,
)

/**
 * UC-PRL-056..059, UC-PRL-123 (BR-PRL-047, BR-PRL-078): the staff documents. Recorded by one holder of `payroll.employee`, resolved by another holder of
 * `payroll_change.approve`; there is no approval round, the service bars the recorder and the database proves it again
 * (`payroll_staff_document_sod_ck`). Also the read the run and the period make of the approved absences.
 */
@Service
internal class StaffDocumentService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val mapper: JsonMapper,
) {
    // ---- UC-PRL-056 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun record(
        fileId: UUID,
        input: StaffDocumentInput,
        session: CurrentSession,
    ): StaffDocumentResponse {
        val file =
            jdbc
                .sql(
                    "SELECT employee_code, status, hire_date FROM payroll_employee WHERE tenant_id = :tenant AND id = :id FOR UPDATE",
                ).param("tenant", TenantContext.require())
                .param("id", fileId)
                .query {
                    rs,
                    _,
                    ->
                    Triple(rs.getString("employee_code"), rs.getString("status"), rs.getObject("hire_date", LocalDate::class.java))
                }.optional()
                .orElse(null) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E4
        if (file.second != "ACTIVO") throw ApiException(PrlErrorCode.PRL_EMPLOYEE_NOT_ACTIVE, mapOf("status" to file.second)) // E3
        val to = input.dateTo ?: input.dateFrom
        val errors = mutableListOf<FieldError>()
        if (input.kind.isAbsence && input.dateFrom < file.third) {
            errors += FieldError(DATE_FROM, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to file.third.toString()))
        }
        if (input.kind.isAbsence && overlapsLive(fileId, input.kind, input.dateFrom, to, null)) {
            errors += FieldError(DATE_FROM, FieldErrorCode.NOT_UNIQUE)
        }
        adjustmentErrors(fileId, input)?.let { errors += it }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E2
        val days = (to.toEpochDay() - input.dateFrom.toEpochDay() + 1) * THOUSAND
        val id = UuidV7.generate(clock.instant())
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO payroll_staff_document (id, tenant_id, payroll_employee_id, kind, date_from, date_to, days, reference, " +
                    "salary_adjustment, status, recorded_by, created_at, created_by, updated_at, updated_by) VALUES (:id, " +
                    ":tenant, :file, :kind, :from, :to, " +
                    ":days, :reference, :adjustment, 'PENDIENTE', :user, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("kind", input.kind.name)
            .param("from", input.dateFrom)
            .param("to", to)
            .param("days", days)
            .param("reference", input.reference)
            .param("adjustment", input.salaryAdjustment)
            .param("user", session.userId)
            .param("now", now)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_staff_document.record",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "employeeCode" to file.first,
                        "kind" to input.kind.name,
                        "dateFrom" to input.dateFrom.toString(),
                        "dateTo" to to.toString(),
                        "days" to days,
                        "salaryAdjustment" to input.salaryAdjustment,
                    ),
            ),
        )
        return checkNotNull(read(id))
    }

    /**
     * BR-PRL-073: the backed adjustment of an `AUSENCIA_SIN_GOCE` is 0 to the monthly salary in force today (`OUT_OF_RANGE`, `max`);
     * any other kind carries none (`UNKNOWN_FIELD`).
     */
    private fun adjustmentErrors(
        fileId: UUID,
        input: StaffDocumentInput,
    ): FieldError? {
        val adjustment = input.salaryAdjustment ?: return null
        if (input.kind != DocumentKind.AUSENCIA_SIN_GOCE) return FieldError(SALARY_ADJUSTMENT, FieldErrorCode.UNKNOWN_FIELD)
        val salary =
            jdbc
                .sql(
                    "SELECT monthly_salary FROM payroll_salary WHERE tenant_id = :tenant AND payroll_employee_id = :file " +
                        "AND kind <> 'CASO' ORDER BY (valid_from <= :today) DESC, valid_from DESC LIMIT 1",
                ).param("tenant", TenantContext.require())
                .param("file", fileId)
                .param("today", LocalDate.now(clock.withZone(LabourFileService.GUATEMALA)))
                .query(Long::class.java)
                .optional()
                .orElse(0L)
        return if (adjustment >
            salary
        ) {
            FieldError(SALARY_ADJUSTMENT, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 0, "max" to salary))
        } else {
            null
        }
    }

    private fun overlapsLive(
        fileId: UUID,
        kind: DocumentKind,
        from: LocalDate,
        to: LocalDate,
        except: UUID?,
    ): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM payroll_staff_document WHERE tenant_id = :tenant AND payroll_employee_id = :file " +
                    "AND kind = :kind AND status IN ('PENDIENTE', 'DEVUELTA', 'APROBADO') AND date_from <= :to AND date_to >= :from " +
                    "AND id IS DISTINCT FROM CAST(:except AS uuid))",
            ).param("except", except)
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("kind", kind.name)
            .param("from", from)
            .param("to", to)
            .query(Boolean::class.java)
            .single()

    // ---- UC-PRL-058, UC-PRL-059 ---------------------------------------------------------------------------------------------

    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): StaffDocumentResponse {
        val doc = lock(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        checkPending(doc, expectedVersion) // E2, E3
        if (doc.recordedBy == session.userId) throw segregationOfDuties(StepKind.APPROVE, RoundRole.SUBMITTER) // E4
        // E5: a validated period is frozen (BR-PRL-023); the periods the span overlaps are read FOR SHARE so none is validated meanwhile.
        val validated =
            jdbc
                .sql(
                    "SELECT novelty_status FROM payroll_period WHERE tenant_id = :tenant AND start_date <= :to AND end_date >= :from " +
                        "ORDER BY id FOR SHARE",
                ).param("tenant", TenantContext.require())
                .param("from", doc.dateFrom)
                .param("to", doc.dateTo)
                .query(String::class.java)
                .list()
        if (validated.any { it == "VALIDADO" }) throw ApiException(PrlErrorCode.PRL_PERIOD_STATUS_INVALID, mapOf("status" to "VALIDADO"))
        resolve(doc, "APROBADO", null, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_staff_document.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to DocumentStatus.PENDIENTE.name),
                after =
                    mapOf(
                        "status" to DocumentStatus.APROBADO.name,
                        "kind" to doc.kind.name,
                        "dateFrom" to doc.dateFrom.toString(),
                        "dateTo" to doc.dateTo.toString(),
                        "days" to doc.days,
                    ),
            ),
        )
        return checkNotNull(read(id))
    }

    /** UC-PRL-059: returns a pending document for correction ([reason] is the note, already checked: BR-PRL-079). */
    @Transactional
    fun returnForCorrection(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): StaffDocumentResponse {
        val doc = lock(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        checkPending(doc, expectedVersion) // E5, E3
        if (doc.recordedBy == session.userId) throw segregationOfDuties(StepKind.REJECT, RoundRole.SUBMITTER) // E4
        resolve(doc, "DEVUELTA", reason, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_staff_document.return",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to DocumentStatus.PENDIENTE.name),
                after = mapOf("status" to DocumentStatus.DEVUELTA.name, "kind" to doc.kind.name, "reason" to reason),
            ),
        )
        return checkNotNull(read(id))
    }

    // ---- UC-PRL-123 ---------------------------------------------------------------------------------------------------------

    /** The kind of the document [id], for the controller to read the body by it; a document that is not the company's is not found. */
    @Transactional(readOnly = true)
    fun kindOf(id: UUID): DocumentKind =
        jdbc
            .sql("SELECT kind FROM payroll_staff_document WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .optional()
            .map { DocumentKind.valueOf(it) }
            .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

    /** UC-PRL-123: the recorder corrects a returned document and sends it again, one revision more. */
    @Transactional
    fun correct(
        id: UUID,
        expectedVersion: Long,
        input: StaffDocumentInput,
        session: CurrentSession,
    ): StaffDocumentResponse {
        val doc = lock(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E4
        if (doc.recordedBy != session.userId) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("reason" to "NOT_RECORDER")) // E1
        }
        if (doc.status != DocumentStatus.DEVUELTA) {
            throw ApiException(PrlErrorCode.PRL_DOCUMENT_STATUS_INVALID, mapOf("status" to doc.status.name)) // E3
        }
        if (doc.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to doc.version)) // E4
        val file =
            jdbc
                .sql(
                    "SELECT employee_code, status, hire_date FROM payroll_employee WHERE tenant_id = :tenant AND id = :id FOR UPDATE",
                ).param("tenant", TenantContext.require())
                .param("id", doc.employeeId)
                .query { rs, _ ->
                    Triple(rs.getString("employee_code"), rs.getString("status"), rs.getObject("hire_date", LocalDate::class.java))
                }.single()
        if (file.second != "ACTIVO") throw ApiException(PrlErrorCode.PRL_EMPLOYEE_NOT_ACTIVE, mapOf("status" to file.second)) // E5
        val to = input.dateTo ?: input.dateFrom
        val errors = mutableListOf<FieldError>()
        if (doc.kind.isAbsence && input.dateFrom < file.third) {
            errors += FieldError(DATE_FROM, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to file.third.toString()))
        }
        if (doc.kind.isAbsence && overlapsLive(doc.employeeId, doc.kind, input.dateFrom, to, doc.id)) {
            errors += FieldError(DATE_FROM, FieldErrorCode.NOT_UNIQUE)
        }
        adjustmentErrors(doc.employeeId, input)?.let { errors += it }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E2
        val days = (to.toEpochDay() - input.dateFrom.toEpochDay() + 1) * THOUSAND
        val now = clock.instant().toSqlTimestamp()
        keepRevision(doc, session, now)
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_staff_document SET date_from = :from, date_to = :to, days = :days, reference = :reference, " +
                        "salary_adjustment = :adjustment, status = 'PENDIENTE', revision = revision + 1, resolved_by = NULL, " +
                        "resolved_at = NULL, reject_reason = NULL, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("from", input.dateFrom)
                .param("to", to)
                .param("days", days)
                .param("reference", input.reference)
                .param("adjustment", input.salaryAdjustment)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", doc.version)
                .update()
        check(updated == 1) { "the document was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_staff_document.update",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to DocumentStatus.DEVUELTA.name, "revision" to doc.revision),
                after =
                    mapOf(
                        "employeeCode" to file.first,
                        "kind" to doc.kind.name,
                        "dateFrom" to input.dateFrom.toString(),
                        "dateTo" to to.toString(),
                        "days" to days,
                        "status" to DocumentStatus.PENDIENTE.name,
                    ),
            ),
        )
        return checkNotNull(read(id))
    }

    /** BR-PRL-078: the revision a send leaves, with the note that returned it, kept before the document moves on. */
    private fun keepRevision(
        doc: Locked,
        session: CurrentSession,
        now: java.time.OffsetDateTime,
    ) {
        val snapshot =
            mapOf(
                "dateFrom" to doc.dateFrom.toString(),
                "dateTo" to doc.dateTo.toString(),
                "days" to doc.days,
                "reference" to doc.reference,
                "salaryAdjustment" to doc.salaryAdjustment,
                "status" to doc.status.name,
                "rejectReason" to doc.rejectReason,
                "resolvedBy" to doc.resolvedBy?.toString(),
                "resolvedAt" to doc.resolvedAt?.toString(),
            )
        jdbc
            .sql(
                "INSERT INTO payroll_request_revision (id, tenant_id, subject_kind, subject_id, revision, snapshot, note, recorded_by, " +
                    "recorded_at) VALUES (:id, :tenant, 'STAFF_DOCUMENT', :subject, :revision, CAST(:snapshot AS jsonb), :note, :user, :now)",
            ).param("id", UuidV7.generate(clock.instant()))
            .param("tenant", TenantContext.require())
            .param("subject", doc.id)
            .param("revision", doc.revision)
            .param("snapshot", mapper.writeValueAsString(snapshot))
            .param("note", doc.rejectReason)
            .param("user", session.userId)
            .param("now", now)
            .update()
    }

    private fun checkPending(
        doc: Locked,
        expectedVersion: Long,
    ) {
        if (doc.status != DocumentStatus.PENDIENTE) {
            throw ApiException(PrlErrorCode.PRL_DOCUMENT_STATUS_INVALID, mapOf("status" to doc.status.name))
        }
        if (doc.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to doc.version))
    }

    private fun resolve(
        doc: Locked,
        status: String,
        reason: String?,
        session: CurrentSession,
    ) {
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_staff_document SET status = :status, resolved_by = :user, resolved_at = " +
                        ":now, reject_reason = :reason, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("status", status)
                .param("user", session.userId)
                .param("now", now)
                .param("reason", reason)
                .param("tenant", TenantContext.require())
                .param("id", doc.id)
                .param("version", doc.version)
                .update()
        check(updated == 1) { "the document was locked, so the conditional update must find it" }
    }

    private class Locked(
        val id: UUID,
        val employeeId: UUID,
        val kind: DocumentKind,
        val dateFrom: LocalDate,
        val dateTo: LocalDate,
        val days: Long,
        val reference: String,
        val salaryAdjustment: Long?,
        val status: DocumentStatus,
        val recordedBy: UUID,
        val rejectReason: String?,
        val resolvedBy: UUID?,
        val resolvedAt: java.time.Instant?,
        val revision: Int,
        val version: Long,
    )

    private fun lock(id: UUID): Locked? =
        jdbc
            .sql(
                "SELECT id, payroll_employee_id, kind, date_from, date_to, days, reference, salary_adjustment, status, recorded_by, " +
                    "reject_reason, resolved_by, resolved_at, revision, version FROM payroll_staff_document " +
                    "WHERE tenant_id = :tenant AND id = :id FOR UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                Locked(
                    id = rs.getObject("id", UUID::class.java),
                    employeeId = rs.getObject("payroll_employee_id", UUID::class.java),
                    kind = DocumentKind.valueOf(rs.getString("kind")),
                    dateFrom = rs.getObject("date_from", LocalDate::class.java),
                    dateTo = rs.getObject("date_to", LocalDate::class.java),
                    days = rs.getLong("days"),
                    reference = rs.getString("reference"),
                    salaryAdjustment = rs.getLong("salary_adjustment").takeUnless { rs.wasNull() },
                    status = DocumentStatus.valueOf(rs.getString("status")),
                    recordedBy = rs.getObject("recorded_by", UUID::class.java),
                    rejectReason = rs.getString("reject_reason"),
                    resolvedBy = rs.getObject("resolved_by", UUID::class.java),
                    resolvedAt = rs.getTimestamp("resolved_at")?.toInstant(),
                    revision = rs.getInt("revision"),
                    version = rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    // ---- UC-PRL-057 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: Filter,
    ): StaffDocumentListResponse {
        val conditions = mutableListOf("d.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += "d.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *filter.statuses.toTypedArray())
        }
        if (filter.kinds.isNotEmpty()) {
            conditions += "d.kind = ANY(:kinds)"
            params["kinds"] = SqlArrayValue("text", *filter.kinds.toTypedArray())
        }
        filter.employeeId?.let {
            conditions += "d.payroll_employee_id = :employee"
            params["employee"] = it
        }
        filter.from?.let {
            conditions += "d.date_to >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "d.date_from <= :to"
            params["to"] = it
        }
        val where = conditions.joinToString(" AND ")
        val order = (request.sort.map { orderOf(it) } + "d.id").joinToString()
        val total =
            jdbc
                .sql("SELECT count(*) FROM payroll_staff_document d WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val rows =
            jdbc
                .sql("$SELECT WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> documentOf(rs) }
                .list()
        return StaffDocumentListResponse(
            rows.take(request.size),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "dateFrom" -> "d.date_from"
                "createdAt" -> "d.created_at"
                "resolvedAt" -> "d.resolved_at"
                "employeeCode" -> "f.employee_code"
                else -> error("whitelisted by the list's spec")
            }
        return if (key.descending) "$column DESC NULLS LAST" else "$column NULLS LAST"
    }

    private fun read(id: UUID): StaffDocumentResponse? =
        jdbc
            .sql("$SELECT WHERE d.tenant_id = :tenant AND d.id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> documentOf(rs) }
            .optional()
            .orElse(null)

    private fun documentOf(rs: java.sql.ResultSet): StaffDocumentResponse {
        val fileId = rs.getObject("payroll_employee_id", UUID::class.java)
        return StaffDocumentResponse(
            id = rs.getObject("id", UUID::class.java),
            employeeId = fileId,
            employee = FileRef(fileId, rs.getString("employee_code")),
            kind = DocumentKind.valueOf(rs.getString("kind")),
            dateFrom = rs.getObject("date_from", LocalDate::class.java),
            dateTo = rs.getObject("date_to", LocalDate::class.java),
            days = rs.getLong("days"),
            reference = rs.getString("reference"),
            status = DocumentStatus.valueOf(rs.getString("status")),
            recordedBy = rs.getObject("recorded_by", UUID::class.java),
            recordedAt = rs.instant("created_at"),
            resolvedBy = rs.getObject("resolved_by", UUID::class.java),
            resolvedAt = rs.getTimestamp("resolved_at")?.toInstant(),
            rejectReason = rs.getString("reject_reason"),
            revision = rs.getInt("revision"),
            salaryAdjustment = rs.getLong("salary_adjustment").takeUnless { rs.wasNull() },
            version = rs.getLong("version"),
        )
    }

    // ---- reads of the run, the period and the file --------------------------------------------------------------------------

    /**
     * BR-PRL-047: the days of each approved `AUSENCIA_SIN_GOCE` and `SUSPENSION` that fall inside [start]..[end], in thousandths (the
     * calendar days where the span and the period overlap; the whole document's `days` when the span lies inside), one row per
     * document, in the order of the documents' ids. One statement, set-based. With [leaveAdjusted] (the run's computation) an
     * `AUSENCIA_SIN_GOCE` of a `SALARIO_FIJO` file that carries a `salary_adjustment` is left out: its deduction is the backed
     * adjustment prorated by the roster (BR-PRL-073), not salary ÷ 30 × days.
     */
    fun approvedDays(
        start: LocalDate,
        end: LocalDate,
        leaveAdjusted: Boolean = false,
    ): List<DocumentDays> =
        jdbc
            .sql(
                "SELECT d.id, d.payroll_employee_id, d.date_from, d.date_to, d.days FROM payroll_staff_document d " +
                    "JOIN payroll_employee f ON f.tenant_id = d.tenant_id AND f.id = d.payroll_employee_id WHERE d.tenant_id = :tenant " +
                    "AND d.status = 'APROBADO' AND d.kind IN ('AUSENCIA_SIN_GOCE', 'SUSPENSION') AND d.date_from <= :end " +
                    "AND d.date_to >= :start AND NOT (:leave AND d.kind = 'AUSENCIA_SIN_GOCE' AND d.salary_adjustment IS NOT NULL " +
                    "AND f.scheme = 'SALARIO_FIJO') ORDER BY d.id",
            ).param("tenant", TenantContext.require())
            .param("leave", leaveAdjusted)
            .param("start", start)
            .param("end", end)
            .query { rs, _ ->
                val from = rs.getObject("date_from", LocalDate::class.java)
                val to = rs.getObject("date_to", LocalDate::class.java)
                val inside = minOf(to, end).toEpochDay() - maxOf(from, start).toEpochDay() + 1
                DocumentDays(
                    documentId = rs.getObject("id", UUID::class.java),
                    fileId = rs.getObject("payroll_employee_id", UUID::class.java),
                    days = if (from >= start && to <= end) rs.getLong("days") else inside * THOUSAND,
                )
            }.list()

    /** UC-PRL-005: the number of the file's `PENDIENTE` documents. */
    fun pendingCount(fileId: UUID): Long =
        jdbc
            .sql(
                "SELECT count(*) FROM payroll_staff_document WHERE tenant_id = :tenant AND payroll_employee_id = :file AND status = 'PENDIENTE'",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .query(Long::class.java)
            .single()

    /** The codes of the files in [fileIds] with a pending pay change on or before [end], or a pending document overlapping the period. */
    fun pendingFiles(
        fileIds: Collection<UUID>,
        start: LocalDate,
        end: LocalDate,
    ): List<String> {
        if (fileIds.isEmpty()) return emptyList()
        return jdbc
            .sql(
                "SELECT f.employee_code FROM payroll_employee f WHERE f.tenant_id = :tenant AND f.id = ANY(:files) AND (" +
                    "EXISTS (SELECT 1 FROM payroll_pay_change c WHERE c.tenant_id = f.tenant_id AND c.payroll_employee_id = f.id " +
                    "AND c.status = 'PENDIENTE' AND c.effective_from <= :end) OR " +
                    "EXISTS (SELECT 1 FROM payroll_staff_document d WHERE d.tenant_id = f.tenant_id AND d.payroll_employee_id = f.id " +
                    "AND d.status = 'PENDIENTE' AND d.date_from <= :end AND d.date_to >= :start)) ORDER BY f.employee_code LIMIT 100",
            ).param("tenant", TenantContext.require())
            .param("files", SqlArrayValue("uuid", *fileIds.toTypedArray()))
            .param("start", start)
            .param("end", end)
            .query(String::class.java)
            .list()
            .filterNotNull()
    }

    internal class Filter(
        val statuses: List<String>,
        val kinds: List<String>,
        val employeeId: UUID?,
        val from: LocalDate?,
        val to: LocalDate?,
    )

    companion object {
        const val ENTITY = "payroll_staff_document"
        private const val DATE_FROM = "dateFrom"
        private const val SALARY_ADJUSTMENT = "salaryAdjustment"
        private const val THOUSAND = 1_000L
        private const val SELECT =
            "SELECT d.id, d.payroll_employee_id, f.employee_code, d.kind, d.date_from, d.date_to, d.days, d.reference, d.status, " +
                "d.recorded_by, d.created_at, d.resolved_by, d.resolved_at, d.reject_reason, d.revision, d.salary_adjustment, d.version " +
                "FROM payroll_staff_document d " +
                "JOIN payroll_employee f ON f.tenant_id = d.tenant_id AND f.id = d.payroll_employee_id"
    }
}
