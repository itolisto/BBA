package com.bbacore.auth

import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import com.bbacore.platform.api.security.RequiresPermission
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

/**
 * `auth` has no endpoint that needs a permission, and its tests cannot see the modules above it. These two
 * endpoints stand in for "a permission-checked endpoint", and their codes are the whole permission registry
 * of this module's tests.
 */
enum class ProbePermission(
    override val code: String,
) : PermissionCode {
    PROBE_READ("probe.read"),
    PROBE_WRITE("probe.write"),
}

@Component
class ProbePermissionCatalog : PermissionCatalog {
    override val permissions = ProbePermission.entries
}

@RestController
class ProbeController {
    @RequiresPermission("probe.read")
    @GetMapping("/api/v1/probe")
    fun read() = mapOf("ok" to true)

    @RequiresPermission("probe.write")
    @PostMapping("/api/v1/probe")
    fun write() = mapOf("ok" to true)
}
