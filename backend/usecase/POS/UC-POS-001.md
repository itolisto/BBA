### UC-POS-001: List cash sessions

**Goal:** The treasurer, the accountant or the auditor finds the company's sessions and their differences; a cashier finds their own.

**Description:** Returns the sessions, newest opening first, with filters by branch, cashier, status, opening date and a deposit (the session that holds it: how the journal entry of a deposit links to its session, UC-JRN-003, P14 of the fix round), each with its float, expected cash, count and difference (BR-POS-001). The screen "Sesiones de caja" (`/ventas/caja/sesiones`, reached from the menu for `cash.read` and from "Caja") shows the table and "Abrir caja" for a user with `cash.operate`. A user with `cash.operate` and no `cash.read` sees their own sessions only (A2). The counter reads the user's open sessions with `mine=true&status=ABIERTA`. For a holder of `cash.read` the answer also names the cashiers of every session of the company (`cashiers`), the options of the "Cajero" filter (P15 of the fix round: the readers of every session need not hold `user.read`).

| Field | Value |
|---|---|
| Primary Actor | Cash reader |
| Trigger | Opens Ventas › Sesiones de caja (or "Mis sesiones de caja" from Caja); filters; or the counter and "Caja" read the user's open sessions |

**Preconditions:** Permission `cash.read`, or `cash.operate` for one's own sessions.

**Postconditions (Success):** none; a read.

**Rules:** BR-POS-001, BR-POS-013, BR-APR-005

**Prototype:** POS38 "Turnos recientes" (`renderSales38Html` L10995). Deliberate differences: the parity table "Ventas del día".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Sesiones de caja" |
| 2 | Web | Sends `GET /api/v1/cash-sessions` |
| 3 | System | Checks the session holds `cash.read` or `cash.operate` (E1); validates the parameters; reads the tenant's sessions under RLS with the filters (only the caller's own without `cash.read`, A2), ordered, one page plus one row, with the branches and the cashiers' names; for each open session of the page its figures computed now, for each closed one its frozen figures, and the close entries' numbers (`Postings.states`, one call for the page) |
| 4 | System | Answers `200` with the page and, for `cash.read`, `cashiers`: every person who opened a session of the company, by name then id, whatever the filters say (a pass over the company's sessions: 6 ms at 40 000 sessions, db-reviewer 2026-11-26; well under the list's budget) |
| 5 | Web | Shows the table: Número, Sucursal, Cajero, Apertura, Estado ("Abierta", "Pendiente de revisión", "Cerrada"), Fondo, Esperado, Contado, Diferencia (a shortage in the error tone, an overage in the warning tone, "Cuadra" at 0), Cierre. A row opens the session's page; "Abrir caja" shows for `cash.operate` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session holds neither `cash.read` nor `cash.operate`. Answers `403` with `params.permission` = `cash.read` |
| 2 | Web | The menu entry is hidden for a user with neither |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400 QUERY_PARAM_INVALID` with `params.param` for: an unknown parameter; a `status` outside its values; a `branchId`, `cashierId`, `terminalId`, `depositId` or `correctionId` that is not a UUID; a `shortageBearer` other than `CASHIER` or `COMPANY` (slice 15b stage 4); a `from` or `to` that is not a date, or `from` after `to`; `mine` that is not `true` or `false`. A sort field outside the whitelist answers `400 SORT_FIELD_INVALID`, a `size` above 200 `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `branchId`, `cashierId`, `status` (repeatable), `from` and `to` (the opening date, inclusive), `mine` (`true`: the caller's own), `depositId` (the session that holds that deposit: one row or none), `correctionId` (the session that holds that deposit correction: one row or none; the 10a-2 fix round), `terminalId` (the sessions opened on that terminal; slice 15b), `shortageBearer` (`CASHIER` or `COMPANY`: the closed sessions whose shortage that party bears, BR-POS-013; slice 15b stage 4, "Faltante a cargo de", the URL's `cargo`); they are kept in the URL (but `depositId` and `correctionId`, which only the journal entry's page sends) |
| 2 | System | Keeps the sessions matching all of them; an id of another tenant matches nothing |

**A2: A cashier without `cash.read`** (at Step 3) (BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session holds `cash.operate` and not `cash.read`: the list holds only the sessions the caller opened, whatever the filters say (`cashierId` of another person matches nothing) |
| 2 | Web | The page reads "Mis sesiones de caja" and hides the "Cajero" filter; the answer's `cashiers` is `null` |

#### API Endpoint

`GET /api/v1/cash-sessions`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Access: `@AuthenticatedOnly`, decided by the service ("Who sees a session").

- **Filter whitelist:** `branchId`, `cashierId`, `status` (repeatable: `ABIERTA`, `EN_REVISION`, `CERRADA`), `from` and `to` (opening date; no default), `mine` (`true` or `false`), `depositId` (fix round: the session holding the deposit, through `cash_deposit`'s primary key), `correctionId` (the 10a-2 fix round, 2026-11-27: the session holding the deposit correction, through `cash_deposit_correction`'s primary key, so the journal entry of a `CASH_DEPOSIT_CORRECTION` links to its session as a deposit's does), `terminalId` (slice 15b: the sessions opened on a terminal, through `cash_session_terminal_idx`; TC-POS-003-16), `shortageBearer` (slice 15b stage 4, BR-POS-013: `CASHIER` or `COMPANY`, the column `shortage_bearer`, read among the rows the other conditions select, no index of its own; stage 5's partial index on the cashier's borne shortages serves `CASHIER`; TC-POS-007-11).
- **Answer:** the list shape plus `cashiers` (`[{ id, name }]`, by name then id; `null` without `cash.read`), as the supplier list adds its total (UC-SUP-001).
- **Sortable fields:** `openedAt`, `number`; default `-openedAt` (opened at descending, then number descending, then `id`).
- **Indexes:** `openedAt` and the date range by `cash_session_opened_idx`, `number` by `cash_session_number_key`, `cashierId` and `mine` (and A2) by `cash_session_cashier_idx`, `branchId` by `cash_session_branch_idx`. An open row's figures come from `sale_cash_session_idx`, `receipt_cash_session_idx` and `cash_deposit_session_idx` (a page holds a few open sessions, each of one shift).

**Counts:** none (`hasNext`): the list grows with the company and its filters are free (`backend/CLAUDE.md`, "Counts").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193f0a0-2b00-7a10-8c01-00000000ca01", "number": "CAJ-2026-000014", "status": "CERRADA",
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true },
               "cashier": { "id": "…", "name": "Cajera Demo" },
               "openedAt": "2026-11-26T14:02:00Z", "openingDate": "2026-11-26", "openingFloat": 50000,
               "cashSales": 1250000, "cashReceipts": 300000, "shortageRepayments": 0, "noteRefunds": 0, "cardSales": 420000, "deposits": 1000000, "expectedCash": 600000,
               "pendingCertification": 0, "countedCash": 595000, "difference": -5000, "closeNotes": "Billete de Q50 faltante",
               "closedAt": "2026-11-27T01:10:00Z", "closeDate": "2026-11-26", "closedBy": { "id": "…", "name": "Cajera Demo" },
               "closeCostCenter": null, "closeBusinessLine": null, "closeProject": null,
               "closeEntry": { "id": "…", "number": "EG-2026-000031", "status": "POSTED" },
               "version": 2, "…": "the standard fields" } ],
  "page": { "size": 50, "hasNext": false },
  "cashiers": [ { "id": "…", "name": "Cajera Demo" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-001-01 | List on screen | In the first demo company, a session the spec opens and closes as the seeded cashier (`CAJERO`) | The treasurer opens "Sesiones de caja" | The row with its number, branch, cashier, float, expected, counted and difference | A row opens the session's page; the auditor sees the list and no "Abrir caja" | e2e |
| TC-POS-001-02 | Body and default order | Three sessions: two opened at the same instant (numbers 000002 and 000003), one earlier; one of them open with a cash sale | `GET /cash-sessions` as the treasurer | `200`; 000003, 000002, then the earlier one | Every field of the shape; the open one's `expectedCash` computed now and its `countedCash` `null`; a closed one's frozen figures and `closeEntry`; `page.hasNext` false and no `total` | api |
| TC-POS-001-03 | Sort and invalid sort | Sessions of different numbers and times | `sort=number`; `sort=-number`; `sort=openedAt`; `sort=difference` | Numbers ascending, descending; times ascending with the id as tie break; `400 SORT_FIELD_INVALID` with `params.allowed` | | api |
| TC-POS-001-04 | Filters | Sessions of two branches and two cashiers, open and closed, on three dates | `branchId`; `cashierId`; `status=ABIERTA`; `status=ABIERTA&status=CERRADA`; `from`/`to`; `mine=true`; `size=1` | The matching rows each time | `hasNext` true with `size=1` and more rows | api |
| TC-POS-001-05 | Invalid parameters | none | `status=X`; `branchId=abc`; `from=2026-13-01`; `from` after `to`; `mine=si`; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-POS-001-06 | A cashier sees their own (A2) | Sessions of cashiers C1 and C2 (`CAJERO`, no `cash.read`) | `GET` as C1; with `cashierId` of C2; as the accountant (`cash.read` and `cash.operate`) | C1's sessions only; none; every session | C2's numbers never in C1's answers | api |
| TC-POS-001-07 | Tenant isolation and no permission | Sessions in tenants A and B; a user with neither code (`COM_GER`) | `GET` as a treasurer of B; with A's branch as `branchId`; as the user with neither | Only B's; no rows; `403 AUTH_FORBIDDEN` with `params.permission` `cash.read` | A's numbers do not show | api |
| TC-POS-001-08 | A deposit's session and the cashiers (P14, P15; fix round) | Sessions of cashiers C1 and C2 in tenant A, one of C1's with a deposit; a session of tenant B with a deposit | As the accountant: `depositId` of C1's deposit; a random `depositId`; B's deposit; `depositId=abc`; then the answer's `cashiers`; as C1 (`CAJERO`) with `depositId` of C2's session's deposit and plain | One row, C1's session; none; none; `400 QUERY_PARAM_INVALID` with `depositId`; `cashiers` C1 and C2 by name, also with a filter that keeps only C2's rows; as C1 none and `cashiers` `null` | No row of B, no name of another tenant's user | api |
| TC-POS-001-09 | A deposit correction's session (the 10a-2 fix round) | A closed session of tenant A with a deposit and a correction of it; the same in tenant B | As the accountant: `correctionId` of A's correction; a random one; B's correction; `correctionId=abc`; as a second cashier (`cash.operate` without `cash.read`) with A's correction | One row, the session; none; none; `400 QUERY_PARAM_INVALID` with `correctionId`; none | No row of B (`CashCorrectionApiTest`) | api |
