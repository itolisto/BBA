### UC-SAL-047: See the payroll instalments

**Slice A1 of the V270 build (track T-AR, designed 2026-12-14):** this use case's content, slice 20f's endpoint `GET /api/v1/payroll-instalments`, its page "Cuotas de nómina" and its test cases, stays **until slice A3**, which removes slice 20f. V270's plans per invoice, `GET /api/v1/store-credit/plans`, are UC-SAL-049 (one operation per use case, `scripts/contract-check.py`), which A2 and A3 build on; its A2 part, the ledger per associate ("Cédula analítica", on screen and as `.xlsx`), is UC-SAL-058 and UC-SAL-059 (one operation per use case), and the month, the batches and the holds are UC-SAL-050..057.

**Goal:** A reader sees each associate's credit sale recovered by payroll deduction: its plan, what has been deducted and what the next pay period will deduct; human resources sees the month's total.

**Description:** Slice 20f (designed 2026-12-11, BR-PRL-034; V231's "Cuotas de nómina"). Every `CREDITO` sale of a `SOCIO` customer with an open balance or a deduction in the month: its plan (UC-SAL-048), the deductions so far, the balance less them (BR-CLI-005 as revised), the instalments left and the next instalment (the pay period's end and amount: the balance divided by the instalments left, the last taking the remainder), and whether the customer's employee code matches an `ACTIVO` labour file (`payroll.api.EmployeeFiles`): an unmatched one is listed `SIN_EXPEDIENTE` and not deducted. The summary gives, per pay period ending in the month, the number of sales and the amount due, the figure the payroll run will deduct (`StoreCreditDeductions.due`). Served by `sales`.

| Field | Value |
|---|---|
| Primary Actor | Reader (`sale.read`) |
| Trigger | "Cuotas de nómina" (`payroll-instalments`) in the rail's receivables group |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-034, BR-CLI-005, BR-APR-005

**Prototype:** V231 "Cuotas de nómina" (L28406-28505; counts only, no person's data): instalments typed per sale, "Conciliar abono" by hand. Deliberate: at least five periods (R-19 a), deducted by the approved run, a receipt lowering the instalments left on its own.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/payroll-instalments?month=&state=&customerId=` |
| 2 | System | Validates the parameters (E2); reads in one read-only transaction the sales with their plans, live deductions and balances, and the labour files of their employee codes (one call) |
| 3 | System | Computes each sale's state (`DEDUCIENDO`, `SIN_EXPEDIENTE`, `SALDADA` once its balance is 0 in the month) and next instalment, and the month's summary |
| 4 | System | Answers `200` with `month`, `items` (`sale` `{ id, number, saleDate, total }`, `customer` `{ id, code, legalName, employeeCode }`, `plan` `{ instalments, firstPeriodEnd }`, `deducted`, `balance`, `instalmentsLeft`, `next` `{ periodEnd, amount }` or `null`, `state`, `version` of the sale), `summary` (`[{ periodEnd, sales, amount }]`, `unmatched` `{ sales, balance }`) and `page` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `sale.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `month` not `YYYY-MM` or before 2026-01; an unknown `state`; a malformed `customerId`; an unknown parameter: `400` with `params.param`; an unknown sort; `size` above 200 |

#### Alternative Flows

**A1: The default month** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `month`: the current month in Guatemala |

**A2: The page** (Web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The tiles "Por descontar este mes", "Ventas en cuotas", "Sin expediente"; the table (Socio with the employee code, Factura, Fecha, Total, Descontado, Saldo, Cuotas pendientes, Próxima cuota, Estado); "Cambiar plan" on a row for `customer.approve` (UC-SAL-048); "Imprimir" and "Descargar CSV" (`report.export`, as UC-SAL-025 A2) for human resources |

#### API Endpoint

`GET /api/v1/payroll-instalments`: synchronous. **Offset pagination** (`size` up to 200); the summary covers every row. Filters: `month`, `state` (repeatable), `customerId`. Sortable: `saleDate`, `balance`, `customer`; default the customer's legal name, then the sale date and the id. Volume plan: 2 000 open `SOCIO` sales, read through `sale_credit_customer_idx` and `(tenant_id, sale_id)` on `sale_payroll_deduction`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).


#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-047-01 | Plans and next instalments (BR-PRL-034) | Invented associates only: a Q1,000.00 credit sale with 5 instalments and one deducted; a sale whose customer's employee code matches no file; a sale paid off this month by a receipt | The month | `200` | The first `DEDUCIENDO`, 4 left, next 20000; the second `SIN_EXPEDIENTE` and in `unmatched`; the third `SALDADA`; the summary equals `StoreCreditDeductions.due` for the period | api |
| TC-SAL-047-02 | The default plan (UC-SAL-003 A17) | A `SOCIO` customer with credit; a `PUBLICO` cash sale | A credit sale on the 20th; the cash sale | `201` each | The first's plan 5 instalments from the first pay period ending after the 20th; the cash sale none | api |
| TC-SAL-047-03 | A deduction lowers every balance (BR-CLI-005, UC-SAL-006, UC-CLI-001 A3, UC-SAL-003 A17) | A `SOCIO` with limit Q1,000.00 owing Q900.00 | Approve a run deducting Q200.00; read the customer, the aging and C-005; issue a credit sale of Q250.00; void the run; issue it again | The balances Q700.00 everywhere; `201`; balances back to Q900.00; `422 SAL_CREDIT_LIMIT_EXCEEDED` | The drift check empty; a receipt's bound is the balance less the deduction | api |
| TC-SAL-047-04 | The statement shows deductions (UC-SAL-025) | As above | The statement over the run's approval and its void | `200` | `PAYROLL_DEDUCTION` a credit with the run's number and the period; `PAYROLL_DEDUCTION_RELEASE` a charge; the closing equals the aging | api |
| TC-SAL-047-05 | Parameters, permission, tenancy | Company B's associate sales | `month=2026-13`; `state=X`; without `sale.read`; as company A | `400`; `400`; `403`; none of B's | | api |
| TC-SAL-047-06 | On screen | The demo associate's credit sale (an invented person) | Open "Cuotas de nómina" | The row with its plan | "Próxima cuota" and the tile "Por descontar este mes" | e2e |
