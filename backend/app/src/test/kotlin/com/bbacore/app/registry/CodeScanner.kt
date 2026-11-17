package com.bbacore.app.registry

import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.type.filter.AssignableTypeFilter

/** Finds every enum of every module that implements a registry interface (`ErrorCode`, `PermissionCode`). */
internal object CodeScanner {
    fun <T : Any> enumConstantsOf(type: Class<T>): List<T> {
        val provider = ClassPathScanningCandidateComponentProvider(false)
        provider.addIncludeFilter(AssignableTypeFilter(type))
        return provider
            .findCandidateComponents("com.bbacore")
            .map { Class.forName(it.beanClassName) }
            .onEach { check(it.isEnum) { "${it.name} implements ${type.simpleName} but is not an enum" } }
            .flatMap { it.enumConstants.toList() }
            .map { type.cast(it) }
    }
}
