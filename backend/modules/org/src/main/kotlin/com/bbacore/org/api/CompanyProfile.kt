package com.bbacore.org.api

/**
 * The company's profile as other modules read it (UC-ORG-001). First caller: `integrations`, which checks a received DTE's receiver
 * against the company's NIT (UC-INT-003 as revised, BR-INT-004; slice 17-rest). It joins the caller's transaction and tenant.
 */
interface CompanyProfile {
    /** The company's NIT in BR-SUP-007's form (the column's check), or null while the company has no profile. One statement. */
    fun nit(): String?
}
