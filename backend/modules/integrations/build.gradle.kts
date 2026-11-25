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
    // The simulated FEL certifier implements sales.api.FelCertifier (ADR-0018).
    implementation(project(":modules:sales"))

    testImplementation(project(":modules:test-support"))
    // A purchase void and a sale of its product (UC-PAY-004, BR-INV-012 as widened 2026-11-25): the supplier invoice is recorded and
    // voided through purchasing's API.
    testImplementation(project(":modules:purchasing"))
    // The sale invoices' api tests run here, where the simulated certifier is (a sales test cannot reach integrations). They read
    // the ledger's and the stock's answers through those modules' endpoints, which run in the test application through sales.
}
