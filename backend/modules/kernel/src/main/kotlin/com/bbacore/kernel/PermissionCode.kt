package com.bbacore.kernel

/**
 * A permission `<resource>.<action>` (PERMISSIONS.md).
 *
 * Each module declares its own enum that implements this interface. The registry test in `app` compares every
 * implementation with PERMISSIONS.md.
 */
interface PermissionCode {
    val code: String
}
