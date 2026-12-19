package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.jdbc.datasource.DelegatingDataSource
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.sql.Connection
import java.util.UUID
import javax.sql.DataSource

/**
 * TC-INT-003-10: the analysis of a full batch is bounded. The statements a read of a batch runs are counted on the test's thread
 * through a counting data source (this class's own application context): a batch of 2 000 rows over 300 suppliers, 90 cost centres,
 * ten debit accounts and 60 issue dates runs exactly as many statements as one of 20 rows over 10 suppliers, 3 cost centres, two
 * accounts and 3 dates, each with the same kinds of lookup (authorisations, own accounts, open orders). Its time goes to
 * `build/dte-bounded-read.txt`.
 */
@Import(DteBoundedReadApiTest.Counting::class)
class DteBoundedReadApiTest : DteTestBase() {
    @TestConfiguration
    class Counting {
        companion object {
            @Bean
            @JvmStatic
            fun countingDataSource(): BeanPostProcessor =
                object : BeanPostProcessor {
                    override fun postProcessAfterInitialization(
                        bean: Any,
                        beanName: String,
                    ): Any = if (bean is DataSource && bean !is CountingDataSource) CountingDataSource(bean) else bean
                }
        }
    }

    /** Counts the statements prepared on a connection while [counting] is on for the thread. */
    class CountingDataSource(
        target: DataSource,
    ) : DelegatingDataSource(target) {
        override fun getConnection(): Connection = counted(super.getConnection())

        override fun getConnection(
            username: String,
            password: String,
        ): Connection = counted(super.getConnection(username, password))

        private fun counted(connection: Connection): Connection =
            Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Connection::class.java)) { _, method, args ->
                if (method.name in STATEMENTS && counting.get()) statements.set(statements.get() + 1)
                try {
                    method.invoke(connection, *(args ?: emptyArray()))
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
            } as Connection

        companion object {
            val STATEMENTS = setOf("prepareStatement", "createStatement", "prepareCall")
            val counting: ThreadLocal<Boolean> = ThreadLocal.withInitial { false }
            val statements: ThreadLocal<Int> = ThreadLocal.withInitial { 0 }
        }
    }

    private class Measure(
        val statements: Int,
        val millis: Double,
        val rows: Int,
    )

    private fun read(
        c: DteCompany,
        batch: String,
    ): Measure {
        c.batch(batch).andExpect(status().isOk) // warm
        CountingDataSource.statements.set(0)
        CountingDataSource.counting.set(true)
        val start = System.nanoTime()
        val answer =
            try {
                c.batch(batch).andExpect(status().isOk)
            } finally {
                CountingDataSource.counting.set(false)
            }
        val millis = (System.nanoTime() - start) / 1e6
        return Measure(CountingDataSource.statements.get(), millis, answer.read<Number>("$.rows.page.total").toInt())
    }

    /** A batch of [rows] rows over [suppliers] suppliers with every kind of lookup the analysis makes. */
    private fun batch(
        c: DteCompany,
        rows: Int,
        suppliers: Int,
        costCenters: Int,
        accounts: List<String>,
        dates: Int,
    ): String {
        // Two-digit codes other than the company's own "11".
        val centers =
            (0..99)
                .map {
                    "%02d".format(
                        it,
                    )
                }.filter { it != "11" }
                .take(costCenters)
                .map { TestDimensions.costCenter(c.tenant, it) }
        val ids =
            (0 until suppliers).map { i ->
                c.supplier(
                    debit = accounts[i % accounts.size],
                    costCenter = centers[i % centers.size],
                    payables = if (i % 7 == 0) DteCodes.SUPPLIERS_SIBLING else null,
                    vat = if (i % 11 == 0) DteCodes.VAT_CREDIT else null,
                )
            }
        c.approvedOrder(ids.first(), 112_000)
        val nits = ids.map { c.nitOf(it) }
        val today = c.today()
        val body =
            c.file(
                (0 until rows).map { i ->
                    c.row(
                        nits[i % nits.size],
                        total = 100_000L + i,
                        vat = if (i % 3 == 0) null else 12_000,
                        authorization = if (i % 4 == 0) UUID.randomUUID() else null,
                        date = today.minusDays((1 + i % dates).toLong()),
                    )
                },
            )
        return c.imported(body)
    }

    @Test
    fun `TC-INT-003-10 the analysis of a full batch is bounded`() {
        val small = company()
        val smallBatch =
            batch(small, rows = 20, suppliers = 10, costCenters = 3, accounts = listOf(DteCodes.EXPENSE, DteCodes.OTHER_EXPENSE), dates = 3)
        val large = company()
        val accounts = (20..29).map { "6120101$it" }
        val largeBatch = batch(large, rows = 2_000, suppliers = 300, costCenters = 90, accounts = accounts, dates = 60)

        val few = read(small, smallBatch)
        val many = read(large, largeBatch)
        assertEquals(20, few.rows)
        assertEquals(2_000, many.rows)
        assertEquals(few.statements, many.statements, "the statements of a read do not grow with the rows, suppliers, accounts or dates")
        assertTrue(many.statements <= 30, "a handful of statements: ${many.statements}")
        File("build/dte-bounded-read.txt").apply { parentFile.mkdirs() }.writeText(
            "TC-INT-003-10 (UC-INT-003, increment 10b stage 1)\n" +
                "20 rows, 10 suppliers: ${few.statements} statements, ${"%.1f".format(few.millis)} ms\n" +
                "2000 rows, 300 suppliers, 90 cost centres, ${accounts.size} debit accounts, 60 dates: ${many.statements} statements, " +
                "${"%.1f".format(many.millis)} ms\n",
        )
    }
}
