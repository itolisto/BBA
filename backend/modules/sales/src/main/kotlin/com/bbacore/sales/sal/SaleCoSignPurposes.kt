package com.bbacore.sales.sal

import com.bbacore.auth.api.CoSignPurpose
import com.bbacore.auth.api.CoSignTerms
import com.bbacore.inventory.api.Products
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * The two operations of a sale a supervisor co-signs (UC-AUTH-015, BR-SAL-023, BR-AUTH-011): a line priced off its list price
 * ([SalePriceOverride]) and a manual header discount ([SaleDiscountCoSign]). Each answers the canonical values its proof binds,
 * which [SaleService.issue] builds again from the sale ([SaleCoSignBounds]) and the guard `sale_cosignatures_agree` compares with
 * the sale's own columns; the co-signer needs `price_override.approve`. Neither ever sees the password.
 */
internal object SaleCoSignBounds {
    const val PRICE_OVERRIDE = "PRICE_OVERRIDE"
    const val SALE_DISCOUNT = "SALE_DISCOUNT"
    const val BRANCH_ID = "branchId"
    const val CUSTOMER_ID = "customerId"
    const val PRODUCT_ID = "productId"
    const val QUANTITY = "quantity"
    const val LIST_PRICE = "listPrice"
    const val UNIT_PRICE = "unitPrice"
    const val SUBTOTAL = "subtotal"
    const val DISCOUNT = "discount"

    /** BR-AUTH-011: what a line's proof binds; ids as their text, as the database's `jsonb_build_object` writes them. */
    fun line(
        branchId: UUID,
        customerId: UUID,
        productId: UUID,
        quantity: Long,
        listPrice: Long,
        unitPrice: Long,
    ): Map<String, Any?> =
        mapOf(
            BRANCH_ID to branchId.toString(),
            CUSTOMER_ID to customerId.toString(),
            PRODUCT_ID to productId.toString(),
            QUANTITY to quantity,
            LIST_PRICE to listPrice,
            UNIT_PRICE to unitPrice,
        )

    /** BR-AUTH-011: what a discount's proof binds. */
    fun discount(
        branchId: UUID,
        customerId: UUID,
        subtotal: Long,
        discount: Long,
    ): Map<String, Any?> =
        mapOf(BRANCH_ID to branchId.toString(), CUSTOMER_ID to customerId.toString(), SUBTOTAL to subtotal, DISCOUNT to discount)
}

/** The branch and the customer a co-signature names: each a value of the company (inactive ones too: the sale decides). */
private fun checkParties(
    branchId: UUID,
    customerId: UUID,
    dimensions: Dimensions,
    customers: Customers,
    errors: MutableList<FieldError>,
) {
    if (dimensions.findAll(mapOf(DimensionKind.BRANCH to listOf(branchId)))[DimensionKind.BRANCH]?.get(branchId) == null) {
        errors += FieldError("subject.${SaleCoSignBounds.BRANCH_ID}", FieldErrorCode.REFERENCE_NOT_FOUND)
    }
    if (customers.find(listOf(customerId))[customerId] == null) {
        errors += FieldError("subject.${SaleCoSignBounds.CUSTOMER_ID}", FieldErrorCode.REFERENCE_NOT_FOUND)
    }
}

/**
 * `PRICE_OVERRIDE` (BR-SAL-023): one line of a sale at [SaleCoSignBounds.UNIT_PRICE] for its product and quantity at the branch,
 * to the customer. The list price is resolved here, as the sale will resolve it (BR-INV-024), and bound with the rest; a price equal
 * to it needs no co-signature and is refused uncounted.
 */
@Component
internal class SalePriceOverride(
    private val products: Products,
    private val dimensions: Dimensions,
    private val customers: Customers,
) : CoSignPurpose {
    override val code = SaleCoSignBounds.PRICE_OVERRIDE
    override val requesterPermission = SalPermissions.SALE_CREATE
    override val subjectFields =
        setOf(
            SaleCoSignBounds.BRANCH_ID,
            SaleCoSignBounds.CUSTOMER_ID,
            SaleCoSignBounds.PRODUCT_ID,
            SaleCoSignBounds.QUANTITY,
            SaleCoSignBounds.UNIT_PRICE,
        )

    override fun terms(
        subject: JsonBody,
        session: CurrentSession,
    ): CoSignTerms {
        val branch = subject.uuid(SaleCoSignBounds.BRANCH_ID)
        val customer = subject.uuid(SaleCoSignBounds.CUSTOMER_ID)
        val product = subject.uuid(SaleCoSignBounds.PRODUCT_ID)
        val quantity = subject.integer(SaleCoSignBounds.QUANTITY, 1, SaleService.MAX_QUANTITY)
        val unitPrice = subject.integer(SaleCoSignBounds.UNIT_PRICE, 1, SaleService.MAX_UNIT_PRICE)
        subject.validate()
        val errors = mutableListOf<FieldError>()
        checkParties(checkNotNull(branch), checkNotNull(customer), dimensions, customers, errors)
        val found = products.find(listOf(checkNotNull(product)))[product]
        when {
            found == null -> errors += FieldError("subject.${SaleCoSignBounds.PRODUCT_ID}", FieldErrorCode.REFERENCE_NOT_FOUND)
            !found.active -> errors += FieldError("subject.${SaleCoSignBounds.PRODUCT_ID}", FieldErrorCode.REFERENCE_INACTIVE)
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val listPrice =
            checkNotNull(products.salePrices(branch, listOf(product to checkNotNull(quantity))).lines.single()) {
                "a product of the tenant has a price"
            }.unitPrice
        if (unitPrice == listPrice) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(
                            "subject.${SaleCoSignBounds.UNIT_PRICE}",
                            FieldErrorCode.NOT_ALLOWED_VALUE,
                            mapOf(
                                "listPrice" to listPrice,
                            ),
                        ),
                    ),
            )
        }
        return CoSignTerms(
            SalPermissions.PRICE_OVERRIDE_APPROVE,
            SaleCoSignBounds.line(branch, customer, product, quantity, listPrice, checkNotNull(unitPrice)),
        )
    }
}

/**
 * `SALE_DISCOUNT` (BR-SAL-023, BR-SAL-006): a manual header discount of [SaleCoSignBounds.DISCOUNT] on a sale of
 * [SaleCoSignBounds.SUBTOTAL] at the branch, to the customer; below the subtotal, as the sale requires.
 */
@Component
internal class SaleDiscountCoSign(
    private val dimensions: Dimensions,
    private val customers: Customers,
) : CoSignPurpose {
    override val code = SaleCoSignBounds.SALE_DISCOUNT
    override val requesterPermission = SalPermissions.SALE_CREATE
    override val subjectFields =
        setOf(SaleCoSignBounds.BRANCH_ID, SaleCoSignBounds.CUSTOMER_ID, SaleCoSignBounds.SUBTOTAL, SaleCoSignBounds.DISCOUNT)

    override fun terms(
        subject: JsonBody,
        session: CurrentSession,
    ): CoSignTerms {
        val branch = subject.uuid(SaleCoSignBounds.BRANCH_ID)
        val customer = subject.uuid(SaleCoSignBounds.CUSTOMER_ID)
        val subtotal = subject.integer(SaleCoSignBounds.SUBTOTAL, 2, SaleService.MAX_TOTAL)
        val discount = subject.integer(SaleCoSignBounds.DISCOUNT, 1, SaleService.MAX_TOTAL)
        subject.validate()
        val errors = mutableListOf<FieldError>()
        if (checkNotNull(discount) >= checkNotNull(subtotal)) {
            errors += FieldError("subject.${SaleCoSignBounds.DISCOUNT}", FieldErrorCode.OUT_OF_RANGE, mapOf("max" to subtotal - 1))
        }
        checkParties(checkNotNull(branch), checkNotNull(customer), dimensions, customers, errors)
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return CoSignTerms(SalPermissions.PRICE_OVERRIDE_APPROVE, SaleCoSignBounds.discount(branch, customer, subtotal, discount))
    }
}
