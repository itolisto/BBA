### UC-PAY-007: See a supplier payment

**Goal:** The user reads a payment, the invoices it pays, its approval and its entry; the approver sees where the money goes.

**Description:** Returns the payment with its lines (each invoice with its balance now), its round, its entry and reversal, and, while it is pending and for who holds `payment.prepare` or `payment.approve`, the supplier's bank details (`payee`; user decision 2026-11-23). The page shows the header (Número, Proveedor, Cuenta bancaria and its ledger account, Método, Referencia, Fecha, Beneficiario, Observaciones, Total, Estado), the lines (Factura (CMP and serie-número, a link for a user with `supplier_invoice.read`), Fecha, Vence, Total, Saldo, Monto aplicado), the timeline (Preparado por, Aprobado or Rechazado por, with when and a rejection's reason), the entry's and the reversal's numbers as links (for a user with `journal.read`), a void's reason, who and when, and the actions the user may take in the payment's status: "Aprobar" and "Rechazar" (pending, `payment.approve`; UC-PAY-009, UC-PAY-011), "Anular pago" (posted, `payment.void`; UC-PAY-010). For the preparer, "Aprobar" and "Rechazar" are shown disabled with "Usted preparó este pago" (BR-APR-002), and "Anular pago" disabled with "Usted preparó este pago: debe anularlo otra persona." (BR-APR-007, UC-PAY-010 E9). While pending, the payee's bank details are shown, to the treasurer and the approver, with a "Datos bancarios verificados" tag or a warning when they are not verified; a reader with `payment.read` only (`CONTADOR`, `AUDITOR`) sees the payment without them.


**Revision 14b-5** (2026-12-11; BR-PAY-043): a line of kind `AJUSTE` carries `adjustment` (`account`, `side`, `description` and the dimensions) and no invoice and no advance; `payee` carries `bankCode` and `bankAccount` too, and `lineCount` counts the adjustments.
| Field | Value |
|---|---|
| Primary Actor | Payables reader |
| Trigger | Opens a payment from the list, from a supplier's or an invoice's page, or from its entry (UC-JRN-003) |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-002, BR-APR-005, BR-PAY-045

**Prototype:** none: the prototype has no payment page. Deliberate differences: rows of "Prototype parity", "Payments".

**Counts:** none.

**Revision 14b stage 1** (2026-12-11, BR-PAY-029): the answer adds `bankLot`, `referenceSetAt` and `referenceSetBy` (`{ id, name }`), all null until an ACH or electronic payment's reference is completed after posting (UC-PAY-025); `reference` is null for such a payment prepared without one. The page shows "Lote" beside the reference and offers "Completar referencia bancaria" (or "Cambiar referencia") on a posted ACH or electronic payment to a holder of `payment_reference.update`.

**Revision 14c-1** (2026-12-11, BR-PAY-045): each line carries `kind` (`APLICACION` or `ANTICIPO`); an `APLICACION` line names its `invoice` as before and `advance` null, an `ANTICIPO` line names its `advance` (`{ id, number, kind, advanceDate, amount, status, purpose }`) and `invoice` null, with ISR 0. The payment adds `bankAmount` (what leaves the bank: `total` less the ISR plus its advances); `total` stays the sum of the `APLICACION` lines, so a payment of advances alone has `total` 0. The page shows an advance's line as "Anticipo {number}" with its purpose, date and amount (TC-PAY-008-24 reads the answer).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a payment |
| 2 | Web | Sends `GET /api/v1/supplier-payments/{id}` |
| 3 | System | Reads the payment under RLS with its lines and their invoices (each invoice's balance through `supplier_payment_line_invoice_idx`), the supplier, the bank account and its stored ledger account, the round (`Approvals.history`), the entry's and the reversal's numbers (`Postings.states`), the names of who prepared, decided and voided it, and, while it is pending and the session holds `payment.prepare` or `payment.approve`, the supplier's bank details (`Suppliers.terms`, a read without a lock) |
| 4 | System | Answers `200` with the payment's shape plus `lines` and `payee`, and `ETag` |
| 5 | Web | Shows the page; the actions follow the status, the user's permissions and the round (`round.submittedBy` compared with the signed-in user; the API decides) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `payment.read`, whether or not the id exists |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: A rejected or voided payment** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Shows "Rechazado" with the reason, who and when (from the round), or "Anulado" with the reason, who and when and the reversal's number; no action is offered; `payee` is `null` |

**A2: The bank details are not verified** (at Step 5) (BR-PAY-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A pending electronic payment whose `payee.bankVerified` is false shows a warning that the approval will be refused until the supplier's bank details are verified (UC-PAY-009 E5) |

#### API Endpoint

`GET /api/v1/supplier-payments/{id}`: synchronous. Answers the payment's shape plus `lines` and `payee`. `ETag` is the version.

**Sample Response** `200`, `ETag: "1"`, the lines and the payee only

```json
{ "lines": [ { "lineNo": 1, "invoice": { "id": "…", "number": "CMP-2026-000001", "dteSeries": "A1B2C3D4", "dteNumber": "1234567890",
                                         "invoiceDate": "2026-11-02", "dueDate": "2026-12-02", "total": 649600, "balance": 649600, "status": "CONTABILIZADA" },
               "amount": 649600 },
             { "lineNo": 2, "invoice": { "id": "…", "number": "CMP-2026-000004", "dteSeries": "A1B2C3D4", "dteNumber": "1234567911",
                                         "invoiceDate": "2026-11-10", "dueDate": "2026-12-10", "total": 400000, "balance": 400000, "status": "CONTABILIZADA" },
               "amount": 200000 } ],
  "payee": { "beneficiary": "Distribuidora La Económica, S.A.", "bankName": "Banco Industrial", "bankAccountType": "MONETARIA",
             "bankAccountNumber": "000-654321-0", "bankVerified": true, "paymentMethod": "TRANSFERENCIA" } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-007-01 | Payment page on screen | A payment of two invoices the spec prepares as the treasurer | The treasurer opens it; then the finance manager | The header, the two lines with their balances, the payee's bank details with "Datos bancarios verificados", the timeline "Preparado por Tesorería Demo" | The treasurer sees "Aprobar" and "Rechazar" absent (no `payment.approve`); the finance manager sees both enabled; in `finally` it is rejected | e2e |
| TC-PAY-007-02 | Body with lines, round and entry | A payment of two invoices prepared by A and approved by B | `GET /supplier-payments/{id}` | `200`, `ETag` | Lines in order with each invoice's `balance` after the payment; `round` `APPROVED`, `stepCount` 1, `submittedBy` A, `closedBy` B; `decidedBy` B's name; `entry` `{ number: EG-…, status: POSTED }`; `payee` null (not pending) | api |
| TC-PAY-007-03 | The payee while pending | A pending payment of a supplier with bank details; then the supplier's beneficiary emptied as the owner role | `GET` it as the treasurer and as the finance manager; then again | `200` | `payee` with the supplier's bank details and `bankVerified` for both; then `beneficiary` the supplier's legal name | api |
| TC-PAY-007-04 | Not found, tenant isolation, no permission | A payment of tenant A; the reviewer of purchases (no `payment.read`) | `GET` it as a user of B; a random id; `abc`; as the reviewer | `404 RESOURCE_NOT_FOUND` three times; `403 AUTH_FORBIDDEN` with `payment.read` | | api |
| TC-PAY-007-05 | The payee only for who prepares or approves payments (user decision 2026-11-23) | A pending electronic payment; a reader with `payment.read` only (as `CONTADOR` and `AUDITOR`) | `GET` it as that reader; as the treasurer; as the finance manager | `200` each | `payee` `null` for the reader, with its lines and everything else; present for the other two | api |
