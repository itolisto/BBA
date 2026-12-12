### UC-BIL-012: See the coverage by contract and post

**Goal:** A reader sees, for a range, how much of each post's contracted hours the guards covered.

**Description:** V231's tab "Cobertura por cliente", per contract and post: the contracted hours of the range (the monthly hours prorated by the range's days in its month), the verified hours (`TURNO` and `RELEVO`, BR-BIL-001) and the relief hours among them, the coverage (verified over contracted, in basis points) and the days of the range not yet validated. Read from `payroll.api.VerifiedHours` and `partners.api.CustomerContracts`; nothing stored.

| Field | Value |
|---|---|
| Primary Actor | Reader (`billing.read`) |
| Trigger | The tab "Cobertura" of "Facturación masiva" |

**Preconditions:** Permission `billing.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-001, BR-PRL-023, BR-APR-005

**Prototype:** V231 `btClientStats` L12660 and the tab "Cobertura por cliente".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/billing/coverage?from=&to=&customerId=` |
| 2 | System | Validates the range (E2); reads the `PUESTO` lines in force in the range and their verified hours by day and kind, with the days' states, in one transaction, read-write because `VerifiedHours` holds payroll's periods `FOR SHARE` (as built in 21a); it writes nothing |
| 3 | System | Answers `200` with `from`, `to`, `pendingDays` (days not `VALIDADO`) and `contracts`: `{ contract, customer, posts: [{ line, contractedHours, verifiedHours, reliefHours, coverage }], totals }`, by customer name, then contract reference and line number |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.read` |

**E2: Invalid range** (at Step 2) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A malformed date, `from` after `to`, a range across two months, `from` before 2026-01-01, an unknown parameter: `400` with `params.param` |

#### Alternative Flows

**A1: The default range** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The current month in Guatemala up to today |

**A2: The page** (Web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A row per post with "Contratadas", "Verificadas", "Relevos", "Cobertura" (below 100 % in the warning tone); a banner when days are not validated yet; "Agregar servicio adicional" on a row for `billing.prepare` (UC-BIL-001 A1) |

#### API Endpoint

`GET /api/v1/billing/coverage`: synchronous, not paged (600 posts at most in the volume plan). Query `from`, `to`, `customerId` (optional).

**Error codes:** `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-012-01 | The coverage (BR-BIL-001) | Post A 360 h a month with 170 h of turns and 20 h of relief in the first 15 days of a 30-day month; days 16 to 30 not validated | 1st to 15th; 1st to 30th | `200` each | A contracted 180 h, verified 190 h, relief 20 h, coverage 10 556; the month's `pendingDays` 15 | api |
| TC-BIL-012-02 | Range, permission, tenancy | Company B's contract | Across two months; `from` after `to`; without `billing.read`; as company A | `400`; `400`; `403`; none of B's | | api |
| TC-BIL-012-03 | On screen | The demo contract CT-HOTEL-01 with its month September 2026 validated (seed 180) | Open "Cobertura" | The posts | "Verificadas" and "Cobertura" shown | e2e |
