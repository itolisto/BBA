package com.bbacore.platform.api.security

import com.bbacore.kernel.PermissionCode
import org.springframework.stereotype.Component

/** The permissions a module declares. Each module with a `PermissionCode` enum publishes one bean of this type. */
interface PermissionCatalog {
    val permissions: List<PermissionCode>
}

/**
 * Every permission code the running backend declares. A stored code that is not here is never effective
 * (UC-AUTH-004, A2), and an endpoint cannot ask for one.
 */
@Component
class PermissionRegistry(
    catalogs: List<PermissionCatalog>,
) {
    val codes: Set<String> = catalogs.flatMap { catalog -> catalog.permissions.map { it.code } }.toSortedSet()

    fun isDeclared(code: String): Boolean = code in codes
}
