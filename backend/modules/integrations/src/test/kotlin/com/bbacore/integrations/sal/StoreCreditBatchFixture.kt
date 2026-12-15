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

    /** The test's own way to leave a sale without slice 20f's default plan (a table that is never deleted from), as the owner role. */
    internal fun SalesCompany.withoutPayrollPlans(vararg sales: String) {
        if (sales.isEmpty()) return
        owner(
            "ALTER TABLE sale_payroll_plan DISABLE TRIGGER USER",
            "DELETE FROM sale_payroll_plan WHERE sale_id IN (${sales.joinToString(",") { "'$it'" }})",
            "ALTER TABLE sale_payroll_plan ENABLE TRIGGER USER",
        )
    }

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

    internal fun SalesCompany.matrixInForce(): String {
        val preparer = signedIn(tenant, "store_credit.read", "store_credit_matrix.prepare")
        val approver = signedIn(tenant, "store_credit.read", "store_credit_matrix.approve")
        val path = "/api/v1/store-credit-matrices"
        val id = preparer.post(path, null, key()).andExpect(status().isCreated).read<String>("$.id")

        fun version() = query("SELECT version FROM store_credit_matrix WHERE id = ?::uuid", id).single()["version"]!!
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

    /**
     * Two associates' sales. Until slice A3 every SOCIO credit sale also gets slice 20f's payroll plan (UC-SAL-003 A17), which keeps it
     * out of the batch (BR-SAL-048): [payroll] names the sale that keeps it, the others lose it, as the owner role.
     */
    internal inner class Fixture(
        val c: SalesCompany,
        payroll: Int = 0,
    ) {
        val one: UUID
        val two: UUID
        val saleOne: String
        val saleTwo: String

        init {
            c.rates(socio = 0)
            c.matrixInForce()
            val abClass = c.klass("AB")
            val ab = c.item(100_000, abClass)
            val smallAb = c.item(20_000, abClass)
            val so = c.item(40_000, c.klass("SO"))
            one = c.associate("DEMO-T001")
            two = c.associate("DEMO-T002")
            saleOne = c.sold(one, c.line(ab), c.line(so))
            saleTwo = c.sold(two, c.line(smallAb))
            c.withoutPayrollPlans(*listOfNotNull(saleOne.takeIf { payroll != 1 }, saleTwo.takeIf { payroll != 2 }).toTypedArray())
            // The sales' first instalments fall due in the next month: the clock moves there, so "the current month" is the batch's.
            moveToMidMonth(1)
        }
    }
}
