package com.bbacore.auth

import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: PERMISSIONS.md, "AUTH". [AuthPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class AuthPermission(
    override val code: String,
) : PermissionCode {
    PROFILE_READ(AuthPermissions.PROFILE_READ),
    PROFILE_UPDATE(AuthPermissions.PROFILE_UPDATE),
    USER_CREATE(AuthPermissions.USER_CREATE),
    USER_READ(AuthPermissions.USER_READ),
    USER_UPDATE(AuthPermissions.USER_UPDATE),
}

internal object AuthPermissions {
    const val PROFILE_READ = "profile.read"
    const val PROFILE_UPDATE = "profile.update"
    const val USER_CREATE = "user.create"
    const val USER_READ = "user.read"
    const val USER_UPDATE = "user.update"
}

@Component
internal class AuthPermissionCatalog : PermissionCatalog {
    override val permissions = AuthPermission.entries
}
