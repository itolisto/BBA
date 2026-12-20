### UC-PRL-020: Recompute a draft run

**Goal:** Human resources compute a draft run again after a correction (a reopened and revalidated period, a salary, a rejected approval).

**Description:** Slice 20d. At the run's version, while `BORRADOR`, by the run's own preparer (a holder of `payroll.prepare` who is not the period's validator; another holder is refused `AUTH_FORBIDDEN`, so no one rewrites a draft he will later approve, BR-PRL-030); the period must be `VALIDADO` again. The lines are replaced as UC-PRL-017 computes them; the number stays.

**Revision, T-PRL P4 (built 2026-12-15).** A recompute of an `AGUINALDO` or `BONO14` draft reads the employees' paid applications again, as UC-PRL-017 does at preparation, so that an application paid or voided since is netted or freed; the close still compares them once more (UC-PRL-049).

**T-PRL-RUN RUN-2 (2026-12-19; BR-PRL-026, BR-PRL-056).** A recomputed settlement nets again by BR-PRL-026's revision: the least of the month's advance and the balance carried, what the file earned in the month and the pay available; the rest stays carried, so a settlement is no longer refused with `PRL_NET_NEGATIVE` because of the advance. An advance's recomputation reads its stored rules and clears the load's confirmation (UC-PRL-081, UC-PRL-082).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Recalcular" on a draft run |

**Preconditions:** Permission `payroll.prepare`.

**Postconditions (Success):** The run's lines replaced, one version up; an `audit_event` `payroll_run.recompute` with the totals before and after.

**Rules:** BR-PRL-030, BR-PRL-036, BR-PRL-050, BR-PRL-026, BR-PRL-056, BR-PRL-054, BR-PRL-075, BR-PRL-076, BR-PRL-057, BR-PRL-058, BR-PRL-059, BR-PRL-060, BR-PRL-061

**Revised by T-PRL-RUN RUN-4 (designed 2026-12-20, not built):** the recomputation applies the rows of UC-PRL-088 and UC-PRL-089 in the same order; it moves `computed_at`, so the rows saved before it are current.

**Implementation Status (T-PRL P4):** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): the recompute reads the paid applications again (`PayrollRunComputation`; TC-PRL-020-03 in `PayrollRunApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10)). RUN-3 (2026-12-20): a recomputation reads the entries saved after the preparation; TC-PRL-020-07.

**Implementation Status (V338 HR-2 stage 2a):** Built 2026-12-20 (backend): the gate at the recomputation (E4), `PayrollRunService.requireRoster` and `PersonnelControl.requireConfirmed`; TC-PRL-020-05.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/runs/{id}/recompute` with `If-Match` |
| 2 | System | Locks the period, then the run; checks; checks, for an `ORDINARIA` run or an `ANTICIPO`, that the control of the run's fortnight is confirmed (BR-PRL-076, E4); computes as UC-PRL-017, the staff being the roster's; replaces the lines and stores the fingerprint of the roster it computed on (`payroll_run.roster_fingerprint`, which the submission, the review and the approval compare, UC-PRL-021 E8) |
| 3 | System | `200` with the run |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Not a draft, not validated, the validator, a parameter missing** (at Step 2) `PRL_RUN_STATUS_INVALID`, `PRL_NOVELTIES_NOT_VALIDATED`, `PRL_PREPARER_IS_VALIDATOR`, `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `409`, `403`, `422` |

**E3: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

**E4: The personnel control is not confirmed** (at Step 2) `PRL_PERSONNEL_NOT_CONFIRMED` (BR-PRL-076)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `ORDINARIA` run or an `ANTICIPO` whose fortnight's control is not confirmed on the roster as it stands (a movement, a file, a document or a suspension changed since): `409`, `params.reason` and `params.kinds` as UC-PRL-017 E13. HR confirms the control again (UC-PRL-110, UC-PRL-111) and recomputes; a benefit or complementary run is outside the gate |
**A-entries: A recomputation reads the entries** (at Step 3): as UC-PRL-017 A4, with the entries as they are at the recomputation; `computed_at` moves, which clears UC-PRL-021 E10.

#### API Endpoint

`POST /api/v1/payroll/runs/{id}/recompute`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_RUN_STATUS_INVALID` (409), `PRL_NOVELTIES_NOT_VALIDATED` (409), `PRL_PREPARER_IS_VALIDATOR` (403), `PRL_LEGAL_PARAMETER_MISSING` (422), `PRL_PERSONNEL_NOT_CONFIRMED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-020-01 | Recomputed after a correction | A draft run; the period reopened, corrected and validated | Recompute | `200` | The new figures; the same number | api |
| TC-PRL-020-02 | Refused | An approved run; a reopened period's draft | Recompute each | `409` twice | | api |
| TC-PRL-020-03 | A recompute re-reads the applications (T-PRL P4) | A draft aguinaldo run prepared before an application was paid | Pay the application (UC-PRL-071); recompute | `200` | The employee's `APLICACION_NETEADA` line and net follow the payment; the number stays | api |
| TC-PRL-020-04 | A recomputation and a movement write exclude each other | A prepared draft; a session holding the period `FOR SHARE` as a movement write does | Recompute | The recomputation waits until the holder commits, then `200` | The period lock is shared by every movement write and by the run's preparation and recomputation, and the roster the recomputation reads is the one it fingerprints, so the submission's comparison (UC-PRL-021 E8) misses no write | api |
| TC-PRL-020-05 | The gate at the recomputation, each reason (V338 HR-2 stage 2a) | A prepared draft on a confirmed control; then a raise, a pending file change and a corrected movement, each in its turn | Recompute | `409` `PRL_PERSONNEL_NOT_CONFIRMED` with `ROSTER_CHANGED`, `HR_PENDING`, `DECLARATION_STALE` (kind `BAJA`); the draft unchanged | The control is confirmed again and the recomputation passes (TC-PRL-021-11); a benefit run recomputes with no control | api |
| TC-PRL-020-06 | `computed_at` is still written | A prepared draft | Prepare; recompute 2 minutes later | `201`; `200` | `payroll_run.computed_at` is set by the preparation and moves with the recomputation (read with the period held); no HR-2 check reads it, RUN-3's does | api |
| TC-PRL-020-07 | A recomputation reads the entry saved after the preparation | A draft; an entry saved | Recompute | `200` | The lines hold the entry's values; `computed_at` moved | api |

---
