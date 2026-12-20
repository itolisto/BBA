package com.bbacore.payroll.prl

import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** An asset account an advance's cut may name (BR-PRL-055). */
internal data class AdvanceAccountOption(
    val id: UUID,
    val code: String,
    val name: String,
    @field:Schema(description = "The account of the role `PAYROLL_ADVANCES`, the one a cut takes when none is chosen")
    val isDefault: Boolean,
)

/** A bank account an advance may be paid from (BR-PRL-055): its number is masked, and no balance or movement is shown. */
internal data class AdvanceBankOption(
    val id: UUID,
    val name: String,
    val bankName: String,
    @field:Schema(description = "The account's number with all but its last four characters masked")
    val maskedNumber: String,
    @field:Schema(description = "The ledger account the bank books on; a cut's asset account is never the same")
    val ledgerAccountId: UUID,
)

internal data class AdvanceOptionsResponse(
    val accounts: List<AdvanceAccountOption>,
    val banks: List<AdvanceBankOption>,
)

/**
 * UC-PRL-085 (T-PRL-RUN RUN-2, BR-PRL-055): what the preparer of an advance may choose for its cut, without `account.read` or `bank.read` (the
 * second shows balances and movements). The accounts are read as [PayrollAdvanceCut.checkAdvanceAccount] checks them: active posting accounts under
 * 11204 that no system role claims but `PAYROLL_ADVANCES` and `ADVANCES`; the banks are the company's active GTQ accounts.
 */
@Component
internal class PayrollAdvanceOptions(
    private val jdbc: JdbcClient,
    private val systemAccounts: SystemAccounts,
    private val bankAccounts: BankAccounts,
) {
    @Transactional(readOnly = true)
    fun options(): AdvanceOptionsResponse {
        val default = systemAccounts.accountFor("PAYROLL_ADVANCES")
        val accounts =
            jdbc
                .sql(
                    "SELECT a.id, a.code, a.name FROM account a " +
                        "WHERE a.tenant_id = :tenant AND a.role = 'POSTING' AND a.status = 'ACTIVE' " +
                        "AND a.code LIKE :prefix AND NOT EXISTS (SELECT 1 FROM system_account s WHERE s.tenant_id = a.tenant_id " +
                        "AND s.account_id = a.id AND s.role NOT IN ('PAYROLL_ADVANCES', 'ADVANCES')) ORDER BY a.code, a.id",
                ).param("tenant", TenantContext.require())
                .param("prefix", "${PayrollAdvanceCut.RECEIVABLES_GROUP}%")
                .query { rs, _ ->
                    val id = rs.getObject("id", UUID::class.java)
                    AdvanceAccountOption(id, rs.getString("code"), rs.getString("name"), id == default)
                }.list()
        val banks =
            bankAccounts.active("GTQ").map {
                AdvanceBankOption(it.id, it.name, it.bankName, mask(it.accountNumber), it.ledgerAccountId)
            }
        return AdvanceOptionsResponse(accounts, banks)
    }

    private fun mask(number: String): String =
        if (number.length <= VISIBLE) "*".repeat(number.length) else "*".repeat(number.length - VISIBLE) + number.takeLast(VISIBLE)

    private companion object {
        const val VISIBLE = 4
    }
}

/** UC-PRL-085: the choices of an advance's cut. */
@RestController
@RequestMapping("/api/v1/payroll/advance-options")
@Tag(name = "PRL")
internal class PayrollAdvanceOptionsController(
    private val options: PayrollAdvanceOptions,
) {
    @RequiresPermission(PrlPermissions.PREPARE)
    @GetMapping
    @Operation(operationId = "getPayrollAdvanceOptions", summary = "UC-PRL-085: The accounts and banks an advance's cut may name")
    fun get(): AdvanceOptionsResponse = options.options()
}
