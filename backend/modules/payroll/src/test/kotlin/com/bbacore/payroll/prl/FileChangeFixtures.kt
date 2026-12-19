package com.bbacore.payroll.prl

import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.Configuration
import com.jayway.jsonpath.JsonPath
import com.jayway.jsonpath.Option
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * V338 HR-3: the labour file's fields change only through a file-change request that another person authorises (UC-PRL-112,
 * UC-PRL-117); the direct change (UC-PRL-006) is retired. A test that needs a field of a file changed as SETUP, or that tests a field's
 * validation, goes through the real endpoints here: the request is proposed as one user and authorised as another who holds
 * `payroll_change.approve`.
 *
 * A field is given as its JSON name (the file's own, as UC-PRL-005 answers it) and its JSON value as text: `"phone" to "\"5555-0001\""`,
 * `"overtimeAllowed" to "true"`, `"restWeekday" to "null"`. The scope of each is [ChangeField]'s; `before` is the value the file holds
 * now, read as [proposer] (`payroll.read`).
 */
internal object FileChangeFixtures {
    private const val FILES = "/api/v1/payroll/employees"
    private const val CHANGES = "/api/v1/payroll/file-changes"
    private const val SUPPORT = "Acta de la prueba"
    private val READ = Configuration.defaultConfiguration().addOptions(Option.DEFAULT_PATH_LEAF_TO_NULL)

    /** The scope that carries the field [name]. */
    fun scopeOf(name: String): FileChangeScope =
        (ChangeField.entries.firstOrNull { it.json == name } ?: error("$name is not a field of a file-change request")).scope

    /** [text] as a JSON string literal. */
    fun text(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /**
     * Proposes the change of [fields] of [file] as [proposer] (UC-PRL-112) and answers the response unchecked, so a test may expect the
     * refusal. All the fields must be of one scope; the `before` is the file's present values. [draft] makes it a draft.
     */
    fun propose(
        proposer: TestClient,
        file: String,
        vararg fields: Pair<String, String>,
        draft: Boolean = false,
    ): ResultActions {
        val scopes = fields.map { scopeOf(it.first) }.toSet()
        require(scopes.size == 1) { "one request carries one scope, not $scopes" }
        return send(proposer, file, scopes.single(), fields.toList(), draft)
    }

    /**
     * Changes [fields] of [file]: one request for each scope involved, proposed as [proposer] and authorised as [approver] (who is
     * another user with `payroll_change.approve`). Every step must answer success.
     */
    fun change(
        proposer: TestClient,
        approver: TestClient,
        file: String,
        vararg fields: Pair<String, String>,
    ) {
        fields.toList().groupBy { scopeOf(it.first) }.forEach { (scope, group) ->
            val created = send(proposer, file, scope, group, draft = false).andExpect(status().isCreated)
            val id = JsonPath.read<String>(created.andReturn().response.contentAsString, "$.id")
            val version = JsonPath.read<Int>(created.andReturn().response.contentAsString, "$.version")
            approver.post("$CHANGES/$id/approve", null, mapOf("If-Match" to "\"$version\"")).andExpect(status().isOk)
        }
    }

    private fun send(
        proposer: TestClient,
        file: String,
        scope: FileChangeScope,
        fields: List<Pair<String, String>>,
        draft: Boolean,
    ): ResultActions {
        val seen =
            JsonPath.using(READ).parse(
                proposer
                    .get("$FILES/$file")
                    .andExpect(status().isOk)
                    .andReturn()
                    .response.contentAsString,
            )
        val before = fields.joinToString(",") { (name, _) -> "\"$name\":${literal(seen.read<Any?>("$['$name']"))}" }
        val after = fields.joinToString(",") { (name, value) -> "\"$name\":$value" }
        val body = """{"scope":"${scope.name}","before":{$before},"after":{$after},"support":"$SUPPORT","draft":$draft}"""
        return proposer.post("$FILES/$file/file-changes", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
    }

    private fun literal(value: Any?): String =
        when (value) {
            null -> "null"
            is String -> text(value)
            else -> value.toString()
        }
}
