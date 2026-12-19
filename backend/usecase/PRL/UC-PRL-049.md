### UC-PRL-049: Retired: Close an approved run, posting its PL

**Status: Retired** (2026-12-19, V338 build, track T-PRL-RUN, slice RUN-1; V338:Q5). The id is never reused. V338 has no month-end close (`PayrollGT` L35921, L35963-35967): an approved run is paid by its payment lots and each lot's payment posts its NOM and PROV (UC-PRL-026, BR-PRL-031); a run whose total net is 0 is posted and `CERRADA` at its approval (UC-PRL-022). This use case was T-PRL P1's close (R-39, R-48; V270: the accountant closes and posts): its endpoint `POST /api/v1/payroll/runs/{id}/close`, the permission `payroll.close`, the error `PRL_CLOSER_NOT_INDEPENDENT`, the audit event `payroll_run.close` (written now only by the zero-net approval) and its test cases TC-PRL-049-01..18 are removed or moved with the behaviour they proved (the loans' lowering, the applications' netting, the per-dimension check and the ceiling move to UC-PRL-026's lot payment, TC-PRL-026-13..24).

**Replaced by:** UC-PRL-026 (the lot's payment posts NOM and PROV and does what the close did for the lot's employees), UC-PRL-022 (the zero-net run's PL), UC-PRL-023 (a return from `APROBADA`), UC-PRL-074..080 (the lots and the held cases).

**What stays:** a legacy run `CERRADA` before RUN-1 keeps its entry, its `closed_by` and `closed_at`, and is paid as built (UC-PRL-026 A2); its void reverses that entry (UC-PRL-025).

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/close`: removed by slice RUN-1 (no operation in `backend/openapi.json`).

#### Test Cases

The use case's own test cases TC-PRL-049-01..18 are removed with its endpoint; the ids are never reused. The migration's refusal to run while a non-advance run is `EN_REVISION`, `VALIDADA` or `APROBADA` (RECONCILE section 9) is TC-PRL-049-90, kept here because a test case id needs a use case that has it (`scripts/contract-check.py`).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-049-90 | The migration refuses in-flight runs (`V20261219050000__prl_run_lots_v338`) | A scratch database migrated to the version before: a non-advance run `EN_REVISION`, then `VALIDADA`, then `APROBADA` (one at a time, written by the owner role); an `ANTICIPO` run `APROBADA` and `PAGADA`; a `CERRADA` unpaid run; none | Run the migration with each | It fails with the count and the statuses, rolls back whole and leaves the schema and the data as they were (three times); with only the advance runs, the `CERRADA` run or none it succeeds | The message names the count of each status; the migration is not recorded after a failure; after the success an advance run keeps its status with `advance_account_id` and `bank_account_id` backfilled, the `CERRADA` run is unchanged and unpaid and can be paid as built | api |

---
