### UC-PRL-006: Retired: Change a labour file (not its salary)

**Status: Retired** (2026-12-19, V338 HR-3). The id is never reused. This use case was the direct change of a labour file, `PATCH /api/v1/payroll/employees/{id}` (operation `updateLabourFile`): anyone holding `payroll.employee` changed the file's fields, the payment method included, with no authorisation. V338 changes a file only by a request that another person authorises (BR-PRL-077; BR-PRL-019 as revised), so the endpoint, its request schema `LabourFilePatch` and its test cases TC-PRL-006-01..09 are removed; the contract line below is the endpoint as it was, kept only so the use case table reads as one row per id. `employeeCode` no longer changes (BR-PRL-019 as revised); a salary changes by a pay change (UC-PRL-051, UC-PRL-053).

**Replaced by:** UC-PRL-112 (propose a file change in one of five scopes), UC-PRL-113 (complete, send or correct it), UC-PRL-117 (authorise it: the change applies, with the file's version up once and the audit event `payroll_employee.update`).

**Implementation Status:** Retired 2026-12-19 (V338 HR-3): the endpoint, `LabourFilePatch` and `LabourFileService.update` are removed (the validation and the write that the request flow reuses, `checkPatch` and `applyPatch`, stay). The tests moved as follows.

| Removed | Now covered by |
|---|---|
| TC-PRL-006-01 (a change, the same again, a required field not cleared) | TC-PRL-117-02 (the change and its audit event), TC-PRL-117-05 (the project), TC-PRL-112-04 (nothing changes), TC-PRL-112-02 (`position` not cleared) |
| TC-PRL-006-02 (the new work centre's minimum) | TC-PRL-112-08, TC-PRL-117-02 |
| TC-PRL-006-03 (ended file, taken code, stale version) | Ended: TC-PRL-112-09, TC-PRL-117-08; stale version: TC-PRL-117-08, TC-PRL-113-04; the taken code has no twin (`employeeCode` no longer changes; opening a file keeps `PRL_EMPLOYEE_FILE_EXISTS`, TC-PRL-003) |
| TC-PRL-006-04 (another tenant's file) | TC-PRL-112-09, TC-PRL-117-08 |
| TC-PRL-006-05 (a guard's post keeps the file) | TC-PRL-112-14 (`PostAssignmentApiTest`) |
| TC-PRL-006-06 (the payment method) | TC-PRL-112-12 (refused `null` and `OTRO`), TC-PRL-117-10 (changed, once, audited, the same again refused), TC-PRL-117-03 |
| TC-PRL-006-07 (the frequency `MENSUAL_ANTICIPO`) | TC-PRL-112-13 |
| TC-PRL-006-08 (the extra fields) | TC-PRL-112-12 (the refusals), TC-PRL-117-10 (change and clear) |
| TC-PRL-006-09 (the V338 fields) | TC-PRL-112-12 (the refusals), TC-PRL-117-10 (change and clear) |

A test that needs a field of a file changed as setup uses `FileChangeFixtures` (`backend/modules/payroll/src/test/kotlin/com/bbacore/payroll/prl/`): the request proposed as one user and authorised as another, through the real endpoints; the e2e twin is `setPaymentMethod` in `web/e2e/support/payroll.ts`.

#### API Endpoint

`PATCH /api/v1/payroll/employees/{id}`: removed 2026-12-19 (no operation in `backend/openapi.json`).

#### Test Cases

The use case's own test cases TC-PRL-006-01..09 are removed with its endpoint (table above); their ids are never reused.

---
