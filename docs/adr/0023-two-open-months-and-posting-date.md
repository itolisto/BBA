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
- Use cases: `UseCase-PER.md` (UC-PER-001..004 revised, UC-PER-005, UC-PER-006 and UC-PER-009 new (the rejection split from UC-PER-005 in stage 2: one endpoint per use case); 13b UC-PER-003 A3 and A4, the forced close and the emails, planned as UC-PER-007 and UC-PER-008: amendment 2, point 2),
  `UseCase-REP.md` (UC-REP-004, UC-REP-006), `UseCase-APR.md` (the plan of `PERIOD_REOPEN`), and in 13b every posting module's.
- Stale until revised at the merge (the orchestrator's, not this slice's): `docs/architecture/arquitectura-tecnica.md` §3.6 (period
  states, the checks, the reopening; in 13b the posting date and the void date); the root `CLAUDE.md` built list and "Docs that
  drift"; `backend/CLAUDE.md`'s "What a module offers" (`PeriodHolds` replaced by `PeriodCloseChecks`, its implementers);
  ADR-0016, ADR-0017, ADR-0018 and ADR-0021 each gain an amendment line pointing here once this ADR is accepted.

## Amendment 1 (Accepted, the user 2026-12-08; written with slice 13b stage 1, decided before its stage 2)

What the posting date needed that the decision above does not say. Written as Proposed with stage 1 (2026-12-08); the user's answers
of the same day, relayed by the coordinator, accepted it: points 1, 2, 3 and 4 as written and built, point 5 by deciding open
conflict #14 (a document's void across a closed month frees it from a closed reconciliation, as a manual one's later reversal does;
built in stage 2), point 6 as built, provisional until the accountant answers card a-77. (The relay numbered the accepted points
2, 3 and 5: they are this list's 2, 4 and 6.)

1. **Documents that stay in their own month.** Three kinds of document are refused for a closed month, as before 13b, instead of
   posting late: they check their date's period strictly (`Postings.checkPeriod`) before posting.
   - A month's depreciation run (BR-AST-009): its entry is the month's depreciation, dated the month's last day; a run of a closed
     month posted in another month would put May's depreciation in June's result.
   - An opening load of stock (BR-INV-021): its entry and its stock are dated the cut date, against which the opening balances are
     read.
   - A document recorded from a bank statement line and matched with it in the same transaction (a bank movement from a line, a card
     settlement, a deposit's correction, a cheque's return; BR-TRE-015, BR-TRE-016): the reconciliation refuses a book item dated
     after the statement's month (`bank_match_check`), so a late entry could not be matched with its line.
   **Accepted:** they stay in their month and are refused once it closes. Their voids follow BR-JRN-019 like any other document's.
   (The alternative for the third, a match taking a book item dated in a later month, was not taken.)
2. **The voided opening load's stock.** BR-JRN-019 dates the stock's return of a void the same day as its reversal. A supplier
   invoice's and a sale's stock returns were already dated the day of the void. An opening load's `ANULACION_APERTURA` stays on the
   load's cut date (BR-INV-022: it mirrors its `APERTURA`, the last movement there), while its reversal is dated today once the cut
   date's month is closed. **Accepted:** the stock stays on the cut date (the load is undone as if it never was) and the entry's
   reversal is in the current month (TC-INV-022-07).
3. **The entry carries the document's date.** **[design]** `journal_entry.document_date` (set on a document's entry, written once)
   is proved at the insert under the document's period `FOR SHARE` (a later entry date only while that month is `CLOSED`), and the
   `*_entry_agrees` functions compare the document's date with it rather than with the entry's date, so a later reopening of the
   document's month leaves a late entry valid. The depreciation run's and the opening load's agreements keep comparing the entry's
   date (point 1).
4. **The payables aging.** It counts a posted invoice from its invoice date (the user, 2026-12-07). Stage 1 leaves it so; a late
   invoice therefore ages from its own date, not from its entry's. **Accepted** as built.
5. **A document's void across a closed month and the bank reconciliation.** A manual entry's later reversal frees its void from a
   `CERRADO` reconciliation of a month that ends before the reversal (BR-TRE-013 as revised by conflict #13). Stage 1 did not
   extend that to a document's void dated today by BR-JRN-019: the ledger asked the void holds with no reversal date, so a document
   whose entry was matched in a closed reconciliation was still refused (`TRE_ENTRY_RECONCILED`). The database's reconciled guard
   and `account_book_lines` already treated any later reversal alike (no origin filter). **Decided (conflict #14, the user
   2026-12-08):** conflict #13's answer covers documents. A document matched in a closed reconciliation may be voided; its reversal
   is dated today and is an unmatched book item of the next reconciliation, and the closed month keeps the match. Stage 2: the
   ledger passes the reversal's date to the void holds whenever it is not the entry's own (`Postings.voidFor`, `Postings.checkVoid`,
   the manual void); a card settlement's void keeps a closed statement's match (its agreement relaxed on the guard's own terms,
   `V20261209000800__tre_card_settlement_later_void`); BR-TRE-011 and BR-TRE-013 revised (TC-TRE-013-18).
6. **What a late supplier invoice's lines leave on their own dates.** An inventory line's stock already enters on the day the
   invoice posts (BR-INV-011), so a late invoice's stock and entry now share that day. An `ACTIVO_FIJO` line's pending asset keeps
   the invoice date (its acquisition date, checked by `fixed_asset_invoice_check_tg`), while its entry is dated today: the asset
   book at the end of the closed month lists an asset the ledger shows only in the current month. **Accepted** as built: the
   invoice date stays the acquisition date (the asset's first depreciation month follows it, BR-AST-008) and the difference for
   that month is accepted. Provisional until the accountant answers card a-77 (a tax and accounting question: from which date such
   an asset counts). Tested by TC-AST-004-09 (the asset) and TC-PAY-003-15 (the stock).

## Amendment 2 (Accepted, the user 2026-12-08; written as Proposed with slice 13b stage 3)

What the forced close needed that the decision and amendment 1 do not say. The user accepted it on 2026-12-08, relayed by the
coordinator: points 1 to 4 as written (the use case ids, the emails only to users who accepted their invitation, a day missed not
sent later), with the empty bank statement of a month the bank shows nothing in typed only, never from a file (BR-TRE-009), and
point 5, the user's own answer.

1. **A cancellation already asked when a forced close shuts the month.** "What resolves after a forced close" names a sale rejected
   by the certifier after the close; it does not name a sale whose cancellation was asked while its month was open and is still
   `ANULACION_PENDIENTE` when the forced close shuts the month (BR-PER-005 holds a person's close, not the forced one). BR-JRN-019
   refuses a sale's void once its month is closed (a-12: a credit note), but that refusal is the request's (`Postings.checkVoid`
   with `keepDate`, UC-SAL-004 E7), made while the month was open. **Accepted:** when the certifier confirms such a cancellation,
   the sale's entries are reversed today in the current month, as any document's void across a closed month (BR-JRN-019); its stock
   returns the same day. Built with no production change: the certifier's completion already voids through `Postings.voidFor`
   (`SaleFel`), whose date rule is BR-JRN-019's. Tested by TC-PER-003-26 (with a sale rejected after the close and a cash review
   confirmed after it, both already decided above). Cited in BR-JRN-019 and UC-SAL-004 E7.
2. **The use case ids.** **[design]** The forced close and the emails were planned as UC-PER-007 and UC-PER-008. A use case has an
   endpoint (root `CLAUDE.md`, "Contract rules"; `scripts/contract-check.py`), and neither has one: they are written as UC-PER-003's
   alternative flows A3 (the system's close of a period, on the same row, with the same event) and A4 (the warnings), with
   `UseCase-PER.md`'s section "The nightly pass". UC-PER-007 and UC-PER-008 were never written and are not reused.
3. **The guards of the forced close.** **[design]** For every role but the owner: a reopening's limit is set only by the approval and
   cleared only by a close; the forced close's marks change only with a close or a reopening, `pending_snapshot` only with
   `forced`, and a forced close names no person and always keeps its snapshot (`[]` when nothing failed); a `CLOSED` month is not
   written while it stays `CLOSED` (so a pending reopening request is never outlived by a change of its version); a new period is
   `OPEN` or `FUTURE` with nothing of a close or a reopening (`V20261209000900__per_forced_close`; TC-PER-003-23).
4. **The catch-up and the warnings' once.** **[design]** The nightly pass also runs once when the application is ready, so a night the
   application was down is caught up at its next start; a failure there is logged and never stops the start. Each warning email is
   sent once per company, month and day, kept by a row of `period_close_warning` inserted in the transaction that queues them; a day
   missed is not sent later. The emails go to the active holders of `period.close` who accepted their invitation.
5. **Where the jobs run (the user, 2026-12-08).** The forced close and the warning emails run in production and on the AWS demo, and
   are off on the local development stack and the e2e stacks, whose seeds open every month of the year. One setting,
   `bba.periods.jobs.enabled`, on by default in the shared `application.yml`, so a forgotten setting never turns it off in
   production; the `dev` profile turns it off (`application-dev.yml`), and the AWS demo, which also runs `dev`, sets it in its own
   file (`infra/aws-demo/scripts/box-install.sh`). The api tests turn it off (`application-test.yml`) and run one company's pass by
   hand. The demo data closes the months before the previous one by a person, with every check passing, so the demo never shows a
   forced close it did not stage (`scripts/demo-data.py`).

## Amendment 3 (Accepted, the user 2026-12-08; written as Proposed with slice 13b stage 4)

What the books and the AWS demo needed that the decision and amendments 1 and 2 do not say. The user accepted it as written on
2026-12-08 (points 1 and 2, and `sale_book_date_idx`), provisional with Decision 3 until the accountant answers card a-73; the
cheaper alternative at the end of point 1 is not built.

1. **The books of a closed month never change (the user, 2026-12-08; provisional with Decision 3 until the accountant answers
   card a-73).** A void across a closed month appears in the month it happens as a reversal row with its amounts
   negated; the closed month's purchases and sales books stay exactly as declared. **[design]** How it is read, so that nothing
   after a close can change the closed month's rows or summary:
   - A document is booked in its entry's month: a late document (BR-JRN-018) is listed in the month it posts, showing its own date
     and the day it was booked (`bookedOn`). Entries never enter a closed month, so this set is frozen at the close.
   - A void whose reversal is dated after the document's book month keeps the document there as declared (live, with its amounts)
     and adds a reversal row in the reversal's month (`reversal: true`). A void within the book month is as before: the purchases
     book leaves the invoice out; the sales book shows the DTE "Anulada" with every amount 0.
   - A sale's DTE is booked on `sale.book_date`, written once at its certification by the posting's rule with the periods held
     shared (`Postings.postingDate`): its entry's date while that month is open, else the day certified (a sale pending at a
     forced close). The sale's guard checks it against the entry's period. A sale with no DTE (pending, rejected) has none, is in
     no book, and its reversal adds no row.
   - Each summary counts the reversal rows apart (`reversalCount`) and subtracts their amounts.
   - Every fact the books read is written once (an entry's dates, a reversal's date, `book_date`), never a period's live state, so
     a reopening (BR-PER-009) changes only the reopened month's own book, never a later closed one (the db-reviewer's B1 on a
     first design that compared the certification with the period's `closed_at`).
   Built by `PurchasesBookService.BOOK` and `SalesBookService.BOOK`, with two partial indexes (`journal_entry_late_document_idx`,
   `V20261209001000__rep_books_closed_months`; `sale_book_date_idx`, `V20261209001100__sal_sale_book_date`, a new index on `sale`
   that UseCase-REP.md sends to the user: approved by the user, 2026-12-08); tested by TC-REP-001-15 and TC-SAL-005-05 (each closed month's answer compared byte for
   byte before and after the later events, an earlier month's reopening and close again included). BR-REP-004 revised. The
   cheaper alternative if a-73 goes that way: book a DTE in its certification's month whenever that is later than its entry's,
   which needs no column but moves an ordinary sale certified just past an open month's end.
2. **The AWS demo's seeding deploy holds the periods' jobs.** **[design]** The seeding deploy starts the API before
   `scripts/demo-data.py` posts the year's history; with the jobs on, the start-up pass would close January to two months back by
   force on the bare seeds, with the seeded assets' depreciation pending, and the history could no longer post. So `deploy.sh --seed`
   writes `bba.periods.jobs.enabled: false` into the demo's own file and every later deploy writes `true`; the story closes the old
   months by a person, every check passing (each month's bank reconciliation and depreciation done first), and a plain deploy
   after it turns the jobs on (`infra/aws-demo/README.md`). A forgotten step leaves the jobs on, never off.

## Amendment 4 (Accepted, the user 2026-12-12, as built; written as Proposed with slice 22)

The year-end closing entry (BR-JRN-020, ADR-0016 amendment 7) adds three rules to the period model, provisional on the accountant's a-55; their statements are in `backend/rules/`:

1. **December's close needs the year's closing** (BR-PER-012): a blocking close check, `PER_YEAR_CLOSE_MISSING`; the nightly forced close of amendment 1 records the month closed with what was pending (BR-PER-007).
2. **A result line dated in a closed year is refused** (BR-JRN-021, `JRN_YEAR_CLOSED`), by `JournalService` and, past the application, by `journal_entry_line_account_guard`.
3. **The closing posts and voids only while December is open** (BR-JRN-022): BR-JRN-018's "a late document posts in the current month" does not apply to it, and a December closed by force is reopened first (BR-PER-009, BR-PER-013).
