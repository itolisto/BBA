# UseCase-BIL

## Module Overview

Batch billing ("Facturación masiva"): an institutional customer's service contracts (posts with their guards, and rentals, `UseCase-CLI.md`, UC-CLI-015 and UC-CLI-023..025) are billed for each billing period from the hours payroll verified (`UseCase-PRL.md`, BR-PRL-023). Each contract's period gets one pre-invoice ("pre-factura"): generated in a batch `FM` (BR-BIL-013), corrected with reasons, reviewed by another person, then emitted as a credit sale `VTA` through UC-SAL-003's own path and certified as any sale (ADR-0018). The customer's extra services ("servicios adicionales") are recorded as asked and billed on their own line only when covered. Backend module `sales`, package `sales.bil`; web area `sales`, "Facturación masiva" (`batch-billing`) in the rail's sales group, with the tabs "Cobertura", "Pre-facturas" and "Servicios adicionales".

Designed with slice 21 (2026-12-11), from the 20-21 list (`~/.claude/plans/v231-parity/lists/20-21-v231.md`) taken under the user's standing decision of 2026-12-11 (every open point takes the recommended option, provisional, reported after). Stage 21a: UC-BIL-001..009, UC-BIL-011..013 (no posting). Stage 21b: UC-BIL-010 with the sale naming a contract (UC-SAL-003 and UC-SAL-004 as revised, UC-SAL-046).

Not written yet, with where each belongs:

- The contract's own billing outside the batch: a sale naming a contract on "Nueva factura" is UC-SAL-003 A16 (21b).
- Credit notes against an emitted pre-invoice's sale: slice 15c (notes), not this module; until then a wrong sale is voided (UC-SAL-004) and its period billed again (BR-BIL-011).
- A schedule that generates or emits on its own: not designed; every step is a person's.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `billing_extra_service` | tenant, RLS (owner `sales`) | `contract_line_id` (a `PUESTO` line, a composite foreign key to `customer_contract_line`), `work_date`, `hours` (thousandths, 1 to 24 000), `reference` (the customer's request, 1 to 60 characters), `status` (`PENDIENTE`, `FACTURADO`, `CANCELADO`), `bill_id` (set while billed), `cancel_reason`, `recorded_by`, the standard columns |
| `billing_batch` | tenant, RLS (owner `sales`); append-only | `number` (`FM-YYYY-NNNNNN`, BR-NUM-002, BR-BIL-013, the year of the generation's business date in Guatemala, as built in 21a), `frequency`, `period_start`, `period_end`, `created_by`, `created_at` |
| `billing_bill` | tenant, RLS (owner `sales`) | The pre-invoice: `batch_id`, `contract_id`, `customer_id`, `period_start`, `period_end`, `invoice_date`, `description` (1 to 200), `status` (`BORRADOR`, `REVISADA`, `EMITIDA`, `DESCARTADA`, `ANULADA`), `total` (cents, IVA included), `generated_by`, `changed_by` (the set of people who changed or rebuilt it), `reviewed_by`, `reviewed_at`, `sale_id` (once emitted), `discard_reason`, the standard columns. One live per contract and period: the partial unique index `billing_bill_live_uq` over `BORRADOR`, `REVISADA` and `EMITIDA`. Its guard keeps the transitions of BR-BIL-004, `reviewed_by` out of `generated_by` and `changed_by` (BR-BIL-009), `sale_id` set exactly when `EMITIDA` or `ANULADA`; a pre-invoice takes its batch's period and its contract's customer; `changed_by` grows only into `BORRADOR`, and a discard sets no reviewer. The partial index `billing_bill_draft_idx` (`status = 'BORRADOR'`) serves UC-REP-004's count (`sales.api.BillsToReview`) |
| `billing_bill_line` | tenant, RLS (owner `sales`) | `bill_id`, `line_no`, `contract_line_id`, `kind` (`PUESTO`, `RENTA`, `ADICIONAL`), `contracted_hours`, `verified_hours`, `relief_hours` (the `RELEVO` part of the verified), `extra_hours` (an `ADICIONAL` line's extras of the period), `billable_hours` (thousandths; a `RENTA` line's quantity in `billable_hours`; the hours not null for `PUESTO` and `ADICIONAL`, all null for `RENTA`), `rate` (cents, IVA included, the rate in force at the period's end), `amount` (cents), `base`, `vat` (BR-SAL-005), `correction_reason`; its checks keep `billable_hours` between 0 and its bound; one line per pre-invoice, contract line and kind (`billing_bill_line_kind_uq`); a line is written only in the transaction that wrote its pre-invoice (the bill's `xmin`), so UC-BIL-007 and UC-BIL-008 update the pre-invoice first, in one update, and its lines after |

The sale side (`sale.contract_id`, `sale_line.contract_line_id`) is UC-SAL-003's (`UseCase-SAL.md`, "Entities", as revised with 21b).

What it reads and writes in other modules, through their `api` only:

- **`partners.api.CustomerContracts`** (declared and implemented by `partners`, 20b): a contract's lines, their rates in force on a date, its project, frequency and branch; read `FOR SHARE` while a pre-invoice is generated, rebuilt or emitted.
- **`partners.api.ContractReferences`** (declared by `partners`, 20b; `sales` implements its part): whether a pre-invoice or a sale names a contract or a line, and the end of a line's last billed period (UC-CLI-015 A2, UC-CLI-023 A1, UC-CLI-024 E4).
- **`payroll.api.VerifiedHours`** (declared and implemented by `payroll`, 20c): the validated hours per contract line and day, by kind (`TURNO`, `RELEVO`), and the state of each day of a range; the periods read are held `FOR SHARE` in the reader's transaction.
- **`payroll.api.AttendanceHolds`** (declared by `payroll`, implemented here): whether a live pre-invoice uses a period's hours, asked before a payroll period is reopened (UC-PRL-016 E4, `PRL_NOVELTIES_IN_USE` with `reason` `BILL`).
- **`numbering.api.NumberSequences`**: the series `FM` (BR-NUM-002, conflict 1 of the 20-21 list).
- **UC-SAL-003's path** (`sales.sal`, the same module): a pre-invoice's sale is issued by the sale service's own issue, never a copy.

**Counts:** none stored. The tabs' counts by status are a grouped read of `billing_bill` over a period (at most hundreds of rows per period: 200 contracts in the volume plan).

## Actors

| Actor | Description |
|---|---|
| Billing preparer | Records extra services, generates, corrects, rebuilds and discards pre-invoices (`billing.prepare`); profiles `VENTAS_AUX`, `OPE_JEF` (the extras) |
| Billing reviewer | Reviews pre-invoices another person generated and nobody else changed (`billing.review`); profile `VENTAS_REV` |
| Billing emitter | Emits reviewed pre-invoices (`billing.emit` with `sale.create`); profile `VENTAS_AUX` |
| Reader | Sees extra services, batches, pre-invoices and the coverage (`billing.read`): the profiles above and `COM_GER`, `CONTADOR`, `AUDITOR` |

The administrator holds every permission and is bound by segregation of duties like anyone (BR-APR-002). All grants are provisional (`PERMISSIONS.md`, standing decision of 2026-12-11).

## Prototype parity

V231 (`docs/prototype3/ASTRA_V231.html`), the module "Facturación masiva" (`menu49`); counts and behaviour only, no client data copied.

| V231 (element and line) | Here | Status |
|---|---|---|
| `BT_CLIENTS` L12588: demo clients each with one site, one service and one hourly rate | `customer_contract` with its lines and dated rates (UC-CLI-023, UC-CLI-024, BR-BIL-005, BR-BIL-006) | deliberate: posts and rentals per contract (c-126 b), rates dated and never edited in place |
| `btClientStats` L12660: per client, target hours against verified hours, billable the lesser, amount hours × rate | UC-BIL-004 step 5, UC-BIL-012, BR-BIL-001 | same computation per post and period; deliberate: the verified hours are payroll's validated attendance (BR-PRL-023), a relief counts as coverage |
| The tab "Cobertura por cliente": contracted, verified, coverage % per client | UC-BIL-012 | same per contract and post, for a range of at most one month |
| `buildDraft49` L16685: one draft per client and half-month, invoice date the 15th or month end | UC-BIL-004, BR-BIL-003, BR-BIL-008 | deliberate: one per contract and period of its frequency, only once the period's hours are validated; the batch numbered `FM-YYYY-NNNNNN` |
| `recalc49`: IVA added on top of the base | BR-SAL-005 | deliberate: rates include IVA, split per line (conflict #4, BR-BIL-002 superseded) |
| Draft editing, review with no creator check | UC-BIL-007, UC-BIL-008, UC-BIL-009, BR-BIL-009 | deliberate: only billable hours change the amount, each with a reason; the reviewer is neither the generator nor anyone who changed it |
| `emit49` L16695 and `bba49EmitSelected` L16697-16705: the rate checked again, the credit checked, a sale `VTA` per draft | UC-BIL-010, BR-BIL-010 | same checks; deliberate: through UC-SAL-003's own path, at most 100 per request, one transaction each, certified as any sale |
| `overrideBilling49` L16706 and `btBillingPanel` L16708: the panel reads a free-text `contrato` field | UC-BIL-006, UC-SAL-046, BR-BIL-012 | deliberate: the sale names the contract by id (`sale.contract_id`) |
| Extra services typed as a number of hours on the draft | UC-BIL-001..003, BR-BIL-007 | deliberate: recorded per post and day with the customer's reference, billed only when covered (c-127 b) |
| `ensureClients49` (V52 L8528): billing creates its clients `ACTIVO` with no approval | none | deliberate: not ported; a customer goes through approval (BR-CLI-001) |

---

## Use Cases by Actor

### Billing preparer Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-BIL-001 | Record an extra service | `POST /api/v1/billing/extra-services` | `billing.prepare` | BR-BIL-007, BR-BIL-005, BR-APR-005 |
| UC-BIL-003 | Cancel an extra service | `POST /api/v1/billing/extra-services/{id}/cancel` | `billing.prepare` | BR-BIL-007, BR-APR-005 |
| UC-BIL-004 | Generate a period's pre-invoices | `POST /api/v1/billing/batches` | `billing.prepare` | BR-BIL-001, BR-BIL-003, BR-BIL-004, BR-BIL-005, BR-BIL-007, BR-BIL-008, BR-BIL-013, BR-SAL-005, BR-PRL-023, BR-NUM-002, BR-APR-005 |
| UC-BIL-007 | Correct a pre-invoice | `PATCH /api/v1/billing/bills/{id}` | `billing.prepare` | BR-BIL-009, BR-BIL-003, BR-BIL-004, BR-SAL-005, BR-APR-005 |
| UC-BIL-008 | Rebuild a pre-invoice | `POST /api/v1/billing/bills/{id}/rebuild` | `billing.prepare` | BR-BIL-008, BR-BIL-001, BR-BIL-007, BR-BIL-009, BR-SAL-005, BR-PRL-023, BR-APR-005 |
| UC-BIL-011 | Discard a pre-invoice | `POST /api/v1/billing/bills/{id}/discard` | `billing.prepare` | BR-BIL-004, BR-BIL-007, BR-APR-005 |

### Billing reviewer Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-BIL-009 | Review pre-invoices | `POST /api/v1/billing/bills/review` | `billing.review` | BR-BIL-009, BR-BIL-004, BR-APR-002, BR-APR-005 |

### Billing emitter Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-BIL-010 | Emit reviewed pre-invoices | `POST /api/v1/billing/bills/emit` | `billing.emit` (with `sale.create`) | BR-BIL-010, BR-BIL-004, BR-BIL-012, BR-SAL-004, BR-SAL-005, BR-PRL-023, BR-NUM-002, BR-JRN-018, BR-APR-005 |

### Reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-BIL-002 | List extra services | `GET /api/v1/billing/extra-services` | `billing.read` | BR-BIL-007, BR-APR-005 |
| UC-BIL-005 | List batches | `GET /api/v1/billing/batches` | `billing.read` | BR-BIL-004, BR-BIL-013, BR-APR-005 |
| UC-BIL-013 | List pre-invoices | `GET /api/v1/billing/bills` | `billing.read` | BR-BIL-004, BR-APR-005 |
| UC-BIL-006 | See a pre-invoice | `GET /api/v1/billing/bills/{id}` | `billing.read` | BR-BIL-001, BR-BIL-008, BR-APR-005 |
| UC-BIL-012 | See the coverage by contract and post | `GET /api/v1/billing/coverage` | `billing.read` | BR-BIL-001, BR-PRL-023, BR-APR-005 |

---

## Use Cases

Every endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request". Their failures (`AUTH_UNAUTHENTICATED`, `CSRF_TOKEN_INVALID`, `AUTH_FORBIDDEN`) are listed once per use case and not described again. Amounts are cents, hours and quantities thousandths (ADR-0005); dates ISO.

**The pre-invoice's shape** (`BillResponse`): `id`, `batch` `{ id, number }`, `contract` `{ id, reference, unit }`, `customer` `{ id, code, legalName, nit }`, `periodStart`, `periodEnd`, `invoiceDate`, `description`, `status`, `total`, `base`, `vat`, `generatedBy`, `changedBy` (list), `reviewedBy`, `reviewedAt`, `sale` (`{ id, number, felStatus }` once emitted, the number only with `sale.read`), `discardReason`, `version`; on a single pre-invoice also `lines` (UC-BIL-006) and `extras`.

### UC-BIL-001: Record an extra service

**Goal:** The preparer records hours the customer asked for beyond a post's contract, so they are billed when covered.

**Description:** An extra service is the customer's request for a post on a day, kept with its reference (BR-BIL-007). It bills nothing by itself: the period's pre-invoice bills it only for the hours verified beyond the contracted ones (UC-BIL-004 step 5).

| Field | Value |
|---|---|
| Primary Actor | Billing preparer |
| Trigger | "Nuevo servicio adicional" on the tab "Servicios adicionales" of "Facturación masiva" |

**Preconditions:** Permission `billing.prepare`.

**Postconditions (Success):** One `billing_extra_service` `PENDIENTE`; an `audit_event` `billing_extra.record`.

**Rules:** BR-BIL-007, BR-BIL-005, BR-APR-005

**Prototype:** V231's drafts take the extras as a typed number of hours (parity table); no per-day record.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses the customer, the contract, the post, the day, the hours and the customer's reference; saves |
| 2 | Web | Sends `POST /api/v1/billing/extra-services` with an `Idempotency-Key` |
| 3 | System | Validates the body (E2); reads the line through `partners.api.CustomerContracts` `FOR SHARE`: a `PUESTO` line in force on the day, of an `INSTITUCIONAL` customer's contract (E3) |
| 4 | System | Checks that the contract's period holding the day has no `EMITIDA` pre-invoice (E4) |
| 5 | System | Inserts the extra service `PENDIENTE` and the audit event; answers `201` with it |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.prepare` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-BIL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `contractLineId` `REQUIRED`, `INVALID_FORMAT`, `REFERENCE_NOT_FOUND`; `workDate` `REQUIRED`, `INVALID_FORMAT`, `OUT_OF_RANGE` (before 2026-01-01 or after today in Guatemala); `hours` `REQUIRED`, `OUT_OF_RANGE` (1 to 24 000); `reference` `REQUIRED`, `TOO_LONG` (60), `INVALID_FORMAT` (a line break); an unknown field `UNKNOWN_FIELD` |

**E3: Not a post in force** (at Step 3) `VALIDATION_FAILED` (BR-BIL-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `contractLineId` `REFERENCE_NOT_ALLOWED` with `params.reason` `NOT_POST` (a `RENTA` line) or `NOT_IN_FORCE` (the line or its contract not in force on the day) |

**E4: The period is already billed** (at Step 4) `BIL_BILL_EXISTS` (BR-BIL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.bill`: an emitted pre-invoice cannot take it; once that sale is voided (BR-BIL-011) the extra may be recorded and billed again. A `BORRADOR` or `REVISADA` one does not refuse: a rebuild (UC-BIL-008) takes the extra |

**E5: Key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No key `400`; the same key with another body `422`; while the first runs `409`; the same key and body answer the stored `201` |

#### Alternative Flows

**A1: From the coverage** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Agregar servicio adicional" on a post's row of "Cobertura" (UC-BIL-012) opens the form with the customer, contract and post chosen |

#### API Endpoint

`POST /api/v1/billing/extra-services` with `{ "contractLineId": "…", "workDate": "2026-11-12", "hours": 8000, "reference": "Solicitud del cliente 118" }`: synchronous. **`Idempotency-Key` required.** Answers `201` with `id`, `contract` `{ id, reference }`, `line` `{ id, number, description }`, `customer` `{ id, code, legalName }`, `workDate`, `hours`, `reference`, `status`, `bill` (`null`), `recordedBy`, `version`.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Error codes:** `VALIDATION_FAILED` (400), `BIL_BILL_EXISTS` (409), `IDEMPOTENCY_IN_PROGRESS` (409), `IDEMPOTENCY_KEY_REUSED` (422), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-001-01 | Recorded on screen | The demo institutional contract with two posts | The preparer records 8 hours at the first post | The row on "Servicios adicionales" | "Pendiente", the reference shown | e2e |
| TC-BIL-001-02 | Recorded, and the key replayed | A post in force | Record it; the same key and body; the same key with 9 hours | `201`; the same `201`; `422 IDEMPOTENCY_KEY_REUSED` | One row, one `billing_extra.record` | api |
| TC-BIL-001-03 | Body and post (E2, E3) | A `RENTA` line; a post ended on the 10th | Each field wrong; the rental; the post on the 11th; tomorrow | `400` with each code, `NOT_POST`, `NOT_IN_FORCE`, `OUT_OF_RANGE` | Nothing written | api |
| TC-BIL-001-04 | An emitted period (E4) | The first quincena's pre-invoice `EMITIDA`; the second's `BORRADOR` | An extra on the 10th; one on the 20th | `409 BIL_BILL_EXISTS` with `bill`; `201` | | api |
| TC-BIL-001-05 | Permission and tenancy | A line of company A | As `VENTAS_REV`; as a user of B with `billing.prepare` | `403`; `400` `contractLineId` `REFERENCE_NOT_FOUND` | | api |

### UC-BIL-002: List extra services

**Goal:** A reader sees the extra services of a period, a contract or a customer and whether each is billed.

**Description:** The tab "Servicios adicionales". Read-only; one statement over `billing_extra_service` with the contract and line names from `partners.api.CustomerContracts`.

| Field | Value |
|---|---|
| Primary Actor | Reader (`billing.read`) |
| Trigger | The tab "Servicios adicionales" |

**Preconditions:** Permission `billing.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-007, BR-APR-005

**Prototype:** none (parity table).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/billing/extra-services?from=&to=&status=&contractId=&customerId=` |
| 2 | System | Validates the parameters (E2) and reads the page in one read-only transaction |
| 3 | System | Answers `200` with `items` (UC-BIL-001's shape, with `bill` `{ id, status }` when billed and `cancelReason`) and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A malformed date or id, `from` after `to`, more than 366 days, an unknown status: `400` with `params.param`; an unknown sort `400`; `size` above 200 `400` |

#### Alternative Flows

**A1: The default range** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `from` and `to`: the current month in Guatemala |

#### API Endpoint

`GET /api/v1/billing/extra-services`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filters: `from`, `to` (work dates), `status` (repeatable), `contractId`, `customerId`. Sortable: `workDate`, `reference`; default `workDate` descending, then the id. Served by `(tenant_id, work_date, id)` and `(tenant_id, contract_line_id, work_date)`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-002-01 | Filters and order | Five extras on three days, two on one day; one billed, one cancelled | No filter; `status=PENDIENTE`; `contractId`; `sort=reference` | `200` each | The default by day descending, the tie by id; the billed one names its pre-invoice | api |
| TC-BIL-002-02 | Parameters, permission, tenancy | Company B's extras | A bad date; 367 days; `sort=hours`; `size=201`; as a user without `billing.read`; as company A | `400` each; `403`; none of B's | | api |

### UC-BIL-003: Cancel an extra service

**Goal:** The preparer withdraws an extra service the customer cancelled or that was recorded by mistake.

**Description:** Only a `PENDIENTE` one is cancelled, with a reason (BR-BIL-007). A billed one is not: its pre-invoice is discarded (UC-BIL-011) or its sale voided first, which gives it back.

| Field | Value |
|---|---|
| Primary Actor | Billing preparer |
| Trigger | "Cancelar" on a row of "Servicios adicionales" |

**Preconditions:** Permission `billing.prepare`.

**Postconditions (Success):** The extra `CANCELADO` with its reason; its version one higher; an `audit_event` `billing_extra.cancel`.

**Rules:** BR-BIL-007, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Gives a reason and confirms |
| 2 | Web | Sends `POST /api/v1/billing/extra-services/{id}/cancel` with `{ reason }` and `If-Match` |
| 3 | System | Validates the body (E2); locks the extra `FOR UPDATE`; compares the version (E4); checks it is `PENDIENTE` (E3) |
| 4 | System | Sets it `CANCELADO` with the reason; writes the audit event; answers `200` with it and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.prepare` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` `REQUIRED`, `TOO_SHORT` (5), `TOO_LONG` (200); an unknown field `UNKNOWN_FIELD` |

**E3: Billed or cancelled already** (at Step 3) `BIL_EXTRA_BILLED` (BR-BIL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` (`FACTURADO` or `CANCELADO`) |

**E4: Version or not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` (another company's included) |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Closes the dialog; nothing is sent |

#### API Endpoint

`POST /api/v1/billing/extra-services/{id}/cancel` with `{ "reason": "El cliente retiró la solicitud." }`: synchronous. **`If-Match` required.** Answers `200` with UC-BIL-001's shape.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `VALIDATION_FAILED` (400), `BIL_EXTRA_BILLED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-003-01 | Cancelled, then refused | A pending extra; a billed one | Cancel the first; again; cancel the billed one | `200`; `409 BIL_EXTRA_BILLED` `CANCELADO`; `409` `FACTURADO` | One `billing_extra.cancel` | api |
| TC-BIL-003-02 | Body, version, tenancy | A pending extra at version 1 | No reason; `If-Match: "0"`; none; another company's id | `400`; `412`; `428`; `404` | Nothing changed | api |

### UC-BIL-004: Generate a period's pre-invoices

**Goal:** The preparer turns a billing period's verified hours into one pre-invoice per contract, in one batch.

**Description:** For a month, and for a quincena when the contracts bill by quincena, every due contract (or the ones named) gets its pre-invoice (BR-BIL-008), the batch numbered `FM-YYYY-NNNNNN` (BR-BIL-013). No posting: nothing leaves `sales` until emission (UC-BIL-010). A contract is due when its frequency matches, it is in force over part of the period, its customer is `INSTITUCIONAL` and it has no live pre-invoice of the period. Generations of one company are serialised by a transaction-level advisory lock.

| Field | Value |
|---|---|
| Primary Actor | Billing preparer |
| Trigger | "Generar pre-facturas" on the tab "Pre-facturas" |

**Preconditions:** Permission `billing.prepare`; payroll's periods of the billing period validated (UC-PRL-015).

**Postconditions (Success):** One `billing_batch` and one `billing_bill` `BORRADOR` per billed contract with its lines; the period's `PENDIENTE` extras of each billed post `FACTURADO` with the pre-invoice's id; an `audit_event` `billing_batch.generate`.

**Rules:** BR-BIL-001, BR-BIL-003, BR-BIL-004, BR-BIL-005, BR-BIL-007, BR-BIL-008, BR-BIL-013, BR-SAL-005, BR-PRL-023, BR-NUM-002, BR-APR-005

**Prototype:** V231 `buildDraft49` L16685 (parity table).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses the month and, for quincena contracts, the half (`Q1`, `Q2`), or "Mes" for monthly ones; optionally ticks some contracts; confirms |
| 2 | Web | Sends `POST /api/v1/billing/batches` with `{ month, half, contractIds }` and an `Idempotency-Key` |
| 3 | System | Validates the body (E2); takes the company's billing lock (a transaction-level advisory lock, `sales.billing-generation:` and the tenant); reads the due contracts, their lines and their rates in force at the period's end through `partners.api.CustomerContracts`, without a lock (the candidates) |
| 4 | System | Reads through `payroll.api.VerifiedHours`, holding payroll's periods `FOR SHARE`, the state of every day of the period (E3) and the verified hours per post and day, by kind, in one statement; never after a customer is locked. Then locks the due contracts' customers `FOR SHARE` in id order (`CustomerContracts.shareContracts`), reads the contracts, lines and rates again and checks each again; a post due now that the hours' read did not cover answers `503 SERVICE_UNAVAILABLE` (E6). Then locks the period's `PENDIENTE` extras of the due posts `FOR UPDATE` in id order. Lock order, built in 21a: billing lock, payroll's periods, customers, extras, the `FM` counter, the writes |
| 5 | System | For each contract: a `PUESTO` line's contracted hours (the monthly hours, half for a quincena), verified hours (`TURNO` and `RELEVO`), billable hours (the lesser, BR-BIL-001) and amount (round half up(billable × rate), BR-BIL-008); a `RENTA` line's quantity and amount; an `ADICIONAL` line per post with `PENDIENTE` extras in the period, billable min(extras, verified − contracted, never below 0) (BR-BIL-007); each line's base and IVA by BR-SAL-005; the invoice date the period's end (BR-BIL-003); the description "Servicios de seguridad {period} · {contract}" |
| 6 | System | Takes the batch's number (`NumberSequences.next("FM", year)`, the year of the generation's business date in Guatemala); inserts the batch, the pre-invoices `BORRADOR` with `generated_by`, their lines; marks the extras billed; writes the audit event |
| 7 | System | Answers `201` with the batch (UC-BIL-005's shape), its pre-invoices and `skipped` (each skipped contract with its reason, A1) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.prepare` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `month` `REQUIRED`, `INVALID_FORMAT` (`YYYY-MM`), `OUT_OF_RANGE` (before 2026-01 or a period that has not ended in Guatemala); `half` `NOT_ALLOWED_VALUE` (`Q1`, `Q2` or `null`); `contractIds` `TOO_LONG` (over 200), `TOO_SHORT` (an empty list; built in 21a: `null` asks for every due contract), `contractIds[n]` `INVALID_FORMAT`, `NOT_UNIQUE`, `REFERENCE_NOT_FOUND`; an unknown field `UNKNOWN_FIELD` |

**E3: Hours not validated** (at Step 4) `BIL_HOURS_NOT_VALIDATED` (BR-BIL-008, BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.from` and `to`, the first and last day of the period not `VALIDADO`; nothing is written |

**E4: A named contract cannot be billed** (at Step 3) `BIL_CONTRACT_NOT_BILLABLE` (BR-BIL-005, BR-BIL-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for a contract in `contractIds`: `422` with `params.reason` `NO_FREQUENCY` (none, or not the period's), `NOT_IN_FORCE`, `NO_LINES` (no line in force), `NO_RATE` (a line with no rate at the period's end), `CUSTOMER_NOT_ACTIVE` (the customer not `ACTIVO` or not `INSTITUCIONAL`) and `params.contract`; nothing is written. Without `contractIds` such contracts are skipped (A1) |

**E5: A named contract is billed already** (at Step 3) `BIL_BILL_EXISTS` (BR-BIL-004, BR-BIL-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Only for a contract in `contractIds`: `409` with `params.bill`, its live pre-invoice of the period |

**E6: Key and lock** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`, `SERVICE_UNAVAILABLE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-BIL-001 E5; a lock not taken within the lock timeout `503`; a post due after the customers' lock that the hours' read did not cover (a contract line added meanwhile) `503`, to be sent again |

#### Alternative Flows

**A1: Every due contract** (at Step 3) (BR-BIL-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `contractIds`: each contract of the period's frequency is billed or listed in `skipped` with `reason` `BILLED` (a live pre-invoice of the period), `NOT_IN_FORCE`, `NO_LINES`, `NO_RATE` or `CUSTOMER_NOT_ACTIVE` |

**A2: A period billed again** (at Step 3) (BR-BIL-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A contract whose pre-invoice of the period is `DESCARTADA` or `ANULADA` is due again; the new one is in the new batch |

**A3: Nothing to bill** (at Step 6) (BR-BIL-013)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | When every contract is skipped: `200` with `batch` `null` and `skipped`; no number is taken, nothing is written but the audit event |

**A4: The page** (Web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The dialog names the period's dates and the invoice date; the answer opens the tab "Pre-facturas" filtered by the batch and lists the skipped contracts with their reasons in Spanish |

#### API Endpoint

`POST /api/v1/billing/batches` with `{ "month": "2026-11", "half": "Q1", "contractIds": null }`: synchronous (200 contracts and 600 posts in the volume plan; `VerifiedHours` over a month in one statement). **`Idempotency-Key` required.**

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Response** `201`

```json
{ "batch": { "id": "…", "number": "FM-2026-000004", "frequency": "QUINCENAL", "periodStart": "2026-11-01", "periodEnd": "2026-11-15", "bills": 1, "total": 1846200 }, "bills": [ { "id": "…", "contract": { "id": "…", "reference": "CT-DEMO-01", "unit": "Sede central" }, "status": "BORRADOR", "invoiceDate": "2026-11-15", "total": 1846200 } ], "skipped": [ { "contract": { "id": "…", "reference": "CT-DEMO-02" }, "reason": "NO_RATE" } ] }
```

**Error codes:** `VALIDATION_FAILED` (400), `BIL_HOURS_NOT_VALIDATED` (409), `BIL_BILL_EXISTS` (409), `BIL_CONTRACT_NOT_BILLABLE` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `IDEMPOTENCY_KEY_REUSED` (422), `SERVICE_UNAVAILABLE` (503), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-004-01 | Generated on screen | The demo contract CT-HOTEL-01 (MENSUAL; two posts, one rental), its month September 2026 validated (seed 180) | "Generar pre-facturas" for September 2026, the whole month | The batch and its pre-invoice "Borrador" | The total equals the API's | e2e |
| TC-BIL-004-02 | The computation (BR-BIL-001, BR-BIL-003, BR-BIL-008) | Post A 360 h a month, 190 h verified in Q1 (a relief included); post B 360 h, 150 h verified; a rental of 2 units | Generate Q1 | `201` | A bills 180 h, B 150 h; amounts round half up; the rental 2 units; base and IVA per line add up to the total (BR-SAL-005); the invoice date the 15th; the second quincena's invoice date the month's last day | api |
| TC-BIL-004-03 | Extras (BR-BIL-007) | Post A as above with 12 h of extras in Q1; post B with 8 h | Generate Q1 | `201` | A's extras line 10 h (190 − 180), B's none (verified below contracted); both extras `FACTURADO` with the pre-invoice | api |
| TC-BIL-004-04 | Every contract, skipped and again (A1, A2, A3) | Three contracts: one billed, one with no rate, one due | Generate; again; discard the first's pre-invoice, generate again | `201` with one bill and two skipped; `200` `batch` `null`; `201` with the discarded contract | Numbers `FM-2026-000001` and `000002`, no gap | api |
| TC-BIL-004-05 | Refusals (E3, E4, E5) | One day of Q1 not validated; a named contract with no frequency; a named one billed | Generate each | `409 BIL_HOURS_NOT_VALIDATED` with `from`, `to`; `422` `NO_FREQUENCY`; `409 BIL_BILL_EXISTS` | Nothing written | api |
| TC-BIL-004-06 | Two generations at once; a reopening at once | A validated quincena | Two generations of it together; a generation and UC-PRL-016's reopening together | One `201`, the other `200` with the contract `BILLED`; the reopening refused `PRL_NOVELTIES_IN_USE` `BILL` or the generation `BIL_HOURS_NOT_VALIDATED` | One live pre-invoice per contract (`billing_bill_live_uq`) | api |
| TC-BIL-004-07 | Body, key, permission, tenancy | | A month not ended; `half` `Q3`; a contract twice; another company's contract; no key; as `VENTAS_REV` | `400` each; `400`; `403` | | api |
| TC-BIL-004-09 | One live pre-invoice per day (BR-BIL-004) | A contract's second fortnight billed live; the contract then made monthly | Generate the month, named and not; as the owner insert a monthly pre-invoice over the fortnight and a fortnight's pre-invoice of the now monthly contract | `409 BIL_BILL_EXISTS`; `200` with the contract `BILLED`; each refused by the database | The live check is by overlap, not by period start | api |
| TC-BIL-004-08 | The plan at volume | 200 contracts, 600 posts, 9 000 attendance rows a quincena | Generate a quincena | Under 2 s | `VerifiedHours` in one statement through `(tenant_id, contract_line_id, work_date)` | api (volume) |

### UC-BIL-005: List batches

**Goal:** A reader sees the batches generated and what each holds.

**Description:** Each batch with its period, its number and its pre-invoices counted by status with their totals (one grouped read).

| Field | Value |
|---|---|
| Primary Actor | Reader (`billing.read`) |
| Trigger | The tab "Pre-facturas", its batch selector |

**Preconditions:** Permission `billing.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-004, BR-BIL-013, BR-APR-005

**Prototype:** the earlier prototype's lot `FM-YYYYMM-half` (V52 L8550).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/billing/batches?from=&to=` |
| 2 | System | Validates the parameters (E2); reads the batches of the range and, for them, the pre-invoices grouped by status |
| 3 | System | Answers `200` with `items` (`id`, `number`, `frequency`, `periodStart`, `periodEnd`, `createdBy`, `createdAt`, `bills` by status `{ status, count, total }`) and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-BIL-002 E2 |

#### Alternative Flows

**A1: The default range** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The current year in Guatemala |

#### API Endpoint

`GET /api/v1/billing/batches`: synchronous. **Offset pagination** (`size` up to 200). Filters: `from`, `to` (period ends). Sortable: `number`, `periodEnd`; default `periodEnd` descending, then `number` descending and the id.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-005-01 | Order and counts | Two batches of one period, one of another; pre-invoices in four statuses | No filter | `200` | By period end, then number, descending; the counts and totals by status | api |
| TC-BIL-005-02 | Parameters, permission, tenancy | Company B's batch | A bad date; `sort=total`; without `billing.read`; as company A | `400`; `400`; `403`; none of B's | | api |

### UC-BIL-013: List pre-invoices

**Goal:** A reader finds the pre-invoices of a batch, a period, a status or a customer.

**Description:** The table of the tab "Pre-facturas", read in one statement over `billing_bill`. The reviewer's tray is this list filtered `status=BORRADOR`, and "Por atender" counts it (`BILLING_TO_REVIEW`, UC-REP-004 as revised by the payroll text).

| Field | Value |
|---|---|
| Primary Actor | Reader (`billing.read`) |
| Trigger | The tab "Pre-facturas" |

**Preconditions:** Permission `billing.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-004, BR-APR-005

**Prototype:** V231's drafts table (`btBillingPanel` L16708).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/billing/bills?batchId=&status=&customerId=&contractId=&from=&to=` |
| 2 | System | Validates the parameters (E2); reads the page |
| 3 | System | Answers `200` with `items` (the pre-invoice's shape without `lines` and `extras`) and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-BIL-002 E2; an unknown status |

#### Alternative Flows

**A1: For review** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Por revisar" sends `status=BORRADOR`; each row the current user generated or changed shows "Generada por usted" and no tick (the server decides, UC-BIL-009 E4) |

#### API Endpoint

`GET /api/v1/billing/bills`: synchronous. **Offset pagination** (`size` up to 200). Filters: `batchId`, `status` (repeatable), `customerId`, `contractId`, `from`, `to` (period ends). Sortable: `periodEnd`, `total`, `invoiceDate`; default `periodEnd` descending, then the contract's reference and the id. Served by `(tenant_id, period_end, id)` and `(tenant_id, batch_id)`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-013-01 | Filters and order | Pre-invoices of two batches and three statuses, two with one period end | By batch; `status=BORRADOR&status=REVISADA`; by customer; no filter | `200` each | The default order with its tie; an emitted one names its sale's number only for `sale.read` | api |
| TC-BIL-013-02 | Parameters, permission, tenancy | Company B's pre-invoices | `status=X`; `sort=customer`; without `billing.read`; as company A | `400`; `400`; `403`; none of B's | | api |

### UC-BIL-006: See a pre-invoice

**Goal:** A reader sees what a pre-invoice bills and why: contracted against verified hours per post, the rate, the coverage, the extras and the rentals.

**Description:** The pre-invoice with its lines as generated or corrected, and beside them what holds now: the rate in force at the period's end (`rateNow`, so a rate changed since shows before emission refuses it, UC-BIL-010 E3) and the verified hours now.

| Field | Value |
|---|---|
| Primary Actor | Reader (`billing.read`) |
| Trigger | A row of "Pre-facturas" |

**Preconditions:** Permission `billing.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-001, BR-BIL-008, BR-APR-005

**Prototype:** V231 `btBillingPanel` L16708 (the draft's detail).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/billing/bills/{id}` |
| 2 | System | Finds the pre-invoice of the tenant (E2); reads its lines, its extras, the rates in force at the period's end (`CustomerContracts`) and the verified hours now (`VerifiedHours`) in one transaction, read-write because `VerifiedHours` holds payroll's periods `FOR SHARE` (as built in 21a); it writes nothing |
| 3 | System | Answers `200` with the pre-invoice's shape, `lines` (`lineNo`, `kind`, `contractLine` `{ id, number, description, schedule }`, `contractedHours`, `verifiedHours`, `reliefHours`, `extraHours`, `billableHours`, `verifiedHoursNow` (built in 21a: a post's verified hours now, null for a rental), `rate`, `rateNow`, `amount`, `base`, `vat`, `correctionReason`), `extras` (UC-BIL-001's shape) and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.read` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not an id, or not a pre-invoice of the tenant: `404` |

#### Alternative Flows

**A1: The page** (Web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Per post "Contratadas", "Verificadas" (with "de ellas relevo"), "Facturables", "Tarifa", "Monto"; a rate that moved marked "Tarifa cambió: Q …"; the actions the status and the user's permissions allow ("Corregir", "Reconstruir", "Revisar", "Emitir", "Descartar"); an emitted one links to its sale for `sale.read` |

#### API Endpoint

`GET /api/v1/billing/bills/{id}`: synchronous. `ETag` is the version.

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-006-01 | Lines and what moved | TC-BIL-004-02's pre-invoice; then post A's rate changed from the 10th | See it before and after | `200` | The lines as generated; `rateNow` equal, then the new rate; the relief hours inside the verified | api |
| TC-BIL-006-02 | Tenancy and permission | Company A's pre-invoice | As B; not an id; without `billing.read` | `404`; `404`; `403` | | api |
| TC-BIL-006-03 | On screen | TC-BIL-004-01's pre-invoice | Open it | Its page | The posts with "Contratadas", "Verificadas", "Facturables" and the total | e2e |

### UC-BIL-007: Correct a pre-invoice

**Goal:** The preparer adjusts what a pre-invoice bills before it is emitted, each change with its reason.

**Description:** The amount changes only through a line's billable hours (BR-BIL-009), between 0 and its bound (a post's the lesser of its verified and contracted hours, since hours above the contract bill only on the extras line and so never twice, decided 2026-12-11 under the user's standing decision; an extras line its own bound, BR-BIL-007), with a reason; the invoice date (within the period's month) and the description may change. The line's amount, base and IVA and the total are computed again (BR-SAL-005). The corrector joins `changed_by`; a reviewed one returns to `BORRADOR` (A1).

| Field | Value |
|---|---|
| Primary Actor | Billing preparer |
| Trigger | "Corregir" on a pre-invoice's page |

**Preconditions:** Permission `billing.prepare`; the pre-invoice `BORRADOR` or `REVISADA`.

**Postconditions (Success):** The lines, date or description changed; `changed_by` holds the corrector; version one higher; an `audit_event` `billing_bill.correct` with each line's hours before and after and the reasons.

**Rules:** BR-BIL-009, BR-BIL-003, BR-BIL-004, BR-SAL-005, BR-APR-005

**Prototype:** V231's editable draft (no reason, no bound).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Changes billable hours of some lines with a reason each, the date or the description; saves |
| 2 | Web | Sends `PATCH /api/v1/billing/bills/{id}` with `{ invoiceDate, description, lines: [{ lineNo, billableHours, reason }] }` and `If-Match` |
| 3 | System | Validates the body (E2); locks the pre-invoice `FOR UPDATE`; compares the version (E5); checks its status (E3) and each line's bound (E4) |
| 4 | System | Writes the lines with their amounts, base and IVA, the total, the date and description, adds the person to `changed_by`, writes the audit event; answers `200` with the pre-invoice and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.prepare` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-BIL-003, BR-BIL-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `invoiceDate` `INVALID_FORMAT`, `OUT_OF_RANGE` with `params.min` and `max` (outside the period's month); `description` `REQUIRED` (`null`), `TOO_LONG` (200); `lines[n].lineNo` `REFERENCE_NOT_FOUND`, `NOT_UNIQUE`; `lines[n].billableHours` `REQUIRED`, `OUT_OF_RANGE` (below 0; above the line's bound is E4); `lines[n].reason` `REQUIRED`, `TOO_SHORT` (5), `TOO_LONG` (200); a `RENTA` line's quantity `NOT_ALLOWED_VALUE` (a rental bills its contract's quantity); an empty patch `REQUIRED`; an unknown field `UNKNOWN_FIELD` |

**E3: Not correctable** (at Step 3) `BIL_STATUS_INVALID` (BR-BIL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` (`EMITIDA`, `DESCARTADA` or `ANULADA`) |

**E4: Above the line's bound** (at Step 3) `BIL_HOURS_ABOVE_VERIFIED` (BR-BIL-009, BR-BIL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.line` and `params.max`: a post's lesser of its verified and contracted hours (decided 2026-12-11 under the user's standing decision; the code keeps its registered name), an extras line's min(extras, verified − contracted) |

**E5: Version or not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

**A1: A reviewed pre-invoice** (at Step 4) (BR-BIL-004, BR-BIL-009)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `REVISADA` one returns to `BORRADOR`; `reviewed_by` and `reviewed_at` cleared; it waits for a review again |

#### API Endpoint

`PATCH /api/v1/billing/bills/{id}`: synchronous, a merge patch. **`If-Match` required.** Answers `200` with UC-BIL-006's shape.

**Headers Required:** `Content-Type: application/merge-patch+json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `VALIDATION_FAILED` (400), `BIL_STATUS_INVALID` (409), `BIL_HOURS_ABOVE_VERIFIED` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-007-01 | Corrected, and a reviewed one back to draft (A1) | A `REVISADA` pre-invoice, post A 180 h of 190 verified | Post A 170 h with a reason; the date the 14th | `200`, `BORRADOR` | The line's amount, base and IVA and the total again; `changed_by` holds the corrector; `reviewedBy` `null`; the event with 180 → 170 | api |
| TC-BIL-007-02 | Bounds (E2, E4) | As above | 181 h (above the 180 contracted, within the 190 verified); −1 h; no reason; the date in the next month; a rental's quantity | `422 BIL_HOURS_ABOVE_VERIFIED` `max` 180000; `400` each | Nothing changed | api |
| TC-BIL-007-03 | Status, version, tenancy (E3, E5) | An `EMITIDA` and a `DESCARTADA` pre-invoice; a draft at version 2 | Correct each; `If-Match: "1"`; none; as company B | `409` each; `412`; `428`; `404` | | api |
| TC-BIL-007-05 | Nothing billed twice (BR-BIL-009, BR-BIL-007; decided 2026-12-11 under the user's standing decision) | Post A 180 h contracted, 190 h verified, 12 h of extras | Post A to 190 h with a reason | `422 BIL_HOURS_ABOVE_VERIFIED` `max` 180000 | The extras line still bills 10 h; nothing changed | api |
| TC-BIL-007-04 | On screen | TC-BIL-004-01's pre-invoice | "Corregir", one post's hours lower with a reason | The new total | The reason under the line | e2e |

### UC-BIL-008: Rebuild a pre-invoice

**Goal:** The preparer recomputes a pre-invoice from the current hours, rates and extras, dropping its corrections.

**Description:** For a pre-invoice whose contract, rates or extras changed since it was generated (a new rate from inside the period shows as `rateNow`, UC-BIL-006). The lines are computed again exactly as UC-BIL-004 step 5 does (BR-BIL-008), the period's `PENDIENTE` extras are taken and the corrections dropped. The rebuilder joins `changed_by` (BR-BIL-009).

| Field | Value |
|---|---|
| Primary Actor | Billing preparer |
| Trigger | "Reconstruir" on a pre-invoice's page |

**Preconditions:** Permission `billing.prepare`; the pre-invoice `BORRADOR` or `REVISADA`.

**Postconditions (Success):** New lines and total; `BORRADOR`; `changed_by` holds the person; version one higher; an `audit_event` `billing_bill.rebuild` with the totals before and after.

**Rules:** BR-BIL-008, BR-BIL-001, BR-BIL-007, BR-BIL-009, BR-SAL-005, BR-PRL-023, BR-APR-005

**Prototype:** V231 rebuilds a draft by generating it again.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/billing/bills/{id}/rebuild` with `If-Match` |
| 2 | System | Locks the pre-invoice `FOR UPDATE`; compares the version (E2); checks its status (E3) |
| 3 | System | Reads the verified hours as UC-BIL-004 step 4 (E4), then locks the customer `FOR SHARE` and reads the contract, its lines and rates (E5), then locks the period's extras (its own and the `PENDIENTE` ones) `FOR UPDATE` in id order, and computes the lines as UC-BIL-004 step 5. Lock order, built in 21a: the pre-invoice, payroll's periods, the customer, the extras |
| 4 | System | Updates the pre-invoice first, in one update (`BORRADOR`, the review cleared, the person added to `changed_by`, the new total, the version one up), then replaces the lines, gives its own extras back (`PENDIENTE`) and takes the period's `PENDIENTE` extras again, keeps the invoice date and description, writes the audit event; answers `200` with the pre-invoice |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.prepare` |

**E2: Version or not found** (at Step 2) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

**E3: Not rebuildable** (at Step 2) `BIL_STATUS_INVALID` (BR-BIL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` |

**E4: Hours not validated** (at Step 3) [api] `BIL_HOURS_NOT_VALIDATED` (BR-BIL-008, BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `from` and `to`. Kept as a check though payroll refuses to reopen a period a live pre-invoice uses (`AttendanceHolds`, UC-PRL-016) |

**E5: The contract no longer billable** (at Step 3) `BIL_CONTRACT_NOT_BILLABLE`, `SERVICE_UNAVAILABLE` (BR-BIL-005, BR-BIL-008; built in 21a)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.reason` and `params.contract` as UC-BIL-004 E4 (its frequency, its customer or its validity changed since the generation, or it was left with no line in force or a line without a rate; a new rate is what the rebuild takes, TC-BIL-008-01); the pre-invoice is left as it was and can be discarded. A post in force that the hours' read did not cover `503` |

#### Alternative Flows

**A1: Nothing moved** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The same lines are written again; the review is still cleared, since the rebuilder changed it |

#### API Endpoint

`POST /api/v1/billing/bills/{id}/rebuild`: synchronous, no body. **`If-Match` required.** Answers `200` with UC-BIL-006's shape.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `BIL_STATUS_INVALID` (409), `BIL_HOURS_NOT_VALIDATED` (409), `BIL_CONTRACT_NOT_BILLABLE` (422), `SERVICE_UNAVAILABLE` (503), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-008-01 | Rebuilt from the new rate and extras | A corrected `REVISADA` pre-invoice; then post A's rate changed from inside the period and a new extra recorded | Rebuild | `200`, `BORRADOR` | The new rate on A's line; the correction dropped; the extra `FACTURADO`; `changed_by` holds the rebuilder | api |
| TC-BIL-008-02 | Status, version, tenancy | An `EMITIDA` one; a draft at version 3 | Rebuild each; `If-Match: "2"`; as company B | `409 BIL_STATUS_INVALID`; `412`; `404` | | api |

### UC-BIL-009: Review pre-invoices

**Goal:** A second person checks pre-invoices before they become sales.

**Description:** One or many pre-invoices, each named with its version, reviewed in one transaction, each on its own: a refused one does not stop the others, and the answer has one result per pre-invoice. The reviewer is neither the generator nor anyone in `changed_by` (BR-BIL-009, BR-APR-002's principle).

| Field | Value |
|---|---|
| Primary Actor | Billing reviewer |
| Trigger | "Revisar seleccionadas" on "Pre-facturas" filtered "Por revisar", or "Revisar" on a pre-invoice's page |

**Preconditions:** Permission `billing.review`.

**Postconditions (Success):** Each accepted pre-invoice `REVISADA` with `reviewed_by` and `reviewed_at`, version one higher, an `audit_event` `billing_bill.review` each.

**Rules:** BR-BIL-009, BR-BIL-004, BR-APR-002, BR-APR-005

**Prototype:** V52 L8558 (BR-BIL-004's source): a review step with no creator check.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Ticks pre-invoices and confirms |
| 2 | Web | Sends `POST /api/v1/billing/bills/review` with `{ bills: [{ id, version }] }` |
| 3 | System | Validates the body (E2); locks the named pre-invoices `FOR UPDATE` in id order |
| 4 | System | For each, in the request's order: its version (E5), its status `BORRADOR` (E3), the reviewer not its generator nor in `changed_by` (E4); sets it `REVISADA` and writes its audit event |
| 5 | System | Answers `200` with `results`: `{ id, status: "REVISADA", version }` or `{ id, error: { code, params } }` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.review`; nothing reviewed |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `bills` `REQUIRED`, `TOO_SHORT` (empty), `TOO_LONG` (over 100); `bills[n].id` `INVALID_FORMAT`, `NOT_UNIQUE`; `bills[n].version` `REQUIRED`; nothing reviewed |

**E3: Not a draft** (at Step 4, per pre-invoice) `BIL_STATUS_INVALID` (BR-BIL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code with `params.status` |

**E4: The reviewer generated or changed it** (at Step 4, per pre-invoice) `BIL_REVIEWER_IS_AUTHOR` (BR-BIL-009, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code; the database's guard refuses it too |

**E5: Version or not found** (at Step 4, per pre-invoice) [api] `VERSION_CONFLICT`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code (`params.current` for a version; another company's id is not found) |

#### Alternative Flows

**A1: One pre-invoice** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Revisar" on the page sends one; a refused result is shown as that page's error |

#### API Endpoint

`POST /api/v1/billing/bills/review` with `{ "bills": [ { "id": "…", "version": 3 } ] }`: synchronous, one transaction. No `If-Match` (each pre-invoice carries its version). Answers `200` with `results` in the request's order.

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401); per pre-invoice `BIL_STATUS_INVALID`, `BIL_REVIEWER_IS_AUTHOR`, `VERSION_CONFLICT`, `RESOURCE_NOT_FOUND`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-009-01 | Reviewed on screen | TC-BIL-004-01's pre-invoice, generated by the preparer | The reviewer "Revisar" | "Revisada" | The reviewer's name on the page | e2e |
| TC-BIL-009-02 | Each on its own (E3, E4, E5) | Four drafts: one fine, one generated by the reviewer, one corrected by the reviewer, one at version 2; an `EMITIDA` one | Review the five, the fourth with version 1 | `200` | The first `REVISADA`; `BIL_REVIEWER_IS_AUTHOR` twice; `VERSION_CONFLICT`; `BIL_STATUS_INVALID`; one event | api |
| TC-BIL-009-03 | The database refuses the author | As the owner role | Set a pre-invoice `REVISADA` with `reviewed_by` its generator; one in `changed_by` | Each refused | | api |
| TC-BIL-009-04 | Body, permission, tenancy | Company B's draft | 101 bills; an id twice; as `VENTAS_AUX`; B's id as A | `400`; `400`; `403`; its result `RESOURCE_NOT_FOUND` | | api |

### UC-BIL-010: Emit reviewed pre-invoices

**Goal:** The emitter turns reviewed pre-invoices into credit sales certified by FEL.

**Description:** Each named `REVISADA` pre-invoice is checked again (BR-BIL-010) and issued as a credit sale `VTA` through UC-SAL-003's own issue, in its own transaction: the customer, the contract (`contractId`, BR-BIL-012), the contract's branch, the sale date the invoice date (posted as BR-JRN-018 dates it), each line naming its contract line with the item, the billable hours (or the rental's quantity) as the quantity and the rate as the unit price, the description. Certification follows after the commit as for every sale (ADR-0018). Synchronous, at most 100 a request; the web sends larger selections in chunks of 100 (decision 15 of the 20-21 list). No `Idempotency-Key`: each pre-invoice carries its version, so a request sent twice emits nothing twice (the second finds it `EMITIDA`, E6, and its result names the sale).

| Field | Value |
|---|---|
| Primary Actor | Billing emitter |
| Trigger | "Emitir seleccionadas" on "Pre-facturas" filtered "Revisadas", or "Emitir" on a pre-invoice's page |

**Preconditions:** Permissions `billing.emit` and `sale.create`.

**Postconditions (Success):** For each emitted pre-invoice: a credit sale `EMITIDA` with `contract_id` and its lines' `contract_line_id`, its entry, the customer's balance raised (C-005), its certification outbox row (UC-SAL-003's postconditions); the pre-invoice `EMITIDA` with `sale_id`, version one higher; an `audit_event` `billing_bill.emit`.

**Rules:** BR-BIL-010, BR-BIL-004, BR-BIL-012, BR-SAL-004, BR-SAL-005, BR-PRL-023, BR-NUM-002, BR-JRN-018, BR-APR-005

**Prototype:** V231 `emit49` L16695, `bba49EmitSelected` L16697-16705 (parity table).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Ticks reviewed pre-invoices and confirms; the dialog shows their count and total |
| 2 | Web | Sends `POST /api/v1/billing/bills/emit` with `{ bills: [{ id, version }] }` |
| 3 | System | Checks `sale.create` besides `billing.emit` (E1); validates the body (E2) |
| 4 | System | For each pre-invoice, in the request's order, in its own transaction: locks it `FOR UPDATE`; its version (E9) and status `REVISADA` (E6); the rate in force at the period's end of every line (E3) and the period's days still `VALIDADO` (E4), read as UC-BIL-004 steps 3 and 4 |
| 5 | System | Checks the contract in force and the customer `ACTIVO`, `INSTITUCIONAL`, with credit (E5) |
| 6 | System | Issues the sale through UC-SAL-003's issue (its lock order: the customer `FOR NO KEY UPDATE`, then the rest), the credit limit included (E7, BR-SAL-004); any other refusal of that path (E8) |
| 7 | System | Sets the pre-invoice `EMITIDA` with `sale_id`; writes the audit event; commits; then the sale's certification is attempted as UC-SAL-003's (its step 9 on), outside the pre-invoice's result |
| 8 | System | Answers `200` with `results`: `{ id, status: "EMITIDA", sale: { id, number, felStatus } }` or `{ id, error: { code, params } }` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `billing.emit`: `403` with `params.permission` = `billing.emit`; with it but without `sale.create`: `403` with `sale.create`; nothing emitted |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-BIL-009 E2; nothing emitted |

**E3: A rate changed** (at Step 4, per pre-invoice) `BIL_RATE_CHANGED` (BR-BIL-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code with `params.line` and `params.rate`, the rate in force now; the preparer rebuilds it (UC-BIL-008) and it is reviewed again |

**E4: Hours no longer validated** (at Step 4, per pre-invoice) `BIL_HOURS_NOT_VALIDATED` (BR-BIL-010, BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code with `from` and `to` (a check kept though `AttendanceHolds` keeps the period validated) |

**E5: The contract or customer cannot be billed** (at Step 5, per pre-invoice) `BIL_CONTRACT_NOT_BILLABLE` (BR-BIL-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code with `params.reason` `NOT_IN_FORCE`, `CUSTOMER_NOT_ACTIVE` (not `ACTIVO` or no longer `INSTITUCIONAL`) or `NO_CREDIT` (credit off) |

**E6: Not reviewed** (at Step 4, per pre-invoice) `BIL_STATUS_INVALID` (BR-BIL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code with `params.status`; an `EMITIDA` one also names its `sale` |

**E7: Above the credit limit** (at Step 6, per pre-invoice) `SAL_CREDIT_LIMIT_EXCEEDED` (BR-SAL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries UC-SAL-003 E7's code and params; the balance read is the open balance less live payroll deductions (BR-CLI-005 as revised) |

**E8: The sale's path refuses** (at Step 6, per pre-invoice)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code and params UC-SAL-003 raised (an inactive item, a system account missing, a period, the certifier not configured, a lock wait); its transaction rolls back and the pre-invoice stays `REVISADA` |

**E9: Version or not found** (at Step 4, per pre-invoice) [api] `VERSION_CONFLICT`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its result carries the code |

#### Alternative Flows

**A1: The certifier rejects or is unreachable** (after Step 7) (ADR-0018, BR-BIL-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As any sale: a pending sale is completed by the worker; a rejected one is voided by the system, and its pre-invoice becomes `ANULADA` in that transaction (UC-SAL-004 A5), its extras back to `PENDIENTE` |

**A2: More than 100** (Web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends the selection in chunks of 100 one after the other, showing the progress, and lists every result at the end ("Emitidas", "No emitidas" with the reason in Spanish) |

#### API Endpoint

`POST /api/v1/billing/bills/emit` with `{ "bills": [ { "id": "…", "version": 4 } ] }`: synchronous; one transaction per pre-invoice; at most 100. `@RequiresPermission("billing.emit")` and `sale.create` checked by the service. Each emission is timed in the volume plan (100 a request).

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Response** `200`

```json
{ "results": [ { "id": "…", "status": "EMITIDA", "sale": { "id": "…", "number": "VTA-2026-000318", "felStatus": "CERTIFICADO" } }, { "id": "…", "error": { "code": "BIL_RATE_CHANGED", "params": { "line": 2, "rate": 11500 } } } ] }
```

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401); per pre-invoice `BIL_RATE_CHANGED`, `BIL_HOURS_NOT_VALIDATED`, `BIL_CONTRACT_NOT_BILLABLE`, `BIL_STATUS_INVALID`, `SAL_CREDIT_LIMIT_EXCEEDED`, UC-SAL-003's codes, `VERSION_CONFLICT`, `RESOURCE_NOT_FOUND`, `SERVICE_UNAVAILABLE`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-010-01 | Emitted on screen | TC-BIL-009-01's reviewed pre-invoice | "Emitir" | "Emitida" with its sale's number | The sale's page names the contract; its total equals the pre-invoice's | e2e |
| TC-BIL-010-02 | The sale it makes (BR-BIL-010, BR-BIL-012) | A reviewed pre-invoice of three lines dated the 15th | Emit it | `200`, `EMITIDA` | A credit sale dated the 15th at the contract's branch, `contractId` set, each line its contract line, quantity and price; the lines carry the contract's project and the item's business line; no co-signature; base and IVA equal the pre-invoice's; C-005 raised; `sale.issue` with `billBillId` | api |
| TC-BIL-010-03 | Each on its own (E3, E5, E6, E7) | Five reviewed: one fine; one whose rate changed; one whose customer was stopped; one above its credit; one already emitted | Emit the five | `200` | One sale; `BIL_RATE_CHANGED` with `rate`; `BIL_CONTRACT_NOT_BILLABLE` `CUSTOMER_NOT_ACTIVE`; `SAL_CREDIT_LIMIT_EXCEEDED`; `BIL_STATUS_INVALID` naming its sale; the four others unchanged | api |
| TC-BIL-010-04 | Sent twice | A reviewed pre-invoice | Emit it twice with the same version | The first `EMITIDA`; the second's result `BIL_STATUS_INVALID` naming the same sale | One sale | api |
| TC-BIL-010-05 | A void frees the period (BR-BIL-011, UC-SAL-004 A5) | An emitted pre-invoice with an extras line; its sale certified | Void the sale (another person); generate the period again | `200`; `201` | The pre-invoice `ANULADA`; its extras `PENDIENTE`, then billed by the new one | api |
| TC-BIL-010-06 | A rejection by the certifier (A1) | The simulated certifier set to reject | Emit | `200` with the sale `RECHAZADO` | The sale `ANULADA` by the system; the pre-invoice `ANULADA`; the period free | api |
| TC-BIL-010-07 | Permissions, body, tenancy | | As `VENTAS_REV`; with `billing.emit` and no `sale.create`; 101 bills; company B's id | `403` `billing.emit`; `403` `sale.create`; `400`; its result `RESOURCE_NOT_FOUND` | Nothing emitted | api |
| TC-BIL-010-08 | The plan at volume | 100 reviewed pre-invoices of 3 lines | Emit them | `200` | Each emission timed; under 300 ms each with the simulated certifier | api (volume) |
| TC-BIL-010-09 | The database keeps the sale and its pre-invoice together (BR-BIL-010, BR-BIL-012) | An emitted pre-invoice | As the owner role: the contract's customer-side data changed, its end or its line's end moved earlier, a rate dated before the sale, the pre-invoice annulled while its sale is live; each with the agreement function or the commit | Refused with the check's own text | `sale_contract_agrees`, `billing_bill_sale_agrees` and the deferred `billing_bill_sale_tg` | api |
| TC-BIL-010-10 | The worker's rejection (A1, UC-SAL-004 A5) | An emitted pre-invoice whose sale is pending (the certifier unreachable), then rejecting | The worker's run, with no person | `ANULADA` sale and pre-invoice | Nothing rolls back for want of a person; C-005 matches the sales | api |
| TC-BIL-010-11 | An institutional discount rate (BR-SAL-024) | The company's `INSTITUCIONAL` rate above 0 | Emit | `EMITIDA`, the sale's total the pre-invoice's | No segment discount on a contract sale | api |

### UC-BIL-011: Discard a pre-invoice

**Goal:** The preparer drops a pre-invoice that should not be billed, so the period can be billed again or left unbilled.

**Description:** A `BORRADOR` or `REVISADA` pre-invoice becomes `DESCARTADA` with a reason (BR-BIL-004); its extras go back to `PENDIENTE`; the contract's period is free for a new generation (UC-BIL-004 A2).

| Field | Value |
|---|---|
| Primary Actor | Billing preparer |
| Trigger | "Descartar" on a pre-invoice's page |

**Preconditions:** Permission `billing.prepare`.

**Postconditions (Success):** The pre-invoice `DESCARTADA` with its reason; its extras `PENDIENTE` without a pre-invoice; version one higher; an `audit_event` `billing_bill.discard` (WARNING).

**Rules:** BR-BIL-004, BR-BIL-007, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Gives a reason and confirms |
| 2 | Web | Sends `POST /api/v1/billing/bills/{id}/discard` with `{ reason }` and `If-Match` |
| 3 | System | Validates the body (E2); locks the pre-invoice `FOR UPDATE`; compares the version (E4); checks the status (E3) |
| 4 | System | Sets it `DESCARTADA`, gives its extras back, writes the audit event; answers `200` with it |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.prepare` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `reason` `REQUIRED`, `TOO_SHORT` (5), `TOO_LONG` (200) |

**E3: Not discardable** (at Step 3) `BIL_STATUS_INVALID` (BR-BIL-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status`: an emitted one is undone only by voiding its sale (UC-SAL-004) |

**E4: Version or not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`; `428`; `404` |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Closes the dialog; nothing is sent |

#### API Endpoint

`POST /api/v1/billing/bills/{id}/discard` with `{ "reason": "El contrato se factura por separado este mes." }`: synchronous. **`If-Match` required.** Answers `200` with UC-BIL-006's shape.

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `VALIDATION_FAILED` (400), `BIL_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-011-01 | Discarded, the extras given back | A `REVISADA` pre-invoice with an extras line | Discard it | `200`, `DESCARTADA` | The extras `PENDIENTE`; the period due again (TC-BIL-004-04) | api |
| TC-BIL-011-02 | Status, body, version | An `EMITIDA` one; a draft at version 2 | Discard each; no reason; `If-Match: "1"` | `409`; `400`; `412` | | api |

### UC-BIL-012: See the coverage by contract and post

**Goal:** A reader sees, for a range, how much of each post's contracted hours the guards covered.

**Description:** V231's tab "Cobertura por cliente", per contract and post: the contracted hours of the range (the monthly hours prorated by the range's days in its month), the verified hours (`TURNO` and `RELEVO`, BR-BIL-001) and the relief hours among them, the coverage (verified over contracted, in basis points) and the days of the range not yet validated. Read from `payroll.api.VerifiedHours` and `partners.api.CustomerContracts`; nothing stored.

| Field | Value |
|---|---|
| Primary Actor | Reader (`billing.read`) |
| Trigger | The tab "Cobertura" of "Facturación masiva" |

**Preconditions:** Permission `billing.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-001, BR-PRL-023, BR-APR-005

**Prototype:** V231 `btClientStats` L12660 and the tab "Cobertura por cliente".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/billing/coverage?from=&to=&customerId=` |
| 2 | System | Validates the range (E2); reads the `PUESTO` lines in force in the range and their verified hours by day and kind, with the days' states, in one transaction, read-write because `VerifiedHours` holds payroll's periods `FOR SHARE` (as built in 21a); it writes nothing |
| 3 | System | Answers `200` with `from`, `to`, `pendingDays` (days not `VALIDADO`) and `contracts`: `{ contract, customer, posts: [{ line, contractedHours, verifiedHours, reliefHours, coverage }], totals }`, by customer name, then contract reference and line number |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.read` |

**E2: Invalid range** (at Step 2) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A malformed date, `from` after `to`, a range across two months, `from` before 2026-01-01, an unknown parameter: `400` with `params.param` |

#### Alternative Flows

**A1: The default range** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The current month in Guatemala up to today |

**A2: The page** (Web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A row per post with "Contratadas", "Verificadas", "Relevos", "Cobertura" (below 100 % in the warning tone); a banner when days are not validated yet; "Agregar servicio adicional" on a row for `billing.prepare` (UC-BIL-001 A1) |

#### API Endpoint

`GET /api/v1/billing/coverage`: synchronous, not paged (600 posts at most in the volume plan). Query `from`, `to`, `customerId` (optional).

**Error codes:** `QUERY_PARAM_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-012-01 | The coverage (BR-BIL-001) | Post A 360 h a month with 170 h of turns and 20 h of relief in the first 15 days of a 30-day month; days 16 to 30 not validated | 1st to 15th; 1st to 30th | `200` each | A contracted 180 h, verified 190 h, relief 20 h, coverage 10 556; the month's `pendingDays` 15 | api |
| TC-BIL-012-02 | Range, permission, tenancy | Company B's contract | Across two months; `from` after `to`; without `billing.read`; as company A | `400`; `400`; `403`; none of B's | | api |
| TC-BIL-012-03 | On screen | The demo contract CT-HOTEL-01 with its month September 2026 validated (seed 180) | Open "Cobertura" | The posts | "Verificadas" and "Cobertura" shown | e2e |

## Implementation Status

| UC | Status |
|---|---|
| UC-BIL-001 | Implemented (backend and web, slice 21a, 2026-12-11) |
| UC-BIL-002 | Implemented (backend and web, slice 21a, 2026-12-11) |
| UC-BIL-003 | Implemented (backend and web, slice 21a, 2026-12-11) |
| UC-BIL-004 | Implemented (backend and web, slice 21a, 2026-12-11) |
| UC-BIL-005 | Implemented (backend and web, slice 21a, 2026-12-11) |
| UC-BIL-006 | Implemented (backend and web, slice 21a, 2026-12-11) |
| UC-BIL-007 | Implemented (backend and web, slice 21a, 2026-12-11) |
| UC-BIL-008 | Implemented (backend and web, slice 21a, 2026-12-11) |
| UC-BIL-009 | Implemented (backend and web, slice 21a, 2026-12-11) |
| UC-BIL-010 | Implemented (backend and web, slice 21b, 2026-12-12): `POST /api/v1/billing/bills/emit`, api tests TC-BIL-010-02..07 and TC-BIL-010-09 (the database), e2e TC-BIL-010-01 written, not run. Not built: TC-BIL-010-08 (the volume plan) |
| UC-BIL-011 | Implemented (backend and web, slice 21a, 2026-12-11) |
| UC-BIL-012 | Implemented (backend and web, slice 21a, 2026-12-11) |
| UC-BIL-013 | Implemented (backend and web, slice 21a, 2026-12-11) |

**Emitted halves still to add** (UC-BIL-010 is built with 21b, but its builder added only its own cases, in `integrations` where the simulated certifier is): the api tests of 21a assert only their parts without an emitted pre-invoice; the emitted halves are: TC-BIL-001-04 (the E4 refusal), TC-BIL-005-01 (the fourth status), TC-BIL-007-03, TC-BIL-008-02, TC-BIL-009-02 and TC-BIL-011-02 (each one's `EMITIDA` case), TC-BIL-013-01 (the sale's number shown only for `sale.read`) and `ContractReferences.billedThrough` (asserted only as null). Not built: TC-BIL-004-08 (the volume plan) and the two retryable `503` paths after the customers' lock (generation and rebuild).

**Web of slice 21a** (2026-12-11, provisional choices taken as recommended): "Facturación masiva" (`/ventas/facturacion-masiva`, rail entry `batch-billing` for `billing.read`, last in Ventas) with the tabs "Cobertura", "Pre-facturas" and "Servicios adicionales" (`?vista=`; `?vista=pre-facturas&estado=BORRADOR` is "Por atender"'s link) and a pre-invoice's page (`/ventas/facturacion-masiva/:id`). The generation dialog offers a month and its half (or the whole month) and always sends `contractIds: null`: no contract picker (A1 waits for a need); a generation that billed nothing shows a card with the skipped contracts, not a toast. The extra service's posts are read from "Cobertura" of the chosen day, so the dialog needs `billing.read` alone. The status tones are in the design system's `components.md`. e2e: `web/e2e/sales.batch-billing.spec.ts`, each spec generating September 2026 of CT-HOTEL-01 (seed 180) and discarding it in `finally`.

**Decisions taken while building 21a** (provisional, under the user's standing decision of 2026-12-11: take the recommended option; to report):

- An `ADICIONAL` line whose billable hours come to 0 (verified not above contracted) is not written, and its extras are still `FACTURADO` with the pre-invoice (TC-BIL-004-03).
- The coverage of a post with nothing contracted is `null`; the default range of UC-BIL-012 is the current month up to today, and one end alone takes the rest of its month.
- A merge patch with nothing to change (UC-BIL-007) answers `lines` `REQUIRED`.
- The days' validation (UC-BIL-004 E3, UC-BIL-008 E4) is checked only when a due contract has a post in force: a contract of rentals alone needs no validated day.
- UC-BIL-001 E4 refuses an extra whose day an `EMITIDA` pre-invoice of its contract holds.
- Each line's base and IVA by BR-SAL-005 at the invoice date's rate; a customer's exemption counts only while it is valid at the invoice date.
- People are answered as `{ id, name }`; UC-BIL-006's lines also carry `extraHours` and `verifiedHoursNow`.
- The skipped reasons are tested in the order `BILLED`, `CUSTOMER_NOT_ACTIVE`, `NOT_IN_FORCE`, `NO_LINES`, `NO_RATE` (`NO_FREQUENCY` first, for a named contract only); `params.contract` is the contract's reference.
- UC-BIL-008 refuses a contract no longer billable (E5) rather than writing a pre-invoice the generation would not; its extras step their version by two (given back, then billed).
- UC-BIL-013's tie on the contract's reference reads `customer_contract` in its order; it has no default range, and the 366 days apply when both ends are given.
- UC-REP-004's line `BILLING_TO_REVIEW` comes after `CASH_CLOSE_REVIEW`.
- A post's billable hours are bounded by the lesser of its verified and contracted hours, in UC-BIL-007 and in the database's `billing_bill_line_hours_ck`: hours above the contract bill only on the extras line, so nothing bills twice (decided 2026-12-11 under the user's standing decision, relayed by the coordinator).

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-BIL-001..013 (UC-BIL-010 also with `sale.create`) |
| `AUTH_UNAUTHENTICATED` | 401 | UC-BIL-001..013 |
| `BIL_BILL_EXISTS` | 409 | UC-BIL-001, UC-BIL-004 |
| `BIL_CONTRACT_NOT_BILLABLE` | 422 | UC-BIL-004, UC-BIL-008, UC-BIL-010 |
| `BIL_EXTRA_BILLED` | 409 | UC-BIL-003 |
| `BIL_HOURS_ABOVE_VERIFIED` | 422 | UC-BIL-007 |
| `BIL_HOURS_NOT_VALIDATED` | 409 | UC-BIL-004, UC-BIL-008, UC-BIL-010 |
| `BIL_RATE_CHANGED` | 409 | UC-BIL-010 |
| `BIL_REVIEWER_IS_AUTHOR` | 403 | UC-BIL-009 |
| `BIL_STATUS_INVALID` | 409 | UC-BIL-007..011 |
| `CSRF_TOKEN_INVALID` | 403 | UC-BIL-001, UC-BIL-003, UC-BIL-004, UC-BIL-007..011 |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | UC-BIL-001, UC-BIL-004 |
| `IDEMPOTENCY_KEY_REUSED` | 422 | UC-BIL-001, UC-BIL-004 |
| `PAGE_SIZE_INVALID` | 400 | UC-BIL-002, UC-BIL-005, UC-BIL-013 |
| `QUERY_PARAM_INVALID` | 400 | UC-BIL-002, UC-BIL-005, UC-BIL-012, UC-BIL-013 |
| `RESOURCE_NOT_FOUND` | 404 | UC-BIL-003, UC-BIL-006..011 |
| `SAL_CREDIT_LIMIT_EXCEEDED` | 422 | UC-BIL-010 (BR-SAL-004) |
| `SERVICE_UNAVAILABLE` | 503 | UC-BIL-004, UC-BIL-008, UC-BIL-010 |
| `SORT_FIELD_INVALID` | 400 | UC-BIL-002, UC-BIL-005, UC-BIL-013 |
| `VALIDATION_FAILED` | 400 | UC-BIL-001, UC-BIL-003, UC-BIL-004, UC-BIL-007, UC-BIL-009..011 |
| `VERSION_CONFLICT` | 412 | UC-BIL-003, UC-BIL-007..011 |
| `VERSION_REQUIRED` | 428 | UC-BIL-003, UC-BIL-007, UC-BIL-008, UC-BIL-011 |

UC-BIL-010 also passes on, per pre-invoice, any refusal of UC-SAL-003's own path (E8; `UseCase-SAL.md`, "Error Codes Used"). Field error codes: the generic list only.

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `billing.read` | UC-BIL-002, UC-BIL-005, UC-BIL-006, UC-BIL-012, UC-BIL-013 | `ADMIN`, `VENTAS_AUX`, `VENTAS_REV`, `COM_GER`, `CONTADOR`, `AUDITOR`, `OPE_JEF` |
| `billing.prepare` | UC-BIL-001, UC-BIL-003, UC-BIL-004, UC-BIL-007, UC-BIL-008, UC-BIL-011 | `ADMIN`, `VENTAS_AUX`, `OPE_JEF` |
| `billing.review` | UC-BIL-009 | `ADMIN`, `VENTAS_REV` |
| `billing.emit` | UC-BIL-010, with `sale.create` checked by the service | `ADMIN`, `VENTAS_AUX` |

Audit actions written by this module: `billing_extra.record`, `billing_extra.cancel` (INFO, entity type `billing_extra_service`); `billing_batch.generate` (INFO, the period, the count and the skipped contracts, entity type `billing_batch`); `billing_bill.correct`, `billing_bill.rebuild`, `billing_bill.review`, `billing_bill.emit` (INFO), `billing_bill.discard` (WARNING), entity type `billing_bill`; a void's or a rejection's `ANULADA` is written with the sale's own `sale.void` (BR-BIL-011). The sale itself writes `sale.issue` with `billBillId`.
