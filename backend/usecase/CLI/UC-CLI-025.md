### UC-CLI-025: List service contracts

**Goal:** A reader sees every institutional customer's contracts with their posts, rentals and rates in force on a date.

**Description:** Slice 20b (designed 2026-12-11). The contracts of all customers in one list, each with its lines and the rate in force on `date` (BR-BIL-006), for the people who plan guards and billing (payroll's post assignment picks a post from it). Read-only, one statement for the contracts of a page and one for their lines and rates.

| Field | Value |
|---|---|
| Primary Actor | Reader (`customer.read`) |
| Trigger | "Contratos de servicio" in the sales group of the rail, or a post picker |

**Preconditions:** Permission `customer.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-005, BR-BIL-006, BR-CLI-016, BR-APR-005

**Prototype:** none: V231 shows contracts only on a customer's page (`contratos(c)` L28269).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/customer-contracts?date=&q=&customerId=&frequency=&inForce=` |
| 2 | System | Validates the parameters (E2); reads the page of contracts and their lines with the rate in force on `date` |
| 3 | System | Answers `200` with `items` (UC-CLI-015's contract shape with `customer` `{ id, code, legalName, status }` and `lines`) and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `customer.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A malformed date or id, `q` over 50 characters, an unknown frequency, `inForce` not `true`/`false`: `400` with `params.param`; an unknown sort; `size` above 200 |

#### Alternative Flows

**A1: Defaults** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `date` today in Guatemala; `inForce` `true` (the contracts and lines in force on `date`); `q` searches the reference, the unit and the customer's code and name, accents ignored |

#### API Endpoint

`GET /api/v1/customer-contracts`: synchronous. **Offset pagination** (`size` up to 200). Filters: `date`, `q`, `customerId`, `frequency`, `inForce`. Sortable: `reference`, `customer`; default the customer's legal name, then the reference and the id. A company has tens to hundreds of contracts (200 in the volume plan), sorted through `(tenant_id, customer_id, reference)`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-025-01 | Rates on a date and the ended | Two customers' contracts, one ended last month; a line with rates from the 1st and the 16th | No parameter on the 20th; `date` the 10th; `inForce=false` | `200` each | The ended contract only with `inForce=false`; the rate 11500, then 10500; the default order with its tie | api |
| TC-CLI-025-02 | Parameters, permission, tenancy | Company B's contracts | `frequency=SEMANAL`; `sort=rate`; without `customer.read`; as company A | `400`; `400`; `403`; none of B's | | api |
