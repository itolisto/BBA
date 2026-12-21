package com.bbacore.payroll.prl

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-PRL-042: what a pay change changes. */
internal enum class PayChangeKind {
    SUELDO,
    COMISION,
    BONO_EXTRA,
    INCENTIVO_PRODUCTIVIDAD,
    COTIZACION_INCENTIVO,
    PRESTAMO,
    CUOTA_ASOCIACION,
    ;

    /** The kinds that write a row of `payroll_pay_concept` (BR-PRL-043). */
    val isConcept: Boolean get() = this != SUELDO && this != PRESTAMO
}

/**
 * The status of a pay change (BR-PRL-042, BR-PRL-078): `RECHAZADO` is shown "No autorizada" (a close, final); `DEVUELTA` was returned
 * for correction; `BORRADOR` is saved and not sent; `DESCARTADA` is a draft let go.
 */
internal enum class PayChangeStatus { BORRADOR, PENDIENTE, DEVUELTA, APROBADO, RECHAZADO, DESCARTADA }

/** The status of a staff document (BR-PRL-047, BR-PRL-078): `DEVUELTA` was returned for correction; `RECHAZADO` only on older rows. */
internal enum class DocumentStatus { PENDIENTE, DEVUELTA, APROBADO, RECHAZADO }

/** A labour file as another record names it: its id and its code (`G-0101`). */
internal data class FileRef(
    val id: UUID,
    val code: String,
)

/** UC-PRL-051's body, for the OpenAPI document. */
internal data class PayChangeRequest(
    val kind: PayChangeKind,
    @field:Schema(
        description = "Cents a month; the monthly salary of a SUELDO, the instalment of a PRESTAMO; absent for COTIZACION_INCENTIVO",
    )
    val amount: Long?,
    @field:Schema(description = "A loan's principal in cents (PRESTAMO only)")
    val principal: Long?,
    @field:Schema(description = "The opt-in of the incentive bonus in the IGSS base (COTIZACION_INCENTIVO only)")
    val optIn: Boolean?,
    @field:Schema(description = "ISO date; the 1st or the 16th of a month", format = "date")
    val effectiveFrom: LocalDate,
    @field:Schema(description = "3 to 160 characters: why, and the reference of the written authorisation of a loan or a fee")
    val support: String,
    @field:Schema(description = "INCENTIVO_PRODUCTIVIDAD only: the written agreement, 3 to 160 characters")
    val agreement: String?,
    @field:Schema(description = "INCENTIVO_PRODUCTIVIDAD only: the indicator it pays on, 3 to 160 characters")
    val indicator: String?,
    @field:Schema(description = "V338 HR-3: true saves a draft (no round, no effect); default false")
    val draft: Boolean?,
)

/** UC-PRL-121's body: UC-PRL-051's, the kind being the change's own (it may be sent, and must equal it). */
internal data class PayChangeUpdateRequest(
    val kind: PayChangeKind?,
    @field:Schema(description = "Cents a month, as UC-PRL-051")
    val amount: Long?,
    val principal: Long?,
    val optIn: Boolean?,
    @field:Schema(description = "ISO date; the 1st or the 16th of a month", format = "date")
    val effectiveFrom: LocalDate,
    @field:Schema(description = "3 to 160 characters")
    val support: String,
    val agreement: String?,
    val indicator: String?,
    @field:Schema(description = "true saves a draft in place (a returned change cannot go back to a draft); default false: send it")
    val draft: Boolean?,
)

/** UC-PRL-053's body: the salary typed back (SUELDO only) and the approver's optional comment. */
internal data class PayChangeApproval(
    val salary: Long?,
    @field:Schema(description = "Optional comment, 1 to 300 characters, one line")
    val note: String?,
)

/** UC-PRL-054's and UC-PRL-059's body. */
internal data class ReasonRequest(
    @field:Schema(description = "3 to 300 characters, one line; refused when it says nothing (BR-PRL-079)")
    val reason: String,
)

/** UC-PRL-120's body. */
internal data class NoteRequest(
    @field:Schema(description = "3 to 300 characters, one line; refused when it says nothing (BR-PRL-079)")
    val note: String,
)

/** UC-PRL-051 (the answer), UC-PRL-052 (the list's item): one pay change. */
internal data class PayChangeResponse(
    val id: UUID,
    val employeeId: UUID,
    val employee: FileRef,
    val kind: PayChangeKind,
    val amount: Long,
    val principal: Long?,
    val optIn: Boolean?,
    @field:Schema(description = "The date applied: the date asked for, or the 1st of a later month when a run had passed BORRADOR")
    val effectiveFrom: LocalDate,
    val support: String,
    val agreement: String?,
    val indicator: String?,
    val status: PayChangeStatus,
    @field:Schema(description = "The current round; null while a draft and once discarded")
    val roundId: UUID?,
    val proposedBy: UUID,
    val proposedAt: Instant,
    val resolvedBy: UUID?,
    val resolvedAt: Instant?,
    @field:Schema(description = "The note that returned (`DEVUELTA`) or closed (`RECHAZADO`) the change")
    val rejectReason: String?,
    @field:Schema(
        description =
            "The value in force before the date: the salary, the concept or the fee; null for a " +
                "first concept, a loan or an opt-in",
    )
    val previousAmount: Long?,
    @field:Schema(description = "1, and one more each time a draft is sent or a returned change is corrected and sent")
    val revision: Int,
    @field:Schema(description = "The approver's optional comment (`APROBADO` only)")
    val decisionNote: String?,
    val version: Long,
)

internal data class PayChangeListResponse(
    val items: List<PayChangeResponse>,
    val page: PageInfo,
)

/** UC-PRL-055: one loan. */
internal data class LoanResponse(
    val id: UUID,
    val employee: FileRef,
    val principal: Long,
    val instalment: Long,
    val balance: Long,
    @field:Schema(description = "Principal less balance")
    val recovered: Long,
    val authorisation: String,
    val changeId: UUID,
    val status: LoanStatus,
    val createdAt: Instant,
)

internal enum class LoanStatus { ACTIVO, SALDADO }

internal data class LoanListResponse(
    val items: List<LoanResponse>,
    val page: PageInfo,
)

/** UC-PRL-005: a standing concept in force (or the opt-in). */
internal data class ConceptInForce(
    val kind: PayChangeKind,
    @field:Schema(description = "Cents a month; 0 for the opt-in")
    val amount: Long,
    @field:Schema(description = "The opt-in's answer; null for every other kind")
    val optIn: Boolean?,
    val validFrom: LocalDate,
    @field:Schema(description = "The approved change that wrote the row; null for an Alta's extra bonus (V338 HR-1)")
    val changeId: UUID?,
    @field:Schema(description = "The Alta that wrote the row (V338 HR-1, BR-PRL-072); null for a concept of an approved change")
    val movementId: UUID? = null,
)

/** BR-PRL-047: what a staff document is. */
internal enum class DocumentKind {
    CONTRATO,
    PERMISO_CON_GOCE,
    AUSENCIA_SIN_GOCE,
    SUSPENSION,
    ;

    /** The kinds whose days the run adds to the absences (BR-PRL-047). */
    val isAbsence: Boolean get() = this == AUSENCIA_SIN_GOCE || this == SUSPENSION
}

/** UC-PRL-056's body, for the OpenAPI document. */
internal data class StaffDocumentRequest(
    val kind: DocumentKind,
    @field:Schema(format = "date")
    val dateFrom: LocalDate,
    @field:Schema(description = "Absent only for a CONTRATO, whose end is then its start", format = "date")
    val dateTo: LocalDate?,
    @field:Schema(description = "3 to 60 characters: the paper's number or a short note")
    val reference: String,
)

/** UC-PRL-123's body. */
internal data class StaffDocumentUpdateRequest(
    @field:Schema(format = "date")
    val dateFrom: LocalDate,
    @field:Schema(description = "Absent only for a CONTRATO, whose end is then its start", format = "date")
    val dateTo: LocalDate?,
    @field:Schema(description = "3 to 60 characters")
    val reference: String,
    @field:Schema(description = "Cents, 0 to 100 000 000; AUSENCIA_SIN_GOCE only (HR-1)")
    val salaryAdjustment: Long?,
)

/** UC-PRL-056 (the answer), UC-PRL-057 (the list's item): one staff document. */
internal data class StaffDocumentResponse(
    val id: UUID,
    val employeeId: UUID,
    val employee: FileRef,
    val kind: DocumentKind,
    val dateFrom: LocalDate,
    val dateTo: LocalDate,
    @field:Schema(description = "Thousandths of a day: the calendar days of the span, computed by the server")
    val days: Long,
    val reference: String,
    val status: DocumentStatus,
    val recordedBy: UUID,
    val recordedAt: Instant,
    val resolvedBy: UUID?,
    val resolvedAt: Instant?,
    @field:Schema(description = "The note that returned (`DEVUELTA`) or rejected (`RECHAZADO`) the document")
    val rejectReason: String?,
    @field:Schema(description = "1, and one more each time a returned document is corrected and sent")
    val revision: Int,
    @field:Schema(description = "Cents, AUSENCIA_SIN_GOCE only: the backed adjustment (HR-1); null when none")
    val salaryAdjustment: Long?,
    val version: Long,
)

internal data class StaffDocumentListResponse(
    val items: List<StaffDocumentResponse>,
    val page: PageInfo,
)
