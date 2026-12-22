### UC-SUP-001: List suppliers

**Goal:** The user finds a supplier, or sees which ones wait for them.

**Description:** Returns the company's suppliers, by code by default, with a search and a status filter, each with its payables balance, and the company's payables total. The list screen "Proveedores" shows five tiles (all, active, awaiting review, awaiting approval, stopped), each read as the `total` of the list with its status filter and `size=1`, and, for who may read the supplier invoices, a sixth, "Saldo CxP", the company's total (`payablesTotal`), and a column "Saldo CxP". The balances are `purchasing`'s (the supplier invoices, a module above `partners`): `partners` asks `partners.api.SupplierHolds` for the page's balances in one call and for the total, passing the session's permissions, and the implementation decides whether they are shown (`supplier_invoice.read`, the permission of the documents they sum), so `partners` never names `purchasing`'s codes. The tray "Aprobación de proveedores" is the same list with `status=PENDIENTE_VALIDACION` ("Por revisar") or `status=PENDIENTE_APROBACION` ("Por aprobar"). **Slice T-SUP** (designed 2026-12-08): a filter `origin` (V231's kind, A4), the search also matches the foreign tax id, and the table shows the origin with the NIT or the foreign tax id and its country.

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens Socios de negocio, Proveedores, or the tray; searches or filters |

**Preconditions:** Permission `supplier.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SUP-003, BR-SUP-022, BR-APR-005, BR-APR-008, BR-AUD-005

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Revision PARTNERS-09, UX-6 (designed 2026-12-21; the audit's accepted fix, UX-39, and BR-AUD-005; backend built 2026-12-21, web adoption pending; provisional, Claude's recommendation, user pre-authorised 2026-12-21):** each item's `round` gives `submittedBy` and `validatedBy` as `{ id, name }` instead of bare ids, plus `submittedAt` (when the round was opened, an instant), and each item answers `waitingSince` (that instant, null when no round is open) so the queue shows "Enviado por" and "Esperando desde". The tab counts come from "Por atender" (`waiting`, UC-REP-004) and need no field here.

**Implementation Status:** UX-6 (BR-AUD-005, built 2026-12-21; web adoption pending): each item's `round` gives `submittedBy` and `validatedBy` as `{ id, name }` in place of ids, and `submittedAt`, and the item answers `waitingSince` (instants, not dates: the moment the open round was submitted; null when no round is open); `RoundSummary.openedAt` of the approval engine; TC-SUP-001-20.

**Prototype:** `VISTAS.proveedores` L7648, `bba37FilterSuppliers` L7647, `VISTAS.aprobacionProveedores` L6834. Deliberate differences: rows of "Prototype parity".

**Counts:** `total` is a COUNT under the filters (justified: one company's suppliers, hundreds at most, read when a person opens the screen; `db/CLAUDE.md`, "Counters", rule 5). The status filter is served by `(tenant_id, status, code)`. Each `payablesBalance` is the stored counter C-004 (`supplier_balance`), read for the page's suppliers in one query through its primary key `(tenant_id, supplier_id)`. `payablesTotal` sums the tenant's C-004 rows (one per supplier that ever had an invoice, hundreds at most) through the same key when a person opens the list: no counter of its own (rule 5; db-reviewer 2026-11-23). It is the company's figure, whatever `q` and `status` keep, and it is read in the same transaction as the page but by a second statement, so an invoice posted between the two may show in one and not the other.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Proveedores" |
| 2 | Web | Sends `GET /api/v1/suppliers` and the five tile counts |
| 3 | System | Validates the parameters; reads the tenant's suppliers under RLS with the filters, ordered, one page plus one row, and the count; asks `SupplierHolds` for the page's balances and the company's total with the session's permissions |
| 4 | System | Answers `200` with the page, `total` and `payablesTotal` |
| 5 | Web | Shows the tiles and the table (Código, Proveedor with the trade name below, NIT, Productos o servicios, Saldo CxP, Estado); a row opens the supplier's page. The tile and the column "Saldo CxP" show when the answer carries `payablesTotal` (not `null`) |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.read` |
| 2 | Web | The menu entry is hidden for a user without it |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a `status` outside the six, an `origin` outside the two (slice T-SUP), `q` over 50 characters: `400 QUERY_PARAM_INVALID` with `params.param`. A sort field outside the whitelist: `400 SORT_FIELD_INVALID`. A `size` above 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: Search** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `q` |
| 2 | System | Keeps the suppliers whose code, legal name, trade name, NIT or products contain `q`, ignoring case and accents; a `q` that normalises to a NIT also matches the stored NIT with its punctuation removed |

**A2: Status** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends one or more `status` (repeated); the "stopped" tile sends `INACTIVO` and `BLOQUEADO` |
| 2 | System | Keeps the suppliers in any of them |

**A3: A reader who may not read the supplier invoices** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session lacks `supplier_invoice.read`: every `payablesBalance` and `payablesTotal` are `null` (not `0`: the reader is not told that nothing is owed) |
| 2 | Web | No "Saldo CxP" tile and no column |

**A4: Origin** (at Step 2), slice T-SUP

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `origin` `LOCAL` or `EXTERIOR` ("Locales", "Del exterior") |
| 2 | System | Keeps the suppliers of that origin; `q` also matches the foreign tax id with its punctuation removed |

#### API Endpoint

`GET /api/v1/suppliers`: synchronous. **Offset pagination** (`page`, `size` up to 200; a company has hundreds of suppliers). Filter whitelist: `q` (at most 50 characters), `status` (repeatable), `origin` (since slice T-SUP). Sortable fields: `code`, `legalName`; default `code` ascending, the id last. `code` is served by the unique `(tenant_id, code)`; `legalName` has no index of its own, a recorded exception to `backend/CLAUDE.md`, "Lists always have a sort": hundreds of rows per tenant are sorted in memory. `payablesBalance` is not sortable (it is `purchasing`'s figure, not a column of `supplier`). `total` is always present. The answer adds one field to the list shape of `API_CONVENTIONS.md`, section 5: `payablesTotal` (cents or `null`, A3), the company's payables whatever the filters, as UC-PAY-005 adds `totals`.

**Sample Response** `200`, shortened to one item

```json
{
  "items": [
    { "id": "0193c1a0-2b00-7a10-8c01-000000000s01", "code": "PRV-2026-000001", "status": "ACTIVO",
      "legalName": "Distribuidora La Económica, S.A.", "tradeName": "La Económica", "nit": "45871236",
      "products": "Abarrotes y limpieza", "round": { "number": 1, "status": "APPROVED", "submittedBy": "…", "validatedBy": "…" },
      "payablesBalance": 1120000, "version": 3, "…": "the other fields of the supplier's shape" }
  ],
  "page": { "size": 50, "hasNext": false, "total": 4 },
  "payablesTotal": 2435000
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-001-01 | List and tiles on screen | Seeded demo suppliers | Open "Proveedores", search "económica" | The tiles count the seeded suppliers by status; the search leaves one row | A row opens the supplier's page | e2e |
| TC-SUP-001-02 | Body, default order and total | Suppliers PRV-…-000002, PRV-…-000001 | `GET /suppliers` | `200`, codes ascending, `total` 2 | Every field of the shape present; accounts `null` | api |
| TC-SUP-001-03 | Sort by name and an invalid sort | Two suppliers with the same legal name, one other | `sort=legalName`; `sort=-legalName`; `sort=nit` | Names ascending, then descending; `400 SORT_FIELD_INVALID` for `nit` | The tie keeps the id order | api |
| TC-SUP-001-04 | Search and status | Suppliers in four statuses, one with NIT `1234567-K` | `q=ECONOMICA`; `q=1234567k`; `status=INACTIVO&status=BLOQUEADO`; `status=ACTIVO&size=1` | The matching rows; `total` counts them | `total` with `size=1` is the full count | api |
| TC-SUP-001-05 | Invalid parameters | none | `status=BAJA`; `q` of 51 characters; `size=201`; `foo=1` | `400` with the code of E2 | `params.param` names the parameter | api |
| TC-SUP-001-06 | No permission | A user without `supplier.read` | `GET /suppliers` | `403 AUTH_FORBIDDEN` | `params.permission` is `supplier.read` | api |
| TC-SUP-001-07 | Tenant isolation | Suppliers in tenants A and B | `GET /suppliers` as a user of B | Only B's | A's codes do not show; `total` counts B's | api |
| TC-SUP-001-08 | Balances and the total, after an invoice and after its void | Two active suppliers; a reader with `supplier.read` and `supplier_invoice.read` | `GET /suppliers` before any invoice; after an invoice of Q 1,120.00 to one and Q 56.00 to the other; with `status=PENDIENTE_VALIDACION`; after the first invoice is voided | `0` each and total `0`; `112000` and `5600`, total `117600`; no item, total still `117600`; `0` and `5600`, total `5600` | Each balance equals the stored C-004 row; no drift | api |
| TC-SUP-001-09 | No balance without `supplier_invoice.read` | An invoice recorded; a reader with `supplier.read` and `supplier.block` only | `GET /suppliers` | `200`; every `payablesBalance` and `payablesTotal` present and `null` | Not `0` | api |
| TC-SUP-001-10 | Tenant isolation of the balances and the total | An invoice of Q 1,120.00 in tenant A, one of Q 56.00 in tenant B | `GET /suppliers` as a reader of B; `GET` A's supplier | Only B's supplier, balance `5600`, `payablesTotal` `5600`; `404` | A's invoice in no figure | api |
| TC-SUP-001-11 | "Saldo CxP" on screen | Seeded demo suppliers and invoices; the administrator | Open "Proveedores" | The tile "Saldo CxP" with the company's total; the column with each supplier's balance | The tile does not filter | e2e |
| TC-SUP-001-12 | The origin filter and a foreign tax id searched (A4, slice T-SUP) | A LOCAL supplier; an EXTERIOR one of `US` with `foreignTaxId` `AB123` | `origin=EXTERIOR`; `origin=LOCAL`; `q=ab-123`; `origin=X`; `origin` twice | Each `200` with the one supplier; `400 QUERY_PARAM_INVALID` with `params.param` `origin` twice | `page.total` follows the filter; `payablesTotal` does not | api |
| TC-SUP-001-13 | The origin filter on screen (A4, slice T-SUP) | The first company's six seeded LOCAL suppliers (five before slice 14a's accounting firm); the administrator | "Origen": "Del exterior", then "Locales" | `origen=EXTERIOR` in the URL and the filtered empty state; `origen=LOCAL` and the six rows | The list's other filters keep working beside it | e2e |
| TC-SUP-001-14 | The people of the round and the marks of a supplier queue | Suppliers whose rounds were submitted, validated and edited by different people | The list as the submitter, the editor, the validator, another reviewer and a reader; the refused actions | `round.submittedBy` and `validatedBy` as `{ id, name }`, `round.submittedAt`, `waitingSince`; `barred.role` `SUBMITTER`, `EDITOR`, `VALIDATOR` as BR-APR-002 bars them; `422 APR_SEGREGATION_OF_DUTIES` with `params.role` | No mark without the permission of the step | api |
| TC-SUP-001-20 | The round's people are named and the wait is dated (UX-6, BR-AUD-005) | One supplier requested, one validated, one active | `GET /suppliers` | `200`; `round.submittedBy` `{ id, name }` (and `validatedBy` once validated, `null` before); `round.submittedAt`; `waitingSince` equals `submittedAt` for an open round | `waitingSince` is `null` for an approved supplier | api |
