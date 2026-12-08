package com.bbacore.assets.ast

import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import java.time.LocalDate
import java.util.UUID

internal const val ASSET_READ = "fixed_asset.read"
internal const val ASSET_UPDATE = "fixed_asset.update"
internal const val ASSET_IMPORT = "fixed_asset.import"
internal val ALL = arrayOf(ASSET_READ, ASSET_UPDATE, ASSET_IMPORT)

/** The nine classes of the demo seed (`db/seeds/130_demo_fixed_asset_classes.sql`): code, name, rate, the three account codes. */
internal val CLASSES =
    listOf(
        listOf("INM", "Inmuebles", "500", "121010101", "121010185", "612010144"),
        listOf("MOB", "Mobiliario y equipo", "2000", "121010102", "121010186", "612010145"),
        listOf("COMP", "Equipo de computación", "3333", "121010103", "121010187", "612010146"),
        listOf("HERR", "Herramientas", "2500", "121010104", "121010188", "612010147"),
        listOf("LAV", "Equipo de lavandería", "2000", "121010105", "121010189", "612010148"),
        listOf("CAM", "Camiones de transporte", "2000", "121010106", "121010190", "612010149"),
        listOf("MOTO", "Motocicletas", "2000", "121010107", "121010191", "612010150"),
        listOf("VEH", "Vehículos", "2000", "121010108", "121010192", "612010151"),
        listOf("OTR", "Otros depreciables", "1000", "121010109", "121010193", "612010152"),
    )

/**
 * A company with the official chart, the nine classes (written as the owner, as the seed does: BR-AST-001), two branches (0101,
 * 0201), three cost centres (01, 03, 06), a business line (01) and an accountant holding every asset permission.
 */
internal class AssetCompany(
    signedIn: (UUID, Array<out String>) -> TestClient,
) {
    val tenant: UUID = TestTenants.create()
    val chart: Map<String, UUID> = LedgerSeed.chart(tenant)
    val b1 = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101", "ASTRA Zona 12")
    val b2 = TestDimensions.branch(tenant, TestDimensions.region(tenant, "02"), "0201", "ASTRA Xela")
    val cc01 = TestDimensions.costCenter(tenant, "01", "Administración")
    val cc03 = TestDimensions.costCenter(tenant, "03", "Operaciones")
    val cc06 = TestDimensions.costCenter(tenant, "06", "Tecnología")
    val line01 = TestDimensions.businessLine(tenant, "01", "Transporte")
    val classes: Map<String, UUID> = CLASSES.associate { it[0] to UUID.randomUUID() }
    val admin: TestClient

    private var codes = 0

    init {
        TestTenants.asOwner(tenant) { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO fixed_asset_class (id, tenant_id, code, name, rate_bp, asset_account_id, accumulated_account_id, " +
                        "expense_account_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                ).use { st ->
                    CLASSES.forEach { row ->
                        st.setObject(1, classes.getValue(row[0]))
                        st.setObject(2, tenant)
                        st.setString(3, row[0])
                        st.setString(4, row[1])
                        st.setInt(5, row[2].toInt())
                        st.setObject(6, chart.getValue(row[3]))
                        st.setObject(7, chart.getValue(row[4]))
                        st.setObject(8, chart.getValue(row[5]))
                        st.addBatch()
                    }
                    st.executeBatch()
                }
        }
        admin = signedIn(tenant, ALL)
    }

    /**
     * An opening asset written as the owner (stage 1 has no load yet), with the code `AF-2026-NNNNNN` in creation order; its id.
     * [through] is a `YYYY-MM` month or null; [start] too.
     */
    fun asset(
        classCode: String = "COMP",
        description: String = "Activo ${codes + 1}",
        acquired: LocalDate = LocalDate.of(2025, 1, 10),
        cost: Long = 1_200_000,
        accumulated: Long = 0,
        through: String? = null,
        start: String = acquired.toString().take(7),
        branch: UUID = b1,
        costCenter: UUID = cc01,
        businessLine: UUID? = null,
        rateBp: Int? = null,
        serial: String? = null,
        custodian: String? = null,
        previousCode: String? = null,
        reference: String? = null,
        createdBy: UUID? = null,
        code: String = "AF-2026-%06d".format(codes + 1),
    ): UUID {
        val id = UUID.randomUUID()
        val classId = classes.getValue(classCode)
        val row = CLASSES.first { it[0] == classCode }
        codes++
        TestTenants.asOwner(tenant) { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO fixed_asset (id, tenant_id, code, previous_code, description, serial, custodian, origin, reference, " +
                        "acquisition_date, cost, asset_account_id, class_id, rate_bp, branch_id, cost_center_id, business_line_id, " +
                        "start_month, opening_accumulated, depreciated_through, created_by) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, 'CARGA_INICIAL', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                ).use {
                    it.setObject(1, id)
                    it.setObject(2, tenant)
                    it.setString(3, code)
                    it.setString(4, previousCode)
                    it.setString(5, description)
                    it.setString(6, serial)
                    it.setString(7, custodian)
                    it.setString(8, reference)
                    it.setObject(9, acquired)
                    it.setLong(10, cost)
                    it.setObject(11, chart.getValue(row[3]))
                    it.setObject(12, classId)
                    it.setInt(13, rateBp ?: row[2].toInt())
                    it.setObject(14, branch)
                    it.setObject(15, costCenter)
                    it.setObject(16, businessLine)
                    it.setObject(17, LocalDate.parse("$start-01"))
                    it.setLong(18, accumulated)
                    it.setObject(19, through?.let { m -> LocalDate.parse("$m-01") })
                    it.setObject(20, createdBy)
                    it.executeUpdate()
                }
        }
        return id
    }

    /** The user id of [client] (who loaded an asset, UC-AST-005 E13). */
    fun idOf(client: TestClient): UUID = UUID.fromString(client.get("/api/v1/me").read("$.user.id"))

    /** Statements run as the owner with the tenant bound (fixtures: an account's required dimension, a closed month). */
    fun owner(vararg sql: String) {
        TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { st -> sql.forEach { st.execute(it) } } }
    }

    /** Requires [column] (`require_business_line`, `require_project`) on the expense account of [classCode]. */
    fun requireOnExpense(
        classCode: String,
        column: String,
    ) {
        val account = chart.getValue(CLASSES.first { it[0] == classCode }[5])
        owner("UPDATE account SET $column = true, version = version + 1 WHERE id = '$account'")
    }

    /** Closes month [month] of [year] (opened before), as the owner with the guard's triggers off, as the reporting tests do. */
    fun closeMonth(
        year: Int,
        month: Int,
    ) = owner(
        "ALTER TABLE accounting_period DISABLE TRIGGER USER",
        "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', version = version + 1 " +
            "WHERE year = $year AND month = $month",
        "ALTER TABLE accounting_period ENABLE TRIGGER USER",
    )

    /** Reopens month [month] of [year], as the owner (exempt from BR-PER-009's request). */
    fun reopenMonth(
        year: Int,
        month: Int,
    ) = owner(
        "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 " +
            "WHERE year = $year AND month = $month",
    )

    fun row(
        id: UUID,
        columns: String,
    ): Map<String, Any?> = TestTenants.query(tenant, "SELECT $columns FROM fixed_asset WHERE id = ?", id).single()
}

internal fun ResultActions.read(path: String): String = JsonPath.read<Any?>(andReturn().response.contentAsString, path).toString()

internal fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())
