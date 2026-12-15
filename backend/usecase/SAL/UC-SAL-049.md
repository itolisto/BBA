### UC-SAL-049: See the store-credit plans per invoice

**Goal:** A reader sees each associate's credit sale on the store-credit path: its split into Abarrotes, Souvenirs and the rest, its plan, and the monthly schedule of what falls due, so the month's deductions can be prepared.

**Description:** V270 build, track T-AR, slice A1 (designed 2026-12-14; BR-SAL-046; V270's plans per invoice, L29201-29204). Each `CREDITO` sale of a `SOCIO` customer with its plan row `sale_store_credit` (UC-SAL-003 A20) and an open balance, with its schedule computed. It is the part of V270's "Descuentos por planilla" that slice A1 delivers; the monthly batch, the holds and the ledger per associate are slice A2's, and slice 20f's "Cuotas de nómina" (UC-SAL-047) was retired by slice A3, which makes this plan list the only one. Served by `sales`; the permission `store_credit.read` is declared by `partners` (UC-CLI-026) and used here. One operation per use case (`scripts/contract-check.py`): the task list's "UC-SAL-047 (rev.)" for this endpoint is this use case.

| Field | Value |
|---|---|
| Primary Actor | Store-credit reader |
| Trigger | Opens "Descuentos por planilla" (`/ventas/descuentos-por-planilla`, rail id `payroll-deductions`) |

**Preconditions:** Permission `store_credit.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-046, BR-APR-005

**Prototype:** V270 `PlanillaBBA`'s plans per invoice (L29201-29204: the invoice, the associate, the Abarrotes and Souvenirs, the turn, the instalments, the first month) and its schedule (`calendario`, L28761-28770). Parity table "V270 (`PlanillaBBA`, track T-AR slice A1)" in `UseCase-SAL.md`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/store-credit/plans?month=&customerId=` (the tabs "Condensado para RR. HH." and "Cédula analítica" of the same page are slice A2's) |
| 2 | System | Validates the parameters (E2); `month` is `YYYY-MM`, default the current month in Guatemala; reads in one read-only transaction the plans whose `firstMonth` is on or before `month` and whose invoice has an open balance (the total less receipts, abonos and credit notes), with the sale, the customer and the stamped version's number |
| 3 | System | Computes each plan's schedule: Abarrotes whole in `firstMonth`; Souvenirs in `instalments` monthly instalments from `firstMonth`, each Souvenirs ÷ n rounded down and the remainder adding one cent to each of the first instalments (BR-SAL-046). A plan whose Souvenirs are pending has no Souvenirs lines and the state `SOUVENIRS_PENDIENTES`, else `PROGRAMADA`; `dueInMonth` is the sum of the lines whose month is `month` |
| 4 | System | Answers `200` with `month`, `items` (`sale` `{ id, number, saleDate, total }`, `customer` `{ id, code, legalName, employeeCode }`, `groceries`, `souvenirs`, `other`, `turn`, `instalments`, `firstMonth`, `matrix` `{ id, number }` or `null`, `balance`, `dueInMonth`, `state`, `schedule` `[{ group, no, of, month, amount }]`, `version`), `summary` (`plans`, `groceriesDue`, `souvenirsDue`, `pending`) and `page` |
| 5 | Web | The table (Asociado with the employee code, Factura, Fecha, Abarrotes, Souvenirs, Otros, Turno, Cuotas, Primer mes, Matriz, Estado) and, per row, its schedule |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit.read`.

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`: a `month` not `YYYY-MM`, an unknown `state`, a malformed `customerId`, an unknown or repeated parameter: `400` with `params.param`; an unknown sort `400 SORT_FIELD_INVALID`; `size` above 200 `400 PAGE_SIZE_INVALID`.

#### Alternative Flows

**A1: Which plans a month keeps** (at Step 2): a plan appears from its `firstMonth` on while its invoice has a balance; a month before it shows none of its lines. Without `month` the current month in Guatemala.

**A2: An example** (at Step 3): Abarrotes Q1,500.00 and Souvenirs Q1,000.01 in 3 instalments, sold on 2026-12-20: `firstMonth` `2027-01`, the schedule `AB` 1 of 1 in 2027-01 for 150000, `SO` 1 of 3 in 2027-01 for 33334, 2 of 3 in 2027-02 for 33334 and 3 of 3 in 2027-03 for 33333 (the cents add up to 100001); with `month=2027-02`, `dueInMonth` 33334.

#### API Endpoint

`GET /api/v1/store-credit/plans`: synchronous, read-only. **Offset pagination** (`size` up to 200). Filters: `month` (`YYYY-MM`, default the current month in Guatemala), `customerId`, `state` (repeatable: `PROGRAMADA`, `SOUVENIRS_PENDIENTES`). Sortable: `saleDate`, `customer`; default the customer's legal name, then the sale date and the id. **Counts:** `COUNT` of the filtered set (justified: the plans and their schedules are computed in memory and a company's open associate sales are a few thousand; the summary covers every row). Volume plan: the plans are read through `sale_store_credit_month_idx` and `sale_store_credit_customer_idx` (both start with `tenant_id`), the sale through its primary key. No `If-Match`, no `Idempotency-Key`.

**Error codes:** `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-049-01 | The plans and their schedule (BR-SAL-046) | A matrix version in force; invented associates only: a `SOCIO` credit sale of Abarrotes Q1,500.00 and Souvenirs Q1,000.01 on 2026-12-20 with 3 instalments; a fully collected sale | `GET ?month=2027-02` | `200` | The first plan: `groceries` 150000, `souvenirs` 100001, `other` 0, `firstMonth` `2027-01`, `schedule` AB 150000 in 2027-01 and SO 33334, 33334, 33333 in 2027-01, 2027-02, 2027-03; `dueInMonth` 33334; the collected sale absent; `summary.souvenirsDue` 33334 | api |
| TC-SAL-049-02 | Pending Souvenirs and the state filter | A sale issued with no version in force; a third purchase | `GET`; `?state=SOUVENIRS_PENDIENTES`; `?state=PROGRAMADA` | `200` | The pending plans have `turn`, `instalments` and `matrix` `null`, no SO line, `state` `SOUVENIRS_PENDIENTES`, counted in `summary.pending`; each filter keeps its own | api |
| TC-SAL-049-03 | The month | A plan with `firstMonth` 2027-01; the clock on 2027-01-15 in Guatemala | `GET` without `month`; `?month=2026-12`; `?month=2027-03` | The plan listed; absent; listed with 33333 due | With the clock at 2027-01-01T03:00Z the default month is December 2026 (Guatemala, not UTC) | api |
| TC-SAL-049-04 | Sort, page, parameters and permission | Plans of three customers | Default order; `?sort=saleDate`; `?sort=-customer`; `?sort=balance`; `?size=201`; `?month=2027-13`; `?state=X`; `?customerId=x`; `?foo=1`; a user without `store_credit.read` | Customer's legal name, sale date, id; ascending sale dates; descending names; `400 SORT_FIELD_INVALID`; `400 PAGE_SIZE_INVALID`; `400 QUERY_PARAM_INVALID` ×4; `403 AUTH_FORBIDDEN` with `permission` `store_credit.read` | A tie on the customer keeps the order by sale date, then id; `page.hasNext` right at the page edge | api |
| TC-SAL-049-05 | `customerId` and tenant isolation | Plans in tenants A and B | `?customerId=` of A's associate as A; as B; B's own list | A's plans of that customer; an empty list for B (another company's id); B's own | | api |

---
