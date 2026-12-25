### UC-SAL-008: See a receipt

**Goal:** The user reads a receipt, the sales it collected and its entry.

**Description:** Returns the receipt with its applications (each sale with its balance now), its entry and reversal, who recorded it and, once voided, the reason, who and when. The page shows the header (Número, Cliente, Fecha, Forma, Cuenta (Caja or the bank account with its ledger account), Referencia, Monto, Estado, Observaciones), the applications (Factura (VTA and the DTE's serie-número, a link to UC-SAL-002), Fecha, Vence, Total, Saldo, Monto aplicado), the entry's and the reversal's numbers as links (for a user with `journal.read`, UC-JRN-003), a void's reason, who and when, and "Anular cobro" for a user with `receipt.void` while it is `CONTABILIZADO` (UC-SAL-010). **10a-2** (designed and built 2026-11-27; tested under UC-SAL-011, TC-SAL-011-10 and TC-SAL-011-16): a `DEVUELTO` receipt shows "Devuelto" with its return (Fecha, Motivo, Partida, who recorded it, its reconciliation's month, and the statement line for `bank.read`) and the history of voided returns; "Registrar cheque devuelto" (UC-SAL-011) for `receipt.return` on a `CONTABILIZADO` `CHEQUE` receipt; "Anular devolución" (UC-SAL-012) for `receipt.void` on a `DEVUELTO` one, disabled for the return's author; "Anular cobro" disabled while `DEVUELTO` with "El cheque fue devuelto: anule primero la devolución."; and, while `DEVUELTO`, a link "Bloquear cliente" to the customer's stop (UC-CLI-008) for `customer.block` (no stop happens by itself).

| Field | Value |
|---|---|
| Primary Actor | Receipts reader |
| Trigger | Opens a receipt from the list, from a customer's or a sale's page, or from its entry (UC-JRN-003) |

**Preconditions:** Permission `receipt.read`.

**Postconditions (Success):** none; a read.

**Revision 14f stage 1** (2026-12-11, BR-SAL-035): the receipt carries `vatWithheld` (cents, 0 when none) beside `amount`, and each application its `vatWithheld` `{ amount, certificateNumber, certificateDate }` or `null`; the page shows "IVA retenido" on the header and on each line that withholds (slice 14f stage 4).

**Rules:** BR-SAL-017, BR-SAL-022, BR-SAL-035, BR-APR-005, BR-SAL-053

**Prototype:** none: the prototype keeps the receipt (`S.cobros`, L1080-1085) and shows it nowhere. Deliberate differences: the parity table "Registrar cobro".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a receipt |
| 2 | Web | Sends `GET /api/v1/receipts/{id}` |
| 3 | System | Reads the receipt under RLS with its applications and their sales (each sale's balance through `receipt_application_sale_idx`), the customer, the bank account (only for `bank.read`), the debit account, the entry's and the reversal's numbers (`Postings.states`), and the names of who recorded and voided it |
| 4 | System | Answers `200` with the receipt's shape plus `applications`, and `ETag` |
| 5 | Web | Shows the page; "Anular cobro" follows the status and the user's permissions (the API decides), disabled with the reason for its recorder (BR-APR-007, UC-SAL-010 E9) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.read`, whether or not the id exists |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: A voided receipt** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Shows "Anulado" with the reason, who and when, and the reversal's number as a link; no action is offered; each sale's "Saldo" is its balance now, which no longer counts this receipt |

**Revision V344 T-REF part 5a** (2026-12-25, BR-SAL-053): a `CHEQUE` receipt answers `chequeConfirmation` (`fundsReleasedOn`, `confirmedAt`, `confirmedBy` `{id, name}`), or `null`; every other form `null`. The page shows "Fondos del cheque": "Sin confirmar", or the date the bank released them with who confirmed and when; on an `ANULADO` or `DEVUELTO` receipt what was confirmed stays as history, and one never confirmed shows nothing. On a posted cheque receipt a holder of `receipt.confirm_cheque` and `bank.read` sees "Confirmar fondos del cheque" (UC-SAL-068) or "Quitar confirmación" (UC-SAL-069). The test cases are UC-SAL-068's (TC-SAL-068-01, TC-SAL-068-02).

#### API Endpoint

`GET /api/v1/receipts/{id}`: synchronous. Answers the receipt's shape plus `applications`; `bankAccount` only for `bank.read` (the shape, above). `ETag` is the version.

**Sample Response** `200`, `ETag: "1"`, the applications only

```json
{ "applications": [ { "lineNo": 1, "sale": { "id": "…", "number": "VTA-2026-000001", "dteSeries": "SIM1A2B", "dteNumber": "1234567890",
                                              "saleDate": "2026-10-20", "dueDate": "2026-11-19", "total": 1100000, "balance": 0,
                                              "status": "EMITIDA", "felStatus": "CERTIFICADO" },
                      "amount": 1100000 },
                    { "lineNo": 2, "sale": { "id": "…", "number": "VTA-2026-000007", "dteSeries": "SIM1A2B", "dteNumber": "1234567931",
                                              "saleDate": "2026-11-10", "dueDate": "2026-12-10", "total": 550000, "balance": 250000,
                                              "status": "EMITIDA", "felStatus": "CERTIFICADO" },
                      "amount": 300000 } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-008-01 | Receipt page on screen | A receipt of two sales the spec records as the treasurer | The finance manager opens it from the list | The header, the two applications with their balances, the entry's number | The finance manager sees "Anular cobro"; the treasurer does not; a sale's link opens its page; in `finally` the receipt and the sales are voided | e2e |
| TC-SAL-008-02 | Body with applications and entry | A cash receipt of two sales, the second in part | `GET /receipts/{id}` | `200`, `ETag` | Applications in order with each sale's `balance` after the receipt (0 and the rest); `entry` `{ number: IN-…, status: POSTED }`; `bankAccount` `null`; `recordedBy` the recorder's name | api |
| TC-SAL-008-03 | A voided receipt | A receipt voided by the finance manager | `GET` it | `200` | `ANULADO` with `voidReason`, `voidedAt`, `voidedBy`; `entry.status` `VOIDED`; `reversal` with its `RV` number; each sale's `balance` back | api |
| TC-SAL-008-04 | Not found, tenant isolation, no permission | A receipt of tenant A; the seller (no `receipt.read`) | `GET` it as a user of B; a random id; `abc`; as the seller | `404 RESOURCE_NOT_FOUND` three times; `403 AUTH_FORBIDDEN` with `receipt.read` | | api |
| TC-SAL-008-05 | The bank account only for `bank.read` (2026-11-25) | A receipt by transfer into a bank account and a cash receipt; the treasurer (`bank.read`) and the accountant (`receipt.read` without `bank.read`) | `GET /receipts/{id}` and `GET /receipts` as each | `200` each | The treasurer's answers name `bankAccount` (id and name), the accountant's keep `form` `TRANSFERENCIA` and carry no `bankAccount` key, and since 2026-11-25 (M1) no `debitAccount` key, on the page and in the list; the treasurer's name `debitAccount` (the bank's ledger account); the cash receipt answers `bankAccount` `null` and its `debitAccount` (the cash account) to the accountant | api |
