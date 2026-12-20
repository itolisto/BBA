### UC-PRL-087: Discard a draft monthly entry

**Goal:** Human resources withdraws an entry that should not pay, so the file's standing values apply again.

**Description:** T-PRL-RUN RUN-3 (2026-12-20; BR-PRL-057). A `BORRADOR` entry only, by a holder of `payroll.prepare`, while the period's run of the file's frequency is a `BORRADOR` or does not exist. The row stays as `DESCARTADA` (never deleted). A draft run computed before the discard is stale until recomputed (UC-PRL-021 E9).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.prepare`) |
| Trigger | "Descartar" on a row of the grid |

**Preconditions:** Permission `payroll.prepare`; the entry is `BORRADOR`.

**Postconditions (Success):** The entry is `DESCARTADA`; an `audit_event` `payroll_monthly_entry.discard`.

**Rules:** BR-PRL-057

**Prototype:** V338 `PayrollGT` L34960-34974 (the draft's deletion).

**Implementation Status:** Implemented (T-PRL-RUN RUN-3, 2026-12-20, backend and web): `MonthlyEntryService.discard`; the "Descartar" action of the grid; TC-PRL-087-01..05.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/monthly-entries/{id}/discard` with `If-Match` |
| 2 | System | Holds the period `FOR SHARE`; checks the entry is `BORRADOR` (E3) and the run is a draft or absent (E2) |
| 3 | System | Sets it `DESCARTADA`; writes the audit event; `200` with the entry |

#### Error Flows

**E1: No permission, unknown, stale** (at Step 1) `AUTH_FORBIDDEN`, `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `404`, `412`, `428` |

**E2: The run has left its draft** (at Step 2) `PRL_MONTHLY_ENTRY_FROZEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: Not a draft entry** (at Step 2) `PRL_MONTHLY_ENTRY_FROZEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An entry `EN_PLANILLA`, `INTEGRADA` or `DESCARTADA`: `409` with `params.status` (it is changed by saving over it, or by returning the run) |

#### API Endpoint

`POST /api/v1/payroll/monthly-entries/{id}/discard`: synchronous, `If-Match`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `PRL_MONTHLY_ENTRY_FROZEN` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-087-01 | Discard | A draft entry | `POST` | `200` `DESCARTADA` | The row stays; the run recomputed pays the standing values | api |
| TC-PRL-087-02 | A frozen run; a frozen entry; discarded twice | The run submitted | Each | `409` `PRL_MONTHLY_ENTRY_FROZEN` | | api |
| TC-PRL-087-03 | No permission; stale; another company's | | Each | `403`; `412`; `404` | | api |
| TC-PRL-087-04 | A file that no longer fits | A draft entry; its file then moved to another frequency | Discard | `200` | `DESCARTADA`; the discard never needs the file to fit, only the run to be a draft (the database's guard) | api |
| TC-PRL-087-05 | On screen | A draft run with a file's draft entry | "Descartar" on the entry's row, confirm | The row shows the standing values again ("Valor vigente") | | e2e |

---
