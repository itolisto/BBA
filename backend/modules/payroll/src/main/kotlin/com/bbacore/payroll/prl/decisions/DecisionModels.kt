package com.bbacore.payroll.prl.decisions

import com.bbacore.audit.api.NamedPerson
import com.bbacore.payroll.prl.FileChangeResponse
import com.bbacore.payroll.prl.PayChangeResponse
import com.bbacore.payroll.prl.StaffDocumentResponse
import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The three kinds of request on Gerencia's board (BR-PRL-080). The declaration order is the order of their names as text, the batch's lock order. */
internal enum class DecisionType { FILE_CHANGE, PAY_CHANGE, STAFF_DOCUMENT }

/** What Gerencia decides on a request (UC-PRL-125): authorise it, return it to RR. HH. or close it "No autorizada". */
internal enum class DecisionChoice { AUTORIZAR, DEVOLVER, CERRAR }

/** UC-PRL-124: one request waiting for a decision, with the request itself as its own list returns it. */
internal data class DecisionBoardRow(
    val type: DecisionType,
    val id: UUID,
    @field:Schema(description = "What UC-PRL-125 names to decide the request")
    val version: Long,
    @field:Schema(description = "`FI-YYYY-NNNNNN` of a file change; null for the other two")
    val number: String?,
    val employeeId: UUID,
    val employeeCode: String,
    @field:Schema(description = "The pay change's kind, the file change's scope or the document's kind")
    val kind: String,
    @field:Schema(description = "Who proposed the pay change or file change, or recorded the document, named (BR-AUD-005)")
    val proposedBy: NamedPerson,
    val proposedAt: Instant,
    @field:Schema(description = "True when the caller proposed or recorded the request")
    val own: Boolean,
    @field:Schema(description = "`!own`: the proposer's own request is never decidable (BR-APR-002)")
    val decidable: Boolean,
    @field:Schema(description = "True for a pay change of kind `SUELDO`: the salary is typed back to authorise it")
    val salaryTypedBack: Boolean,
    @field:Schema(
        description = "The request exactly as its own list returns it",
        oneOf = [PayChangeResponse::class, FileChangeResponse::class, StaffDocumentResponse::class],
    )
    val review: Any,
)

internal data class DecisionBoardResponse(
    val items: List<DecisionBoardRow>,
    val page: PageInfo,
)

/** UC-PRL-125's item, for the OpenAPI document. */
internal data class DecisionItemRequest(
    val type: DecisionType,
    val id: UUID,
    @field:Schema(description = "The version of the request the board showed", minimum = "1")
    val version: Long,
    val decision: DecisionChoice,
    @field:Schema(
        description =
            "Required for DEVOLVER and CERRAR (BR-PRL-079); optional for AUTORIZAR of a pay change or file change; refused for a document",
    )
    val note: String?,
    @field:Schema(description = "Cents: the salary typed back, required to AUTORIZAR a pay change of kind SUELDO and refused elsewhere")
    val salary: Long?,
)

/** UC-PRL-125's body, for the OpenAPI document. */
internal data class DecisionBatchRequest(
    @field:Schema(description = "1 to 100 items; every one is applied or none is")
    val items: List<DecisionItemRequest>,
)

/** One decided item, in the request's order. */
internal data class DecisionResult(
    val type: DecisionType,
    val id: UUID,
    val decision: DecisionChoice,
    @field:Schema(description = "The request's resulting status, as its own use case gives it")
    val status: String,
    val version: Long,
    @field:Schema(description = "The date applied of an authorised pay change; null otherwise")
    val effectiveFrom: LocalDate?,
    @field:Schema(description = "An authorised `PAGO` file change that wrote bank details: whether they are verified; null otherwise")
    val bankVerified: Boolean?,
)

internal data class DecisionBatchResponse(
    val decided: List<DecisionResult>,
)

/** A checked item of the request: [index] is its place in the request, which an error names. */
internal class DecisionItem(
    val index: Int,
    val type: DecisionType,
    val id: UUID,
    val version: Long,
    val choice: DecisionChoice,
    val note: String?,
    val salary: Long?,
)
