# ADR-0018: Certifying sales documents (FEL)

- **Status:** Accepted (2026-11-24, with the rejection handled by the system)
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
