### UC-REP-012: Create a budget version

**Goal:** The accountant starts a year's budget, or a modification of the budget in force.

**Description:** *Revised V270 (T-BUD B1): the year is any from the current −3 to +5 (BR-REP-015); the copy carries every cell of the version in force.* Creates a draft for a fiscal year (BR-REP-015). While the year has no version in force, the draft starts empty. While it has one, the draft is a modification: it copies every line of the version in force as it stands (accounts no longer budgetable or active included: a copy keeps its lines, BR-REP-014), names it (`basedOn`), and needs a reason. The number is the next of the year. A year has at most one version in the works.

| Field | Value |
|---|---|
| Primary Actor | Budget preparer |
| Trigger | "Nuevo presupuesto" or "Modificar presupuesto" on the year's page; types the reason for a modification |

**Preconditions:** Permission `budget.prepare`.

**Postconditions (Success):** A `budget_version` `BORRADOR` with the next number of the year, created by the caller, its lines copied when it is a modification; an `audit_event` `budget_version.create` with the year, the number, `basedOn` and the line count.

**Rules:** BR-REP-015, BR-REP-016, BR-REP-014, BR-APR-005

**Prototype:** none (parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Nuevo presupuesto" (or "Modificar presupuesto", types the reason) and confirms |
| 2 | Web | Sends `POST /api/v1/budget-versions` with `Idempotency-Key` and `{ year, reason }` |
| 3 | System | Validates the body; checks the year is from the current fiscal year −3 to +5 (`America/Guatemala`) |
| 4 | System | Takes the year's transaction-level advisory lock, then locks the year's version in force `FOR SHARE` if there is one; checks the year has no version `BORRADOR` or `EN_APROBACION` |
| 5 | System | In one transaction: inserts the version with the next number of the year, `based_on_id` the version in force (or `null`), the reason; copies its lines; inserts the `audit_event` |
| 6 | System | Answers `201` with the version as UC-REP-011 shows it, `Location` and `ETag` |
| 7 | Web | Opens the version's page |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `budget.prepare`.

**E2: A version in the works** (at Step 4) `REP_BUDGET_VERSION_OPEN` (BR-REP-015): `409` with `params.versionId`, the draft or the version in approval; nothing is written. Two creations at once: the year's advisory lock (Step 4, "Lock order" under "Slice 18c") makes the second wait for the first, then it sees the first's draft and answers the same code with its id; `budget_version_open_uq` and the number's unique index stay as the database's line behind it.

**E3: A year out of range** (at Step 3) `REP_BUDGET_YEAR_INVALID` (BR-REP-015): `422` with `params.year`, `params.min` and `params.max` (the first and last year allowed).

**E4: Reason missing** (at Step 3) [api] `VALIDATION_FAILED` (BR-REP-015): a modification with no `reason`, or a reason under 5 or over 200 characters: `400` with `fieldErrors` `reason` `REQUIRED`, `TOO_SHORT` or `TOO_LONG`. An unknown field or a `year` that is not an integer: `VALIDATION_FAILED` with `UNKNOWN_FIELD` or `INVALID_FORMAT`.

#### Alternative Flows

**A1: The modification** (at Step 5): the copy keeps each cell's months (its annual amount is their sum); the reason is stored. A reason sent for a first version (no version in force) is stored too.

**A2: Replay** (at Step 2) [api]: the same `Idempotency-Key` with the same body answers the stored `201`; with another body `422 IDEMPOTENCY_KEY_REUSED`; without the header `400 VALIDATION_FAILED` naming it (`API_CONVENTIONS.md`, section on idempotency).

#### API Endpoint

`POST /api/v1/budget-versions`: synchronous. **`Idempotency-Key` required.** Body `{ "year": 2026, "reason": "Ajuste por nueva sucursal" }` (`reason` optional for a first version). `201` with the version (UC-REP-011's shape), `Location`, `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_VERSION_OPEN` (409), `REP_BUDGET_YEAR_INVALID` (422), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-012-01 | Prepare and submit on screen | The demo company; `contador@` (budget.prepare); the next year has no version | "Presupuestos", next year, "Nuevo presupuesto"; "Agregar cuenta" with an income and an expense account, an annual amount each; "Repartir en partes iguales"; "Guardar"; "Enviar a aprobación" | The draft is saved with twelve equal parts (December the rest), then "En aprobación" with its round | In `finally` the version is rejected by `finanzas@` and discarded by `contador@`, so the year is free again | e2e |
| TC-REP-012-02 | A first version starts empty | No version of the year | `POST { year }` | `201`, number 1, `BORRADOR`, no line, `basedOn` `null` | `audit_event` `budget_version.create`; `ETag` | api |
| TC-REP-012-03 | A modification copies the version in force | Version 1 approved with 3 lines, one of them on an account made inactive and not budgetable since | `POST { year, reason }`; without `reason` | `201`, number 2, the 3 lines as version 1's, `basedOn` 1; `400 VALIDATION_FAILED` `reason` `REQUIRED` | The inactive account's line is copied (BR-REP-014) | api |
| TC-REP-012-04 | One version in the works | A draft of the year; a version in approval of the next year | `POST` for each year; two `POST` at once for a free year | `409 REP_BUDGET_VERSION_OPEN` with `versionId` ×2; of the two at once one `201` and one `409` | | api |
| TC-REP-012-05 | The year | Today in 2026 | `year` 2022, 2032; 2023, 2025, 2031 | `422 REP_BUDGET_YEAR_INVALID` ×2, `params` `min` 2023, `max` 2031; `201` ×3 (the drafts discarded in between) | | api |
| TC-REP-012-06 | Idempotency, permission, tenant | | Replay; another body with the same key; no key; a user without `budget.prepare`; tenant B creates the year tenant A has in the works | Stored `201`; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED`; `403`; `201` in B | A's draft never blocks B | api |

---
