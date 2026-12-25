### UC-POS-002: See a cash session

**Goal:** The cashier, or who reads the money, sees everything a session counted, what it deposited and how it closed.

**Description:** Returns the session with its cash sales, card sales, cash receipts and deposits, its expected cash (computed now while open, frozen once closed) and its close. The page (`/ventas/caja/{id}`) shows the header (Número, Sucursal, Cajero, Apertura, Estado, and the close's time and who, and since slice 15b stage 4 "Faltante a cargo de", "Cajero" or "Empresa", for a closed shortage, `shortageBearer`, BR-POS-013, with, since stage 5, "Ver faltantes de cajeros" when the cashier bears it), the figures (Fondo inicial, Ventas en efectivo, Cobros en efectivo, since slice 15b stage 5 "Reintegros de faltantes" when above 0, Depósitos (−), Efectivo esperado; Ventas con tarjeta apart, "no forman parte del efectivo"; once counted Efectivo contado, Diferencia with "Faltante" or "Sobrante", Observaciones, who counted and the entry's number as a link for `journal.read`; once reviewed who confirmed it and why), and the tables: Ventas (Número, Hora, Cliente, Forma "Efectivo", "Tarjeta" or "Mixto" (with its two parts), Total, Efectivo recibido, Estado FEL; each a link to UC-SAL-002), Cobros en efectivo (Número, Hora, Cliente, Monto, Estado; each a link to UC-SAL-008), Depósitos (Fecha, Cuenta bancaria, Boleta, Monto, Estado "Pendiente de conciliación", Partida). On each deposit of an open session, "Anular depósito" (UC-POS-006) for a user holding `cash.read` and `cash.operate`, disabled for its author. For the session's cashier while it is open: "Registrar depósito" (UC-POS-004) and "Cerrar caja / arqueo" (UC-POS-005), the latter disabled with "Hay {n} venta(s) pendientes de certificar o de anular." while `pendingCertification` is above 0. For a holder of `cash.read` and `cash.operate` who is not its cashier: "Cerrar caja / arqueo" when the session is open and `cashierOrphaned` (UC-POS-005 A5), and "Revisar cierre" (UC-POS-007) when it is `EN_REVISION` and the caller neither opened nor counted it (disabled with the reason otherwise). While `EN_REVISION` the page says the close waits for review and no deposit can be recorded or voided. **10a-2** (designed and built 2026-11-27, backend and web; its test cases are UC-POS-010's, TC-POS-010-18): each deposit shows "Acreditado en su cuenta" (`credited`) and its corrections (Fecha, Tipo "Acreditado en otra cuenta", "Faltante" or "Sobrante", Cuenta for `bank.read`, Monto, Motivo, Estado, Partida, its reconciliation's month), and on a closed session's live deposit "Corregir depósito" (UC-POS-010) for a holder of `cash.read` and `cash.operate`, disabled for the session's cashier, and "Anular corrección" on each live correction (UC-POS-011), disabled for its author and the cashier. **Slice 14e** (BR-POS-015): each deposit also carries `inTransit`, its `status` `EN_TRANSITO` or `CONFIRMADO` for a deposit made from 14e on, `ageDays` while in transit and its `confirmations` (live and voided, UC-POS-021, UC-POS-022) in place of the reconciliation's state, which only an older deposit shows. On the page (stage 2) such a deposit's Estado reads "En tránsito" with "En tránsito hace {n} día(s)", or "Confirmado" with its live confirmation ("Acreditado por el banco" or "Sin acreditar", its date and its entry).

| Field | Value |
|---|---|
| Primary Actor | Cash reader |
| Trigger | Opens a session from "Caja", from the counter's header, or from its entries (UC-JRN-003) |

**Preconditions:** Permission `cash.read`, or `cash.operate` for one's own session.

**Postconditions (Success):** none; a read.

**Rules:** BR-POS-001, BR-POS-002, BR-POS-004, BR-POS-005, BR-POS-007, BR-POS-008, BR-POS-009, BR-POS-013, BR-APR-005

**Prototype:** POS38 "Liquidación de caja" (`renderCash38Html` L10991) and the classic tiles (L1976-2013). Deliberate differences: the parity tables "Caja" and "Caja y cierre".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a session |
| 2 | Web | Sends `GET /api/v1/cash-sessions/{id}` |
| 3 | System | Checks the session holds `cash.read`, or `cash.operate` and the session is its own (E1, E2); reads the session under RLS with its branch, the names of its cashier, closer and reviewer, for `cash.read` whether its cashier is orphaned (`auth.api.UserGrants`), its sales through `sale_cash_session_idx` (with their receivers' names; only for `sale.read`, L5), its receipts through `receipt_cash_session_idx` (with their customers), its deposits with their bank accounts, the entries' numbers (`Postings.states`), and while open its figures computed now; for the session's own cashier while open, the bank accounts a deposit may name (`BankAccounts.find`: active, GTQ) |
| 4 | System | Answers `200` with the session's shape plus `sales`, `receipts`, `cashDeposits`, `depositAccounts`, and `ETag` |
| 5 | Web | Shows the page; the actions follow the status, the caller and `pendingCertification` (the API decides) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session holds neither `cash.read` nor `cash.operate`. Answers `403` with `params.permission` = `cash.read`, whether or not the id exists |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004, BR-POS-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, is not a UUID, or, for a caller with `cash.operate` and not `cash.read`, is another person's session. Answers `404` |
| 2 | Web | Shows the not-found state with a link to "Caja" |

#### Alternative Flows

**A1: A document voided while the session was open** (at Step 5) (BR-POS-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The sale or receipt shows "Anulada" (or "Anulado") with its void's time; it is not in the figures; the page says its money was handed back from the drawer |

**A2: A closed session** (at Step 5) (BR-POS-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The figures as the close froze them, the count, the difference ("Cuadra", "Faltante de Q…", "Sobrante de Q…"), the notes and the entry; no action |

**A3: A document voided after the close** (at Step 5) (BR-POS-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Each listed document carries `voidedAfterClose`: true when it was annulled after the session's `closedAt` (the count's time, also while `EN_REVISION`) |
| 2 | Web | It shows "Anulada después del cierre"; the frozen figures still count it, and the note says its refund was paid outside the drawer |

**A4: The bank account of a deposit** (at Step 3) (BR-POS-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deposit names its bank account (`bankAccount`) for a session holding `bank.read` and for the session's own cashier, who chose it; to anyone else the key is absent and the web shows "Banco", as a sale's `receivedIn.bankAccount` (TC-SAL-002-05) |

#### API Endpoint

`GET /api/v1/cash-sessions/{id}`: synchronous. Access: `@AuthenticatedOnly`, decided by the service. Answers the session's shape plus:

- `sales`: `[{ id, number, createdAt, receiverName, receivedIn (CASH, CARD, since slice 15b stage 3 MIXED with its `cashAmount` and `cardAmount`, BR-POS-012, and since T-PRICE stage 5 CREDIT: a SOCIO's credit sale, which adds to none of the session's figures), total, cashTendered, cashAmount, cardAmount, status, felStatus, voidedAt, voidedAfterClose }]`, every sale the session counts, in `createdAt` order (a shift holds a few hundred at most); `null` when the caller does not hold `sale.read` (L5 of the fix round, as `receipts`). The figures `cashSales` and `cardSales` are in every answer.
- `receipts`: `[{ id, number, createdAt, customer: { id, code, legalName }, amount, status, voidedAt, voidedAfterClose }]` in `createdAt` order; `null` when the caller does not hold `receipt.read` (the pattern of UC-SAL-002's `receipts`), `[]` when there are none. The figure `cashReceipts` is in every answer.
- `cashDeposits`: `[{ id, version, depositDate, bankAccount: { id, name, bankName }, amount, slipReference, status, afterClose (made after the session's close, UC-POS-004 A3), entry: { id, number, status }, reversal: { id, number } or null, voidReason, voidedAt, voidedBy, createdAt, createdBy, reconciliation }]` in `createdAt` order, a voided one included (`ANULADO`, not counted); `bankAccount` per A4; `version` is the `If-Match` of UC-POS-006. `reconciliation` (designed and built with 10a stage 2, 2026-11-26, the user's decision; BR-POS-002 as revised): `{ year, month, statementStatus }` of the bank statement whose live match holds the deposit's entry (`ABIERTO` while that month's reconciliation is open, `CERRADO` once closed), read through `treasury.api.BankReconciliations`, else `null`; in every answer that lists the deposit, whoever reads it (it names no bank account, only the month) (accepted with the fix round of 10a, 2026-11-27, security review INFO-3: the month and its state, no bank detail, so not gated on `bank.read` as the bank account's name is), so the page shows "Conciliado {mes}" or "Pendiente de conciliación" (the web's change comes with 10a's screens). **10a-2** (designed and built 2026-11-27, backend and web): each deposit also carries `credited` (cents, what it still credits its own bank account, BR-POS-009) and `corrections` (UC-POS-010's correction shape, newest first, `[]` when none).
- `depositAccounts`: `[{ id, name, bankName }]`, the company's active bank accounts in GTQ in name order, only when the caller may deposit now: the session's cashier while it is `ABIERTA`, or, once `CERRADA` with `toDeposit` above 0, its cashier or a holder of `cash.read` and `cash.operate` (the list UC-POS-004 accepts); `null` otherwise. No account number, ledger account or balance.

`ETag` is the version (a sale, a receipt or a deposit does not change it; the close does).

**Sample Response** `200`, `ETag: "1"`, the lists only

```json
{ "sales": [ { "id": "…", "number": "VTA-2026-000210", "createdAt": "2026-11-26T15:10:00Z", "receiverName": "Consumidor Final",
               "receivedIn": "CASH", "total": 8500, "cashTendered": 10000, "status": "EMITIDA", "felStatus": "CERTIFICADO",
               "voidedAt": null, "voidedAfterClose": false } ],
  "receipts": [ { "id": "…", "number": "REC-2026-000041", "createdAt": "2026-11-26T16:00:00Z",
                  "customer": { "id": "…", "code": "CLI-2026-000002", "legalName": "Corporación Hotelera del Lago, S.A." },
                  "amount": 300000, "status": "CONTABILIZADO", "voidedAt": null, "voidedAfterClose": false } ],
  "cashDeposits": [ { "id": "…", "depositDate": "2026-11-26", "bankAccount": { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial" },
                  "amount": 1000000, "slipReference": "BOL-778812", "status": "PENDIENTE_CONCILIACION",
                  "entry": { "id": "…", "number": "IN-2026-000052", "status": "POSTED" }, "createdAt": "2026-11-26T18:30:00Z" } ],
  "depositAccounts": [ { "id": "…", "name": "BI Monetaria principal", "bankName": "Banco Industrial" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-POS-002-01 | Session page on screen | A session the spec opens as the seeded cashier with a float, a cash sale and a card sale at the counter, and a deposit | The cashier opens it from the counter's header | The figures (float, cash sales, deposits, expected; card sales apart), the two sales and the deposit with its entry's number | "Registrar depósito" and "Cerrar caja / arqueo" shown to the cashier; the treasurer sees the page without them; in `finally` the session is closed and the sales voided by the finance manager | e2e |
| TC-POS-002-02 | Body with documents and expected cash | An open session: float 50 000; cash sales 8 500 and 12 000; a card sale 30 000; a cash receipt 300 000; a deposit 100 000 | `GET /cash-sessions/{id}` as its cashier | `200`, `ETag` | `cashSales` 20500, `cardSales` 30000, `cashReceipts` 300000, `deposits` 100000, `expectedCash` 270500; the lists in order with their fields; `depositAccounts` the active GTQ bank accounts in name order and no number or ledger account; `pendingCertification` 0 | api |
| TC-POS-002-03 | Who sees it | Sessions of cashiers C1 and C2 (`CAJERO`); the accountant (`cash.read`) | `GET` C2's session as C1; as the accountant; C1's own as C1 | `404 RESOURCE_NOT_FOUND`; `200`; `200` | The accountant's answer has `depositAccounts` `null` (not its cashier) | api |
| TC-POS-002-04 | Bank accounts and receipts by permission (A4) | A session with a deposit and a cash receipt; its cashier (`CAJERO`: `receipt.read`, no `bank.read`), the treasurer (`bank.read`, `receipt.read`), the accountant (`cash.read`, `receipt.read`, no `bank.read`) | `GET` as each | `200` each | The cashier and the treasurer get `cashDeposits[0].bankAccount`; the accountant's has no `bankAccount` key; `receipts` listed for the three; a `VENTAS_AUX` cashier's own session answers `receipts` `null` and `cashReceipts` a figure | api |
| TC-POS-002-05 | Voided documents (A1, A3) | An open session with two cash sales; one voided by the finance manager while it is open; then the session closed; then the other voided | `GET` after each step | `200` | While open the first is `ANULADA` and out of `cashSales`; after the close the frozen `cashSales` is the second's total; after its void it is still frozen and the second has `voidedAfterClose` true | api |
| TC-POS-002-06 | Not found, tenant isolation, no permission | A session of tenant A; a user with neither code | `GET` it as a treasurer of B; a random id; `abc`; as the user with neither | `404 RESOURCE_NOT_FOUND` three times; `403 AUTH_FORBIDDEN` with `cash.read` | | api |
| TC-POS-002-07 | The sale and the receipt name their session (UC-SAL-002, UC-SAL-008) | A cash sale and a cash receipt counted in a session; a sale on a bank account | `GET /sales/{id}` and `GET /receipts/{id}` of each | `200` | The counted ones carry `cashSession` `{ id, number }`, the sale's also its `status` (V344 T-REF stage 1); the bank sale `cashSession` `null`; a card sale `receivedIn` `{ kind: "CARD" }`; a cash sale with `cashTendered` 10000 answers `change` 1500 for a total of 8500 | api |
| TC-POS-002-09 | A deposit's reconciliation (10a stage 2) | A session with two deposits; a statement with a line for each | `GET` before any match; after the first deposit is matched; after the month's close; as the auditor, the accountant (no `bank.read`) and the cashier | `200` each | `reconciliation` `null` for both before; then `{ 2026, 11, ABIERTO }` for the first and `null` for the second, for each reader; after the close `CERRADO` | api |
| TC-POS-002-08 | Sales by permission and the orphaned cashier (L5, BR-POS-008; fix round) | A session of cashier C1 with a cash sale; a user with `cash.read` and no `sale.read` (a test profile); the accountant | `GET` as each; then C1 set inactive; then active again with a profile without `cash.operate` | The first `sales` `null` with `cashSales` a figure; the accountant's `sales` listed and `cashierOrphaned` `false`, then `true` twice | C1's own answer has `cashierOrphaned` `null` | api |
