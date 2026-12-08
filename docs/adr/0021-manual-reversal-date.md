# ADR-0021: A manual entry's reversal on a date the person chooses

- **Status:** Accepted (the user, 2026-12-07: text A of the 12e drafts, accepted as written). Every sentence marked **[beyond A]** was added by Claude while building slice 12e, beyond the accepted text A; the user accepted them all on 2026-12-07, before the merge.
- **Date:** 2026-12-07
- **Deciders:** Mauricio Flores
- **[beyond A] Refines:** ADR-0016 (posting): a document's void is unchanged; this widens the void of a manual entry only.

## Context
A void creates a reversal dated like the original (BR-JRN-005, ADR-0016). Database guards demand the same date, period and total.
D6 (the user, 2026-12-01) asked that a manual entry's void take a date in an open period. R1 and 13 later move document voids too
(c-75 a).

**[beyond A]** The guards are `journal_entry_insert_guard` and `journal_entry_void_only`; because of them an entry whose month is
closed cannot be voided at all, since the reversal would fall into the closed month.

## Options considered
1. Any date, including one before the original. Rejected: the books would show the void before the entry.
2. Keeping the original's date. Rejected: that fails D6 whenever the original's month is closed.
3. A date on or after the original's, in an open period, for a manual entry only. Chosen.

## Decision
- The void of a MANUAL entry takes an optional reversal date, on or after the original's and in an open period. It defaults to the
  original's date.
- The reversal is class RV (D1) and mirrors the lines, dimensions and partner.
- A document's entry keeps the original's date until 13b, whose ADR widens the rule to every document whose month is closed.
- The guards `journal_entry_insert_guard` and `journal_entry_void_only` accept a later date only for a MANUAL original. The reversal's
  period is its own date's.
- **[beyond A]** `Postings.voidFor` passes no date; the guards are replaced by the migration `V20261207150200__jrn_entry_partner`.
- **[beyond A]** The original's own period may be closed by then: nothing is written in it, since the original's status is not a
  figure of its period.

## Consequences
- The original and its reversal can sit in different periods. Both stay in the books (BR-FIN-001), each in its own period's balances.
- The architecture document §3.6 gains this.
- The D1 migration renames the existing AJ reversals to RV. There is no production data.
- **[beyond A]** The weekly balance check is unchanged (`account_period_balance` takes each entry in its own period).
- **[beyond A]** The D1 migration also renames the reversals' lines' copied number and the AJ counters. Numbers written before the
  rename into the audit log and into stored idempotent answers (24 h) keep the old `AJ-` text, which from now on names a manual
  adjustment; that history is not rewritten.
- **[beyond A]** The bank reconciliation assumed that a voided entry and its reversal fall on one date and cancel out (BR-TRE-011,
  `account_book_lines`). A manual entry on a bank's ledger account voided with a later date breaks a reconciliation whose month falls
  between the two dates (conflict #13). The user decided it on 2026-12-07, as relayed by the orchestrator, with option (a): a
  voided entry stays a book item until its reversal's date, and a reversal dated later than its original is a book item of its own.
  The user also decided that the entry and its own reversal alone are one chain (a free match), and that a match of a month
  before the reversal stays valid, closed or not, while a match of the reversal's own month is removed first. Built in slice 12e
  stage 1b: BR-TRE-011, BR-TRE-012 and BR-TRE-013 revised, the conflict moved out of the open table, `account_book_lines`
  (`V20261207150300`, with a new column `journal_entry.counterpart_date` set by the trigger `journal_entry_counterpart_date_tg`, the
  counterpart's date, which tells a pair dated apart without leaving the book items' plan) and treasury's match, close and void
  checks (`V20261207150400`) replaced, and `ledger.api.EntryVoidHolds`
  given the reversal date.
- **[beyond A]** Rules: BR-JRN-005, BR-JRN-008 and BR-NUM-001 revised, BR-JRN-017 and BR-COA-008 new; `backend/usecase/UseCase-JRN.md`
  (UC-JRN-001..004) revised.
- **[beyond A]** Also stale until revised at the merge: the root `CLAUDE.md` built list and `backend/CLAUDE.md`'s "What a module
  offers" paragraph (`ledger.api.PartnerDirectory`, implemented by `partners`; since stage 1b also `ledger.api.EntryVoidHolds.check`
  with the reversal date and `account_book_lines`' wider book items with their two new columns), and
  `docs/architecture/arquitectura-tecnica.md` section 3.6 (the same).

## Amendment 1 (2026-12-08)

**Accepted by the user on 2026-12-08** with ADR-0023, which holds the decision; this line points there. The later reversal date
widens from a MANUAL original to any document whose entry's month is closed at the void: that void is dated today in the current
month (BR-JRN-019, c-75 a), and the guards that allow a later date only for a MANUAL original widen with it, checked under the
period's lock. Built by slice 13b; until then a document's entry keeps the original's date, as the Decision says.
