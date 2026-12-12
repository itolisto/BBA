### UC-POS-020: What each cashier owes

**Goal:** See, per cashier, the shortages put on them, what they repaid and what they still owe.

**Description:** Designed and built with slice 15b stage 5 (BR-POS-014). One row per cashier who ever bore a shortage: the count and sum of the `CERRADA` sessions whose `shortage_bearer` is `CASHIER`, the sum of their `REGISTRADO` repayments, and the balance. Computed from the documents on each read; never the receivable account's balance (a manual entry on it is no cashier's debt). **Slice 14e** (BR-POS-014 as revised): what a cashier owes also counts the live deposit confirmations' shortages put on that cashier (BR-POS-016).

| Field | Value |
|---|---|
| Primary Actor | Cash reader; a cashier for their own row |
| Trigger | "Faltantes de cajeros" (`/ventas/caja/faltantes`, menu "Ventas"), and the link "Ver faltantes de cajeros" on a session whose shortage the cashier bears |

**Preconditions:** `cash.read`, or `cash.operate` for one's own row.

**Postconditions (Success):** None (read only).

**Rules:** BR-POS-014, BR-POS-013, BR-APR-005

**Prototype:** none.

**Counts:** none: not paged, one row per cashier who ever bore a shortage (a company's cashiers, a few dozen). What a cashier owes is a money figure a decision reads (UC-POS-017's bound), yet it is summed from the documents under the cashier's advisory lock rather than stored (`db/CLAUDE.md`, "Counters", rule 1), as a session's expected cash is by `cash_session_totals`: a stored balance would need every review, repayment and void to write one more row under one more lock, and the sums read few rows through covering indexes; the partial index `cash_session_cashier_shortage_idx` on the borne sessions and the repayments' `(tenant_id, debtor_id, status) INCLUDE (amount)` serve it.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/cash-shortages` (by default `owing=true`) |
| 2 | System | Sums the borne shortages and the live repayments per cashier under RLS, scoped by the permission (A1), and sorts |
| 3 | System | Answers `200` with `{ "items": [ { "cashier": { "id", "name" }, "shortageCount", "shortages", "repayments", "balance" } ] }` |
| 4 | Web | Shows the table "Saldo por cajero" with "Solo con saldo" on, and "Registrar reintegro" for `cash.read` with `cash.operate` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `cash.read` nor `cash.operate`: `403` |

**E2: Invalid query** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `owing` not `true` or `false`, a bad `cashierId`; a sort outside the whitelist: `400` |

#### Alternative Flows

**A1: A cashier reads their own row** (at Step 2) (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `cash.operate` and no `cash.read`, only the caller's row; another cashier asked for (or another company's) answers an empty list |

**A2: Everyone who ever owed** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Turns "Solo con saldo" off: `owing=false` adds the cashiers who repaid everything |

#### API Endpoint

`GET /api/v1/cash-shortages`: synchronous, `@AuthenticatedOnly`. Filters: `cashierId`, `owing` (default `true`). Sort: default `-balance` then the cashier's name and id; sortable `balance`, `cashierName`. Not paginated.

**Error codes:** `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-020-01 | The balances | 15 000 borne by cashier 1 with 5 000 repaid; 20 000 by cashier 2; 11 000 of cashier 1 borne by the company | The default; after repaying cashier 1's rest; `owing=false`; after voiding the first repayment; `sort=cashierName`; `sort=shortages`; `owing=yes`; as cashier 2, alone and asking for cashier 1; as another company | Cashier 2 (20 000) then cashier 1 (10 000); cashier 2 alone; both; cashier 1 owes 5 000; both; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; cashier 2's row only, then none; none | The company-borne shortage counts for no one | api |
