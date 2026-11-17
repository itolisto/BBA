package com.bbacore.app.architecture

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.container.KoScope
import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import com.lemonappdev.konsist.api.provider.modifier.KoVisibilityModifierProvider
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What a module shows to the others (backend/CLAUDE.md, "Modules"; ADR-0013):
 * its `api` package is public, everything else is `internal`, so importing another module's entity or
 * repository does not compile. Also: `kernel` stays pure Kotlin and `app` holds no feature code.
 */
class ModuleEncapsulationTest {
    private val basePackage = "com.bbacore"

    // kernel is shared vocabulary and test-support is a test library: both are public on purpose.
    private val wholeModulePublic = setOf("kernel", "test-support")

    private fun productionScope(module: String): KoScope =
        if (module == "app") {
            Konsist.scopeFromDirectory("app/src/main/kotlin")
        } else {
            Konsist.scopeFromDirectory("modules/$module/src/main/kotlin")
        }

    private fun packageOf(module: String) = "$basePackage.${module.replace("-", "")}"

    private fun KoFileDeclaration.packageName(): String = packagee?.name ?: ""

    private fun KoVisibilityModifierProvider.isHidden(): Boolean = hasInternalModifier || hasPrivateModifier

    private fun sourceModules() = ModuleTable.modules.filter { java.io.File(sourceDir(it)).exists() }

    private fun sourceDir(module: String) = if (module == "app") "app/src/main/kotlin" else "modules/$module/src/main/kotlin"

    @Test
    fun `modules hold Kotlin sources only`() {
        // These checks read Kotlin. A Java class would be public to every module and invisible here.
        val wrong =
            ModuleTable.modules
                .map { if (it == "app") "app/src/main/java" else "modules/$it/src/main/java" }
                .filter { java.io.File(it).exists() }
        assertTrue(wrong.isEmpty(), "Java source directories are not allowed: $wrong")
    }

    @Test
    fun `every file is in the package of its module`() {
        val wrong =
            sourceModules().flatMap { module ->
                val expected = packageOf(module)
                productionScope(module)
                    .files
                    .filterNot { it.packageName() == expected || it.packageName().startsWith("$expected.") }
                    .map { "${it.path} is in package '${it.packageName()}', expected $expected" }
            }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test
    fun `declarations outside the api package are internal or private`() {
        val wrong =
            sourceModules()
                .filterNot { it in wholeModulePublic || it == "app" }
                .flatMap { module ->
                    val apiPackage = "${packageOf(module)}.api"
                    productionScope(module)
                        .files
                        .filterNot { it.packageName() == apiPackage || it.packageName().startsWith("$apiPackage.") }
                        .flatMap { file ->
                            // name to "is hidden from other modules", for every top-level declaration
                            val topLevel =
                                file.classes(includeNested = false, includeLocal = false).map { it.name to it.isHidden() } +
                                    file.interfaces(includeNested = false).map { it.name to it.isHidden() } +
                                    file.objects(includeNested = false).map { it.name to it.isHidden() } +
                                    file.functions(includeNested = false, includeLocal = false).map { it.name to it.isHidden() } +
                                    file.properties(includeNested = false).map { it.name to it.isHidden() } +
                                    file.typeAliases.map { it.name to it.isHidden() }
                            topLevel
                                .filterNot { (_, hidden) -> hidden }
                                .map { (name, _) -> "${file.path}: '$name' is public outside $apiPackage" }
                        }
                }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test
    fun `kernel is pure Kotlin`() {
        val forbidden = listOf("org.springframework", "jakarta.", "javax.persistence", "org.hibernate", "$basePackage.")
        val wrong =
            productionScope("kernel")
                .files
                .flatMap { file ->
                    file.imports
                        .map { it.name }
                        .filter { name -> forbidden.any { name.startsWith(it) } && !name.startsWith("$basePackage.kernel") }
                        .map { "${file.path} imports $it" }
                }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test
    fun `app holds no feature code`() {
        val featureAnnotations = setOf("RestController", "Controller", "Service", "Repository", "Entity", "Component")
        val wrong =
            productionScope("app")
                .classes()
                .filter { declaration -> declaration.annotations.any { it.name in featureAnnotations } }
                .map { "${it.path}: '${it.name}' is feature code in app" }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }
}
