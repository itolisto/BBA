plugins {
    id("kotlin-conventions")
    id("spring-conventions")
    id("test-conventions")
}

val libs = the<VersionCatalogsExtension>().named("libs")

// Allowed dependencies: backend/CLAUDE.md, "Modules". Add an edge here when the code first needs it,
// always as `implementation`, never `api`. The architecture test in `app` checks every edge against that table.
dependencies {
    implementation(project(":modules:kernel"))
    implementation(project(":modules:platform"))
    implementation(project(":modules:audit"))

    // Session tokens (ADR-0006) and Argon2id password hashes (UseCase-AUTH.md, "Entities").
    implementation(libs.findLibrary("nimbus-jose-jwt").get())
    implementation(libs.findLibrary("bouncycastle-provider").get())

    testImplementation(project(":modules:test-support"))
}
