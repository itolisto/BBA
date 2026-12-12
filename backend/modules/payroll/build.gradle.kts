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
    implementation(project(":modules:tax"))
    // The run posts its entry through ledger.api.Postings, takes its number from numbering and its approval round from approval
    // (UC-PRL-017..025). The edges numbering and approval are a change to backend/CLAUDE.md's table first (docs-owed/laneD-20d.md).
    implementation(project(":modules:ledger"))
    implementation(project(":modules:numbering"))
    implementation(project(":modules:approval"))
    implementation(project(":modules:partners"))
    // 20e: the run's payment names a bank account (BankAccounts) and payroll answers the reconciliation's book items (BookItemDetails).
    implementation(project(":modules:treasury"))

    testImplementation(project(":modules:test-support"))
}
