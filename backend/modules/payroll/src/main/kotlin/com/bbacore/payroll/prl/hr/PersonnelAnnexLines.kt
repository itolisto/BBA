package com.bbacore.payroll.prl.hr

import tools.jackson.databind.JsonNode

/**
 * UC-PRL-126, "The fingerprint (exact)": the canonical lines of a personnel annex and their SHA-256, a pure function of the annex object
 * alone (read from the stored row or from the one just built). In a line a value is its plain text; a null or absent value is `-`; a
 * boolean is `T` or `F`; an answer is `Y`, `N` or `-`; and in a text `\` is written `\\` and `|` `\|`. No line carries a movement's or a
 * file's status, a time, a declaration's `at` or a user's name, so authorising a movement, a decision's timestamp or a rename never changes it.
 *
 * ```
 * ANNEX1|<periodId>|<frequency>|<runKind>
 * D|<kind>|<answer>|<by>                     (three lines)
 * R|<origin>|<kind>|<movementId>|<number>|<employeeId>|<code>|<givenNames>|<surnames>|<name>|<from>|<to>|<position>|<salary>|...
 * C|<id>|<employeeId>|<code>|<kind>|<before>|<after>|<optIn>|<from>|<proposedBy>|<approvedBy>|<reason>
 * ```
 */
internal object PersonnelAnnexLines {
    private const val NONE = "-"

    /** The whole text's lines, in the annex's own (stored) order. */
    fun of(annex: JsonNode): List<String> =
        listOf("ANNEX1|${text(annex["periodId"])}|${text(annex["frequency"])}|${text(annex["runKind"])}") +
            annex["declarations"].map { declarationLine(it) } +
            annex["records"].map { recordLine(it) } +
            annex["payChanges"].map { changeLine(it) }

    fun fingerprint(annex: JsonNode): String = ControlFingerprints.sha256(of(annex))

    fun declarationLine(d: JsonNode): String = "D|${text(d["kind"])}|${answer(d["answer"])}|${text(d["by"])}"

    fun recordLine(r: JsonNode): String =
        listOf(
            "R",
            text(r["origin"]),
            text(r["kind"]),
            text(r["movementId"]),
            text(r["number"]),
            text(r["employeeId"]),
            text(r["code"]),
            text(r["givenNames"]),
            text(r["surnames"]),
            text(r["name"]),
            text(r["from"]),
            text(r["to"]),
            text(r["position"]),
            text(r["salary"]),
            text(r["extraBonus"]),
            text(r["overtimeAllowed"]),
            text(r["productivityAllowed"]),
            text(r["adjustment"]),
            text(r["recordedBy"]),
            text(r["revision"]),
            if (r["outOfPay"]?.asBoolean() == true) "X" else "I",
            text(r["outReason"]),
        ).joinToString("|")

    fun changeLine(c: JsonNode): String =
        listOf(
            "C",
            text(c["id"]),
            text(c["employeeId"]),
            text(c["code"]),
            text(c["kind"]),
            text(c["before"]),
            text(c["after"]),
            text(c["optIn"]),
            text(c["from"]),
            text(c["proposedBy"]),
            text(c["approvedBy"]),
            text(c["reason"]),
        ).joinToString("|")

    private fun answer(node: JsonNode?): String =
        when {
            node == null || node.isNull || node.isMissingNode -> NONE
            node.asBoolean() -> "Y"
            else -> "N"
        }

    private fun text(node: JsonNode?): String =
        when {
            node == null || node.isNull || node.isMissingNode -> NONE
            node.isBoolean -> if (node.asBoolean()) "T" else "F"
            else -> node.asString().replace("\\", "\\\\").replace("|", "\\|")
        }
}
