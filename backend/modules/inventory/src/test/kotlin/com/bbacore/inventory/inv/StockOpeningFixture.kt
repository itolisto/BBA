package com.bbacore.inventory.inv

import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

internal const val OPENING_CREATE = "stock_opening.create"
internal const val OPENING_VOID = "stock_opening.void"
internal const val CLASS_CREATE = "item_class.create"
internal const val ACCOUNT_UPDATE = "item_account.update"
internal const val OPENINGS = "/api/v1/stock-openings"

/** The Guatemala business date of the test's run (the clock is real). */
internal fun businessToday(): LocalDate = LocalDate.now(ZoneId.of("America/Guatemala"))

/**
 * Slice 12f: a company with the official chart, this year and the last open, a region with two branches, a cost centre, a
 * business line, the INVENTORY role on 113010201 (unless [inventoryRole] is false), and two people who may record and void loads.
 */
internal class OpeningCompany(
    signedIn: (UUID, Array<out String>) -> TestClient,
    inventoryRole: Boolean = true,
) {
    val tenant: UUID = TestTenants.create()
    val chart: Map<String, UUID> = LedgerSeed.chart(tenant)
    private val region = TestDimensions.region(tenant, "01")
    val b1: UUID = TestDimensions.branch(tenant, region, "0101")
    val b2: UUID = TestDimensions.branch(tenant, region, "0102")
    val costCenter: UUID = TestDimensions.costCenter(tenant, "01")
    val line: UUID = TestDimensions.businessLine(tenant, "01")
    val today: LocalDate = businessToday()

    /** Records loads and creates products, nodes and transfers. */
    val admin: TestClient =
        signedIn(tenant, arrayOf(*ALL, CLASS_CREATE, ACCOUNT_UPDATE, OPENING_CREATE, OPENING_VOID, "journal.read", "account.read"))

    /** Another person who may record and void loads. */
    val other: TestClient = signedIn(tenant, arrayOf(STOCK_COST_READ, STOCK_READ, OPENING_CREATE, OPENING_VOID))

    private var codes = 0

    init {
        LedgerSeed.openYear(tenant, today.year)
        LedgerSeed.openYear(tenant, today.year - 1)
        if (inventoryRole) role("INVENTORY", "113010201")
    }

    fun account(code: String): UUID = chart.getValue(code)

    fun owner(vararg sql: String) = TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.execute(it) } } }

    fun role(
        role: String,
        code: String,
    ) = owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${account(code)}')")

    /** A catalogue class naming [inventory] as its inventory account and the business line; its id. */
    fun node(
        code: String,
        inventory: String,
    ): String =
        admin
            .post(
                "/api/v1/item-classes",
                """{"code":"$code","name":"Nodo $code","inventoryAccountId":"${account(inventory)}","businessLineId":"$line"}""",
                key(),
            ).andExpect(status().isCreated)
            .read("$.id")

    /** A product created through UC-INV-004 with [fields] added to the body; its id. */
    fun product(
        fields: String = "",
        code: String = "P-${++codes}",
    ): String =
        admin
            .post(
                "/api/v1/products",
                """{"origin":"LOCAL","code":"$code","name":"Producto $code"${if (fields.isEmpty()) "" else ",$fields"}}""",
                key(),
            ).andExpect(status().isCreated)
            .read("$.id")

    /** An opening movement of the demo seeds' kind (no document), written as the owner. */
    fun seeded(
        product: String,
        branch: UUID,
        date: LocalDate = today.minusDays(30),
    ) = owner(
        "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) " +
            "VALUES ('$tenant', '$product', '$branch', '$date', 'APERTURA', 1000, 100)",
    )

    /** The body of a load at [branch] on [cutDate] against [counter] with [lines] (product, quantity, value). */
    fun body(
        lines: List<Triple<String, Long, Long>>,
        branch: UUID = b1,
        cutDate: LocalDate = today.minusDays(5),
        counter: String = "311010101",
        costCenter: UUID? = null,
        source: String? = null,
    ): String =
        buildString {
            append("{\"branchId\":\"$branch\",\"cutDate\":\"$cutDate\",\"counterAccountId\":\"${account(counter)}\"")
            append(",\"costCenterId\":${costCenter?.let { "\"$it\"" } ?: "null"}")
            if (source != null) append(",\"source\":\"$source\"")
            append(",\"lines\":[")
            append(lines.joinToString(",") { (p, q, v) -> """{"productId":"$p","quantity":$q,"value":$v}""" })
            append("]}")
        }

    fun record(
        body: String,
        by: TestClient = admin,
        headers: Map<String, String> = key(),
    ): ResultActions = by.post(OPENINGS, body, headers)

    /** A load recorded by [by]; its id. */
    fun load(
        lines: List<Triple<String, Long, Long>>,
        branch: UUID = b1,
        cutDate: LocalDate = today.minusDays(5),
        by: TestClient = admin,
    ): String = record(body(lines, branch, cutDate), by).andExpect(status().isCreated).read("$.id")

    fun rows(
        sql: String,
        vararg parameters: Any?,
    ): List<Map<String, Any?>> = TestTenants.query(tenant, sql, *parameters)

    fun count(
        sql: String,
        vararg parameters: Any?,
    ): Long = (rows(sql, *parameters).single().values.single() as Number).toLong()
}
