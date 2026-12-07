# ADR-0021: A manual entry's reversal on a date the person chooses

- **Status:** Accepted (the user, 2026-12-07: text A of the 12e drafts, accepted as written: the context, the rejected options, the decision and the first, D1 and architecture consequences). Added by Claude while building slice 12e and waiting for the user's review: the "Refines" line, the closing sentence of the decision on the original's closed period, and the consequences on the bank reconciliation (open conflict #13), on the old `AJ-` numbers in the audit log and idempotent answers, and the list of rules and documents
- **Date:** 2026-12-07
- **Deciders:** Mauricio Flores
- **Refines:** ADR-0016 (posting): a document's void is unchanged; this widens the void of a manual entry only.

## Context
A void creates a reversal dated like the original (BR-JRN-005, ADR-0016). The database's guards (`journal_entry_insert_guard`,
`journal_entry_void_only`) demand the original's date, period and total of every reversal, so an entry whose month is closed cannot be
voided at all: the reversal would fall into the closed month. D6 (the user, 2026-12-01) asked that a manual entry's void take a date in
an open period (c-07 b). Slices R1 and 13 later move the voids of documents too (c-75 a); this decision
does not.

## Options considered
1. Any date the person chooses, including one before the original. The books would show the void before the entry it voids.
2. Keep the original's date. It fails D6 whenever the original's month is closed: the entry can then never be voided.
3. A date on or after the original's, in an open period, for a manual entry only; a document's entry keeps the original's date until
   slice 13b, whose own ADR widens the rule. Chosen.

## Decision
The void of a MANUAL entry (UC-JRN-004) takes an optional reversal date, on or after the original's date and in an open period; it
defaults to the original's date. The reversal is of class RV (BR-NUM-001 as revised, D1) and mirrors the original's lines, dimensions and
partner (BR-JRN-017). A document's entry keeps the original's date (`Postings.voidFor` passes none) until 13b. The guards
`journal_entry_insert_guard` and `journal_entry_void_only` accept a later date only when the original's origin is MANUAL; the reversal's
period is the period of its own date, which must be open like any posting's (migration `V20261207100200__jrn_entry_partner`). The
original's own period may be closed by then: nothing is written in it, since the original's status is not a figure of its period.

## Consequences
- The original and its reversal can sit in different periods. Both stay in the books (BR-FIN-001, Confirmed), each in its own period's
  stored balances (`account_period_balance`); the weekly balance check is unchanged.
- The bank reconciliation assumed that a voided entry and its reversal fall on one date and cancel out (BR-TRE-011,
  `account_book_lines`): a manual entry on a bank's ledger account voided with a later date breaks a reconciliation whose month falls
  between the two dates. Open conflict #13 (`backend/rules/README.md`) is left for the user's decision; nothing changes while the
  reversal date is left as the default.
- The D1 migration (`V20261207100100__jrn_reversal_class`) renames the existing AJ reversals to RV, their lines' copied number and the
  AJ counters with them; there is no production data. Numbers written before the rename into the audit log and into stored idempotent
  answers (24 h) keep the old `AJ-` text, which from now on names a manual adjustment; that history is not rewritten.
- `backend/rules`: BR-JRN-005 and BR-JRN-008 revised, BR-NUM-001 revised, BR-JRN-017 and BR-COA-008 new. `backend/usecase/UseCase-JRN.md`
  (UC-JRN-001..004) revised.
- Stale until revised at the merge (the orchestrator's): `docs/architecture/arquitectura-tecnica.md` §3.6 (the accounting invariants:
  the manual reversal's date, the reversal class RV and the entry's partner), the root `CLAUDE.md` built list, and `backend/CLAUDE.md`'s
  "What a module offers" paragraph (`ledger.api.PartnerDirectory`, implemented by `partners`).
