# UseCase-APR

## Module Overview

The approval plans the engine runs (ADR-0017), shown read only: for each subject type, who opens a round, the steps of each amount tier with the permissions that take them, and the bars of segregation of duties. Backend module `approval` (the endpoint and the declaration's shape, `approval.api.ApprovalPlans`); each subject module declares its own plan next to the code that applies it: `partners` (SUPPLIER, CUSTOMER), `inventory` (STOCK_TRANSFER) and `purchasing` (PURCHASE_ORDER, PAYMENT). Web area `auth`: the tabs "Planes de autorización" and "Segregación de funciones" of "Usuarios y perfiles" (`/usuarios/planes`, `/usuarios/segregacion`).

Written 2026-12-07 (slice 23a, track T7; ids UC-APR-001..004 reserved for T7, plan §5e; the user's approval of the list the same day, with its recommendation: a new `approval_plan.read` for `ADMIN` and `AUDITOR`, decision 3).

The engine itself (rounds, steps, segregation) has no endpoint: each subject's use case runs it (UC-SUP-005..007, UC-CLI-005..007, UC-INV-009..011, UC-PUR-005..008, UC-PAY-008, UC-PAY-009, UC-PAY-011). ADR-0017 does not change.

Not written yet, with where each belongs:

- A plan configured per company (other tiers, other permissions): not asked for; the plans are the code's and the same for every company.
- The subject types the engine does not run yet: BR-APR-001 names JOURNAL, SAT, PAYROLL, ASSET and PERIOD as approvable, but none has a round (a manual entry posts on save, BR-JRN-006; a period close is one action). The screen shows only the types the engine runs. Slices 12c (a price difference, the order tiers of R3), 13 (`PERIOD_REOPEN`), 18 (the budget's approval), 19 and 20 add their types, each with its declaration and its texts; `ApprovalPlanRegistryTest` fails while a type has none.
- The profile matrix of V136 (L7251): with the company's own profiles, slice 23b.

## Entities

None. The plans are declarations in code (`approval.api.ApprovalPlan`), read on each request; no table, no company setting. The steps of a round stay the database's (`approval_round_step_count_ck`, `approval_subject_steps()`; ADR-0017, amendment 2): the declarations describe them and two tests keep them equal (UC-APR-001, "Drift").

**Counts:** none; ten plans (five until slice 12c added the waiting supplier invoice and an order's revision, seven until slice 13a added the period's reopening, eight until slice 19b added an asset's movement, nine until slice 18c added the budget).

## Actors

| Actor | Description |
|---|---|
| Auditor | A user whose profile grants `approval_plan.read` (`ADMIN` and `AUDITOR` in the seeds) |

---

## Use Cases by Actor

### Auditor Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-APR-001 | List the approval plans in force | `GET /api/v1/approval-plans` | `approval_plan.read` | BR-APR-005 (and shows the plans' rules, below) V338 HR-3 stage A (2026-12-19): `payroll` declares `PAYROLL_FILE_CHANGE` (`PayrollFileChangeApprovalPlans`, the twenty-third plan; `ApprovalPlanListApiTest`); its web label and the e2e count follow with the web stage. |

---

## Use Cases

The endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request"; their failures (`AUTH_UNAUTHENTICATED`) are not described again.

- [UC-APR-001: List the approval plans in force](APR/UC-APR-001.md)

### Prototype parity

| V136 | Ours | Kind |
|---|---|---|
| Eight three-level text plans (`PLANS27` L7225-7234) that no code reads | UC-APR-001 | deliberate: the plans the engine runs (eight, nine since slice 17-adj), with their real steps, permissions and amounts |
| "Tesorería ejecuta" as a step of the payment plan | UC-APR-001 | deliberate: not a step; a payment is approved or rejected in one step after its preparation (BR-PAY-017) |
| "Segregación de funciones" (`sod27` L7253), including "Contabilidad: captura ≠ aprobación sensible" and "SAT/FEL: importación ≠ posteo de excepciones" | UC-APR-001 A1 | deliberate: only what is enforced; a manual entry posts on save (BR-JRN-006) and an import records invoices (BR-INT-005), so those two are not shown |
| The profile matrix (L7251) | none | deferred: with the company's own profiles, slice 23b |

## Implementation Status

| UC | Status |
|---|---|
| UC-APR-001 | Implemented (backend and web; slice 23a stage 4, 2026-12-07); the plans of slice 12c (a waiting supplier invoice, an order's revision) and the purchase order's R3 tiers added at 12c's merge, 2026-12-07; revision 17-adj designed 2026-12-08: `inventory` also declares `STOCK_ADJUSTMENT` (`AdjustmentApprovalPlans`: one step, approve or reject with `stock_adjustment.approve`, the submitter barred), built with the posting stage; revision designed 2026-12-08 (slice 18c): the budget's plan, declared by `reporting`; backend built 2026-12-08 (stage 4: `reporting.rep.BudgetApprovalPlans`, the ninth plan), its subject's text on the plans screen with it (`auth.plans.subject.BUDGET`; TC-APR-001-01's count of nine edited, run with the slice's web stage, 2026-12-08). TC-APR-001-02 and TC-APR-001-03 moved from `purchasing` to `reporting` (`rep.ApprovalPlanListApiTest`), now the lowest module with every subject module on its classpath; TC-APR-001-05 stays in `purchasing`; at 17-adj's merge (2026-12-08) the adjustment's plan is the eleventh, second in the list (TC-APR-001-02 in `rep.ApprovalPlanListApiTest`, TC-APR-001-01's count of eleven in the e2e). Slice 14a stage 3 (2026-12-10): the plan of `SAT_PAYMENT` (`SatPaymentApprovalPlans`), backend implemented (tests `ApprovalPlanListApiTest`, `ApprovalPlanRegistryTest`), its web label `plan-texts.ts`; e2e `apr.plans.spec.ts` counts 12 plans; V270 slice A1 (designed 2026-12-14): `partners` also declares `STORE_CREDIT_MATRIX` (`StoreCreditMatrixApprovalPlans`, one step by another holder of `store_credit_matrix.approve`, BR-CLI-020; ADR-0017 amendment 21), TC-APR-001-06; the e2e `apr.plans.spec.ts`, `ApprovalPlanListApiTest` and `ApprovalPlanRegistryTest` move by one plan when the subject is registered (not counted here: other V270 tracks add subjects too); V270 A1 (2026-12-14): `partners.cli.StoreCreditMatrixApprovalPlans` adds the subject `STORE_CREDIT_MATRIX` (ADR-0017 amendment 21), TC-APR-001-06; T-PRL P3 (2026-12-15, backend): the subject `PAYROLL_CHANGE`, one step by another holder of `payroll_change.approve` (`payroll.prl.PayrollChangeApprovalPlans`, the tenth plan after the budget's; `ApprovalPlanListApiTest` edited) Revision UX-29 (`inUse` per plan, the web hides the unused ones behind "Ver todos"): designed 2026-12-21, not built. Revision UX-29 (`inUse`): backend built 2026-12-21 (track `api-queues`, TC-APR-001-07), web adoption pending. Final pass 2026-12-22 (track `ux-final-adopt`): web adopts `inUse`: hidden plans, the line that counts them and the "Ver todos" switch. |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-APR-001 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-APR-001 |
| `QUERY_PARAM_INVALID` | 400 | UC-APR-001 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `approval_plan.read` | UC-APR-001 | `ADMIN`, `AUDITOR` |

This module writes no audit action for UC-APR-001 (a read). The engine's steps are audited by each subject's own actions.
