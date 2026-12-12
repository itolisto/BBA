package com.bbacore.org.api

import java.util.UUID

/**
 * The company's profile as other modules read it (UC-ORG-001). Callers: `integrations`, which checks a received DTE's receiver
 * against the company's NIT (UC-INT-003 as revised, BR-INT-004; slice 17-rest), and `sales`, which snapshots the issuer and the
 * establishment on a sale at its issue (BR-INT-013; slice 23e). Each read joins the caller's transaction and tenant.
 */
interface CompanyProfile {
    /** The company's NIT in BR-SUP-007's form (the column's check), or null while the company has no profile. One statement. */
    fun nit(): String?

    /** The company as the issuer of a DTE (BR-INT-013), or null while the company has no profile. One statement. */
    fun issuer(): CompanyIssuer?

    /**
     * The FEL establishment of branch [branchId] (BR-ORG-003), or null when the branch has none or its establishment is not active.
     * One statement.
     */
    fun establishment(branchId: UUID): BranchEstablishment?
}

/** The company's data a DTE carries as its issuer (UC-ORG-001): the NIT, the legal and the trade name, the fiscal address, the DTE's email. */
data class CompanyIssuer(
    val nit: String,
    val legalName: String,
    val tradeName: String?,
    val fiscalAddress: String,
    val dteEmail: String?,
)

/** The establishment a DTE is issued from (BR-ORG-003): its SAT code (1 to 999), its name and its address. */
data class BranchEstablishment(
    val code: Int,
    val name: String,
    val address: String,
)
