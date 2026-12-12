### UC-PAY-029: Record an advance to a supplier or for an import

**Goal:** Purchasing records money the company will give a supplier ahead of its invoice, so treasury can pay it and accounting can apply it later.

**Description:** Designed and built with slice 14c-1 (2026-12-11; BR-PAY-045, c-25 a: "Compras registra"; c-27 a: an order's advance). The advance is recorded `PENDIENTE_PAGO` and posts nothing: it is paid by a supplier payment's `ANTICIPO` line (UC-PAY-008, UC-PAY-009), which debits the role `ADVANCES`. An advance for an import (`IMPORTACION`) names no order; slice 16 links it to its import file.

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant (or the accountant) |
| Trigger | "Nuevo anticipo" on "Anticipos" |

**Preconditions:** Permission `advance.create`. The supplier is `ACTIVO`.

**Postconditions (Success):** One advance `PENDIENTE_PAGO` with its `ANT` number; one `audit_event` `advance.create`.

**Rules:** BR-PAY-045, BR-PAY-014, BR-NUM-002, BR-APR-005

**Prototype:** As UC-PAY-027.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo anticipo": Tipo (Proveedor, Importación), Proveedor (active suppliers), Sucursal, Fecha (today), Monto (Q), Orden de compra (optional, the supplier's open orders, Proveedor only), Propósito; clicks "Registrar anticipo" |
| 2 | Web | Sends `POST /api/v1/advances` with an `Idempotency-Key` |
| 3 | System | Validates the body: `kind` `PROVEEDOR` or `IMPORTACION`; `supplierId`, `branchId` UUIDs; `advanceDate` from 2026-01-01 to today (Guatemala); `currency` `GTQ` when given; `amount` 1 to 1 000 000 000 000; `purpose` 1 to 500 characters on one line; `purchaseOrderId` only for `PROVEEDOR`; unknown fields refused |
| 4 | System | In one transaction: reads the order `FOR SHARE` when given (the company's, E3) |
| 5 | System | Reads the supplier and the branch `FOR SHARE` (the company's, the branch active; the order the supplier's, E3); checks the supplier `ACTIVO` (E4) and the order `APROBADA` or `FACTURADA_PARCIAL` (E5) |
| 6 | System | Takes the next `ANT` number of the advance date's year (`NumberSequences.next`, BR-NUM-002); inserts the advance; inserts the `audit_event` `advance.create` |
| 7 | System | Answers `201` with the advance, `Location` and `ETag: "1"` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`advance.create`).

**E2: Invalid body** `VALIDATION_FAILED` (BR-PAY-045): each fault of step 3 at once, with its field and code (`kind` `EMPLEADO` is `NOT_ALLOWED_VALUE` until slice 14c-2, `currency` other than `GTQ` until slice 16b).

**E3: A reference cannot be used** `VALIDATION_FAILED`: `REFERENCE_NOT_FOUND` on `supplierId`, `branchId` or `purchaseOrderId`; `REFERENCE_INACTIVE` on `branchId`; `REFERENCE_NOT_ALLOWED` on `purchaseOrderId` of another supplier (c-27 a); no number is taken.

**E4: Supplier not active** `PAY_SUPPLIER_NOT_ACTIVE` (422) (BR-PAY-014).

**E5: Order not open** `PAY_ORDER_NOT_OPEN` (409) with `params.status`.

**E6: Missing, replayed or reused key** [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`.

#### Alternative Flows

**A1: An import's advance** (`IMPORTACION`): no order; otherwise the same.

**A2: A replay** of the same key and body answers the stored `201`.

#### API Endpoint

`POST /api/v1/advances` (`createAdvance`): synchronous, `Idempotency-Key` required.

**Sample Request:**

```json
{ "kind": "PROVEEDOR", "supplierId": "…", "branchId": "…", "advanceDate": "2026-12-11", "amount": 500000,
  "purpose": "Anticipo de compra de repuestos", "purchaseOrderId": "…" }
```

**Sample Response** `201`: as UC-PAY-028, `status` `PENDIENTE_PAGO`, `balance` 0, `account` null, `payments` empty.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `PAY_ORDER_NOT_OPEN` (409), `PAY_SUPPLIER_NOT_ACTIVE` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-029-01 | Record an advance, numbered ANT of its year, pending payment | An approved order of the supplier | The sample with the order; an import's advance | `201`, `ETag: "1"`, `Location` | `ANT-YYYY-NNNNNN`; `PENDIENTE_PAGO`; balance 0; the order; account null; `recordedBy`; no payments; the counter at 1; the audit event `advance.create`; the import's kind | api |
| TC-PAY-029-02 | The body's faults | Another supplier's approved order | `EMPLEADO`; `USD`; an import with an order; tomorrow; amount 0; a blank purpose; unknown supplier and branch; the other supplier's order | `400 VALIDATION_FAILED` each, with its field and code | No number taken | api |
| TC-PAY-029-03 | A supplier not active, an order not open, permission | A blocked supplier; a draft order | Each; a user without `advance.create` | `422 PAY_SUPPLIER_NOT_ACTIVE`; `409 PAY_ORDER_NOT_OPEN`; `403` | | api |
| TC-PAY-029-04 | The database guards the advance | An advance `PENDIENTE_PAGO` | As the owner role: change its amount; set it `LIQUIDADO`; set it `PAGADO` with an account and no payment; delete it | Each refused | Still `PENDIENTE_PAGO` | api |
| TC-PAY-029-05 | Record on screen (slice 14c-1 stage d) | | The accountant's "Nuevo anticipo" from the rail's "Anticipos": supplier, branch, Q1,500.00, a purpose | The advance's page | The toast names the ANT number; "Pendiente de pago" with its note; amount 1,500.00, balance 0.00, no payment; the list shows it | e2e |

---
