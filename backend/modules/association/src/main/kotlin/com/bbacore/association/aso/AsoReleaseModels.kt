package com.bbacore.association.aso

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The body of UC-ASO-059: the one file the browser is about to send, the part `pagare`. */
internal data class PromissoryUploadRequest(
    @field:Schema(allowableValues = ["application/pdf", "image/jpeg", "image/png"], example = "application/pdf")
    val contentType: String,
    @field:Schema(description = "Bytes, 1 to 8 000 000 (BR-ASO-019)")
    val size: Long,
)

/** A presigned `PUT`: send the file's bytes to `url` with exactly `headers` (ADR-0019). */
internal data class PromissoryUploadLink(
    val url: String,
    val headers: Map<String, String>,
)

/** UC-ASO-059: the upload id and the link of the pagaré's part. */
internal data class PromissoryUploadResponse(
    val uploadId: UUID,
    @field:Schema(description = "After this the link and the upload id no longer work")
    val expiresAt: Instant,
    val pagare: PromissoryUploadLink,
)

/** The body of UC-ASO-049. */
internal data class PromissoryConfirmRequest(
    val uploadId: UUID,
    @field:Schema(
        description = "`YYYY-MM-DD`: the day the pagaré was signed; from its issue date to the planned disbursement date, not after today",
    )
    val signedOn: LocalDate,
    @field:Schema(
        description = "1 to 40 characters, unique among the company's loans and not the request's own reference; never in the audit event",
    )
    val contractSignedReference: String,
)

/** The body of UC-ASO-050; both fields are optional. */
internal data class ReleaseSignRequest(
    @field:Schema(
        allowableValues = ["PRESIDENCIA", "VICEPRESIDENCIA", "TESORERIA"],
        description = "The seat the caller signs as; they must hold its code. Required when they hold several seats",
    )
    val seat: String?,
    @field:Schema(description = "1 to 100 characters: the act that gives the signer the seat; never in the audit event nor the log")
    val actReference: String?,
)

/** The body of UC-ASO-051. */
internal data class ReleaseRejectRequest(
    @field:Schema(description = "1 to 500 characters; kept in the round's step and the loan's row only")
    val reason: String,
)
