# ADR-0023: Two open months and the posting date

- **Status:** Accepted (the user, 2026-12-08, before slice 13a merged; written with slice 13a the same day, the number checked at the
  merge). Its decisions come from the user's R1 (2026-12-02, review 4i) and the answers of 2026-12-07 (c-71 a, c-72 b, c-73 b,
  c-74 b, c-75 a, c-87 c, c-118 b) and the approved 13 list (Decision 1: a reopening in one step; Decision 2: no posting into a
  future month). What this ADR adds beyond them is marked **[design]**; the user accepted it with the rest.
- **Date:** 2026-12-08
- **Deciders:** Mauricio Flores
- **Amends:** ADR-0016 (posting from modules: an entry no longer always carries its document's date; its amendment 5), ADR-0018
  "Period close" (a pending sale holds the manual close only; its amendment 2), ADR-0017 (a new subject type, `PERIOD_REOPEN`, one
  step; its amendment 6), ADR-0021 (a reversal dated today for any document whose month is closed; its amendment 1). Each carries
  an amendment line pointing here, added at slice 13a's merge (2026-12-08).

## Context

Today a company opens a whole year at once and closes each month by hand whenever it wants; any number of months can stay open, and a
document posts on its own date or not at all (`JRN_PERIOD_CLOSED`). The prototype has no checks before a close and no forced close
(`cerrarPeriodo` L2337, V136 unchanged in V231). The user decided R1 on 2026-12-02 (BR-PER-004, Related):

- at most two months are open, the previous one and the current one;
- the current month opens on its own;
- the month before the previous is closed by force when a new month starts;
- a late document posts in the current month and keeps its own date for the books.

The answers of 2026-12-07 add: the close is refused while a blocking check fails (c-72 b: the holds of BR-PER-005, the bank
reconciliation, open cash sessions, the last balance check, invoices waiting for authorisation; c-118 b the month's depreciation;
c-87 c deposits in transit as a warning only); the forced close closes anyway and marks the month "cerrado con pendientes" (c-71 a);
any month may be reopened for at most 7 days, then it is closed by force (c-74 b), approved by another holder of `period.reopen`
(Decision 1, BR-APR-001 revised); and a document of a closed month is voided in the current month (c-75 a).

Forces:
- Every module posts through `ledger.api.Postings` (ADR-0016), and the database proves each document against its entry by its date
  (the `*_entry_agrees` functions). A posting date other than the document's touches every one of them.
- The close holds the period's row `FOR NO KEY UPDATE` and every posting holds it `FOR SHARE` (UC-PER-003 A1). Whatever changes a
  period's state must keep that one lock order.
- `ledger` sits below the modules whose documents hold a close; it asks them through an interface they implement (ADR-0013,
  "Needing something from above"), as `PeriodHolds` does today.

## Options considered

1. **Keep free months, add only the checks.** The smallest change, but it does not build R1: months stay open forever and a late
   document is refused.
2. **One open month.** R1 was revised on the same day from this: a sale on the 1st must still be able to post on the last day of the
   previous month.
3. **Two open months with states FUTURE, OPEN, CLOSED, a forced close by the system, and a late document posted in the current month.**
   R1 as decided. Chosen.

For the reopening's approval: BR-APR-001's PERIOD plan (capture, review, approval) or one step by another holder. The user chose one
step (Decision 1).

## Decision

**States (BR-PER-006).**
- A period is `FUTURE` ("Por abrir") until the calendar reaches it, `OPEN`, or `CLOSED`. The business date is America/Guatemala's
  (a company setting later).
- Opening a fiscal year creates its months after the current one as `FUTURE`, the others `OPEN` (UC-PER-002).
- No posting goes into a `FUTURE` month (`JRN_PERIOD_FUTURE`, Decision 2).
- A `FUTURE` month opens on its own once the calendar reaches it: by the nightly job, or by the first posting or period check that
  needs it. **[design]** The opening is a conditional `UPDATE ... WHERE status = 'FUTURE' AND starts_on <= today` run before the
  posting takes its shared lock, never an upgrade of that lock (two first postings of a month would deadlock). Only an existing
  `FUTURE` row opens: a year never opened still answers `JRN_PERIOD_MISSING`.
- At most the previous and the current month are open; the exceptions are a reopening (BR-PER-009) and December (a company
  parameter, provisional a-60: the date until which December stays open, default 31 March of the next year).
- `accounting_period` gains `closed_with_pending`, `forced`, `reopen_until` and `pending_snapshot`; `closed_by` is a person or the
  company's system actor (the null actor of the audit log, as the FEL worker's voids, BR-SAL-013) **[design: a forced close stores
  `closed_by` null with `forced` true]**.

**The close checks (BR-PER-008).** `ledger.api.PeriodHolds` becomes `ledger.api.PeriodCloseChecks`:
`checks(period: PeriodRef, lock: Boolean): List<CloseCheck>`, each `CloseCheck` with a stable `code`, a `severity` (`BLOCKING` or
`WARNING`), a `count`, the module's `holder` code and the `readCode` that reads the list it links to. The manual close calls it with
`lock = true` after it holds the period's row; the checks endpoint (UC-PER-006) and the control centre with `lock = false`. Each
module answers its own checks:
1. the holds of BR-PER-005 (`sales`: sales pending certification or cancellation, cash closes in review);
2. each bank account with book items or a statement in the month has the month's reconciliation closed (`treasury`);
3. no cash session of the month still open (`sales`);
4. the last completed balance check found no difference (`ledger`);
5. no supplier invoice of the month waiting for authorisation (`purchasing`);
6. the month's depreciation generated (`assets`; built at slice 13a's merge, `DepreciationPeriodChecks`, BR-AST-010).

Warnings only: cash deposits in transit, with their age (14e). A blocking check refuses the manual close; a warning needs the
person's confirmation. **[design]** The refusal keeps today's code `PER_DOCUMENTS_PENDING` with `params.holder` and `params.count`,
and adds `params.check`, the failing check's code (the first in the checks' order, UC-PER-006: severity, holder, code; not the numbering above, which no module knows) **[design]**; a warning not confirmed answers
`PER_CLOSE_WARNINGS`. Each implementation answers every one of its checks, with `count` 0 when it passes, so a period's
checks always list the same lines.

**The manual close (BR-PER-002, unchanged; BR-PER-005 revised).** A person's close is still one action with a confirmation. The
checks block it only; the forced close records them instead (c-71 a).

**The forced close (BR-PER-007, slice 13b).** A nightly job per company, in its own transaction, idempotent and safe under two
instances (the period row lock). It closes, as the system actor, any month two back that is still open, a reopening past its
`reopen_until`, and December by the parameter. It never waits for a check or a holder: it sets `closed_with_pending` when any
blocking check fails and stores what each holder counted in `pending_snapshot`. The audit event is `period.close` with `forced: true`,
CRITICAL. Warning emails on the 20th and the last day of the month (BR-PER-010, ADR-0014).

**Reopening (BR-PER-009).** A holder of `period.reopen` requests the reopening of any closed month with a reason; another holder
approves or rejects it (one step, subject `PERIOD_REOPEN`, BR-APR-002 bars the requester). One live request per month. Approval opens
the month until the end of the 7th day counting the approval's day (`reopen_until` is the start of the 8th day, America/Guatemala),
unless it is closed by hand before; then the forced close closes it (13b). Nothing changes until the approval.

**The posting date (BR-JRN-018, slice 13b; amends ADR-0016).** An entry posts in its own month while that month is open, else in the
current month, dated the day it is recorded. Each module passes its document's date as today; the ledger picks the entry's date and
returns it. The document keeps its own date, which its book shows; which month's book lists a late document is provisional (card
a-73: the month it is recorded). The `*_entry_agrees` functions accept the current month's date when the document's month was
closed at posting.

**The void across a closed month (BR-JRN-019, slice 13b; amends ADR-0016 and widens ADR-0021).** A document's void whose entry's month
is closed is dated today in the current month; the document and its entry keep their dates and the books show the void in the month
it occurs. `Postings.voidFor` and `checkVoid` take the void's date from the same rule; the guards that allow a later date only for a
MANUAL original widen to any original whose month is closed at the void, checked under the period's lock. A sale after its month is
still undone only by a credit note (a-12).

**What resolves after a forced close (amends ADR-0018 "Period close", c-71 a).** A pending sale no longer holds the month beyond its
manual close: a sale rejected after its month was forced closed is voided by the system in the current month (BR-SAL-013 revised), a
cash difference confirmed after it posts in the current month (BR-POS-007 revised), and a waiting invoice authorised after it posts
in the current month (BR-INV-011 as decided in R1).

**Split.** Slice 13a builds the states, the automatic opening, the checks, the warnings in "Por atender" and the reopening with its
approval and limit, with the manual close only. Slice 13b builds the posting date, the void date, the forced close and the emails.
**[design]** Until 13b merges, nothing closes a month older than the previous one or a reopening past `reopen_until`; the December
parameter is stored but read by nothing.

## Consequences

- Easier: the books stop drifting open; a late document is no longer refused; a close says why it cannot happen.
- Harder: every module's posting and void, and every `*_entry_agrees` function, changes in 13b (the largest serial change since 12e,
  built and reviewed alone; nothing that posts merges meanwhile). Tests and demo data that post into months ahead of the clock meet
  `FUTURE` months only where a year is opened through UC-PER-002; fixtures that insert periods keep `OPEN` by the column's default.
- The reopening's approval is a new subject type: its whole-constraint migration (`approval_round_subject_type_ck` and the step
  count) must be regenerated from `main`'s live text at every rebase (plan §5c).
- Rules: BR-PER-006..010 new; BR-PER-003, BR-PER-004, BR-PER-005 revised; BR-PER-002 (Confirmed) unchanged, its Related notes the
  forced close; BR-APR-001 revised by Decision 1; in 13b BR-JRN-018, BR-JRN-019 new and BR-JRN-005, BR-JRN-008, BR-SAL-013,
  BR-POS-007 revised, BR-INV-011 cited as R1.
- Use cases: `UseCase-PER.md` (UC-PER-001..004 revised, UC-PER-005, UC-PER-006 and UC-PER-009 new (the rejection split from UC-PER-005 in stage 2: one endpoint per use case); 13b UC-PER-007, UC-PER-008),
  `UseCase-REP.md` (UC-REP-004, UC-REP-006), `UseCase-APR.md` (the plan of `PERIOD_REOPEN`), and in 13b every posting module's.
- Stale until revised at the merge (the orchestrator's, not this slice's): `docs/architecture/arquitectura-tecnica.md` §3.6 (period
  states, the checks, the reopening; in 13b the posting date and the void date); the root `CLAUDE.md` built list and "Docs that
  drift"; `backend/CLAUDE.md`'s "What a module offers" (`PeriodHolds` replaced by `PeriodCloseChecks`, its implementers);
  ADR-0016, ADR-0017, ADR-0018 and ADR-0021 each gain an amendment line pointing here once this ADR is accepted.

## Amendment 1 (Proposed, slice 13b stage 1, 2026-12-08; for the user's decision)

What the posting date needed that the decision above does not say. What stage 1 built for each point:
- points 1, 2, 4, 5 and 6 keep today's behaviour (a refusal, or the date as before) until the user decides; nothing there widens
  what a document may do. Point 1 is also enforced by the migration's insert guard for the depreciation run and the opening load
  (its exception text cites this amendment); rejecting point 1 means editing `V20261209100000__jrn_posting_date` before 13b merges,
  which is fine while it is unmerged;
- point 3 is built: the column `journal_entry.document_date`, the ten agreement functions and the `document.date` field of
  UC-JRN-003's answer (`EntryDocumentResponse`).

1. **Documents that stay in their own month.** Three kinds of document are refused for a closed month, as before 13b, instead of
   posting late: they check their date's period strictly (`Postings.checkPeriod`) before posting.
   - A month's depreciation run (BR-AST-009): its entry is the month's depreciation, dated the month's last day; a run of a closed
     month posted in another month would put May's depreciation in June's result.
   - An opening load of stock (BR-INV-021): its entry and its stock are dated the cut date, against which the opening balances are
     read.
   - A document recorded from a bank statement line and matched with it in the same transaction (a bank movement from a line, a card
     settlement, a deposit's correction, a cheque's return; BR-TRE-015, BR-TRE-016): the reconciliation refuses a book item dated
     after the statement's month (`bank_match_check`), so a late entry could not be matched with its line.
   Proposed: keep them so. The alternative for the third is to let the match take a book item dated in a later month, a change to
   BR-TRE-011 and the reconciliation's checks.
2. **The voided opening load's stock.** BR-JRN-019 dates the stock's return of a void the same day as its reversal. A supplier
   invoice's and a sale's stock returns were already dated the day of the void. An opening load's `ANULACION_APERTURA` stays on the
   load's cut date (BR-INV-022: it mirrors its `APERTURA`, the last movement there), while its reversal is dated today once the cut
   date's month is closed. Proposed: keep the stock on the cut date (the load is undone as if it never was) and accept the entry's
   reversal in the current month.
3. **The entry carries the document's date.** **[design]** `journal_entry.document_date` (set on a document's entry, written once)
   is proved at the insert under the document's period `FOR SHARE` (a later entry date only while that month is `CLOSED`), and the
   `*_entry_agrees` functions compare the document's date with it rather than with the entry's date, so a later reopening of the
   document's month leaves a late entry valid. The depreciation run's and the opening load's agreements keep comparing the entry's
   date (point 1).
4. **The payables aging.** It counts a posted invoice from its invoice date (the user, 2026-12-07). Stage 1 leaves it so; a late
   invoice therefore ages from its own date, not from its entry's. To confirm.
5. **A document's void across a closed month and the bank reconciliation.** A manual entry's later reversal frees its void from a
   `CERRADO` reconciliation of a month that ends before the reversal (BR-TRE-013 as revised by conflict #13). Stage 1 does not
   extend that to a document's void dated today by BR-JRN-019: the ledger asks the void holds with no reversal date, so a document
   whose entry is matched in a closed reconciliation is still refused (`TRE_ENTRY_RECONCILED`) until it is reopened, as before 13b.
   The database's reconciled guard and `account_book_lines` already treat any later reversal alike (no origin filter): a document's
   entry voided across a closed month and its reversal are book items of their own dates, which BR-TRE-011's statement does not
   say. Open conflict #14 (`backend/rules/README.md`): extend conflict #13's answer to documents (pass the reversal's date), or
   keep the refusal and reword BR-TRE-011.
6. **What a late supplier invoice's lines leave on their own dates.** An inventory line's stock already enters on the day the
   invoice posts (BR-INV-011), so a late invoice's stock and entry now share that day. An `ACTIVO_FIJO` line's pending asset keeps
   the invoice date (its acquisition date, checked by `fixed_asset_invoice_check_tg`), while its entry is dated today: the asset
   book at the end of the closed month lists an asset the ledger shows only in the current month. Stage 1 leaves it so. Proposed:
   keep the invoice date as the acquisition date (the asset's first depreciation month follows it, BR-AST-008) and accept the
   difference for that month, or date such an asset its entry's day.
