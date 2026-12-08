package com.bbacore.partners.cli

import com.bbacore.approval.api.Approvals
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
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

/**
 * The associates' roster batch (BR-CLI-014): its load (UC-CLI-010), its reads (UC-CLI-011, UC-CLI-016) and its bulk decisions (UC-CLI-012, UC-CLI-017, UC-CLI-018). A
 * member is a customer like any other: [CustomerService] inserts it and checks it as UC-CLI-003 does, and each bulk step is the
 * engine's step of the member's own round (decision 1 a: the engine unchanged). Which members are at a step is read from the
 * customer row alone ([BatchStep]), so nothing here reads the engine's tables.
 */
@Service
internal class CustomerBatchService(
    private val jdbc: JdbcClient,
    private val customers: CustomerService,
    private val approvals: Approvals,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-CLI-010. [rows] are the rows as read, each with the segment SOCIO and the type PERSONA. All or none. */
    @Transactional
    fun create(
        sourceLabel: String,
        rows: List<CustomerValues>,
        session: CurrentSession,
    ): CustomerBatchResponse {
        val errors = mutableListOf<FieldError>()
        val completes =
            rows.mapIndexed { index, row ->
                val (complete, rowErrors) = customers.checkNew(row) // E2: BR-CLI-002, BR-CLI-003, BR-CLI-013
                errors += rowErrors.map { it.copy(field = "${rowPrefix(index)}${it.field}") }
                complete to rowErrors.any { it.field == CustomerField.NIT.json }
            }
        errors += repeats(completes) // E3
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)

        val now = clock.instant()
        val id = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO customer_batch (id, tenant_id, source_label, row_count, created_at, created_by) " +
                    "VALUES (:id, :tenant, :label, :count, :at, :by)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to TenantContext.require(),
                    "label" to sourceLabel,
                    "count" to rows.size,
                    "at" to now.toSqlTimestamp(),
                    "by" to session.userId,
                ),
            ).update()
        try {
            completes.forEach { (complete, _) -> customers.insert(complete, id, session) }
        } catch (refused: DuplicateKeyException) {
            // Another request took one of the codes or documents after the check (E3): the unique index decides.
            throw customers.notUnique(refused)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer_batch.create",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("sourceLabel" to sourceLabel, "rowCount" to rows.size),
            ),
        )
        return checkNotNull(views(listOf(checkNotNull(find(id))), withMembers = false).singleOrNull())
    }

    /** UC-CLI-011: the company's batches, newest first (then the id), offset paging. */
    @Transactional(readOnly = true)
    fun list(request: ListRequest): ListResponse<CustomerBatchResponse> {
        val tenant = TenantContext.require()
        val direction = if (request.sort.first().descending) "DESC" else "ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $BATCH_COLUMNS FROM customer_batch b WHERE b.tenant_id = :tenant " +
                        "ORDER BY b.created_at $direction, b.id $direction LIMIT :limit OFFSET :offset",
                ).params(mapOf("tenant" to tenant, "limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> batch(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM customer_batch WHERE tenant_id = :tenant")
                .param("tenant", tenant)
                .query(Long::class.java)
                .single()
        return ListResponse(
            views(rows.take(request.size), withMembers = false),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** UC-CLI-016: one batch with its members, and its read token (the sum of the members' versions). */
    @Transactional(readOnly = true)
    fun get(id: UUID): Pair<CustomerBatchResponse, Long> {
        val batch = find(id) ?: throw notFound()
        val view = views(listOf(batch), withMembers = true).single()
        return view to token(checkNotNull(view.members))
    }

    /**
     * UC-CLI-012, UC-CLI-017, UC-CLI-018: [step]'s action on the members at it: VALIDATION validates (or rejects), APPROVAL approves (or rejects, with a
     * [reason]). The members locked in id order, the token compared, BR-CLI-010 checked for each one acted on (not on a rejection),
     * then each member's engine step, one update of their statuses and each one's audit event. All or none.
     */
    @Transactional
    fun decide(
        id: UUID,
        step: BatchStep,
        reason: String?,
        expectedToken: Long,
        session: CurrentSession,
    ): Pair<BatchDecisionResponse, Long> {
        val reject = reason != null
        // E1 before anything is read or locked: the permission of the step (a rejection's depends on the step it names).
        val needed = if (step == BatchStep.VALIDATION) CliPermissions.CUSTOMER_REVIEW else CliPermissions.CUSTOMER_APPROVE
        if (needed !in session.permissions) throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to needed))
        find(id) ?: throw notFound()
        val members = lockMembers(id)
        val current = members.sumOf { it.version }
        if (current != expectedToken) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current)) // E5
        val (acted, others) = members.partition { BatchStep.of(it.status, it.version) == step }
        if (acted.isEmpty()) throw ApiException(CliErrorCode.CLI_STATUS_INVALID, mapOf("step" to step.name)) // E2
        if (!reject) {
            val unqualified =
                acted.mapNotNull { member ->
                    val missing = customers.missingQualifications(member.qualification)
                    if (missing.isEmpty()) null else mapOf("code" to member.code, "missing" to missing)
                }
            if (unqualified.isNotEmpty()) throw ApiException(CliErrorCode.CLI_NOT_QUALIFIED, mapOf("members" to unqualified)) // E3
        }

        // E4: the engine applies BR-APR-002 to each member's round; its refusal rolls the whole action back.
        acted.forEach { member ->
            val round = checkNotNull(member.roundId)
            when {
                reject -> approvals.reject(round, session.userId, checkNotNull(reason))
                step == BatchStep.VALIDATION -> approvals.validate(round, session.userId)
                else -> approvals.approve(round, session.userId)
            }
        }
        val next =
            when {
                reject -> CustomerStatus.RECHAZADO
                step == BatchStep.VALIDATION -> CustomerStatus.PENDIENTE_APROBACION
                else -> CustomerStatus.ACTIVO
            }
        val updated =
            jdbc
                .sql(
                    "UPDATE customer SET status = :status, updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND batch_id = :batch AND id IN (:ids) AND status = :from AND version = :version",
                ).params(
                    mapOf(
                        "status" to next.name,
                        "at" to clock.instant().toSqlTimestamp(),
                        "by" to session.userId,
                        "tenant" to TenantContext.require(),
                        "batch" to id,
                        "ids" to acted.map { it.id },
                        "from" to step.status.name,
                        "version" to step.version,
                    ),
                ).update()
        check(updated == acted.size) { "the members were locked, so the conditional update must find each one" }

        val action =
            when {
                reject -> "reject"
                step == BatchStep.VALIDATION -> "validate"
                else -> "approve"
            }
        val severity = if (reject) AuditSeverity.WARNING else AuditSeverity.INFO
        acted.forEach { member ->
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(session.userId),
                    action = "customer.$action",
                    entityType = CustomerService.ENTITY,
                    entityId = member.id,
                    before = mapOf("code" to member.code, "status" to member.status.name),
                    after =
                        mapOf("code" to member.code, "status" to next.name, "batchId" to id) +
                            (if (reject) mapOf("reason" to reason) else emptyMap()),
                    severity = severity,
                ),
            )
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer_batch.$action",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("step" to step.name, "acted" to acted.size) + (if (reject) mapOf("reason" to reason) else emptyMap()),
                severity = severity,
            ),
        )
        val leftOut =
            others.map { member ->
                // CHANGED: at the step's status but changed since (an edit, a mark, another round); STATUS: at another step.
                BatchLeftOut(member.code, member.status, if (member.status == step.status) CHANGED else STATUS)
            }
        val (view, token) = get(id)
        return BatchDecisionResponse(acted.size, leftOut, view) to token
    }

    /** E3 (BR-CLI-002, BR-CLI-013): a code or a document of its kind repeated in the file, or already a customer's. */
    private fun repeats(completes: List<Pair<CustomerValues, Boolean>>): List<FieldError> {
        val errors = mutableListOf<FieldError>()
        val documents = mutableMapOf<Pair<String, String>, Int>()
        val codes = mutableMapOf<String, Int>()
        completes.forEachIndexed { index, (complete, nitRefused) ->
            val nit = complete[CustomerField.NIT] as String?
            val kind = complete[CustomerField.ID_KIND] as String
            if (!nitRefused && nit != null && documents.putIfAbsent(kind to nit, index) != null) {
                errors += FieldError("${rowPrefix(index)}${CustomerField.NIT.json}", FieldErrorCode.NOT_UNIQUE)
            }
            val code = complete[CustomerField.EMPLOYEE_CODE] as String?
            if (code != null && codes.putIfAbsent(code, index) != null) {
                errors += FieldError("${rowPrefix(index)}${CustomerField.EMPLOYEE_CODE.json}", FieldErrorCode.NOT_UNIQUE)
            }
        }
        val tenant = TenantContext.require()
        val takenDocuments =
            if (documents.isEmpty()) {
                emptySet()
            } else {
                jdbc
                    .sql("SELECT id_kind, nit FROM customer WHERE tenant_id = :tenant AND id_kind IN ('NIT', 'CUI') AND nit IN (:nits)")
                    .params(mapOf("tenant" to tenant, "nits" to documents.keys.map { it.second }.distinct()))
                    .query { rs, _ -> rs.getString("id_kind") to rs.getString("nit") }
                    .set()
            }
        val takenCodes =
            if (codes.isEmpty()) {
                emptySet()
            } else {
                jdbc
                    .sql("SELECT employee_code FROM customer WHERE tenant_id = :tenant AND employee_code IN (:codes)")
                    .params(mapOf("tenant" to tenant, "codes" to codes.keys.toList()))
                    .query(String::class.java)
                    .set()
            }
        documents.forEach { (document, index) ->
            if (document in takenDocuments) {
                errors += FieldError("${rowPrefix(index)}${CustomerField.NIT.json}", FieldErrorCode.NOT_UNIQUE)
            }
        }
        codes.forEach { (code, index) ->
            if (code in takenCodes) {
                errors += FieldError("${rowPrefix(index)}${CustomerField.EMPLOYEE_CODE.json}", FieldErrorCode.NOT_UNIQUE)
            }
        }
        return errors
    }

    private fun find(id: UUID): BatchRow? =
        jdbc
            .sql("SELECT $BATCH_COLUMNS FROM customer_batch b WHERE b.tenant_id = :tenant AND b.id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> batch(rs) }
            .optional()
            .orElse(null)

    /** The lock order of UC-CLI-012, UC-CLI-017 and UC-CLI-018: the members in id order, `FOR UPDATE` as the single actions take a customer. */
    private fun lockMembers(batchId: UUID): List<MemberRow> =
        jdbc
            .sql(
                "SELECT $MEMBER_COLUMNS FROM customer c WHERE c.tenant_id = :tenant AND c.batch_id = :batch ORDER BY c.id FOR UPDATE",
            ).param("tenant", TenantContext.require())
            .param("batch", batchId)
            .query { rs, _ -> member(rs) }
            .list()

    /**
     * The batches with their counts, one grouped statement over their members (UC-CLI-011, `**Counts:**`); with the members of each
     * when [withMembers] (one batch, UC-CLI-016 and the bulk decisions' answer).
     */
    private fun views(
        batches: List<BatchRow>,
        withMembers: Boolean,
    ): List<CustomerBatchResponse> {
        if (batches.isEmpty()) return emptyList()
        val tenant = TenantContext.require()
        val ids = batches.map { it.id }
        val counts =
            jdbc
                .sql(
                    """
                    SELECT c.batch_id,
                           count(*) FILTER (WHERE c.status = 'PENDIENTE_VALIDACION') AS pending_validation,
                           count(*) FILTER (WHERE c.status = 'PENDIENTE_APROBACION') AS pending_approval,
                           count(*) FILTER (WHERE c.status = 'ACTIVO') AS active,
                           count(*) FILTER (WHERE c.status = 'RECHAZADO') AS rejected,
                           count(*) FILTER (WHERE c.status IN (:other)) AS other,
                           count(*) FILTER (WHERE c.status = :validationStatus AND c.version = :validationVersion) AS at_validation,
                           count(*) FILTER (WHERE c.status = :approvalStatus AND c.version = :approvalVersion) AS at_approval
                      FROM customer c
                     WHERE c.tenant_id = :tenant AND c.batch_id IN (:ids)
                     GROUP BY c.batch_id
                     ORDER BY c.batch_id
                    """.trimIndent(),
                ).params(
                    mapOf(
                        "tenant" to tenant,
                        "ids" to ids,
                        "other" to OTHER.map { it.name },
                        "validationStatus" to BatchStep.VALIDATION.status.name,
                        "validationVersion" to BatchStep.VALIDATION.version,
                        "approvalStatus" to BatchStep.APPROVAL.status.name,
                        "approvalVersion" to BatchStep.APPROVAL.version,
                    ),
                ).query { rs, _ ->
                    rs.getObject("batch_id", UUID::class.java) to
                        Triple(
                            CustomerBatchCounts(
                                pendingValidation = rs.getInt("pending_validation"),
                                pendingApproval = rs.getInt("pending_approval"),
                                active = rs.getInt("active"),
                                rejected = rs.getInt("rejected"),
                                other = rs.getInt("other"),
                            ),
                            rs.getInt("at_validation"),
                            rs.getInt("at_approval"),
                        )
                }.list()
                .toMap()
        val members =
            if (!withMembers) {
                emptyMap()
            } else {
                jdbc
                    .sql(
                        "SELECT c.batch_id, $MEMBER_COLUMNS FROM customer c WHERE c.tenant_id = :tenant AND c.batch_id IN (:ids) " +
                            "ORDER BY c.batch_id, c.employee_code NULLS LAST, c.id",
                    ).params(mapOf("tenant" to tenant, "ids" to ids))
                    .query { rs, _ -> rs.getObject("batch_id", UUID::class.java) to member(rs) }
                    .list()
                    .groupBy({ it.first }, { it.second })
            }
        val names = actors.namesOf(batches.mapNotNull { it.createdBy }.toSet())
        return batches.map { batch ->
            val (count, atValidation, atApproval) = checkNotNull(counts[batch.id]) { "a batch has members (customer_batch_count_tg)" }
            CustomerBatchResponse(
                id = batch.id,
                sourceLabel = batch.sourceLabel,
                rowCount = batch.rowCount,
                createdAt = batch.createdAt,
                createdBy = batch.createdBy,
                createdByName = batch.createdBy?.let { names[it] },
                counts = count,
                atValidation = atValidation,
                atApproval = atApproval,
                members =
                    if (withMembers) {
                        members[batch.id].orEmpty().map {
                            CustomerBatchMember(
                                id = it.id,
                                code = it.code,
                                legalName = it.legalName,
                                idKind = it.idKind,
                                nit = it.nit,
                                employeeCode = it.employeeCode,
                                status = it.status,
                                version = it.version,
                                batchStep = BatchStep.of(it.status, it.version),
                            )
                        }
                    } else {
                        null
                    },
            )
        }
    }

    private fun token(members: List<CustomerBatchMember>): Long = members.sumOf { it.version }

    private fun batch(rs: ResultSet) =
        BatchRow(
            id = rs.getObject("id", UUID::class.java),
            sourceLabel = rs.getString("source_label"),
            rowCount = rs.getInt("row_count"),
            createdAt = rs.getTimestamp("created_at").toInstant(),
            createdBy = rs.getObject("created_by", UUID::class.java),
        )

    private fun member(rs: ResultSet) =
        MemberRow(
            id = rs.getObject("id", UUID::class.java),
            code = rs.getString("code"),
            legalName = rs.getString("legal_name"),
            idKind = rs.getString("id_kind"),
            nit = rs.getString("nit"),
            employeeCode = rs.getString("employee_code"),
            status = CustomerStatus.valueOf(rs.getString("status")),
            version = rs.getLong("version"),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            qualification =
                mapOf(
                    CustomerField.FISCAL_VERIFIED to rs.getBoolean("fiscal_verified"),
                    CustomerField.VAT_EXEMPT to rs.getBoolean("vat_exempt"),
                    CustomerField.EXEMPTION_VALID_UNTIL to rs.getObject("exemption_valid_until", LocalDate::class.java),
                ),
        )

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private data class BatchRow(
        val id: UUID,
        val sourceLabel: String,
        val rowCount: Int,
        val createdAt: java.time.Instant,
        val createdBy: UUID?,
    )

    private data class MemberRow(
        val id: UUID,
        val code: String,
        val legalName: String,
        val idKind: String,
        val nit: String,
        val employeeCode: String?,
        val status: CustomerStatus,
        val version: Long,
        val roundId: UUID?,
        /** The fields BR-CLI-010 reads. */
        val qualification: CustomerValues,
    )

    companion object {
        const val ENTITY = "customer_batch"
        const val MAX_ROWS = 500
        private const val CHANGED = "CHANGED"
        private const val STATUS = "STATUS"
        private val OTHER = setOf(CustomerStatus.INACTIVO, CustomerStatus.BLOQUEADO)
        private const val BATCH_COLUMNS = "b.id, b.source_label, b.row_count, b.created_at, b.created_by"
        private const val MEMBER_COLUMNS =
            "c.id, c.code, c.legal_name, c.id_kind, c.nit, c.employee_code, c.status, c.version, c.current_round_id, " +
                "c.fiscal_verified, c.vat_exempt, c.exemption_valid_until"

        fun rowPrefix(index: Int) = "rows[$index]."
    }
}
