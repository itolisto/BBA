package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestClient
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * The shared fixture of the store-credit batch tests (V270 build, track T-AR slice A2): two invented associates (`DEMO-T001`,
 * `DEMO-T002`) with credit sales, the clock moved into the month after the sales, and the people who prepare and apply a batch.
 */
abstract class StoreCreditBatchFixture : SaleTestBase() {
    protected val batches = "/api/v1/store-credit-batches"

    /** Moves the clock to the 15th at noon, [monthsAhead] months after the clock's month (never a month skipped near its end). */
    internal fun moveToMidMonth(monthsAhead: Long) {
        val target = today(clock).withDayOfMonth(1).plusMonths(monthsAhead).plusDays(14)
        clock.setTo(target.atTime(12, 0).atZone(java.time.ZoneId.of("America/Guatemala")).toInstant())
    }

    internal fun SalesCompany.klass(code: String): UUID {
        val id = UUID.randomUUID()
        owner(
            "INSERT INTO item_class (id, tenant_id, code, name, level, path) VALUES ('$id', '$tenant', '$code', 'Clase $code', 1, '$code')",
        )
        return id
    }

    internal fun SalesCompany.item(
        price: Long,
        klass: UUID,
    ): UUID {
        val id = product("SERVICIO", price)
        owner("UPDATE product SET class_id = '$klass', version = version + 1 WHERE id = '$id'")
        return id
    }

    internal fun SalesCompany.matrixInForce(ranges: String? = null): String {
        val preparer = signedIn(tenant, "store_credit.read", "store_credit_matrix.prepare")
        val approver = signedIn(tenant, "store_credit.read", "store_credit_matrix.approve")
        val path = "/api/v1/store-credit-matrices"
        val id = preparer.post(path, null, key()).andExpect(status().isCreated).read<String>("$.id")

        fun version() = query("SELECT version FROM store_credit_matrix WHERE id = ?::uuid", id).single()["version"]!!
        if (ranges != null) preparer.put("$path/$id/ranges", ranges, "\"${version()}\"").andExpect(status().isOk)
        preparer.post("$path/$id/submit", null, ifMatch(version())).andExpect(status().isOk)
        approver.post("$path/$id/approve", null, ifMatch(version())).andExpect(status().isOk)
        return id
    }

    internal fun SalesCompany.associate(sap: String): UUID =
        customer(associate = true).also { owner("UPDATE customer SET employee_code = '$sap', version = version + 1 WHERE id = '$it'") }

    /** An invoice of an associate dated today, one line per [lines]; its first instalments fall due in the next month. */
    internal fun SalesCompany.sold(
        customer: UUID,
        vararg lines: String,
    ): String = issued(body(lines.toList(), customer = customer))

    /** A company with the periods of this year and the next, since the clock is moved into the month after the sales. */
    internal fun twoYears(): SalesCompany {
        val year = today(clock).year
        return company(years = listOf(year, year + 1))
    }

    internal fun SalesCompany.preparer() = signedIn(tenant, "store_credit.read", "store_credit.prepare", "sale.read")

    internal fun SalesCompany.applier() = signedIn(tenant, "store_credit.read", "store_credit.post", "bank.read", "sale.read")

    internal fun SalesCompany.month(): String = YearMonth.from(today()).toString()

    internal fun SalesCompany.emit(by: TestClient = preparer()): String =
        by.post(batches, """{"month":"${month()}"}""", key()).andExpect(status().isCreated).read("$.id")

    internal fun SalesCompany.batchVersion(batch: String): Long =
        query("SELECT version FROM store_credit_batch WHERE id = ?::uuid", batch).single()["version"].long()

    internal fun rows(vararg row: Triple<String, Long, Long>) =
        """{"rows":[${row.joinToString(",") { """{"sap":"${it.first}","groceries":${it.second},"souvenirs":${it.third}}""" }}]}"""

    internal fun SalesCompany.load(
        batch: String,
        body: String,
        by: TestClient = preparer(),
        version: Long = batchVersion(batch),
    ) = by.put("$batches/$batch/return", body, "\"$version\"")

    internal fun SalesCompany.apply(
        batch: String,
        received: Long,
        by: TestClient = applier(),
        date: LocalDate = today(),
        reference: String = "RRHH-${(100_000..999_999).random()}",
        bank: UUID = this.bank,
        version: Long = batchVersion(batch),
    ) = by.post(
        "$batches/$batch/apply",
        """{"reference":"$reference","payDate":"$date","bankAccountId":"$bank","received":$received}""",
        key() + ifMatch(version),
    )

    internal fun Any?.long(): Long = (this as Number).toLong()

    /** The plan's version of a sale: the `If-Match` of UC-SAL-057. */
    internal fun SalesCompany.planVersion(sale: String): Long =
        query("SELECT version FROM sale_store_credit WHERE sale_id = ?::uuid", sale).single()["version"].long()

    /** An ordinary receipt (UC-SAL-009) of [amount] on [sale]: money outside the batch (BR-SAL-047). */
    internal fun SalesCompany.ordinaryReceipt(
        sale: String,
        customer: UUID,
        amount: Long,
    ) {
        val d = desk(this)
        d.record(d.body(listOf(sale to amount), customer = customer, form = "TRANSFERENCIA", bank = bank)).andExpect(status().isCreated)
    }

    /** UC-SAL-057 on [sale]: [body] with the plan's version unless [version] is given. */
    internal fun SalesCompany.reconcile(
        sale: String,
        body: String,
        by: TestClient = preparer(),
        version: Long = planVersion(sale),
    ) = by.post("/api/v1/sales/$sale/store-credit/reconcile", body, ifMatch(version))

    /** The body of an `OUTSIDE_PAYMENT` reconciliation. */
    internal fun outsideBody(
        groceries: Long,
        souvenirs: Long,
        reason: String = "Pagó en caja",
    ) = """{"kind":"OUTSIDE_PAYMENT","groceriesOutside":$groceries,"souvenirsOutside":$souvenirs,"reason":"$reason"}"""

    /** UC-SAL-050 for [month] (the current one by default) as [by]. */
    internal fun SalesCompany.preview(
        month: String = month(),
        by: TestClient = preparer(),
    ) = by.get("$batches/preview", "month" to month)

    /** The return and the application of [batch] as the fixture's two associates sent it: everything returned. */
    internal fun SalesCompany.settle(batch: String) {
        load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        apply(batch, 130_000).andExpect(status().isOk)
    }

    /**
     * Two associates' sales, each with its store-credit plan (UC-SAL-003, BR-SAL-046).
     */
    internal inner class Fixture(
        val c: SalesCompany,
        /** More sales of the same month, made before the clock moves (the members of the fixture are set by then). */
        extra: (Fixture) -> Unit = {},
    ) {
        val one: UUID
        val two: UUID
        val saleOne: String
        val saleTwo: String

        /** Abarrotes of Q1,000.00, Abarrotes of Q200.00 and Souvenirs of Q400.00 (the matrix's first range: 4 instalments). */
        val ab: UUID
        val smallAb: UUID
        val so: UUID

        /** The class of the Souvenirs item, for more items of it. */
        val soClass: UUID

        init {
            c.rates(socio = 0)
            c.matrixInForce()
            val abClass = c.klass("AB")
            soClass = c.klass("SO")
            ab = c.item(100_000, abClass)
            smallAb = c.item(20_000, abClass)
            so = c.item(40_000, soClass)
            one = c.associate("DEMO-T001")
            two = c.associate("DEMO-T002")
            saleOne = c.sold(one, c.line(ab), c.line(so))
            saleTwo = c.sold(two, c.line(smallAb))
            extra(this)
            // The sales' first instalments fall due in the next month: the clock moves there, so "the current month" is the batch's.
            moveToMidMonth(1)
        }
    }
}
