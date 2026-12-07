package com.bbacore.inventory.inv

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

internal const val PRODUCT_READ = "product.read"
internal const val PRODUCT_CREATE = "product.create"
internal const val PRODUCT_UPDATE = "product.update"
internal const val STOCK_READ = "stock.read"
internal const val STOCK_COST_READ = "stock_cost.read"
internal const val TRANSFER_READ = "stock_transfer.read"
internal const val TRANSFER_CREATE = "stock_transfer.create"
internal const val TRANSFER_APPROVE = "stock_transfer.approve"
internal const val SALE_PRICE_UPDATE = "sale_price.update"

internal val ALL =
    arrayOf(
        PRODUCT_READ,
        PRODUCT_CREATE,
        PRODUCT_UPDATE,
        STOCK_READ,
        STOCK_COST_READ,
        TRANSFER_READ,
        TRANSFER_CREATE,
        TRANSFER_APPROVE,
        SALE_PRICE_UPDATE,
    )

/** A company with a region, three branches (codes 0101, 0102, 0103) and a way to create products and opening stock. */
internal class InventoryCompany(
    signedIn: (UUID, Array<out String>) -> TestClient,
) {
    val tenant: UUID = TestTenants.create()
    private val region = TestDimensions.region(tenant, "01")
    val b1 = TestDimensions.branch(tenant, region, "0101")
    val b2 = TestDimensions.branch(tenant, region, "0102")
    val b3 = TestDimensions.branch(tenant, region, "0103")
    val admin = signedIn(tenant, ALL)

    private var codes = 0

    /** A product created through UC-INV-004 with [fields] added to the body; its id. */
    fun product(
        fields: String = "",
        code: String = "P-${++codes}",
        by: TestClient = admin,
    ): String =
        by
            .post(
                "/api/v1/products",
                """{"origin":"LOCAL","code":"$code","name":"Producto $code"${if (fields.isEmpty()) "" else ",$fields"}}""",
                key(),
            ).andExpect(status().isCreated)
            .read("$.id")

    /** An opening movement (the demo seeds' kind) of [units] at [cost] cents each, written as the owner. */
    fun opening(
        product: String,
        branch: UUID,
        units: Long,
        cost: Long,
        date: LocalDate = LocalDate.of(2026, 1, 2),
    ) {
        TestTenants.asOwner(tenant) { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) " +
                        "VALUES (?, ?, ?, ?, 'APERTURA', ?, ?)",
                ).use {
                    it.setObject(1, tenant)
                    it.setObject(2, UUID.fromString(product))
                    it.setObject(3, branch)
                    it.setObject(4, date)
                    it.setLong(5, units * 1000)
                    it.setLong(6, units * cost)
                    it.executeUpdate()
                }
        }
    }

    fun version(id: String): String = admin.get("/api/v1/products/$id").read<Int>("$.version").toString()
}

internal fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

internal fun ifMatch(version: Any) = mapOf("If-Match" to "\"$version\"")

internal fun ResultActions.expectError(
    httpStatus: Int,
    code: String,
): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

internal fun ResultActions.body(): String = andReturn().response.contentAsString

internal fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

internal fun ResultActions.fieldCodes(): List<String> = JsonPath.read(body(), "$.fieldErrors[*].code")

internal fun ResultActions.fieldNames(): List<String> = JsonPath.read(body(), "$.fieldErrors[*].field")

/** A whole number from a JSON read (JsonPath answers Int or Long). */
internal fun Any?.long(): Long? = (this as Number?)?.toLong()
