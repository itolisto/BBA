package com.bbacore.partners.sup

import com.bbacore.partners.api.SupplierRef
import com.bbacore.partners.api.SupplierTerms
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.util.UUID

@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcSuppliers(
    private val jdbc: JdbcClient,
) : Suppliers {
    override fun find(
        ids: Collection<UUID>,
        forShare: Boolean,
    ): Map<UUID, SupplierRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, code, legal_name, nit, status FROM supplier WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id" +
                    if (forShare) " FOR SHARE" else "",
            ).param("tenant", TenantContext.require())
            .param("ids", ids.toSet())
            .query { rs, _ ->
                SupplierRef(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("legal_name"),
                    rs.getString("nit"),
                    rs.getString("status"),
                )
            }.list()
            .associateBy { it.id }
    }

    override fun lock(id: UUID): SupplierTerms? = terms(id, lock = true)

    override fun terms(id: UUID): SupplierTerms? = terms(id, lock = false)

    override fun byNits(nits: Collection<String>): Map<String, SupplierTerms> {
        if (nits.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT $TERMS FROM supplier WHERE tenant_id = :tenant AND nit = ANY(:nits) ORDER BY nit")
            .param("tenant", TenantContext.require())
            .param("nits", SqlArrayValue("text", *nits.toSet().toTypedArray()))
            .query { rs, _ -> termsOf(rs) }
            .list()
            .associateBy { checkNotNull(it.nit) { "found by its NIT" } }
    }

    private fun terms(
        id: UUID,
        lock: Boolean,
    ): SupplierTerms? =
        jdbc
            .sql("SELECT $TERMS FROM supplier WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> termsOf(rs) }
            .optional()
            .orElse(null)

    private fun termsOf(rs: ResultSet): SupplierTerms =
        SupplierTerms(
            id = rs.getObject("id", UUID::class.java),
            code = rs.getString("code"),
            legalName = rs.getString("legal_name"),
            nit = rs.getString("nit"),
            status = rs.getString("status"),
            vatRegime = rs.getString("vat_regime"),
            isrRegime = rs.getString("isr_regime"),
            isrWithholdingMode = rs.getString("isr_withholding_mode"),
            isrPaidDirectly = rs.getBoolean("isr_paid_directly"),
            creditLimit = rs.getLong("credit_limit"),
            creditDays = rs.getInt("credit_days"),
            suggestedCostCenterId = rs.getObject("suggested_cost_center_id", UUID::class.java),
            debitAccountId = rs.getObject("debit_account_id", UUID::class.java),
            vatCreditAccountId = rs.getObject("vat_credit_account_id", UUID::class.java),
            payablesAccountId = rs.getObject("payables_account_id", UUID::class.java),
            paymentMethod = rs.getString("payment_method"),
            paymentAccountId = rs.getObject("payment_account_id", UUID::class.java),
            bankName = rs.getString("bank_name"),
            bankCode = rs.getString("bank_code"),
            bankAccountType = rs.getString("bank_account_type"),
            bankAccountNumber = rs.getString("bank_account_number"),
            beneficiary = rs.getString("beneficiary"),
            bankVerified = rs.getBoolean("bank_verified"),
            origin = rs.getString("origin"),
            fiscalVerified = rs.getBoolean("fiscal_verified"),
            foreignTaxId = rs.getString("foreign_tax_id"),
        )

    private companion object {
        const val TERMS =
            "id, code, legal_name, nit, status, vat_regime, isr_regime, isr_withholding_mode, isr_paid_directly, credit_limit, " +
                "credit_days, suggested_cost_center_id, debit_account_id, vat_credit_account_id, payables_account_id, payment_method, " +
                "payment_account_id, bank_name, bank_code, bank_account_type, bank_account_number, beneficiary, bank_verified, origin, " +
                    "fiscal_verified, foreign_tax_id"
    }
}
