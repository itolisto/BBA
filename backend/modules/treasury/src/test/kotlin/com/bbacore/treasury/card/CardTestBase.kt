package com.bbacore.treasury.card

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.treasury.rec.ReconciliationTestBase
import org.junit.jupiter.api.BeforeEach
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/**
 * What the card settlements' tests share (UC-TRE-015..018): a company of the reconciliation's fixture whose `CARD_RECEIVABLES`
 * names `112010103` and whose `CARD_FEES` names V41's `613010104` "Comisiones Tarjeta de credito" (the seeds' account since the fix
 * round of 10a, parity-10a P4), the card sales stood in for by manual entries
 * on `112010103` (a test of `treasury` reaches no sale, `ModuleDependencyTest`; the card sales of the counter are matched in
 * `integrations`), payout lines imported as statements, and calls to the endpoints. The clock is fixed at noon of 2026-11-26 in
 * Guatemala.
 */
abstract class CardTestBase : ReconciliationTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    protected inner class Card(
        val c: Company = Company(),
        fees: Boolean = true,
    ) {
        val receivable: UUID = c.account(RECEIVABLE)
        val feeAccount: UUID = c.account(FEES)

        /** Records and voids: a finance manager who also reconciles (the void is by another person than the recorder). */
        val admin: TestClient =
            signedIn(c.tenant, "bank.read", "bank.reconcile", "bank_movement.create", "bank_movement.void", "journal.read")

        init {
            role("CARD_RECEIVABLES", receivable)
            if (fees) role("CARD_FEES", feeAccount)
        }

        val tenant: UUID get() = c.tenant

        fun companyAccount(
            code: String,
            name: String,
        ): UUID {
            c.owner(
                "INSERT INTO account (tenant_id, code, name, parent_id, role) SELECT '${c.tenant}', '$code', '$name', p.id, 'POSTING' " +
                    "FROM account p WHERE p.code = '${code.take(7)}'",
            )
            return c.rows("SELECT id FROM account WHERE code = ?", code).single()["id"] as UUID
        }

        /** Names [account] for [role] (or no account), as UC-COA-007 does. */
        fun role(
            role: String,
            account: UUID?,
        ) {
            val value = account?.let { "'$it'" } ?: "NULL"
            c.owner(
                "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', '$role', $value) " +
                    "ON CONFLICT (tenant_id, role) DO UPDATE SET account_id = EXCLUDED.account_id, " +
                    "version = system_account.version + 1, updated_at = now()",
            )
        }

        /** Card sales stood in for: a manual entry debiting the card receivable ([amount] below zero credits it: a sale voided). */
        fun sales(
            amount: Long,
            date: String,
        ) {
            val card = """{"accountId":"$receivable","debit":${maxOf(amount, 0)},"credit":${maxOf(-amount, 0)}}"""
            val other = """{"accountId":"${c.account("311010101")}","debit":${maxOf(-amount, 0)},"credit":${maxOf(amount, 0)}}"""
            c.accountant
                .post(
                    "/api/v1/journal-entries",
                    """{"date":"$date","concept":"Ventas con tarjeta","lines":[$card,$other]}""",
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                ).andExpect(status().isCreated)
        }

        /** The card receivable's balance (debits less credits, every date). */
        fun receivableBalance(): Long =
            (
                c
                    .rows(
                        "SELECT coalesce(sum(debit - credit), 0) AS b FROM journal_entry_line WHERE account_id = ?",
                        receivable,
                    ).single()["b"] as Number
            ).toLong()

        fun body(
            line: UUID?,
            gross: Long,
            fee: Long,
            date: String = "2026-11-04",
            bank: UUID = c.bi,
            processor: String = "VisaNet",
            reference: String = "LIQ-${UUID.randomUUID().toString().take(8)}",
            extra: String = "",
        ): String =
            buildString {
                append("{")
                line?.let { append(""""statementLineId":"$it",""") }
                append(""""bankAccountId":"$bank","date":"$date","processor":"$processor","processorReference":"$reference",""")
                append(""""gross":$gross,"fee":$fee,"concept":"Liquidación de ventas con tarjeta"""")
                append(extra)
                append("}")
            }

        fun settle(
            body: String,
            by: TestClient = c.treasurer,
            key: String = UUID.randomUUID().toString(),
        ): ResultActions = by.post("/api/v1/card-settlements", body, mapOf("Idempotency-Key" to key))

        /** Records a settlement of [gross] less [fee] from [line]; answers its id. */
        fun settled(
            line: UUID,
            gross: Long,
            fee: Long,
            date: String = "2026-11-04",
            bank: UUID = c.bi,
            by: TestClient = c.treasurer,
            extra: String = "",
        ): UUID {
            val result = settle(body(line, gross, fee, date, bank, extra = extra), by)
            check(result.andReturn().response.status == 201) { "settlement answered ${result.body()}" }
            return UUID.fromString(result.read("$.id"))
        }

        fun get(id: UUID): ResultActions = c.auditor.get("/api/v1/card-settlements/$id")

        fun version(id: UUID): Long =
            (c.rows("SELECT version FROM card_settlement WHERE id = ?", id).single()["version"] as Number).toLong()

        fun void(
            id: UUID,
            reason: String? = "Registrada por error",
            version: Long? = version(id),
            by: TestClient = c.manager,
        ): ResultActions =
            by.post(
                "/api/v1/card-settlements/$id/void",
                reason?.let { """{"reason":"$it"}""" } ?: "{}",
                version?.let { mapOf("If-Match" to "\"$it\"") } ?: emptyMap(),
            )

        fun entryOf(settlement: UUID): UUID =
            c.rows("SELECT entry_id FROM card_settlement WHERE id = ?", settlement).single()["entry_id"] as UUID

        fun owner(vararg sql: String): String? =
            runCatching { TestTenants.asOwner(c.tenant) { cn -> cn.createStatement().use { s -> sql.forEach { s.execute(it) } } } }
                .exceptionOrNull()
                ?.message
    }

    protected companion object {
        const val RECEIVABLE = "112010103"
        const val FEES = "613010104"
    }
}
