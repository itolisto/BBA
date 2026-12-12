### UC-JRN-005: The closing of a year and its preview

**Goal:** A reader sees a year's closings and, when none is live, what a closing would post.

**Description:** Lists the closings of the year (newest first, each with its parts) and, when none is `PENDIENTE` or `CONTABILIZADO` and the caller also holds `report.read`, the preview: each result account's balance for the year by branch, cost centre, business line and project (the closing lines left out), the closing line that takes it to zero, the net that reaches the year result account, the number of entries it would take (at most 499 result lines each), the fingerprint and the year result account. At most 500 lines are shown (`lineCount` is the whole). Slice 22.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens "Cierre del ejercicio" for a year |

**Preconditions:** Permission `period.read` (the preview also needs `report.read`).

**Postconditions (Success):** Nothing changes.

**Rules:** BR-JRN-020, BR-FIN-015, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page and picks the year (default: the previous year) |
| 2 | Web | Sends `GET /api/v1/year-closes?year=2025` |
| 3 | System | Runs the checks and reads the closings and the preview in one snapshot |
| 4 | System | Answers `200` with `{ year, items, preview }` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Invalid `year`; unknown parameter** (at Step 3) `QUERY_PARAM_INVALID` (API_CONVENTIONS)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param` |

#### Alternative Flows

**A1: A live closing** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | The preview is `null`: the closing's page shows the entries instead (UC-JRN-007) |

#### API Endpoint

`GET /api/v1/year-closes?year=2025`: synchronous.

**Headers Required:** none.

**Sample Request**

```json
(none)
```

**Sample Response** `200`: `{ "year": 2025, "items": [ ... ], "preview": { "lines": [...], "lineCount": 2, "net": 60000, "parts": 1, "fingerprint": "...", "resultAccountId": "..." } }`

**Error codes:** `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-005-01 | The preview | The 2025 books | `GET` as a holder of `report.read` | `200` | Two lines (sales 100000 closing debit, salaries 40000 closing credit), net 60000, one part, the fingerprint the request later keeps; with a live closing the preview is null | api |
| TC-JRN-005-02 | The page shows the preview | A year with result lines | Open "Cierre del ejercicio" | The lines, the net and the button "Solicitar cierre" |  | e2e |
