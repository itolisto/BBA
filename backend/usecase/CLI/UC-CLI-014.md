### UC-CLI-014: Confirm a clean-up

**Goal:** The commercial manager stops, in one action and with one reason, the customers from before the segments that are no longer used.

**Description:** The chosen customers of the proposal (UC-CLI-013) become INACTIVO with the reason, each as by UC-CLI-008 (BR-CLI-015). All or none: one that owes, or is no longer in the proposal, refuses the whole confirmation and the refusal names each.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Dar de baja" on "Depuración de clientes", with the chosen customers and a reason, then confirms |

**Preconditions:** Permission `customer.block`.

**Postconditions (Success):** Each chosen customer INACTIVO, `stopReason` the reason, `stoppedAt` and `stoppedBy` set, `version` one higher, its `audit_event` `customer.stop` (WARNING, with `cleanup: true`); one `audit_event` `customer.cleanup` (WARNING) with the count and the reason.

**Rules:** BR-CLI-015, BR-CLI-001, BR-CLI-009, BR-APR-005

**Prototype:** V231 `ClientesAR` `depurar`. Deliberate differences: as UC-CLI-013; a reason, and a customer that owes is kept.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses customers, types the reason, clicks "Dar de baja (N)"; the confirmation names the count; confirms |
| 2 | Web | Sends `POST /api/v1/customers/cleanup` with `{ customerIds, reason }` and an `Idempotency-Key` |
| 3 | System | Locks the chosen customers `FOR UPDATE` in id order (the stop's lock, UC-CLI-008); checks each is ACTIVO, `ANTERIOR` and not the consumer final; reads their balances under the locks (`CustomerHolds`, one read) |
| 4 | System | In one transaction: each INACTIVO with the reason, its `audit_event`; then the `customer.cleanup` event |
| 5 | System | Answers `200` with `{ stopped, customers: [{ id, code, status, version }] }` |
| 6 | Web | "N clientes dados de baja"; the proposal is read again |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.block` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-CLI-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `customerIds` `REQUIRED`, `INVALID_FORMAT` (not an array), `TOO_SHORT` (none), `TOO_LONG` (over 500); `customerIds[n]` `INVALID_FORMAT` (not a UUID), `NOT_UNIQUE` (chosen twice), `REFERENCE_NOT_FOUND` (not a customer of the company, read under the lock of Step 3); `reason` `REQUIRED`, `TOO_SHORT` (under 5), `TOO_LONG` (over 200), `INVALID_FORMAT` (a line break or another control character) |

**E3: A customer cannot be stopped** (at Step 3) `CLI_CLEANUP_REFUSED` (BR-CLI-015, BR-CLI-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.customers` `[{ code, reason }]` by code, every chosen customer refused: `HAS_BALANCE` (it owes, whatever the session may read) or `STATUS` (not ACTIVO, no longer `ANTERIOR`, or the consumer final); nothing changes. The list's third reason, `PENDING_ROUND`, cannot happen: an ACTIVO customer has no open round (a change waiting for approval takes it out of ACTIVO, BR-CLI-004), so it is `STATUS` |
| 2 | Web | Marks them on the page; the user leaves them out and confirms again |

**E4: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-003 E4: the same key answers the stored answer |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customers/cleanup` with `{ "customerIds": ["…"], "reason": "…" }`: synchronous. **`Idempotency-Key` required.**

**Headers Required:** `Idempotency-Key`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Error codes:** `CLI_CLEANUP_REFUSED` (409), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-014-01 | Clean up on screen | The first demo company's seeded ACTIVO `ANTERIOR` customer kept for this test alone ("Ferretería El Clavo Ejemplo"; no other spec and no demo script uses it) | The manager chooses it, types a reason, "Dar de baja", confirms | "1 cliente dado de baja"; it leaves the proposal | Put back with "Reactivar" (UC-CLI-009) in `finally` | e2e |
| TC-CLI-014-02 | Stopped | Two ACTIVO `ANTERIOR` customers | The manager confirms both with a reason | `200`, `stopped` 2; each INACTIVO with the reason, version one higher | 2 `customer.stop` (`cleanup`), 1 `customer.cleanup` with 2; UC-CLI-009 brings one back ACTIVO | api |
| TC-CLI-014-03 | Refused by status, all or none | Chosen: one free `ANTERIOR`, one ACTIVO `INSTITUCIONAL`, one `ANTERIOR` BLOQUEADO, the consumer final | Confirm | `409 CLI_CLEANUP_REFUSED`, `params.customers` the last three `STATUS`, by code | The free one still ACTIVO; no event | api |
| TC-CLI-014-06 | Refused for a balance, all or none | Two ACTIVO `ANTERIOR` customers, one owing on a credit sale | Confirm both; void the sale; confirm again | `409`, the one that owes `HAS_BALANCE`; then `200`, `stopped` 2 | Both ACTIVO after the refusal; `integrations`' `SaleCustomerApiTest` | api |
| TC-CLI-014-04 | Body | | No ids; 501 ids; one id twice; `"x"`; a random id and another company's customer; a reason of 4, of 201 characters, of two lines; `{}` | `400` with `customerIds` `TOO_SHORT`, `TOO_LONG`, `customerIds[1]` `NOT_UNIQUE`, `customerIds[0]` `INVALID_FORMAT`, `REFERENCE_NOT_FOUND`, `reason` `TOO_SHORT`, `TOO_LONG`, `INVALID_FORMAT`, both `REQUIRED` | Nothing changed | api |
| TC-CLI-014-05 | Key and permission | A confirmed clean-up | Its key again; no key; as the reviewer | The same `200`, no second event; `400`; `403` | | api |
