### UC-CLI-023: Replace a contract's lines

**Goal:** The sales assistant keeps a service contract's posts and rentals as the client signed them.

**Description:** Slice 20b (designed 2026-12-11, BR-BIL-005). The whole set of one contract's lines is replaced: a line sent with its `id` keeps its row and number and takes the new values, a line without one is added with the contract's next `number` (1 to n, never reused: payroll's attendance file names a post by the customer's code, the contract's reference and this number, `partners.api.CustomerContracts.linesByRef`), and a line left out is deleted or, when something names it, ended (A1). A line's kind and item never change once it exists (a different post is a new line). Rates are UC-CLI-024's: a new line has none until one is set, and is not billed until then (`BIL_CONTRACT_NOT_BILLABLE` `NO_RATE`). In place, outside the approval round, under the customer's lock and version, as UC-CLI-015.

| Field | Value |
|---|---|
| Primary Actor | Sales assistant |
| Trigger | "Editar puestos y rentas" on a contract of an institutional customer's page |

**Preconditions:** Permission `customer.update`; the customer `INSTITUCIONAL` and PENDIENTE_VALIDACION, PENDIENTE_APROBACION or ACTIVO; the contract not ended.

**Postconditions (Success):** The contract's lines are the set sent (ended ones kept); the customer's `version` one higher; an `audit_event` `customer.contract_lines` with the lines before and after.

**Rules:** BR-BIL-005, BR-CLI-016, BR-APR-005

**Prototype:** V231 has one service and one rate per client (`BT_CLIENTS` L12588) and no posts on the contract (`ar-contracts` L28350); deliberate (c-126 b): posts and rentals per contract.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Adds, changes or removes rows: Tipo (Puesto, Renta), Servicio (an item), Descripción, Horario, Horas por turno, Horas contratadas al mes (a post) or Cantidad por período (a rental), Desde, Hasta; saves |
| 2 | Web | Sends `PUT /api/v1/customers/{id}/contracts/{contractId}/lines` with `{ lines: [...] }` and `If-Match` the customer's version |
| 3 | System | Validates the body (E2); locks the customer `FOR UPDATE`; compares the version (E6); checks the segment and status (E2, E3) and the contract is the customer's and not ended (E6); reads the items of new lines `FOR SHARE` through `partners.api.ContractServices`, implemented by `inventory` (E4) |
| 4 | System | Checks the fields fit each kind (E4) and that the contract names a project once it has a `PUESTO` (E5) |
| 5 | System | Asks `partners.api.ContractReferences` about the lines left out (A1); writes the lines (update, insert with the next number, delete or end), the customer's version and the audit event |
| 6 | System | Answers `200` with the contract (UC-CLI-015's shape with its `lines`) and the new `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `customer.update` |

**E2: Invalid body or not institutional** (at Step 3) `VALIDATION_FAILED` (BR-BIL-005, BR-CLI-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `lines` `REQUIRED`, `TOO_LONG` (over 100); `lines[n].id` `INVALID_FORMAT`, `REFERENCE_NOT_FOUND` (not a line of the contract), `NOT_UNIQUE`; `lines[n].kind` `REQUIRED`, `NOT_ALLOWED_VALUE` (also a kind changed on a kept line); `lines[n].productId` `REQUIRED`, `REFERENCE_NOT_FOUND`, `NOT_ALLOWED_VALUE` (changed on a kept line); `lines[n].description` `TOO_LONG` (200); `lines[n].schedule` `TOO_LONG` (60); `lines[n].shiftHours` `OUT_OF_RANGE` (1 to 24 000); `lines[n].monthlyHours` `OUT_OF_RANGE` (1 to 744 000); `lines[n].quantity` `OUT_OF_RANGE` (1 to 1 000 000 000); `lines[n].validFrom`, `validTo` `INVALID_FORMAT`, `validTo` `OUT_OF_RANGE` (before `validFrom`, or outside the contract's dates); `lines` `NOT_ALLOWED_VALUE` with `params.segment` for a customer no longer `INSTITUCIONAL` |

**E3: Stopped or rejected** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-016, BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`, as UC-CLI-015 E5 |

**E4: A line does not fit its kind** (at Step 4) `CLI_CONTRACT_LINE_KIND_INVALID` (BR-BIL-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.line` (1-based in the body) and `params.reason`: `FIELDS` (a `PUESTO` without schedule, shift or monthly hours, or with a quantity; a `RENTA` without quantity, or with hours) or `NOT_SERVICE` (a new line's item not an active `SERVICIO`) |

**E5: Posts with no project** (at Step 4) `CLI_CONTRACT_PROJECT_REQUIRED` (BR-BIL-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.contract`: set the contract's project first (UC-CLI-015) |

**E6: Version, contract, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` for a customer of another company or a contract that is not the customer's; an ended contract `400` `contractId` `REFERENCE_INACTIVE` |

#### Alternative Flows

**A1: A referenced line left out is ended** (at Step 5) (BR-BIL-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A line that a post assignment, an attendance row, a pre-invoice or a sale names is kept with `valid_to` today (or its own earlier end) and its rates; one named by nothing is deleted with its rates; its number is never given again |

**A2: The page** (Web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The contract's card in "Contratos" lists "Puestos" (No., Servicio, Horario, Horas al mes, Tarifa vigente) and "Rentas" (No., Servicio, Cantidad, Tarifa vigente); an ended line marked "Terminado"; "Nueva tarifa" on a line for who holds `sale_price.update` (UC-CLI-024) |

#### API Endpoint

`PUT /api/v1/customers/{id}/contracts/{contractId}/lines` with `{ "lines": [ { "id": "…" | null, "kind": "PUESTO", "productId": "…", "description": "Garita principal", "schedule": "24x24", "shiftHours": 24000, "monthlyHours": 360000, "quantity": null, "validFrom": "2026-11-01", "validTo": null } ] }`: synchronous. **`If-Match` required:** the customer's version.

**Line (in the answer):** `id`, `number`, `kind`, `product` `{ id, code, name }`, `description`, `schedule`, `shiftHours`, `monthlyHours`, `quantity`, `validFrom`, `validTo`, `ended`, `rate` (the rate in force today `{ validFrom, rate }` or `null`), `version`.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Error codes:** `VALIDATION_FAILED` (400), `CLI_STATUS_INVALID` (409), `CLI_CONTRACT_LINE_KIND_INVALID` (422), `CLI_CONTRACT_PROJECT_REQUIRED` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-023-01 | Posts and a rental on screen | The demo institutional customer's contract with a project | The assistant adds a post and a rental, saves | The two lines on the contract's card | Numbers 1 and 2; "Tarifa vigente" empty | e2e |
| TC-CLI-023-02 | Replaced by id, numbers kept (BR-BIL-005) | A contract with lines 1, 2 and 3, none referenced | Line 1 changed, line 2 left out, a new line | `200` | Line 1 its row and number; line 2 deleted; the new line number 4; the customer's version one higher; one `customer.contract_lines` event | api |
| TC-CLI-023-03 | A referenced line is ended (A1) | Line 1 named by a post assignment (payroll), line 2 by a sale | Both left out | `200` | Both kept, `validTo` today, `ended`; their rates kept; the event lists them ended | api |
| TC-CLI-023-04 | Kinds and project (E4, E5) | A contract without a project; a `RENTA` item that is a good | A post without monthly hours; a rental with hours; a good as item; a post on the contract without a project | `422` `FIELDS`, `FIELDS`, `NOT_SERVICE`; `422 CLI_CONTRACT_PROJECT_REQUIRED` | Nothing changed | api |
| TC-CLI-023-05 | Body, kept lines, status, version, tenancy | A kept line of kind `PUESTO`; a stopped customer; another customer's contract | Its kind changed to `RENTA`; its item changed; 101 lines; the stopped customer's; `If-Match: "0"`; another customer's contract; company B's | `400` `NOT_ALLOWED_VALUE` twice; `400`; `409 CLI_STATUS_INVALID`; `412`; `404`; `404` | | api |
| TC-CLI-023-06 | The database keeps the lines | As the owner role | A line for a contract of a `SOCIO` customer; a number reused after a delete; a kind changed; a `PUESTO` with a quantity; a referenced line deleted | Each refused | | api |
| TC-CLI-023-07 | UC-CLI-015 as revised (E6, A2) | A contract named by a pre-invoice; another named by nothing; a contract with a post | Set frequency, branch and project; the post's contract without a project; leave out the first two | `200`; `422 CLI_CONTRACT_PROJECT_REQUIRED` with its reference; `200`: the first ended (`validTo` today), the second deleted | The audit event lists the ended and the deleted | api |
