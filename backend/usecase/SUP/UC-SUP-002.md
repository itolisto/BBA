### UC-SUP-002: See a supplier and its approval history

**Goal:** The user reads a supplier's data and who requested, validated and approved it.

**Description:** Returns the supplier and every approval round with its steps, the newest round first, each step with its actor's name. The supplier's page shows the data by the form's four sections, the effective account of each role (the supplier's own, or "Cuenta del sistema: …" for an empty one), the history, and the actions the user may take in the supplier's status: "Editar", "Validar", "Aprobar", "Rechazar", "Inactivar o bloquear", "Reactivar". An action the user is barred from by segregation of duties is shown disabled with the reason ("Usted envió esta solicitud"). For who may read the supplier invoices (`supplier_invoice.read`) the page has the section "Facturas / cuentas por pagar": the supplier's balance (`payablesBalance`), "Utilizado" (the balance against the credit limit, computed by the web; a limit of 0 is no limit, BR-PAY-003), the supplier's latest invoices read through UC-PAY-001 (`supplierId`, newest first, one page of 10) with a link to all of them, "Registrar factura" (`supplier_invoice.post`, an ACTIVO supplier) to the record page with the supplier chosen (UC-PAY-003), and "Ver cuentas por pagar" (`payment.read`) to the payables report filtered to the supplier (UC-PAY-005). **6c-2 (built 2026-11-23):** for who holds `payment.read`, a section "Pagos": the supplier's latest payments through UC-PAY-006 (`supplierId`, newest first, one page of 10; Fecha, Número, Método, Referencia, Total, Estado, Partida; "Aún no hay pagos registrados." when none) with "Ver todos los pagos", and "Registrar pago" (`payment.prepare`, an ACTIVO supplier with `payablesBalance` above 0) to the payment's page with the supplier chosen (UC-PAY-008 A1). Tested under UC-PAY-008 (TC-PAY-008-01). **Slice T-SUP** (designed 2026-12-08): the page shows the origin and the country with the NIT or the foreign tax id; it gains the tabs "Documentos" (UC-SUP-020..023) and, for a LOCAL supplier and a user with `dte_import.read`, "DTE SAT recibidos" (A5), and a link to the supplier's authorised third parties (UC-SUP-024 with `supplierId`).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a supplier from the list or the tray |

**Preconditions:** Permission `supplier.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-SUP-022, BR-APR-002, BR-APR-005

**Prototype:** `bba19SupplierDetail` L6387, `detail` L5916. Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a supplier |
| 2 | Web | Sends `GET /api/v1/suppliers/{id}` and, for the empty accounts, `GET /api/v1/system-accounts` when the user holds `account.read`; with `supplier_invoice.read`, `GET /api/v1/supplier-invoices?supplierId={id}&size=10` (UC-PAY-001); 6c-2: with `payment.read`, `GET /api/v1/supplier-payments?supplierId={id}&size=10` (UC-PAY-006) |
| 3 | System | Reads the supplier under RLS, its rounds and steps (`approval.api.Approvals.history`), the names of the steps' actors, and its balance from `SupplierHolds` with the session's permissions |
| 4 | System | Answers `200` with the supplier's shape plus `rounds`, and `ETag` |
| 5 | Web | Shows the page, and the section "Facturas / cuentas por pagar" when `payablesBalance` is not `null` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.read` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist, belongs to another tenant, or is not a UUID. Answers `404` |
| 2 | Web | Shows the not-found state with a link to the list |

#### Alternative Flows

**A1: No `account.read`** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | An empty account reads "Cuenta del sistema" without naming it |

**A2: No `supplier_invoice.read`** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `payablesBalance` is `null` |
| 2 | Web | No section "Facturas / cuentas por pagar" and no invoice read |

**A3: The section's actions** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Registrar factura" only with `supplier_invoice.post` and an ACTIVO supplier (UC-PAY-003 E4 refuses the others): opens `/compras/facturas/nueva?proveedor={id}` |
| 2 | Web | "Ver cuentas por pagar" only with `payment.read`: opens `/compras/cuentas-por-pagar?proveedor={id}`; "Ver todas las facturas" opens `/compras/facturas?proveedor={id}` |

**A4: The section "Pagos"** (at Step 5), built with increment 6c-2

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Only with `payment.read`: the supplier's latest payments; a row opens the payment (UC-PAY-007); "Ver todos los pagos" opens `/compras/pagos?proveedor={id}` |
| 2 | Web | "Registrar pago" only with `payment.prepare`, an ACTIVO supplier and `payablesBalance` above 0 (UC-PAY-008 E6 refuses the others): opens `/compras/pagos/nuevo?proveedor={id}` |

**A5: The tab "DTE SAT recibidos"** (at Step 5), slice T-SUP

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Only for a LOCAL supplier and a user with `dte_import.read`: reads `GET /api/v1/received-dtes?nit={nit}` (UC-INT-008; `partners` cannot read `integrations`, so the web composes the tab) and shows Fecha, Serie / número DTE, Total, Estado and Vínculo contable (the invoice's number, a link to it with `supplier_invoice.read`), with the note "Las facturas vinculadas ya tienen un registro; no deben contabilizarse nuevamente. Para pagar saldos, use Tesorería." |

#### API Endpoint

`GET /api/v1/suppliers/{id}`: synchronous. Answers the supplier's shape (with `payablesBalance`, A2) plus `rounds`: `[{ number, status, openedAt, closedAt, steps: [{ kind, actor: { id, name }, occurredAt, reason }] }]`, rounds newest first, steps in the order they happened. `ETag` is the version.

**Sample Response** `200`, `ETag: "3"`, the rounds only

```json
{ "rounds": [ { "number": 1, "status": "APPROVED", "openedAt": "2026-11-21T15:00:00Z", "closedAt": "2026-11-21T16:10:00Z",
  "steps": [ { "kind": "SUBMIT", "actor": { "id": "…", "name": "Compras Demo" }, "occurredAt": "2026-11-21T15:00:00Z", "reason": null },
             { "kind": "VALIDATE", "actor": { "id": "…", "name": "Revisor Demo" }, "occurredAt": "2026-11-21T15:40:00Z", "reason": null },
             { "kind": "APPROVE", "actor": { "id": "…", "name": "Logística Demo" }, "occurredAt": "2026-11-21T16:10:00Z", "reason": null } ] } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-002-01 | Supplier's page on screen | A seeded active supplier with no accounts of its own | Open it from the list | Its sections; "Cuenta del sistema" with the system account for payables; the history with three steps and their names | "Editar" shown to the administrator | e2e |
| TC-SUP-002-02 | Body with rounds | A supplier approved, then changed sensitively (round 2 open) | `GET /suppliers/{id}` | `200`, `ETag`, two rounds: 2 `OPEN` with SUBMIT, 1 `APPROVED` with three steps | Actor names resolved; `round.number` 2 | api |
| TC-SUP-002-03 | Not found and tenant isolation | A supplier of tenant A | `GET` it as a user of B; a random id; `abc` | `404 RESOURCE_NOT_FOUND` each time | | api |
| TC-SUP-002-04 | No permission | A user without `supplier.read` | `GET /suppliers/{id}` | `403 AUTH_FORBIDDEN` | | api |
| TC-SUP-002-05 | Read only for a reader | The auditor (`supplier.read` only), a supplier under review | Open it | Its data and history | No "Editar", "Validar", "Aprobar", "Rechazar", "Inactivar o bloquear" or "Reactivar"; no "Nuevo proveedor" on the list | e2e |
| TC-SUP-002-06 | The balance on the page | Two invoices of one supplier (Q 1,120.00 and Q 112.00); a supplier with none | `GET` the first as a reader with `supplier_invoice.read`; as one without; `GET` the second | `123200`; `null` (the field present); `0` | | api |
| TC-SUP-002-07 | "Facturas / cuentas por pagar" on screen | A seeded active supplier; the administrator | Open it; press "Registrar factura"; back; press "Ver cuentas por pagar" | The balance, "Utilizado" and the supplier's invoices; the record page with the supplier chosen; the payables report filtered to it | The section's invoices are the supplier's only | e2e |
