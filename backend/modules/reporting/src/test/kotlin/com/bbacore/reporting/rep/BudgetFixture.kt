package com.bbacore.reporting.rep

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.BeforeEach
import org.springframework.test.web.servlet.ResultActions
import java.time.Instant
import java.util.UUID

/**
 * The budget's tests (slice 18c, UC-REP-010..015, UC-REP-023, UC-REP-024). The clock is fixed in 2026 (`America/Guatemala`), so the
 * years a version may be created for are 2023 to 2031 (BR-REP-015, V270 R-31).
 */
abstract class BudgetApiBase : AbstractApiTest() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    /** A user of a company: their browser and their `app_user` id. */
    class Person(
        val client: TestClient,
        val id: UUID,
    )

    /** A company with the V41 chart and 2026's periods, [BUDGETABLE] marked budgetable. */
    inner class Company {
        val tenant: UUID = TestTenants.create()
        val accounts: Map<String, UUID> = LedgerSeed.chart(tenant)

        init {
            LedgerSeed.openYear(tenant, YEAR)
            owner("UPDATE account SET budgetable = true WHERE code IN (${BUDGETABLE.joinToString { "'$it'" }})")
        }

        fun account(code: String): UUID = accounts.getValue(code)

        fun person(vararg permissions: String): Person {
            val p = TestUsers.createUser(tenant, *permissions)
            val id = TestTenants.query(tenant, "SELECT id FROM app_user WHERE identity_id = ?", p.identityId).single()["id"] as UUID
            return Person(client().also { it.signIn(p.email) }, id)
        }

        fun owner(vararg sql: String) {
            TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { st -> sql.forEach { st.execute(it) } } }
        }

        fun attempt(vararg sql: String): String? = TestTenants.ownerAttempt(tenant, *sql)

        fun row(
            id: UUID,
            columns: String,
        ): Map<String, Any?> = TestTenants.query(tenant, "SELECT $columns FROM budget_version WHERE id = ?", id).single()

        fun version(id: UUID): Long = (row(id, "version")["version"] as Number).toLong()

        /** UC-REP-012 as [who]; a draft's id. */
        fun create(
            who: Person,
            year: Int = YEAR,
            reason: String? = null,
        ): UUID = UUID.fromString(created(who.client.create(year, reason)).read<String>("$.id"))

        /** A draft of [year] by [who] with [lines] (account code to annual amount, equal parts). */
        fun draft(
            who: Person,
            vararg lines: Pair<String, Long>,
            year: Int = YEAR,
        ): UUID {
            val id = create(who, year)
            if (lines.isNotEmpty()) save(who, id, *lines)
            return id
        }

        /** UC-REP-013 with annual amounts only; the answer must be `200`. */
        fun save(
            who: Person,
            id: UUID,
            vararg lines: Pair<String, Long>,
        ) {
            val body = lines.joinToString(prefix = "{\"lines\":[", postfix = "]}") { (code, annual) -> line(code, annual) }
            who.client.put(linesPath(id), body, etag(version(id))).ok()
        }

        fun line(
            code: String,
            annual: Long,
            months: List<Long>? = null,
        ): String = "{\"accountId\":\"${account(code)}\",\"annual\":$annual" + (months?.let { ",\"months\":$it" } ?: "") + "}"

        /** Closes [month] of 2026, as the owner with the period's guard off, as the other reporting tests do. */
        fun closeMonth(month: Int) =
            owner(
                "ALTER TABLE accounting_period DISABLE TRIGGER USER",
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                    "version = version + 1 WHERE year = $YEAR AND month = $month",
                "ALTER TABLE accounting_period ENABLE TRIGGER USER",
            )

        /**
         * A version of 2022 by [who], written as the owner (the application creates only 2023 to 2031): its guard lets it in, so it
         * stands for a draft of a year the range has left.
         */
        fun pastDraft(who: Person): UUID {
            val id = UUID.randomUUID()
            owner(
                "INSERT INTO budget_version (id, tenant_id, fiscal_year, number, created_by) " +
                    "VALUES ('$id', '$tenant', 2022, (SELECT coalesce(max(number), 0) + 1 FROM budget_version WHERE fiscal_year = 2022), " +
                    "'${who.id}')",
            )
            return id
        }

        private val journal: Person by lazy { person("journal.post", "journal.read") }

        /** Posts [amount] cents from [credit] to [debit] on [date] (UC-JRN-001): an actual for the floor and the execution. */
        fun post(
            date: String,
            debit: String,
            credit: String,
            amount: Long,
        ): UUID {
            val body =
                "{\"date\":\"$date\",\"concept\":\"Asiento de prueba\",\"reference\":null,\"lines\":[" +
                    "{\"accountId\":\"${account(debit)}\",\"description\":null,\"debit\":$amount,\"credit\":0}," +
                    "{\"accountId\":\"${account(credit)}\",\"description\":null,\"debit\":0,\"credit\":$amount}]}"
            val answer = journal.client.post("/api/v1/journal-entries", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            return UUID.fromString(created(answer).read<String>("$.id"))
        }

        // ---- rounds, written as the owner, past the application (the API's own decisions are BudgetDecisionApiTest's) -------

        /**
         * Submits draft [id] in a new BUDGET round, its SUBMIT step by its creator; the round's id. It opens at [OPENED], before the
         * fixed clock, so the application may close it (`approval_round_closed_after_ck`).
         */
        fun submit(id: UUID): UUID {
            val round = UUID.randomUUID()
            owner(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) VALUES ('$round', '$tenant', " +
                    "'BUDGET', '$id', (SELECT coalesce(max(number), 0) + 1 FROM approval_round WHERE subject_type = 'BUDGET' " +
                    "AND subject_id = '$id'), '$OPENED')",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$tenant', '$round', 'SUBMIT', " +
                    "(SELECT created_by FROM budget_version WHERE id = '$id'), '$OPENED')",
                "UPDATE budget_version SET status = 'EN_APROBACION', current_round_id = '$round', version = version + 1 WHERE id = '$id'",
            )
            return round
        }

        /** Approves version [id] in its open round (another user's APPROVE step), replacing the year's version in force. */
        fun approve(id: UUID) {
            owner(
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$tenant', " +
                    "(SELECT current_round_id FROM budget_version WHERE id = '$id'), 'APPROVE', '${UUID.randomUUID()}', now())",
                "UPDATE budget_version SET status = 'REEMPLAZADA', superseded_at = now(), version = version + 1 " +
                    "WHERE status = 'APROBADA' AND fiscal_year = (SELECT fiscal_year FROM budget_version WHERE id = '$id')",
                "UPDATE budget_version SET status = 'APROBADA', version = version + 1 WHERE id = '$id'",
            )
        }

        /** Rejects version [id] in its open round with [reason] (another user's REJECT step): back to BORRADOR. */
        fun reject(
            id: UUID,
            reason: String,
        ) {
            owner(
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at, reason) VALUES ('$tenant', " +
                    "(SELECT current_round_id FROM budget_version WHERE id = '$id'), 'REJECT', '${UUID.randomUUID()}', now(), '$reason')",
                "UPDATE budget_version SET status = 'BORRADOR', version = version + 1 WHERE id = '$id'",
            )
        }

        /** Submits and approves draft [id]. */
        fun inForce(id: UUID) {
            submit(id)
            approve(id)
        }
    }

    internal fun TestClient.create(
        year: Int,
        reason: String? = null,
        key: String = UUID.randomUUID().toString(),
    ): ResultActions =
        post(
            PATH,
            "{\"year\":$year" + (reason?.let { ",\"reason\":\"$it\"" } ?: "") + "}",
            mapOf("Idempotency-Key" to key),
        )

    internal fun TestClient.discard(
        id: UUID,
        version: Long?,
    ): ResultActions = post("$PATH/$id/discard", null, version?.let { mapOf("If-Match" to etag(it)) } ?: emptyMap())

    internal companion object {
        const val PATH = "/api/v1/budget-versions"
        const val YEAR = 2026

        /** When a round written as the owner opens: before the fixed clock (`fixedToday`). */
        const val OPENED = "2026-11-17T17:00:00Z"

        const val CASH = "111010101"
        const val SALES = "411010101"
        const val DISCOUNT = "411010501"
        const val OTHER_INCOME = "421010101"
        const val COST = "511010101"
        const val SALARIES = "612010101"
        const val FINANCIAL = "613010101"
        const val EXPENSE = "612010109"
        const val GROUP = "4110101"

        /** The accounts marked budgetable in every company of these tests (all posting accounts of families 4, 5 and 6). */
        val BUDGETABLE = listOf(SALES, DISCOUNT, OTHER_INCOME, COST, SALARIES, FINANCIAL, EXPENSE)

        fun linesPath(id: UUID) = "$PATH/$id/lines"

        fun etag(version: Long) = "\"$version\""

        fun body(actions: ResultActions): String = actions.andReturn().response.contentAsString

        fun created(actions: ResultActions): ResultActions = actions.also { check(it.andReturn().response.status == 201) { body(it) } }
    }
}

/** The answer must be `200`. */
internal fun ResultActions.ok(): ResultActions = also { check(andReturn().response.status == 200) { andReturn().response.contentAsString } }
