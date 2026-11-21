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
- UC-APR stays "Not started": the use cases that defer to it (UC-PER's PERIOD plan, UC-JRN's drafts, UC-AUTH's plans tab) still wait for it.
- `docs/architecture/arquitectura-tecnica.md` says nothing about the approval engine, so nothing in it is contradicted; it gains a paragraph when it is next revised.
- ADR-0013's open item "the approval engine design and the state-change guard" is closed by this ADR.
