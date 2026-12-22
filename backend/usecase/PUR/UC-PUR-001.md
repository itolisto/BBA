### UC-PUR-001: List purchase orders

**Goal:** The user finds a purchase order, or the orders waiting for them.

**Description:** Returns the company's purchase orders, newest order date first, with filters by status, supplier, branch, dates and number. The screen "Órdenes de compra" shows status chips; "Por revisar" and "Por autorizar" are the reviewer's and the authoriser's trays. Since R3 (slice 12c stage 1) the trays are the filter `awaiting` (`REVIEW`, `AUTHORIZATION`), the step each open order waits for ("Who takes the next step"), not the status: a level-2 order waits for its authorisation while still `PENDIENTE_REVISION` (tested by TC-PUR-001-07). With increment 6c-1 the status filter takes `FACTURADA_PARCIAL` and `FACTURADA` too, and the chips gain "Facturadas parcialmente" and "Facturadas" (tested by TC-PAY-003-07).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Compras, Órdenes de compra; filters or searches |

**Preconditions:** Permission `purchase_order.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-PUR-002, BR-APR-005, BR-APR-008

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Prototype:** `orders()` L7313. Deliberate differences: rows of "Prototype parity".

**Counts:** none (`hasNext`): the list grows with the company and its filters are free, so no total is kept (`backend/CLAUDE.md`, "Counts"); the status chips filter, they do not count.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Órdenes de compra" |
| 2 | Web | Sends `GET /api/v1/purchase-orders` |
| 3 | System | Validates the parameters; reads the tenant's orders with the filters, ordered, one page plus one row, with the suppliers', branches' and creators' names |
| 4 | System | Answers `200` with the page |
| 5 | Web | Shows the table (OC, Fecha, Proveedor, Sucursal, Líneas, Total, Nivel, Estado); a row opens the order's page; "Nueva orden" for a user with `purchase_order.create` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `purchase_order.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside the eight (BR-PUR-002; six until increment 6c-1), a `supplierId` or `branchId` that is not a UUID, a `from` or `to` that is not a date, `from` after `to`, `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Filters** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends one or more `status` (repeated), `supplierId`, `branchId`, `from` and `to` (the order date, inclusive), `q`, once `awaiting` (`REVIEW` or `AUTHORIZATION`, R3), and once `revision=PENDIENTE` (the orders with a pending revision, BR-PUR-010; slice 12c stage 4) |
| 2 | System | Keeps the orders matching all of them; `q` matches the number anywhere, ignoring case (`2026-0001` finds `OC-2026-000012`); an id of another tenant matches nothing |

#### API Endpoint

`GET /api/v1/purchase-orders`: synchronous. **Offset pagination** (`page`, `size`; default 50, at most 200). Filter whitelist: `status` (repeatable), `supplierId`, `branchId`, `from` and `to` (order date, no default: all dates), `q` (at most 50 characters), `revision` (`PENDIENTE` only, slice 12c stage 4). Sortable fields: `orderDate`, `number`, `total`; default `-orderDate` (order date descending, then number descending, then `id`). `orderDate` is served by `purchase_order_date_idx`, the status filter by `purchase_order_status_idx`, `number` by `purchase_order_number_key`, `total` by `purchase_order_total_idx`; the supplier and branch filters by their indexes. `q` scans the tenant's rows (thousands a year; about 1 ms at 5 000 orders per tenant, plans in the migration `pur_purchase_order`).

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "0193d4c1-2b00-7a10-8c01-000000000o01", "number": "OC-2026-000001", "status": "PENDIENTE_AUTORIZACION",
               "orderDate": "2026-11-23", "requiredDate": "2026-11-30",
               "supplier": { "id": "…", "code": "PRV-2026-000001", "legalName": "Distribuidora La Económica, S.A.", "nit": "45871236", "status": "ACTIVO" },
               "branch": { "id": "…", "code": "0101", "name": "Sucursal Centro", "active": true }, "costCenter": null,
               "quoteReference": "COT-4587 / 2026", "notes": null, "currency": "GTQ",
               "total": 690000, "lineCount": 2, "approvalLevel": 2,
               "creator": { "id": "…", "name": "Compras Demo" },
               "round": { "number": 1, "status": "OPEN", "stepCount": 2, "submittedBy": "…", "validatedBy": "…", "closedBy": null, "rejectionReason": null },
               "cancelReason": null, "cancelledAt": null, "cancelledBy": null, "version": 3, "…": "the standard fields" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-001-01 | List on screen | In the first demo company, a draft the spec creates as the purchasing assistant (`compras@example.test`) | Open "Órdenes de compra"; the chip "Borrador"; search its number | The row with "Borrador", its supplier, total and level | A row opens the order's page; the auditor (`auditor@example.test`) sees the list but no "Nueva orden" | e2e |
| TC-PUR-001-02 | Body and default order | Three orders: two dated today (numbers 000002 and 000003), one yesterday | `GET /purchase-orders` | `200`; 000003, 000002, then yesterday's | Every field of the shape; `round` `null` for a draft; `page.hasNext` false and no `total` | api |
| TC-PUR-001-03 | Sort and invalid sort | Orders with different totals, two with the same total | `sort=total`; `sort=-number`; `sort=orderDate`; `sort=supplier` | Totals ascending with the id as tie break; numbers descending; dates ascending; `400 SORT_FIELD_INVALID` with `params.allowed` | | api |
| TC-PUR-001-04 | Filters | Orders in four statuses, two suppliers, two branches, three dates | `status=PENDIENTE_REVISION&status=PENDIENTE_AUTORIZACION`; `supplierId`; `branchId`; `from`/`to`; `q=000002`; `size=1` | The matching rows each time | `hasNext` true with `size=1` and more rows | api |
| TC-PUR-001-05 | Invalid parameters | none | `status=ANULADA`; `supplierId=abc`; `from=2026-13-01`; `from` after `to`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-PUR-001-07 | The trays by the step awaited (R3, slice 12c) | Pending orders of 500 000, 2 500 000 and 2 500 001 cents, a level-3 one reviewed, a draft, an approved one; another tenant's pending order | `awaiting=REVIEW`; `awaiting=AUTHORIZATION`; with `status=PENDIENTE_REVISION`; the level-2 one approved, again; `awaiting=APPROVE`; `awaiting` twice | The level-1 and the unreviewed level-3; the level-2 and the reviewed level-3; the level-2 only; the reviewed level-3 only; `400 QUERY_PARAM_INVALID` twice | | api |
| TC-PUR-001-08 | The orders with a pending revision (slice 12c stage 4) | An approved order with a pending revision, another without | `revision=PENDIENTE` | Only the first | — | api |
| TC-PUR-001-09 | The tray "Modificaciones por aprobar" on screen (slice 12c stage 5) | An order with a pending revision | The logistics manager opens `?bandeja=revisiones` | The order listed | — | e2e |
| TC-PUR-001-06 | Tenant isolation and no permission | Orders in tenants A and B; a user without `purchase_order.read` | `GET /purchase-orders` as a user of B; with A's supplier as `supplierId`; as the user without the permission | Only B's; no rows; `403 AUTH_FORBIDDEN` with `params.permission` `purchase_order.read` | A's numbers do not show | api |
| TC-PUR-001-10 | Orders the session may not decide | A level-1 and a level-3 order; a reviewer validated the level-3 one | The list as the submitter, the reviewer, an approver without `approve_unlimited` and a reader; the refused actions | `SUBMITTER` for the submitter, `VALIDATOR` for the reviewer at the authorisation, `null` without the permission of the step; `422` on the actions | R3 table decides which permission the step needs | api |
