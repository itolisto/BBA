# UseCase-BIL

## Module Overview

Batch billing ("Facturación masiva"): an institutional customer's service contracts (posts with their guards, and rentals, `UseCase-CLI.md`, UC-CLI-015 and UC-CLI-023..025) are billed for each billing period from the hours payroll verified (`UseCase-PRL.md`, BR-PRL-023). Each contract's period gets one pre-invoice ("pre-factura"): generated in a batch `FM` (BR-BIL-013), corrected with reasons, reviewed by another person, then emitted as a credit sale `VTA` through UC-SAL-003's own path and certified as any sale (ADR-0018). The customer's extra services ("servicios adicionales") are recorded as asked and billed on their own line only when covered. Backend module `sales`, package `sales.bil`; web area `sales`, "Facturación masiva" (`batch-billing`) in the rail's sales group, with the tabs "Cobertura", "Pre-facturas" and "Servicios adicionales".

Designed with slice 21 (2026-12-11), from the 20-21 list (`docs/decisions/sources/v231-parity/lists/20-21-v231.md`) taken under the user's standing decision of 2026-12-11 (every open point takes the recommended option, provisional, reported after). Stage 21a: UC-BIL-001..009, UC-BIL-011..013 (no posting). Stage 21b: UC-BIL-010 with the sale naming a contract (UC-SAL-003 and UC-SAL-004 as revised, UC-SAL-046).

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

- [UC-BIL-001: Record an extra service](BIL/UC-BIL-001.md)

- [UC-BIL-002: List extra services](BIL/UC-BIL-002.md)

- [UC-BIL-003: Cancel an extra service](BIL/UC-BIL-003.md)

- [UC-BIL-004: Generate a period's pre-invoices](BIL/UC-BIL-004.md)

- [UC-BIL-005: List batches](BIL/UC-BIL-005.md)

- [UC-BIL-013: List pre-invoices](BIL/UC-BIL-013.md)

- [UC-BIL-006: See a pre-invoice](BIL/UC-BIL-006.md)

- [UC-BIL-007: Correct a pre-invoice](BIL/UC-BIL-007.md)

- [UC-BIL-008: Rebuild a pre-invoice](BIL/UC-BIL-008.md)

- [UC-BIL-009: Review pre-invoices](BIL/UC-BIL-009.md)

- [UC-BIL-010: Emit reviewed pre-invoices](BIL/UC-BIL-010.md)

- [UC-BIL-011: Discard a pre-invoice](BIL/UC-BIL-011.md)

- [UC-BIL-012: See the coverage by contract and post](BIL/UC-BIL-012.md)

## Implementation Status

| UC | Status |
|---|---|
| UC-BIL-001 | Implemented (backend and web, slice 21a, 2026-12-11); a lost answer keeps the request key (2026-12-22, TC-BIL-001-06..07) |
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
