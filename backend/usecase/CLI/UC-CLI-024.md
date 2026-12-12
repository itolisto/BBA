### UC-CLI-024: Set a contract line's rate from a date

**Goal:** Someone who may set prices gives a post or a rental its rate from a date.

**Description:** Slice 20b (designed 2026-12-11, BR-BIL-006). A rate is dated, includes IVA (per hour for a post, per unit for a rental) and is added, never edited: the rate in force on a date is the latest starting on or before it. A new rate starts after the end of the line's last billed period (an emitted pre-invoice or a sale naming the line, asked through `partners.api.ContractReferences`); a reviewed pre-invoice not yet emitted is then refused at emission (`BIL_RATE_CHANGED`, UC-BIL-010) until rebuilt. Needs `sale_price.update` besides `customer.update` (c-64 a), checked by the service.

| Field | Value |
|---|---|
| Primary Actor | Sales assistant holding `sale_price.update` (in the demo profiles: `ADMIN`; `FIN_GER` holds `sale_price.update` without `customer.update`) |
| Trigger | "Nueva tarifa" on a contract line |

**Preconditions:** Permissions `customer.update` and `sale_price.update`; the customer `INSTITUCIONAL` and not stopped or rejected; the line not ended.

**Postconditions (Success):** One `customer_contract_rate`; the customer's version unchanged (a rate is append-only); an `audit_event` `customer.contract_rate` with the line, the date and the rate before and after.

**Rules:** BR-BIL-006, BR-APR-005

**Prototype:** V231 `BT_CLIENTS` L12588 (one rate per client, edited in place).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Types the rate and the date it starts; saves |
| 2 | Web | Sends `POST /api/v1/customers/{id}/contracts/{contractId}/lines/{lineId}/rates` with `{ validFrom, rate }` |
| 3 | System | Checks `sale_price.update` besides `customer.update` (E1); validates the body (E2); locks the customer `FOR UPDATE`; checks the line is the contract's and the contract the customer's (E5), the status (E3) |
| 4 | System | Asks `ContractReferences` for the end of the line's last billed period (E4); inserts the rate; writes the audit event |
| 5 | System | Answers `201` with the line (UC-CLI-023's shape) and `rates` (every rate, newest first) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005, BR-BIL-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `customer.update`: `403` with `params.permission` = `customer.update`; with it but without `sale_price.update`: `403` with `sale_price.update` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `validFrom` `REQUIRED`, `INVALID_FORMAT`, `OUT_OF_RANGE` (before the line's `validFrom` or after its `validTo`), `NOT_UNIQUE` (the line has a rate from that date); `rate` `REQUIRED`, `OUT_OF_RANGE` (1 to 100 000 000); an unknown field `UNKNOWN_FIELD`; the line ended `lineId` `REFERENCE_INACTIVE` |

**E3: Stopped, rejected or not institutional** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, as UC-CLI-015 E5; a customer no longer `INSTITUCIONAL` `400` `lineId` `NOT_ALLOWED_VALUE` with `params.segment` |

**E4: Before the billed periods** (at Step 4) `CLI_RATE_BEFORE_BILLED` (BR-BIL-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.billedThrough`, the end of the line's last billed period |

**E5: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: the customer of another company, a contract not the customer's, a line not the contract's |

#### Alternative Flows

**A1: A rate in the future** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `validFrom` after today is accepted; the line shows it under "Próximas tarifas" and the rate in force stays the current one until then |

#### API Endpoint

`POST /api/v1/customers/{id}/contracts/{contractId}/lines/{lineId}/rates` with `{ "validFrom": "2026-12-16", "rate": 11500 }`: synchronous. `@RequiresPermission("customer.update")` and `sale_price.update` checked by the service. No `If-Match` (append-only; the same date twice is `NOT_UNIQUE`).

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Error codes:** `VALIDATION_FAILED` (400), `CLI_STATUS_INVALID` (409), `CLI_RATE_BEFORE_BILLED` (422), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-024-01 | Rates by date | A post with no rate | Q105.00 from the 1st; Q115.00 from the 16th; Q120.00 from next month | `201` each | In force on the 10th 10500, on the 20th 11500; the third under "Próximas"; three `customer.contract_rate` events | api |
| TC-CLI-024-02 | Before the billed periods (E4) | The line billed through the 15th by an emitted pre-invoice; a sale naming it dated the 20th | From the 15th; from the 20th; from the 21st | `422 CLI_RATE_BEFORE_BILLED` `billedThrough` the 15th; then the 20th; `201` | | api |
| TC-CLI-024-03 | Permissions (E1) | | As `VENTAS_AUX` (no `sale_price.update`); as `FIN_GER` (no `customer.update`); as `ADMIN` | `403` `sale_price.update`; `403` `customer.update`; `201` | | api |
| TC-CLI-024-04 | Body, status, tenancy | A rate from the 1st; a stopped customer; an ended line | The 1st again; rate 0; the stopped customer's; the ended line's; company B's line | `400` `NOT_UNIQUE`; `400`; `409`; `400` `REFERENCE_INACTIVE`; `404` | The database refuses an update or delete of a rate as the application role | api |
| TC-CLI-024-05 | On screen | TC-CLI-023-01's post, as the admin | "Nueva tarifa" from today | "Tarifa vigente" shows it | | e2e |
