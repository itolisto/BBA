### UC-PAY-038: See the payment settings

**Goal:** The accountant sees which account groups a payment's adjustment lines may not use.

**Description:** Designed and built with slice 14b-5 (BR-PAY-043). Answers the company's row, or the default with version 0 when none was ever saved.

| Field | Value |
|---|---|
| Primary Actor | Accountant, treasurer or finance manager |
| Trigger | The dialog "Ajustes de pago" on the payments list, and the payment form's adjustment lines |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** None; nothing is written.

**Rules:** BR-PAY-043

**Prototype:** V231 has no such setting; its adjustment lines refuse the bank's own accounts only (`institution115`, the payment modal).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Ajustes de pago" (a dialog on the payments list) |
| 2 | Web | Sends `GET /api/v1/payment-settings` |
| 3 | System | Reads the company's row; answers `200` with `excludedPrefixes`, `version` (0 without a row), `updatedAt`, `updatedBy` and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005) (`payment.read`).

**E2: A query parameter** [api] `QUERY_PARAM_INVALID`.

#### Alternative Flows

**A1: No row yet**: the default prefixes, version 0, no `updatedAt`.

#### API Endpoint

`GET /api/v1/payment-settings` (`getPaymentSettings`): synchronous, no pagination.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-038-01 | The default and the saved row | A company that never saved; then one that did | `GET` | `200` with the six default prefixes and `ETag: "0"`; after UC-PAY-039, the saved ones and `ETag: "1"` | `version`, `updatedBy` | api |
| TC-PAY-038-02 | Permission and parameters | A user without `payment.read`; a query parameter | `GET` | `403`; `400 QUERY_PARAM_INVALID` | | api |

---
