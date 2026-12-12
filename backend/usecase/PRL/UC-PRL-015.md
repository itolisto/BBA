### UC-PRL-015: Validate a period's novedades

**Goal:** The operations head confirms a period's attendance and novedades; they freeze and become the verified hours payroll pays and billing bills (c-123 a).

**Description:** Slice 20c. At the period's version, while `ABIERTO` or `REABIERTO`, by a holder of `payroll.validate` who is none of the period's `contributors` (BR-PRL-023; the validation guard checks it in the database too). The period turns `VALIDADO` with who and when; its rows and novedades are frozen by their guards. From then `payroll.api.VerifiedHours` answers its hours (per guard, contract line and day). A period with no row and no novelty may be validated (a month of administrators alone).

| Field | Value |
|---|---|
| Primary Actor | Operations head (`payroll.validate`) |
| Trigger | "Validar novedades" on the period |

**Preconditions:** Permission `payroll.validate`.

**Postconditions (Success):** The period `VALIDADO`, one version up; an `audit_event` `payroll_period.validate` with its counts.

**Rules:** BR-PRL-023

**Prototype:** "Jefatura valida" (`PLANS27` L14828); V231's attendance shows a static "VALIDADO" mark.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/periods/{id}/validate` with `If-Match` |
| 2 | System | Locks the period; compares the version; checks the status and the caller against the contributors |
| 3 | System | Updates it `VALIDADO`; writes the audit event |
| 4 | System | `200` with the period and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.validate` |

**E3: Not open** (at Step 2) `PRL_PERIOD_STATUS_INVALID` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Already `VALIDADO`: `409`, `params.status` |

**E4: A contributor** (at Step 2) `PRL_VALIDATOR_IS_CONTRIBUTOR` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`; ADMIN included |

**E5: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/periods/{id}/validate`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_PERIOD_STATUS_INVALID` (409), `PRL_VALIDATOR_IS_CONTRIBUTOR` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-015-01 | Validated; the rows frozen | An imported period; a validator who did nothing in it | Validate; then a correction, a novelty and an import | `200`; then `409` three times | `VALIDADO` with who and when; `VerifiedHours` answers its hours; the guards refuse a direct `UPDATE` of a row | api |
| TC-PRL-015-02 | A contributor, twice | The importer holds `payroll.validate` too; a validated period | The importer validates; validate again | `403`, `409` | `PRL_VALIDATOR_IS_CONTRIBUTOR`; `PRL_PERIOD_STATUS_INVALID` | api |
| TC-PRL-015-03 | The database bars a contributor | A period with a contributor | `UPDATE` to `VALIDADO` with `validated_by` the contributor, as the owner | Refused by the guard | | api |
| TC-PRL-015-04 | On screen | The operations head; a `MES` of 2026-07 opened by human resources (reopened afterwards) | "Validar novedades", "Validar" | "Validado" | | e2e |

---
