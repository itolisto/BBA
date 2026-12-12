### UC-POS-018: List the shortage repayments

**Goal:** See the repayments recorded, by cashier, session, state and date.

**Description:** Designed and built with slice 15b stage 5 (BR-POS-014). `cash.read` reads every repayment; `cash.operate` alone reads those the caller owes or recorded (UC-POS-001's pattern; `@AuthenticatedOnly`, decided by the record).

| Field | Value |
|---|---|
| Primary Actor | Cash reader; a cashier for their own |
| Trigger | "Faltantes de cajeros", the table "Reintegros" |

**Preconditions:** `cash.read`, or `cash.operate` for one's own.

**Postconditions (Success):** None (read only).

**Rules:** BR-POS-014, BR-APR-005

**Prototype:** none.

**Counts:** none (`hasNext`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/cash-shortage-repayments` with the filters and sort |
| 2 | System | Reads the rows under RLS, scoped by the permission (A1), sorted, `size + 1` |
| 3 | System | Answers `200` with the list shape (UC-POS-017's item) |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Neither `cash.read` nor `cash.operate`: `403` |

**E2: Invalid query** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown status, a bad UUID or date, `from` after `to` (`params.param` `from`); a sort outside the whitelist; a bad size: `400` |

#### Alternative Flows

**A1: A cashier reads their own** (at Step 2) (BR-POS-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `cash.operate` and no `cash.read`, only the repayments whose debtor or recorder is the caller |

#### API Endpoint

`GET /api/v1/cash-shortage-repayments`: synchronous, `@AuthenticatedOnly`. Filters: `cashierId`, `sessionId`, `status` (`REGISTRADO`, `ANULADO`, repeatable), `from`, `to` (the repayment's date). Sort: default `-repaymentDate,-number` (then `id`); sortable `repaymentDate`, `number`, `amount`. Offset pagination with `hasNext`.

**Error codes:** `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-018-01 | Order, filters, who sees | Three repayments of one date for two cashiers | The default; `sort=amount`; `cashierId`; `sessionId` with `status`; `from` tomorrow; `sort=cashier`; `status=PAGADO`; `from` after `to`; each cashier; a user with neither code | Date then number descending (a tie on the date); by amount; the cashier's two; all three; none; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` twice (`from`); each cashier's own; `403` | | api |

---
