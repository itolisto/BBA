package com.bbacore.partners.sup

import com.bbacore.approval.api.Barred
import com.bbacore.audit.api.NamedPerson
import com.bbacore.org.api.BankInstitutions
import com.bbacore.partners.api.SupplierAccount
import com.bbacore.partners.common.RoundView
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/** BR-SUP-003. */
internal enum class SupplierStatus { PENDIENTE_VALIDACION, PENDIENTE_APROBACION, ACTIVO, RECHAZADO, INACTIVO, BLOQUEADO }

/** How a field is read from a body and from a row. */
internal enum class FieldKind { TEXT, MULTILINE, EMAIL, NIT, CODE, BOOLEAN, MONEY, DAYS, ACCOUNT, COST_CENTER, COUNTRY, FOREIGN_TAX_ID }

/**
 * The fields a person sets on a supplier (UC-SUP-003, UC-SUP-004), with their column, limits, default (BR-SUP-008) and whether
 * a change restarts approval (BR-SUP-001: [sensitive], or a [verificationMark] switched on). Column names come from here, never
 * from the client.
 */
internal enum class SupplierField(
    val json: String,
    val column: String,
    val kind: FieldKind,
    val max: Int = 0,
    val required: Boolean = false,
    val allowed: List<String> = emptyList(),
    val default: Any? = null,
    val sensitive: Boolean = false,
    /** A change of it clears "datos bancarios verificados" (BR-SUP-009). */
    val bankDetail: Boolean = false,
    /** A change of it clears "perfil fiscal verificado" (BR-SUP-009; the tax fields and the legal name since 2026-11-24). */
    val fiscalDetail: Boolean = false,
    /** A verification mark: switched on it is a sensitive change, switched off it is not (BR-SUP-001, 2026-11-24). */
    val verificationMark: Boolean = false,
    /** The account stands in for this system role's account at posting, so BR-SUP-010 applies to it. */
    val supplierAccount: SupplierAccount? = null,
    /** Set at the request only (UC-SUP-003); a change names it as an unknown field (UC-SUP-004 E3, BR-SUP-022). */
    val createOnly: Boolean = false,
) {
    LEGAL_NAME("legalName", "legal_name", FieldKind.TEXT, max = 200, required = true, fiscalDetail = true),
    TRADE_NAME("tradeName", "trade_name", FieldKind.TEXT, max = 200),

    /** BR-SUP-022 (slice T-SUP): `LOCAL` or `EXTERIOR`, chosen at the request and never changed. */
    ORIGIN("origin", "origin", FieldKind.CODE, allowed = listOf("LOCAL", "EXTERIOR"), default = "LOCAL", createOnly = true),

    /** BR-SUP-022: ISO 3166 alpha-2, `GT` for a LOCAL supplier (its default), another for an EXTERIOR one; read upper case. */
    COUNTRY("country", "country", FieldKind.COUNTRY, max = 10, sensitive = true, fiscalDetail = true),

    /** BR-SUP-007, BR-SUP-022: a LOCAL supplier's, required by its origin rather than here, and null for an EXTERIOR one. */
    NIT("nit", "nit", FieldKind.NIT, max = 20, sensitive = true, fiscalDetail = true),

    /** BR-SUP-007, BR-SUP-022: an EXTERIOR supplier's tax id, upper case without spaces, dots, dashes or slashes. */
    FOREIGN_TAX_ID("foreignTaxId", "foreign_tax_id", FieldKind.FOREIGN_TAX_ID, max = 60, sensitive = true, fiscalDetail = true),
    DESCRIPTION("description", "description", FieldKind.MULTILINE, max = 500),
    PRODUCTS("products", "products", FieldKind.TEXT, max = 500),
    CONTACT_NAME("contactName", "contact_name", FieldKind.TEXT, max = 120),
    EMAIL("email", "email", FieldKind.EMAIL, max = 254),
    PHONE("phone", "phone", FieldKind.TEXT, max = 30),
    ADDRESS("address", "address", FieldKind.TEXT, max = 300),
    LEGAL_DOCS_REVIEWED("legalDocsReviewed", "legal_docs_reviewed", FieldKind.BOOLEAN, default = false),
    DUE_DILIGENCE_DONE("dueDiligenceDone", "due_diligence_done", FieldKind.BOOLEAN, default = false),
    CONFLICT_OF_INTEREST_REVIEWED("conflictOfInterestReviewed", "conflict_of_interest_reviewed", FieldKind.BOOLEAN, default = false),
    FISCAL_VERIFIED("fiscalVerified", "fiscal_verified", FieldKind.BOOLEAN, default = false, verificationMark = true),
    BANK_VERIFIED("bankVerified", "bank_verified", FieldKind.BOOLEAN, default = false, verificationMark = true),
    ISR_REGIME(
        "isrRegime",
        "isr_regime",
        FieldKind.CODE,
        allowed = listOf("UTILIDADES", "OPCIONAL_SIMPLIFICADO", "PEQUENO", "EXENTO", "NO_RESIDENTE", "OTRO"),
        required = true,
        sensitive = true,
        fiscalDetail = true,
    ),
    VAT_REGIME(
        "vatRegime",
        "vat_regime",
        FieldKind.CODE,
        allowed = listOf("GENERAL_12", "PEQUENO", "EXENTO", "NO_APLICA"),
        required = true,
        sensitive = true,
        fiscalDetail = true,
    ),
    ISR_WITHHOLDING_MODE(
        "isrWithholdingMode",
        "isr_withholding_mode",
        FieldKind.CODE,
        allowed = listOf("NO_APLICA", "AUTO", "MANUAL"),
        default = "NO_APLICA",
        sensitive = true,
        fiscalDetail = true,
    ),
    ISR_PAID_DIRECTLY(
        "isrPaidDirectly",
        "isr_paid_directly",
        FieldKind.BOOLEAN,
        default = false,
        sensitive = true,
        fiscalDetail = true,
    ),
    USUAL_PURCHASE_TYPE(
        "usualPurchaseType",
        "usual_purchase_type",
        FieldKind.CODE,
        allowed = listOf("INVENTARIO", "ACTIVO", "GASTO"),
        default = "INVENTARIO",
    ),
    SUGGESTED_COST_CENTER("suggestedCostCenterId", "suggested_cost_center_id", FieldKind.COST_CENTER),
    DEBIT_ACCOUNT("debitAccountId", "debit_account_id", FieldKind.ACCOUNT),
    VAT_CREDIT_ACCOUNT(
        "vatCreditAccountId",
        "vat_credit_account_id",
        FieldKind.ACCOUNT,
        sensitive = true,
        supplierAccount = SupplierAccount.VAT_CREDIT,
    ),
    PAYABLES_ACCOUNT(
        "payablesAccountId",
        "payables_account_id",
        FieldKind.ACCOUNT,
        sensitive = true,
        supplierAccount = SupplierAccount.PAYABLES,
    ),
    ISR_WITHHELD_ACCOUNT(
        "isrWithheldAccountId",
        "isr_withheld_account_id",
        FieldKind.ACCOUNT,
        supplierAccount = SupplierAccount.ISR_WITHHELD,
    ),
    PAYMENT_ACCOUNT("paymentAccountId", "payment_account_id", FieldKind.ACCOUNT),
    CREDIT_LIMIT("creditLimit", "credit_limit", FieldKind.MONEY, default = 0L, sensitive = true),
    CREDIT_DAYS("creditDays", "credit_days", FieldKind.DAYS, default = 0L, sensitive = true),
    CURRENCY("currency", "currency", FieldKind.CODE, allowed = listOf("GTQ", "USD"), default = "GTQ"),
    PAYMENT_METHOD(
        "paymentMethod",
        "payment_method",
        FieldKind.CODE,
        allowed = listOf("TRANSFERENCIA", "ACH", "CHEQUE", "ELECTRONICO"),
        default = "CHEQUE",
        sensitive = true,
        bankDetail = true,
    ),
    BANK_NAME("bankName", "bank_name", FieldKind.TEXT, max = 80, sensitive = true, bankDetail = true),

    // Slice 14b-5 (BR-PAY-042, BR-SUP-001 as widened): the bank chosen from the list; a change is a bank detail like the name.
    BANK_CODE(
        "bankCode",
        "bank_code",
        FieldKind.CODE,
        allowed = BankInstitutions.all.map { it.code },
        sensitive = true,
        bankDetail = true,
    ),
    BANK_ACCOUNT_TYPE(
        "bankAccountType",
        "bank_account_type",
        FieldKind.CODE,
        allowed = listOf("MONETARIA", "AHORRO"),
        default = "MONETARIA",
        sensitive = true,
        bankDetail = true,
    ),
    BANK_ACCOUNT_NUMBER("bankAccountNumber", "bank_account_number", FieldKind.TEXT, max = 40, sensitive = true, bankDetail = true),
    BENEFICIARY("beneficiary", "beneficiary", FieldKind.TEXT, max = 200, sensitive = true, bankDetail = true),
    ;

    /**
     * BR-SUP-001: whether changing this field to [value] restarts approval. A verification mark counts only when it is switched on
     * (the caller passes only values that differ from the stored ones, so `true` here is false to true).
     */
    fun sensitiveChange(value: Any?): Boolean = sensitive || (verificationMark && value == true)

    /** BR-SUP-010 as widened by slice T-SUP: an EXTERIOR supplier's payables account is the role `SUPPLIERS_FOREIGN`'s. */
    fun supplierAccountFor(origin: Any?): SupplierAccount? =
        if (supplierAccount == SupplierAccount.PAYABLES && origin == EXTERIOR) SupplierAccount.PAYABLES_FOREIGN else supplierAccount

    companion object {
        const val LOCAL = "LOCAL"
        const val EXTERIOR = "EXTERIOR"
        const val GUATEMALA = "GT"
        const val NO_APLICA = "NO_APLICA"

        val byJson: Map<String, SupplierField> = entries.associateBy { it.json }

        private val COUNTRY_CODE = Regex("^[A-Z]{2}$")
        private val FOREIGN_TAX_ID_TEXT = Regex("^[A-Z0-9]{1,30}$")
        private val FOREIGN_TAX_ID_PUNCTUATION = Regex("[\\s./-]")

        /** A country as stored (upper case), or null when it is not two letters (UC-SUP-003 E2). */
        fun parseCountry(text: String): String? = text.trim().uppercase().takeIf { COUNTRY_CODE.matches(it) }

        /** BR-SUP-007: a foreign tax id upper case without spaces, dots, dashes or slashes; what remains is letters and digits. */
        fun normaliseForeignTaxId(text: String): String = text.uppercase().replace(FOREIGN_TAX_ID_PUNCTUATION, "")

        /** A foreign tax id as stored, or null when what remains is empty, over 30 or holds another character (UC-SUP-003 E2). */
        fun parseForeignTaxId(text: String): String? = normaliseForeignTaxId(text).takeIf { FOREIGN_TAX_ID_TEXT.matches(it) }

        /**
         * UC-SUP-003 E2 and UC-SUP-004 E3 (BR-SUP-022): the identifiers and the country a supplier of [values]'s origin needs. On a
         * create [values] holds every field (defaults filled in); on a change, the stored values with the sent ones over them.
         */
        fun originErrors(values: Map<SupplierField, Any?>): List<FieldError> {
            val country = values[COUNTRY] as String?
            return when (values[ORIGIN]) {
                LOCAL ->
                    listOfNotNull(
                        FieldError(NIT.json, FieldErrorCode.REQUIRED).takeIf { values[NIT] == null },
                        FieldError(FOREIGN_TAX_ID.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to emptyList<String>()))
                            .takeIf { values[FOREIGN_TAX_ID] != null },
                        when (country) {
                            null -> FieldError(COUNTRY.json, FieldErrorCode.REQUIRED)
                            GUATEMALA -> null
                            else -> FieldError(COUNTRY.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(GUATEMALA)))
                        },
                        FieldError(VAT_REGIME.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to VAT_REGIME.allowed - NO_APLICA))
                            .takeIf { values[VAT_REGIME] == NO_APLICA },
                    )
                EXTERIOR ->
                    listOfNotNull(
                        FieldError(FOREIGN_TAX_ID.json, FieldErrorCode.REQUIRED).takeIf { values[FOREIGN_TAX_ID] == null },
                        FieldError(NIT.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to emptyList<String>()))
                            .takeIf { values[NIT] != null },
                        when (country) {
                            null -> FieldError(COUNTRY.json, FieldErrorCode.REQUIRED)
                            GUATEMALA -> FieldError(COUNTRY.json, FieldErrorCode.NOT_ALLOWED_VALUE)
                            else -> null
                        },
                    )
                else -> emptyList()
            }
        }

        /** BR-SUP-006: a payment by these needs verified bank details. */
        val BANK_PAYMENTS = setOf("TRANSFERENCIA", "ACH", "ELECTRONICO")
    }
}

/** An account or a cost centre as a supplier's answer names it. [status] is `ACTIVE` or `INACTIVE`. */
internal data class SupplierRef(
    val id: UUID,
    val code: String,
    val name: String,
    @field:Schema(allowableValues = ["ACTIVE", "INACTIVE"])
    val status: String,
)

/** The supplier's current round (ADR-0017), so a screen can tell who may act. */
internal data class SupplierRound(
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

/** UC-SUP-001..009: the supplier's shape. `rounds` only in UC-SUP-002. */
internal data class SupplierResponse(
    val id: UUID,
    val code: String,
    val status: SupplierStatus,
    val legalName: String,
    val tradeName: String?,
    @field:Schema(allowableValues = ["LOCAL", "EXTERIOR"])
    val origin: String,
    @field:Schema(description = "ISO 3166 alpha-2; `GT` for a LOCAL supplier")
    val country: String,
    @field:Schema(description = "Null for an EXTERIOR supplier")
    val nit: String?,
    @field:Schema(description = "An EXTERIOR supplier's tax id, normalised; null for a LOCAL one")
    val foreignTaxId: String?,
    val description: String?,
    val products: String?,
    val contactName: String?,
    val email: String?,
    val phone: String?,
    val address: String?,
    val legalDocsReviewed: Boolean,
    val dueDiligenceDone: Boolean,
    val conflictOfInterestReviewed: Boolean,
    val fiscalVerified: Boolean,
    val bankVerified: Boolean,
    @field:Schema(allowableValues = ["UTILIDADES", "OPCIONAL_SIMPLIFICADO", "PEQUENO", "EXENTO", "NO_RESIDENTE", "OTRO"])
    val isrRegime: String,
    @field:Schema(allowableValues = ["GENERAL_12", "PEQUENO", "EXENTO", "NO_APLICA"])
    val vatRegime: String,
    @field:Schema(allowableValues = ["NO_APLICA", "AUTO", "MANUAL"])
    val isrWithholdingMode: String,
    val isrPaidDirectly: Boolean,
    @field:Schema(allowableValues = ["INVENTARIO", "ACTIVO", "GASTO"])
    val usualPurchaseType: String,
    val suggestedCostCenter: SupplierRef?,
    @field:Schema(description = "Null: the system account of the role applies")
    val debitAccount: SupplierRef?,
    val vatCreditAccount: SupplierRef?,
    val payablesAccount: SupplierRef?,
    val isrWithheldAccount: SupplierRef?,
    val paymentAccount: SupplierRef?,
    @field:Schema(description = "Cents")
    val creditLimit: Long,
    val creditDays: Int,
    @field:Schema(allowableValues = ["GTQ", "USD"])
    val currency: String,
    @field:Schema(allowableValues = ["TRANSFERENCIA", "ACH", "CHEQUE", "ELECTRONICO"])
    val paymentMethod: String,
    val bankName: String?,
    @field:Schema(description = "A code of the list of banks (BR-PAY-042); null until set")
    val bankCode: String?,
    @field:Schema(allowableValues = ["MONETARIA", "AHORRO"])
    val bankAccountType: String,
    val bankAccountNumber: String?,
    val beneficiary: String?,
    val stopReason: String?,
    val stoppedAt: Instant?,
    val stoppedBy: UUID?,
    val round: SupplierRound,
    @field:Schema(
        description = "BR-APR-008: why segregation of duties keeps the session from deciding this supplier; null when it does not",
    )
    val barred: Barred?,
    @field:Schema(
        description = "When the open round was submitted: how long the supplier has waited for a decision; null when no round is open",
    )
    val waitingSince: Instant?,
    @field:Schema(
        description =
            "Cents: what the company owes the supplier today (C-004); null when the session may not read the supplier's invoices " +
                "(`supplier_invoice.read`)",
    )
    val payablesBalance: Long?,
    @field:Schema(description = "UC-SUP-002 only: every round, newest first")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val rounds: List<RoundView>? = null,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** UC-SUP-001: the list shape (`API_CONVENTIONS.md`, section 5) and the company's payables total. */
@Schema(description = "The suppliers (UC-SUP-001)")
internal data class SupplierListResponse(
    val items: List<SupplierResponse>,
    val page: com.bbacore.platform.api.list.PageInfo,
    @field:Schema(
        description =
            "Cents: what the company owes all its suppliers today, whatever `q`, `status` and `origin` say; null when the session " +
                "may not " +
                "read the supplier invoices (`supplier_invoice.read`)",
    )
    val payablesTotal: Long?,
)

/** The body of UC-SUP-003 and UC-SUP-004, for the OpenAPI document (the endpoints read it field by field). */
internal data class SupplierRequest(
    val legalName: String?,
    val tradeName: String?,
    @field:Schema(allowableValues = ["LOCAL", "EXTERIOR"], description = "On a create only (default `LOCAL`); never changed")
    val origin: String?,
    @field:Schema(description = "ISO 3166 alpha-2; `GT` by default for a LOCAL supplier, required and not `GT` for an EXTERIOR one")
    val country: String?,
    @field:Schema(description = "A LOCAL supplier's: digits, the last may be K; punctuation and leading zeros are removed")
    val nit: String?,
    @field:Schema(description = "An EXTERIOR supplier's: letters and digits; spaces, dots, dashes and slashes are removed")
    val foreignTaxId: String?,
    val description: String?,
    val products: String?,
    val contactName: String?,
    val email: String?,
    val phone: String?,
    val address: String?,
    val legalDocsReviewed: Boolean?,
    val dueDiligenceDone: Boolean?,
    val conflictOfInterestReviewed: Boolean?,
    val fiscalVerified: Boolean?,
    val bankVerified: Boolean?,
    @field:Schema(
        allowableValues = ["UTILIDADES", "OPCIONAL_SIMPLIFICADO", "PEQUENO", "EXENTO", "NO_RESIDENTE", "OTRO"],
        description = "Required on a create",
    )
    val isrRegime: String?,
    @field:Schema(allowableValues = ["GENERAL_12", "PEQUENO", "EXENTO", "NO_APLICA"], description = "Required on a create")
    val vatRegime: String?,
    @field:Schema(allowableValues = ["NO_APLICA", "AUTO", "MANUAL"])
    val isrWithholdingMode: String?,
    val isrPaidDirectly: Boolean?,
    @field:Schema(allowableValues = ["INVENTARIO", "ACTIVO", "GASTO"])
    val usualPurchaseType: String?,
    val suggestedCostCenterId: UUID?,
    val debitAccountId: UUID?,
    val vatCreditAccountId: UUID?,
    val payablesAccountId: UUID?,
    val isrWithheldAccountId: UUID?,
    val paymentAccountId: UUID?,
    @field:Schema(description = "Cents")
    val creditLimit: Long?,
    val creditDays: Int?,
    @field:Schema(allowableValues = ["GTQ", "USD"])
    val currency: String?,
    @field:Schema(allowableValues = ["TRANSFERENCIA", "ACH", "CHEQUE", "ELECTRONICO"])
    val paymentMethod: String?,
    val bankName: String?,
    @field:Schema(description = "A code of the list of banks (BR-PAY-042)")
    val bankCode: String?,
    @field:Schema(allowableValues = ["MONETARIA", "AHORRO"])
    val bankAccountType: String?,
    val bankAccountNumber: String?,
    val beneficiary: String?,
)

internal data class DeactivateRequest(
    @field:Schema(allowableValues = ["INACTIVO", "BLOQUEADO"])
    val status: String,
    val reason: String,
)
