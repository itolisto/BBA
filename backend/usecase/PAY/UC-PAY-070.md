### UC-PAY-070: List the DUCAs a payment to SAT may still pay

**Goal:** The treasurer preparing a payment to SAT of kind `DUCA` (UC-PAY-020 A2) chooses among the DUCAs of import files that no pending or posted payment holds.

**Description:** Designed and built with slice 16f (2026-12-12; gap G-30, BR-PUR-017, BR-PAY-030). Answers the live DUCAs (`CONTABILIZADA`) of the company that no payment to SAT, pending or posted, holds, newest first, at most 200 (no more are signalled; provisional): id, number, date, total (DAI plus IVA), the import file's id and number and the payable account the payment would debit.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (and every reader of payments) |
| Trigger | "Nuevo pago a SAT" with the kind "DUCA de importación", or "Pagar a SAT" on a DUCA's card |

**Preconditions:** Permission `payment.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-PUR-017, BR-PAY-030

**Prototype:** none (V231 has no DUCA payment).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/sat-payment-ducas` |
| 2 | System | Reads the company's live DUCAs not named by a pending or posted `sat_payment_line`, with their file and payable account |
| 3 | System | Answers `200` with `{ "items": [...], "page": {...} }` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.read`).

**E2: Any parameter** `QUERY_PARAM_INVALID` with `params.param`.

#### Alternative Flows

**A1: None to pay:** `items` is empty; the form says so.

#### API Endpoint

`GET /api/v1/sat-payment-ducas` (`listSatPayableDucas`): synchronous.

**Error codes:** `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-070-01 | The DUCAs to pay | A file with its DUCA, then a payment of it, then its rejection | `GET /api/v1/sat-payment-ducas` each time | The DUCA listed, not listed while the payment is pending, listed again once rejected; `400 QUERY_PARAM_INVALID` for any parameter | `items[*].id`, `total` | api |
