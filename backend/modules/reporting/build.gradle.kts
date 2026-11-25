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

    testImplementation(project(":modules:test-support"))
    // The reports are tested on entries posted through the API, so the ledger runs in the test application.
    testImplementation(project(":modules:ledger"))
    // The inventory book counts a supplier invoice's stock at its stock date (UC-INV-007, TC-PAY-003-27): the invoice is recorded
    // and voided through purchasing's API.
    testImplementation(project(":modules:purchasing"))
    // The sales book (UC-SAL-005) and the inventory book's sales (TC-SAL-003-26) are tested on sales issued, certified and voided
    // through the sales API, with the simulated certifier of integrations (its controls, integrations.api.SimulatedCertifier).
    testImplementation(project(":modules:sales"))
    testImplementation(project(":modules:integrations"))
}
