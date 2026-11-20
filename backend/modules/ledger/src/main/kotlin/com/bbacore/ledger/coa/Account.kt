package com.bbacore.ledger.coa

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/** BR-COA-005: the family is the first digit of the code. It is the drawer, not the statement classification. */
internal enum class AccountFamily(
    val digit: String,
) {
    ASSET("1"),
    LIABILITY("2"),
    EQUITY("3"),
    INCOME("4"),
    COST("5"),
    EXPENSE("6"),
}

/** A grouping account only holds sub-accounts; journal lines go to posting accounts. */
internal enum class AccountRole { GROUP, POSTING }

internal enum class AccountStatus { ACTIVE, INACTIVE }

/** BR-COA-006: an account of the official catalogue, or one the company added below it. */
internal enum class AccountOrigin { OFFICIAL, COMPANY }

/**
 * An account of the tenant's chart (table `account`; UseCase-COA.md, "Entities").
 *
 * The application creates a company's own account through [AccountRepository.insert] (UC-COA-005) and changes only the four
 * control settings, through [AccountRepository.updateSettings]; this class is therefore read-only. `level` and `family` are
 * computed by the database from the code, and `origin` is set by it.
 */
@Entity
@Table(name = "account")
internal class Account(
    @Id
    val id: UUID,
    @Column(name = "tenant_id")
    val tenantId: UUID,
    val code: String,
    val name: String,
    @Column(name = "parent_id")
    val parentId: UUID?,
    @Column(insertable = false, updatable = false)
    val level: Int,
    @Enumerated(EnumType.STRING)
    @Column(insertable = false, updatable = false)
    val family: AccountFamily,
    @Enumerated(EnumType.STRING)
    val role: AccountRole,
    @Enumerated(EnumType.STRING)
    val status: AccountStatus,
    val currency: String,
    @Enumerated(EnumType.STRING)
    @Column(insertable = false, updatable = false)
    val origin: AccountOrigin,
    val budgetable: Boolean,
    @Column(name = "require_cost_center")
    val requireCostCenter: Boolean,
    @Column(name = "require_business_line")
    val requireBusinessLine: Boolean,
    @Column(name = "require_project")
    val requireProject: Boolean,
    /** The catalogue's own note on the account (`observacion` of the V41 record); set by the seed, never by the application. */
    @Column(name = "source_note", insertable = false, updatable = false)
    val sourceNote: String?,
    @Column(name = "created_at")
    val createdAt: Instant,
    @Column(name = "created_by")
    val createdBy: UUID?,
    @Column(name = "updated_at")
    val updatedAt: Instant,
    @Column(name = "updated_by")
    val updatedBy: UUID?,
    val version: Long,
)

/** The four control settings of a posting account (BR-COA-004). */
internal data class AccountSettings(
    val budgetable: Boolean,
    val requireCostCenter: Boolean,
    val requireBusinessLine: Boolean,
    val requireProject: Boolean,
) {
    /** As the API names them, for the audit event's `before` and `after`. */
    fun asMap(): Map<String, Boolean> =
        linkedMapOf(
            "budgetable" to budgetable,
            "requireCostCenter" to requireCostCenter,
            "requireBusinessLine" to requireBusinessLine,
            "requireProject" to requireProject,
        )
}

internal fun Account.settings() = AccountSettings(budgetable, requireCostCenter, requireBusinessLine, requireProject)
