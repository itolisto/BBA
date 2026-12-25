### UC-SAL-007: List receipts

**Goal:** The user finds a receipt, the receipts of a customer or of a bank account, or those of a day.

**Description:** Returns the company's receipts, newest receipt date first, with filters by customer, status, form, bank account, dates and a search of the number or the reference. **10a-2** (designed and built 2026-11-27; tested under UC-SAL-011, TC-SAL-011-10): the status `DEVUELTO` ("Devuelto") is listed and filtered as the others. The screen "Cobros" shows the table; a customer's page lists its latest ten (UC-CLI-002, 7b-2).

| Field | Value |
|---|---|
| Primary Actor | Receipts reader |
| Trigger | Opens Ventas, Cobros; filters or searches; or "Ver todos los cobros" on a customer's page |

**Preconditions:** Permission `receipt.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SAL-022, BR-APR-005, BR-SAL-053

**Prototype:** none: the prototype has no receipts list (the parity table "Registrar cobro").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Cobros" |
| 2 | Web | Sends `GET /api/v1/receipts` |
| 3 | System | Validates the parameters; reads the tenant's receipts with the filters under RLS, ordered, one page plus one row, with the customers' codes and names (`Customers.find`), the bank accounts' names (`BankAccounts.find`, only for a session holding `bank.read`) and the entries' numbers (`Postings.states`, one call for the page) |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (Fecha, Número, Cliente, Forma, Cuenta (Caja, the bank account's name, or "Banco" without `bank.read`), Referencia, Monto, Estado, Partida); the number opens the receipt's page (the row itself is not a link, as the sales list, parity P7); "Registrar cobro" for a user with `receipt.create` (UC-SAL-009); the empty state "Aún no hay cobros registrados." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` or `form` outside its values (`status` `CONTABILIZADO`, `ANULADO`, and `DEVUELTO` since 10a-2), a `customerId` or `bankAccountId` that is not a UUID, a `from` or `to` that is not a date, `from` after `to`, `q` over 50 characters, an `awaitingConfirmation` that is neither `true` nor `false`: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

**E3: The bank account filter without `bank.read`** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005; security review M1, 2026-11-25)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `bankAccountId` (a valid UUID) from a session without `bank.read` would tell which receipts went into that account, which the answers name only for `bank.read`: `403` with `params.permission` = `bank.read`, the convention of UC-SAL-009 E4 (a bank form needs it at recording) |
| 2 | Web | Offers the bank account filter only for `bank.read`, and leaves a `cuenta=` of an old link out of the query for a session without it |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends any of `customerId`, `status` (repeated), `form` (repeated), `bankAccountId`, `from` and `to` (the receipt date, inclusive), `q`; they are kept in the URL |
| 2 | System | Keeps the receipts matching all of them; `q` matches the REC number or the reference anywhere, ignoring case; an id of another tenant matches nothing |

**A2: The cheques waiting for confirmation** (at Step 1; V344 T-REF part 5a, BR-SAL-053)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Turns on the filter "Solo cheques por confirmar" |
| 2 | Web | Sends `awaitingConfirmation=true` and keeps it in the address |
| 3 | System | Lists the `CHEQUE` receipts that are `CONTABILIZADO` and not confirmed, under the other filters and the sort; `false` lists every other receipt; any other value is `400`. The index `receipt_cheque_waiting_idx` serves it |

Every receipt also answers `chequeConfirmation` (UC-SAL-008), `null` when it has none.

#### API Endpoint

`GET /api/v1/receipts`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200).

- **Filter whitelist:** `customerId`, `status` (repeatable), `form` (repeatable), `bankAccountId` (with `bank.read` only, E3), `from` and `to` (receipt date, no default: all dates), `q` (at most 50 characters), `awaitingConfirmation` (`true` or `false`, A2).
- **Sortable fields:** `receiptDate`, `number`, `amount`; default `-receiptDate` (receipt date descending, then number descending, then `id`).
- **Indexes:** `receiptDate` is served by `receipt_date_idx`, `number` by `receipt_number_key`, `amount` by `receipt_amount_idx`; the customer filter by `receipt_customer_idx`, the bank account filter by `receipt_bank_account_idx`; the status and form filters and `q` read the tenant's receipts (a few thousand a year; plans with the migration `sal_receipt`); `awaitingConfirmation=true` by the partial index `receipt_cheque_waiting_idx` (migration `sal_receipt_cheque_confirmation`).
- Items carry the receipt's shape (no `applications`); `bankAccount` only for `bank.read` (the shape, above).

**Counts:** none (`hasNext`): the list grows with the company and its filters are free (`backend/CLAUDE.md`, "Counts").

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193e7c4-3c00-7a10-8c01-000000000r01", "number": "REC-2026-000001", "status": "CONTABILIZADO",
               "customer": { "id": "…", "code": "CLI-2026-000002", "legalName": "Corporación Hotelera del Lago, S.A.", "nit": "56781234", "status": "ACTIVO" },
               "receiptDate": "2026-11-25", "currency": "GTQ", "form": "TRANSFERENCIA",
               "bankAccount": { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial", "accountNumber": "000-123456-7", "active": true },
               "debitAccount": { "id": "…", "code": "111020101", "name": "Banco Industrial, S.A." },
               "reference": "TRF-551203", "amount": 1400000, "applicationCount": 2, "notes": null,
               "entry": { "id": "…", "number": "IN-2026-000004", "status": "POSTED" }, "reversal": null, "chequeConfirmation": null,
               "recordedBy": { "id": "…", "name": "Tesorería Demo" }, "voidReason": null, "voidedAt": null, "voidedBy": null,
               "version": 1, "…": "the standard fields" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-007-01 | List on screen | In the first demo company, a receipt the spec records as the treasurer with a reference unique to the run, of a credit sale the spec issues as the seller | The accountant (`contador@example.test`) opens "Cobros"; searches the reference | The row with its number, customer, form, amount and "Contabilizado" | A row opens the receipt's page; the auditor sees the list and no "Registrar cobro"; the seller has no "Cobros" in the menu; in `finally` the finance manager voids the receipt and the sale | e2e |
| TC-SAL-007-02 | Body and default order | Three receipts: two dated today (numbers 000002 and 000003), one yesterday | `GET /receipts` | `200`; 000003, 000002, then yesterday's | Every field of the shape; `entry` with its `IN` number; a cash receipt's `bankAccount` `null` and `debitAccount` the `CASH` role's account; `page.hasNext` false and no `total` | api |
| TC-SAL-007-03 | Sort and invalid sort | Receipts with different amounts, two with the same amount | `sort=amount`; `sort=-number`; `sort=customer` | Amounts ascending with the id as tie break; numbers descending; `400 SORT_FIELD_INVALID` with `params.allowed` | | api |
| TC-SAL-007-04 | Filters | Receipts of two customers, cash and into two bank accounts, one voided, on three dates | `customerId`; `status=ANULADO`; `form=EFECTIVO`; `form=TRANSFERENCIA&form=CHEQUE`; `bankAccountId`; `from`/`to`; `q` with part of a reference in lower case; `q=000002`; `size=1` | The matching rows each time | `hasNext` true with `size=1` and more rows | api |
| TC-SAL-007-05 | Invalid parameters | none | `status=APLICADO`; `form=TARJETA`; `customerId=abc`; `bankAccountId=abc`; `from=2026-13-01`; `from` after `to`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-SAL-007-06 | Tenant isolation and no permission | Receipts in tenants A and B; the seller (`sale.read`, no `receipt.read`) | `GET` as a user of B; with A's customer as `customerId`; as the seller | Only B's; no rows; `403 AUTH_FORBIDDEN` with `params.permission` `receipt.read` | A's numbers do not show | api |
| TC-SAL-007-07 | The bank account filter only for `bank.read` (E3, M1) | A deposit into a bank account; the accountant (`receipt.read` without `bank.read`) and the treasurer | `GET /receipts?bankAccountId=` as each | `403 AUTH_FORBIDDEN` with `params.permission` `bank.read`; `200` with the deposit | The refusal changes nothing | api |
| TC-SAL-007-08 | The cheques waiting (A2) | An unconfirmed cheque, a confirmed one, a voided unconfirmed one and a bank receipt | `awaitingConfirmation=true`; `false`; `yes` | Only the unconfirmed posted cheque; the other three; `400` | Each row's `chequeConfirmation`; the filter keeps the sort and the other filters | api |
| TC-SAL-007-09 | The filter on screen (A2) | A cheque receipt the spec records | The treasurer turns on "Solo cheques por confirmar", confirms the cheque, returns to the list | The receipt is listed, then it is not | The address keeps the filter | e2e |
