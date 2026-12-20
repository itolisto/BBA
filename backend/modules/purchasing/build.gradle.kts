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
    // The nightly release of uncited invoice supports walks every company as the nightly purge does (auth.api.TenantDirectory;
    // UC-PAY-036 A1, slice 14b stage 2).
    implementation(project(":modules:auth"))
    implementation(project(":modules:org"))
    implementation(project(":modules:tax"))
    implementation(project(":modules:numbering"))
    implementation(project(":modules:approval"))
    implementation(project(":modules:ledger"))
    implementation(project(":modules:partners"))
    implementation(project(":modules:inventory"))
    // The supplier payments read and mark the bank account they pay from (UC-PAY-008, UC-PAY-009; treasury.api.BankAccounts), and
    // the bank accounts' ledger accounts are refused on an invoice line through ledger.api.AccountHolds, which treasury implements.
    implementation(project(":modules:treasury"))
    // The extraordinary salary advance (T-TRE stage 2, BR-PAY-053/054): purchasing reads payroll.api.SalaryAdvanceWindow and implements
    // payroll.api.SalaryAdvances (the edge purchasing -> payroll, backend/CLAUDE.md "Modules").
    implementation(project(":modules:payroll"))

    testImplementation(project(":modules:test-support"))
}
