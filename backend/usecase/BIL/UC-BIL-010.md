### UC-BIL-010: Emit reviewed pre-invoices

**Goal:** The emitter turns reviewed pre-invoices into credit sales certified by FEL.

**Description:** Each named `REVISADA` pre-invoice is checked again (BR-BIL-010) and issued as a credit sale `VTA` through UC-SAL-003's own issue, in its own transaction: the customer, the contract (`contractId`, BR-BIL-012), the contract's branch, the sale date the invoice date (posted as BR-JRN-018 dates it), each line naming its contract line with the item, the billable hours (or the rental's quantity) as the quantity and the rate as the unit price, the description. Certification follows after the commit as for every sale (ADR-0018). Synchronous, at most 100 a request; the web sends larger selections in chunks of 100 (decision 15 of the 20-21 list). No `Idempotency-Key`: each pre-invoice carries its version, so a request sent twice emits nothing twice (the second finds it `EMITIDA`, E6, and its result names the sale). An emitted sale's void, collected or not (UC-SAL-004 A5, A7), frees the period.

| Field | Value |
|---|---|
| Primary Actor | Billing emitter |
| Trigger | "Emitir seleccionadas" on "Pre-facturas" filtered "Revisadas", or "Emitir" on a pre-invoice's page |

**Preconditions:** Permissions `billing.emit` and `sale.create`.

**Postconditions (Success):** For each emitted pre-invoice: a credit sale `EMITIDA` with `contract_id` and its lines' `contract_line_id`, its entry, the customer's balance raised (C-005), its certification outbox row (UC-SAL-003's postconditions); the pre-invoice `EMITIDA` with `sale_id`, version one higher; an `audit_event` `billing_bill.emit`.

**Rules:** BR-BIL-010, BR-BIL-004, BR-BIL-012, BR-SAL-004, BR-SAL-005, BR-PRL-023, BR-NUM-002, BR-JRN-018, BR-APR-005

**Prototype:** V231 `emit49` L16695, `bba49EmitSelected` L16697-16705 (parity table).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Ticks reviewed pre-invoices and confirms; the dialog shows their count and total |
| 2 | Web | Sends `POST /api/v1/billing/bills/emit` with `{ bills: [{ id, version }] }` |
| 3 | System | Checks `sale.create` besides `billing.emit` (E1); validates the body (E2) |
| 4 | System | For each pre-invoice, in the request's order, in its own transaction: locks it `FOR UPDATE`; its version (E9) and status `REVISADA` (E6); the rate in force at the period's end of every line (E3) and the period's days still `VALIDADO` (E4), read as UC-BIL-004 steps 3 and 4 |
| 5 | System | Checks the contract in force and the customer `ACTIVO`, `INSTITUCIONAL`, with credit (E5) |
| 6 | System | Issues the sale through UC-SAL-003's issue (its lock order: the customer `FOR NO KEY UPDATE`, then the rest), the credit limit included (E7, BR-SAL-004); any other refusal of that path (E8) |
| 7 | System | Sets the pre-invoice `EMITIDA` with `sale_id`; writes the audit event; commits; then the sale's certification is attempted as UC-SAL-003's (its step 9 on), outside the pre-invoice's result |
| 8 | System | Answers `200` with `results`: `{ id, status: "EMITIDA", sale: { id, number, felStatus } }` or `{ id, error: { code, params } }` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `billing.emit`: `403` with `params.permission` = `billing.emit`; with it but without `sale.create`: `403` with `sale.create`; nothing emitted |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-BIL-009 E2; nothing emitted |

**E3: A rate changed** (at Step 4, per pre-invoice) `BIL_RATE_CHANGED` (BR-BIL-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code with `params.line` and `params.rate`, the rate in force now; the preparer rebuilds it (UC-BIL-008) and it is reviewed again |

**E4: Hours no longer validated** (at Step 4, per pre-invoice) `BIL_HOURS_NOT_VALIDATED` (BR-BIL-010, BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code with `from` and `to` (a check kept though `AttendanceHolds` keeps the period validated) |

**E5: The contract or customer cannot be billed** (at Step 5, per pre-invoice) `BIL_CONTRACT_NOT_BILLABLE` (BR-BIL-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code with `params.reason` `NOT_IN_FORCE`, `CUSTOMER_NOT_ACTIVE` (not `ACTIVO` or no longer `INSTITUCIONAL`) or `NO_CREDIT` (credit off) |

**E6: Not reviewed** (at Step 4, per pre-invoice) `BIL_STATUS_INVALID` (BR-BIL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code with `params.status`; an `EMITIDA` one also names its `sale` |

**E7: Above the credit limit** (at Step 6, per pre-invoice) `SAL_CREDIT_LIMIT_EXCEEDED` (BR-SAL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries UC-SAL-003 E7's code and params; the balance read is the open balance (BR-CLI-005) |

**E8: The sale's path refuses** (at Step 6, per pre-invoice)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code and params UC-SAL-003 raised (an inactive item, a system account missing, a period, the certifier not configured, a lock wait); its transaction rolls back and the pre-invoice stays `REVISADA` |

**E9: Version or not found** (at Step 4, per pre-invoice) [api] `VERSION_CONFLICT`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code |

#### Alternative Flows

**A1: The certifier rejects or is unreachable** (after Step 7) (ADR-0018, BR-BIL-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As any sale: a pending sale is completed by the worker; a rejected one is voided by the system, and its pre-invoice becomes `ANULADA` in that transaction (UC-SAL-004 A5), its extras back to `PENDIENTE` |

**A2: More than 100** (Web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends the selection in chunks of 100 one after the other, showing the progress, and lists every result at the end ("Emitidas", "No emitidas" with the reason in Spanish) |

#### API Endpoint

`POST /api/v1/billing/bills/emit` with `{ "bills": [ { "id": "…", "version": 4 } ] }`: synchronous; one transaction per pre-invoice; at most 100. `@RequiresPermission("billing.emit")` and `sale.create` checked by the service. Each emission is timed in the volume plan (100 a request).

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Response** `200`

```json
{ "results": [ { "id": "…", "status": "EMITIDA", "sale": { "id": "…", "number": "VTA-2026-000318", "felStatus": "CERTIFICADO" } }, { "id": "…", "error": { "code": "BIL_RATE_CHANGED", "params": { "line": 2, "rate": 11500 } } } ] }
```

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401); per pre-invoice `BIL_RATE_CHANGED`, `BIL_HOURS_NOT_VALIDATED`, `BIL_CONTRACT_NOT_BILLABLE`, `BIL_STATUS_INVALID`, `SAL_CREDIT_LIMIT_EXCEEDED`, UC-SAL-003's codes, `VERSION_CONFLICT`, `RESOURCE_NOT_FOUND`, `SERVICE_UNAVAILABLE`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-010-01 | Emitted on screen | TC-BIL-009-01's reviewed pre-invoice | "Emitir" | "Emitida" with its sale's number | The sale's page names the contract; its total equals the pre-invoice's | e2e |
| TC-BIL-010-02 | The sale it makes (BR-BIL-010, BR-BIL-012) | A reviewed pre-invoice of three lines dated the 15th | Emit it | `200`, `EMITIDA` | A credit sale dated the 15th at the contract's branch, `contractId` set, each line its contract line, quantity and price; the lines carry the contract's project and the item's business line; no co-signature; base and IVA equal the pre-invoice's; C-005 raised; `sale.issue` with `billBillId` | api |
| TC-BIL-010-03 | Each on its own (E3, E5, E6, E7) | Five reviewed: one fine; one whose rate changed; one whose customer was stopped; one above its credit; one already emitted | Emit the five | `200` | One sale; `BIL_RATE_CHANGED` with `rate`; `BIL_CONTRACT_NOT_BILLABLE` `CUSTOMER_NOT_ACTIVE`; `SAL_CREDIT_LIMIT_EXCEEDED`; `BIL_STATUS_INVALID` naming its sale; the four others unchanged | api |
| TC-BIL-010-04 | Sent twice | A reviewed pre-invoice | Emit it twice with the same version | The first `EMITIDA`; the second's result `BIL_STATUS_INVALID` naming the same sale | One sale | api |
| TC-BIL-010-05 | A void frees the period (BR-BIL-011, UC-SAL-004 A5) | An emitted pre-invoice with an extras line; its sale certified | Void the sale (another person); generate the period again | `200`; `201` | The pre-invoice `ANULADA`; its extras `PENDIENTE`, then billed by the new one | api |
| TC-BIL-010-06 | A rejection by the certifier (A1) | The simulated certifier set to reject | Emit | `200` with the sale `RECHAZADO` | The sale `ANULADA` by the system; the pre-invoice `ANULADA`; the period free | api |
| TC-BIL-010-07 | Permissions, body, tenancy | | As `VENTAS_REV`; with `billing.emit` and no `sale.create`; 101 bills; company B's id | `403` `billing.emit`; `403` `sale.create`; `400`; its result `RESOURCE_NOT_FOUND` | Nothing emitted | api |
| TC-BIL-010-08 | The plan at volume | 100 reviewed pre-invoices of 3 lines | Emit them | `200` | Each emission timed; under 300 ms each with the simulated certifier | api (volume) |
| TC-BIL-010-09 | The database keeps the sale and its pre-invoice together (BR-BIL-010, BR-BIL-012) | An emitted pre-invoice | As the owner role: the contract's customer-side data changed, its end or its line's end moved earlier, a rate dated before the sale, the pre-invoice annulled while its sale is live; each with the agreement function or the commit | Refused with the check's own text | `sale_contract_agrees`, `billing_bill_sale_agrees` and the deferred `billing_bill_sale_tg` | api |
| TC-BIL-010-10 | The worker's rejection (A1, UC-SAL-004 A5) | An emitted pre-invoice whose sale is pending (the certifier unreachable), then rejecting | The worker's run, with no person | `ANULADA` sale and pre-invoice | Nothing rolls back for want of a person; C-005 matches the sales | api |
| TC-BIL-010-11 | An institutional discount rate (BR-SAL-024) | The company's `INSTITUCIONAL` rate above 0 | Emit | `EMITIDA`, the sale's total the pre-invoice's | No segment discount on a contract sale | api |
