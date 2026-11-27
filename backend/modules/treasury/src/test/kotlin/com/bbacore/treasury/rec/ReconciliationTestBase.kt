package com.bbacore.treasury.rec

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * What the reconciliation's tests share (UC-TRE-009..013, UC-TRE-019..025): a company with the V41 chart and 2026 open, two bank
 * accounts, the people of the use cases, and calls to the endpoints. The book items here are the bank movements and the manual
 * entries on the bank's ledger account; the documents of `purchasing` and `sales` are matched in `integrations`.
 */
abstract class ReconciliationTestBase : AbstractApiTest() {
    /** A statement line of a request: [amount] signed cents. */
    protected data class L(
        val date: String,
        val amount: Long,
        val reference: String? = null,
        val description: String? = null,
        val balance: Long? = null,
    ) {
        fun json(): String =
            buildString {
                append("""{"date":"$date","amount":$amount""")
                reference?.let { append(""","reference":"$it"""") }
                description?.let { append(""","description":"$it"""") }
                balance?.let { append(""","balance":$it""") }
                append("}")
            }
    }

    protected inner class Company {
        val tenant: UUID = TestTenants.create()
        val accounts: Map<String, UUID> = LedgerSeed.chart(tenant)
        val periods: Map<Int, UUID> = LedgerSeed.openYear(tenant, YEAR)
        val treasurer =
            signedIn(tenant, "bank.read", "bank.reconcile", "bank_movement.create", "account.read", "dimension.read")
        val manager = signedIn(tenant, "bank.read", "bank.approve", "bank_movement.create", "bank_movement.void", "bank_account.update")
        val other = signedIn(tenant, "bank.read", "bank.reconcile", "bank.approve", "bank_movement.void")
        val auditor = signedIn(tenant, "bank.read")
        val nobody = signedIn(tenant, "account.read")
        val accountant = signedIn(tenant, "journal.post", "journal.read")
        val journalVoider = signedIn(tenant, "journal.read", "journal.void")
        val bi: UUID = bankAccount("111020101", "BI Monetaria", "Banco Industrial", "000-1")
        val bac: UUID = bankAccount("111020102", "BAC Monetaria", "BAC Credomatic", "000-2")

        fun account(code: String) = accounts.getValue(code)

        fun bankAccount(
            ledger: String,
            name: String,
            bank: String,
            number: String,
            active: Boolean = true,
        ): UUID {
            val id = UUID.randomUUID()
            owner(
                "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, active) " +
                    "VALUES ('$id', '$tenant', '$name', '$bank', 'MONETARIA', '$number', '${account(ledger)}', $active)",
            )
            return id
        }

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().use { s -> s.execute(sql) } }

        fun rows(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        // ---- UC-TRE-009 -------------------------------------------------------------------------------------------------------

        fun importBody(
            month: Int,
            lines: List<L>,
            opening: Long? = null,
            year: Int = YEAR,
            skip: Boolean = false,
            csv: Boolean = false,
            extra: String = "",
        ): String =
            buildString {
                append("""{"year":$year,"month":$month,"source":"${if (csv) "CSV" else "MANUAL"}"""")
                if (csv) {
                    append(""","fileName":"BI-$month.csv","fileSha256":"${"ab".repeat(32)}",""")
                    append(
                        """"format":{"dateColumn":1,"descriptionColumn":2,"referenceColumn":3,"debitColumn":4,"creditColumn":5,""" +
                            """"balanceColumn":6,"dateFormat":"DD/MM/YYYY","decimalSeparator":".","skipRows":0,"headerRow":true}""",
                    )
                }
                opening?.let { append(""","openingBalance":$it""") }
                if (skip) append(""","skipDuplicates":true""")
                append(""","lines":[${lines.joinToString(",") { it.json() }}]""")
                append(extra)
                append("}")
            }

        fun import(
            body: String,
            bank: UUID = bi,
            by: TestClient = treasurer,
            key: String = UUID.randomUUID().toString(),
        ): ResultActions = by.post("/api/v1/bank-accounts/$bank/statements", body, mapOf("Idempotency-Key" to key))

        /** Imports and answers the statement's id. */
        fun imported(
            month: Int,
            lines: List<L>,
            opening: Long? = null,
            bank: UUID = bi,
            year: Int = YEAR,
        ): UUID {
            val result = import(importBody(month, lines, opening, year), bank)
            val code = result.andReturn().response.status
            check(code == 201 || code == 200) { "import answered $code: ${result.body()}" }
            return UUID.fromString(result.read("$.id"))
        }

        /** The statement's lines (live and discarded) in the bank's order: id, kind, amount, status. */
        fun lines(statement: UUID): List<Map<String, Any?>> =
            rows(
                "SELECT id, kind, amount, status, batch_no, position, match_id FROM bank_statement_line WHERE statement_id = ? " +
                    "ORDER BY line_date, batch_no, position, id",
                statement,
            )

        fun lineId(
            statement: UUID,
            amount: Long,
        ): UUID = lines(statement).first { (it["amount"] as Number).toLong() == amount && it["status"] != "DESCARTADA" }["id"] as UUID

        fun openingLine(statement: UUID): UUID =
            lines(statement).first {
                it["kind"] == "SALDO_INICIAL" && it["status"] != "DESCARTADA"
            }["id"] as UUID

        fun version(statement: UUID): Long =
            (rows("SELECT version FROM bank_statement WHERE id = ?", statement).single()["version"] as Number).toLong()

        fun status(statement: UUID): String = rows("SELECT status FROM bank_statement WHERE id = ?", statement).single()["status"] as String

        fun get(statement: UUID): ResultActions = auditor.get("/api/v1/bank-statements/$statement")

        // ---- book items ---------------------------------------------------------------------------------------------------------

        /** A bank movement recorded on [bank] by the treasurer; answers its id. [amount] above zero a deposit, below a debit note. */
        fun movement(
            amount: Long,
            date: String,
            reference: String = "REF-${UUID.randomUUID().toString().take(8)}",
            bank: UUID = bi,
        ): UUID {
            val kind = if (amount > 0) "DEPOSITO" else "NOTA_DEBITO_BANCARIA"
            val other = if (amount > 0) "111020115" else "613010102"
            val body =
                """{"kind":"$kind","bankAccountId":"$bank","date":"$date","amount":${kotlin.math.abs(
                    amount,
                )},"bankReference":"$reference",""" +
                    """"concept":"Movimiento","counterpartAccountId":"${account(other)}"}"""
            val result = treasurer.post("/api/v1/bank-movements", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            result.andExpect(status().isCreated)
            return UUID.fromString(result.read("$.id"))
        }

        /** The entry of a document (a bank movement's). */
        fun entryOf(document: UUID): UUID = rows("SELECT id FROM journal_entry WHERE document_id = ?", document).single()["id"] as UUID

        /** A manual entry on [bankLedger] ([amount] signed: above zero a debit of the bank) against Socios; answers its id. */
        fun manual(
            amount: Long,
            date: String,
            bankLedger: String = "111020101",
        ): UUID {
            val bankSide = """{"accountId":"${account(bankLedger)}","debit":${maxOf(amount, 0)},"credit":${maxOf(-amount, 0)}}"""
            val other = """{"accountId":"${account("311010101")}","debit":${maxOf(-amount, 0)},"credit":${maxOf(amount, 0)}}"""
            val result =
                accountant.post(
                    "/api/v1/journal-entries",
                    """{"date":"$date","concept":"Asiento manual","lines":[$bankSide,$other]}""",
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                )
            result.andExpect(status().isCreated)
            return UUID.fromString(result.read("$.id"))
        }

        // ---- UC-TRE-011, UC-TRE-023 -------------------------------------------------------------------------------------------------

        fun matchBody(
            lineIds: List<UUID>,
            items: List<Pair<UUID, Int>>,
        ): String =
            """{"lineIds":[${lineIds.joinToString(",") { "\"$it\"" }}],"items":[${items.joinToString(",") {
                """{"entryId":"${it.first}","lineNo":${it.second}}"""
            }}]}"""

        fun match(
            statement: UUID,
            lineIds: List<UUID>,
            items: List<Pair<UUID, Int>>,
            by: TestClient = treasurer,
            key: String = UUID.randomUUID().toString(),
        ): ResultActions = by.post("/api/v1/bank-statements/$statement/matches", matchBody(lineIds, items), mapOf("Idempotency-Key" to key))

        fun matched(
            statement: UUID,
            lineIds: List<UUID>,
            items: List<Pair<UUID, Int>>,
            by: TestClient = treasurer,
        ): UUID {
            val result = match(statement, lineIds, items, by)
            check(result.andReturn().response.status == 201) { "match answered ${result.body()}" }
            return UUID.fromString(result.read("$.id"))
        }

        fun removeMatch(
            statement: UUID,
            match: UUID,
            reason: String = "Error de conciliación",
            version: String? = "\"1\"",
            by: TestClient = treasurer,
        ): ResultActions =
            by.deleteWith(
                "/api/v1/bank-statements/$statement/matches/$match",
                """{"reason":"$reason"}""",
                version?.let { mapOf("If-Match" to it) } ?: emptyMap(),
            )

        // ---- UC-TRE-013, UC-TRE-024, UC-TRE-025 -------------------------------------------------------------------------------------

        fun close(
            statement: UUID,
            closing: Long,
            version: Long? = version(statement),
            by: TestClient = treasurer,
        ): ResultActions =
            by.post(
                "/api/v1/bank-statements/$statement/close",
                """{"closingBalance":$closing}""",
                version?.let { mapOf("If-Match" to "\"$it\"") } ?: emptyMap(),
            )

        fun closed(
            statement: UUID,
            closing: Long,
        ) {
            val result = close(statement, closing)
            check(result.andReturn().response.status == 200) { "close answered ${result.body()}" }
        }

        fun reopen(
            statement: UUID,
            reason: String = "Corregir una conciliación",
            version: Long? = version(statement),
            by: TestClient = other,
        ): ResultActions =
            by.post(
                "/api/v1/bank-statements/$statement/reopen",
                """{"reason":"$reason"}""",
                version?.let { mapOf("If-Match" to "\"$it\"") } ?: emptyMap(),
            )

        fun discard(
            statement: UUID,
            choice: String,
            reason: String = "Importado por error",
            version: Long? = version(statement),
            by: TestClient = treasurer,
        ): ResultActions =
            by.post(
                "/api/v1/bank-statements/$statement/discard",
                """{$choice,"reason":"$reason"}""",
                version?.let { mapOf("If-Match" to "\"$it\"") } ?: emptyMap(),
            )
    }

    /** A count of [table] as the application role with [tenant] bound, filtered by RLS alone. */
    protected fun appCount(
        tenant: UUID,
        table: String,
    ): Long =
        com.bbacore.testsupport.PostgresTestContainer.appConnection().use { connection ->
            connection.autoCommit = false
            connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, tenant.toString())
                it.execute()
            }
            val n =
                connection.createStatement().use { s ->
                    s.executeQuery("SELECT count(*) FROM $table").use {
                        it.next()
                        it.getLong(1)
                    }
                }
            connection.rollback()
            n
        }

    protected fun ResultActions.body(): String = andReturn().response.contentAsString

    protected fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    protected fun ResultActions.fieldErrors(): List<Pair<String, String>> {
        val fields: List<String> = JsonPath.read(body(), "$.fieldErrors[*].field")
        val codes: List<String> = JsonPath.read(body(), "$.fieldErrors[*].code")
        return fields.zip(codes)
    }

    protected fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    protected companion object {
        const val YEAR = 2026
    }
}
