plugins {
    // Downloads JDK 21 when the machine has none that Gradle can find (the build needs 21, ADR-0013).
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "bba-core-backend"

// Module table, allowed dependencies and rules: CLAUDE.md, "Modules". The architecture test in `app` compares
// this list and every module's build file with that table.
include(
    ":modules:kernel",
    ":modules:platform",
    ":modules:audit",
    ":modules:auth",
    ":modules:test-support",
    ":modules:org",
    ":modules:tax",
    ":modules:numbering",
    ":modules:approval",
    ":modules:ledger",
    ":modules:partners",
    ":modules:inventory",
    ":modules:treasury",
    ":modules:payroll",
    ":modules:purchasing",
    ":modules:sales",
    ":modules:assets",
    ":modules:integrations",
    ":modules:association",
    ":modules:reporting",
)

include(":app")
