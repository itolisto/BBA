### UC-SAL-048: Retired: Set a sale's payroll instalment plan

**Status: Retired** (2026-12-15, V270 build, track T-AR, slice A3). The id is never reused. This use case was slice 20f's `PUT /api/v1/sales/{id}/payroll-plan`: the commercial manager lengthened or postponed an associate's payroll instalment plan (5 to 24 instalments, BR-PRL-014). Slice A3 removes slice 20f (no store deduction in the payroll run, no 20f plan created at a `SOCIO`'s credit sale), so the endpoint, its dialog "Cambiar plan", its error codes `SAL_PAYROLL_PLAN_INVALID` and `SAL_SALE_HAS_PAYROLL_DEDUCTION` (both retired, never reused) and its test cases TC-SAL-048-01..05 are removed; the contract line below is the endpoint as it was, kept only so the use case table reads as one row per id.

**Replaced by:** BR-SAL-048 (the associate's credit is collected by the monthly batch to RR.HH., not by the payroll run: UC-SAL-053..056, the workbook UC-SAL-054) and BR-CLI-019 (the matrix that sets the plan's instalments); an associate's plan is the matrix's (`sale_store_credit`, BR-SAL-046, UC-SAL-003 A20), changed only by reconciling a held invoice (UC-SAL-057). The approved list names "BR-CLI-019 and UC-SAL-054" with its own numbering, in which UC-SAL-054 is the reconciliation, built as UC-SAL-057.

#### API Endpoint

`PUT /api/v1/sales/{id}/payroll-plan`: removed by slice A3 (no operation in `backend/openapi.json`).
