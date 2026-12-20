# ADR-0017: The approval engine and the state-change guard

- **Status:** Accepted (2026-11-21)
- **Date:** 2026-11-21
- **Deciders:** Mauricio Flores (approved with the increment 4 proposal, 2026-11-21: "go with recommendation")

## Context

ADR-0013 left open "the approval engine design and the state-change guard (UC-APR)". Suppliers are its first user (roadmap increment 4); purchase orders, payments and the PERIOD plan follow. Facts from the prototype (inventories of 2026-11-20):

- **Plans are display text.** `PLANS27` L6788-6797 lists eight three-step plans; no code reads their steps or rules. Supplier, customer and purchase-order approvals are each their own code (`bba21Validate` L6828, `bba21Approve` L6829, `reject27` L6830-6832; customers L6997-6999; purchase orders L7317-7318), and a purchase order picks its final approver by amount (`approvalRule` L7285).
- **Segregation of duties is weak.** The checks compare display names (`actor27` L6824) with the creator only; `resubmittedBy` is recorded and never read, so a person who edited a supplier and resubmitted it, or a validator who edited it, can validate or approve it (scout, 2026-11-21).
- **Nothing in the data ties a status to its approval.** A supplier is `ACTIVO` because a field says so; the prototype's "Reactivar" sets `ACTIVO` from any status (L5928-5929).

The user approved, with increment 4: rounds; segregation over the round's submitter, editors and validator, by user id; the administrator bound like anyone; no plan tables until a second user needs them (BR-APR-002, BR-SUP-001, BR-SUP-003).

## Options considered

**Where the engine lives**
1. **Module `approval`, called in the subject's transaction** through `approval.api.Approvals`. The subject's status change and the step commit together. Cost: every subject module depends on `approval` (the table of `backend/CLAUDE.md` already allows it).
2. **Each module keeps its own approval columns** (`validated_by`, `approved_by`), as the prototype does. Cost: segregation written once per module, no history of earlier rounds, and the purchase-order tiers written again.

**What enforces segregation**
1. **The engine and a trigger on its steps.** Cost: one trigger, tested by breaking each rule as the owner.
2. **The application only.** Cost: a data fix or a second code path can skip it.

**How far to generalise now**
1. **Rounds and steps only**: the subject module chooses which permission each step needs. Cost: plans, amount tiers and per-company options are designed again when their first user comes.
2. **Plan tables now** (steps, permissions, amount tiers, tenant options). Cost: designed with one caller, so likely wrong for the second.

## Decision

Option 1 in each case.

- **Rounds and steps.** `approval_round` (subject type and id, round number, status `OPEN`, `APPROVED`, `REJECTED` or `SUPERSEDED`) and `approval_step` (round, kind `SUBMIT`, `EDIT`, `VALIDATE`, `APPROVE` or `REJECT`, actor, time, reason for a rejection). Steps are append-only: the application role may insert and read them, nothing else. One open round per subject (a partial unique index).
- **`approval.api.Approvals`**, in the caller's transaction, with the subject already locked by the caller:
  - `submit(subject, actor)` opens a round, closing an open one as `SUPERSEDED`.
  - `recordEdit(subject, actor)` notes a change made during the open round.
  - `validate`, `approve` and `reject(…, reason)` add their step to the open round.
  - `history(subject)` returns every round with its steps, for the subject's screen.
  - A step refused for segregation throws `APR_SEGREGATION_OF_DUTIES` (422, naming the step and who: the submitter, an editor or the validator). A step out of order is a programming error (the subject checks its status first) and fails the request.
- **The database keeps the order and the segregation.** A trigger on `approval_step` refuses:
  - a step on a closed round;
  - a validation that is not the first after the submission;
  - an approval before the validation;
  - a validator who submitted or edited in the round;
  - an approver who submitted, edited or validated.

  The same trigger closes the round as `APPROVED` or `REJECTED`. Actors are user ids. Unique indexes allow one submission, one validation and one approval or rejection per round, whatever the isolation level; a round is superseded only by a newer one (checked at commit); rounds and steps are never deleted.
- **The state-change guard is the subject's.** The subject's table keeps its status, the id of its current round, and a trigger with its allowed transitions. For suppliers, `ACTIVO` is reached only when the current round is `APPROVED` (from `PENDIENTE_APROBACION`) or from `INACTIVO` (BR-SUP-005). A status that starts a round names a round that is `OPEN`. A change of the supplier's data during a round must be by a person the round records (its submitter or an editor), so the database keeps the editor part of BR-APR-002 too. Which changes start a new round (BR-SUP-001) stays the application's.
- **Lock order:** the subject's row (with its `If-Match` version), then the round. Every action on a subject carries `If-Match`.
- **Permissions stay with the subject.** `supplier.review` validates, `supplier.approve` approves, and a rejection needs the permission of the step it replaces. The engine checks only order and segregation.
- **Not built now:** plan tables, amount tiers, per-company options (the PERIOD plan of conflict #8), approval of manual entries (BR-JRN-006, the user's answer c-05), the plans screen. They come with their first user, as UC-APR.

## Consequences

- `partners` depends on `approval` (an edge the module table already allows); `approval` depends only on the base.
- The supplier's screen shows its rounds; an older round stays as it was when a new one opens.
- BR-APR-002 is revised (rounds, editors, user ids); BR-SUP-001, BR-SUP-003, BR-SUP-006 and BR-SUP-009 follow the user's answers of 2026-11-20 and 2026-11-21.
- UC-APR stays "Not started": the use cases that defer to it (UC-PER's PERIOD plan, UC-JRN's drafts, UC-AUTH's plans tab) still wait for it. *Note of 2026-12-07 (slice 23a):* UC-APR-001 now shows the plans the engine runs, read only, each declared by its subject's module (`approval.api.ApprovalPlans`); this decision does not change. UC-AUTH's plans tab is that screen; UC-PER's PERIOD plan and UC-JRN's drafts are still not designed, and their use cases say so.
- `docs/architecture/arquitectura-tecnica.md` says nothing about the approval engine, so nothing in it is contradicted; it gains a paragraph when it is next revised.
- ADR-0013's open item "the approval engine design and the state-change guard" is closed by this ADR.

## Amendment (2026-11-21)

Status stays Accepted. Approved by the user with increment 5 ("continue with recommended"); decided while designing UC-INV, the second subject of the engine.

**Each subject type has a fixed number of steps, set in the database and never chosen by a caller.** SUPPLIER has 2: a validation, then an approval. STOCK_TRANSFER has 1: an approval or a rejection straight after the submission, by anyone but the submitter or an editor of the round (BR-APR-002), with no validation step. A subject type is a closed list in the database, each with its step count, so a caller cannot ask for a shorter round than the subject type allows (BR-APR-001, "Step count per subject type").

- **Why.** Increment 4 built the guard of `approval_step` for a two-step round only: an approval needs a validation before it. A transfer needs one step. Letting the caller say "this round has one step" would let any subject module (or a data fix) skip the validation of a supplier. The step count is therefore a property of the subject type, kept where the guard is.
- **The trigger.** The guard of `approval_step` is replaced with `CREATE OR REPLACE` in a new versioned migration, `apr_round_steps` (never an edit of the applied `apr_approval_round`). It refuses an `APPROVE` with no `VALIDATE` for a SUPPLIER round, a `VALIDATE` on a STOCK_TRANSFER round, and keeps the rest: the order, the submitter, editors and validator rules, the one step of each kind per round, the closing of the round.
- **Proof.** A test breaks it as the owner role: a SUPPLIER round can never be one-step, and a STOCK_TRANSFER round refuses `VALIDATE` (TC-INV-010-08). The supplier's own tests (TC-SUP-005-07) keep passing unchanged.
- **Unchanged.** `approval.api.Approvals` keeps its calls; `approve` and `reject` on a STOCK_TRANSFER round follow the submission directly. Plan tables, amount tiers and per-company options stay "not built now" (Decision).
- **Consequences.** UC-INV-009 submits the round, UC-INV-010 approves and UC-INV-011 rejects it; the rule's wording for transfers is in BR-INV-005 and BR-APR-001. A new subject type adds its row (its step count) and its migration.

## Amendment 2 (2026-11-23)

Status stays Accepted. Approved by the user with increment 6b ("continue"); decided while designing UC-PUR, the third subject of the engine and the first whose number of steps depends on the subject.

**A round has its own step count, fixed when it opens and never chosen by a caller.** This replaces the first amendment's "each subject type has a fixed number of steps": a subject type now has the set of counts it allows, and each round takes one of them. SUPPLIER allows {2} and STOCK_TRANSFER {1}, as before. PURCHASE_ORDER allows {1, 2}: a level-1 order (total up to Q5,000.00) is approved by its review, one step; a level-2 or level-3 order is validated by its review and then approved, two steps (BR-PUR-001, BR-APR-001).

- **Why.** The step count of a purchase order follows its total, which only the order knows. Letting the caller pass the count would let any subject module, or a data fix, open a one-step round for a Q25,000.00 order, or for a supplier. The count is therefore set in the database from data the caller cannot change once the order is submitted (the order's status guard freezes its total, BR-PUR-002).
- **Where it is kept.** `approval_round` gains `step_count` (1 or 2), set at insert and never changed. The closed list of subject types keeps the counts each allows; a check refuses a count its type does not allow, and a type with a single allowed count gets it set at insert. The guard of `approval_step` reads the round's `step_count` instead of its type's. Both are replaced in a new versioned migration, `apr_round_step_count`, with `CREATE OR REPLACE` (never an edit of `apr_approval_round` or `apr_round_steps`).
- **Who sets a purchase order's count.** A purchasing-owned trigger on `approval_round` (`BEFORE INSERT`, `WHEN (NEW.subject_type = 'PURCHASE_ORDER')`, in the migration `pur_purchase_order`) reads the order the round names, refuses the round when the order is missing or not a draft, and sets `step_count` from the order's stored `approval_level` (1 → 1; 2 or 3 → 2), refusing a different count sent by the caller. It follows the cross-module trigger pattern of `db/CLAUDE.md` ("BBA addition") and is its third instance.
- **Unchanged.** `approval.api.Approvals` keeps its calls and signatures: `submit` takes no count, the database decides it; the round's summary may carry `stepCount` for the subject's screen. The engine still checks only the order of the steps and segregation: the permissions of each step, including `purchase_order.approve_unlimited` for a level-3 order, stay with the subject module (Decision, "Permissions stay with the subject"). The engine still lets a round's validator reject it; a subject that bars that (purchase orders, BR-PUR-002) checks it itself before calling `reject`.
- **Proof.** Tests break it as the owner role: a `PURCHASE_ORDER` round with a count that differs from its order's level, or for an order that is not a draft (TC-PUR-005-08); an `APPROVE` with no `VALIDATE` on a two-step `PURCHASE_ORDER` round, a `VALIDATE` on a one-step one, a `SUPPLIER` round with `step_count` 1 (TC-PUR-007-08). TC-SUP-005-07 and TC-INV-010-08 keep passing unchanged.
- **Consequences.** UC-PUR-005 submits the round, UC-PUR-006 reviews it (approve at level 1, validate above), UC-PUR-007 approves and UC-PUR-008 rejects it. BR-APR-001's note on step counts is revised. `db/CLAUDE.md`, "BBA addition", says the two existing triggers are the only ones on a lower module's table that name an upper module's table; it gains the third, `approval_round`'s purchase-order trigger, when the migration is written. Plan tables, amount tiers as data and per-company options stay "not built now": the purchase order's levels are a rule of its module (BR-PUR-001), not engine configuration.

## Amendment 3 (2026-11-23)

Status stays Accepted. Accepted by the user on 2026-11-23, after the design of increment 6c-2 (supplier payments, UC-PAY-008..011), where it was written as a note awaiting approval. It applies the first amendment's consequence, "a new subject type adds its row (its step count) and its migration", to the fourth subject of the engine; no decision changes.

**PAYMENT allows {1}.** A supplier payment is prepared (the `SUBMIT` step, by the treasurer) and then approved or rejected straight after it, with no validation step, for any amount (BR-PAY-017, BR-APR-001).

- **Why.** The prototype's plan for payments is "Tesorería prepara / Gerencia Financiera autoriza" (`PLANS27` L6791): one decision after the preparation. Amount tiers are not asked for (Decision, "Not built now"), so the count does not depend on the payment and the closed list can hold it, as for transfers.
- **Where it is kept.** The approval migration `V20261123160100__apr_payment_subject` adds the type to the closed list (`approval_round_subject_type_ck`) and to `approval_round_step_count_ck` with the count 1, `approval_subject_steps()` answers 1 for it, and a `PAYMENT` subject has one round only (`approval_round_payment_one_ck`: a wrong payment is rejected and prepared again, never resubmitted) (replaced with `CREATE OR REPLACE`, never an edit of an applied migration), so `approval_round_guard` sets the count at the insert; no purchasing trigger on `approval_round` is needed (unlike `PURCHASE_ORDER`, amendment 2). `approval.api.SubjectType.PAYMENT` mirrors it.
- **The subject's guard ties the status to the round**, as for suppliers, transfers and orders (Decision, "The state-change guard is the subject's"): `supplier_payment_guard` (migration `V20261123160200__pay_supplier_payment`) lets a payment be inserted only naming its own first round, `OPEN` and just submitted by the payment's creator; `CONTABILIZADO` needs its current round `APPROVED` and `RECHAZADO` a `REJECTED` one.
- **Unchanged.** `approval.api.Approvals` keeps its calls: `submit` at the preparation, `approve` and `reject` at the decision. The engine checks only order and segregation (the preparer cannot approve or reject, BR-APR-002); the permission (`payment.approve`) stays with the subject module.
- **Proof.** TC-PAY-009-09 breaks it as the owner role: a `PAYMENT` round with `step_count` 2, a `VALIDATE` step on a `PAYMENT` round, a second round of a payment, a payment set to `CONTABILIZADO` while its round is `OPEN`, to `RECHAZADO` while it is `APPROVED`, and one inserted naming another payment's round; TC-PAY-009-04 and TC-PAY-011-03 the preparer's refusal. TC-SUP-005-07, TC-INV-010-08 and TC-PUR-007-08 keep passing unchanged.

## Amendment 4 (2026-11-24)

Status stays Accepted. Accepted by the user with the increment 7a list (customers, UC-CLI-001..009), approved as is on 2026-11-24 ("approval engine subject CUSTOMER with two steps"). It applies the first amendment's consequence, "a new subject type adds its row (its step count) and its migration", to the fifth subject of the engine. One part is new: the consumer final's exception to the state-change guard (below), **accepted by the user on 2026-11-24** after the design.

**CUSTOMER allows {2}.** A customer is requested (the `SUBMIT` step, by the sales assistant), validated by a second person and approved by a third, as a supplier (BR-CLI-001, BR-APR-001, BR-APR-002).

- **Why.** The prototype's plan for customers is "Captura ≠ Revisión ≠ Aprobación" (`CLIENT`, L6961), and its review and approval (L6997-6998) mirror the supplier's. The count does not depend on the customer, so the closed list holds it, as for suppliers.
- **Where it is kept.** The approval migration `apr_customer_subject` (`V20261124120000`) adds the type to the closed list (`approval_round_subject_type_ck`) and to `approval_round_step_count_ck` with the count 2, and `approval_subject_steps()` answers 2 for it (replaced with `CREATE OR REPLACE`, never an edit of an applied migration), so `approval_round_guard` sets the count at the insert; no partners trigger on `approval_round` is needed. A customer may have many rounds, as a supplier (a sensitive change, a resubmission, a reactivation from BLOQUEADO). `approval.api.SubjectType.CUSTOMER` mirrors it.
- **The subject's guard ties the status to the round**, as for suppliers (Decision, "The state-change guard is the subject's"): the trigger on `customer` (migration `cli_customer`, `V20261124120100`) lets `ACTIVO` be reached only when the current round is `APPROVED` (from `PENDIENTE_APROBACION`) or from `INACTIVO` (BR-CLI-008), a status that starts a round name a round that is `OPEN`, and a change of the customer's data during a round be by a person the round records. **One exception, the consumer final** (BR-CLI-007; accepted by the user 2026-11-24): the company's one row with `final_consumer` true is inserted `ACTIVO` with no round, and the same trigger keeps its status and its fiscal, credit and accounting fields from ever changing, so the exception opens no path to `ACTIVO` for any other customer.
- **Unchanged.** `approval.api.Approvals` keeps its calls: `submit` at the request, a sensitive change and the reactivation of a blocked customer; `recordEdit` for a change during a round; `validate`, `approve` and `reject`. The engine checks only order and segregation; the permissions (`customer.review`, `customer.approve`) stay with the subject module.
- **Proof.** TC-CLI-005-07 breaks it as the owner role: a `CUSTOMER` round with `step_count` 1, a `VALIDATE` by the submitter, an `APPROVE` before the `VALIDATE`, a step on a closed round; TC-CLI-006-06 sets a customer `ACTIVO` with its round `OPEN`; TC-CLI-003-09 the consumer final's exception and its limits. TC-SUP-005-07, TC-INV-010-08, TC-PUR-007-08 and TC-PAY-009-09 keep passing unchanged.

## Amendment 5 (2026-12-07)

Status stays Accepted. Accepted by the user on 2026-12-07 with the slice 12c list (text B of the slice's ADR drafts); written while designing slice 12c (track T2). Its number is the next free one when written; slice 13 adds `PERIOD_REOPEN` in parallel, so the number may move when the two are merged. It replaces amendment 2's mapping of a purchase order's level to its step count; amendment 2's mechanism (a round's own count, set by the database from data the caller cannot change) is unchanged.

**Two new subject types and R3.**

- **`SUPPLIER_INVOICE` allows {1}:** a supplier invoice that waits for the authorisation of a price or quantity difference with its purchase order (D4, c-34 b, c-61 a). One step: the authoriser approves or rejects straight after the submission, which is the recording (or a new comparison) by the person who recorded or compared it. An invoice may have several rounds: a new round opens when its order has been revised and a new comparison still finds a difference (c-62 b). Purchasing also bars the invoice's recorder from deciding any round of it, beyond the engine's bar on each round's submitter (a rule of slice 12c stage 3; the precedent is a purchase order's validator, barred by purchasing from rejecting at authorisation).
- **`PURCHASE_ORDER_REVISION` allows {1, 2}:** the correction of an approved order after a rejected difference (c-62 b), approved again by the revised total's level with R3's steps, as an order. Its count is set by a purchasing trigger on `approval_round`, as an order's.
- **R3 (review 4i, c-32 c):** a purchase order, and a revision, take one step up to Q25,000.00 (levels 1 and 2) and two above (level 3). A level-1 order's single step is taken by the review or by the authorisation; a level-2 order's only by the authorisation (`purchase_order.approve`); a level-3 order is reviewed, then authorised with `purchase_order.approve_unlimited` (BR-PUR-001). This replaces amendment 2's "1 → 1; 2 or 3 → 2". **A round already open keeps its stored count**: the count never changes after the insert, and the order's guard reads the round's own count, never the level, so an order submitted before R3 with two steps is still validated and then authorised.

- **The premise, restated.** Amendment 2 relied on "the order's total is frozen once submitted", so the count taken from it could not be outgrown. With c-62 b an approved order's content changes again, but only by applying an `APPROVED` `PURCHASE_ORDER_REVISION` round, whose own count came from the revised total, in the same transaction (the order's guard checks it), and never below what posted invoices bill. So every content an order carries was approved by a round whose count fits it.
- **Where it is kept.** The approval migration of stage 3 adds `SUPPLIER_INVOICE` to the closed list (`approval_round_subject_type_ck`), to `approval_round_step_count_ck` with the count 1, and to `approval_subject_steps()`; the one of stage 4 adds `PURCHASE_ORDER_REVISION` to both checks with {1, 2}, its count set by purchasing's trigger on `approval_round`, widened to the type. R3 itself is purchasing's (`V20261207234000__pur_order_one_step_r3`): the trigger `purchase_order_round_step_count` and the submission's check in `purchase_order_guard`, both replaced with `CREATE OR REPLACE`. Each migration that rewrites `approval_round_subject_type_ck` or `approval_round_step_count_ck` is regenerated from the constraint's live text when the branch is rebased (plan hazard of whole-constraint migrations).
- **Unchanged.** `approval.api.Approvals` keeps its calls; the engine still checks only the order of the steps and segregation; the permissions (`purchase_order.review`, `purchase_order.approve`, `purchase_order.approve_unlimited`, `supplier_invoice.approve`) stay with the subject module.
- **Proof.** TC-PUR-005-02 and TC-PUR-005-08 (the counts by level and their breaks as the owner role), TC-PUR-005-09 (a two-step round opened before R3 is validated and authorised after it, on a scratch database), TC-PUR-006-07 and TC-PUR-007-03 (who takes a one-step round); the new subject types' breaks are listed with their stages' use cases (UC-PAY-012, UC-PUR-012). TC-SUP-005-07, TC-INV-010-08, TC-PAY-009-09 and TC-CLI-005-07 keep passing unchanged.
- **A withdrawn round (extended 2026-12-07 with slice 12c stage 4; written by Claude for the user to confirm).** Two subjects of this amendment end without a decision: a revision its proposer withdraws (UC-PUR-015) and a waiting invoice that is discarded, possibly by its recorder (UC-PAY-015). Both are by the round's submitter, whom the engine bars from every closing step, and `SUPERSEDED` needs a newer round, so neither fits an existing closure; left `OPEN`, such a round would sit in every tray (db-reviewer W5 of stage 3). The engine gains one closing step, `WITHDRAW`, which closes an `OPEN` round as `WITHDRAWN` (`approval.api.Approvals.withdraw`). It carries no reason (the subject keeps its own, as the discard's), segregation does not apply to it (it decides nothing; the subject module decides who may withdraw and its guard checks it: the revision's proposer, the invoice's discarder), and only `SUPPLIER_INVOICE` and `PURCHASE_ORDER_REVISION` rounds admit it (`approval_round_withdrawn_ck`), so no other subject can be left pending with no open round; for the two that admit it, the subject module's deferred check on `approval_round` (`approval_round_withdrawn_tg`, `WHEN (NEW.status = 'WITHDRAWN')`) requires the subject to have ended with it, by the withdrawer (a discarded invoice, a withdrawn revision), so a `WITHDRAW` step alone never leaves a subject waiting with no open round (db-reviewer W1 of stage 4); since `V20261207235100__pur_order_revision` the same trigger, its `WHEN` widened, also requires a revision's round `APPROVED` or `REJECTED` only with the revision `APROBADA` or `RECHAZADA`, so a revision is never left pending with a closed round (db-reviewer W2 of stage 4b; proof TC-PUR-011-08). One closing step per round (`approval_step_one_close_uq`). Migration `V20261207235000__apr_round_withdrawal_revision_subject`, with the revision's subject type, and purchasing's `V20261207235010__pay_discard_withdraws_round` (the invoice's side; the revision's comes with its table, `V20261207235100__pur_order_revision`); proof: TC-PAY-003-43 and TC-PAY-015-01 (the discard), TC-PUR-015-01 and TC-PUR-011-08 (the withdrawal and its breaks as the owner role, written with the revision). **Widened by the user decision of 2026-12-07 (b):** a third end of a waiting invoice's round is its comparison again (UC-PAY-014 A2): when its differences changed since the round opened (an approved revision of its order among the causes), the person comparing withdraws the round, then the invoice posts on it (no difference, proved at commit) or waits in a new round that person submits; the withdrawn-round check admits these two ends besides the discard, each by the withdrawer (`V20261207235500__pay_compare_waiting_invoice`; proof TC-PAY-014-05..07). Nothing changes in the engine.
  - Note (2026-12-12): this amendment's Status is Accepted (the user, 2026-12-07); "for the user to confirm" above is read as closed with it. The text was not accepted separately, so the user can still correct it.
- **Consequences.** The plans screen (23a) describes both new types. "Por atender" (UC-REP-004) lists the invoices to authorise and the revisions to approve. A level-2 order waits for its authorisation while still `PENDIENTE_REVISION`, so the order list's trays ("Por revisar", "Por autorizar") follow the step awaited, not the status (UC-PUR-001's `awaiting` filter).

## Amendment 6 (2026-12-08)

Status stays Accepted. **Accepted by the user on 2026-12-08** with ADR-0023, which holds the decision. A new subject type,
`PERIOD_REOPEN`, with the single count {1}: a holder of `period.reopen` requests a closed month's reopening and another holder approves
or rejects it (BR-APR-001 as revised by the 13 list's Decision 1, BR-APR-002, BR-PER-009). Kept as the earlier types are: the closed
list (`approval_round_subject_type_ck`), `approval_round_step_count_ck` and `approval_subject_steps()`, restated from main's live text
by `V20261209000000__apr_period_reopen_subject` (slice 13a, renumbered at its merge). A `PERIOD_REOPEN` round is never withdrawn.

## Amendment 7 (2026-12-08)

Status stays Accepted. Accepted by the user on 2026-12-08 with the slice 18c list (budgets, UC-REP-010..015, UC-REP-023, UC-REP-024; "approved by another person, then frozen", c-111 b of 2026-12-07). Written while designing slice 18c (track T6). Numbered 7 at the rebase onto slice 13a (whose `PERIOD_REOPEN` is amendment 6); its number kept at the merge (2026-12-08), after slice 19b's amendment 10, whose `FIXED_ASSET_MOVEMENT` the migration `V20261209002400__apr_budget_subject` restates with `BUDGET`. It applies the first amendment's consequence, "a new subject type adds its row (its step count) and its migration", to a budget version; no decision of the engine changes.

**BUDGET allows {1}.** A budget version is submitted by its creator (the `SUBMIT` step, `budget.prepare`) and approved or rejected straight after it by a holder of `budget.approve` (BR-REP-016, BR-APR-001).

- **Why.** One decision after the preparation, as a supplier payment's (amendment 3): c-111 b asks for "another person", not a review and an approval, and a budget has no amount tiers (it is a plan, not a disbursement), so the count does not depend on the version and the closed list can hold it.
- **Where it is kept.** An approval migration of slice 18c adds `BUDGET` to the closed list (`approval_round_subject_type_ck`) and to `approval_round_step_count_ck` with the count 1, and `approval_subject_steps()` answers 1 for it (replaced with `CREATE OR REPLACE`, which keeps its grant), so `approval_round_guard` sets the count at the insert. Like amendment 5's types, it restates the two checks and the function whole: it is regenerated from their live text when the branch is rebased after another type merges (13a's `PERIOD_REOPEN`, 19b's). `BUDGET` is not in `approval_round_withdrawn_ck`: a budget round is never withdrawn (a draft is discarded before it is submitted; a submitted version is approved or rejected). No `reporting` trigger on `approval_round` is needed, since the count is fixed, as for `PAYMENT`. The tie between a version and its round is therefore one way, as a payment's: a round closed by direct SQL leaves its version `EN_APROBACION` until a writer of the version acts, and the version's own guard still refuses any status its round does not allow. A version may have several rounds (a rejected version, back in draft, is submitted again in a new round), so no one-round check like `PAYMENT`'s. `approval.api.SubjectType.BUDGET` mirrors it, and `reporting` declares its plan (`BudgetApprovalPlans`, UC-APR-001; `backend/CLAUDE.md`: a module that adds a subject type adds its plan).
- **The subject's guard ties the status to the round** (Decision, "The state-change guard is the subject's"): `budget_version_guard` (`reporting`'s migration of slice 18c) lets a version become `EN_APROBACION` only naming an `OPEN` `BUDGET` round of that version submitted by its creator, `APROBADA` only when that round is `APPROVED`, and back to `BORRADOR` from `EN_APROBACION` only when it is `REJECTED`. The guard reads `approval_round` and `approval_step` from `reporting`'s own table; nothing of `reporting` is installed on the engine's tables.
- **Unchanged.** `approval.api.Approvals` keeps its calls: `submit` at UC-REP-014, `approve` at UC-REP-015 and `reject` at UC-REP-024. The engine checks only the order of the steps and segregation (the submitter, who is the version's creator, cannot approve or reject: BR-APR-002, the administrator bound like anyone); the permissions stay with the subject module. Lock order as the Decision's: the version (`If-Match`), then its round; on an approval, then the year's version in force.
- **Proof.** TC-REP-015-02 (the submitter refused, `SUBMITTER`), TC-REP-015-03 (a round of one step approved; the version in force replaced), TC-REP-014-04 (a resubmission opens a new round), and TC-REP-015-06, which breaks as the owner role a `BUDGET` round with `step_count` 2, a `VALIDATE` step on a `BUDGET` round, a `WITHDRAW` of one, and a version whose status moves without its round (TC-REP-013-07 breaks the version's other guards, which need no round). TC-SUP-005-07, TC-INV-010-08, TC-PUR-007-08, TC-PAY-009-09 and TC-CLI-005-07 keep passing unchanged.
- **Consequences.** The plans screen (UC-APR-001) shows the budget's plan. "Por atender" (UC-REP-004) gains the line `BUDGET_APPROVAL`, the versions a person may approve. The control centre (UC-REP-006) counts the open `BUDGET` rounds among the rounds by subject, for `budget.read`.

## Amendment 8 (2026-12-08)

Status stays Accepted. **Accepted by the user on 2026-12-08**; written by Claude while designing slice 17-adj (track T-INV, stage 1), built with its posting stage. Its number was assigned on 2026-12-08, whatever the merge order: amendment 7 is `BUDGET` (slice 18c) and amendment 9 `THIRD_PARTY` (track T-SUP), so this branch may carry 8 before 7. It applies the first amendment's consequence, "a new subject type adds its row (its step count) and its migration", to one more subject beside the eight of `V20261209000000__apr_period_reopen_subject` (`SUPPLIER`, `STOCK_TRANSFER`, `PURCHASE_ORDER`, `PAYMENT`, `CUSTOMER`, `SUPPLIER_INVOICE`, `PURCHASE_ORDER_REVISION`, `PERIOD_REOPEN`) and whichever of `BUDGET` and `THIRD_PARTY` merge first.

**`STOCK_ADJUSTMENT` allows {1}.** A stock adjustment (BR-INV-030) is requested (the `SUBMIT` step, by the requester, with `stock_adjustment.create`) and approved or rejected straight after by another person with `stock_adjustment.approve` (BR-APR-002), as a stock transfer (amendment of 2026-11-21).

- **Why.** V231 round 6, N-1 (accepted by the user 2026-12-08): another person approves an adjustment through the engine. Its approval moves stock and posts an entry, so one person's request never changes the books alone. The count does not depend on the adjustment (no amount tiers: decision 1 of the T-INV list names approvers, not levels), so the closed list holds it, as for transfers.
- **Where it is kept.** The approval migration of the posting stage adds the type to the closed list (`approval_round_subject_type_ck`) and to `approval_round_step_count_ck` with the count 1, and `approval_subject_steps()` answers 1 for it (replaced with `CREATE OR REPLACE`); each of the two checks is restated whole from its live text on `main` when the branch is rebased, `PERIOD_REOPEN` of `V20261209000000__apr_period_reopen_subject` included (the plan hazard of whole-constraint migrations: slices 19b, T-SUP and 16 rewrite them too). `approval.api.SubjectType.STOCK_ADJUSTMENT` mirrors it; `inventory`'s `AdjustmentApprovalPlans` declares the plan for UC-APR-001 (one step, `stock_adjustment.approve`, the submitter barred).
- **The subject's guard ties the status to the round**, as for transfers: the trigger on `stock_adjustment` lets `APLICADO` be reached only with the current round `APPROVED` and `RECHAZADO` only with it `REJECTED`; an insert is `PENDIENTE` with an `OPEN` round of its own; a decided adjustment stays decided. The round admits no `WITHDRAW` (amendment 5's `approval_round_withdrawn_ck` keeps its two types): an adjustment has no withdrawal and no void (decision 2 of the T-INV list: a counter-adjustment corrects it).
- **Unchanged.** `approval.api.Approvals` keeps its calls (`submit`, `approve`, `reject`); the engine checks only the order of the steps and segregation; the permissions stay with the subject module. Who sees an adjustment's values (decision 1: an approver without `stock_cost.read` sees them on that document only) is the subject module's rule (BR-INV-030), not the engine's.
- **Proof (with the posting stage).** TC-INV-033-08 breaks it as the owner role: a `STOCK_ADJUSTMENT` round with `step_count` 2, a `VALIDATE` step on one, an `APPROVE` by its submitter, an adjustment `APLICADO` with its round `OPEN`. TC-INV-010-08, the reopening's own tests of slice 13a, TC-SUP-005-07, TC-PUR-007-08, TC-PAY-009-09 and TC-CLI-005-07 keep passing unchanged.

## Amendment 9 (2026-12-08)

**Status: Proposed** (slice T-SUP, track `track/suppliers-v231`; for the user to accept before the track is merged). Written as amendment 6, renumbered 7 when the track was rebased onto slice 13a's merge (amendment 6, `PERIOD_REOPEN`), then 9 before its merge (7 is slice 18c's `BUDGET`, 8 T-INV's `STOCK_ADJUSTMENT`); the migration that restates the subject constraints is regenerated from main's live text, `PERIOD_REOPEN` included, whenever it is built. It applies the first amendment's consequence, "a new subject type adds its row (its step count) and its migration", to one more subject.

**`THIRD_PARTY` allows {1}.** An authorised third party (a person a supplier authorises to collect its cheques; BR-SUP-021, UC-SUP-026..031, from V231's `#te141`) is requested by the purchasing assistant (the `SUBMIT` step) and approved or rejected straight after by another person with `supplier.approve` (BR-APR-002). **A real case is still to be confirmed with the client (N-8)**; without one the subject is not built.

- **Why one step.** V231's master has one decision after the request ("Requiere aprobación de otro usuario gerencial", `altThird145` L27164), and the party has no money of its own: it only names who may collect a cheque that is approved as a payment (slice 14b). The count does not depend on the party, so the closed list holds it, as for suppliers and customers.
- **Where it is kept.** An approval migration adds the type to the closed list (`approval_round_subject_type_ck`) and to `approval_round_step_count_ck` with the count 1, and `approval_subject_steps()` answers 1 for it (replaced with `CREATE OR REPLACE` from its live text). `approval.api.SubjectType.THIRD_PARTY` mirrors it, and `partners`' `PartnerApprovalPlans` declares its plan for the plans screen (UC-APR-001). The two constraints are whole-constraint rewrites that other tracks restate too, so the migration is the track's last commit and is regenerated at each rebase.
- **The subject's guard ties the status to the round**, as for suppliers: `authorised_third_party_guard` lets `ACTIVO` be reached only from `PENDIENTE_APROBACION` with the current round `APPROVED`, `RECHAZADO` only with it `REJECTED`, and `INACTIVO` only from `ACTIVO`; the party's data never changes after the insert (a correction is a new request), and its proof changes only while it is pending. A party has one round: it is never resubmitted.
- **Unchanged.** The engine's calls (`submit` at the request, `approve`, `reject`); no `recordEdit` (attaching the proof is part of the request, by its requester, who is already barred). The permissions stay with `partners`.
- **Proof.** TC-SUP-029-06 breaks it as the owner role (a party `ACTIVO` with its round `OPEN`, a `THIRD_PARTY` round with `step_count` 2); TC-SUP-029-02 refuses the requester, an administrator included.

## Amendment 10 (2026-12-08)

Status stays Accepted. Written with slice 19b stage 1 (track `assets-19b-c`) under the user's approval of the 19b list on 2026-12-08
(Decision 1: one permission, `fixed_asset.move`, for ADMIN, CONTADOR and FIN_GER; the requester never decides); numbered 10 by the coordinator
(2026-12-08: 7 is BUDGET, 8 STOCK_ADJUSTMENT, 9 THIRD_PARTY). A new subject type, `FIXED_ASSET_MOVEMENT`, with the single count {1}: a holder of `fixed_asset.move` requests an
asset's movement (since stage 1 a transfer; stage 2 adds the write-off and slice 19c the sale's authorisation) and another holder
approves or rejects it (BR-APR-001, BR-APR-002, BR-AST-016). One round per movement (`approval_round_fixed_asset_movement_one_ck`:
its `number` is 1), never resubmitted (a rejected movement is requested again as a new one) and never withdrawn. Kept as the earlier
types are: the closed list (`approval_round_subject_type_ck`), `approval_round_step_count_ck` and `approval_subject_steps()`, restated
from main's live text by `V20261209001900__apr_fixed_asset_movement_subject`. The subject's guard (`fixed_asset_movement_guard`,
`V20261209002000__ast_fixed_asset_movement`) ties the movement's status to its round, as a supplier's does: inserted with its own open
round submitted by the requester; `APROBADO` only with the round `APPROVED` and `RECHAZADO` only with it `REJECTED`, by the person
whose step closed it. No assets trigger on `approval_round` (as for `PERIOD_REOPEN`): a round closed by a direct step leaves its
movement `PENDIENTE`, and the application decides both in one transaction. The engine is unchanged; the plan is `assets`'
`AssetMovementApprovalPlans` (UC-APR-001). Proof: TC-AST-011-10 and TC-AST-013-06 (the breaks as the owner role), TC-AST-013-02
(the requester barred).

## Amendment 11 (2026-12-10)

Status stays Accepted. **Accepted by the user on 2026-12-10** (slice 14a, track `track/isr-14a`). The 14a list approved by the user on 2026-12-07 plans this amendment ("ADR-0017 gets an amendment (new subject)"); the coordinator's brief names the next number as 10, but amendment 10 is already `FIXED_ASSET_MOVEMENT` (slice 19b), so this one is numbered 11, for the coordinator to confirm. Written with slice 14a stage 1. It applies the first amendment's consequence, "a new subject type adds its row (its step count) and its migration", to one more subject, beside the eleven of `V20261209002700__apr_stock_adjustment_subject` (`SUPPLIER`, `STOCK_TRANSFER`, `PURCHASE_ORDER`, `PAYMENT`, `CUSTOMER`, `SUPPLIER_INVOICE`, `PURCHASE_ORDER_REVISION`, `PERIOD_REOPEN`, `FIXED_ASSET_MOVEMENT`, `BUDGET`, `STOCK_ADJUSTMENT`) and whichever of `THIRD_PARTY` (amendment 9) merges first.

**`SAT_PAYMENT` allows {1}.** A payment of a month's ISR withholdings to SAT (BR-PAY-027) is prepared (the `SUBMIT` step, by its preparer, with `payment.prepare`) and approved or rejected straight after by another person with `payment.approve` (BR-APR-002), as a supplier payment (amendment 3).

- **Why one step.** The user's answer c-81 b (2026-12-07): "las de un mes, preparado y aprobado por otra persona", "como un pago a proveedor" (BR-PAY-017). The count does not depend on the amount (a payment to SAT has no tiers), so the closed list holds it, as for `PAYMENT`. "SAT" already appears in BR-APR-001's list of approvable objects; the subject type is named `SAT_PAYMENT` after the table.
- **One round per payment, no withdrawal.** A rejected payment keeps its number and is prepared again as a new one (BR-PAY-027); a pending one is neither changed nor withdrawn. So `SAT_PAYMENT` is not in `approval_round_withdrawn_ck`, and the one-round check is the purchasing table's own, as `PAYMENT`'s (`sat_payment_guard` names the payment's own first round).
- **Where it is kept.** An approval migration of slice 14a (stage 3) adds the type to the closed list (`approval_round_subject_type_ck`) and to `approval_round_step_count_ck` with the count 1, and `approval_subject_steps()` answers 1 for it (replaced with `CREATE OR REPLACE`, which keeps its grant). Both checks and the function are restated whole from their live text on `main` when the branch is built and again when it is rebased, since other tracks (T-SUP's `THIRD_PARTY`, 16) rewrite the same constraints. `approval.api.SubjectType.SAT_PAYMENT` mirrors it, and `purchasing` declares its plan (`SatPaymentApprovalPlans`, UC-APR-001: one step, `payment.approve`, the preparer barred).
- **The subject's guard ties the status to the round** (Decision, "The state-change guard is the subject's"): `sat_payment_guard` (`purchasing`'s migration of slice 14a) lets a payment be inserted `PENDIENTE_APROBACION` naming an `OPEN` round of subject `SAT_PAYMENT` and of that payment, submitted by its creator; `CONTABILIZADO` only when the current round is `APPROVED` and `RECHAZADO` only when it is `REJECTED`; `ANULADO` only from `CONTABILIZADO`, by another person than its preparer (BR-APR-007). The guard reads `approval_round` from `purchasing`'s own table; nothing of `purchasing` is installed on the engine's tables.
- **Unchanged.** `approval.api.Approvals` keeps its calls: `submit` at UC-PAY-020, `approve` at UC-PAY-021 and `reject` at UC-PAY-022. The engine checks only the order of the steps and segregation; the permissions stay with the subject module. Lock order as the Decision's: the payment (`If-Match`), then its round; the payment's withholdings after them (UseCase-PAY.md).
- **Proof.** TC-PAY-021-09 breaks it as the owner role (a `SAT_PAYMENT` round with `step_count` 2, a `VALIDATE` step on one, a payment `CONTABILIZADO` with its round `OPEN`); TC-PAY-021-02 refuses the preparer, an administrator included. TC-PAY-009-09, TC-SUP-005-07, TC-INV-010-08, TC-PUR-007-08 and TC-CLI-005-07 keep passing unchanged.
- **Consequences.** The plans screen (UC-APR-001) shows the plan. "Por atender" (UC-REP-004) gains "Pagos a SAT por aprobar" for `payment.approve`; the control centre (UC-REP-006) counts the open `SAT_PAYMENT` rounds among the rounds by subject.

## Amendment 12 (2026-12-12)

**Accepted** (the user, 2026-12-12, as built; slice 20d, lane D of the parity sprint). The status of the ADR stays Accepted.

**`PAYROLL` allows {1}.** A payroll run (BR-PRL-030) is prepared (the `SUBMIT` step, by its preparer with `payroll.prepare`) and approved or rejected straight after by a holder of `payroll.approve` who is neither its preparer nor the person who validated its period's novedades: three different people act on a run. The count does not depend on the amount, so the closed list holds it, as for `PAYMENT` and `SAT_PAYMENT`.

- **The validator's bar is the subject's own.** The engine bars the submitter. The service refuses the validator with `PRL_APPROVER_IS_VALIDATOR` before the engine step and, so that "Por atender" (UC-REP-004) counts exactly who may take the step, a submission also notes the preparer and the period's validator as editors of the round (`recordEdit`), which the engine bars from approving and rejecting.
- **One round per submission.** A rejected run goes back to `BORRADOR`, is recomputed and is sent again on a new round; a discarded one is `DESCARTADA`. `PAYROLL` is not in `approval_round_withdrawn_ck`.
- **Where it is kept.** The registration migration `V20261212000000__reg_v231_codes` added the type to `approval_round_subject_type_ck`, `approval_round_step_count_ck` and `approval_subject_steps()`. Slice 20d's `payroll_run_guard` ties `EN_APROBACION` to an `OPEN` round of subject `PAYROLL` and of that run, and `APROBADA` to the `APPROVED` one.
- **Proof.** TC-PRL-022-02 refuses the preparer (submitter or editor) and the validator; the owner-SQL test of the run's guard breaks the status and round ties.
- **Consequences.** The plans screen (UC-APR-001) shows the plan; "Por atender" gains "Planillas por aprobar" for `payroll.approve` and "Novedades por validar" for `payroll.validate`; the control centre counts the open `PAYROLL` rounds among the rounds by subject.

## Amendment 13 (2026-12-12)

**Accepted** (the user, 2026-12-12, as built; slice 15c, lane A of the parity sprint). The status of the ADR stays Accepted.

**`CUSTOMER_NOTE` allows {1}.** A customer regularisation note (BR-SAL-036) is requested (the `SUBMIT` step, by its requester with `customer_note.create`) and approved or rejected straight after by another holder of `customer_note.approve` (BR-APR-002). The approval posts the note's entry (UC-SAL-030). The count does not depend on the amount, so the closed list holds it, as for `PAYMENT` and `SAT_PAYMENT`.

- **The requester may withdraw it while pending** (amendment 5's `WITHDRAWN`): `CUSTOMER_NOTE` joins `approval_round_withdrawn_ck`, and `JdbcApprovals.WITHDRAWABLE`. The subject module decides who may withdraw: only the requester (`AUTH_FORBIDDEN`, `reason` `NOT_REQUESTER`, otherwise). A rejected or withdrawn note keeps its number and is requested again as a new one; `approval_step_guard` is restated whole from its live text with the type in its list of withdrawable subjects (`approval_round_guard` and `approval_step_close` name no subject type and are not restated).
- **Where it is kept.** The registration migration `V20261212000000__reg_v231_codes` added the type to `approval_round_subject_type_ck`, `approval_round_step_count_ck` and `approval_subject_steps()`. Slice 15c's `customer_note_guard` ties `PENDIENTE` to an `OPEN` round of subject `CUSTOMER_NOTE` and of that note, `CONTABILIZADA` to the `APPROVED` one whose approver is not the note's creator, `RECHAZADA` to the `REJECTED` one and `RETIRADA` to the `WITHDRAWN` one.
- **Void.** A posted note is voided by a holder of `customer_note.approve` who is neither its requester nor its approver (BR-APR-007; the approver read from the round's `closedBy`).
- **Proof.** TC-SAL-030-02 refuses the requester, an administrator included; the owner-SQL tests of the note's guard break each tie.
- **Consequences.** The plans screen (UC-APR-001) shows the plan. "Por atender" (UC-REP-004) is to gain "Notas de cliente por aprobar" for `customer_note.approve` once the note's screens exist (not in this slice).

## Amendment 14 (2026-12-12)

**Accepted** (the user, 2026-12-12, as built; slice 16d, lane C of the parity sprint). The status of the ADR stays Accepted.

**`IMPORT_CLOSE` allows {1}.** The close of an import file (BR-PUR-019) is requested (the `SUBMIT` step, by its requester with `import_file.close`) and approved or rejected straight after by another holder of `import_file.approve`, who is not the requester (BR-APR-002). The approval posts the close entry and the stock entries of the file's lines (UC-PUR-027..029). The count does not depend on the amount, so the closed list holds it, as for `PAYMENT` and `SAT_PAYMENT`.

- **One open round per file.** The file's states follow its round: `ABIERTO` to `CIERRE_SOLICITADO` needs a new `OPEN` round of subject `IMPORT_CLOSE` submitted by the person recorded as the close's requester; `CIERRE_SOLICITADO` back to `ABIERTO` needs that round `REJECTED`; `CERRADO` needs it `APPROVED` by someone else (`import_file_guard`). A rejected file is requested again on a new round. `IMPORT_CLOSE` is not in `approval_round_withdrawn_ck`: a requested close is approved or rejected, never withdrawn.
- **Where it is kept.** The registration migration `V20261212000000__reg_v231_codes` added the type to `approval_round_subject_type_ck`, `approval_round_step_count_ck` and `approval_subject_steps()`. Slice 16d's agreement `import_file_close_agrees` proves the entry and the stock movements against the file.
- **A closed file never changes.** There is no void of the close (BR-PUR-019, c-37 a); a cost that arrives later is a document of its own (slice 16e-a, BR-PUR-024).
- **Proof.** The requester's own approval is refused by the engine; the owner-SQL tests of the file's guard break each tie of status and round.
- **Consequences.** The plans screen (UC-APR-001) shows the plan (`ImportCloseApprovalPlans`). "Por atender" (UC-REP-004) gains "Cierres de importación por aprobar" (`IMPORT_CLOSE_APPROVAL`, slice 16e) for `import_file.approve`. Slice 16d's code cites this amendment as number 14.

## Amendment 15 (2026-12-12)

**Accepted** (the user, 2026-12-12, as built; slice 14d-2, lane B of the parity sprint). The status of the ADR stays Accepted.

**`SUPPLIER_REGULARISATION` allows {1}.** A supplier's regularisation note, a `CARGO` or an `ABONO` (BR-PAY-051), is requested (the `SUBMIT` step, by its requester) and approved or rejected straight after by another person (`SUBMITTER_NOT_APPROVE`, `SUBMITTER_NOT_REJECT`; BR-APR-002), for any amount. The approval posts the note's entry (type `AJ`). The shape is amendment 11's (`SAT_PAYMENT`).

- **The document's status is tied to its round** by `supplier_regularisation_guard`: pending with an `OPEN` round of the note's own, posted with the `APPROVED` one, rejected with the `REJECTED` one. `SUPPLIER_REGULARISATION` is not in `approval_round_withdrawn_ck`; a rejected note is requested again as a new one.
- **Void.** A posted note is voided by another person than its requester (BR-APR-007; `refuseVoidByAuthor` with the document `SUPPLIER_REGULARISATION`).
- **Where it is kept.** The registration migration `V20261212000000__reg_v231_codes` added the type to the closed list, to `approval_round_step_count_ck` and to `approval_subject_steps()`; slice 14d-2's migration `pay_supplier_regularisation` adds the guard and the agreement.
- **Consequences.** The plans screen (UC-APR-001) shows the plan (`SupplierRegularisationApprovalPlans`). "Por atender" (UC-REP-004) gains the line of `PendingKind.SUPPLIER_REGULARISATION_APPROVAL`. The code's comment on `SupplierRegularisationApprovalPlans` says "amendment 12" (the number the lane first wrote): it is this one, 15.

## Amendment 16 (2026-12-12)

**Accepted** (the user, 2026-12-12, as built; slice 15d, lane A of the parity sprint). The status of the ADR stays Accepted.

**`SALE_NOTE` allows {1}.** A sale's fiscal credit or debit note (BR-SAL-038, BR-SAL-044) is requested (the `SUBMIT` step, by a holder of `sale_note.create`) and authorised or rejected straight after by a holder of `sale_note.authorize` who is not its requester, in one step (`approval_subject_steps('SALE_NOTE') = 1`). The count does not depend on the amount, so the closed list holds it, as for `PAYMENT` and `SAT_PAYMENT`.

- **The requester may withdraw it while pending** (amendment 5's `WITHDRAW`): `SALE_NOTE` joins `approval_round_withdrawn_ck` and `JdbcApprovals.WITHDRAWABLE`, and `approval_step_guard` is restated whole with the type in its list of withdrawable subjects (as amendment 13 did for `CUSTOMER_NOTE`). The subject module decides who may withdraw: only the requester.
- **Cancellation.** A note is cancelled after its authorisation by a holder of `sale.void` who is neither its requester nor its authoriser (BR-APR-007), outside the round: the round stays `APPROVED`.
- **At the till.** A credit note requested for a cash sale at the counter is authorised in its own request by the co-signer (the `CoSignPurpose` with code `CREDIT_NOTE`, implemented by `sales`' `SaleNoteCoSign`; requester `sale_note.create`, co-signer `sale_note.authorize`), through the round the request keeps (BR-SAL-042; conflict #35, decided under the standing decision of 2026-12-11).
- **Where it is kept.** The registration migration `V20261212000000__reg_v231_codes` added the type to `approval_round_subject_type_ck`, `approval_round_step_count_ck` and `approval_subject_steps()`; slice 15d's migration `sal_sale_note` restates `approval_round_withdrawn_ck` and `approval_step_guard` and adds `sale_note_guard`, which ties the note's status to its round.
- **Consequences.** The plans screen (UC-APR-001) shows the plan (`SaleNoteApprovalPlans`). "Por atender" (UC-REP-004) and the control centre count the open `SALE_NOTE` rounds and open the note's own tray. Slice 15d's code cites this amendment as number 16.

## Amendment 17 (2026-12-12)

**Accepted** (the user, 2026-12-12, as built; slice 14c-2, lane B of the parity sprint). The status of the ADR stays Accepted.

**`EXPENSE_REPORT` allows {1}.** An expense report, the settlement of an employee's advance or of a petty-cash fund (BR-PAY-047, BR-PAY-044), is submitted (the `SUBMIT` step, by its submitter with `expense_report.create`) and approved or rejected straight after by a holder of `expense_report.approve` who is not the submitter (`SUBMITTER_NOT_APPROVE`, `SUBMITTER_NOT_REJECT`; BR-APR-002). There are no amount tiers. The approval posts the report's entry (type `CO`).

- **Segregation of the fund's custodian (slice 14c-3).** For a report of kind `CAJA_CHICA` the fund's custodian never approves the report that replenishes the fund (`PAY_FUND_CUSTODIAN_APPROVAL`, 422; BR-PAY-048), by the service and by `expense_report_guard`. BR-APR-007's text does not change.
- **One live report per advance.** A partial unique index keeps one report in flight on an advance; a rejected report is submitted again on a new round. `EXPENSE_REPORT` is not in `approval_round_withdrawn_ck`.
- **Void.** A posted report is voided by another person than its submitter (BR-APR-007; `refuseVoidByAuthor` also covers `EXPENSE_REPORT`); the void reverses the entry and reopens the advance. A report of a closed fund is not voided (`PAY_FUND_NOT_ACTIVE`).
- **Where it is kept.** The registration migration `V20261212000000__reg_v231_codes` added the type to the closed list, to `approval_round_step_count_ck` and to `approval_subject_steps()`; slice 14c-2's migration `pay_employee_advance_expense_report` adds `expense_report_guard`, which ties the report's status to its round.
- **Consequences.** The plans screen (UC-APR-001) shows the plan (`ExpenseReportApprovalPlans`). "Por atender" (UC-REP-004) gains `PendingKind.EXPENSE_REPORT_APPROVAL`.

## Amendment 18 (2026-12-12)

**Accepted** (the user, 2026-12-12, as built; slice 22, lane E of the parity sprint). The status of the ADR stays Accepted.

**`YEAR_CLOSE` allows {1}.** A fiscal year's closing entry (BR-JRN-020) is requested (the `SUBMIT` step, by a holder of `year_close.post`) once the year has ended, and approved or rejected straight after by another holder of the same code; the requester is barred (BR-APR-002). One step, because the closing has no amount tiers.

- **A third person voids it.** While December is open, the closing is voided by a holder who is neither the requester nor the approver (BR-APR-007; BR-JRN-022).
- **One round per request.** A rejected request is made again on a new round; `YEAR_CLOSE` is not in `approval_round_withdrawn_ck`.
- **The fingerprint is rechecked at the approval.** The approval recomputes the fingerprint of the year's result lines and refuses with `PER_YEAR_CLOSE_CHANGED` when it differs from the request's. The database proves the shape of the closing, not its amounts (the amounts rest on this recheck).
- **Where it is kept.** The registration migration `V20261212000000__reg_v231_codes` added the type to the closed list, to `approval_round_step_count_ck` and to `approval_subject_steps()`; slice 22's migration `jrn_year_close` adds `year_close` and `year_close_part` with their guards.
- **Consequences.** The plans screen (UC-APR-001) shows the plan (`YearCloseApprovalPlans`). The code's comments in `Approvals.kt` and `YearClose.kt` say "amendment 12" (the number the lane first wrote, which is the payroll run's): the year-end closing is this amendment, 18. Neither "Por atender" nor the control centre has a line for a pending closing yet (backlog B-015); the periods check and the page "Cierre del ejercicio" name it.

## Amendment 19 (2026-12-14)

**Accepted** (the user, 2026-12-14, with the T-BUD/T-PRL/T-AR list). The status of the ADR stays Accepted. Drafted in `docs/decisions/lists/v270/T-BUD.md` (slice B2); T-BUD's draft assumed this amendment came after T-PRL's and T-AR's, and it is numbered 19 because the registration migration, not the merge order, fixes the numbers.

**`BUDGET_SEGMENT` allows {1}.** A budget segment, the part of a version's cells that a line manager sends (BR-REP-017, V270's segments approved one by one), is submitted (the `SUBMIT` step, by one of its editors) and approved or rejected straight after by a holder of `budget.approve` who is none of the segment's editors; a submission notes every editor of the segment with `recordEdit`, which the engine bars from approving and rejecting (BR-APR-002, ADMIN included). One step, because a segment has no amount tiers.

- **Several rounds per segment, none withdrawn.** A rejected segment goes back to `BORRADOR` and is sent again on a new round. `BUDGET_SEGMENT` is not in `approval_round_withdrawn_ck`.
- **Where it is kept.** The registration migration `V20261214000000__reg_v270_codes` adds the type to `approval_round_subject_type_ck`, `approval_round_step_count_ck` and `approval_subject_steps()`; T-BUD writes no approval constraint. Slice B2's own migration adds `budget_segment_guard`, which ties `EN_APROBACION` to an `OPEN` round of the segment submitted by an editor, `APROBADA` to the `APPROVED` one (with the merged version set) and `BORRADOR` after a rejection to the `REJECTED` one; `approval.api.SubjectType.BUDGET_SEGMENT` mirrors the type.
- **Consequences.** The plans screen (UC-APR-001) shows the plan: `reporting` declares `BudgetSegmentApprovalPlans`. "Por atender" (UC-REP-004) gains the line "Segmentos por aprobar" for `budget.approve`. Slice B2 adds the guard, the plan and that line; the registration adds none of them.

## Amendment 20 (2026-12-14)

**Accepted** (the user, 2026-12-14, with the T-BUD/T-PRL/T-AR list). The status of the ADR stays Accepted. Drafted in `docs/decisions/lists/v270/T-PRL.md` (slice P3).

**`PAYROLL_CHANGE` allows {1}.** A pay change of an employee, a salary or a concept (register N-37), is proposed (the `SUBMIT` step, by a holder of `payroll.employee`) and approved or rejected straight after by another holder of `payroll_change.approve` (BR-APR-002); approving a salary requires typing it back. One step, because a change has no amount tiers.

- **A change cannot be withdrawn.** It is approved or rejected, never withdrawn: `PAYROLL_CHANGE` is not in `approval_round_withdrawn_ck`. At most one change is pending per employee.
- **Where it is kept.** The registration migration `V20261214000000__reg_v270_codes` adds the type to the three approval objects. Slice P3's own migration adds the guard that ties a change's `PENDIENTE` to an `OPEN` `PAYROLL_CHANGE` round and its `APROBADO` to that round `APPROVED`; `approval.api.SubjectType.PAYROLL_CHANGE` mirrors the type.
- **Not by a round.** Staff documents and benefit openings and applications use payroll's own check (the resolver differs from the recorder), not this subject.
- **Consequences.** The plans screen (UC-APR-001) shows the plan (`PayrollChangeApprovalPlans`). "Por atender" (UC-REP-004) gains `PendingKind.PAYROLL_CHANGE_APPROVAL`. Slice P3 adds the guard, the plan and that line; the registration adds none of them.

## Amendment 21 (2026-12-14)

**Accepted** (the user, 2026-12-14, with the T-BUD/T-PRL/T-AR list). The status of the ADR stays Accepted. Drafted in `docs/decisions/lists/v270/T-AR.md` (slice A1; register R-36).

**`STORE_CREDIT_MATRIX` allows {1}.** A version of the store-credit instalment matrix (the table that sets a `SOCIO` credit sale's instalments, V270's "Matriz general de cuotas") is submitted by its creator (the `SUBMIT` step) and approved or rejected straight after by another holder of `store_credit_matrix.approve`, ADMIN included (BR-APR-002). One step.

- **No withdrawal.** `STORE_CREDIT_MATRIX` is not in `approval_round_withdrawn_ck`. A rejected matrix returns to `BORRADOR`; sending it again opens a new round.
- **Where it is kept.** The registration migration `V20261214000000__reg_v270_codes` adds the type to the three approval objects. Slice A1's own migration `cli_store_credit_matrix` adds the guard that ties the matrix's status to its round; `approval.api.SubjectType.STORE_CREDIT_MATRIX` mirrors the type and `partners` declares its plan.
- **Consequences.** The plans screen (UC-APR-001) shows the plan. Slice A1 adds the guard and the plan; the registration adds neither. "Por atender" (UC-REP-004) has no line for the matrix yet: the approved list puts it in the backlog (`docs/decisions/lists/v270/T-AR.md` B6, B-029), and this sentence was corrected to say so on 2026-12-14.

## Amendment 22 (2026-12-14)

**Accepted** (the user, 2026-12-14, with the T-BUD/T-PRL/T-AR list). The status of the ADR stays Accepted. Drafted in `docs/decisions/lists/v270/T-PRL.md` (slice P1). It revises amendment 12.

**`PAYROLL` goes from {1} to {2}.** V270's run flow has three people after the preparer: `SUBMIT` (the preparer), `VALIDATE` (a holder of `payroll.review`) and `APPROVE` (a holder of `payroll.approve`), shaped like `SUPPLIER` (the status `EN_REVISION`, then `VALIDADA`, then `APROBADA`; `CERRADA` and `PAGADA` follow by payroll's own checks).

- **A round keeps the count it opened with** (`V20261123120000__apr_round_step_count`, amendment 2), so `approval_round_step_count_ck` will allow `PAYROLL` in {1, 2}: the closed one-step rounds keep theirs. `approval_subject_steps('PAYROLL')` will answer 2, and `SubjectType.PAYROLL` will hold `setOf(1, 2)`.
- **Built by P1, not by the registration.** `V20261214000000__reg_v270_codes` leaves `PAYROLL` at 1. Slice P1 restates `approval_round_step_count_ck` and `approval_subject_steps()` from that file's text with its own guard and code. This is the one exception to the registration's rule that no track restates its objects.
- **The validator's bar stays.** Amendment 12's note of the period's validator as an editor of the round stays, so the engine bars that person from both steps.
- **Consequences.** "Por atender" (UC-REP-004) gains `PAYROLL_RUN_REVIEW` and `PAYROLL_RUN_TO_CLOSE`. Slice P1 adds them with its code.

## Amendment 24 (2026-12-19)

**Proposed** (the V338 parity build lists, `docs/decisions/lists/v338/T-PRL-HR.md`, slice HR-3, registered by slice PRL-0; the user's approval of the lists is pending). The status of the ADR stays Accepted. Numbered 24 by `docs/decisions/lists/v338/RECONCILE.md`, section 3: 23 is T-PRL-RUN's (`PAYROLL_HELD_CASE` {1}, and `PAYROLL` withdrawable), 25 to 27 are T-ASOC's (`ASOC_CREDIT` {1}, `ASOC_RELEASE` {2}, `ASOC_LOT_CANCEL` {1}); each is written here when its slice merges, in this numbering, even if HR-3 merges first.

**`PAYROLL_FILE_CHANGE` allows {1}.** A change to an employee's labour file in one of five scopes (identity, contract, payment, organisation, salary-book data; register V338:Q6, reversing N-37) is submitted by its proposer, a holder of `payroll.employee` (the `SUBMIT` step), and authorised or rejected straight after by another holder of `payroll_change.approve` (BR-APR-002, ADMIN included). One step: a change has no amount tiers.

- **Several rounds per request, none withdrawn.** A request returned for correction or closed "No autorizada" ends its round `REJECTED`; a corrected request is sent again on a new round (as `BUDGET_SEGMENT`, amendment 19). A draft has no round. `PAYROLL_FILE_CHANGE` is not in `approval_round_withdrawn_ck`.
- **Where it is kept.** The registration migration `V20261219000000__reg_v338_codes` adds the type to the three approval objects (`approval_round_subject_type_ck`, `approval_round_step_count_ck`, `approval_subject_steps()`). Slice HR-3's migration adds `payroll_file_change_guard` (`PENDIENTE` and an `OPEN` round of the request; `AUTORIZADA` and that round `APPROVED`; `DEVUELTA` and `NO_AUTORIZADA` and its latest round `REJECTED`); `approval.api.SubjectType.PAYROLL_FILE_CHANGE` mirrors it.
- **Consequences.** The plans screen (UC-APR-001) shows the plan (`PayrollFileChangeApprovalPlans`); "Por atender" (UC-REP-004) counts these rounds in the existing line `PAYROLL_CHANGE_APPROVAL`. Slice HR-3 adds the guard, the plan, the enum value and the count; the registration adds none of them (`ApprovalSubjectTypesTest` checks the enum against the database once the value exists).
- **Personnel movements: no subject.** An Alta, a Baja or an IGSS suspension is authorised by the run's own `PAYROLL` round (V338:Q6; ASTRA338 L36439-36459): its `APPROVE` step authorises every registered movement of the run's fortnight. A round per movement would rebuild the one-by-one route V338 removed. The movements' recorders and the declarants are barred from that round through `Approvals.recordEdit` on submission (T-PRL-RUN's makers bar, read through `PersonnelControl.makers`).
- **Salary advance: no subject** (`docs/decisions/lists/v338/T-TRE.md`, TRE-1): the extraordinary salary advance is an employee payment approved on the existing `PAYMENT` {1} round.

## Amendment 25 (2026-12-19)

**Proposed** (the V338 parity build lists, `docs/decisions/lists/v338/T-ASOC.md`, slice S4, stage 1; ADR-0030; registered by `V20261219000000__reg_v338_codes`; the user's approval of the lists is pending). The status of the ADR stays Accepted. Numbered 25 by `docs/decisions/lists/v338/RECONCILE.md`, section 3 (24 is T-PRL-HR's; 26 is `ASOC_RELEASE` {2}, written with the second stage of this slice; 27 is `ASOC_LOT_CANCEL` {1}, S5; 23 stays with T-PRL-RUN).

**`ASOC_CREDIT` allows {1}.** The credit of a loan request of the solidarity association is submitted by its analyst, a holder of `association_loan.analyze` (the `SUBMIT` step, at the reception of the signed request with a favourable analysis, UC-ASO-044), and approved or rejected straight after by another person (the `APPROVE` step), in one step. The count does not depend on the amount, so the closed list holds it, as for `PAYMENT` and `SALE_NOTE`.

- **The route by limit is the module's own check, not a second tier.** Who may take the step depends on the loan's amount against the Gerencia's limit in force at the decision (BR-ASO-016): up to it, inclusive, a holder of `association_credit.approve`; above it, or always when the limit is 0, a holder of `association_credit.approve_unlimited`; a holder of `approve_unlimited` may decide any amount (provisional). `association` checks the route's permission before it calls `Approvals.approve` or `Approvals.reject` and answers `AUTH_FORBIDDEN` with `params.permission`; the plan declares one tier whose step carries `association_credit.approve`, and the route's wider rule is the module's, as a purchase order's level is purchasing's (BR-PUR-001). A lowered limit re-routes the open rounds with no change to them.
- **The plan.** `AssociationCreditApprovalPlans` declares the submit permission `association_loan.analyze`, one tier, the step `APPROVE` with `association_credit.approve`, and the bars `SUBMITTER_NOT_APPROVE`, `EDITOR_NOT_APPROVE`, `SUBMITTER_NOT_REJECT` and `EDITOR_NOT_REJECT`. At the submission the loan's creator is noted on the round with `Approvals.recordEdit` (the editor), so the engine bars the analyst and the creator from approving and from rejecting (`APR_SEGREGATION_OF_DUTIES`, `params.role` `SUBMITTER` or `EDITOR`); an `ADMIN` that holds every code is barred like anyone (BR-APR-002, BR-ASO-017).
- **No withdrawal, several rounds never.** `ASOC_CREDIT` is not in `approval_round_withdrawn_ck`. A rejected credit ends the loan `RECHAZADO`; a changed need is a new request, so a loan has one credit round at most.
- **Where it is kept.** The registration migration `V20261219000000__reg_v338_codes` added the type to the three approval objects (`approval_round_subject_type_ck`, `approval_round_step_count_ck`, `approval_subject_steps()`). The slice's migration `aso_loans` adds `association_loan_guard`, which ties the loan's `EN_APROBACION` to an `OPEN` `ASOC_CREDIT` round of the loan and its `APROBADO` to that round `APPROVED`; `approval.api.SubjectType.ASOC_CREDIT` mirrors the type, added at the end of the enum with the code.
- **Consequences.** The plans screen (UC-APR-001) shows the plan (`AssociationCreditApprovalPlans`, and `ApprovalSubjectTypesTest` checks the enum against the database). The open credits are listed by the association's own screen, "Autorizaciones de crédito" (UC-ASO-055, through `Approvals.open`); the "Por atender" lines (UC-REP-004) join with a later stage of this slice, not with this one.

## Amendment 26 (2026-12-19)

**Proposed** (the V338 parity build lists, `docs/decisions/lists/v338/T-ASOC.md`, slice S4, stage 2; ADR-0030; the user's approval of the lists is pending). The status of the ADR stays Accepted. Numbered 26 by `docs/decisions/lists/v338/RECONCILE.md`, section 3.

**`ASOC_RELEASE` allows {2}.** The release of an approved credit of the solidarity association (BR-ASO-020, UC-ASO-049..051) is a round of two steps: the first signature is the `VALIDATE` step, the second the `APPROVE` step. The person who files the signed pagaré (UC-ASO-049, holder of `association_loan.create`) submits it; the count does not depend on the amount, so the closed list holds it, as for `ASOC_CREDIT`.

- **Two people, not two seats.** The engine's bars make the two signers two people whatever seats they hold: the submitter and every editor are barred from `VALIDATE`, `APPROVE` and `REJECT`, and the validator is barred from `APPROVE`; a validator may reject (`APR_SEGREGATION_OF_DUTIES`, `params.role` `SUBMITTER`, `EDITOR` or `VALIDATOR`). An administrator holding the three seat codes signs once. The module adds only that the two seats differ.
- **The seats are the module's own any-of check.** `PlanStep.permissions` means all-of (the plans screen joins the codes with "+"), so neither one code per step nor the three together would say what is enforced; the plan's steps carry none and the subject's text on the plans screen names the three seats, and `association` decides, before it calls the engine, that the caller holds any of the three seat codes and names the seat they sign as (`ASO_SEAT_AMBIGUOUS`, `ASO_SEAT_ALREADY_SIGNED`); the controllers are `@AuthenticatedOnly`, as the credit's. The seat is kept in `association_release_signature`, not on the engine's steps.
- **The editors.** At the submission the module notes with `Approvals.recordEdit` the request's creator, every other author of the quote, the credit's analyst, its approver and whoever issued the pagaré (each but the submitter), so none of them signs or rejects the release. The database's guard of the loan requires them noted before it lets the loan go `EN_LIBERACION`.
- **The plan.** `AssociationReleaseApprovalPlans` declares the submit permission `association_loan.create`, one tier of two steps (`VALIDATE`, `APPROVE`) and the bars `SUBMITTER_NOT_VALIDATE`, `EDITOR_NOT_VALIDATE`, `SUBMITTER_NOT_APPROVE`, `EDITOR_NOT_APPROVE`, `VALIDATOR_NOT_APPROVE`, `SUBMITTER_NOT_REJECT` and `EDITOR_NOT_REJECT`.
- **No withdrawal, one round.** `ASOC_RELEASE` is not in `approval_round_withdrawn_ck`. A signer's rejection ends the loan `RECHAZADO` (provisional, BR-ASO-020), so a loan has one release round.
- **Where it is kept.** The registration migration `V20261219000000__reg_v338_codes` added the type to the three approval objects. The slice's migration `aso_release` (`V20261219060100`) restates `association_loan_guard`, which ties `EN_LIBERACION` to an `OPEN` `ASOC_RELEASE` round of the loan with its editors noted, `AUTORIZADO` to that round `APPROVED` with two signatures of two seats by its two deciders, and `RECHAZADO` from `EN_LIBERACION` to the round `REJECTED`; `approval.api.SubjectType.ASOC_RELEASE` mirrors the type.
- **Consequences.** The plans screen (UC-APR-001) shows the plan; the open releases are listed by the association's screen "Autorizaciones de crédito" (UC-ASO-055, through `Approvals.open`).
