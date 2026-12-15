### UC-SAL-047: Retired: See the payroll instalments

**Status: Retired** (2026-12-15, V270 build, track T-AR, slice A3). The id is never reused. Slice A3 converts nothing: no 20f instalment becomes a Souvenirs instalment of `sale_store_credit`. This use case was slice 20f's list `GET /api/v1/payroll-instalments` ("Cuotas de nómina"): each associate's credit sale recovered by payroll deduction, its plan, what had been deducted and the next instalment. Slice A3 removes slice 20f: payroll no longer deducts the store credit (the monthly batch collects it, BR-SAL-048), so the endpoint, its page, its state `SIN_EXPEDIENTE` and its test cases TC-SAL-047-01..06 are removed (TC-SAL-047-90, the drop migration's, stays below); the contract line below is the endpoint as it was, kept only so the use case table reads as one row per id.

**Replaced by:** UC-SAL-049 (the plans per invoice, `GET /api/v1/store-credit/plans`), UC-SAL-058 and UC-SAL-059 (the ledger per associate), and the monthly batch, UC-SAL-050..057 (BR-SAL-046..049).

**What stays:** the audit label `payroll_plan` (the i18n of the audit log keeps it, because audit events written by slice 20f still need their label).

#### API Endpoint

`GET /api/v1/payroll-instalments`: removed by slice A3 (no operation in `backend/openapi.json`).

#### Test Cases

The use case's own test cases TC-SAL-047-01..06 are removed with its endpoint. TC-SAL-047-90 is kept here because the migration that removes slice 20f belongs to this retirement (a test case id needs a use case that has it, `scripts/contract-check.py`); the other removed ids are never reused.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-047-90 | The drop fails closed and otherwise removes slice 20f whole (migration `V20261214570000__sal_drop_payroll_instalments`; with the decision "T-AR A3 calls") | A scratch database migrated to the version before, as the owner role; rows written with the triggers off: a `sale_payroll_plan` row; a released `sale_payroll_deduction` row; a `payroll_run_line` with the concept `DESCUENTO_TIENDA`; then none of them | Run the migration with each row in turn, then with none | The migration fails with the counts, rolls back whole and leaves the schema and the data as they were (three times); with none it succeeds | The message names the count of each of the three; the tables exist with forced RLS and the migration is not recorded after each failure; after the success the 20f tables, triggers and functions are gone, nothing in the schema still names them or the concept, the restated functions keep owner, security, search path and grants, the concept check refuses `DESCUENTO_TIENDA` and accepts the others, `payroll_run_line` keeps its RLS | api |
