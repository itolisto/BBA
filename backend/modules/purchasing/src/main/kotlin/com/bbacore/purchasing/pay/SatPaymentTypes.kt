package com.bbacore.purchasing.pay

import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.tax.api.TaxPaymentType
import com.bbacore.tax.api.TaxPaymentTypes
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * BR-TAX-026, BR-PAY-030 (slice 14h): the tax types a payment to SAT of the kind `IMPUESTO` may pay on a date, each with the account
 * its role names now. The types are `tax`'s dated list ([TaxPaymentTypes]); a role is the ledger's `SystemRole` by name, so
 * `SatPaymentTypesTest` checks each one is a role the ledger accepts.
 */
@Service
internal class SatPaymentTypes(
    private val types: TaxPaymentTypes,
    private val systemAccounts: SystemAccounts,
    private val accounts: Accounts,
) {
    /** Every tax type's code on record, for the list filter of UC-PAY-018. */
    fun codes(): Set<String> = types.all().map { it.code }.toSet()

    /** The type [code] in force on [date] (UC-PAY-020 E10). */
    fun type(
        code: String,
        date: LocalDate,
    ): TaxPaymentType =
        types.find(code, date)
            ?: throw ApiException(PayErrorCode.PAY_SAT_TAX_TYPE_UNKNOWN, mapOf("taxType" to code, "date" to date.toString()))

    /**
     * The account an `IMPUESTO` payment of [type] on [date] debits: [chosen], when it is the account one of the tax roles in force names
     * (E12), else the type's role's (E11).
     */
    fun accountFor(
        type: TaxPaymentType,
        date: LocalDate,
        chosen: UUID?,
    ): UUID {
        if (chosen == null) {
            return systemAccounts.accountFor(type.role)
                ?: throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to type.role))
        }
        val allowed = types.on(date).mapNotNull { systemAccounts.accountFor(it.role) }.toSet()
        if (chosen !in allowed) throw ApiException(PayErrorCode.PAY_SAT_ACCOUNT_NOT_ALLOWED, mapOf("accountId" to chosen.toString()))
        return chosen
    }

    /** UC-PAY-026: the withholdings' kind first, then the tax types in force on [date], each with its role's account now. */
    @Transactional(readOnly = true)
    fun on(date: LocalDate): ListResponse<SatPaymentTypeView> {
        val items =
            listOf(Triple(SatPaymentKind.ISR_RETENCIONES, null as String?, ROLE_ISR_WITHHELD)) +
                types.on(date).map { Triple(SatPaymentKind.IMPUESTO, it.code, it.role) }
        val named = items.associate { (_, _, role) -> role to systemAccounts.accountFor(role) }
        val refs = accounts.find(named.values.filterNotNull().distinct())
        return ListResponse.ofAll(
            items.map { (kind, code, role) ->
                SatPaymentTypeView(
                    kind = kind,
                    taxType = code,
                    role = role,
                    account = named[role]?.let { refs[it] }?.let { InvoiceAccountRef(it.id, it.code, it.name) },
                )
            },
        )
    }

    companion object {
        const val ROLE_ISR_WITHHELD = "ISR_WITHHELD"
    }
}

/** UC-PAY-026. */
@RestController
@Tag(name = "PAY")
internal class SatPaymentTypeController(
    private val types: SatPaymentTypes,
    private val clock: Clock,
) {
    @RequiresPermission(PayPermissions.PAYMENT_READ)
    @GetMapping("/api/v1/sat-payment-types")
    @Operation(
        operationId = "listSatPaymentTypes",
        summary = "UC-PAY-026: List the kinds of payment to SAT and the tax types in force on a date, with their accounts",
    )
    @Parameter(
        name = DATE,
        `in` = ParameterIn.QUERY,
        description = "The payment date, `YYYY-MM-DD`; today in Guatemala when absent",
        schema = Schema(type = "string", format = "date"),
    )
    fun list(request: HttpServletRequest): ListResponse<SatPaymentTypeView> {
        // A fixed catalogue: no paging, filter or sort; only the date (E2).
        request.parameterMap.keys
            .filter { it != DATE }
            .minOrNull()
            ?.let { throw invalid(it) }
        val values = request.parameterMap[DATE]
        val date =
            when {
                values == null -> BusinessDate.today(clock)
                values.size != 1 || !DATE_FORMAT.matches(values.single()) -> throw invalid(DATE)
                else -> runCatching { LocalDate.parse(values.single()) }.getOrNull() ?: throw invalid(DATE)
            }
        return types.on(date)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val DATE = "date"
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
