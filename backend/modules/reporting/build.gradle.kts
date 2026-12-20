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
    // V270, T-BUD B1 (UC-REP-013): a budget cell's cost centre and business line are checked through `org.api.Dimensions`.
    implementation(project(":modules:org"))
    // Slice 11a-2 (UC-REP-003, UC-REP-004, UC-REP-006): the figures and counts whose one home is a lower module's `api`: the period
    // holds (ledger), the open approval rounds (approval), the payables and the purchase orders at their steps (purchasing), the
    // receivables (sales), the received DTEs' alerts (integrations).
    implementation(project(":modules:ledger"))
    implementation(project(":modules:approval"))
    implementation(project(":modules:purchasing"))
    implementation(project(":modules:sales"))
    implementation(project(":modules:integrations"))
    // Slice 18e (F-1 b): the company's cash, `treasury.api.CashAccounts`, one definition for the home page, the boards and the
    // cash-flow statement (UC-FIN-011); and the statement's map of accounts to rubros, `treasury.api.CashFlowMap`.
    implementation(project(":modules:treasury"))
    // T-PRL P3 (UC-REP-004): the staff documents pending, `payroll.api.StaffDocumentsToDecide`, counted with the pay changes' rounds.
    implementation(project(":modules:payroll"))
    // T-ASOC S5 (UC-REP-004): the association's lines, `association.api.AssociationPendingWork`; the lot cancellations are the engine's.
    implementation(project(":modules:association"))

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
    // The purchases book's ACTIVO_FIJO lines (UC-REP-001) post through purchasing, which creates their pending assets through
    // assets' purchasing.api.FixedAssetIntake (slice 19a stage 2, BR-AST-005).
    testImplementation(project(":modules:assets"))
}
