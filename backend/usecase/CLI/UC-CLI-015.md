### UC-CLI-015: Replace an institutional customer's contracts

**Goal:** The sales assistant keeps an institutional customer's contracts as the client signs them.

**Description:** The whole set of the customer's contracts is replaced (BR-CLI-016): a contract whose reference is already the customer's keeps its row and takes the new values, a new reference is added, a reference left out is deleted. In place, outside the approval round; the customer's version rises. **Revised with slice 20b** (designed 2026-12-11, BR-BIL-005): a contract also has a billing `frequency`, a `branchId` and a `projectId` (required once it has a `PUESTO` line, E6), and a contract left out that something names (a post assignment, an attendance row, a pre-invoice or a sale, asked through `partners.api.ContractReferences`) is ended (`valid_to` today, A2), never deleted; its lines are UC-CLI-023's.

| Field | Value |
|---|---|
| Primary Actor | Sales assistant |
| Trigger | "Editar contratos" on an institutional customer's page, then saves |

**Preconditions:** Permission `customer.update`; the customer is `INSTITUCIONAL` and PENDIENTE_VALIDACION, PENDIENTE_APROBACION or ACTIVO.

**Postconditions (Success):** The customer's contracts are the set sent; `version` one higher, `updatedAt` and `updatedBy` set; an `audit_event` `customer.contracts` with the set before and after.

**Rules:** BR-CLI-016, BR-BIL-005, BR-CLI-013, BR-APR-005

**Prototype:** V231 `ClientesAR` `ar-contracts` (L28350, L28367, L28384-28385). Deliberate differences: the reference unique per customer; the set saved in place by its own action on the customer's page, not inside the customer's form, so a contract never sends the customer back to approval (the approved list: "Contracts are saved in place (BR-CLI-016)"); since slice 21 a sale may name a contract (UC-SAL-003 A16) and a referenced contract is ended, not deleted.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the customer's page opens "Editar contratos", adds, changes or removes rows (Contrato, Línea de negocio, Unidad / placa, Desde, Hasta; since 20b Frecuencia de facturación, Sucursal, Proyecto), saves |
| 2 | Web | Sends `PUT /api/v1/customers/{id}/contracts` with `{ contracts: [...] }` and `If-Match` the customer's version |
| 3 | System | Locks the customer `FOR UPDATE` (UC-CLI-004's lock), compares the version, checks it is `INSTITUCIONAL` and in a status that allows it, reads the business lines (since 20b also the branches and projects) of the new or changed contracts `FOR SHARE` (active); since 20b checks a contract with a `PUESTO` line names a project (E6) |
| 4 | System | In one transaction: the contracts by reference (update, insert, and for a reference left out a delete, or since 20b an end when `ContractReferences` says something names it, A2), the customer's version, the `audit_event` |
| 5 | System | Answers `200` with the customer (UC-CLI-002's shape, with its contracts) and the new `ETag` |
| 6 | Web | "Se guardaron los contratos." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.update` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-CLI-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `contracts` `REQUIRED` or `TOO_LONG` (over 100); `contracts[n].reference` `REQUIRED`, `TOO_LONG` (40), `INVALID_FORMAT` (a line break), `NOT_UNIQUE` (twice in the set, ignoring case); `contracts[n].unit` `REQUIRED`, `TOO_LONG` (60); `contracts[n].businessLineId` `INVALID_FORMAT`, `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE` (checked only on a new contract or one that names another line: a kept contract whose line was deactivated since is not refused); `contracts[n].validFrom`, `validTo` `INVALID_FORMAT`; `contracts[n].validTo` `OUT_OF_RANGE` with `params.min` (before `validFrom`); since 20b `contracts[n].frequency` `NOT_ALLOWED_VALUE` (`QUINCENAL`, `MENSUAL` or `null`), `contracts[n].branchId` and `contracts[n].projectId` `INVALID_FORMAT`, `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE` (checked as the business line: on a new contract or a changed value), `contracts[n].branchId` `REQUIRED` when a frequency is set (a batch-billed contract's sales need their branch) |

**E3: Not an institutional customer** (at Step 3) `VALIDATION_FAILED` (BR-CLI-016)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `contracts` `NOT_ALLOWED_VALUE` with `params.segment` the customer's: a customer of another segment has no contracts to change (one that left `INSTITUCIONAL` keeps its own, read only) |

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

**E5: Stopped or rejected** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-016, BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`: an INACTIVO, BLOQUEADO or RECHAZADO customer's contracts do not change (reactivate it first, UC-CLI-009) |

**E6: A contract with posts names no project** (at Step 3) `CLI_CONTRACT_PROJECT_REQUIRED` (BR-BIL-005), slice 20b

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.contract` (its reference): a contract with a `PUESTO` line in the set must keep its `projectId` |

#### Alternative Flows

**A1: No contract** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Removes every row and saves: `contracts` `[]` deletes them all (since 20b: ends the ones something names, A2) |

**A2: A referenced contract left out is ended** (at Step 4) (BR-CLI-016 as revised, BR-BIL-005), slice 20b

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Asks `partners.api.ContractReferences` (payroll's post assignments and attendance rows, sales' pre-invoices and sales) for the contracts left out; each one named is kept with `valid_to` today (or its own earlier end) and its lines ended likewise; the others are deleted with their lines and rates. The audit event lists the deleted in its `before` and the ended in its `after` |
| 2 | System | A contract is ended when its `validTo` is today or earlier. An ended contract that something names is frozen: sent again unchanged it is kept, changed it is refused `400` `contracts[n].reference` `NOT_ALLOWED_VALUE` with `ended: true`; left out it stays as it is (built 2026-12-11) |
| 3 | Web | An ended contract stays in "Contratos" marked "Terminado" with its dates, read only, and the dialog sends it back unchanged |

#### API Endpoint

`PUT /api/v1/customers/{id}/contracts` with `{ "contracts": [ { "reference": "…", "businessLineId": "…" | null, "unit": "…", "validFrom": "YYYY-MM-DD" | null, "validTo": "YYYY-MM-DD" | null, "frequency": "QUINCENAL" | "MENSUAL" | null, "branchId": "…" | null, "projectId": "…" | null } ] }` (the last three since 20b, absent read as `null`): synchronous. **`If-Match` required:** the customer's version.

**Contract (in the answer, by reference):** `id`, `reference`, `businessLine` `{ id, code, name }` or `null`, `unit`, `validFrom`, `validTo`, `version`; since 20b `frequency`, `branch` `{ id, code, name }` or `null`, `project` `{ id, code, name }` or `null`, `ended` (true once its `validTo` is past) and `lines` (UC-CLI-023's shape, each with its rate in force today).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Error codes:** `VALIDATION_FAILED` (400), `CLI_CONTRACT_PROJECT_REQUIRED` (422, 20b), `CLI_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-015-01 | Contracts on screen | The first demo company's institutional customer with its two seeded contracts | The assistant "Editar contratos", adds one, saves | Three contracts on the page | The seeded two put back in `finally` | e2e |
| TC-CLI-015-02 | Replaced by reference | An institutional customer with contracts CT-A and CT-B | `[ct-a (changed unit), CT-C]`; then `[]` | `200`: CT-A's row kept with the new unit and text, its version 2, CT-B deleted, CT-C added; the customer's version one higher; then none | One `customer.contracts` event each, CT-B in the second's `before` only; the customer's status and round unchanged; the list carries no `contracts` | api |
| TC-CLI-015-03 | Body | | Two references differing only in case; a 41-character reference; no unit; `validTo` before `validFrom`; a date `01/05/2026` and a line `x`; an unknown and an inactive business line; `{}`; 101 contracts; then a kept contract whose line is deactivated, changed again, and a new one naming that line | `400` with each field's code | Nothing changed; the kept contract saves (`businessLine.active` false), the new one `REFERENCE_INACTIVE` | api |
| TC-CLI-015-04 | Segment, status, version, permission | A `SOCIO` customer; an institutional one, then INACTIVO; one awaiting validation | Replace the first's; the second's with `If-Match: "0"`, without it; as the reviewer; a random id; the pending one's; the stopped one's | `400` `contracts` `NOT_ALLOWED_VALUE` with `params.segment`; `412`; `428`; `403`; `404`; `200`; `409 CLI_STATUS_INVALID` | | api |
| TC-CLI-015-05 | The database keeps the contracts | As the owner | A contract for a `SOCIO` customer; a reference twice in other case; `valid_to` before `valid_from`; a reference with a leading space; as the application role, and then as the owner, a contract moved to another customer; as the owner, a change that does not raise the version by one (one that does passes); the customer moved out of `INSTITUCIONAL`, then its contract changed or deleted | Each refused | The moved customer's page still shows its contract; another company sees none (RLS) | api |
