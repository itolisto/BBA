### UC-APR-001: List the approval plans in force

**Goal:** An auditor checks the company's approval controls as the system enforces them: who submits, who validates and approves at each amount, and who may not take which step.

**Description:** Answers every plan the engine runs, each declared by its subject's module: the permissions that open a round (any one of them), the tiers of the subject's amount in cents (a tier's `upTo` inclusive, the last one unbounded) with their steps, each step's kind and the permissions it needs (all of them; a rejection at that step needs the same), the bars of segregation as codes, and the rules it rests on. The web writes the texts. Every company gets every plan, each marked `inUse` since revision UX-29 (below).

| Field | Value |
|---|---|
| Primary Actor | Auditor |
| Trigger | Opens "Planes de autorización" or "Segregación de funciones" |

**Preconditions:** Permission `approval_plan.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005

**Shows** (enforces none of them; each one's `Related` names UC-APR-001): BR-APR-001, BR-APR-002, BR-APR-007, BR-PUR-001, BR-PUR-002, BR-PAY-017, BR-CLI-001, BR-INV-005, BR-SUP-001, BR-SUP-005, BR-REP-016 (since slice 18c), BR-CLI-020 (V270 slice A1, designed 2026-12-14)

**Prototype:** V136 `PLANS27` L7225-7234, `plans27` L7252 and `sod27` L7253. Differences: "Prototype parity" below.

**Revision UX-29 (designed 2026-12-21; the user's decision UX-29, "hide the plans of modules the company does not use, with a "ver todos" switch"; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on how "in use" is known, Claude's recommendation, user pre-authorised 2026-12-21):** nothing records which modules a company uses (`tenant` holds an id and a name; the association's permission codes are seeded only in its own tenant, `PERMISSIONS.md`, "The association's profiles"). A plan is **in use** when at least one active profile of the company grants one of the plan's `submitPermissions`: a company none of whose profiles can open a round of a subject does not run that plan (ASTRA holds no `association_loan.analyze`, so `ASOC_CREDIT` is not in use there; the association's tenant holds it). Each item gains `inUse` (boolean). The answer still carries every plan and takes no parameter, so E1 and the order do not change; the web shows only the plans with `inUse` true, a line "N planes de módulos que la empresa no usa están ocultos" and a switch "Ver todos" that shows the rest, marked "Sin uso en esta empresa". "Segregación de funciones" (A1) lists the bars of the plans shown, the same switch applying. The reading of the profiles is a method of `auth.api` (`approval` may depend on `auth`, `backend/CLAUDE.md`, "Modules"); a real per-company setting of the modules in use is the alternative if the company-creation plan (c-58 b) introduces one.

**Revision, T-PRL P3 (built 2026-12-15; ADR-0017 amendment 20):** `payroll` declares the plan of `PAYROLL_CHANGE` (`PayrollChangeApprovalPlans`): a pay change of an employee, one step, `SUBMIT` by a holder of `payroll.employee` and `APPROVE` or `REJECT` by a holder of `payroll_change.approve`, the submitter barred (`SUBMITTER`), no withdrawal; the rules it rests on are BR-APR-001, BR-APR-002 and BR-PRL-042. The plans screen shows one plan more (TC-APR-001-01 and -02's counts and TC-APR-001-04's registry change with the code stage). The staff documents have no round and are not a plan (BR-PRL-047).

**Revision, V338 HR-3 stage A (built 2026-12-19; ADR-0017 amendment 24):** `payroll` also declares the plan of `PAYROLL_FILE_CHANGE` (`PayrollFileChangeApprovalPlans`): a request to change an employee's labour file (UC-PRL-112..119), one step, `SUBMIT` by a holder of `payroll.employee` and `APPROVE` or `REJECT` by a holder of `payroll_change.approve`, the submitter barred (`SUBMITTER`, an administrator included), no withdrawal; a request returned for correction is sent again on a new round of the same subject (several rounds per subject, as `BUDGET_SEGMENT`). The rules it rests on are BR-APR-001, BR-APR-002, BR-PRL-077 and BR-PRL-078. The plans screen shows one plan more (the web label and the e2e count of `apr.plans.spec.ts` move with HR-3's web stage).

**Revision, T-ASOC S4 stage 1 (built 2026-12-19; ADR-0017 amendment 25):** `association` declares the plan of `ASOC_CREDIT` (`AssociationCreditApprovalPlans`): the credit of an association member's loan request, one step, `SUBMIT` by a holder of `association_loan.analyze` (the analyst, at the reception of the signed request) and `APPROVE` or `REJECT` by a holder of `association_credit.approve` (a holder of `association_credit.approve_unlimited` for an amount above the Gerencia's limit: the route is the module's own check, not a tier), the submitter and every editor barred (`SUBMITTER`, `EDITOR`: the request's creator and each person who changed the quote are noted on the round; an administrator included), no withdrawal. The rules it rests on are BR-APR-001, BR-APR-002, BR-ASO-016 and BR-ASO-017. The plans screen shows one plan more (the web label is in; the e2e count of `apr.plans.spec.ts` moves with it).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Auditor | Opens "Usuarios y perfiles", tab "Planes de autorización" (or the menu entry of the same name) |
| 2 | Web | Sends `GET /api/v1/approval-plans` |
| 3 | System | Collects every module's declaration; answers `200` with the plans by module, then subject type: `inventory` STOCK_ADJUSTMENT (since slice 17-adj: one step by another holder of `stock_adjustment.approve`, BR-INV-030) and STOCK_TRANSFER, `ledger` PERIOD_REOPEN (since slice 13a: one step by another holder of `period.reopen`, BR-PER-009), `partners` CUSTOMER and SUPPLIER (designed, not built: THIRD_PARTY, one step, slice T-SUP's third parties, built only once the client confirms a real case, N-8; ADR-0017 amendment 9, Proposed), `purchasing` PAYMENT, PURCHASE_ORDER, PURCHASE_ORDER_REVISION and SUPPLIER_INVOICE (the last two since slice 12c), and since slice 19b `assets` FIXED_ASSET_MOVEMENT first (one step by another holder of `fixed_asset.move`, BR-AST-016), and since slice 18c `reporting` BUDGET (`BudgetApprovalPlans`, submitted with `budget.prepare`, one step `APPROVE` with `budget.approve`, the bars `SUBMITTER_NOT_APPROVE` and `SUBMITTER_NOT_REJECT`; BR-REP-016), and, designed 2026-12-14 (V270 build, track T-AR, slice A1; ADR-0017 amendment 21), `partners` STORE_CREDIT_MATRIX (`StoreCreditMatrixApprovalPlans`, submitted with `store_credit_matrix.prepare`, one step `APPROVE` with `store_credit_matrix.approve`, the same two bars; BR-CLI-020): the matrix's plan appears on the plans screen with the others, in the fixed order (module, then subject type), and the screen's count of plans moves by one when its subject is registered |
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
      "inUse": true,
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
| TC-APR-001-01 | Plans on screen | The seeded auditor | Opens "Planes de autorización", then "Segregación de funciones" | Eleven plans (since slice 13a's merge, "Reapertura de un período contable cerrado" among them; since slice 19b "Movimiento de activo fijo: traslado o baja"; since slice 18c "Versión del presupuesto anual"; since slice 17-adj "Ajuste de inventario"; since V344 the customer refund's, one step); the purchase order's three tiers with Q5,000.00 and Q25,000.00; the bars and BR-APR-007's line | No "Usuarios" tab for the auditor | e2e |
| TC-APR-001-02 | The list | none | `GET /approval-plans` with `approval_plan.read` | `200`, eleven plans in the fixed order (since slice 19b an asset's movement, first, `assets`; since slice 17-adj the stock adjustment, second, `inventory`, one step with `stock_adjustment.approve`, its requester barred; since slice 13a the period reopening, one step, its requester barred; since slice 18c the budget's, last) | The purchase order's tiers, steps and permissions (since R3 one step up to Q25,000, two above); a supplier's two steps and seven bars; a payment's one step; an order's revision with the order's tiers, and a waiting supplier invoice's one step with its recorder barred (slice 12c); `page.hasNext` false | api |
| TC-APR-001-03 | A parameter, no permission | none | `?sort=module`; a user without `approval_plan.read` | `400 QUERY_PARAM_INVALID` (`params.param` `sort`); `403 AUTH_FORBIDDEN` (`params.permission`) | | api |
| TC-APR-001-04 | Every subject type declared | The whole application | The registry of declarations; the database's subject checks | Each `SubjectType` once; each tier's step count among its `stepCounts`; every permission declared | Since slice 19b the database admits each type in `approval_round_subject_type_ck` and `approval_round_step_count_ck`, and `approval_subject_steps()` gives a single-count type its count (`assets`' `ApprovalSubjectTypesTest`) | api |
| TC-APR-001-05 | A purchase order's tiers | A supplier, orders of Q5,000.00, Q5,000.01, Q25,000.00 and Q25,000.01 submitted | The orders' `approval_level` and their rounds' step counts | Each order falls in the tier the declaration names for its total, with that tier's number of steps | | api |
| TC-APR-001-06 | The store-credit matrix's plan (V270 slice A1, BR-CLI-020) | The application with `partners`' declaration and the subject registered | `GET /approval-plans` with `approval_plan.read` | `200`, the `partners` plan `STORE_CREDIT_MATRIX` in its place | `submitPermissions` [`store_credit_matrix.prepare`], one tier with one step `APPROVE` and `store_credit_matrix.approve`, `segregation` [`SUBMITTER_NOT_APPROVE`, `SUBMITTER_NOT_REJECT`], `rules` [`BR-APR-001`, `BR-APR-002`, `BR-CLI-020`]; TC-APR-001-04's registry test passes with the type declared once | api |
| TC-APR-001-07 | `inUse` follows the profiles (revision UX-29) | The first demo company (no `association_*` code in any profile); the association's company | `GET /approval-plans` in each | `200`, every plan in both | First company: `ASOC_CREDIT` `inUse` false and every other plan true; association: `ASOC_CREDIT` true; a plan whose `submitPermissions` only an inactive profile grants is false; the answer's order and the absence of parameters unchanged | api |
| TC-APR-001-08 | Hidden plans and "Ver todos" on screen (revision UX-29) | The auditor of the first demo company | Open "Planes de autorización"; switch "Ver todos" on, then off | The plans in use only, with the line saying how many are hidden; then all, the unused one marked "Sin uso en esta empresa" | The count in the line equals the plans with `inUse` false; the "Segregación de funciones" tab follows the switch | e2e (designed UX-29, not built) |
