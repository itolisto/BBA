### UC-SAL-024: Cancel a quote

**Goal:** A seller cancels a quote the customer will not take, keeping its number and the reason.

**Description:** Designed and built with slice 15a (2026-12-07, BR-SAL-030). An `ABIERTA` (or `VENCIDA`) quote that no live sale names becomes `ANULADA` with a reason; it is terminal and keeps its number. A quote whose sale was rejected or voided may be cancelled (the sale freed it, BR-SAL-031).

| Field | Value |
|---|---|
| Primary Actor | Seller |
| Trigger | "Anular" on the quote's page; writes the reason and confirms |

**Preconditions:** Permission `sale.create`. The quote `ABIERTA`, not converted.

**Postconditions (Success):** The quote `ANULADA` with `cancel_reason`, `cancelled_at`, `cancelled_by`, its version one higher; an `audit_event` `quote.cancel` (INFO) with the number and the reason.

**Rules:** BR-SAL-030, BR-SAL-031, BR-APR-005

**Prototype:** none (the prototype's quotes are never cancelled).

**Lock order:** the quote `FOR NO KEY UPDATE`, then the update.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Anular", the reason (required, up to 500), confirms |
| 2 | Web | Sends `POST /api/v1/quotes/{id}/cancel` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; locks the quote (E2); checks its version (E4) and its state (E3); sets it `ANULADA`; inserts the `audit_event` |
| 4 | System | Answers `200` with the quote and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `sale.create` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown id, another tenant's, or not a UUID: `404` |

**E3: Not open** (at Step 3) `SAL_QUOTE_STATUS_INVALID` (BR-SAL-030, BR-SAL-031)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Already `ANULADA`, or a live sale names it: `409` with `params.status` and, when converted, `params.sale`. The database refuses it too |

**E4: Stale version or no reason** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` without `If-Match`; `400` without a reason or with one over 500 |

#### Alternative Flows

**A1: A quote freed by its sale's void** (at Step 3) (BR-SAL-031)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its sale was voided (UC-SAL-004) or rejected (BR-SAL-013): the quote reads `ABIERTA` again and is cancelled as any other |

#### API Endpoint

`POST /api/v1/quotes/{id}/cancel`: synchronous. `@RequiresPermission("sale.create")`. **`If-Match` required.** `Idempotency-Key` not used: the version guards it. Body `{ "reason": "…" }` (1 to 500).

**Sample Request** `If-Match: "1"`

```json
{ "reason": "El cliente eligió otro proveedor." }
```

**Sample Response** `200`, `ETag: "2"`: the quote `ANULADA` with `cancelReason`, `cancelledAt` and `cancelledBy`.

**Error codes:** `SAL_QUOTE_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-024-01 | A cancel | An open quote | Cancel with a reason; again; an empty body | `200`; `409 SAL_QUOTE_STATUS_INVALID`; `400` | `ANULADA` with the reason, who and when; `quote.cancel` with the reason | api |
| TC-SAL-024-02 | Converted, then freed (E3, A1) | A converted quote | Cancel; void its sale (UC-SAL-004); cancel | `409`; `200`; `200` | The quote `ABIERTA` after the void | api |
| TC-SAL-024-03 | On screen | An open quote (the spec creates it) | "Anular", a reason, confirm | The page "Anulada" | The reason shown | e2e |

---
