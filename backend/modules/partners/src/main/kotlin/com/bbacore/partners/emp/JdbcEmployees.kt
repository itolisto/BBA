package com.bbacore.partners.emp

import com.bbacore.partners.api.EmployeeBankDetails
import com.bbacore.partners.api.EmployeeRef
import com.bbacore.partners.api.Employees
import com.bbacore.partners.api.RegisterEmployee
import com.bbacore.partners.common.PartnerText.fold
import com.bbacore.partners.common.PartnerText.folded
import com.bbacore.partners.common.PartnerText.like
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.util.UUID

/** `partners.api.Employees` over the `employee` table (BR-SUP-023). */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcEmployees(
    private val jdbc: JdbcClient,
    private val service: EmployeeService,
) : Employees {
    override fun find(id: UUID): EmployeeRef? = one(id, "")

    override fun byIds(ids: Collection<UUID>): Map<UUID, EmployeeRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT $COLUMNS FROM employee WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toSet().toTypedArray()))
            .query { rs, _ -> refOf(rs) }
            .list()
            .associateBy { it.id }
    }

    override fun share(id: UUID): EmployeeRef? = one(id, " FOR SHARE")

    override fun lock(id: UUID): EmployeeRef? = one(id, " FOR NO KEY UPDATE")

    override fun lockAll(ids: Collection<UUID>): Map<UUID, EmployeeRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT $COLUMNS FROM employee WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR NO KEY UPDATE")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toSet().toTypedArray()))
            .query { rs, _ -> refOf(rs) }
            .list()
            .associateBy { it.id }
    }

    override fun idsMatching(text: String): Set<UUID> =
        jdbc
            .sql(
                "SELECT id FROM employee WHERE tenant_id = :tenant AND (${folded("code")} LIKE :q ESCAPE '\\' " +
                    "OR ${folded("name")} LIKE :q ESCAPE '\\') ORDER BY id",
            ).param("tenant", TenantContext.require())
            .param("q", like(fold(text)))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()
            .toSet()

    override fun updateIdentity(
        id: UUID,
        name: String,
        cui: String,
        actor: UUID,
    ) = service.changeIdentity(id, name, cui, actor, VIA)

    override fun setBank(
        id: UUID,
        details: EmployeeBankDetails?,
        actor: UUID,
    ) = service.changeBank(id, details?.let { Triple(it.bankName, it.accountType, it.accountNumber) }, actor, VIA)

    override fun verifyBank(
        id: UUID,
        actor: UUID,
        mayVerify: Boolean,
    ): Boolean = service.verifyBankFor(id, actor, mayVerify)

    override fun register(command: RegisterEmployee): EmployeeRef {
        val id =
            service.registerFor(
                command.name,
                command.cui,
                command.bank?.let {
                    Triple(it.bankName, it.accountType, it.accountNumber)
                },
                command.actor,
            )
        return checkNotNull(one(id, ""))
    }

    override fun findByCui(cui: String): EmployeeRef? =
        jdbc
            .sql("SELECT $COLUMNS FROM employee WHERE tenant_id = :tenant AND cui = :cui FOR NO KEY UPDATE")
            .param("tenant", TenantContext.require())
            .param("cui", cui)
            .query { rs, _ -> refOf(rs) }
            .optional()
            .orElse(null)

    private fun one(
        id: UUID,
        lock: String,
    ): EmployeeRef? =
        jdbc
            .sql("SELECT $COLUMNS FROM employee WHERE tenant_id = :tenant AND id = :id$lock")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> refOf(rs) }
            .optional()
            .orElse(null)

    private fun refOf(rs: ResultSet): EmployeeRef =
        EmployeeRef(
            id = rs.getObject("id", UUID::class.java),
            code = rs.getString("code"),
            name = rs.getString("name"),
            cui = rs.getString("cui"),
            nit = rs.getString("nit"),
            status = rs.getString("status"),
            bankCode = rs.getString("bank_code"),
            bankName = rs.getString("bank_name"),
            bankAccountType = rs.getString("bank_account_type"),
            bankAccountNumber = rs.getString("bank_account_number"),
            bankVerified = rs.getBoolean("bank_verified"),
            userId = rs.getObject("user_id", UUID::class.java),
        )

    private companion object {
        const val VIA = "payroll_file_change"
        const val COLUMNS =
            "id, code, name, cui, nit, status, bank_code, bank_name, bank_account_type, bank_account_number, bank_verified, user_id"
    }
}
