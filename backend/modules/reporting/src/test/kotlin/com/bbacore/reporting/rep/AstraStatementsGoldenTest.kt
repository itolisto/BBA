package com.bbacore.reporting.rep

import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestDimensions
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.UUID

/**
 * V338:Q14, T-ASOC S1 stage 1 (RECONCILE.md section 8): ASTRA's statements, byte for byte. The company is ASTRA's: the official V41
 * chart, with one posting of a distinct amount on every posting account of the families 4, 5 and 6 (the classifiers cut by account
 * code) and on four balance-sheet accounts, dimensions on the lines, and an approved budget on every result account. Each answer
 * below is read through the API, its ids and instants replaced by stable tokens, and compared with the file under
 * `modules/reporting/src/test/resources/golden/astra/`.
 *
 * The files were generated ONCE, from the code before `account` gained its own `chart_family` and `result_section` and before the
 * result classifiers read them (`BBA_GOLDEN_WRITE=1` writes them; it is never set in a build). A file regenerated on a branch that
 * moves the classifier proves nothing: if this test fails after a change, the change is wrong, not the file.
 */
class AstraStatementsGoldenTest : BudgetApiBase() {
    private val resultAccounts: List<LedgerSeed.AccountRow> =
        LedgerSeed.chartRows.filter { it.role == "POSTING" && it.code.first() in '4'..'6' }.sortedBy { it.code }

    @Test
    fun `V338-Q14 ASTRA's statements are byte for byte what they were before the own-chart reroute`() {
        assertEquals(123, resultAccounts.size, "the V41 chart's result posting accounts")
        val c = Company()
        LedgerSeed.openYear(c.tenant, 2025)
        c.owner("UPDATE account SET budgetable = true WHERE role = 'POSTING' AND left(code, 1) IN ('4', '5', '6')")

        val region = TestDimensions.region(c.tenant, "01")
        val branches = listOf("0101", "0102").map { TestDimensions.branch(c.tenant, region, it) }
        val costCenters = listOf("01", "02", "03").map { TestDimensions.costCenter(c.tenant, it) }
        val lines = listOf("01", "02").map { TestDimensions.businessLine(c.tenant, it) }
        val projects = listOf("001", "002").map { TestDimensions.project(c.tenant, it) }
        val named =
            mapOf<UUID, String>()
                .plus(c.accounts.map { (code, id) -> id to "account:$code" })
                .plus((listOf(region) + branches + costCenters + lines + projects).mapIndexed { i, id -> id to "dimension:$i" })

        val journal = c.person("journal.post", "journal.read")

        fun entry(
            date: String,
            vararg legs: Triple<String, Long, Long>,
            dims: Int = 0,
        ) {
            val dimension =
                if (dims < 0) {
                    "\"branchId\":null,\"costCenterId\":null,\"businessLineId\":null,\"projectId\":null"
                } else {
                    "\"branchId\":\"${branches[dims % 2]}\",\"costCenterId\":\"${costCenters[dims % 3]}\"," +
                        "\"businessLineId\":\"${lines[dims % 2]}\",\"projectId\":\"${projects[dims % 2]}\""
                }
            val body =
                "{\"date\":\"$date\",\"concept\":\"Asiento de prueba\",\"reference\":null,\"lines\":[" +
                    legs.joinToString(",") { (code, debit, credit) ->
                        "{\"accountId\":\"${c.account(code)}\",\"description\":null,\"debit\":$debit,\"credit\":$credit,$dimension}"
                    } + "]}"
            val answer = journal.client.post("/api/v1/journal-entries", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            created(answer)
        }

        // The balance sheet: capital, a supplier and a fixed asset (2025 opens the year; 2026 moves them).
        entry("2025-12-01", Triple(CASH, 5_000_000, 0), Triple("311010101", 0, 5_000_000), dims = -1)
        entry("2026-01-03", Triple("121010101", 700_000, 0), Triple("211010101", 0, 700_000), dims = -1)
        entry("2026-02-03", Triple(CASH, 90_000, 0), Triple("221010101", 0, 90_000), dims = -1)
        // Every result account, in a different month, with a different amount and different dimensions; the contra accounts of net
        // sales (the discounts) are debits, the other income and the other family 4 accounts credits.
        resultAccounts.forEachIndexed { index, account ->
            val amount = 10_000L + 137L * index
            val month = 1 + index % 11
            val date = "2026-%02d-%02d".format(month, 3 + index % 20)
            val leg =
                when {
                    account.code.first() == '4' && account.code.startsWith("4110105") -> Triple(account.code, amount, 0L)
                    account.code.startsWith("4110205") -> Triple(account.code, amount, 0L)
                    account.code.first() == '4' -> Triple(account.code, 0L, amount)
                    else -> Triple(account.code, amount, 0L)
                }
            val cash = if (leg.second > 0) Triple(CASH, 0L, amount) else Triple(CASH, amount, 0L)
            entry(date, leg, cash, dims = index % 7 - 1)
        }

        // The budget: one approved version with a distinct flat month on every result account.
        BudgetSeed.approved(
            c.tenant,
            YEAR,
            resultAccounts.mapIndexed { i, a -> c.account(a.code) to BudgetSeed.flat(500L + 11L * i) }.toMap(),
        )

        val reader = c.person("report.read", "budget.read", "journal.read", "account.read")
        val seen = linkedMapOf<String, String>()

        fun read(
            name: String,
            path: String,
            vararg query: Pair<String, String>,
        ) {
            val result = reader.client.get(path, *query)
            val response = result.andReturn().response
            assertEquals(200, response.status, "$name: ${response.contentAsString.take(300)}")
            seen[name] = normalise(response.contentAsString, named)
        }

        val months = arrayOf("from" to "2026-01", "to" to "2026-11")
        val days = arrayOf("from" to "2026-01-01", "to" to "2026-11-30")
        read("trial-balance", "/api/v1/reports/trial-balance", *days, "level" to "6")
        read("trial-balance-level-3", "/api/v1/reports/trial-balance", *days, "level" to "3")
        read("income-statement", "/api/v1/reports/income-statement", *months)
        read(
            "income-statement-compared",
            "/api/v1/reports/income-statement",
            "from" to "2026-07",
            "to" to "2026-11",
            "compareFrom" to "2026-01",
            "compareTo" to "2026-05",
        )
        read("balance-sheet", "/api/v1/reports/balance-sheet", "asOf" to "2026-11")
        read("balance-sheet-compared", "/api/v1/reports/balance-sheet", "asOf" to "2026-11", "compareAsOf" to "2026-05")
        read("equity-changes", "/api/v1/reports/equity-changes", *months)
        for (kind in listOf("regions", "branches", "cost-centers", "business-lines", "projects")) {
            read("results-by-$kind", "/api/v1/reports/results-by-dimension", "kind" to kind, *months)
        }
        read("business-line-matrix", "/api/v1/reports/business-line-matrix", "year" to "2026", "month" to "11", "accounts" to "true")
        read("monthly-results", "/api/v1/reports/monthly-results", "asOf" to "2026-11-17")
        read("budget-income-statement", "/api/v1/reports/budget-income-statement", "year" to "2026")
        read("budget-execution", "/api/v1/reports/budget-execution", "year" to "2026")
        val version =
            reader.client
                .get(PATH, "year" to "2026")
                .andReturn()
                .response.contentAsString
        val versionId = JsonPath.read<String>(version, "$.items[0].id")
        read("budget-version", "$PATH/$versionId")
        read("accounts-families", "/api/v1/account-families")
        // The chart as the accounts list gives it, with each account's family: every page of 200.
        var page = 0
        do {
            val result =
                reader.client
                    .get("/api/v1/accounts", "page" to "${++page}", "size" to "200")
                    .andReturn()
                    .response.contentAsString
            seen["accounts-$page"] = normalise(result, named)
        } while (JsonPath.read<Boolean>(result(seen, page), "$.page.hasNext"))

        val directory = File("modules/reporting/src/test/resources/golden/astra")
        if (System.getenv("BBA_GOLDEN_WRITE") == "1") {
            directory.mkdirs()
            seen.forEach { (name, text) -> File(directory, "$name.json").writeText(text) }
        }
        seen.forEach { (name, text) ->
            val golden = File(directory, "$name.json")
            assertTrue(golden.isFile, "no golden file for $name")
            assertTrue(text.length > 100, "$name is not empty")
            assertEquals(golden.readText(), text, "$name differs from its golden file")
        }
        assertEquals(directory.listFiles { f -> f.name.endsWith(".json") }!!.map { it.name }.toSet(), seen.keys.map { "$it.json" }.toSet())
    }

    private fun result(
        seen: Map<String, String>,
        page: Int,
    ): String = seen.getValue("accounts-$page")

    /** The ids and the instants of [json] replaced by stable tokens: a known id by its account or dimension, another by its order. */
    private fun normalise(
        json: String,
        named: Map<UUID, String>,
    ): String {
        val others = linkedMapOf<String, Int>()
        val ids = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        val instants = Regex("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d+)?(Z|[+-]\\d\\d:\\d\\d)")
        return json
            .replace(instants, "<instant>")
            .replace(ids) { m -> named[UUID.fromString(m.value)] ?: "id:${others.getOrPut(m.value) { others.size + 1 }}" }
    }
}
