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
    implementation(project(":modules:auth"))
    implementation(project(":modules:org"))
    implementation(project(":modules:approval"))
    implementation(project(":modules:numbering"))
    implementation(project(":modules:ledger"))
    implementation(project(":modules:treasury"))

    testImplementation(project(":modules:test-support"))
    // The store itself, to replace an object under the loan the way no client can (TC-ASO-050-06).
    testImplementation(platform(libs.findLibrary("aws-sdk-bom").get()))
    testImplementation("software.amazon.awssdk:s3")
}
