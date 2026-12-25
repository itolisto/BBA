package com.bbacore.partners.cli

import com.bbacore.approval.api.Barred
import com.bbacore.audit.api.NamedPerson
import com.bbacore.org.api.DimensionKind
import com.bbacore.partners.common.RoundView
import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-CLI-001. */
internal enum class CustomerStatus { PENDIENTE_VALIDACION, PENDIENTE_APROBACION, ACTIVO, RECHAZADO, INACTIVO, BLOQUEADO }

/** How a field is read from a body and from a row. */
internal enum class CustomerFieldKind { TEXT, EMAIL, NIT, CODE, BOOLEAN, MONEY, DAYS, DATE, ACCOUNT, DIMENSION }

/**
 * The fields a person sets on a customer (UC-CLI-003, UC-CLI-004), with their column, limits, default (BR-CLI-003) and whether a
 * change restarts approval (BR-CLI-004: [sensitive], or the [verificationMark] switched on). Column names come from here, never
 * from the client. [contactDetail] marks the five fields the consumer final may change (BR-CLI-007).
 */
internal enum class CustomerField(
    val json: String,
    val column: String,
    val kind: CustomerFieldKind,
    val max: Int = 0,
    val required: Boolean = false,
    val allowed: List<String> = emptyList(),
    val default: Any? = null,
    val sensitive: Boolean = false,
    val verificationMark: Boolean = false,
    /** A change of it clears "perfil fiscal verificado" (BR-CLI-011: the NIT, and the legal name since 2026-11-24). */
    val fiscalDetail: Boolean = false,
    /**
     * A stored value a body may repeat but never choose (BR-CLI-013: the segment ANTERIOR, kept from before T-AR): the controller
     * lets it through, the service refuses it on a create and on a change to it.
     */
    val kept: String? = null,
    val contactDetail: Boolean = false,
    /** The system role whose account this one stands in for at posting (BR-CLI-012). */
    val role: String? = null,
    val dimension: DimensionKind? = null,
) {
    LEGAL_NAME("legalName", "legal_name", CustomerFieldKind.TEXT, max = 200, required = true, fiscalDetail = true),
    TRADE_NAME("tradeName", "trade_name", CustomerFieldKind.TEXT, max = 200, contactDetail = true),
    NIT("nit", "nit", CustomerFieldKind.NIT, max = 20, required = true, sensitive = true, fiscalDetail = true),
    CUSTOMER_TYPE(
        "customerType",
        "customer_type",
        CustomerFieldKind.CODE,
        allowed = listOf("EMPRESA", "FUNDACION", "GOBIERNO", "OTRO", "PERSONA"),
        default = "EMPRESA",
    ),

    /** BR-CLI-013 (T-AR): required on a create; ANTERIOR is only kept, never chosen; a sensitive change (BR-CLI-004). */
    SEGMENT(
        "segment",
        "segment",
        CustomerFieldKind.CODE,
        required = true,
        allowed = listOf("SOCIO", "EMPLEADO", "PUBLICO", "INSTITUCIONAL"),
        sensitive = true,
        kept = "ANTERIOR",
    ),

    /** BR-CLI-013: the company's own employee (SAP) code, unique per company; required for a SOCIO. */
    EMPLOYEE_CODE("employeeCode", "employee_code", CustomerFieldKind.TEXT, max = 20, sensitive = true),

    /** BR-CLI-002 as revised (N-22 b): what `nit` holds, a NIT or (for a PERSONA) a CUI; a sensitive change. */
    ID_KIND(
        "idKind",
        "id_kind",
        CustomerFieldKind.CODE,
        allowed = listOf("NIT", "CUI"),
        default = "NIT",
        sensitive = true,
    ),
    CONTACT_NAME("contactName", "contact_name", CustomerFieldKind.TEXT, max = 120, contactDetail = true),
    EMAIL("email", "email", CustomerFieldKind.EMAIL, max = 254, contactDetail = true),
    PHONE("phone", "phone", CustomerFieldKind.TEXT, max = 30, contactDetail = true),
    ADDRESS("address", "address", CustomerFieldKind.TEXT, max = 300, contactDetail = true),
    FISCAL_VERIFIED("fiscalVerified", "fiscal_verified", CustomerFieldKind.BOOLEAN, default = false, verificationMark = true),
    CREDIT_ENABLED("creditEnabled", "credit_enabled", CustomerFieldKind.BOOLEAN, default = false, sensitive = true),
    CREDIT_LIMIT("creditLimit", "credit_limit", CustomerFieldKind.MONEY, default = 0L, sensitive = true),
    CREDIT_DAYS("creditDays", "credit_days", CustomerFieldKind.DAYS, default = 0L, sensitive = true),
    VAT_EXEMPT("vatExempt", "vat_exempt", CustomerFieldKind.BOOLEAN, default = false, sensitive = true),

    EXEMPTION_DOCUMENT("exemptionDocument", "exemption_document", CustomerFieldKind.TEXT, max = 60, sensitive = true),
    EXEMPTION_VALID_UNTIL("exemptionValidUntil", "exemption_valid_until", CustomerFieldKind.DATE, sensitive = true),

    /**
     * BR-CLI-017 (slice 14f): designated by SAT an IVA withholding agent; a sensitive change (BR-CLI-004 as revised, the security
     * review of 2026-12-11): the mark lets every later receipt settle part of a sale without cash, so a second person approves it.
     */
    VAT_WITHHOLDING_AGENT("vatWithholdingAgent", "vat_withholding_agent", CustomerFieldKind.BOOLEAN, default = false, sensitive = true),
    RECEIVABLES_ACCOUNT(
        "receivablesAccountId",
        "receivables_account_id",
        CustomerFieldKind.ACCOUNT,
        sensitive = true,
        role = "RECEIVABLES",
    ),
    SALES_ACCOUNT("salesAccountId", "sales_account_id", CustomerFieldKind.ACCOUNT, sensitive = true, role = "SALES"),
    VAT_DEBIT_ACCOUNT("vatDebitAccountId", "vat_debit_account_id", CustomerFieldKind.ACCOUNT, sensitive = true, role = "VAT_DEBIT"),
    DEFAULT_BRANCH(
        "defaultBranchId",
        "default_branch_id",
        CustomerFieldKind.DIMENSION,
        sensitive = true,
        dimension = DimensionKind.BRANCH,
    ),
    COST_CENTER(
        "costCenterId",
        "cost_center_id",
        CustomerFieldKind.DIMENSION,
        sensitive = true,
        dimension = DimensionKind.COST_CENTER,
    ),
    BUSINESS_LINE(
        "businessLineId",
        "business_line_id",
        CustomerFieldKind.DIMENSION,
        sensitive = true,
        dimension = DimensionKind.BUSINESS_LINE,
    ),
    PROJECT("projectId", "project_id", CustomerFieldKind.DIMENSION, sensitive = true, dimension = DimensionKind.PROJECT),
    ;

    /**
     * BR-CLI-004: whether changing this field to [value] restarts approval. The mark counts only when it is switched on (the caller
     * passes only values that differ from the stored ones, so `true` here is false to true).
     */
    fun sensitiveChange(value: Any?): Boolean = sensitive || (verificationMark && value == true)
}

/** An account as a customer's answer names it. [status] is `ACTIVE` or `INACTIVE`. */
internal data class CustomerAccountRef(
    val id: UUID,
    val code: String,
    val name: String,
    @field:Schema(allowableValues = ["ACTIVE", "INACTIVE"])
    val status: String,
)

/** A dimension value (branch, cost centre, business line, project) as a customer's answer names it. */
internal data class CustomerDimensionRef(
    val id: UUID,
    val code: String,
    val name: String,
    val active: Boolean,
)

/** The customer's current round (ADR-0017), so a screen can tell who may act. */
internal data class CustomerRound(
    val number: Int,
    @field:Schema(allowableValues = ["OPEN", "APPROVED", "REJECTED", "SUPERSEDED"])
    val status: String,
    @field:Schema(description = "Who submitted the round (BR-AUD-005); null when no step recorded it")
    val submittedBy: NamedPerson?,
    @field:Schema(description = "Who validated the round; null while not validated (BR-AUD-005)")
    val validatedBy: NamedPerson?,
    @field:Schema(description = "When the round was opened, that is, submitted")
    val submittedAt: Instant?,
)

/** UC-CLI-001..009: the customer's shape. `rounds` only in UC-CLI-002. */
internal data class CustomerResponse(
    val id: UUID,
    val code: String,
    val status: CustomerStatus,
    @field:Schema(description = "The company's \"Consumidor Final\" (BR-CLI-007)")
    val finalConsumer: Boolean,
    val legalName: String,
    val tradeName: String?,
    @field:Schema(description = "A NIT (digits, the last may be K; `CF` for the consumer final) or, with `idKind` CUI, 13 digits")
    val nit: String,
    @field:Schema(allowableValues = ["NIT", "CUI"], description = "What `nit` holds (BR-CLI-002); CUI only for a PERSONA")
    val idKind: String,
    @field:Schema(allowableValues = ["EMPRESA", "FUNDACION", "GOBIERNO", "OTRO", "PERSONA", "CONSUMIDOR_FINAL"])
    val customerType: String,
    @field:Schema(
        allowableValues = ["SOCIO", "EMPLEADO", "PUBLICO", "INSTITUCIONAL", "ANTERIOR"],
        description = "BR-CLI-013: ANTERIOR is a customer from before the segments, pending classification",
    )
    val segment: String,
    @field:Schema(description = "BR-CLI-013: the company's own employee code; set for a SOCIO")
    val employeeCode: String?,
    val contactName: String?,
    val email: String?,
    val phone: String?,
    val address: String?,
    val fiscalVerified: Boolean,
    val creditEnabled: Boolean,
    @field:Schema(description = "Cents; 0 for a cash customer")
    val creditLimit: Long,
    val creditDays: Int,
    val vatExempt: Boolean,
    val exemptionDocument: String?,
    val exemptionValidUntil: LocalDate?,
    @field:Schema(description = "BR-CLI-017 (slice 14f): an IVA withholding agent; its receipts may discount the IVA it withholds")
    val vatWithholdingAgent: Boolean,
    @field:Schema(
        description =
            "Read only, derived: `segment` is SOCIO (BR-SAL-024's associate discount at the till); kept until the segment " +
                "discount replaces its readers",
    )
    val associate: Boolean,
    @field:Schema(description = "Null: the system account of the role applies")
    val receivablesAccount: CustomerAccountRef?,
    val salesAccount: CustomerAccountRef?,
    val vatDebitAccount: CustomerAccountRef?,
    val defaultBranch: CustomerDimensionRef?,
    val costCenter: CustomerDimensionRef?,
    val businessLine: CustomerDimensionRef?,
    val project: CustomerDimensionRef?,
    val stopReason: String?,
    val stoppedAt: Instant?,
    val stoppedBy: UUID?,
    @field:Schema(description = "Null for the consumer final, which has no round")
    val round: CustomerRound?,
    @field:Schema(
        description = "When the open round was submitted: how long the customer has waited for a decision; null when no round is open",
    )
    val waitingSince: Instant?,
    @field:Schema(
        description = "BR-APR-008: why segregation of duties keeps the session from deciding this customer; null when it does not",
    )
    val barred: Barred?,
    @field:Schema(description = "BR-CLI-014: the roster batch that loaded the customer, or null")
    val batchId: UUID?,
    @field:Schema(
        description =
            "Cents: what the customer owes on its live credit sales (C-005, increment 7b-1); null when the session may not read the " +
                "sales (`sale.read`)",
    )
    val receivablesBalance: Long?,
    @field:Schema(
        description =
            "UC-CLI-002 only: cents the company owes back to the customer (\"Por devolver al cliente\", BR-SAL-050); absent when the " +
                "session may not read the sales (`sale.read`)",
    )
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val refundsOwed: Long? = null,
    @field:Schema(description = "UC-CLI-002 and UC-CLI-015 only: the customer's contracts by reference (BR-CLI-016)")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val contracts: List<CustomerContractView>? = null,
    @field:Schema(description = "UC-CLI-002 only: every round, newest first")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val rounds: List<RoundView>? = null,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** UC-CLI-001: the list shape (`API_CONVENTIONS.md`, section 5) and the company's receivables total (7b-1, A3). */
@Schema(description = "The customers (UC-CLI-001)")
internal data class CustomerListResponse(
    val items: List<CustomerResponse>,
    val page: com.bbacore.platform.api.list.PageInfo,
    @field:Schema(
        description =
            "Cents: what all the company's customers owe it on their live credit sales, whatever `q` and `status` say; null when the " +
                "session may not read the sales (`sale.read`)",
    )
    val receivablesTotal: Long?,
)

/** The body of UC-CLI-003 and UC-CLI-004, for the OpenAPI document (the endpoints read it field by field). */
internal data class CustomerRequest(
    val legalName: String?,
    val tradeName: String?,
    @field:Schema(
        description =
            "A NIT (digits, the last may be K; punctuation and leading zeros are removed) or, with `idKind` CUI, 13 digits " +
                "(spaces and hyphens removed)",
    )
    val nit: String?,
    @field:Schema(allowableValues = ["NIT", "CUI"], description = "Default NIT; CUI only for a PERSONA")
    val idKind: String?,
    @field:Schema(allowableValues = ["EMPRESA", "FUNDACION", "GOBIERNO", "OTRO", "PERSONA"])
    val customerType: String?,
    @field:Schema(
        allowableValues = ["SOCIO", "EMPLEADO", "PUBLICO", "INSTITUCIONAL"],
        description = "Required on a create; a stored ANTERIOR may be repeated, never chosen (BR-CLI-013)",
    )
    val segment: String?,
    @field:Schema(description = "Required for a SOCIO; unique in the company")
    val employeeCode: String?,
    val contactName: String?,
    val email: String?,
    val phone: String?,
    val address: String?,
    val fiscalVerified: Boolean?,
    val creditEnabled: Boolean?,
    @field:Schema(description = "Cents")
    val creditLimit: Long?,
    val creditDays: Int?,
    val vatExempt: Boolean?,
    val exemptionDocument: String?,
    val exemptionValidUntil: LocalDate?,
    @field:Schema(description = "BR-CLI-017: an IVA withholding agent; default false; a sensitive change (BR-CLI-004)")
    val vatWithholdingAgent: Boolean?,
    val receivablesAccountId: UUID?,
    val salesAccountId: UUID?,
    val vatDebitAccountId: UUID?,
    val defaultBranchId: UUID?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

internal data class CustomerStopRequest(
    @field:Schema(allowableValues = ["INACTIVO", "BLOQUEADO"])
    val status: String,
    val reason: String,
)

/** BR-CLI-016: one contract of an institutional customer, as UC-CLI-002 and UC-CLI-015 answer it. */
internal data class CustomerContractView(
    val id: UUID,
    val reference: String,
    val businessLine: CustomerDimensionRef?,
    @field:Schema(description = "\"Unidad / placa\"")
    val unit: String,
    val validFrom: LocalDate?,
    val validTo: LocalDate?,
    val version: Long,
    @field:Schema(description = "Slice 20b: `QUINCENAL`, `MENSUAL`, or null when the contract is not batch-billed (BR-BIL-005)")
    val frequency: String?,
    @field:Schema(description = "Slice 20b: the branch its sales carry")
    val branch: CustomerDimensionRef?,
    @field:Schema(description = "Slice 20b: required once the contract has a `PUESTO` line (BR-BIL-005)")
    val project: CustomerDimensionRef?,
    @field:Schema(description = "Slice 20b: its `validTo` is past (ended, read only)")
    val ended: Boolean,
    @field:Schema(description = "Slice 20b, UC-CLI-023: its posts and rentals by number, each with its rate in force today")
    val lines: List<ContractLineView>,
)

/** One contract of UC-CLI-015's body, as read. */
internal data class ContractInput(
    val reference: String,
    val businessLineId: UUID?,
    val unit: String,
    val validFrom: LocalDate?,
    val validTo: LocalDate?,
    val frequency: String? = null,
    val branchId: UUID? = null,
    val projectId: UUID? = null,
)

/** An item of a contract line (UC-CLI-023). */
internal data class ContractProductRef(
    val id: UUID,
    val code: String,
    val name: String,
)

/** A rate from a date (BR-BIL-006): cents, IVA included, per hour of a post or per unit of a rental. */
internal data class ContractRateView(
    val validFrom: LocalDate,
    val rate: Long,
)

/** A post or a rental of a contract (UC-CLI-023's line). */
internal data class ContractLineView(
    val id: UUID,
    @field:Schema(description = "1 to n within its contract, never given again (BR-BIL-005)")
    val number: Int,
    @field:Schema(allowableValues = ["PUESTO", "RENTA"])
    val kind: String,
    val product: ContractProductRef,
    val description: String?,
    val schedule: String?,
    @field:Schema(description = "Thousandths of an hour")
    val shiftHours: Long?,
    @field:Schema(description = "Thousandths of an hour")
    val monthlyHours: Long?,
    @field:Schema(description = "Thousandths of a unit per billing period")
    val quantity: Long?,
    val validFrom: LocalDate?,
    val validTo: LocalDate?,
    val ended: Boolean,
    @field:Schema(description = "The rate in force on the date read (today on a customer's page), or null")
    val rate: ContractRateView?,
    @field:Schema(description = "Rates starting after that date (\"Próximas tarifas\", UC-CLI-024 A1), earliest first")
    val upcoming: List<ContractRateView>,
    val version: Long,
)

/** One line of UC-CLI-023's body, as read. */
internal data class ContractLineInput(
    val id: UUID?,
    val kind: String,
    val productId: UUID,
    val description: String?,
    val schedule: String?,
    val shiftHours: Long?,
    val monthlyHours: Long?,
    val quantity: Long?,
    val validFrom: LocalDate?,
    val validTo: LocalDate?,
)

/** The body of UC-CLI-023, for the OpenAPI document (the endpoint reads it field by field). */
internal data class ContractLinesRequest(
    @field:ArraySchema(maxItems = 100)
    val lines: List<ContractLineRequest>,
)

internal data class ContractLineRequest(
    @field:Schema(description = "A kept line's id; null or absent for a new line")
    val id: UUID?,
    @field:Schema(allowableValues = ["PUESTO", "RENTA"], description = "Never changes on a kept line")
    val kind: String,
    @field:Schema(description = "An active `SERVICIO` item; never changes on a kept line")
    val productId: UUID,
    @field:Schema(maxLength = 200)
    val description: String?,
    @field:Schema(maxLength = 60, description = "A `PUESTO`'s only")
    val schedule: String?,
    @field:Schema(minimum = "1", maximum = "24000", description = "A `PUESTO`'s, thousandths of an hour")
    val shiftHours: Long?,
    @field:Schema(minimum = "1", maximum = "744000", description = "A `PUESTO`'s, thousandths of an hour")
    val monthlyHours: Long?,
    @field:Schema(minimum = "1", maximum = "1000000000", description = "A `RENTA`'s, thousandths per billing period")
    val quantity: Long?,
    val validFrom: LocalDate?,
    val validTo: LocalDate?,
)

/** The body of UC-CLI-024. */
internal data class ContractRateRequest(
    val validFrom: LocalDate,
    @field:Schema(minimum = "1", maximum = "100000000", description = "Cents, IVA included")
    val rate: Long,
)

/** UC-CLI-024's answer: the line and every rate, newest first. */
internal data class ContractLineRatesResponse(
    val line: ContractLineView,
    val rates: List<ContractRateView>,
)

/** UC-CLI-025: the customer of a listed contract. */
internal data class ContractCustomerRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val status: String,
)

/** UC-CLI-025: a contract of the list, with its customer and its lines with the rate in force on the date read. */
internal data class ServiceContractItem(
    val id: UUID,
    val customer: ContractCustomerRef,
    val reference: String,
    val businessLine: CustomerDimensionRef?,
    val unit: String,
    val validFrom: LocalDate?,
    val validTo: LocalDate?,
    val version: Long,
    val frequency: String?,
    val branch: CustomerDimensionRef?,
    val project: CustomerDimensionRef?,
    val ended: Boolean,
    val lines: List<ContractLineView>,
) {
    companion object {
        fun of(
            customer: ContractCustomerRef,
            contract: CustomerContractView,
        ) = ServiceContractItem(
            contract.id,
            customer,
            contract.reference,
            contract.businessLine,
            contract.unit,
            contract.validFrom,
            contract.validTo,
            contract.version,
            contract.frequency,
            contract.branch,
            contract.project,
            contract.ended,
            contract.lines,
        )
    }
}

/** The body of UC-CLI-015, for the OpenAPI document (the endpoint reads it field by field). */
internal data class CustomerContractsRequest(
    @field:ArraySchema(maxItems = 100)
    val contracts: List<CustomerContractRequest>,
)

internal data class CustomerContractRequest(
    @field:Schema(maxLength = 40, description = "Unique in the customer's set, ignoring case")
    val reference: String,
    val businessLineId: UUID?,
    @field:Schema(maxLength = 60)
    val unit: String,
    val validFrom: LocalDate?,
    @field:Schema(description = "Not before `validFrom`")
    val validTo: LocalDate?,
    @field:Schema(allowableValues = ["QUINCENAL", "MENSUAL"], description = "Slice 20b; null when not batch-billed")
    val frequency: String?,
    @field:Schema(description = "Slice 20b; required with a frequency")
    val branchId: UUID?,
    @field:Schema(description = "Slice 20b; required once the contract has a `PUESTO` line")
    val projectId: UUID?,
)

/** UC-CLI-013: one customer of the clean-up's proposal (BR-CLI-015). */
internal data class CleanupCandidate(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
    val idKind: String,
    val creditEnabled: Boolean,
    @field:Schema(description = "Cents")
    val creditLimit: Long,
    @field:Schema(description = "Cents: what the customer owes; null when the session may not read the sales (`sale.read`)")
    val balance: Long?,
    @field:Schema(
        allowableValues = ["HAS_BALANCE"],
        description = "Why the customer cannot be stopped now, whatever the session may read; null when it can",
    )
    val holdReason: String?,
)

/** The body of UC-CLI-014, for the OpenAPI document. */
internal data class CleanupRequest(
    @field:ArraySchema(minItems = 1, maxItems = 500)
    val customerIds: List<UUID>,
    @field:Schema(minLength = 5, maxLength = 200, description = "One line")
    val reason: String,
)

/** UC-CLI-014's answer: the customers stopped, by code. */
internal data class CleanupResponse(
    val stopped: Int,
    val customers: List<CleanupStopped>,
)

internal data class CleanupStopped(
    val id: UUID,
    val code: String,
    val status: CustomerStatus,
    val version: Long,
)
