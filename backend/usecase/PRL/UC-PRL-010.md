### UC-PRL-010: List pay periods with their novelty state

**Goal:** Human resources and the operations head find the periods and see which wait for validation.

**Description:** Slice 20c. Offset-paged list of the company's periods: kind, month, dates, `noveltyStatus`, who validated and when, the counts of attendance rows and novedades, and from 20d the runs. Filters: `month` (`YYYY-MM`), `kind`, `noveltyStatus` (repeatable). Default sort `-startDate`, then `kind`, then id. Open to a holder of `payroll.read`, `payroll.validate` or `payroll.attendance` (`@AuthenticatedOnly` with the check in the service, as UC-POS-008).

| Field | Value |
|---|---|
| Primary Actor | Operations head (`payroll.validate`) |
| Trigger | Opens "Asistencia y novedades" |

**Preconditions:** One of `payroll.read`, `payroll.validate`, `payroll.attendance`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-021, BR-PRL-023, BR-PRL-003, BR-PRL-004

**Prototype:** The quincena header of "Asistencia integrada" (`btAttendancePanel` L12671).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/periods?page=1&size=50` |
| 2 | System | Checks one of the three codes; reads the page with its total |
| 3 | System | `200` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Invalid query** (at Step 1) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### API Endpoint

`GET /api/v1/payroll/periods`: synchronous; offset paging; filters `month`, `kind`, `noveltyStatus`; sortable `startDate`, default `-startDate`, then `kind`, then id. Each item names its validator and its reopener (`validatedByName`, `reopenedByName`, from `audit.api.ActorDirectory`) and says whether the caller is among its contributors (`contributed`: the web disables "Validar novedades" for them, BR-PRL-023); the contributors themselves are not sent.

```json
{ "items": [ { "id": "0193…", "kind": "Q1", "month": "2026-11", "startDate": "2026-11-01", "endDate": "2026-11-15",
               "noveltyStatus": "ABIERTO", "validatedBy": null, "validatedByName": null, "validatedAt": null,
               "reopenReason": null, "reopenedBy": null, "reopenedByName": null, "reopenedAt": null, "contributed": false,
               "attendanceRows": 42, "novelties": 1, "version": 3 } ],
  "page": 1, "size": 50, "total": 1 }
```

**Counts:** `COUNT` for the page (a few dozen periods a year). A period's rows are the sum of its imports' `row_count` (`attendance_import_period_idx`), not a `COUNT` of the rows: an import's `row_count` is proved at commit against its rows, a row enters only an import of its own transaction, and rows are never deleted nor moved (V20261211170500). Measured by `PeriodApiTest`'s volume test (`-PvolumeTests`, 2026-12-11) at 48 quincenas of about 9 000 rows (the launch tenant, 600 guards): a `COUNT` of a page of 50 periods' rows took 98.9 ms, above `db/CLAUDE.md`'s rule 3 (20 % of the 60 ms budget); the sum takes 0.18 ms, and the page of 50 through the API 4 to 6 ms (median of 5). The novedades per period by `COUNT` on `payroll_novelty_period_uq` (a few per employee).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-010-01 | Default order, filters, the three permissions | Three periods, two of one month; users holding each code alone | Default; `noveltyStatus=VALIDADO`; each user | `200` | Newest first, `Q1` before `Q2` on a tie; the counts; each of the three users answered | api |
| TC-PRL-010-02 | Invalid sort, no permission, another tenant | A user with none of the codes; company B's periods | `sort=foo`; GET; company A lists | `400`, `403`, `200` | `SORT_FIELD_INVALID`; none of B's | api |

---
