### UC-PRL-016: Reopen a validated period with a reason

**Goal:** The operations head reopens a validated period to correct it, while nothing uses its hours yet.

**Description:** Slice 20c. At the period's version, while `VALIDADO`, with a `reason` (1 to 200), by a holder of `payroll.validate`. Refused while a live run of the period is past `BORRADOR` (20d) or a live pre-invoice uses its hours (21a, through `payroll.api.AttendanceHolds`, implemented by `sales`; none wired answers no hold). The period turns `REABIERTO` with the reason, who and when; its rows and novedades may change again and it must be validated again (the same bar: the validator is no contributor). A draft run of the period keeps its figures until recomputed (20d).

| Field | Value |
|---|---|
| Primary Actor | Operations head (`payroll.validate`) |
| Trigger | "Reabrir" on a validated period |

**Preconditions:** Permission `payroll.validate`.

**Postconditions (Success):** The period `REABIERTO`, one version up; an `audit_event` `payroll_period.reopen` (WARNING) with the reason.

**Rules:** BR-PRL-023

**Prototype:** None.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/periods/{id}/reopen` with `If-Match` and `{reason}` |
| 2 | System | Locks the period; compares the version; checks it `VALIDADO` |
| 3 | System | Asks the runs and every `AttendanceHolds` for a hold |
| 4 | System | Updates it `REABIERTO`; writes the audit event |
| 5 | System | `200` with the period and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.validate` |

**E2: Invalid body** (at Step 1) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` missing or too long. `400` |

**E3: Not validated** (at Step 2) `PRL_PERIOD_STATUS_INVALID` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: In use** (at Step 3) `PRL_NOVELTIES_IN_USE` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.reason` `RUN` or `BILL` |

**E5: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/periods/{id}/reopen`: synchronous. **`If-Match` required.**

```json
{ "reason": "Relevo no registrado el 12/11" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_PERIOD_STATUS_INVALID` (409), `PRL_NOVELTIES_IN_USE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-016-01 | Reopened, corrected, validated again | A validated period | Reopen; correct a row; validate by the same validator | `200` each | `REABIERTO` with the reason; `VALIDADO` again | api |
| TC-PRL-016-02 | Held | A validated period; a stub `AttendanceHolds` answering a hold | Reopen | `409 PRL_NOVELTIES_IN_USE` | `reason` `BILL` | api |
| TC-PRL-016-03 | Not validated, no reason | An open period | Reopen; reopen a validated one with no reason | `409`, `400` | | api |

---
