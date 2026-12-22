package com.bbacore.org.org

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.Patched
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.util.UUID

/**
 * UC-ORG-001..004: the company's profile and its FEL establishments. Plain SQL with a lock and a conditional update, as the other
 * guarded rows; the database keeps the same invariants (migration `org_company_profile`: `company_profile_guard`,
 * `fel_establishment_guard`, `branch_establishment_guard`), and this class checks them first so the answer is a code.
 */
@Service
internal class CompanyService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Profile(
        val id: UUID,
        val legalName: String,
        val tradeName: String?,
        val nit: String,
        val fiscalAddress: String,
        val dteEmail: String?,
        val vatRegime: String?,
        val isrRegime: String?,
        val version: Long,
        val updatedAt: java.time.Instant?,
        val updatedBy: UUID?,
    ) {
        fun fields(): Map<String, Any?> =
            linkedMapOf(
                LEGAL_NAME to legalName,
                TRADE_NAME to tradeName,
                NIT to nit,
                FISCAL_ADDRESS to fiscalAddress,
                DTE_EMAIL to dteEmail,
                VAT_REGIME to vatRegime,
                ISR_REGIME to isrRegime,
            )
    }

    /** UC-ORG-001: each establishment's branches only when [withBranches] (`dimension.read`). */
    @Transactional(readOnly = true)
    fun get(withBranches: Boolean): CompanyResponse = response(profile(lock = null), withBranches)

    /** UC-ORG-002; the step and flow numbers are the use case's. */
    @Transactional
    fun update(
        expectedVersion: Long,
        patch: ProfilePatch,
        session: CurrentSession,
        withBranches: Boolean,
    ): CompanyResponse {
        // Step 4: the row locked, its version checked (0 with no row).
        val current = profile(lock = "FOR UPDATE")
        val version = current?.version ?: 0
        if (version != expectedVersion) throw versionConflict(version) // E5
        if (current == null) {
            // E4: the first save brings the three required fields.
            val missing =
                listOf(LEGAL_NAME to patch.legalName, NIT to patch.nit, FISCAL_ADDRESS to patch.fiscalAddress)
                    .filter { it.second == null }
                    .map { FieldError(it.first, FieldErrorCode.REQUIRED) }
            if (missing.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = missing)
        }
        // E7: a regime already set is changed, never cleared.
        val cleared =
            listOfNotNull(
                clearedRegime(VAT_REGIME, patch.vatRegime, current?.vatRegime, VAT_REGIMES),
                clearedRegime(ISR_REGIME, patch.isrRegime, current?.isrRegime, ISR_REGIMES),
            )
        if (cleared.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = cleared)
        val before = current?.fields() ?: emptyMap()
        val after =
            linkedMapOf(
                LEGAL_NAME to (patch.legalName ?: current?.legalName),
                TRADE_NAME to (if (patch.tradeName != null) patch.tradeName.value else current?.tradeName),
                NIT to (patch.nit ?: current?.nit),
                FISCAL_ADDRESS to (patch.fiscalAddress ?: current?.fiscalAddress),
                DTE_EMAIL to (if (patch.dteEmail != null) patch.dteEmail.value else current?.dteEmail),
                VAT_REGIME to (if (patch.vatRegime != null) patch.vatRegime.value else current?.vatRegime),
                ISR_REGIME to (if (patch.isrRegime != null) patch.isrRegime.value else current?.isrRegime),
            )
        val changed = after.keys.filter { after[it] != before[it] }
        if (current != null && changed.isEmpty()) return response(current, withBranches) // A1

        // Step 5.
        val now = clock.instant().toSqlTimestamp()
        val id = current?.id ?: UuidV7.generate(clock.instant())
        if (current == null) {
            // Two first saves at once: the second waits on the unique tenant key, inserts nothing and answers the real version.
            val inserted =
                jdbc
                    .sql(
                        "INSERT INTO company_profile (id, tenant_id, legal_name, trade_name, nit, fiscal_address, dte_email, " +
                            "vat_regime, isr_regime, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, " +
                            ":legalName, :tradeName, :nit, :fiscalAddress, :dteEmail, :vatRegime, :isrRegime, :now, :user, :now, :user) " +
                            "ON CONFLICT (tenant_id) DO NOTHING",
                    ).param("id", id)
                    .param("tenant", TenantContext.require())
                    .params(after)
                    .param("now", now)
                    .param("user", session.userId)
                    .update()
            if (inserted == 0) throw versionConflict(profile(lock = null)?.version ?: 0)
        } else {
            val updated =
                jdbc
                    .sql(
                        "UPDATE company_profile SET legal_name = :legalName, trade_name = :tradeName, nit = :nit, " +
                            "fiscal_address = :fiscalAddress, dte_email = :dteEmail, vat_regime = :vatRegime, isr_regime = :isrRegime, " +
                            "updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).params(after)
                    .param("now", now)
                    .param("user", session.userId)
                    .param("tenant", TenantContext.require())
                    .param("id", id)
                    .param("version", version)
                    .update()
            check(updated == 1) { "the row was locked, so the conditional update must find it" }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "company.update",
                entityType = PROFILE_ENTITY,
                entityId = id,
                before = if (current == null) null else before.filterKeys { it in changed },
                after = after.filterKeys { it in changed },
            ),
        )
        return response(checkNotNull(profile(lock = null)), withBranches)
    }

    /** E7: `null` sent for a regime that is already set. */
    private fun clearedRegime(
        field: String,
        sent: Patched<String>?,
        stored: String?,
        allowed: List<String>,
    ): FieldError? =
        if (sent != null && sent.value == null && stored != null) {
            FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to allowed))
        } else {
            null
        }

    /** UC-ORG-003. */
    @Transactional
    fun createEstablishment(
        command: EstablishmentCommand,
        session: CurrentSession,
        withBranches: Boolean,
    ): EstablishmentResponse {
        val id = UuidV7.generate(clock.instant())
        val now = clock.instant().toSqlTimestamp()
        try {
            jdbc
                .sql(
                    "INSERT INTO fel_establishment (id, tenant_id, code, name, address, department, created_at, created_by, " +
                        "updated_at, updated_by) VALUES (:id, :tenant, :code, :name, :address, :department, :now, :user, :now, :user)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("code", command.code)
                .param("name", command.name)
                .param("address", command.address)
                .param("department", command.department)
                .param("now", now)
                .param("user", session.userId)
                .update()
        } catch (_: DuplicateKeyException) {
            throw ApiException(OrgErrorCode.ORG_ESTABLISHMENT_CODE_TAKEN, mapOf("code" to command.code)) // E3
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "establishment.create",
                entityType = ESTABLISHMENT_ENTITY,
                entityId = id,
                after = mapOf("code" to command.code, NAME to command.name, ADDRESS to command.address, DEPARTMENT to command.department),
            ),
        )
        return establishments(id, withBranches).single()
    }

    /** UC-ORG-004. */
    @Transactional
    fun updateEstablishment(
        id: UUID,
        expectedVersion: Long,
        patch: EstablishmentPatch,
        session: CurrentSession,
        withBranches: Boolean,
    ): EstablishmentResponse {
        // Step 4: locked as a deactivation's guard locks it, so a branch's change to it waits (BR-ORG-003).
        val current =
            jdbc
                .sql("$ESTABLISHMENT_SELECT WHERE e.tenant_id = :tenant AND e.id = :id FOR NO KEY UPDATE")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query { row, _ -> row.toEstablishment(null) }
                .optional()
                .orElse(null) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E5
        if (current.version != expectedVersion) throw versionConflict(current.version) // E4
        val before =
            mapOf(NAME to current.name, ADDRESS to current.address, DEPARTMENT to current.department, ACTIVE to current.active)
        val after =
            mapOf(
                NAME to (patch.name ?: current.name),
                ADDRESS to (patch.address ?: current.address),
                DEPARTMENT to (if (patch.department != null) patch.department.value else current.department),
                ACTIVE to (patch.active ?: current.active),
            )
        val changed = after.keys.filter { after[it] != before[it] }
        if (changed.isEmpty()) return establishments(id, withBranches).single() // A1
        if (current.active && after[ACTIVE] == false) {
            // E3: counted under the lock, so a branch's change to this establishment has committed or waits.
            val branches =
                jdbc
                    .sql("SELECT count(*) FROM branch WHERE tenant_id = :tenant AND establishment_id = :id AND active")
                    .param("tenant", TenantContext.require())
                    .param("id", id)
                    .query(Long::class.java)
                    .single()
            if (branches > 0) throw ApiException(OrgErrorCode.ORG_ESTABLISHMENT_IN_USE, mapOf("branches" to branches))
        }
        val updated =
            jdbc
                .sql(
                    "UPDATE fel_establishment SET name = :name, address = :address, department = :department, active = :active, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(after)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the row was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "establishment.update",
                entityType = ESTABLISHMENT_ENTITY,
                entityId = id,
                before = mapOf("code" to current.code) + before.filterKeys { it in changed },
                after = mapOf("code" to current.code) + after.filterKeys { it in changed },
            ),
        )
        return establishments(id, withBranches).single()
    }

    // ---- reads ---------------------------------------------------------------------------------------------------

    private fun response(
        profile: Profile?,
        withBranches: Boolean,
    ) = CompanyResponse(
        legalName = profile?.legalName,
        tradeName = profile?.tradeName,
        nit = profile?.nit,
        fiscalAddress = profile?.fiscalAddress,
        dteEmail = profile?.dteEmail,
        vatRegime = profile?.vatRegime,
        isrRegime = profile?.isrRegime,
        version = profile?.version ?: 0,
        updatedAt = profile?.updatedAt,
        updatedBy = profile?.updatedBy,
        establishments = establishments(null, withBranches),
    )

    private fun profile(
        /** `FOR UPDATE`, a constant of this class; null reads without a lock. */
        lock: String?,
    ): Profile? =
        jdbc
            .sql(
                "SELECT id, legal_name, trade_name, nit, fiscal_address, dte_email, vat_regime, isr_regime, version, " +
                    "updated_at, updated_by " +
                    "FROM company_profile WHERE tenant_id = :tenant" + (lock?.let { " $it" } ?: ""),
            ).param("tenant", TenantContext.require())
            .query { row, _ ->
                Profile(
                    id = row.getObject("id", UUID::class.java),
                    legalName = row.getString("legal_name"),
                    tradeName = row.getString("trade_name"),
                    nit = row.getString("nit"),
                    fiscalAddress = row.getString("fiscal_address"),
                    dteEmail = row.getString("dte_email"),
                    vatRegime = row.getString("vat_regime"),
                    isrRegime = row.getString("isr_regime"),
                    version = row.getLong("version"),
                    updatedAt = row.instantOrNull("updated_at"),
                    updatedBy = row.getObject("updated_by", UUID::class.java),
                )
            }.optional()
            .orElse(null)

    /** The company's establishments by code ([only] one of them), with their branches by code when [withBranches]. */
    private fun establishments(
        only: UUID?,
        withBranches: Boolean,
    ): List<EstablishmentResponse> {
        val branches =
            if (withBranches) {
                jdbc
                    .sql(
                        "SELECT establishment_id, id, code, name, active FROM branch WHERE tenant_id = :tenant " +
                            "AND establishment_id IS NOT NULL" + (if (only != null) " AND establishment_id = :only" else "") +
                            " ORDER BY code, id",
                    ).param("tenant", TenantContext.require())
                    .param("only", only)
                    .query { row, _ ->
                        row.getObject("establishment_id", UUID::class.java) to
                            EstablishmentBranch(
                                id = row.getObject("id", UUID::class.java),
                                code = row.getString("code"),
                                name = row.getString("name"),
                                active = row.getBoolean("active"),
                            )
                    }.list()
                    .groupBy({ it.first }, { it.second })
            } else {
                null
            }
        return jdbc
            .sql(
                "$ESTABLISHMENT_SELECT WHERE e.tenant_id = :tenant" + (if (only != null) " AND e.id = :only" else "") +
                    " ORDER BY e.code, e.id",
            ).param("tenant", TenantContext.require())
            .param("only", only)
            .query { row, _ -> row.toEstablishment(branches) }
            .list()
    }

    private fun ResultSet.toEstablishment(branches: Map<UUID, List<EstablishmentBranch>>?): EstablishmentResponse {
        val id = getObject("id", UUID::class.java)
        return EstablishmentResponse(
            id = id,
            code = getInt("code"),
            name = getString("name"),
            address = getString("address"),
            department = getString("department"),
            active = getBoolean("active"),
            version = getLong("version"),
            createdAt = instant("created_at"),
            createdBy = getObject("created_by", UUID::class.java),
            updatedAt = instant("updated_at"),
            updatedBy = getObject("updated_by", UUID::class.java),
            branches = branches?.let { it[id] ?: emptyList() },
        )
    }

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    companion object {
        const val PROFILE_ENTITY = "company_profile"
        const val ESTABLISHMENT_ENTITY = "fel_establishment"
        const val LEGAL_NAME = "legalName"
        const val TRADE_NAME = "tradeName"
        const val NIT = "nit"
        const val FISCAL_ADDRESS = "fiscalAddress"
        const val DTE_EMAIL = "dteEmail"
        const val VAT_REGIME = "vatRegime"
        const val ISR_REGIME = "isrRegime"

        /** BR-ORG-006: the supplier's regime names that apply to a company (BR-SUP-008) plus `EXENTO`; `ISR` has its own three. */
        val VAT_REGIMES = listOf("GENERAL_12", "PEQUENO", "EXENTO")
        val ISR_REGIMES = listOf("UTILIDADES", "OPCIONAL_SIMPLIFICADO", "EXENTO")
        const val NAME = "name"
        const val ADDRESS = "address"
        const val DEPARTMENT = "department"
        const val ACTIVE = "active"
        private const val ESTABLISHMENT_SELECT =
            "SELECT e.id, e.code, e.name, e.address, e.department, e.active, e.version, e.created_at, e.created_by, " +
                "e.updated_at, e.updated_by FROM fel_establishment e"
    }
}
