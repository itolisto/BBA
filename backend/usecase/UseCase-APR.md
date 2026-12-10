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
| UC-APR-001 | List the approval plans in force | `GET /api/v1/approval-plans` | `approval_plan.read` | BR-APR-005 (and shows the plans' rules, below) |

---

## Use Cases

The endpoint runs the checks of `UseCase-AUTH.md`, "Every authenticated request"; their failures (`AUTH_UNAUTHENTICATED`) are not described again.

### UC-APR-001: List the approval plans in force

**Goal:** An auditor checks the company's approval controls as the system enforces them: who submits, who validates and approves at each amount, and who may not take which step.

**Description:** Answers every plan the engine runs, each declared by its subject's module: the permissions that open a round (any one of them), the tiers of the subject's amount in cents (a tier's `upTo` inclusive, the last one unbounded) with their steps, each step's kind and the permissions it needs (all of them; a rejection at that step needs the same), the bars of segregation as codes, and the rules it rests on. The web writes the texts. The same for every company.

| Field | Value |
|---|---|
| Primary Actor | Auditor |
| Trigger | Opens "Planes de autorización" or "Segregación de funciones" |

**Preconditions:** Permission `approval_plan.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005

**Shows** (enforces none of them; each one's `Related` names UC-APR-001): BR-APR-001, BR-APR-002, BR-APR-007, BR-PUR-001, BR-PUR-002, BR-PAY-017, BR-CLI-001, BR-INV-005, BR-SUP-001, BR-SUP-005, BR-REP-016 (since slice 18c)

**Prototype:** V136 `PLANS27` L7225-7234, `plans27` L7252 and `sod27` L7253. Differences: "Prototype parity" below.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Auditor | Opens "Usuarios y perfiles", tab "Planes de autorización" (or the menu entry of the same name) |
| 2 | Web | Sends `GET /api/v1/approval-plans` |
| 3 | System | Collects every module's declaration; answers `200` with the plans by module, then subject type: `inventory` STOCK_ADJUSTMENT (since slice 17-adj: one step by another holder of `stock_adjustment.approve`, BR-INV-030) and STOCK_TRANSFER, `ledger` PERIOD_REOPEN (since slice 13a: one step by another holder of `period.reopen`, BR-PER-009), `partners` CUSTOMER and SUPPLIER (designed, not built: THIRD_PARTY, one step, slice T-SUP's third parties, built only once the client confirms a real case, N-8; ADR-0017 amendment 9, Proposed), `purchasing` PAYMENT, PURCHASE_ORDER, PURCHASE_ORDER_REVISION and SUPPLIER_INVOICE (the last two since slice 12c), and since slice 19b `assets` FIXED_ASSET_MOVEMENT first (one step by another holder of `fixed_asset.move`, BR-AST-016), and since slice 18c `reporting` BUDGET (`BudgetApprovalPlans`, submitted with `budget.prepare`, one step `APPROVE` with `budget.approve`, the bars `SUBMITTER_NOT_APPROVE` and `SUBMITTER_NOT_REJECT`; BR-REP-016) |
| 4 | Web | One card per plan: what it approves, who submits, and for each tier ("Hasta Q5,000.00", "De Q5,000.01 a Q25,000.00", "Más de Q25,000.00", or "Cualquier monto") its steps in order with their permissions' names |

#### Error Flows

**E1: A query parameter** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The read takes none, not even `sort`: `400` with `params.param` |

**E2: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `approval_plan.read` |
| 2 | Web | The two tabs and the menu entry show only for `approval_plan.read`; an auditor without `user.read` sees only them in "Usuarios y perfiles" |

#### Alternative Flows

**A1: Segregation of duties** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Auditor | Opens the tab "Segregación de funciones" |
| 2 | Web | From the same answer: each plan's bars ("Quien envía no valida", "Quien valida no autoriza", "Quien revisó no rechaza en la autorización"…), then the rules every document follows: who recorded or prepared a document does not void it (BR-APR-007), and the administrator is bound like anyone (BR-APR-002) |

#### API Endpoint

`GET /api/v1/approval-plans`: synchronous, no parameters, no pages (ten plans since slices 19b and 18c merged; nine before 18c), a fixed order (module, then subject type).

**Sample Response** `200` (the purchase order's plan; the other four have one unbounded tier)

```json
{
  "items": [
    {
      "subjectType": "PURCHASE_ORDER", "module": "purchasing", "submitPermissions": ["purchase_order.create"],
      "tiers": [
        { "upTo": 500000, "steps": [ { "kind": "APPROVE", "permissions": ["purchase_order.review"] } ] },
        { "upTo": 2500000, "steps": [ { "kind": "VALIDATE", "permissions": ["purchase_order.review"] },
                                      { "kind": "APPROVE", "permissions": ["purchase_order.approve"] } ] },
        { "upTo": null, "steps": [ { "kind": "VALIDATE", "permissions": ["purchase_order.review"] },
                                   { "kind": "APPROVE", "permissions": ["purchase_order.approve", "purchase_order.approve_unlimited"] } ] }
      ],
      "segregation": ["SUBMITTER_NOT_VALIDATE", "SUBMITTER_NOT_APPROVE", "VALIDATOR_NOT_APPROVE", "SUBMITTER_NOT_REJECT",
                      "VALIDATOR_NOT_REJECT_AT_APPROVAL"],
      "rules": ["BR-APR-001", "BR-APR-002", "BR-PUR-001", "BR-PUR-002"]
    }
  ],
  "page": { "size": 5, "hasNext": false }
}
```

Segregation codes (`approval.api.SegregationBar`): `SUBMITTER_NOT_VALIDATE`, `EDITOR_NOT_VALIDATE`, `SUBMITTER_NOT_APPROVE`, `EDITOR_NOT_APPROVE`, `VALIDATOR_NOT_APPROVE`, `SUBMITTER_NOT_REJECT`, `EDITOR_NOT_REJECT` (BR-APR-002, the engine's) and `VALIDATOR_NOT_REJECT_AT_APPROVAL` (BR-PUR-002, purchasing's own). An editor is someone who changed the subject during its round: only a supplier and a customer change while under approval.

**Drift.** The declarations describe what other code enforces, so two tests hold them to it: `app`'s `ApprovalPlanRegistryTest` (every `SubjectType` declared exactly once; each tier's number of steps among the type's `stepCounts`; every permission named is declared by a module) and `purchasing`'s `ApprovalPlanApiTest`, TC-APR-001-05 (orders on each side of each tier's bound: the database's `approval_level` and the round's step count match the declared tier).

**Counts:** none.

**Error codes:** `QUERY_PARAM_INVALID` (400), `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-APR-001-01 | Plans on screen | The seeded auditor | Opens "Planes de autorización", then "Segregación de funciones" | Eleven plans (since slice 13a's merge, "Reapertura de un período contable cerrado" among them; since slice 19b "Movimiento de activo fijo: traslado o baja"; since slice 18c "Versión del presupuesto anual"; since slice 17-adj "Ajuste de inventario"); the purchase order's three tiers with Q5,000.00 and Q25,000.00; the bars and BR-APR-007's line | No "Usuarios" tab for the auditor | e2e |
| TC-APR-001-02 | The list | none | `GET /approval-plans` with `approval_plan.read` | `200`, eleven plans in the fixed order (since slice 19b an asset's movement, first, `assets`; since slice 17-adj the stock adjustment, second, `inventory`, one step with `stock_adjustment.approve`, its requester barred; since slice 13a the period reopening, one step, its requester barred; since slice 18c the budget's, last) | The purchase order's tiers, steps and permissions (since R3 one step up to Q25,000, two above); a supplier's two steps and seven bars; a payment's one step; an order's revision with the order's tiers, and a waiting supplier invoice's one step with its recorder barred (slice 12c); `page.hasNext` false | api |
| TC-APR-001-03 | A parameter, no permission | none | `?sort=module`; a user without `approval_plan.read` | `400 QUERY_PARAM_INVALID` (`params.param` `sort`); `403 AUTH_FORBIDDEN` (`params.permission`) | | api |
| TC-APR-001-04 | Every subject type declared | The whole application | The registry of declarations; the database's subject checks | Each `SubjectType` once; each tier's step count among its `stepCounts`; every permission declared | Since slice 19b the database admits each type in `approval_round_subject_type_ck` and `approval_round_step_count_ck`, and `approval_subject_steps()` gives a single-count type its count (`assets`' `ApprovalSubjectTypesTest`) | api |
| TC-APR-001-05 | A purchase order's tiers | A supplier, orders of Q5,000.00, Q5,000.01, Q25,000.00 and Q25,000.01 submitted | The orders' `approval_level` and their rounds' step counts | Each order falls in the tier the declaration names for its total, with that tier's number of steps | | api |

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
| UC-APR-001 | Implemented (backend and web; slice 23a stage 4, 2026-12-07); the plans of slice 12c (a waiting supplier invoice, an order's revision) and the purchase order's R3 tiers added at 12c's merge, 2026-12-07; revision 17-adj designed 2026-12-08: `inventory` also declares `STOCK_ADJUSTMENT` (`AdjustmentApprovalPlans`: one step, approve or reject with `stock_adjustment.approve`, the submitter barred), built with the posting stage; revision designed 2026-12-08 (slice 18c): the budget's plan, declared by `reporting`; backend built 2026-12-08 (stage 4: `reporting.rep.BudgetApprovalPlans`, the ninth plan), its subject's text on the plans screen with it (`auth.plans.subject.BUDGET`; TC-APR-001-01's count of nine edited, run with the slice's web stage, 2026-12-08). TC-APR-001-02 and TC-APR-001-03 moved from `purchasing` to `reporting` (`rep.ApprovalPlanListApiTest`), now the lowest module with every subject module on its classpath; TC-APR-001-05 stays in `purchasing`; at 17-adj's merge (2026-12-08) the adjustment's plan is the eleventh, second in the list (TC-APR-001-02 in `rep.ApprovalPlanListApiTest`, TC-APR-001-01's count of eleven in the e2e). Slice 14a stage 3 (2026-12-10): the plan of `SAT_PAYMENT` (`SatPaymentApprovalPlans`), backend implemented (tests `ApprovalPlanListApiTest`, `ApprovalPlanRegistryTest`), its web label `plan-texts.ts`; e2e `apr.plans.spec.ts` counts 12 plans |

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
