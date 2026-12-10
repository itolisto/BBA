plugins {
    id("kotlin-conventions")
    id("spring-conventions")
    id("test-conventions")
}

// Allowed dependencies: backend/CLAUDE.md, "Modules". Add an edge here when the code first needs it,
// always as `implementation`, never `api`. The architecture test in `app` checks every edge against that table.
dependencies {
    implementation(project(":modules:kernel"))
    implementation(project(":modules:platform"))
    implementation(project(":modules:audit"))
    implementation(project(":modules:org"))
    implementation(project(":modules:numbering"))
    implementation(project(":modules:approval"))
    implementation(project(":modules:ledger"))
    implementation(project(":modules:purchasing"))
    implementation(project(":modules:sales"))

    testImplementation(project(":modules:test-support"))
}
