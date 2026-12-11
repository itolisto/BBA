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
    // The received DTEs' audit events and the names of who imported, recorded or discarded (UC-INT-001..006).
    implementation(project(":modules:audit"))
    // The company's NIT, against which a received DTE's receiver is checked (org.api.CompanyProfile, UC-INT-003 as revised, slice
    // 17-rest; the user's decision 8 of 2026-12-10).
    implementation(project(":modules:org"))
    // The received DTEs are analysed and recorded through purchasing.api (ReceivedDteChecks, SupplierInvoices; increment 10b): the
    // suppliers, invoices, orders and accounts all come through it, never from partners or ledger directly.
    implementation(project(":modules:purchasing"))
    // The simulated FEL certifier implements sales.api.FelCertifier (ADR-0018).
    implementation(project(":modules:sales"))

    testImplementation(project(":modules:test-support"))
    // The sale invoices' api tests run here, where the simulated certifier is (a sales test cannot reach integrations). They read
    // the ledger's and the stock's answers through those modules' endpoints, which run in the test application through sales.
    // The nightly pass over the periods for one company (ledger.api.PeriodJob, slice 13b): a forced close with a sale's cancellation
    // or a cash review still pending, finished afterwards (UC-PER-003 A3).
    testImplementation(project(":modules:ledger"))
}
