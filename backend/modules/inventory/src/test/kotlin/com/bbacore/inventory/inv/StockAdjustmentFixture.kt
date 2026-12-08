package com.bbacore.inventory.inv

import com.bbacore.testsupport.TestClient
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

internal const val ADJ_READ = "stock_adjustment.read"
internal const val ADJ_CREATE = "stock_adjustment.create"
internal const val ADJ_APPROVE = "stock_adjustment.approve"
internal const val ADJUSTMENTS = "/api/v1/stock-adjustments"

/** The account the tests name for the role `INVENTORY_ADJUSTMENT` (the demo's 612010160 is not in the V41 chart the tests load). */
internal const val ADJUSTMENT_ACCOUNT = "612010158"

/** The account the tests' internal consumptions post to: an active expense posting account (BR-INV-032). */
internal const val CONSUMPTION_ACCOUNT = "612010109"

/**
 * Slice 17-adj: [OpeningCompany] (the chart, this year and the last open, two branches, a cost centre, a business line, the INVENTORY
 * role) with the role `INVENTORY_ADJUSTMENT` (unless [adjustmentRole] is false) and the people of the use cases' test cases.
 */
internal class AdjustmentCompany(
    signedIn: (UUID, Array<out String>) -> TestClient,
    adjustmentRole: Boolean = true,
) {
    val base = OpeningCompany(signedIn)
    val tenant: UUID = base.tenant
    val b1: UUID = base.b1
    val b2: UUID = base.b2
    val costCenter: UUID = base.costCenter
    val line: UUID = base.line
    val today: LocalDate = base.today

    /** "A": requests, sees no cost but its own requests'. */
    val requester: TestClient = signedIn(tenant, arrayOf(ADJ_READ, ADJ_CREATE, STOCK_READ))

    /** "B": approves; reads the journal and suppliers. */
    val approver: TestClient = signedIn(tenant, arrayOf(ADJ_READ, ADJ_CREATE, ADJ_APPROVE, "journal.read", "supplier.read"))

    /** COMPRAS_REV: approves, without `stock_cost.read`. */
    val reviewer: TestClient = signedIn(tenant, arrayOf(ADJ_READ, ADJ_APPROVE))

    /** CONTADOR: reads costs, neither requests nor approves. */
    val accountant: TestClient = signedIn(tenant, arrayOf(ADJ_READ, STOCK_COST_READ))

    /** Another requester, who did not request the adjustment at hand. */
    val other: TestClient = signedIn(tenant, arrayOf(ADJ_READ, ADJ_CREATE))

    /** The administrator: requests and approves. */
    val admin: TestClient = signedIn(tenant, arrayOf(ADJ_READ, ADJ_CREATE, ADJ_APPROVE, STOCK_COST_READ))

    private var suppliers = 0

    init {
        if (adjustmentRole) base.role("INVENTORY_ADJUSTMENT", ADJUSTMENT_ACCOUNT)
    }

    fun account(code: String): UUID = base.account(code)

    fun owner(vararg sql: String) = base.owner(*sql)

    /** A product (on a node with the business line when [node] is given); its id. */
    fun product(
        fields: String = "",
        node: String? = null,
    ): String = base.product(listOfNotNull(fields.ifEmpty { null }, node?.let { """"classId":"$it"""" }).joinToString(","))

    /** A product with [quantity] thousandths worth [value] cents at [branch], through an opening load; its id. */
    fun stocked(
        quantity: Long = 60_000,
        value: Long = 12_600,
        branch: UUID = b1,
        fields: String = "",
        node: String? = null,
    ): String = product(fields, node).also { base.load(listOf(Triple(it, quantity, value)), branch) }

    /** An active supplier, through its approval round as purchasing's fixture writes it; its id. */
    fun supplier(): String {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()
        val n = ++suppliers

        fun step(kind: String) =
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "VALUES ('$tenant', '$round', '$kind', '${UUID.randomUUID()}', now())"
        owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', 'SUPPLIER', '$id', 1, now())",
            step("SUBMIT"),
            "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
                "isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type, created_by, updated_by) " +
                "VALUES ('$id', '$tenant', 'PRV-2026-${"%06d".format(n)}', 'PENDIENTE_VALIDACION', '$round', " +
                "'Proveedor $n, S.A.', '${1000 + n}', 'UTILIDADES', 'GENERAL_12', 'NO_APLICA', 'INVENTARIO', 'GTQ', 'CHEQUE', " +
                "'MONETARIA', '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            step("VALIDATE"),
            "UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
            step("APPROVE"),
            "UPDATE supplier SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
        )
        return id.toString()
    }

    /**
     * A request's body: [reason] at [branch] with [lines], each `productId`, then `direction`, `quantity` and `value` when given;
     * [extra] adds raw fields (`"supplierId":"…"`).
     */
    fun body(
        reason: String,
        lines: List<AdjLine>,
        branch: UUID = b1,
        extra: String = "",
    ): String =
        buildString {
            append("{\"branchId\":\"$branch\",\"reason\":\"$reason\"")
            if (extra.isNotEmpty()) append(",$extra")
            append(",\"lines\":[")
            append(
                lines.joinToString(",") { l ->
                    listOfNotNull(
                        "\"productId\":\"${l.product}\"",
                        l.direction?.let { "\"direction\":\"$it\"" },
                        "\"quantity\":${l.quantity}",
                        l.value?.let { "\"value\":$it" },
                    ).joinToString(",", "{", "}")
                },
            )
            append("]}")
        }

    fun request(
        body: String,
        by: TestClient = requester,
        headers: Map<String, String> = key(),
    ): ResultActions = by.post(ADJUSTMENTS, body, headers)

    /** An adjustment requested by [by]; its id. */
    fun requested(
        reason: String,
        lines: List<AdjLine>,
        by: TestClient = requester,
        branch: UUID = b1,
        extra: String = "",
    ): String = request(body(reason, lines, branch, extra), by).andExpect(status().isCreated).read("$.id")

    fun approve(
        id: String,
        by: TestClient = approver,
        body: String? = null,
        version: Any = 1,
    ): ResultActions = by.post("$ADJUSTMENTS/$id/approve", body, ifMatch(version))

    fun reject(
        id: String,
        by: TestClient = approver,
        reason: String = "No procede",
        version: Any = 1,
    ): ResultActions = by.post("$ADJUSTMENTS/$id/reject", """{"reason":"$reason"}""", ifMatch(version))

    fun rows(
        sql: String,
        vararg parameters: Any?,
    ): List<Map<String, Any?>> = base.rows(sql, *parameters)

    fun count(
        sql: String,
        vararg parameters: Any?,
    ): Long = base.count(sql, *parameters)

    /** The stock of [product] at [branch]: thousandths and cents. */
    fun balance(
        product: String,
        branch: UUID = b1,
    ): Pair<Long, Long> =
        rows("SELECT quantity, value FROM stock_balance WHERE product_id = ? AND branch_id = ?", UUID.fromString(product), branch)
            .singleOrNull()
            ?.let { it["quantity"].long()!! to it["value"].long()!! } ?: (0L to 0L)

    /** The lines of [id]'s entry: account code, debit, credit, business line. */
    fun entryLines(id: String): List<List<Any?>> =
        rows(
            "SELECT a.code, l.debit, l.credit, l.business_line_id, l.branch_id, l.cost_center_id FROM journal_entry_line l " +
                "JOIN account a ON a.id = l.account_id JOIN stock_adjustment s ON s.entry_id = l.entry_id WHERE s.id = ? " +
                "ORDER BY l.line_no",
            UUID.fromString(id),
        ).map { listOf(it["code"], it["debit"].long(), it["credit"].long(), it["business_line_id"]) }
}

/** One line of a request's body. */
internal data class AdjLine(
    val product: String,
    val quantity: Long,
    val value: Long? = null,
    val direction: String? = null,
)
