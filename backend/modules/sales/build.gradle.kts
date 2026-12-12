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
    // The FEL worker walks every company as the nightly purge does (auth.api.TenantDirectory, ADR-0018).
    implementation(project(":modules:auth"))
    implementation(project(":modules:org"))
    implementation(project(":modules:tax"))
    implementation(project(":modules:numbering"))
    // A customer note is requested, approved or rejected through the approval engine (approval.api.Approvals, BR-SAL-036, slice 15c).
    implementation(project(":modules:approval"))
    implementation(project(":modules:ledger"))
    implementation(project(":modules:partners"))
    implementation(project(":modules:inventory"))
    // A cash sale received on a bank account reads and marks it (treasury.api.BankAccounts, BR-TRE-008).
    implementation(project(":modules:treasury"))
    // Batch billing bills payroll's verified hours and answers its reopening's hold (payroll.api.VerifiedHours, AttendanceHolds; UC-BIL).
    implementation(project(":modules:payroll"))

    testImplementation(project(":modules:test-support"))
}
