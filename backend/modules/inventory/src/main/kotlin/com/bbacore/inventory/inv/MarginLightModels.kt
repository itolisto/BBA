package com.bbacore.inventory.inv

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/** BR-INV-027: the band a margin falls in. */
internal enum class MarginLight {
    RED,
    YELLOW,
    GREEN,
}

/** Where a light rule comes from (BR-INV-027): the item's nearest node with a rule of its own, the company's, or the default. */
internal enum class LightRuleSource {
    NODE,
    ROOT,
    DEFAULT,
}

@Schema(description = "The thresholds of a light rule in basis points: red below `startBp`, yellow below `endBp`, green from it")
internal data class LightBands(
    val startBp: Int,
    val endBp: Int,
)

@Schema(description = "The rule that applies to an item or a node (BR-INV-027)")
internal data class EffectiveLightRule(
    val startBp: Int,
    val endBp: Int,
    @field:Schema(description = "`NODE`, `ROOT` or `DEFAULT` (2 000 / 3 000)") val source: LightRuleSource,
    @field:Schema(description = "The node whose own rule applies; null for `ROOT` and `DEFAULT`") val nodeId: UUID?,
)

@Schema(description = "A rule of its own, with its version for UC-INV-040's `If-Match`")
internal data class OwnLightRule(
    val startBp: Int,
    val endBp: Int,
    val version: Long,
    val updatedAt: Instant,
    val updatedBy: PersonRef,
)

@Schema(description = "A catalogue node as the light rules list it")
internal data class LightRuleNode(
    val id: UUID,
    val code: String,
    val name: String,
    val path: String,
    val level: Int,
    val parentId: UUID?,
    val active: Boolean,
)

@Schema(description = "One node of UC-INV-029: its own rule, if any, and the rule that applies to its items")
internal data class LightRuleNodeItem(
    val node: LightRuleNode,
    @field:Schema(description = "Null when the node uses the rule above it") val rule: OwnLightRule?,
    val effective: EffectiveLightRule,
)

@Schema(description = "One change of a light rule (BR-INV-027)")
internal data class LightRuleChange(
    val id: UUID,
    @field:Schema(description = "Null for the company's rule") val node: LightRuleNode?,
    @field:Schema(description = "Null when there was none") val before: LightBands?,
    @field:Schema(description = "Null when it was cleared (\"Usar regla superior\")") val after: LightBands?,
    val reason: String,
    val changedBy: PersonRef,
    val changedAt: Instant,
)

@Schema(description = "UC-INV-029: the margin-light rules")
internal data class LightRulesResponse(
    @field:Schema(description = "The company's own rule; null when it has none (the default applies)") val root: OwnLightRule?,
    @field:Schema(description = "The rule the company's items follow without a node rule: the root's, else the default")
    val rootEffective: EffectiveLightRule,
    @field:Schema(description = "Every node of the catalogue, by path") val nodes: List<LightRuleNodeItem>,
    @field:Schema(description = "The latest 100 changes, newest first") val history: List<LightRuleChange>,
)

@Schema(description = "UC-INV-040's answer: the node's (or the root's) rule after the change")
internal data class LightRuleResponse(
    @field:Schema(description = "Null for the company's rule") val nodeId: UUID?,
    val startBp: Int,
    val endBp: Int,
    val version: Long,
)

@Schema(description = "The body of UC-INV-040's PUT")
internal data class LightRuleRequest(
    @field:Schema(description = "0 to 9 999", minimum = "0", maximum = "9999") val startBp: Int,
    @field:Schema(description = "0 to 9 999, above `startBp`", minimum = "0", maximum = "9999") val endBp: Int,
    @field:Schema(description = "5 to 200 characters", minLength = 5, maxLength = 200) val reason: String,
)

@Schema(description = "A reason of 5 to 200 characters, one line")
internal data class LightRuleClearRequest(
    @field:Schema(description = "5 to 200 characters", minLength = 5, maxLength = 200) val reason: String,
)
