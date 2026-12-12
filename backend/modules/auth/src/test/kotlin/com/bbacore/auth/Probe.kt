package com.bbacore.auth

import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.jobs.JobContext
import com.bbacore.platform.api.jobs.JobHandler
import com.bbacore.platform.api.jobs.Jobs
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.PermissionCatalog
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.testsupport.TestTenants
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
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

    // The codes whose needs `NeededPermissions` enforces (BR-AUTH-012), declared here because `auth` cannot see their modules.
    RECEIPT_CREATE("receipt.create"),
    RECEIPT_READ("receipt.read"),
    SALE_READ("sale.read"),
    PO_APPROVE("purchase_order.approve"),
    PO_APPROVE_UNLIMITED("purchase_order.approve_unlimited"),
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

/** The test handler of the jobs' tests (UC-ORG-008, ADR-0026): reports progress, then answers or fails as [fail] says. */
@Component
class ProbeJobHandler : JobHandler {
    override val type = "PROBE_JOB"

    override fun run(context: JobContext): Map<String, Any?> {
        if (stealLease) {
            // Another worker took the job over: the attempt number went up under this one.
            TestTenants.asOwner(context.tenant) { c ->
                c.createStatement().use {
                    it.executeUpdate("UPDATE job SET attempts = attempts + 1, version = version + 1 WHERE id = '${context.jobId}'")
                }
            }
        }
        context.progress(1, 2)
        if (fail) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND, mapOf("probe" to true))
        return mapOf("attempt" to context.attempt, "createdBy" to context.createdBy.toString())
    }

    companion object {
        @Volatile var fail = false

        @Volatile var stealLease = false
    }
}

@RestController
class ProbeJobController(
    private val jobs: Jobs,
) {
    @RequiresPermission("probe.write")
    @PostMapping("/api/v1/probe/job")
    @Transactional
    fun enqueue(session: CurrentSession) = mapOf("id" to jobs.enqueue("PROBE_JOB", session.userId).toString())
}
