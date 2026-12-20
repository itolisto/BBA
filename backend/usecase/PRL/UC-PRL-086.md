### UC-PRL-086: List a period's monthly entries with the values they replace

**Goal:** The preparer sees, for each fixed-salary employee of a closing period, what the file's standing concepts pay and the monthly entry saved over them, to fill the grid.

**Description:** T-PRL-RUN RUN-3 (2026-12-20; BR-PRL-057). One row per active `SALARIO_FIJO` labour file employed in the period whose frequency the period closes (`QUINCENAL` for `Q2`; `MENSUAL` and `MENSUAL_ANTICIPO` for `MES`), by employee code. A row carries the file's code and name, its two permissions, the **standing** extra bonus and productivity incentive the run would pay without an entry (the value in force on the period's end, with the split of the 16th, BR-PRL-043) so the grid prefills them, and the live entry if any. Not paged: a period holds the company's fixed-salary staff and the screen shows them all.

| Field | Value |
|---|---|
| Primary Actor | Human resources, the reviewer or the approver (`payroll.read`) |
| Trigger | The grid "Novedades del mes" opens on a draft `MES` or `Q2` run |

**Preconditions:** Permission `payroll.read`; the period closes a month.

**Postconditions (Success):** None (a read).

**Rules:** BR-PRL-057, BR-PRL-043

**Prototype:** V338 `PayrollGT` L34900-34910 (`variablesFor`).

**Implementation Status:** Implemented (T-PRL-RUN RUN-3, 2026-12-20, backend and web): `MonthlyEntryService.list`; the grid on the run's page; TC-PRL-086-01..03.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/periods/{id}/monthly-entries` |
| 2 | System | Reads the period (404 when it is another company's, `PRL_MONTHLY_ENTRY_PERIOD_INVALID` for a `Q1`) and the files |
| 3 | System | `200` with `{items:[{employeeId, code, name, overtimeAllowed, productivityAllowed, standing:{extraBonus, productivity}, entry: {id, status, overtimeHours, extraBonus, productivity, support, agreement, indicator, runNumber, savedBy, savedAt, version}|null}]}` ordered by code |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: A period that closes no month, unknown** (at Step 2) `PRL_MONTHLY_ENTRY_PERIOD_INVALID`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`; `404` |

#### API Endpoint

`GET /api/v1/payroll/periods/{id}/monthly-entries`: synchronous, not paged; fixed sort by the employee's code then id (a code is unique per company).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `PRL_MONTHLY_ENTRY_PERIOD_INVALID` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-086-01 | The grid | A `MES` period; a fixed-salary file with a standing bonus, one with an entry, a guard, a `QUINCENAL` file | `GET` | `200` | Only the two fixed-salary files of the frequency, by code; the standing values; the entry on the second; the guard and the `QUINCENAL` file absent | api |
| TC-PRL-086-02 | A `Q1` period; another company's; no permission | The same | Each | `422`; `404`; `403` | | api |
| TC-PRL-086-03 | A discarded entry shows no entry | A discarded entry | `GET` | `200` | `entry` is null | api |

---
