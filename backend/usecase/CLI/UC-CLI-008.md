### UC-CLI-008: Deactivate or block a customer

**Goal:** The commercial manager stops a customer from being used: for no further sales (INACTIVO) or because of a concern (BLOQUEADO).

**Description:** Moves an ACTIVO customer to INACTIVO or BLOQUEADO with a required reason; the customer keeps its data and history. The consumer final is never stopped (BR-CLI-007). A customer with an open receivables balance cannot be stopped (BR-CLI-009, E5): `partners` cannot read the receivables (they are `sales`', a module above it), so it declares `partners.api.CustomerHolds` (as `SupplierHolds`: `balance(customerId)`, cents, read with the customer's row locked) and `sales` implements it with increment 7b; `partners` adds the balances of every holder, and with no holder the balance is 0. The stop locks the customer's row (`FOR UPDATE`, as every write of `partners.cli`), which a credit sale's `FOR NO KEY UPDATE` waits for (UC-SAL), so the two never cross.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Inactivar o bloquear" on an active customer's page |

**Preconditions:** Permissions `customer.read` and `customer.block`; the customer is ACTIVO.

**Postconditions (Success):** Status INACTIVO or BLOQUEADO; `stopReason`, `stoppedAt`, `stoppedBy` set; `version` one higher; an `audit_event` `customer.stop` (WARNING) with the status and the reason.

**Rules:** BR-CLI-001, BR-CLI-007, BR-CLI-009, BR-APR-005

**Prototype:** `bba29DeactivateClient` L6994. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Inactivar o bloquear" opens a dialog: "Inactivo · no permite nuevas ventas" or "Bloqueado · revisión o riesgo", and "Motivo" (required); confirms with "Inactivar" or "Bloquear" |
| 2 | Web | Sends `POST /api/v1/customers/{id}/stop` with `{ "status": "INACTIVO" or "BLOQUEADO", "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; locks the customer where the id and the version match; checks it is ACTIVO and not the consumer final; asks `CustomerHolds` for its receivables balance (E5) |
| 4 | System | In one transaction: sets the status and the stop fields, inserts the `audit_event` |
| 5 | System | Answers `200` with the customer and the new `ETag` |
| 6 | Web | Shows "Se inactivó el cliente." or "Se bloqueó el cliente." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.block` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-CLI-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `status` missing or not INACTIVO or BLOQUEADO: `REQUIRED` or `NOT_ALLOWED_VALUE`; `reason` missing or blank: `REQUIRED`; over 500: `TOO_LONG` |

**E3: Wrong status** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not ACTIVO. Answers `409` with `params.status` |

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

**E5: Open receivables** (at Step 3) `CLI_HAS_BALANCE` (BR-CLI-009), designed and coded with 7a; its holder and test with 7b

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer's receivables balance (`partners.api.CustomerHolds`, implemented by `sales` with 7b) is above 0, read while the customer's row is locked. Answers `409` with `params.balance` (cents); nothing changes and no `audit_event` is written |
| 2 | Web | Says the customer cannot be stopped while it has a balance in Cuentas por cobrar, with the balance formatted |

**7b-2** (designed with UC-SAL, 2026-11-25): the balance C-005 is lowered by each receipt and raised again by its void (UC-SAL-009, UC-SAL-010), so a customer collected in full can be stopped (TC-SAL-009-20); a receipt voided after the stop leaves the stopped customer with a balance, which this use case does not undo (UC-SAL-010 A3). Its test case is written with 7b-1, under the sales use case that creates a balance: TC-SAL-003-22 (UC-SAL-003), which lives in `integrations` (`SaleCustomerApiTest`), above `sales`, the module that implements `CustomerHolds` (a `partners` test cannot reach a module above it), as TC-PAY-003-25 for suppliers. The stop locks the customer `FOR UPDATE` and a credit sale `FOR NO KEY UPDATE` (`Customers.lock`), a cash sale `FOR SHARE`, each before anything that references the customer: they serialise and never deadlock.

**E6: The consumer final** (at Step 3) `CLI_FINAL_CONSUMER_FIXED` (BR-CLI-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is the consumer final. Answers `409`; nothing changes |
| 2 | Web | Its page offers no "Inactivar o bloquear" |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customers/{id}/stop`: synchronous. **`If-Match` required.** Body `{ "status": "INACTIVO" | "BLOQUEADO", "reason": "…" }`. The path is `stop` (the approved 7a list), where the supplier's is `deactivate`: the one action makes a customer inactive or blocked.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "3"`

```json
{ "status": "BLOQUEADO", "reason": "Cheques rechazados en revisión." }
```

**Sample Response** `200`, `ETag: "4"`: the customer with `status` `BLOQUEADO`, `stopReason` the reason, `stoppedBy` the caller.

**Error codes:** `VALIDATION_FAILED` (400), `CLI_STATUS_INVALID` (409), `CLI_HAS_BALANCE` (409, with 7b), `CLI_FINAL_CONSUMER_FIXED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

E5 is tested with 7b-1 by TC-SAL-003-22, in `integrations` (`integrations.sal.SaleCustomerApiTest`: an issue needs the simulated certifier, which `sales`' tests cannot reach).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-008-01 | Block on screen | An active customer of the second demo company | The commercial manager blocks it with a reason | The notice; "Bloqueado" and the reason on the page | "Reactivar" offered | e2e |
| TC-CLI-008-02 | Deactivated and blocked, no holder | Two active customers; no `CustomerHolds` implementation (`partners` alone) | `INACTIVO` with a reason; `BLOQUEADO` with a reason | `200` each (the balance is 0 with no holder) | Stop fields set; `audit_event` `customer.stop` WARNING with status and reason | api |
| TC-CLI-008-03 | Invalid body, wrong status | An active customer; one under review | `{ "status": "BAJA" }`; `{ "status": "INACTIVO" }`; the second with a valid body | `400` with `NOT_ALLOWED_VALUE` and `REQUIRED`; `409 CLI_STATUS_INVALID` | | api |
| TC-CLI-008-04 | Stale version, no permission, not found | An active customer | `If-Match: "0"`; as the reviewer; another tenant's id | `412`; `403` with `customer.block`; `404` | | api |
| TC-CLI-008-05 | The consumer final is never stopped | The company's consumer final | `INACTIVO` with a reason, as the administrator; as the owner role, set its status to INACTIVO | `409 CLI_FINAL_CONSUMER_FIXED`; the database refuses | Still ACTIVO; no audit event | api |
