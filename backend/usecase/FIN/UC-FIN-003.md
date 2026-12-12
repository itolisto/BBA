### UC-FIN-003: General ledger of an account

**Goal:** The user follows one account through a date range: every movement and the balance after it.

**Description:** The opening balance of the account at `from` (BR-FIN-007 for families 4 to 6), then its lines in date and posting order (as the journal book) with a running balance, and the totals. The balance is debit less credit: negative means a creditor balance. Pages follow a cursor; the running balance continues across pages.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Libro mayor, chooses an account, or changes the range |

**Preconditions:** Permission `report.read`. The account picker of the web reads the chart, so the screen also needs `account.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-001, BR-FIN-002, BR-FIN-007, BR-FIN-016, BR-APR-005

**Revised by slice 18g (BR-FIN-016, V231 `renderMA41` L20439):** each line carries `branch` and `businessLine` (`{code, name}` or null, shown "Sin asignar"), and four optional filters `regionId`, `branchId`, `costCenterId` and `businessLineId` keep the lines of that value: "Saldo anterior", the running balance and the totals are then those of the matching lines (read from the journal, not the stored balances), the answer says `filtered: true` (absent otherwise), a filter naming another company's value is `404 RESOURCE_NOT_FOUND`, one that is not an id `400 QUERY_PARAM_INVALID`, and a cursor is bound to the filter it was made with (`CURSOR_INVALID` otherwise). The CSV gains "Sucursal" and "Línea de negocio". Unfiltered answers are unchanged.

**Prototype:** V136 `renderMA` L12861-12884 (columns Fecha, Partida, Explicación, Debe, Haber, Saldo; "Cuenta seleccionada" or "Todas las cuentas", L12927; "SALDO ANTERIOR" from 1900 with no year reset). Deliberate differences: one account per request (every account or a range of codes is UC-FIN-010); the year reset; pages by cursor.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses an account; the range is January to today of the current year |
| 2 | Web | Sends `GET /api/v1/reports/general-ledger?accountId=...&from=2026-01-01&to=2026-11-19` |
| 3 | System | Reads the account under RLS, its opening balance (stored balances of the periods before the month of `from`, plus the lines of that month before `from`), one page of its lines, and the totals of the range |
| 4 | System | Answers `200` with the lines and the balance after each |
| 5 | Web | Shows "Saldo anterior", the lines with their running balance, the totals and the closing balance; "Cargar más" while a next page exists |

#### Error Flows

**E1: Account not found** [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `accountId` does not exist or belongs to another tenant: `404`, the same in both cases |

**E2: Invalid parameters** [api] `QUERY_PARAM_INVALID`, `CURSOR_INVALID`, `PAGE_SIZE_INVALID`, `FIN_EXPORT_TOO_LARGE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-FIN-002 E1 and E2; a missing or malformed `accountId`, or a range that crosses a year end (BR-FIN-007), is `400 QUERY_PARAM_INVALID` |

#### Alternative Flows

**A1: A grouping account** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A grouping account has no lines of its own: answers `200` with an opening of zero and no lines. The web's picker offers posting accounts only |

**A2: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv` answers the opening, every line of the range with its balance, and the totals, and writes `report.export` |

#### API Endpoint

`GET /api/v1/reports/general-ledger`: synchronous. Pagination mode **cursor** (`cursor`, `size`; default 100 lines, at most 200). Parameters: `accountId` (required), `from`, `to` (dates, required, both in one fiscal year). Sort: date ascending, number ascending, line ascending, fixed.

**Counts:** the opening comes from the stored balances (C-001) plus at most one month of the account's lines; `totals` the same way as UC-FIN-002 (whole months stored, cut months summed from the account's lines). The running balance of a later page starts from the cursor, which carries the balance after its last row, so no page sums the lines before it. An entry posted between two page loads leaves the later pages one posting behind `totals` until the first page is read again.

**Sample Response** `200`, shortened

```json
{
  "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000a7", "code": "111010101", "name": "Caja Tienda" },
  "from": "2026-01-01", "to": "2026-11-19", "opening": 0,
  "items": [
    { "entryId": "0193b2a4-5c00-7d20-8e02-000000000101", "number": "DI-2026-000001", "date": "2026-11-12", "lineNo": 2,
      "description": "Pago en efectivo a proveedor local", "debit": 0, "credit": 12500, "balance": -12500 }
  ],
  "page": { "size": 100, "hasNext": false },
  "totals": { "debit": 0, "credit": 12500, "closing": -12500 }
}
```

**Error codes:** `RESOURCE_NOT_FOUND` (404), `FIN_EXPORT_TOO_LARGE` (422), `QUERY_PARAM_INVALID` (400), `CURSOR_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-003-01 | General ledger on screen | Entries on the cash account | Choose the account | Opening, lines with running balance, totals | The last balance equals the closing | e2e |
| TC-FIN-003-02 | Running balance | Three entries on an account | `GET` the range | Lines in order | `balance` after each line; `totals.closing` is the opening plus debits less credits | api |
| TC-FIN-003-03 | Opening in the middle of a month | Entries on 5 and 20 March | `from=2026-03-10` | The entry of 20 March | `opening` holds the entry of 5 March | api |
| TC-FIN-003-04 | The year reset | An expense account with lines in 2025 and 2026; a cash account likewise | `from=2026-01-01` for each | The expense account opens at zero; cash carries 2025 | | api |
| TC-FIN-003-05 | Pages keep the balance | Five lines | `size=2` and each `nextCursor` | 2, 2, 1 lines | The balance of each page continues the one before; a cursor used with another account is `CURSOR_INVALID` | api |
| TC-FIN-003-06 | Unknown account, another tenant's | Account of tenant A | Random id; A's id as a user of B | `404 RESOURCE_NOT_FOUND` for both | Same body | api |
| TC-FIN-003-07 | Invalid parameters | none | No `accountId`; `accountId=abc`; range of 367 days; December to January | `400 QUERY_PARAM_INVALID` | `params.param` | api |
| TC-FIN-003-08 | CSV | Entries on an account | `Accept: text/csv` | Opening row, lines, totals | `report.export` written | api |
| TC-FIN-003-09 | No permission | User without `report.read` | `GET` | `403 AUTH_FORBIDDEN` | | api |
| TC-FIN-003-10 | Posting order inside a day | The same entries, on the cash account | `size=1` and each `nextCursor` | Four pages | The lines in the order their entries were posted, the reversal's last | api |
| TC-FIN-003-11 | By branch (slice 18g, BR-FIN-016) | Four sales lines in March, three with a branch and a business line, one with none | The account's ledger with and without `branchId`; April with the branch | Each line has `branch` and `businessLine` (null for the one with none); the filtered ledger holds the branch's line only, `filtered: true`, "Saldo anterior" of April is the branch's March | Unfiltered answer unchanged and without `filtered`; the CSV has the two columns and "0102 · Sucursal 0102" | api |
| TC-FIN-003-12 | By branch on screen (slice 18g) | An entry with no branch | Open the general ledger of every account; choose a branch | The columns "Sucursal" and "Línea de negocio" with "Sin asignar" on the entry's line; with the branch, the banner says the figures are the filtered lines' and the entry is gone | The choice is in the URL | e2e |

---
