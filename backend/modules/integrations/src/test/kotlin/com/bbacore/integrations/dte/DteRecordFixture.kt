package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * UC-PAY-003's body for a DTE (UC-INT-004): one GASTO line of [total] less [idp] on the expense account unless [lines] is given, and
 * the IDP when [idp] is given (slice 17-rest stage 5).
 */
@Suppress("LongParameterList")
internal fun DteCompany.recordBody(
    supplier: UUID,
    series: String,
    number: String,
    date: LocalDate,
    total: Long = 112_000,
    authorization: UUID? = null,
    vatCredit: Boolean = true,
    order: String? = null,
    lines: String? = null,
    branch: UUID = b1,
    dteType: String = "FACT",
    idp: Long? = null,
): String =
    """{"supplierId":"$supplier","dteType":"$dteType","dteSeries":"$series","dteNumber":"$number","invoiceDate":"$date",""" +
        """"branchId":"$branch","vatCredit":$vatCredit,""" + (authorization?.let { """"dteAuthorization":"$it",""" } ?: "") +
        (idp?.let { """"idp":$it,""" } ?: "") +
        (order?.let { """"purchaseOrderId":"$it",""" } ?: "") + """"lines":[""" +
        (
            lines
                ?: """{"kind":"GASTO","description":"Servicio de limpieza","accountId":"${account(
                    DteCodes.EXPENSE,
                )}","quantity":1000,"unitPrice":${total - (idp ?: 0)}}"""
        ) +
        "]}"

/** UC-INT-004: record [row] of [batch] with [body]; `If-Match` [version] (none when null) and a new key unless [key] is given. */
internal fun DteCompany.record(
    batch: String,
    row: UUID,
    body: String,
    version: Any? = rowVersion(row),
    by: TestClient = accountant,
    key: Map<String, String> = key(),
): ResultActions = by.post("$BATCHES/$batch/rows/$row/record", body, (version?.let { ifMatch(it) } ?: emptyMap()) + key)

/** UC-INT-005: record [rows] of [batch] in bulk at [branch]. */
internal fun DteCompany.bulk(
    batch: String,
    rows: List<UUID>,
    branch: UUID = b1,
    version: Any? = batchVersion(batch),
    by: TestClient = accountant,
    key: Map<String, String> = key(),
): ResultActions =
    by.post(
        "$BATCHES/$batch/record",
        """{"branchId":"$branch","rowIds":[${rows.joinToString(",") { "\"$it\"" }}]}""",
        (version?.let { ifMatch(it) } ?: emptyMap()) + key,
    )

/** The invoice a row names now, or null. */
internal fun DteCompany.invoiceOf(row: UUID): UUID? =
    query("SELECT invoice_id FROM dte_import_row WHERE id = ?", row).single()["invoice_id"] as UUID?

/** The row's stored status. */
internal fun DteCompany.storedStatus(row: UUID): String =
    query("SELECT status FROM dte_import_row WHERE id = ?", row).single()["status"] as String

/** How many invoices of the company there are, and the last number of each series taken (no number taken by a refusal). */
internal fun DteCompany.invoiceCount(): Long = (query("SELECT count(*) AS n FROM supplier_invoice").single()["n"] as Number).toLong()

internal fun DteCompany.entryCount(): Long = (query("SELECT count(*) AS n FROM journal_entry").single()["n"] as Number).toLong()

/** The `CMP` counter's last number of [year] (0 when none was taken). */
internal fun DteCompany.lastCmp(year: Int = today().year): Long =
    query("SELECT coalesce(max(last_value), 0) AS n FROM number_sequence WHERE type = 'CMP' AND year = ?", year)
        .single()["n"]
        .let { (it as Number).toLong() }

/** The suppliers whose stored balance differs from their live invoices less their posted payments (C-004); empty when none. */
internal fun DteCompany.drift(): List<Map<String, Any?>> = query("SELECT * FROM supplier_balance_drift()")

/** Blocks [supplier] (UC-SUP-008's stop, as the owner). */
internal fun DteCompany.block(supplier: UUID) = owner(blockSql(supplier))

/** The statement of [block]. */
internal fun blockSql(supplier: UUID) =
    "UPDATE supplier SET status = 'BLOQUEADO', stop_reason = 'Bloqueado en la prueba', stopped_at = now(), version = version + 1 " +
        "WHERE id = '$supplier'"

/**
 * A race with a fixed interleaving: [hold] runs in an owner transaction of the company and takes a lock (a row `FOR UPDATE`, or an
 * update); each of [requests] starts on its own thread once the previous one waits for a lock (a start latch, then `pg_locks`
 * until one more lock is not granted); then [change] runs in the holder's transaction, which commits, and each request goes on.
 * The waits come before the 5 s lock timeout of `bba_app`. Answers the requests' results in their order.
 */
internal fun DteCompany.whileHeld(
    hold: List<String>,
    change: List<String>,
    vararg requests: () -> ResultActions,
): List<ResultActions> {
    val pool = Executors.newFixedThreadPool(requests.size)
    try {
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.autoCommit = false
            connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, tenant.toString())
                it.execute()
            }
            connection.createStatement().use { st -> hold.forEach { st.execute(it) } }

            fun waiting(): Int =
                connection.createStatement().use { st ->
                    st.executeQuery("SELECT count(*) FROM pg_locks WHERE NOT granted").use { rs ->
                        rs.next()
                        rs.getInt(1)
                    }
                }
            val futures =
                requests.map { request ->
                    val before = waiting()
                    val started = CountDownLatch(1)
                    val future =
                        pool.submit<ResultActions> {
                            started.countDown()
                            request()
                        }
                    started.await()
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
                    while (waiting() <= before) {
                        check(System.nanoTime() < deadline) { "the request never waited for the held lock" }
                        Thread.sleep(10)
                    }
                    future
                }
            connection.createStatement().use { st -> change.forEach { st.execute(it) } }
            connection.commit()
            return futures.map { it.get(60, TimeUnit.SECONDS) }
        }
    } finally {
        pool.shutdownNow()
    }
}

/** Runs [actions] at once (a start latch), each on its own thread; their results in order. */
internal fun concurrently(vararg actions: () -> ResultActions): List<ResultActions> {
    val pool = Executors.newFixedThreadPool(actions.size)
    val start = CountDownLatch(1)
    try {
        val futures =
            actions.map { action ->
                pool.submit<ResultActions> {
                    start.await()
                    action()
                }
            }
        start.countDown()
        return futures.map { it.get(60, TimeUnit.SECONDS) }
    } finally {
        pool.shutdownNow()
    }
}

/** An imported batch of [rows] (bodies of [DteCompany.row]) and its row ids by position. */
internal fun DteCompany.batchOf(rows: List<String>): Pair<String, List<UUID>> {
    val batch = imported(file(rows))
    return batch to rows.indices.map { rowId(batch, it + 1) }
}

/** The row's analysis now (UC-INT-003). */
internal fun DteCompany.analysed(
    batch: String,
    position: Int,
): Map<String, Any?> = rows(batch).getValue(position)

/** A recorded invoice's JSON as UC-PAY-002 answers it. */
internal fun DteCompany.invoiceJson(id: Any): ResultActions = finance.get("/api/v1/supplier-invoices/$id").andExpect(status().isOk)

internal fun ResultActions.code(): String? = runCatching { read<String>("$.code") }.getOrNull()
