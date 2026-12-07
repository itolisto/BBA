package com.bbacore.app.registry

import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.SubjectType
import com.bbacore.kernel.PermissionCode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.type.filter.AssignableTypeFilter

/**
 * UC-APR-001, "Drift": the plans the modules declare against the engine's subject types. A new `SubjectType` fails here until its
 * module declares its plan; a plan's tier whose number of steps the database would not give a round of its type fails too, and so
 * does a permission no module declares. The declarations take no constructor argument, so they are built here without Spring.
 */
class ApprovalPlanRegistryTest {
    private val plans =
        ClassPathScanningCandidateComponentProvider(false)
            .apply { addIncludeFilter(AssignableTypeFilter(ApprovalPlans::class.java)) }
            .findCandidateComponents("com.bbacore")
            .map {
                Class
                    .forName(it.beanClassName)
                    .getDeclaredConstructor()
                    .also { c -> c.isAccessible = true }
                    .newInstance()
            }.map { it as ApprovalPlans }
            .flatMap { it.plans() }

    @Test
    fun `TC-APR-001-04 every subject type is declared once, with the engine's step counts and declared permissions`() {
        assertEquals(SubjectType.entries.toSet(), plans.map { it.subjectType }.toSet(), "subject types without a plan")
        assertEquals(SubjectType.entries.size, plans.size, "a subject type declared twice: ${plans.map { it.subjectType }}")

        val declared = CodeScanner.enumConstantsOf(PermissionCode::class.java).map { it.code }.toSet()
        for (plan in plans) {
            val type = plan.subjectType
            assertTrue(plan.tiers.isNotEmpty(), "$type: no tier")
            assertEquals(null, plan.tiers.last().upTo, "$type: the last tier must be unbounded")
            val bounds = plan.tiers.dropLast(1).map { checkNotNull(it.upTo) { "$type: only the last tier is unbounded" } }
            assertEquals(bounds.sorted().distinct(), bounds, "$type: tiers by their bound, ascending")
            plan.tiers.forEach { tier ->
                assertTrue(tier.steps.size in type.stepCounts, "$type: ${tier.steps.size} steps, the engine runs ${type.stepCounts}")
                assertEquals(
                    "APPROVE",
                    tier.steps
                        .last()
                        .kind.name,
                    "$type: a tier ends in an approval",
                )
            }
            val named = plan.submitPermissions + plan.tiers.flatMap { tier -> tier.steps.flatMap { it.permissions } }
            assertTrue(plan.submitPermissions.isNotEmpty(), "$type: nobody submits")
            assertTrue(declared.containsAll(named), "$type names undeclared permissions: ${named - declared}")
            assertTrue(plan.rules.all { Regex("^BR-[A-Z]+-\\d{3}$").matches(it) }, "$type: rules ${plan.rules}")
        }
    }
}
