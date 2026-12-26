### UC-CLI-002: See a customer and its approval history

**Goal:** The user reads a customer's data and who requested, validated and approved it.

**Description:** Returns the customer and every approval round with its steps, the newest round first, each step with its actor's name. The customer's page shows the data by the form's five sections (T-AR: "Segmento", the employee code when set, and "CUI" in place of "NIT" for a person identified so, under General; the subtitle "CLI-… · CUI …"), the effective account of each role (the customer's own, or "Cuenta del sistema: …" for an empty one; "No aplica" for the IVA debit of an exempt customer), the history, and the actions the user may take in the customer's status: "Editar", "Validar", "Aprobar", "Rechazar", "Inactivar o bloquear", "Reactivar". An action the user is barred from by segregation of duties is shown disabled with the reason ("Usted envió esta solicitud"). The consumer final shows "Creado con la empresa" in place of a history, and only "Editar" (for its contact fields, BR-CLI-007). **7b-1** (designed with UC-SAL, built with it): for who may read the sales, a section "Ventas y cuentas por cobrar" with "Saldo CxC", "Disponible" (a credit customer's limit less its balance) and the customer's latest 10 sales through UC-SAL-001 (`customerId`), and "Facturar" for `sale.create` on an ACTIVO customer (A3). Tested under UC-SAL-003 (TC-SAL-003-21, TC-SAL-003-23).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens a customer from the list or the tray |

**Preconditions:** Permission `customer.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-CLI-005, BR-CLI-007, BR-APR-002, BR-APR-005, BR-SAL-050

**Prototype:** `bba29ClientDetail` L6995. Deliberate differences: rows of "Prototype parity".

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a customer |
| 2 | Web | Sends `GET /api/v1/customers/{id}` and, for the empty accounts, `GET /api/v1/system-accounts` when the user holds `account.read` |
| 3 | System | Reads the customer under RLS, its rounds and steps (`approval.api.Approvals.history`) and the names of the steps' actors |
| 4 | System | Answers `200` with the customer's shape plus `rounds`, and `ETag` |
| 5 | Web | Shows the page |

**What is owed back** (BR-SAL-050, T-REF stage 4): the answer carries `refundsOwed`, the cents the company owes the customer on its sales, when the session holds `sale.read`; it is absent otherwise, and it is never netted against `receivablesBalance`. The page shows it above 0 as "Por devolver al cliente" beside "Saldo por cobrar", in "Ventas y cuentas por cobrar", with a link "Reembolsos a clientes" to "Por reembolsar" filtered to the customer (`/ventas/reembolsos?vista=porReembolsar&cliente={id}`, UC-SAL-062) for a user with `customer_refund.read`; on screen in TC-SAL-064-10.

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.read` |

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

**A2: The consumer final** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `rounds` is `[]` and `round` `null` |
| 2 | Web | "Creado con la empresa" and the note that its fiscal, credit and accounting data are fixed |

**A3: Sales and receivables** (at Step 5) (BR-CLI-005), 7b-1; receipts with 7b-2

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `receivablesBalance` as in UC-CLI-001 A3 (C-005, no payroll deductions since V270 slice A3); a `SOCIO`'s sales with a store-credit plan show it on the plans per invoice (UC-SAL-049) |
| 2 | Web | When it is not `null`: the section "Ventas y cuentas por cobrar" with "Saldo CxC", "Disponible" (credit customers), the latest 10 sales (`GET /api/v1/sales?customerId=…&size=10`, UC-SAL-001, with `sale.read`: Número, Fecha, Condición, Total, Saldo, Estado FEL, each a link to UC-SAL-002; "Sin ventas." when none) and "Ver todas las facturas" (the list filtered). "Facturar" for `sale.create` on an ACTIVO customer opens `/ventas/nueva?cliente={id}` (UC-SAL-003); it shows for the consumer final too. **7b-2** (designed with UC-SAL, 2026-11-25): each sale's "Saldo" is its total less its receipts, "Pagada" at 0; for a user with `receipt.read` the section adds the latest 10 receipts (`GET /api/v1/receipts?customerId=…&size=10`, UC-SAL-007: Número, Fecha, Forma, Referencia, Monto, Estado, each a link to UC-SAL-008; "Sin cobros." when none) and "Ver todos los cobros"; "Registrar cobro" for `receipt.create` opens `/ventas/cobros/nuevo?cliente={id}` (UC-SAL-009 A1) while the customer has a balance, in any status (BR-SAL-017); and "Antigüedad" opens "Cuentas por cobrar" filtered by the customer (UC-SAL-006 A2). The receipts reach the page only through UC-SAL-007, so `partners` reads nothing new; tested under UC-SAL-009 (TC-SAL-009-01). **10a-2** (built 2026-11-27, backend 078ce6e, web f98a692): a returned cheque's receipt lists as "Devuelto" and "Saldo CxC" is back up by its amount (tested under UC-SAL-011, TC-SAL-011-10) |

#### API Endpoint

`GET /api/v1/customers/{id}`: synchronous. Answers the customer's shape plus `rounds`: `[{ number, status, openedAt, closedAt, steps: [{ kind, actor: { id, name }, occurredAt, reason }] }]`, rounds newest first, steps in the order they happened (as UC-SUP-002). `ETag` is the version.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-002-01 | Customer's page on screen | A seeded active customer with no accounts of its own | Open it from the list | Its sections; "Cuenta del sistema" with the system account for receivables; the history with three steps and their names | "Editar" shown to the administrator | e2e |
| TC-CLI-002-02 | Body with rounds | A customer approved, then changed sensitively (round 2 open) | `GET /customers/{id}` | `200`, `ETag`, two rounds: 2 `OPEN` with SUBMIT, 1 `APPROVED` with three steps | Actor names resolved; `round.number` 2 | api |
| TC-CLI-002-03 | Not found and tenant isolation | A customer of tenant A | `GET` it as a user of B; a random id; `abc` | `404 RESOURCE_NOT_FOUND` each time | | api |
| TC-CLI-002-04 | No permission | A user without `customer.read` | `GET /customers/{id}` | `403 AUTH_FORBIDDEN` | | api |
| TC-CLI-002-05 | Read only for a reader | The auditor (`customer.read` only), a customer under review | Open it | Its data and history | No "Editar", "Validar", "Aprobar", "Rechazar", "Inactivar o bloquear" or "Reactivar"; no "Nuevo cliente" on the list | e2e |
| TC-CLI-002-06 | The consumer final | A new company | `GET` its consumer final | `200`, `finalConsumer` true, `nit` `CF`, `customerType` `CONSUMIDOR_FINAL`, `status` `ACTIVO`, credit off, not exempt, `rounds` `[]`, `round` `null` | No account or dimension of its own | api |
| TC-CLI-002-07 | What is owed back (BR-SAL-050) | A customer owed Q300.00 on a paid sale | `GET` with and without `sale.read` | `refundsOwed` 30000, then absent | `receivablesBalance` not netted | api |
