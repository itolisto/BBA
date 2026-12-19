package com.bbacore.reporting.fin

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.datasource.ConnectionHolder
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

/**
 * The classification an account of the company's own chart names for itself (V338:Q14, ADR-0030): `account.chart_family` and
 * `account.result_section`. The result classifiers (`IncomeSection.of`, `MatrixRow.of`, `ResultsByDimension.Sections.of`,
 * `BudgetSection`, the budget's direction and family) cut by account code, as the V41 chart is laid out; an account that names its
 * own section or family is cut by that instead, and every other account exactly as before. No account of the V41 catalogue names
 * either, so a V41 company reads an empty map and every answer is what it was.
 *
 * The overrides of the company bound to the current transaction are read once per transaction (a company's own chart has a few
 * hundred accounts and names these on the result ones only) and dropped with it. Outside a transaction nothing is read, which is
 * what a read of the books does anyway: a query with no transaction sees no rows (`backend/CLAUDE.md`, "Writing an endpoint").
 *
 * The read goes through the connection the transaction already holds, so it is bound to the company like every other query of the
 * request and needs no bean (a second application context in one JVM, as the cap tests start, cannot leave it reading another pool).
 */
internal object ChartClassification {
    /** What one account names for itself: either may be null. */
    data class Own(
        val family: String?,
        val section: String?,
    )

    private val KEY = Any()

    /** The account [code]'s own classification, or null when it names none (every V41 account). */
    fun of(code: String): Own? = overrides()[code]

    /** The income-statement section the account [code] names for itself, or null. */
    fun section(code: String): IncomeSection? = of(code)?.section?.let(IncomeSection::valueOf)

    /** The account [code]'s family from its own `chart_family`, or null when it names none. */
    fun family(code: String): String? = of(code)?.family

    private fun overrides(): Map<String, Own> {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return emptyMap()
        @Suppress("UNCHECKED_CAST")
        (TransactionSynchronizationManager.getResource(KEY) as Map<String, Own>?)?.let { return it }
        val tenant = TenantContext.currentOrNull() ?: return emptyMap()
        val connection =
            TransactionSynchronizationManager
                .getResourceMap()
                .values
                .firstNotNullOfOrNull { it as? ConnectionHolder }
                ?.connection ?: return emptyMap()
        val read = read(connection, tenant)
        TransactionSynchronizationManager.bindResource(KEY, read)
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCompletion(status: Int) {
                    TransactionSynchronizationManager.unbindResourceIfPossible(KEY)
                }
            },
        )
        return read
    }

    private fun read(
        connection: java.sql.Connection,
        tenant: java.util.UUID,
    ): Map<String, Own> =
        connection
            .prepareStatement(
                "SELECT code, chart_family, result_section FROM account " +
                    "WHERE tenant_id = ? AND (chart_family IS NOT NULL OR result_section IS NOT NULL) ORDER BY code",
            ).use { st ->
                st.setObject(1, tenant)
                st.executeQuery().use { rs ->
                    buildMap {
                        while (rs.next()) put(rs.getString("code"), Own(rs.getString("chart_family"), rs.getString("result_section")))
                    }
                }
            }
}
