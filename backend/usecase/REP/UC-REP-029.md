### UC-REP-029: A year's budget settings: the warning threshold in force and its history

**Goal:** Whoever reads the budget sees the percentage of use from which a cell shows "Alerta" in a fiscal year, and who changed it and when.

**Description:** *V270, N-27 (T-BUD B1).* The year's policy is one warning percentage, an integer from 1 to 100, 80 when none was ever set (BR-REP-029); there is no closed mode. The answer carries the percentage in force and every change kept, newest first (`budget_warning_threshold` is append-only). "Control presupuestario" reads it; "Ejecución y alertas" (UC-REP-016) reads the same figure through its own query.

| Field | Value |
|---|---|
| Primary Actor | Budget reader |
| Trigger | Opens "Control presupuestario", or changes its year |

**Preconditions:** Permission `budget.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-029, BR-APR-005

**Prototype:** V270 `controlPolicy` (L30216: `{ mode, warning }`, default `closed`, 80) and the "Historial de cambios" of "Control presupuestario" (L32396-32401): the mode is not ported (R-24, N-27).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/budget-years/2027` |
| 2 | System | Validates the year (four digits, 2000 to 2999) |
| 3 | System | In one read-only transaction reads the year's rows of `budget_warning_threshold` newest first (`budget_warning_threshold_year_idx`) |
| 4 | System | Answers `200`: the percentage in force (the newest row, or 80 with `default: true` when there is none) and the history |
| 5 | Web | Shows "Aviso desde el {n} % de utilización" and the history table ("Fecha", "Responsable", "Umbral") |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `budget.read`.

**E2: A year that is not a year** [api] `RESOURCE_NOT_FOUND`: `404` for a path that is not four digits or is outside 2000 to 2999.

#### Alternative Flows

**A1: No change ever made** (at Step 4): `threshold` `{ "percent": 80, "default": true }` and `history` `[]`.

#### API Endpoint

`GET /api/v1/budget-years/{year}`: synchronous, read-only; not paged (a year's changes are few); no `If-Match`.

**Sample Response** `200`

```json
{ "year": 2027, "threshold": { "percent": 85, "default": false },
  "history": [ { "percent": 85, "setBy": { "id": "0193…", "name": "Finanzas Demo" }, "setAt": "2026-12-14T15:00:00Z" } ] }
```

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-029-01 | The default and the history | A year with no change; then two changes (85, then 90) | `GET` before and after | `200`, 80 `default` true; then 90 `default` false and history `[90, 85]` | `setBy` names the user; the years apart (another year still 80) | api |
| TC-REP-029-02 | Permission, year and tenant | A change in tenant A | A user without `budget.read`; `GET /budget-years/abc`; `/1999`; tenant B reads A's year | `403`; `404`; `404`; 80 default, no history of A | | api |
| TC-REP-029-03 | The threshold on screen | `finanzas@` (budget.read, budget.configure); `contador@` (budget.read only) | "Control presupuestario" of a year five ahead | Shows "alerta desde el N %" with N as the API answers and one history row per change; the menu lists `budget-control`; `finanzas@` has the form, `contador@` has none | The history of a year is never empty after a run of TC-REP-030-05 | e2e |

---
