package com.bbacore.treasury.card

import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.util.UUID

/**
 * TC-TRE-015-10: the over-receivable refusal names the `CARD_RECEIVABLES` balance only to a holder of `report.read` (the fix round
 * of 10a, security review INFO-4). `report.read` is declared by `reporting`, above this module, so a session here could not hold it:
 * this class declares it as that module's catalogue would (a context of its own), and nothing else.
 */
@Import(CardSettlementBalanceApiTest.ReportingCatalog::class)
class CardSettlementBalanceApiTest : CardTestBase() {
    @TestConfiguration
    class ReportingCatalog {
        @Bean
        fun reportingPermissions(): PermissionCatalog =
            object : PermissionCatalog {
                override val permissions: List<PermissionCode> =
                    listOf(
                        object : PermissionCode {
                            override val code = "report.read"
                        },
                    )
            }
    }

    @Test
    fun `TC-TRE-015-10 the receivable's balance only for report read`() {
        val k = Card(fees = false)
        val c = k.c
        k.sales(70_000, "2026-11-02")
        val s = c.imported(11, listOf(L("2026-11-04", 100_000, "A")), opening = 0)
        val line = c.lineId(s, 100_000)
        val reader = signedIn(c.tenant, "bank.read", "bank.reconcile", "bank_movement.create", "report.read")
        k
            .settle(k.body(line, 100_000, 0), by = reader)
            .expectError(422, "TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE")
            .andExpect(jsonPath("$.params.gross").value(100_000))
            .andExpect(jsonPath("$.params.available").value(70_000))
        k
            .settle(k.body(line, 100_000, 0), key = UUID.randomUUID().toString())
            .expectError(422, "TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE")
            .andExpect(jsonPath("$.params.available").doesNotExist())
    }
}
