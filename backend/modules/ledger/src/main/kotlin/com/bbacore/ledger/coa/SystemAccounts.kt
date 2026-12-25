package com.bbacore.ledger.coa

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.ControlledAccounts
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.Instant
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** BR-COA-007: the roles a module posts by, in the order the list shows them (ADR-0016). */
internal enum class SystemRole {
    CASH,
    BANK,
    RECEIVABLES,
    VAT_CREDIT,
    INVENTORY,
    SUPPLIERS,

    /** The payables of a supplier from abroad (BR-SUP-022, BR-SUP-010; slice T-SUP; the demo names 211010105, provisional). */
    SUPPLIERS_FOREIGN,
    VAT_DEBIT,
    SALES,
    SALES_RETURNS,
    COST_OF_SALES,

    /**
     * A cash session's shortage the company bears (BR-POS-006, increment 7d; since slice 15b stage 4 an overage credits CASH_OVERAGE
     * and a shortage the cashier bears debits CASH_SHORTAGE_RECEIVABLE, BR-POS-013); a deposit correction's both ways (BR-POS-009, D3).
     */
    CASH_DIFFERENCE,

    /** What a card sale at the counter debits, pending the card processor's settlement (BR-POS-003, increment 7d). */
    CARD_RECEIVABLES,

    /** What a card settlement debits with the processor's commission (BR-TRE-014, increment 10a; the account is a-33). */
    CARD_FEES,
    ISR_WITHHELD,

    /** What an asset's write-off debits with its book value (BR-AST-015, slice 19b; provisional, a-70 a: 613010106). */
    ASSET_WRITE_OFF,

    /**
     * What an approved stock adjustment posts its net difference to, unless it is an internal consumption (BR-INV-031, slice 17-adj;
     * R-11 a: 612010160, provisional until the accountant answers).
     */
    INVENTORY_ADJUSTMENT,

    /**
     * What a sale of a fixed asset credits with its price, gross (BR-AST-017, slice 19c; provisional on a-70 a: V41's 421010101
     * "Venta de activos fijos").
     */
    ASSET_SALE_REVENUE,

    /**
     * What a sale of a fixed asset's disposal entry debits with the asset's book value (BR-AST-017, slice 19c; provisional on a-70 a:
     * V41's 511020801 "Costo en venta de activos").
     */
    ASSET_SALE_COST,

    /**
     * What a supplier invoice's entry debits with the IDP of a fuel purchase (BR-TAX-030, slice 17-rest stage 5; provisional on
     * a-66: the demo names 612010161 "IDP sobre combustibles (provisional)", a sub-account under 6120101).
     */
    FUEL_IDP,

    /**
     * What a cash session's close debits with a shortage the reviewer puts on the cashier (BR-POS-013, slice 15b stage 4; provisional
     * on a-32: the demo names 112040111 "Faltantes de caja por cobrar a cajeros (provisional)", a sub-account under 1120401).
     */
    CASH_SHORTAGE_RECEIVABLE,

    /**
     * What a cash session's close credits with an overage (BR-POS-013, slice 15b stage 4; provisional on a-32: the demo names
     * 421010105 "Sobrantes de caja (provisional)", a sub-account under 4210101).
     */
    CASH_OVERAGE,

    /** What a payment to SAT of the ISR payable debits (BR-TAX-026, BR-PAY-030, slice 14h; provisional on N-9: V41's 211020202). */
    ISR_PAYABLE,

    /** What a payment to SAT of the annual ISR debits (BR-TAX-026, slice 14h; provisional on N-9: V41's 211020205). */
    ISR_ANNUAL_PAYABLE,

    /**
     * What a payment to SAT of a quarterly ISR prepayment debits, an asset (BR-TAX-026, slice 14h; provisional on N-9: V41's
     * 112020103 "I.S.R. Pagos Trimestrales").
     */
    ISR_PREPAYMENT,

    /** What a payment to SAT of the ISO debits (BR-TAX-026, slice 14h; provisional on N-9: V41's 211020209 "I.S.O."). */
    ISO_PAYABLE,

    /**
     * What a payment to SAT of the IVA withheld on special invoices debits (BR-TAX-026, slice 14h; provisional on N-9: V41's 211020206
     * "Iva facturas especiales").
     */
    VAT_SPECIAL_WITHHELD,

    /**
     * The account an advance to a supplier or an import lives on, from its payment to its applications and refunds (BR-PAY-045,
     * BR-PAY-031, slice 14c-1; provisional on a-52 a: V41's 112040105 "Cuentas por Liquidar", shared by supplier, import and employee
     * advances). An advance keeps the account the role named when it was first paid.
     */
    ADVANCES,

    /**
     * What a cash session's deposit debits until treasury confirms it from the bank's statement line (BR-POS-015, slice 14e;
     * provisional on a-46 a: V41's 111020115 "Depósitos en tránsito", under 111, so the transit is cash to cash). Naming it closes it
     * to a bank movement's other side (BR-TRE-005): a deposit leaves transit only by its confirmation.
     */
    CASH_IN_TRANSIT,

    /**
     * What a supplier's credit note debits for the part that does not lower an invoice's payable: the supplier's debit balance, owed back
     * to the company (BR-PAY-049, slice 14d-1; provisional, a new company account 112040112 under 1120401 until the accountant answers).
     */
    SUPPLIER_DEBIT_BALANCES,

    /**
     * What an import file's DUCA credits for the DAI and the IVA it declares until SAT is paid (BR-PUR-017, slice 16c; provisional on
     * a-53 a: V41's 211020208 "Impuestos arancelarios").
     */
    DUCA_PAYABLE,

    /**
     * What a customer advance credits with its base and an applied advance debits back (slice 14f stage 3, slice 14f; provisional
     * on a-63: the demo names 211020111 "Anticipos de clientes (provisional)", a sub-account under 2110201). A liability: the advance's
     * IVA was charged on its own invoice.
     */
    CUSTOMER_ADVANCES,

    /**
     * What the IVA withheld from the company debits: a customer's withholding at the receipt that discounts it (BR-SAL-035) and a card
     * processor's on a settlement (BR-TRE-014), slice 14f; provisional on a-39 a and c-50 a: V41's 112020106 "IVA Retenciones".
     */
    VAT_WITHHELD_RECEIVED,

    /** What a payroll run debits with the salary pay: the salary, the relief, the overtime and the double hours, less the absences (BR-PRL-031; provisional on a-71 a: V41's 612010101). */
    PAYROLL_SALARIES,

    /** What a payroll run debits with the month's severance provision, the expense (BR-PRL-029, BR-PRL-031; provisional on a-71 a: 612010103). */
    PAYROLL_SEVERANCE,

    /** What a payroll run debits with the month's vacation provision, the expense (BR-PRL-029, BR-PRL-031; provisional on a-71 a: 612010104). */
    PAYROLL_VACATION,

    /** What a payroll run debits with the aguinaldo provision, the expense, and the shortfall of an aguinaldo run (BR-PRL-029, BR-PRL-036; provisional on a-71 a: 612010105). */
    PAYROLL_AGUINALDO,

    /** What a payroll run debits with the Bono 14 provision, the expense, and the shortfall of a Bono 14 run (BR-PRL-029, BR-PRL-036; provisional on a-71 a: 612010106). */
    PAYROLL_BONO14,

    /** What a payroll run debits with the incentive bonus of Decreto 37-2001 (BR-TAX-022, BR-PRL-031; provisional on a-71 a: 612010107). */
    PAYROLL_INCENTIVE_BONUS,

    /** What a payroll run debits with the employer's IGSS, INTECAP and IRTRA (BR-PRL-027, BR-PRL-031; provisional on a-71 a: 612010108). */
    PAYROLL_EMPLOYER_CONTRIBUTIONS,

    /** What a payroll run credits with the net pay and its payment debits (BR-PRL-031, BR-PRL-033; provisional on a-71 a: V41's 211030101). */
    SALARIES_PAYABLE,

    /** What a payroll run credits with the worker's IGSS share (BR-PRL-027; provisional on a-71 a: V41's 211020103), paid by a contribution payment (UC-PRL-030). */
    IGSS_EMPLOYEE_PAYABLE,

    /** What a payroll run credits with the employer's IGSS and INTECAP (BR-PRL-027, BR-TAX-019; provisional on a-71 a: V41's 211020104). */
    IGSS_EMPLOYER_PAYABLE,

    /** What a payroll run credits with IRTRA's 1 % (BR-TAX-018; provisional on a-71 a: the new 211020112 "Cuota IRTRA por pagar (provisional)", as IRTRA is paid to another payee). */
    IRTRA_PAYABLE,

    /** What a payroll run credits with the ISR withheld on salaries (BR-PRL-028; provisional on a-72 a: V41's 211020203), paid to SAT by slice 14h's tax payment. */
    ISR_SALARIES_WITHHELD,

    /** What a payroll run credits with the aguinaldo provision and an aguinaldo run debits (BR-PRL-029, BR-PRL-036; provisional on a-71 a: 231010201). */
    PROVISION_AGUINALDO,

    /** What a payroll run credits with the Bono 14 provision and a Bono 14 run debits (BR-PRL-029, BR-PRL-036; provisional on a-71 a: 231010202). */
    PROVISION_BONO14,

    /** What a payroll run credits with the severance provision (BR-PRL-029; provisional on a-71 a: 231010203), consumed at termination by a manual entry until the settlement slice. */
    PROVISION_SEVERANCE,

    /** What a payroll run credits with the vacation provision and debits with the vacation pay taken (BR-PRL-029; provisional on a-71 a: 231010204). */
    PROVISION_VACATION,

    /**
     * Where a fiscal year's closing entry takes the net result (BR-JRN-020, slice 22; c-56 a, provisional on a-55: V41's 311040101
     * "Ganancia del Ejercicio"). The move from it to 311020101 "Resultados Acumulados" stays a manual entry.
     */
    YEAR_RESULT,

    /**
     * What a payroll advance's payment debits (the fortnight advance of a `MENSUAL_ANTICIPO` file) and its month's settlement credits back
     * (BR-PRL-021, BR-PRL-031, T-PRL P2; the user's decision D-1: a new provisional account 112040113 "Anticipos de nómina", under 1120401,
     * because V41's 112040105 already holds `ADVANCES` and an account has one role).
     */
    PAYROLL_ADVANCES,

    /** What a payroll run debits with the commissions it pays (BR-PRL-043, BR-PRL-031, T-PRL P3; admitted by V20261214000000). */
    PAYROLL_COMMISSIONS,

    /** What a payroll run credits with the loans' instalments it deducts (BR-PRL-046, BR-PRL-031, T-PRL P3; admitted by V20261214000000). */
    EMPLOYEE_LOANS,

    /** What a payroll run credits with the association fees it deducts (BR-PRL-046, BR-PRL-031, T-PRL P3; admitted by V20261214000000). */
    ASSOCIATION_FEES_PAYABLE,

    /**
     * What a payroll run credits with a court-ordered withholding of an employee's pay (BR-PRL-058, T-PRL-RUN RUN-4; V338:Q7: V338 credits it
     * to the ISR's account, which a safety fix of ours refuses; admitted by V20261219000000; the demo names 211020113 "Retenciones judiciales
     * por pagar (provisional)", under 2110201).
     */
    JUDICIAL_WITHHOLDINGS_PAYABLE,

    /**
     * What the company owes back to a customer on a credit sale already paid, credited by the credit note and the transfers (BR-SAL-050,
     * V344:Q3; the demo names 211020114 "Reembolsos a clientes por pagar (provisional)", under 2110201).
     */
    CUSTOMER_REFUNDS_PAYABLE,
}

/** The account a role names, as the list shows it. */
internal data class SystemAccountRef(
    val id: UUID,
    val code: String,
    val name: String,
    @field:Schema(allowableValues = ["ACTIVE", "INACTIVE"])
    val status: String,
)

/** One system role with its account (UC-COA-006, UC-COA-007). */
internal data class SystemAccountResponse(
    val role: SystemRole,
    @field:Schema(description = "Null when the company names no account for the role")
    val account: SystemAccountRef?,
    @field:Schema(description = "0 for a role the company never set; send it as If-Match to set it")
    val version: Long,
    val updatedAt: Instant?,
    val updatedBy: UUID?,
)

/** The body of `PUT /system-accounts/{role}`, for the OpenAPI document. */
internal data class SystemAccountRequest(
    @field:Schema(description = "An active posting account, or null for none", nullable = true)
    val accountId: UUID?,
)

/** UC-COA-006..007. Plain SQL: one row per role at most (seventeen), and a first change that creates its row. */
@Service
internal class SystemAccountService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val holds: List<AccountHolds>,
    /** Since slice 12a stage 3: `inventory`'s accounts of nodes and products (BR-INV-015). */
    private val controlled: List<ControlledAccounts>,
) {
    private class Row(
        val id: UUID,
        val response: SystemAccountResponse,
    )

    private class AccountFacts(
        val id: UUID,
        val code: String,
        val role: String,
        val status: String,
    )

    /** UC-COA-006: every role of the catalogue, with or without a row. */
    @Transactional(readOnly = true)
    fun list(): ListResponse<SystemAccountResponse> {
        val rows = rows(lock = false).associateBy { it.response.role }
        return ListResponse.ofAll(SystemRole.entries.map { rows[it]?.response ?: SystemAccountResponse(it, null, 0, null, null) })
    }

    /** UC-COA-007. The step and flow numbers are the use case's. */
    @Transactional
    fun set(
        role: SystemRole,
        expectedVersion: Long,
        accountId: UUID?,
        session: CurrentSession,
    ): SystemAccountResponse {
        // Step 4 (E1-E3, E7): the account, locked FOR NO KEY UPDATE so that a change of its status waits for this one and two
        // changes naming it at once take turns: the second then reads the first's row and answers E7 (TC-COA-007-14). Postings,
        // which share the account, and foreign-key checks are not blocked by more than this short transaction.
        val account =
            accountId?.let { id ->
                val facts =
                    jdbc
                        .sql("SELECT id, code, role, status FROM account WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE")
                        .param("tenant", TenantContext.require())
                        .param("id", id)
                        .query {
                            r,
                            _,
                            ->
                            AccountFacts(
                                r.getObject("id", UUID::class.java),
                                r.getString("code"),
                                r.getString("role"),
                                r.getString("status"),
                            )
                        }.optional()
                        .orElse(null)
                        ?: throw ApiException(
                            GenericErrorCode.VALIDATION_FAILED,
                            fieldErrors = listOf(FieldError(ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                        )
                if (facts.role != "POSTING") throw ApiException(CoaErrorCode.COA_ACCOUNT_NOT_POSTING, mapOf("account" to facts.code))
                if (facts.status != "ACTIVE") throw ApiException(CoaErrorCode.COA_ACCOUNT_INACTIVE, mapOf("account" to facts.code))
                // E7 (BR-COA-007, fix round of 7d): one role per account; the database's unique index keeps it for every writer.
                roleNaming(facts.id, except = role)?.let {
                    throw ApiException(CoaErrorCode.COA_ACCOUNT_ROLE_TAKEN, mapOf("account" to facts.code, "role" to it))
                }
                // E6 (BR-TRE-007; BR-INV-015 since slice 12a stage 3): an account an upper module holds against this role.
                (
                    holds.firstNotNullOfOrNull { it.holder(role.name, facts.id) }
                        ?: controlled.firstNotNullOfOrNull { it.holderAgainstRole(role.name, facts.id) }
                )?.let {
                    throw ApiException(CoaErrorCode.COA_ACCOUNT_HELD, mapOf("account" to facts.code, "holder" to it))
                }
                facts
            }

        // Step 5: the role's row, locked; its version, 0 when it has none (E4).
        val current = rows(lock = true, role = role).firstOrNull()
        val version = current?.response?.version ?: 0
        if (version != expectedVersion) throw versionConflict(version)
        val before = current?.response?.account
        if (before?.id == account?.id) return current?.response ?: SystemAccountResponse(role, null, 0, null, null) // A1

        val now = clock.instant().toSqlTimestamp()
        val id = current?.id ?: UuidV7.generate(clock.instant())
        if (current == null) {
            // Two first changes at once: the second waits for the first, then inserts nothing and answers its real version.
            val inserted =
                jdbc
                    .sql(
                        "INSERT INTO system_account (id, tenant_id, role, account_id, created_at, created_by, updated_at, updated_by) " +
                            "VALUES (:id, :tenant, :role, :account, :now, :user, :now, :user) ON CONFLICT (tenant_id, role) DO NOTHING",
                    ).param("id", id)
                    .param("tenant", TenantContext.require())
                    .param("role", role.name)
                    .param("account", account?.id)
                    .param("now", now)
                    .param("user", session.userId)
                    .update()
            if (inserted == 0) throw versionConflict(rows(lock = false, role = role).firstOrNull()?.response?.version ?: 0)
        } else {
            val updated =
                jdbc
                    .sql(
                        "UPDATE system_account SET account_id = :account, updated_at = :now, updated_by = :user, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).param("account", account?.id)
                    .param("now", now)
                    .param("user", session.userId)
                    .param("tenant", TenantContext.require())
                    .param("id", id)
                    .param("version", version)
                    .update()
            check(updated == 1) { "the row was locked, so the conditional update must find it" }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "system_account.update",
                entityType = "system_account",
                entityId = id,
                before = mapOf("role" to role.name, "account" to before?.code),
                after = mapOf("role" to role.name, "account" to account?.code),
            ),
        )
        return checkNotNull(rows(lock = false, role = role).firstOrNull()).response
    }

    private fun rows(
        lock: Boolean,
        role: SystemRole? = null,
    ): List<Row> =
        jdbc
            .sql(
                "SELECT s.id, s.role, s.account_id, a.code, a.name, a.status, s.version, s.updated_at, s.updated_by " +
                    "FROM system_account s LEFT JOIN account a ON a.tenant_id = s.tenant_id AND a.id = s.account_id " +
                    // The database admits P3's three roles before their slice: a row of one is not the catalogue's yet.
                    "WHERE s.tenant_id = :tenant AND s.role = ANY(:known)" +
                    (if (role != null) " AND s.role = :role" else "") +
                    " ORDER BY s.role" +
                    if (lock) " FOR UPDATE OF s" else "",
            ).param("tenant", TenantContext.require())
            .param("known", SqlArrayValue("text", *SystemRole.entries.map { it.name }.toTypedArray()))
            .param("role", role?.name)
            .query { r, _ ->
                val accountId = r.getObject("account_id", UUID::class.java)
                Row(
                    r.getObject("id", UUID::class.java),
                    SystemAccountResponse(
                        role = SystemRole.valueOf(r.getString("role")),
                        account = accountId?.let { SystemAccountRef(it, r.getString("code"), r.getString("name"), r.getString("status")) },
                        version = r.getLong("version"),
                        updatedAt = r.instantOrNull("updated_at"),
                        updatedBy = r.getObject("updated_by", UUID::class.java),
                    ),
                )
            }.list()

    /** The role other than [except] that names [account], if any (`system_account_account_key`). */
    private fun roleNaming(
        account: UUID,
        except: SystemRole,
    ): String? =
        jdbc
            .sql(
                "SELECT role FROM system_account WHERE tenant_id = :tenant AND account_id = :account AND role <> :role ORDER BY role",
            ).param("tenant", TenantContext.require())
            .param("account", account)
            .param("role", except.name)
            .query(String::class.java)
            .list()
            .firstOrNull()

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    companion object {
        const val ACCOUNT_ID = "accountId"
    }
}

@RestController
@RequestMapping("/api/v1/system-accounts")
@Tag(name = "COA")
internal class SystemAccountController(
    private val systemAccounts: SystemAccountService,
) {
    @RequiresPermission(CoaPermissions.ACCOUNT_READ)
    @GetMapping
    @Operation(operationId = "listSystemAccounts", summary = "UC-COA-006: List the system accounts")
    fun list(request: HttpServletRequest): ListResponse<SystemAccountResponse> {
        // A fixed catalogue: no paging, filter or sort (E2).
        request.parameterMap.keys.minOrNull()?.let {
            throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to it))
        }
        return systemAccounts.list()
    }

    @RequiresPermission(CoaPermissions.ACCOUNT_UPDATE)
    @PutMapping("/{role}")
    @Operation(operationId = "setSystemAccount", summary = "UC-COA-007: Change a system account")
    @Parameter(
        name = "role",
        `in` = io.swagger.v3.oas.annotations.enums.ParameterIn.PATH,
        required = true,
        schema = Schema(implementation = SystemRole::class),
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SystemAccountRequest::class))])
    fun set(
        @Parameter(hidden = true) @PathVariable role: String,
        @Parameter(description = "The role's version as the list gave it, quoted; `\"0\"` for a role never set", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SystemAccountResponse> {
        val systemRole = SystemRole.entries.firstOrNull { it.name == role } ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val expectedVersion = IfMatch.parse(ifMatch) // E4
        val fields = JsonBody.of(body, SystemAccountService.ACCOUNT_ID)
        // The whole state of the role: the field is required, and null means no account (E5).
        val accountId = fields.patchUuid(SystemAccountService.ACCOUNT_ID)
        val missing =
            if (accountId == null &&
                !fields.has(SystemAccountService.ACCOUNT_ID)
            ) {
                listOf(FieldError(SystemAccountService.ACCOUNT_ID, FieldErrorCode.REQUIRED))
            } else {
                emptyList()
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + missing)
        }
        if (missing.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = missing)
        val saved = systemAccounts.set(systemRole, expectedVersion, accountId?.value, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }
}
