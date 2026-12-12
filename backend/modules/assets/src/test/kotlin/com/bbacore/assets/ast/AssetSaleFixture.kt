package com.bbacore.assets.ast

import com.bbacore.sales.api.FelAuthorization
import com.bbacore.sales.api.FelCancellation
import com.bbacore.sales.api.FelCertification
import com.bbacore.sales.api.FelCertifier
import com.bbacore.sales.api.FelDocument
import com.bbacore.sales.api.FelLookup
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Clock
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

internal const val SALES_PATH = "/api/v1/sales"

/**
 * A certifier of these tests (`sales` has none of its own and `integrations`, which has the simulated one, is above `assets`):
 * certifies every DTE at once and cancels every one, as the simulated certifier does when it is ready (ADR-0018).
 */
class StubFelCertifier(
    private val clock: Clock,
) : FelCertifier {
    private val numbers = AtomicInteger()

    /** Not a real certifier (BR-INT-013): the asset company has no profile or establishment, and this stub needs none. */
    override val real: Boolean get() = false

    /** The code the certifier rejects every DTE with (BR-SAL-013), or null to certify. */
    @Volatile var rejectWith: String? = null

    override fun certify(document: FelDocument): FelCertification =
        rejectWith?.let { FelCertification.Rejected(it) }
            ?: FelCertification.Certified(FelAuthorization(UUID.randomUUID(), "STUB", "${numbers.incrementAndGet()}", clock.instant()))

    override fun cancel(
        reference: UUID,
        reason: String,
    ): FelCancellation = FelCancellation.Cancelled(clock.instant())

    override fun find(reference: UUID): FelLookup = FelLookup.None
}

/** The wiring of the stub: `@Import` it in a test that issues sales. */
@TestConfiguration
class StubCertifierConfig {
    @Bean
    fun stubFelCertifier(clock: Clock): StubFelCertifier = StubFelCertifier(clock)
}

/**
 * The sale invoices of an [AssetCompany] (slice 19c, UC-SAL-003 and UC-SAL-004 as revised): the roles a sale of assets posts to on
 * V41's accounts, a bank account, a credit customer (INSTITUCIONAL by default), one person who issues and another who voids, and
 * the bodies. The disposal's own role, `ASSET_SALE_COST`, is the test's to give or withhold.
 */
internal class SaleDesk(
    val c: AssetCompany,
    private val signedIn: (UUID, Array<out String>) -> TestClient,
) {
    val tenant: UUID get() = c.tenant
    var seller: TestClient = signedIn(c.tenant, arrayOf("sale.read", "sale.create", "bank.read"))
        private set
    var canceller: TestClient = signedIn(c.tenant, arrayOf("sale.read", "sale.void"))
        private set
    val sellerId: UUID = c.idOf(seller)
    val cancellerId: UUID = c.idOf(canceller)

    /** After a test moved the clock far: the two people sign in again (their tokens lapsed). */
    fun signInAgain() {
        seller = signedIn(c.tenant, arrayOf("sale.read", "sale.create", "bank.read"))
        canceller = signedIn(c.tenant, arrayOf("sale.read", "sale.void"))
    }

    private var codes = 100

    init {
        role("RECEIVABLES", "112010102")
        role("VAT_DEBIT", "211020201")
        role("ASSET_SALE_REVENUE", "421010101")
    }

    val bank: UUID = bankAccount("111020101", "BI Monetaria")

    /** A credit customer of segment INSTITUCIONAL (limit Q50,000.00, 30 days) unless said otherwise. */
    val customer: UUID by lazy { customer() }

    fun role(
        role: String,
        code: String,
    ) = c.owner(
        "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${c.chart.getValue(code)}') " +
            "ON CONFLICT (tenant_id, role) DO UPDATE SET account_id = EXCLUDED.account_id, version = system_account.version + 1",
    )

    private fun bankAccount(
        ledger: String,
        name: String,
    ): UUID {
        val id = UUID.randomUUID()
        c.owner(
            "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, active) " +
                "VALUES ('$id', '$tenant', '$name', 'Banco', 'MONETARIA', '${++codes}', '${c.chart.getValue(ledger)}', true)",
        )
        return id
    }

    /** A customer taken to ACTIVO as the owner role, as the sales' fixtures do. */
    fun customer(
        segment: String = "INSTITUCIONAL",
        limit: Long = 5_000_000,
    ): UUID {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()
        val n = ++codes

        fun step(kind: String) =
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "VALUES ('$tenant', '$round', '$kind', '${UUID.randomUUID()}', now())"
        c.owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', 'CUSTOMER', '$id', 1, now())",
            step("SUBMIT"),
            "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, id_kind, customer_type, " +
                "fiscal_verified, credit_enabled, credit_limit, credit_days, vat_exempt, segment, created_by, updated_by) " +
                "VALUES ('$id', '$tenant', 'CLI-2026-${"%06d".format(n)}', 'PENDIENTE_VALIDACION', '$round', 'Cliente $n, S.A.', " +
                "'${5_600_000 + n}', 'NIT', 'EMPRESA', true, true, $limit, 30, false, '$segment', '${UUID.randomUUID()}', " +
                "'${UUID.randomUUID()}')",
            step("VALIDATE"),
            "UPDATE customer SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
            step("APPROVE"),
            "UPDATE customer SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
        )
        return id
    }

    /** One asset line of a sale body: the asset and its unit price, cents, IVA included. */
    fun line(
        asset: UUID,
        price: Long,
    ) = """{"fixedAssetId":"$asset","unitPrice":$price}"""

    /** A sale of assets' body; [extra] is added to the header fields. */
    fun body(
        lines: List<String>,
        date: String = "2026-06-15",
        condition: String = "CREDITO",
        customer: UUID = this.customer,
        extra: String = "",
    ): String =
        """{"customerId":"$customer","saleDate":"$date","branchId":"${c.b1}","condition":"$condition",""" +
            (if (extra.isEmpty()) "" else "$extra,") + """"lines":[${lines.joinToString(",")}]}"""

    fun issueBody(
        body: String,
        by: TestClient = seller,
    ): ResultActions = by.post(SALES_PATH, body, key())

    /** A sale of [lines] (asset to price) as the seller issues it, on credit unless [extra] says otherwise. */
    fun issue(
        vararg lines: Pair<UUID, Long>,
        date: String = "2026-06-15",
        condition: String = "CREDITO",
        customer: UUID = this.customer,
        extra: String = "",
    ): ResultActions = issueBody(body(lines.map { line(it.first, it.second) }, date, condition, customer, extra))

    /** The id of a sale of [lines] issued and certified; it must succeed. */
    fun sell(
        vararg lines: Pair<UUID, Long>,
        date: String = "2026-06-15",
    ): UUID = UUID.fromString(issue(*lines, date = date).andExpect(status().isCreated).read("$.id"))

    /** UC-SAL-004: the sale voided by the other person, whose certifier cancels it at once. */
    fun voidSale(
        sale: UUID,
        reason: String = "Cliente desistió",
    ): ResultActions {
        val version = canceller.get("$SALES_PATH/$sale").andExpect(status().isOk).read("$.version")
        return canceller.post("$SALES_PATH/$sale/void", """{"reason":"$reason"}""", key() + mapOf("If-Match" to "\"$version\""))
    }

    fun query(
        sql: String,
        vararg params: Any?,
    ) = TestTenants.query(tenant, sql, *params)
}
