### UC-FIN-010: General ledger of every account or a range of codes ("Mayor general")

**Goal:** The user follows every account, or the accounts of a range of codes, through a date range: one block per account with its balance brought forward, every movement with the balance after it, and its totals.

**Description:** The accounts are every posting account whose code is in the range, in any status, that has an opening other than zero at `from` (BR-FIN-007) or a line in the range (BR-FIN-011), by code ("Con saldo o movimiento"); with `accounts=ALL` (A6) every posting account of the range, whatever it holds. Each block holds "Saldo anterior", the account's lines in date and posting order (as UC-FIN-003) with the running balance (debit less credit: negative is a creditor balance), then its totals and closing balance. An account that runs past a page goes on in the next page's first block, marked `continued`, with the balance carried ("saldo trasladado"). The range of dates lies within one fiscal year. A range of codes (`accountFrom`, `accountTo`, both optional) takes the codes from `accountFrom` up to `accountTo`; an `accountTo` that is a grouping code takes that group's descendants too (`111` takes every code under 111). UC-FIN-003 stays the ledger of one account. Decided by B4 (user, 2026-12-01) and the §5d default (the range of codes, the print and the CSV, 2026-12-06).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Libro mayor, and chooses the scope "Todas las cuentas" or "Rango de cuentas", or changes the range or the codes |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-011, BR-FIN-016, BR-FIN-001, BR-FIN-002, BR-FIN-007, BR-APR-005

**Revised by slice 18g (BR-FIN-016, V231 `renderMayor41` L20439):** as UC-FIN-003, each line carries `branch` and `businessLine` and the four filters `regionId`, `branchId`, `costCenterId` and `businessLineId` apply to every block: the accounts shown are those with an opening other than zero or a line among the matching lines, each block's opening, running balance, totals and closing are the matching lines', the answer says `filtered: true`, and the cursor is bound to the filter. The stored line counts that size a page stay an upper bound. The CSV gains "Sucursal" and "Línea de negocio" and carries the filter in its `report.export` event.

**Prototype:** V338 `majorChoice337` ASTRA338 L21791-21794 and `renderMA` L21795-21840: "Todas las cuentas" (every posting account; one without movement is one row "Sin movimiento · Saldo anterior = saldo final", L21818-21823), "Con saldo o movimiento" or one account; here A6, with "Con saldo o movimiento" the default. V136 `renderMA` L12861-12884 with "Alcance: Todas las cuentas" (L12927): a block "CÓDIGO · NOMBRE" per account with an opening or a movement, "SALDO ANTERIOR", the lines, "TOTALES … · SALDO FINAL", and "(CONTINUACIÓN) · SALDO TRASLADADO" at a page break of 28 units. Deliberate differences: the range of codes; pages by cursor (the legal folios later, BR-REP-001); the year reset (BR-FIN-007); every status.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses the scope "Todas las cuentas" (or "Rango de cuentas" and the two codes); the range is January 1 to today of the current year |
| 2 | Web | Sends `GET /api/v1/reports/general-ledger-book?from=2026-01-01&to=2026-11-19` (with `accountFrom=111&accountTo=112` for a range) |
| 3 | System | In one `REPEATABLE READ` snapshot, reads every posting account's opening at `from` and movements of the range (`FinData.balancesBetween`), keeps the accounts in the codes that have an opening other than zero or a line, takes them by code from the cursor, and picks the page's accounts by the stored line counts of the range's months until `size` lines |
| 4 | System | Reads the page's lines in one statement, one range of `journal_entry_line_account_book_idx` per account, and the accounts' statuses; computes each line's running balance |
| 5 | System | Answers `200` with one block per account, the last one continued when it runs past the page, and `nextCursor` when more follow |
| 6 | Web | Shows each block as "{código} · {nombre}" ("Inactiva" for an inactive account), "Saldo anterior", the lines, then "Totales · saldo final"; a continued block reads "(continuación) · saldo trasladado"; "Cargar más" while a next page exists |

#### Error Flows

**E1: Invalid parameters** [api] `QUERY_PARAM_INVALID`, `CURSOR_INVALID`, `PAGE_SIZE_INVALID` (BR-FIN-007, BR-FIN-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `from` or `to` missing or not a real date (`params.param` names it), `from` after `to` (`from`), a range across a year end (`to`, BR-FIN-007), `accountFrom` or `accountTo` not 1 to 9 digits (it), `accountFrom` above `accountTo` and not starting with it (`accountFrom`), or an unknown parameter answers `400 QUERY_PARAM_INVALID`; a cursor this endpoint did not give, or gave for other dates or codes, or naming an entry the tenant does not have, answers `400 CURSOR_INVALID`; `size` outside 1 to 200 answers `400 PAGE_SIZE_INVALID` with `params.max` |

**E2: CSV too large** [api] `FIN_EXPORT_TOO_LARGE` (BR-FIN-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv`, the accounts of the range hold more than 50 000 lines in it (counted only as far as the limit): answers `422` with `params.max`; nothing is written. The web says to narrow the dates or the codes (user, 2026-12-07) |

#### Alternative Flows

**A1: An account that runs past the page** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The page's last block stops at `size` lines with `totals` `null`; the next page's first block is the same account, `continued` true, its `opening` the balance after the last line shown, and its totals once it ends |

**A2: An account with only an opening** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A block with no lines, its totals zero and its closing the opening; it counts as one line of the page. An account with no opening and no line in the range is left out |

**A3: Nothing in the range** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No account of the codes has an opening or a line: `200` with no items and no next page |

**A4: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv` answers, account by account, an opening row ("Saldo anterior"), its lines with their balance and a totals row ("Totales"), columns Código, Cuenta, Fecha, Partida, Descripción, Debe, Haber, Saldo, and writes `report.export` with the dates and the codes |

**A6: Every posting account** (at Step 2) (V338, C-FIN3; BR-FIN-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Alcance" offers "Una cuenta", "Todas las cuentas" (`accounts=ALL`, `?alcance=todas`), "Con saldo o movimiento" (the default, `?alcance=movimiento`) and "Rango de cuentas" |
| 2 | System | Lists every posting account whose code is in the range, in any status. One with neither an opening nor a line is a block with `opening` 0, no lines, totals 0 and `idle` true (the web shows "Sin movimiento · Saldo anterior = saldo final"); it counts as one against `size`, as an account with only an opening does, and the cursor crosses it. The totals of the other blocks are those of the default answer. The CSV gives it one row "Sin movimiento" and its event carries `accounts`; the books' limits stay (E2) |
| 3 | System | An `accounts` value other than `WITH_ACTIVITY` and `ALL` answers `400 QUERY_PARAM_INVALID` with `params.param` `accounts` |

**A5: Print** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Loads every page before printing, up to the books' limit of about 5 000 rows (`PRINT_MAX_ROWS`); past it, refuses and says to narrow the dates or the codes or to download the CSV |

#### API Endpoint

`GET /api/v1/reports/general-ledger-book`: synchronous. Pagination mode **cursor** (`cursor`, `size`; `size` counts lines: default 100, at most 200; an account with an opening and no line, or an idle one, counts as one). Parameters: `from`, `to` (dates, required, `from` ≤ `to`, one fiscal year), `accountFrom`, `accountTo` (optional, `^[0-9]{1,9}$`), `accounts` (`WITH_ACTIVITY`, the default, or `ALL`, A6). An account is in the range when `code >= accountFrom` and (`code <= accountTo` or `code` starts with `accountTo`), compared as text in byte order (`COLLATE "C"`; codes are digits). Sort: account code, then date, posting order and line ascending, fixed. No filter beyond the codes; no partner column (slice 12e adds the partner to the books).

A page takes the accounts by code from the cursor and counts each by the stored line counts of the range's months (an upper bound of its lines in the range), so it holds at most `size` lines, may hold fewer and still have a next page, and always holds at least one line or one finished block. The cursor carries the last block's account code, whether it finished, and for an unfinished block the date, entry number and line of its last line and the balance after it; it is bound to `from`, `to`, `accountFrom` and `accountTo`. An entry posted between two page loads leaves the later pages one posting behind the first page's figures, as UC-FIN-003.

**Counts:** the openings and the totals from the stored balances (C-001) and the lines of at most two months cut by `from` or `to` (`FinData.balancesBetween`); the page's size from the stored line counts (`line_count`); no count of lines except the CSV's, which stops at the limit.

**Sample Response** `200`, shortened

```json
{
  "from": "2026-01-01", "to": "2026-11-19", "accountFrom": "111", "accountTo": "112",
  "items": [
    { "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000a7", "code": "111010101", "name": "Caja Tienda", "status": "ACTIVE" },
      "continued": false, "opening": 60000,
      "lines": [
        { "entryId": "0193b2a4-5c00-7d20-8e02-000000000101", "number": "DI-2026-000001", "date": "2026-11-12", "lineNo": 2,
          "description": "Pago en efectivo a proveedor local", "debit": 0, "credit": 12500, "balance": 47500 }
      ],
      "totals": { "debit": 0, "credit": 12500, "closing": 47500 } },
    { "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000b2", "code": "111020101", "name": "Banco Industrial", "status": "ACTIVE" },
      "continued": false, "opening": 0, "lines": [ "…" ], "totals": null }
  ],
  "page": { "size": 100, "hasNext": true, "nextCursor": "Z2VuZXJhbC1sZWRnZXItYm9vay…" }
}
```

`accountFrom` and `accountTo` are `null` when not given.

**Error codes:** `QUERY_PARAM_INVALID` (400), `CURSOR_INVALID` (400), `PAGE_SIZE_INVALID` (400), `FIN_EXPORT_TOO_LARGE` (422), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-010-01 | Every account on screen | Entries this year | "Libro mayor", scope "Todas las cuentas"; then "Rango de cuentas" 111 to 112 | A block per account with "Saldo anterior", its lines and "Totales · saldo final"; then only the accounts under 111 and 112 | The scope and the codes are in the URL; each block's last balance is its closing | e2e |
| TC-FIN-010-02 | Blocks and order | Entries on three accounts, one voided; a fourth account with only an opening; a fifth with nothing | `GET` the year | Four blocks by code | Opening, lines in date and posting order with the running balance, totals and closing per block; the entry and its reversal both lines (BR-FIN-001); the opening-only block has no lines and its closing is its opening; the fifth account absent | api |
| TC-FIN-010-03 | A range of codes | Entries on accounts under 111, 112 and 211 | `accountFrom=111&accountTo=112`; `accountFrom=112010102`; `accountTo=111`; `accountFrom=111020101&accountTo=111` | The accounts of each range | A grouping `accountTo` takes its descendants; `accountFrom` alone runs to the last code; `accountTo` alone from the first | api |
| TC-FIN-010-04 | Openings and the year reset | An expense account and a cash account with lines in 2025 and 2026; lines on 5 March | `from=2026-01-01`; `from=2026-03-10` | The expense account opens 2026 at zero, cash carries 2025; from 10 March the opening holds 5 March | | api |
| TC-FIN-010-05 | Pages and the carried balance | Five lines on one account, three on another, one with only an opening | `size=2` and each `nextCursor` | Every line once, in order | A block that runs past a page has `totals` `null`, and the next page's first block is it again with `continued` and the balance carried as `opening`; the opening-only block counts as one; a cursor used with other dates or codes is `CURSOR_INVALID` | api |
| TC-FIN-010-06 | An inactive account | An account with lines, then inactivated | `GET` the year | Its block is there | `account.status` is `INACTIVE` | api |
| TC-FIN-010-07 | Invalid parameters | none | No `from`; December to January; `accountFrom=abc`; `accountTo=1234567890`; `accountFrom=112&accountTo=111`; `size=201`; `cursor=abc`; `accountId=…` | `400` | `QUERY_PARAM_INVALID` with `params.param`, `PAGE_SIZE_INVALID`, `CURSOR_INVALID` | api |
| TC-FIN-010-08 | CSV | Entries on two accounts | `Accept: text/csv`; then over the cap (lowered for the test) | Per account an opening row, its lines and a totals row; then `422 FIN_EXPORT_TOO_LARGE` | `report.export` written with the dates and codes; `params.max` and no audit event when refused | api |
| TC-FIN-010-09 | No permission | User without `report.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `report.read` | api |
| TC-FIN-010-10 | Tenant isolation | Entries in tenants A and B | `GET` as a user of B | Only B's accounts and lines | | api |
| TC-FIN-010-11 | Nothing in the range | A tenant with no entries; a range of codes with none | `GET` | `200` with no items | `hasNext` false | api |
| TC-FIN-010-12 | By branch (slice 18g, BR-FIN-016) | Lines on three branches in March and April | The book with and without `branchId`; a cursor of the unfiltered book used with the filter | Only the accounts with lines of the branch, `filtered: true`; the cursor is `CURSOR_INVALID` | Each block's totals are the branch's; each line carries `branch`; the CSV has the two columns | api |

---
| TC-FIN-010-13 | Every posting account (V338, C-FIN3, BR-FIN-011) | Entries on one account of `11101`; an idle account and an inactive one in the range | `accounts=ALL` over `11101`; the default; pages of 3; the CSV; `accounts=ACTIVE` | `200`; `400 QUERY_PARAM_INVALID` (`accounts`) | The idle account is a block with `idle` true and zero totals, the inactive one keeps its status, the account with movement has no `idle` and the same totals as the default; pages hold at most 3 units, the cursor crosses the idle blocks and the pages rejoin the whole; the CSV row "Sin movimiento" and the event with `ALL` | api |
| TC-FIN-010-14 | "Alcance: Todas las cuentas" on screen | The demo company | Choose "Todas las cuentas", then "Con saldo o movimiento" | An account without movement shows "Sin movimiento"; "Con saldo o movimiento" is the former "Todas las cuentas" | The URL carries `alcance` | e2e |
