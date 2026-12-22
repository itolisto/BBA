package com.bbacore.payroll.prl.decisions

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.NamedPerson
import com.bbacore.audit.api.namedPerson
import com.bbacore.kernel.SortKey
import com.bbacore.payroll.prl.FileChangeService
import com.bbacore.payroll.prl.PayChangeKind
import com.bbacore.payroll.prl.PayChangeService
import com.bbacore.payroll.prl.StaffDocumentService
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.security.CurrentSession
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * UC-PRL-124 (BR-PRL-080): Gerencia's board, the `PENDIENTE` requests of the three kinds as one union. It has no table: each kind is read
 * through its own service's list, so the `review` object is exactly what that list returns (and masks) and the three lists' filters and
 * rules stay theirs. The pending requests are few (a run is not submitted while one stands), so the union is merged, sorted and paged
 * here, and its `total` is exact.
 */
@Service
internal class PayrollDecisionBoard(
    private val payChanges: PayChangeService,
    private val fileChanges: FileChangeService,
    private val documents: StaffDocumentService,
    private val actors: ActorDirectory,
) {
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        types: Set<DecisionType>,
        employeeId: UUID?,
        session: CurrentSession,
    ): DecisionBoardResponse {
        val pending = listOf(PENDING)
        val rows = mutableListOf<DecisionBoardRow>()
        if (types.isEmpty() || DecisionType.PAY_CHANGE in types) {
            rows +=
                everyPage { page ->
                    val answer =
                        payChanges.list(
                            whole(page),
                            PayChangeService.PayChangeFilter(pending, emptyList(), employeeId, null, null),
                        )
                    answer.items.map { change ->
                        DecisionBoardRow(
                            type = DecisionType.PAY_CHANGE,
                            id = change.id,
                            version = change.version,
                            number = null,
                            employeeId = change.employeeId,
                            employeeCode = change.employee.code,
                            kind = change.kind.name,
                            proposedBy = NamedPerson(change.proposedBy, null),
                            proposedAt = change.proposedAt,
                            own = change.proposedBy == session.userId,
                            decidable = change.proposedBy != session.userId,
                            salaryTypedBack = change.kind == PayChangeKind.SUELDO,
                            review = change,
                        )
                    } to answer.page.hasNext
                }
        }
        if (types.isEmpty() || DecisionType.FILE_CHANGE in types) {
            rows +=
                everyPage { page ->
                    val answer = fileChanges.list(whole(page), FileChangeService.Filter(pending, emptyList(), employeeId), session)
                    answer.items.map { change ->
                        DecisionBoardRow(
                            type = DecisionType.FILE_CHANGE,
                            id = change.id,
                            version = change.version,
                            number = change.number,
                            employeeId = change.employeeId,
                            employeeCode = change.employeeCode,
                            kind = change.scope.name,
                            proposedBy = NamedPerson(change.proposedBy, null),
                            proposedAt = change.proposedAt,
                            own = change.proposedBy == session.userId,
                            decidable = change.proposedBy != session.userId,
                            salaryTypedBack = false,
                            review = change,
                        )
                    } to answer.page.hasNext
                }
        }
        if (types.isEmpty() || DecisionType.STAFF_DOCUMENT in types) {
            rows +=
                everyPage { page ->
                    val answer =
                        documents.list(whole(page), StaffDocumentService.Filter(pending, emptyList(), employeeId, null, null))
                    answer.items.map { document ->
                        DecisionBoardRow(
                            type = DecisionType.STAFF_DOCUMENT,
                            id = document.id,
                            version = document.version,
                            number = null,
                            employeeId = document.employeeId,
                            employeeCode = document.employee.code,
                            kind = document.kind.name,
                            proposedBy = NamedPerson(document.recordedBy, null),
                            proposedAt = document.recordedAt,
                            own = document.recordedBy == session.userId,
                            decidable = document.recordedBy != session.userId,
                            salaryTypedBack = false,
                            review = document,
                        )
                    } to answer.page.hasNext
                }
        }
        val sorted = rows.sortedWith(comparator(request.sort))
        val names =
            actors.namesOf(
                sorted
                    .drop(request.offset)
                    .take(request.size)
                    .map { it.proposedBy.id }
                    .toSet(),
            )
        val page = sorted.drop(request.offset).take(request.size).map { it.copy(proposedBy = namedPerson(it.proposedBy.id, names)) }
        return DecisionBoardResponse(
            page,
            PageInfo(size = request.size, hasNext = sorted.size > request.offset + request.size, total = sorted.size.toLong()),
        )
    }

    /** Every page of one kind's own list, [read] answering the page's rows and whether another follows. */
    private fun everyPage(read: (Int) -> Pair<List<DecisionBoardRow>, Boolean>): List<DecisionBoardRow> {
        val all = mutableListOf<DecisionBoardRow>()
        var page = 1
        do {
            val (rows, more) = read(page)
            all += rows
            page++
        } while (more)
        return all
    }

    /** A request for a page of a kind's own list: the oldest first, each list's sort key `createdAt`, its last key being its id. */
    private fun whole(page: Int) = ListRequest(page, ListSpec.MAX_SIZE, listOf(SortKey("createdAt")), emptyMap())

    private fun comparator(keys: List<SortKey>): Comparator<DecisionBoardRow> {
        var order: Comparator<DecisionBoardRow>? = null
        // The caller's keys, then the type and the id so that a tie is always the same (the id as text sorts as the database's uuid does).
        val all = keys + (if (keys.none { it.field == TYPE }) listOf(SortKey(TYPE)) else emptyList())
        for (key in all) {
            val next = byField(key.field).let { if (key.descending) it.reversed() else it }
            order = order?.thenComparing(next) ?: next
        }
        return checkNotNull(order).thenComparing(compareBy { it.id.toString() })
    }

    private fun byField(field: String): Comparator<DecisionBoardRow> =
        when (field) {
            PROPOSED_AT -> compareBy { it.proposedAt }
            TYPE -> compareBy { it.type.name }
            EMPLOYEE_CODE -> compareBy { it.employeeCode }
            else -> error("whitelisted by the list's spec")
        }

    companion object {
        const val PROPOSED_AT = "proposedAt"
        const val TYPE = "type"
        const val EMPLOYEE_CODE = "employeeCode"
        private const val PENDING = "PENDIENTE"
    }
}
