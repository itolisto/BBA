plugins {
    id("kotlin-conventions")
    id("spring-conventions")
    id("test-conventions")
    id("org.springframework.boot")
}

val libs = the<VersionCatalogsExtension>().named("libs")

// The boot jar: every module except test-support. No feature code lives here (backend/CLAUDE.md, "Modules").
dependencies {
    implementation(project(":modules:kernel"))
    implementation(project(":modules:platform"))
    implementation(project(":modules:audit"))
    implementation(project(":modules:auth"))
    implementation(project(":modules:org"))
    implementation(project(":modules:tax"))
    implementation(project(":modules:numbering"))
    implementation(project(":modules:approval"))
    implementation(project(":modules:ledger"))
    implementation(project(":modules:partners"))
    implementation(project(":modules:inventory"))
    implementation(project(":modules:treasury"))
    implementation(project(":modules:payroll"))
    implementation(project(":modules:purchasing"))
    implementation(project(":modules:sales"))
    implementation(project(":modules:assets"))
    implementation(project(":modules:integrations"))
    implementation(project(":modules:association"))
    implementation(project(":modules:reporting"))

    testImplementation(project(":modules:test-support"))
    testImplementation(libs.findLibrary("konsist").get())
}

tasks.withType<Test> {
    // `-PupdateApiSnapshot` rewrites backend/openapi.json from the build instead of comparing with it.
    val updateApiSnapshot = providers.gradleProperty("updateApiSnapshot")
    if (updateApiSnapshot.isPresent) {
        systemProperty("updateApiSnapshot", "true")
        outputs.upToDateWhen { false }
    }
    inputs
        .files(rootProject.layout.projectDirectory.file("openapi.json"))
        .withPropertyName("apiSnapshot")
        .withPathSensitivity(PathSensitivity.RELATIVE)
        .optional()

    // The architecture and registry tests read these files, so editing only one of them must rerun the tests
    // instead of reporting them up to date.
    inputs
        .files(
            rootProject.layout.projectDirectory.file("CLAUDE.md"),
            rootProject.layout.projectDirectory.file("ERROR_CODES.md"),
            rootProject.layout.projectDirectory.file("PERMISSIONS.md"),
            rootProject.layout.projectDirectory.file("settings.gradle.kts"),
        ).withPropertyName("registries")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs
        .files(
            rootProject.fileTree("modules") { include("*/build.gradle.kts", "*/src/main/**/*.kt") },
            rootProject.fileTree("app") { include("build.gradle.kts", "src/main/**/*.kt") },
        ).withPropertyName("moduleSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
