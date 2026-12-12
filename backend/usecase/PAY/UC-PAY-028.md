### UC-PAY-028: See an advance

**Goal:** See one advance with its balance, the account it lives on and the payments that paid it.

**Description:** Designed and built with slice 14c-1 (2026-12-11; BR-PAY-045). Since stage b (BR-PAY-032, BR-PAY-046) the answer adds `applied` (what posted invoices apply), `isrToRecover` (the ISR withheld at those applications, which stays on the balance) and `invoices`, the live and voided invoices that name it (`id`, `number`, `status`, `invoiceDate`, `total`, `applied`, `isr`; by number), tested by TC-PAY-003-59 and TC-PAY-003-61; since stage c (BR-PAY-031) `refunded` (what its live refunds returned, which the balance subtracts) and `refunds`, its refunds in any status (`id`, `number`, `status`, `refundDate`, `amount`; newest first), tested by TC-PAY-033-01 and TC-PAY-034-01.

| Field | Value |
|---|---|
| Primary Actor | As UC-PAY-027 |
| Trigger | A row of "Anticipos" |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-PAY-045, BR-APR-005

**Prototype:** As UC-PAY-027.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/advances/{id}` |
| 2 | System | Reads the advance with its balance, supplier, branch, order, account, who recorded and who cancelled it, and the supplier payments whose lines name it (any status, by payment number) |
| 3 | System | Answers `200` with the advance and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not found** `RESOURCE_NOT_FOUND` (404): an unknown id or another company's (ADR-0004).

#### Alternative Flows

**A1: Paid, then its payment voided**: `PENDIENTE_PAGO` again with its `account` kept, both payments listed.

#### API Endpoint

`GET /api/v1/advances/{id}` (`getAdvance`): synchronous.

**Sample Response** `200`:

```json
{
  "id": "…", "number": "ANT-2026-000001", "kind": "PROVEEDOR",
  "supplier": { "id": "…", "code": "PRV-2026-000004", "name": "Repuestos, S.A.", "nit": "1234567" },
  "branch": { "id": "…", "code": "01", "name": "Central" },
  "advanceDate": "2026-12-11", "currency": "GTQ", "amount": 500000, "balance": 500000,
  "purpose": "Anticipo de compra de repuestos", "purchaseOrder": { "id": "…", "number": "OC-2026-000012" },
  "status": "PAGADO", "account": { "id": "…", "code": "112040105", "name": "Cuentas por Liquidar" },
  "cancelReason": null, "cancelledAt": null, "cancelledBy": null, "version": 2,
  "createdAt": "…", "createdBy": "…", "recordedBy": { "id": "…", "name": "…" }, "updatedAt": "…", "updatedBy": "…",
  "payments": [ { "id": "…", "number": "PAG-2026-000031", "status": "CONTABILIZADO", "paymentDate": "2026-12-11", "amount": 500000 } ]
}
```

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-028-01 | An advance with its payment, balance and account | An advance paid by a posted payment | `GET`; a random id; a user without `advance.read` | `200`; `404`; `403` | `PAGADO`, balance 500 000, account 112040105, the payment listed `CONTABILIZADO` | api |

---
