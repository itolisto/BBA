### UC-PAY-032: See an advance's refund

**Goal:** See one refund with its advance, the bank account it entered, its reference and its entry.

**Description:** Designed and built with slice 14c-1 stage c (2026-12-11; BR-PAY-031).

| Field | Value |
|---|---|
| Primary Actor | As UC-PAY-031 |
| Trigger | A refund on an advance's page |

**Preconditions:** Permission `advance.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-PAY-031, BR-APR-005

**Prototype:** As UC-PAY-031.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/advance-refunds/{id}` |
| 2 | System | Reads the refund with its advance (number, kind, its balance now), supplier, the payment that paid the advance, bank account, entry and reversal, who recorded and who voided it |
| 3 | System | Answers `200` with the refund and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not found** `RESOURCE_NOT_FOUND` (404): an unknown id or another company's (ADR-0004).

#### Alternative Flows

**A1: Voided**: `ANULADO` with its reason, who and when, its entry `VOIDED` and the reversal's number.

#### API Endpoint

`GET /api/v1/advance-refunds/{id}` (`getAdvanceRefund`): synchronous.

**Sample Response** `200`:

```json
{
  "id": "…", "number": "RAN-2026-000001", "status": "CONTABILIZADO",
  "advance": { "id": "…", "number": "ANT-2026-000004", "kind": "PROVEEDOR", "balance": 300000 },
  "supplier": { "id": "…", "code": "PRV-2026-000004", "legalName": "Repuestos, S.A.", "nit": "1234567", "status": "ACTIVO" },
  "payment": { "id": "…", "number": "PAG-2026-000031" },
  "bankAccount": { "id": "…", "name": "BI Monetaria", "bankName": "Banco Industrial", "accountNumber": "…", "active": true },
  "refundDate": "2026-12-11", "currency": "GTQ", "amount": 200000, "reference": "DEP-77", "statementLineId": null,
  "entry": { "id": "…", "number": "IN-2026-000012", "status": "POSTED" }, "reversal": null,
  "voidReason": null, "voidedAt": null, "voidedBy": null, "version": 1,
  "createdAt": "…", "createdBy": "…", "recordedBy": { "id": "…", "name": "…" }, "updatedAt": "…", "updatedBy": "…"
}
```

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-032-01 | A refund with its advance, payment, bank account and entry | A refund of 25 000 with `DEP-32` | `GET`; a random id; a user without `advance.read` | `200`, `ETag: "1"`; `404`; `403` | The advance's number, kind and balance 75 000; the payment; the bank account; GTQ; the amount and reference; `recordedBy` | api |

---
