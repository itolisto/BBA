package com.bbacore.payroll.prl

import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.hamcrest.Matchers
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * V338 HR-2 stage 2: an `ORDINARIA` run or an `ANTICIPO` is prepared, recomputed, submitted, reviewed and approved only on a confirmed
 * "Control de personal" whose roster is still the run's (BR-PRL-076). A test that prepares one confirms the fortnight's control first
 * with [confirm], through the real endpoints (UC-PRL-109..111): it reads the control's view, answers each kind truthfully (Sí when the
 * view lists movements of the kind, No otherwise), and confirms on the roster fingerprint it has just read. It is called before each
 * preparation and recomputation, and again after any change of a movement, a file, a document or a suspension of the fortnight.
 *
 * The [client] holds `payroll.read` and `payroll.employee`. It stops the test (with the refusal's body) when a step is refused, for
 * example a draft movement or a pending file change of the fortnight (`HR_PENDING`): a test about those uses the endpoints itself. When
 * the fortnight cannot be read (an unknown period, a frequency its period does not take) it does nothing, so that the run's own
 * refusal (UC-PRL-017 E2) is what the test sees.
 */
internal object ControlFixtures {
    private const val PERIODS = "/api/v1/payroll/periods"
    private val KINDS = listOf("ALTA", "BAJA", "SUSPENSION")

    private fun body(result: ResultActions): String = result.andReturn().response.contentAsString

    /** The step must answer `200`: a refusal stops the test with its body (a code and its `params`). */
    private fun ok(
        result: ResultActions,
        step: String,
    ): String {
        val response = result.andReturn().response
        check(response.status == 200) { "$step answered ${response.status}: ${response.contentAsString}" }
        return response.contentAsString
    }

    /** The control of [periodId] and [frequency] declared kind by kind as [client] and confirmed as [confirmer] (a second person, to test the makers). */
    fun confirm(
        client: TestClient,
        periodId: String,
        frequency: String,
        confirmer: TestClient = client,
    ) {
        val path = "$PERIODS/$periodId/personnel-control"
        if (!declare(client, periodId, frequency)) return
        val roster = JsonPath.read<String>(ok(confirmer.get(path, "frequency" to frequency), "the control's view"), "$.rosterFingerprint")
        ok(confirmer.post("$path/confirm", """{"frequency":"$frequency","seen":"$roster"}"""), "the confirmation")
    }

    /** The three kinds declared, each truthfully, without confirming; false (nothing done) when the fortnight cannot be read. */
    fun declare(
        client: TestClient,
        periodId: String,
        frequency: String,
    ): Boolean {
        val path = "$PERIODS/$periodId/personnel-control"
        if (client
                .get(path, "frequency" to frequency)
                .andReturn()
                .response.status != 200
        ) {
            return false
        }
        for (kind in KINDS) {
            val view = ok(client.get(path, "frequency" to frequency), "the control's view")
            val answer = JsonPath.read<List<Any>>(view, "$.movements[?(@.kind=='$kind')]").isNotEmpty()
            val seen = JsonPath.read<List<String>>(view, "$.declarations[?(@.kind=='$kind')].seen").single()
            ok(
                client.put("$path/declarations/$kind", """{"frequency":"$frequency","answer":$answer,"seen":"$seen"}"""),
                "the $kind declaration",
            )
        }
        return true
    }
}

/** The answer is the gate's refusal (BR-PRL-076): `409` `PRL_PERSONNEL_NOT_CONFIRMED` with this `params.reason` and, when given, these kinds. */
internal fun ResultActions.notConfirmed(
    reason: String,
    vararg kinds: String,
): ResultActions {
    try {
        andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("PRL_PERSONNEL_NOT_CONFIRMED"))
            .andExpect(jsonPath("$.params.reason").value(reason))
        if (kinds.isNotEmpty()) andExpect(jsonPath("$.params.kinds").value(Matchers.contains(*kinds)))
    } catch (e: AssertionError) {
        throw AssertionError("${e.message} -- body: ${andReturn().response.contentAsString.take(300)}", e)
    }
    return this
}
