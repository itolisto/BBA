# ADR-0018: Certifying sales documents (FEL)

- **Status:** Accepted (2026-11-24, with the rejection handled by the system); amended 2026-11-25 (amendment 1, accepted) and 2026-12-08 (amendment 2, ADR-0023, accepted)
- **Date:** 2026-11-24
- **Deciders:** Mauricio Flores

## Context

Increment 7b issues sale invoices. In Guatemala a sales document is legally a DTE only once a certifier returns its authorisation (UUID), series and number and SAT accepts it (BR-INT-001, AD 13-2018 arts. 5-7). The forces:

- **No certifier is chosen** (question a-11, the accountant's). The user decided on 2026-11-24 to build sales against a certifier interface with a simulated certifier outside production, so only the real connection waits.
- **The certifier is an outside service.** Its call cannot join the database transaction: a DTE certified for a sale whose transaction then rolls back exists at SAT with no sale behind it; a sale committed whose certification failed has no legal document.
- **Posting happens in the sale's own transaction** (ADR-0016): the sale, its entries and its stock movements commit together or not at all.
- **A failed call is two cases.** A refused connection is safe to retry. A timeout is an unknown outcome: the DTE may exist at the certifier even though no answer came back. Retrying blindly can issue two DTEs for one sale.
- **A counter sale needs its document at once**, so certification should normally complete within the user's request.
- **Cancelling a DTE cannot be undone** at the certifier, while the local void of a sale can still be refused (a closed period, collections applied, BR-SAL-009).
- **A pending sale can outlive its period.** The ledger refuses a reversal dated in a closed period (c-07 as built), so a sale rejected after its period closed could never be reversed.
- **Contingency** (BR-INT-002: issue with an access number while the certifier is down, report to SAT, certify later) depends on the certifier's interface, which is not known yet.
- **Unverified legal limits:** how far back a certifier accepts an emission date, and the exact end of the cancellation window (BR-SAL-001: the due date of the month's IVA return), are not recorded as verified in `docs/domain/guatemala.md`.
- The prototype certifies nothing: DEMO mode, an "INFILE" label, `felEstado: 'DEMO_SIN_CERTIFICACION'`, no UUID (prototype inventory 2026-11-24, L10980, L11455).

## Options considered

1. **Certify inside the sale's transaction, before commit.** One step for the user. Cost: a DTE certified for a transaction that then fails (a constraint, a lock timeout) is orphaned at SAT and must be cancelled by hand; a slow certifier holds the sale's locks.
2. **Certify first, then record the sale.** No orphan sale. Cost: an orphan DTE whenever the local checks or posting fail after certification, which is the commoner case; the certifier's checks run before ours.
3. **Commit the sale as pending, then certify after commit through an outbox, idempotently.** The sale, its entries and its stock commit with FEL status `PENDIENTE`; an outbox row asks for certification; the same request tries at once after commit, and a worker retries what remains. Cost: a pending state that every reader of sales must handle, and a worker.

## Decision

Option 3, with these rules:

- **Port.** `sales.api.FelCertifier` with `certify(document)`, `cancel(document, reason)` and `find(reference)`. Every call carries the issuer's reference (the sale's id); `find` answers whether the certifier already holds a DTE for that reference. The port's contract, not the chosen certifier's goodwill, makes retries safe: after a timeout the adapter asks `find` before sending again. Implemented in `integrations` (it may depend on `sales`, `backend/CLAUDE.md`, "Modules").
- **Issue.** UC-SAL-003 checks everything the certifier would check that can be checked locally (NIT shape, the consumer-final limit Q2,500 of BR-TAX-004, totals), then in one transaction saves the sale with `fel_status = PENDIENTE`, posts its entries, moves its stock and writes an outbox row. After commit the request claims the row and calls the certifier; the answer sets `CERTIFICADO` (UUID, series, number, certification date) or `RECHAZADO` (the certifier's code). A connection refused or a timeout leaves `PENDIENTE` for the worker.
- **Worker.** A scheduled job claims due rows with backoff, the way the email sender works (ADR-0014), reaching every tenant the way the nightly purge does (`auth_housekeeping_tenants()` and a tenant-bound transaction per company); a claim stops the request's own attempt and the worker from racing. Unknown outcomes go through `find` first.
- **What a pending sale is:** inside the customer's balance and credit limit; out of the sales book until certified (BR-INT-001); not collectable in 7b-2 until certified; shown as "Pendiente de certificar".
- **Rejection:** a rejected sale has no legal document and must not stand: the system voids it at once, reversing its entries and stock on the sale's own date, with the certifier's code in the audit event (decided by the user 2026-11-24); the seller corrects the data and issues a new sale. No person and no `sale.void` is needed, since no DTE exists to cancel.
- **Period close:** a period cannot be closed while a sale dated in it is `PENDIENTE` (the period close asks a holder in `sales`, the pattern of `ledger.api.AccountHolds`), so every rejection can still be reversed in its own period.
- **Void (UC-SAL-004):** the local checks first (window, collections, period), then a "cancellation pending" mark committed, then the certifier's `cancel`, then the reversal in its own transaction; never cancel at the certifier before the local checks pass. A `PENDIENTE` sale whose certification is still unknown is resolved with `find` before it can be voided.
- **Simulated certifier:** in `integrations`, active only in the development and test profiles; it can be told to succeed, reject, be unreachable, or time out after succeeding, so every path is tested. **Production fails closed:** with no real certifier configured, UC-SAL-003 refuses with a code and never falls back to the simulated one.
- **Not now:** contingency (BR-INT-002) waits for the chosen certifier; until then a sale made during an outage stays pending, with its stock moved and no document for the customer. The emission-date tolerance and the cancellation window are dated parameters marked Draft for the accountant to verify, not law written from memory.

## Consequences

- Sales gain `fel_status` (`PENDIENTE`, `CERTIFICADO`, `RECHAZADO`, then `ANULACION_PENDIENTE`, `ANULADO`) and an outbox table owned by `sales`, under RLS; the worker is a new scheduled job.
- `ledger` gains a holder interface asked at period close (a refinement of the period-close use case, UC-PER-003, and its rule).
- Every reader of sales (list, page, sales book, receivables, the customer's balance) handles the pending state.
- New rules (Draft): the states and their meaning, the period-close refusal, the void order, the rejection handling once the user decides.
- `docs/architecture/arquitectura-tecnica.md` does not describe FEL yet; it gains a paragraph when this ADR is accepted (and the root `CLAUDE.md` "Docs that drift" line follows).
- When a certifier is chosen (a-11): its adapter implements the port, `find` maps to its lookup by reference, contingency is designed, and the Draft parameters are verified.

## Amendments

### Amendment 1 (accepted by the user 2026-11-25, with the build of increment 7b-1)

Three points the design of 7b-1 left "to confirm with the user", decided:

- **(a) The stock of a rejected or voided sale returns on the business date of the rejection or the void**, while its entries are reversed on the sale's own date. The Decision's "reversing its entries and stock on the sale's own date" holds for the entries only: a return dated the sale's date would break BR-INV-009 whenever the product moved at the branch since (BR-INV-013, BR-SAL-013).
- **(b) A period cannot close while a sale dated in it has its cancellation pending** (`ANULACION_PENDIENTE`), as well as while one is pending certification: the reversal after the certifier's cancellation is dated the sale's date, so it must still fit in an open period (BR-PER-005, UC-PER-003 E7).
- **(c) A sale still pending certification cannot be voided until `find` confirms whether a DTE exists**: the void first asks `find`; a DTE found certifies the sale and the void goes on; nothing found, or no answer, refuses the void (`SAL_FEL_PENDING`) and the worker keeps certifying it (BR-SAL-012, UC-SAL-004 A3 and E4). A local void of a sale that may still get a DTE would leave a DTE with no sale behind it.

As built (2026-11-25), within the Decision: the outbox's `last_error` gains `RECORD_FAILED` (the certifier answered but the answer could not be recorded, an unknown outcome like a timeout), and every attempt after an unknown outcome (a timeout, a certifier error, a failed record, or a claim that expired) asks `find` first; only an attempt after `UNREACHABLE` sends again at once. The issue's and the void's row is inserted already claimed by the request, so the worker never races the request's own attempt. A claim is fenced: a holder releases or gives back a row only while the claim it took is still the row's (db-reviewer 2026-11-25), so a holder whose claim expired cannot overwrite the next holder's. After the security review of 7b-1 (2026-11-25, M1) the worker claims one row at a time, right before its attempt, and every call to the certifier is fenced: it is made only while the caller's claim still holds the row with 15 s left, so the adapter must give up a call within 10 s; a holder whose claim was taken or ran out calls nothing. A value from the certifier outside the formats the sale stores is not recorded: an ops alert, and the row stays open as a certifier error. Since 2026-11-25 the void's local checks start with BR-APR-007 (whoever issued the sale cannot ask its void), before `find` and before any other check.

### Amendment 2 (accepted by the user 2026-12-08, with ADR-0023)

ADR-0023 holds the decision; this line points there. "Period close" is narrowed: a sale pending certification or cancellation holds
a person's close of its month only (BR-PER-005, now check 1 of BR-PER-008, `ledger.api.PeriodCloseChecks`, slice 13a). The forced
close of slice 13b does not wait for it: a sale rejected after its month was closed by force is voided by the system in the current
month (BR-SAL-013 as revised in 13b). Until 13b merges nothing closes a month by force, so the holds stand as amendment 1 (b) says.

### Amendment 3 (2026-12-11, slice 23e; status stays Accepted; taken under the standing decision of 2026-12-11, to confirm)

The part of the real certifier that needs neither the contract nor credentials (BR-INT-013):

- **The issuer on the DTE.** `FelDocument` gains `issuer` (NIT, legal name, trade name, fiscal address, DTE email) and `establishment` (code, name, address), null for a sale issued before this amendment or without them. `sales` records both on the sale at its issue (eight nullable columns, all or none of each group, frozen by `sale_guard`'s whole-row compare) and `SaleFelRecorder.document` builds the DTE from the record on every attempt, so a profile changed between two attempts never changes what is sent. The simulated certifier ignores both.
- **A local refusal.** `FelCertifier.real` (default true; the simulated certifier says false). With a real certifier, an issue whose company has no profile or whose branch has no active establishment answers `SAL_FEL_ISSUER_INCOMPLETE` (409, `missing`) before any lock or posting. Nothing changes with the simulated certifier.
- **The switch, off.** `bba.fel.certifier=infile` selects `InfileFelCertifier` in `integrations`, whose construction fails: the application refuses to start while it is selected, in every profile, because a bean that answered at call time would leave every sale pending for ever. Production with the property unset still fails closed (BR-INT-006).
- **Credentials as a reference.** `fel_certifier_setting` (owner `integrations`: `tenant_id`, `provider` `INFILE`, `secret_ref`, `active`) holds a reference to the secret store entry, resolved at call time; credentials are never in the database, a log or the company export (the table is listed as never exported, ADR-0026). The application role reads it only; its endpoint and grants wait for the contract.
- **Still needs the contract:** INFILE's request and answer mapping for `certify`, `cancel` and `find`, its signing step and error codes, the contingency (BR-INT-002) and its SAT report, the verification of the Draft parameters and of the establishment code range, and the test-environment run (a-11, c-57).

### Amendment 4 (2026-12-12, slice 15d; accepted by the user, 2026-12-12, as built; taken first under the standing decision of 2026-12-11)

The credit and debit notes of a sale in the certifier (BR-SAL-038..044):

- **The certifier's document carries a DTE type.** `FelDocument` gains `type` (`FACT`, `NCRE`, `NDEB`) and, for a note, `relatedReference`, the reference of the DTE it corrects. A sale note is certified with its own id as its reference.
- **Commit, then certify.** The authorisation commits the note with its entry and its DTE pending; one attempt is made right after the commit and the certification worker retries (`SaleNoteFel.runDue`, called from `SaleFelWorker.runFor`). The note row is its own queue (`fel_attempts`, `fel_next_attempt_at`, `fel_claimed_until`, `fel_last_error`, which the database guard lets change without a version bump); a note has no `sale_fel_outbox` row.
- **A rejection cancels the note by the system**: its entry is reversed and the balance given back. A cancellation of a certified note is asked inside the transaction and answered after the commit; a refusal by the certifier leaves the note standing with the certifier's code. A pending note holds its month's close (`SalePeriodChecks`, as a pending sale does).
- **A note that returned goods the stock no longer holds.** When the stock returned by the note was sold since, the rejection or the cancellation cannot take it out again: the note ends `ANULADA` with `stock_kept` (the main entry reversed, the balance given back, the returns and the cost entry standing, the quantities still counted), run in a fresh transaction; a void asked by a person is refused first with `STOCK_SOLD`. Provisional (BR-SAL-043, conflict #37).
- **Where it is kept.** Slice 15d's migrations `sal_sale_note`, `sal_sale_note_return`, `sal_sale_note_stock_kept` and `sal_sale_note_refund`; `arquitectura-tecnica.md` section 3.4.2 and 3.6.
