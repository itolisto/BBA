package com.bbacore.integrations.dte

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/** The body of `PUT /dte-item-map` (UC-INT-012), for the OpenAPI document. */
internal data class DteItemMapRequest(
    @field:Schema(description = "The issuer's NIT, in any format BR-SUP-007 normalises")
    val issuerNit: String,
    @field:Schema(description = "1 to 500 characters, as the DTE line gives it; the server computes the key", maxLength = 500)
    val description: String,
    @field:Schema(description = "0 to 40 characters, `\"\"` when the line has none", maxLength = 40)
    val unit: String,
    @field:Schema(allowableValues = ["B"])
    val kind: String,
    val productId: UUID,
    @field:Schema(description = "Whole base units of one DTE unit", minimum = "1", maximum = "100000")
    val factor: Long,
)

/** An equivalence's item as it is now (UC-INT-012, UC-INT-013): `unavailable` says why it cannot be used, or null. */
internal data class DteItemMapProduct(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
    val active: Boolean,
    val good: Boolean,
    val purchasable: Boolean,
    @field:Schema(allowableValues = ["INACTIVE", "NOT_A_GOOD", "NOT_PURCHASABLE"], description = "Null when the item may be used")
    val unavailable: String?,
)

/** UC-INT-012's answer and UC-INT-013's item (BR-INT-010). */
internal data class DteItemMapResponse(
    val id: UUID,
    val version: Long,
    val issuerNit: String,
    val descriptionKey: String,
    val unitKey: String,
    @field:Schema(allowableValues = ["B"])
    val kind: String,
    val product: DteItemMapProduct,
    val factor: Long,
    val createdAt: Instant,
    val createdBy: DtePerson,
    val updatedAt: Instant,
    val updatedBy: DtePerson,
)
