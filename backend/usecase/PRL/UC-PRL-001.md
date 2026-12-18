### UC-PRL-001: See the company's payroll settings

**Goal:** Who prepares payroll sees the company's own policy beside the law: the hour divisor and the default frequency.

**Description:** Slice 20a. Answers the company's `payroll_settings`; a company that never changed them gets the defaults with `version` 0 (as UC-POS-008): `hourDivisor` 240 (30 × 8, the prototype's, BR-PRL-025) and `defaultFrequency` `QUINCENAL`. **From T-PRL P2 (R-45; built 2026-12-14) the four provision rates leave the answer and the screen**: the provisions are V270's exact fractions (BR-PRL-029), so `aguinaldoBp`, `bono14Bp`, `severanceBp` and `vacationBp` are no longer read; their columns stay in `payroll_settings`, unread, until the accountant answers a-71. All of them are company policy, not law (ADR-0012): the law's values are UC-PRL-002's.

**Revision, T-PRL P4 (N-44; built 2026-12-15).** The answer also carries `employerIgssNumber`: the company's employer number at IGSS (digits only, 1 to 20; `null` until the first change sets it), kept with the settings because the company has one; it prints on the IGSS payroll (UC-PRL-034) and the salary book's page (UC-PRL-033).

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens "Reglas Guatemala" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-025, BR-PRL-029 (the rates leave, P2)

**Implementation Status (T-PRL P2):** The rates leave: backend built 2026-12-14 (web built 2026-12-15, T-PRL P2 stage 3: "Reglas Guatemala" and its "Editar política" show the divisor and the default frequency only, with a note that the provisions are the law's exact fractions; TC-PRL-041-05 asserts it). `aguinaldoBp`, `bono14Bp`, `severanceBp` and `vacationBp` are gone from the answer; the four `*_bp` columns of `payroll_settings` stay, unread (a company's first row writes the values they held); the policy is the divisor and the default frequency. `PayrollSettingsService`; TC-PRL-001-01.

**Implementation Status (T-PRL P4):** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): `employerIgssNumber` (`PayrollSettings.kt`; TC-PRL-001-03 in `PayrollSettingsApiTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10)).

**Prototype:** None: V231 hard-codes salary / 30 / 8 and computes no provision.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/settings` |
| 2 | System | Reads the company's row, or the defaults with `version` 0 |
| 3 | System | `200` with the settings and `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

#### API Endpoint

`GET /api/v1/payroll/settings`: synchronous.

```json
{ "hourDivisor": 240, "defaultFrequency": "QUINCENAL", "employerIgssNumber": null, "version": 0, "updatedAt": null, "updatedBy": null }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-001-01 | The defaults, then the company's own | A new company; then UC-PRL-041 changed them | GET twice | `200` | First the defaults at `version` 0; then the stored row at `version` 1; another company still sees its defaults; from T-PRL P2 the four `*Bp` rates are not in the answer | api |
| TC-PRL-001-02 | No permission | A user without `payroll.read` | GET | `403 AUTH_FORBIDDEN` | `params.permission` `payroll.read` | api |
| TC-PRL-001-03 | The employer's IGSS number (T-PRL P4) | A company with no row; then UC-PRL-041 set the number | GET twice | `200` | `employerIgssNumber` `null` at `version` 0; then the stored digits | api |

---
