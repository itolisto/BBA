### UC-SUP-008: Deactivate or block a supplier

**Goal:** The logistics manager stops a supplier from being used: for no further purchases (INACTIVO) or because of a concern (BLOQUEADO).

**Description:** Moves an ACTIVO supplier to INACTIVO or BLOQUEADO with a required reason; the supplier keeps its data and history. A supplier with an outstanding payables balance cannot be stopped (BR-SUP-002): built with increment 6c-1 (E5), when supplier invoices exist (UC-PAY-003). `partners` cannot read the payables (they are `purchasing`'s, a module above it), so it declares `partners.api.SupplierHolds` and `purchasing` implements it from its stored `supplier_balance`, the pattern of `ledger.api.AccountHolds` (BR-TRE-007). The stop locks the supplier's row, as an invoice does (UC-PAY-003), so the two never cross. **Slice T-SUP** (designed 2026-12-08, the user's answer 2.9 a): a supplier with open orders cannot be stopped either (E6), asked through `SupplierHolds.openOrders` after the balance; open imports join with slice 16. **User decision 2026-12-08:** an invoice of its orders whose differences were rejected holds it too, as a waiting one does, until it is compared again or discarded (BR-SUP-002 as revised).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Inactivar o bloquear" on an active supplier's page |

**Preconditions:** Permissions `supplier.read` and `supplier.block`; the supplier is ACTIVO.

**Postconditions (Success):** Status INACTIVO or BLOQUEADO; `stopReason`, `stoppedAt`, `stoppedBy` set; `version` one higher; an `audit_event` `supplier.deactivate` (WARNING) with the status and the reason.

**Rules:** BR-SUP-002, BR-SUP-003, BR-APR-005

**Prototype:** `toggle` L5919-5927, `bba19ToggleSupplier` L6388. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Inactivar o bloquear" opens a dialog: "Inactivo · no permite nuevas compras" or "Bloqueado · revisión o riesgo", and "Motivo" (required); confirms with "Inactivar" or "Bloquear" |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/deactivate` with `{ "status": "INACTIVO" or "BLOQUEADO", "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; locks the supplier where the id and the version match; checks it is ACTIVO; asks `SupplierHolds` for its payables balance (E5, increment 6c-1), then for its open orders (E6, slice T-SUP) |
| 4 | System | In one transaction: sets the status and the stop fields, inserts the `audit_event` |
| 5 | System | Answers `200` with the supplier and the new `ETag` |
| 6 | Web | Shows "Se inactivó el proveedor." or "Se bloqueó el proveedor." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.block` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `status` missing or not INACTIVO or BLOQUEADO: `REQUIRED` or `NOT_ALLOWED_VALUE`; `reason` missing or blank: `REQUIRED`; over 500: `TOO_LONG` |

**E3: Wrong status** (at Step 3) `SUP_STATUS_INVALID` (BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not ACTIVO. Answers `409` with `params.status` |

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

**E5: Open payables** (at Step 3) `SUP_HAS_BALANCE` (BR-SUP-002), increment 6c-1

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier's payables balance (`partners.api.SupplierHolds`, implemented by `purchasing` from `supplier_balance`) is above 0, read while the supplier's row is locked. Answers `409` with `params.balance` (cents); nothing changes and no `audit_event` is written |
| 2 | Web | Says the supplier cannot be stopped while it has a balance in Cuentas por pagar, with the balance formatted |

Its test case is TC-PAY-003-25, written under UC-PAY-003: the test lives in `purchasing`, which implements `SupplierHolds` (a `partners` test cannot reach a module above it).

**E6: Open orders** (at Step 3) `SUP_HAS_OPEN_ORDERS` (BR-SUP-002), slice T-SUP

**E7: Open import files** (at Step 3, slice 16c) `SUP_HAS_OPEN_IMPORTS` (BR-SUP-002), `409`, `params.imports`: the supplier has import files `ABIERTO` or `CIERRE_SOLICITADO`; asked of `purchasing` with the open orders, in the same read under the supplier's lock. TC-SUP-008-70.

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier's balance is 0 but `purchasing` holds open orders of it, read while the supplier's row is locked (`SupplierHolds.openOrders`): orders in BORRADOR, PENDIENTE_REVISION or PENDIENTE_AUTORIZACION, orders APROBADA with a pending amount above 0, orders with a pending revision, and invoices of its orders neither posted nor discarded: waiting for the authorisation of their differences (BR-PAY-021) or with their differences rejected (DIFERENCIA_RECHAZADA, BR-PAY-022), until compared again or discarded (BR-PAY-023; user decision 2026-12-08). Answers `409` with `params.orders` (how many orders) and `params.waitingInvoices` (how many such invoices); nothing changes, no `audit_event`. INACTIVO and BLOQUEADO alike |
| 2 | Web | "El proveedor tiene {orders} órdenes de compra abiertas y {waitingInvoices} facturas por autorizar o con diferencia rechazada: no se puede inactivar ni bloquear mientras las tenga." Each part only when above 0, singular for 1 ("1 orden de compra abierta", "1 factura por autorizar o con diferencia rechazada", "mientras la tenga" when the total is 1); the sentence is built by `openWorkMessage` in `supplier-rules.ts` |

Its tests live in `purchasing` too (TC-SUP-008-05, written with stage 2 of slice T-SUP; TC-SUP-008-06, the rejected invoice, user decision 2026-12-08).

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/suppliers/{id}/deactivate`: synchronous. **`If-Match` required.** Body `{ "status": "INACTIVO" | "BLOQUEADO", "reason": "…" }`.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "3"`

```json
{ "status": "BLOQUEADO", "reason": "Reclamo por entregas incompletas en revisión." }
```

**Sample Response** `200`, `ETag: "4"`: the supplier with `status` `BLOQUEADO`, `stopReason` the reason, `stoppedBy` the caller.

**Error codes:** `VALIDATION_FAILED` (400), `SUP_STATUS_INVALID` (409), `SUP_HAS_BALANCE` (409, increment 6c-1), `SUP_HAS_OPEN_ORDERS` (409, slice T-SUP), `SUP_HAS_OPEN_IMPORTS` (409, slice 16c), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

E5 is tested by TC-PAY-003-25 (`UseCase-PAY.md`).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-008-01 | Block on screen | An active supplier of the second demo company | The logistics manager blocks it with a reason | The notice; "Bloqueado" and the reason on the page | "Reactivar" offered | e2e |
| TC-SUP-008-02 | Deactivated and blocked | Two active suppliers | `INACTIVO` with a reason; `BLOQUEADO` with a reason | `200` each | Stop fields set; `audit_event` `supplier.deactivate` WARNING with status and reason | api |
| TC-SUP-008-03 | Invalid body, wrong status | An active supplier; one under review | `{ "status": "BAJA" }`; `{ "status": "INACTIVO" }`; the second with a valid body | `400` with `NOT_ALLOWED_VALUE` and `REQUIRED`; `409 SUP_STATUS_INVALID` | | api |
| TC-SUP-008-04 | Stale version, no permission, not found | An active supplier | `If-Match: "0"`; as the reviewer; another tenant's id | `412`; `403` with `supplier.block`; `404` | | api |
| TC-SUP-008-70 | An open import file keeps its supplier from stopping (E7, BR-SUP-002; slice 16c; in `purchasing`) | A supplier from abroad with an `ABIERTO` import file | `INACTIVO` and `BLOQUEADO` | `409 SUP_HAS_OPEN_IMPORTS` with `params.imports` 1 | — | api |
| TC-SUP-008-05 | Open orders keep a supplier from stopping (E6, BR-SUP-002; slice T-SUP; in `purchasing`) | Active suppliers with no balance: one with a draft order; one with an approved order not invoiced; one whose order is wholly billed by an invoice waiting for the authorisation of its differences; one whose order is wholly billed by an invoice whose difference was rejected, with a revision pending; one whose only order was rejected at its review | `INACTIVO` and `BLOQUEADO` for each | `409 SUP_HAS_OPEN_ORDERS` with `params.orders` and `params.waitingInvoices` (1 and 0; 1 and 0; 0 and 1; 1 and 1, the rejected invoice counted since 2026-12-08) for the first four; `200` for the last | Nothing changes and no event on a refusal; a posted invoice would answer `SUP_HAS_BALANCE` first (E5) | api |
| TC-SUP-008-06 | A rejected invoice keeps its supplier from stopping until it is discarded (E6, BR-SUP-002 as revised by the user 2026-12-08; in `purchasing`) | An active supplier with no balance whose approved order is wholly billed by an invoice whose difference was rejected, no revision proposed | `INACTIVO` and `BLOQUEADO`; then the invoice discarded and both again; then the order cancelled and `INACTIVO` | `409 SUP_HAS_OPEN_ORDERS` with 0 and 1; after the discard `409` with 1 and 0 (the order it billed is open again); after the cancel `200` | The invoice `DIFERENCIA_RECHAZADA` before; no event on a refusal | api |
