package com.bbacore.purchasing.pay

import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import java.util.UUID

/**
 * UC-PRL-021 (RUN-5 gate, BR-PRL-062): the body a test sends to submit an `ORDINARIA` run or an `ANTICIPO` of payroll: every card saved (a `Q2` or `MES`
 * ordinary run) and the operator report generated, both by the submitting client, through the real endpoints. The same steps as payroll's own test fixture
 * (`OperatorFixtures`, in the payroll module's tests, which these tests cannot reach). Null when the run is not a draft of a checked kind or a step is
 * refused, so that the submission is sent with no body and fails on its own, earlier check.
 */
internal object OperatorCheckBody {
    private const val RUNS = "/api/v1/payroll/runs"

    fun of(
        client: TestClient,
        run: String,
        action: String = "submit",
    ): String? {
        if (action != "submit") return null
        val view = client.get("$RUNS/$run").andReturn().response
        if (view.status != 200) return null
        val json = view.contentAsString
        val kind = JsonPath.read<String>(json, "$.kind")
        if (JsonPath.read<String>(json, "$.status") != "BORRADOR" || (kind != "ORDINARIA" && kind != "ANTICIPO")) return null
        val ifMatch = mapOf("If-Match" to "\"${JsonPath.read<Int>(json, "$.version")}\"")
        val periodKind = JsonPath.read<String>(json, "$.periodKind")
        if (kind == "ORDINARIA" && (periodKind == "Q2" || periodKind == "MES")) {
            for (file in JsonPath.read<List<String>>(json, "$.employees[*].fileId")) {
                val saved =
                    client
                        .post("$RUNS/$run/cards/$file", """{"checked":true}""", ifMatch)
                        .andReturn()
                        .response.status
                if (saved != 200 && saved != 201) return null
            }
        }
        val made =
            client
                .post("$RUNS/$run/operator-reports", null, ifMatch + mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .andReturn()
                .response
        if (made.status != 200 && made.status != 201) return null
        return """{"operatorReportId":"${JsonPath.read<String>(made.contentAsString, "$.id")}","checked":true}"""
    }
}
