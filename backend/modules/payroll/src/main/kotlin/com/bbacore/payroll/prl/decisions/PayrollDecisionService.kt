package com.bbacore.payroll.prl.decisions

import com.bbacore.partners.api.Employees
import com.bbacore.payroll.prl.FileChangeService
import com.bbacore.payroll.prl.FileChangeStatus
import com.bbacore.payroll.prl.PayChangeKind
import com.bbacore.payroll.prl.PayChangeService
import com.bbacore.payroll.prl.PayChangeStatus
import com.bbacore.payroll.prl.StaffDocumentService
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-125 (BR-PRL-080, BR-PRL-079, BR-PRL-042, BR-PRL-047, BR-PRL-077, BR-APR-002): Gerencia's decisions on several requests at once.
 * It calls the three services that decide one request, in one transaction (the one the idempotency run opens, which this method
 * joins), and reimplements none of them.
 *
 * **Atomicity.** Nothing on this path opens another transaction (`REQUIRES_NEW`, `NOT_SUPPORTED`, a `TransactionTemplate`), so an
 * exception that leaves [decide] rolls back every write of every item. A service's refusal is never caught to go on: it is caught only
 * to be thrown again with the item's own `params`, because the service's proxy has already marked the shared transaction rollback-only.
 *
 * **Lock order** (UC-PRL-125 "Lock order of the batch"): every request, then the pay periods the documents' spans overlap, then every
 * labour file, then their employee partners, each in id order; only then does a service run, in the order of type and id.
 */
@Service
internal class PayrollDecisionService(
    private val jdbc: JdbcClient,
    private val employees: Employees,
    private val payChanges: PayChangeService,
    private val fileChanges: FileChangeService,
    private val documents: StaffDocumentService,
    private val mapper: JsonMapper,
) {
    /** What the lock statements read of a request: its kind (a pay change's), its file and (a document's) its span. */
    private class Locked(
        val kind: String?,
        val fileId: UUID,
        val from: LocalDate?,
        val to: LocalDate?,
    )

    @Transactional
    fun decide(
        items: List<DecisionItem>,
        session: CurrentSession,
    ): DecisionBatchResponse {
        val sorted = items.sortedWith(compareBy<DecisionItem> { it.type.name }.thenBy { it.id.toString() })
        val locked = lockAll(sorted)
        checkRowShape(sorted, locked)
        val results = mutableMapOf<Int, DecisionResult>()
        for (item in sorted) {
            val result =
                try {
                    apply(item, session)
                } catch (refused: ApiException) {
                    throw withItem(refused, item)
                }
            results[item.index] = result
        }
        return DecisionBatchResponse(items.map { checkNotNull(results[it.index]) })
    }

    // ---- stage 2: locks -----------------------------------------------------------------------------------------------------

    private fun lockAll(sorted: List<DecisionItem>): Map<Pair<DecisionType, UUID>, Locked> {
        val locked = mutableMapOf<Pair<DecisionType, UUID>, Locked>()
        // (a) the requests, one statement per kind, `FOR UPDATE` in id order (the mode the services take)
        for (type in DecisionType.entries) {
            val ids = sorted.filter { it.type == type }.map { it.id }
            if (ids.isEmpty()) continue
            jdbc
                .sql(requestSql(type))
                .param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    val id = rs.getObject("id", UUID::class.java)
                    locked[type to id] =
                        Locked(
                            kind = if (type == DecisionType.PAY_CHANGE) rs.getString("kind") else null,
                            fileId = rs.getObject("payroll_employee_id", UUID::class.java),
                            from = if (type == DecisionType.STAFF_DOCUMENT) rs.getObject("date_from", LocalDate::class.java) else null,
                            to = if (type == DecisionType.STAFF_DOCUMENT) rs.getObject("date_to", LocalDate::class.java) else null,
                        )
                }.list()
        }
        // BR-PRL-080: a request that is not the company's (another company's included) or does not exist; the lowest request index
        sorted.filter { (it.type to it.id) !in locked }.minByOrNull { it.index }?.let {
            throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND, DecisionErrors.itemParams(it.index, it.type, it.id))
        }
        // (b) the pay periods the documents' spans overlap, `FOR SHARE` in id order (the statement `StaffDocumentService.approve` runs)
        val spans = sorted.filter { it.type == DecisionType.STAFF_DOCUMENT }.map { checkNotNull(locked[it.type to it.id]) }
        if (spans.isNotEmpty()) {
            jdbc
                .sql(
                    "SELECT p.id FROM payroll_period p WHERE p.tenant_id = :tenant AND EXISTS (SELECT 1 FROM " +
                        "unnest(CAST(:froms AS text[]), CAST(:tos AS text[])) AS s(f, t) WHERE p.start_date <= CAST(s.t AS date) " +
                        "AND p.end_date >= CAST(s.f AS date)) ORDER BY p.id FOR SHARE OF p",
                ).param("tenant", TenantContext.require())
                .param("froms", SqlArrayValue("text", *spans.map { checkNotNull(it.from).toString() }.toTypedArray()))
                .param("tos", SqlArrayValue("text", *spans.map { checkNotNull(it.to).toString() }.toTypedArray()))
                .query(UUID::class.java)
                .list()
        }
        // (c) the labour file of every item's employee, `FOR UPDATE` in id order (the order `MovementAuthorisation` takes them in)
        val fileIds = locked.values.map { it.fileId }.distinct()
        val partners =
            jdbc
                .sql(
                    "SELECT employee_id FROM payroll_employee WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR UPDATE",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *fileIds.toTypedArray()))
                .query { rs, _ -> rs.getObject("employee_id", UUID::class.java) }
                .list()
        // (d) their employee partners in id order (`Employees.lockAll`, as `FileChangeService.approve` does after the file)
        employees.lockAll(partners.distinct().sortedBy { it.toString() })
        return locked
    }

    private fun requestSql(type: DecisionType): String =
        when (type) {
            DecisionType.PAY_CHANGE ->
                "SELECT id, kind, payroll_employee_id FROM payroll_pay_change WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                    "ORDER BY id FOR UPDATE"
            DecisionType.FILE_CHANGE ->
                "SELECT id, payroll_employee_id FROM payroll_file_change WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                    "ORDER BY id FOR UPDATE"
            DecisionType.STAFF_DOCUMENT ->
                "SELECT id, payroll_employee_id, date_from, date_to FROM payroll_staff_document WHERE tenant_id = :tenant " +
                    "AND id = ANY(:ids) ORDER BY id FOR UPDATE"
        }

    // ---- stage 3: the shape that depends on the row -------------------------------------------------------------------------

    /** The salary is required exactly for `AUTORIZAR` of a `SUELDO` pay change and refused (`NOT_ALLOWED_VALUE`) on any other. */
    private fun checkRowShape(
        sorted: List<DecisionItem>,
        locked: Map<Pair<DecisionType, UUID>, Locked>,
    ) {
        val errors = mutableListOf<FieldError>()
        sorted
            .filter { it.type == DecisionType.PAY_CHANGE && it.choice == DecisionChoice.AUTORIZAR }
            .sortedBy { it.index }
            .forEach { item ->
                val salaryChange = checkNotNull(locked[item.type to item.id]).kind == PayChangeKind.SUELDO.name
                val path = "items[${item.index}].salary"
                if (salaryChange && item.salary == null) errors += FieldError(path, FieldErrorCode.REQUIRED)
                if (!salaryChange && item.salary != null) errors += FieldError(path, FieldErrorCode.NOT_ALLOWED_VALUE)
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    // ---- stage 4: each item through its service -----------------------------------------------------------------------------

    private fun apply(
        item: DecisionItem,
        session: CurrentSession,
    ): DecisionResult =
        when (item.type) {
            DecisionType.PAY_CHANGE -> applyPayChange(item, session)
            DecisionType.FILE_CHANGE -> applyFileChange(item, session)
            DecisionType.STAFF_DOCUMENT -> applyDocument(item, session)
        }

    private fun applyPayChange(
        item: DecisionItem,
        session: CurrentSession,
    ): DecisionResult {
        val change =
            when (item.choice) {
                DecisionChoice.AUTORIZAR -> payChanges.approve(item.id, item.version, approvalBody(item), session)
                DecisionChoice.DEVOLVER ->
                    payChanges.decide(
                        item.id,
                        item.version,
                        PayChangeStatus.DEVUELTA,
                        checkNotNull(item.note),
                        session,
                    )
                DecisionChoice.CERRAR ->
                    payChanges.decide(
                        item.id,
                        item.version,
                        PayChangeStatus.RECHAZADO,
                        checkNotNull(item.note),
                        session,
                    )
            }
        return DecisionResult(
            item.type,
            item.id,
            item.choice,
            change.status.name,
            change.version,
            change.effectiveFrom.takeIf { item.choice == DecisionChoice.AUTORIZAR },
            null,
        )
    }

    /** The body UC-PRL-053 reads: `{salary, note}` for a `SUELDO`, `{note}` otherwise (stage 3 has refused any other combination). */
    private fun approvalBody(item: DecisionItem): JsonNode {
        val body = mapper.createObjectNode()
        item.salary?.let { body.put("salary", it) }
        item.note?.let { body.put("note", it) }
        return body
    }

    private fun applyFileChange(
        item: DecisionItem,
        session: CurrentSession,
    ): DecisionResult {
        val change =
            when (item.choice) {
                DecisionChoice.AUTORIZAR -> fileChanges.approve(item.id, item.version, item.note, session)
                DecisionChoice.DEVOLVER ->
                    fileChanges.decide(item.id, item.version, FileChangeStatus.DEVUELTA, checkNotNull(item.note), session)
                DecisionChoice.CERRAR ->
                    fileChanges.decide(item.id, item.version, FileChangeStatus.NO_AUTORIZADA, checkNotNull(item.note), session)
            }
        return DecisionResult(item.type, item.id, item.choice, change.status.name, change.version, null, change.bankVerified)
    }

    private fun applyDocument(
        item: DecisionItem,
        session: CurrentSession,
    ): DecisionResult {
        val document =
            when (item.choice) {
                DecisionChoice.AUTORIZAR -> documents.approve(item.id, item.version, session)
                DecisionChoice.DEVOLVER -> documents.returnForCorrection(item.id, item.version, checkNotNull(item.note), session)
                DecisionChoice.CERRAR -> error("a document is never closed: the reader refuses CERRAR")
            }
        return DecisionResult(item.type, item.id, item.choice, document.status.name, document.version, null, null)
    }

    /** The service's own refusal with the item's place in the request added and its field paths under `items[i]`. */
    private fun withItem(
        refused: ApiException,
        item: DecisionItem,
    ): ApiException =
        ApiException(
            refused.errorCode,
            refused.params + DecisionErrors.itemParams(item.index, item.type, item.id),
            refused.fieldErrors.map { FieldError("items[${item.index}].${it.field}", it.code, it.params) },
            refused.headers,
        )
}
