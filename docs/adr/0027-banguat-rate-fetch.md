# ADR-0027: The fetch of Banguat's day rate

- **Status:** Accepted (the user, 2026-12-12, as built)
- **Date:** 2026-12-12
- **Deciders:** Mauricio Flores (the choices below were the recommended options taken under the standing decision of 2026-12-11; accepted by the user on 2026-12-12, as built)

## Context

Slice 16a stores the day's exchange rate of the US dollar, typed by a person with its source (BR-INT-003, UC-INT-010). Its list left "the automatic fetch from Banguat (an outbound call, a port with a simulated provider as ADR-0018's certifier)" to slice 16e and asked for an ADR. This is the first outbound call the system makes on its own initiative that is not a certifier of a document: no person is waiting for it, it must never block anything, and a typed rate stays possible whatever it does (a foreign invoice or a DUCA needs a rate of its date, BR-INT-014).

Forces:
- Banguat publishes the reference rate of the day through a public SOAP web service (`TipoCambio.asmx`, operation `TipoCambioDia`: `fecha` as `dd/MM/yyyy`, `referencia` with five places). It states that the web service is not its official publication: the official rate is the one on its home page.
- The rate is the same for every company, and a company's rows are under RLS (ADR-0004): one platform-level fetch, one write per company.
- The local and e2e stacks, and the tests, must make no network call.
- `ledger` owns the table and `ledger.api.ExchangeRates` (backend/CLAUDE.md, "Modules"); the client can live there with no new module edge (`auth.api.TenantDirectory` lists the companies, as the period passes do).

## Options considered

1. **A person types it only** (slice 16a as is). No risk, but a company that forgets has no rate, and its foreign invoices wait.
2. **A fetch per company**, each company's job calling Banguat. N calls for one figure, and a company with no users never gets one.
3. **One platform-level pass**: fetch once, write the rate to each company in the company's own transaction. One call, one failure to handle.
4. **A queue and a worker** (ADR-0026's jobs). The job table is for work a person asked for; this is a schedule, as the periods' nightly pass is.

## Decision

Option 3.

- **A port** `ledger.fx.BanguatRates` (`today(): BanguatRate?`, internal). The HTTP implementation `HttpBanguatRates` reads Banguat's SOAP reply with doctype declarations and external entities refused, a 5 s connect and a 10 s request timeout, no redirect; any failure answers `null`. It is a bean only when `bba.fx.banguat.enabled` is `true`. Tests use a stub of the port and never the network (`BanguatRateJobTest`).
- **The job** `BanguatRateJob`: 07:00 and 15:00 America/Guatemala (the second run covers a morning Banguat did not answer) and once when the application is ready, under a session advisory lock (one instance runs it). It fetches once, accepts the reply only when it reads as a rate (above 0, below 1 000, at most 6 places, dated today in Guatemala or up to 7 days before, never later), then for every company `TenantDirectory.tenantsWithUsers()` lists stores it in the company's own transaction as `BANGUAT` with no note, `created_by` null, audited as the system actor. A company that fails is logged and the others still store it. A fetch that fails writes nothing; the next run tries again.
- **A date that ever had a rate is left alone**, typed, fetched, or voided: a typed `MANUAL` rate stays, and a person's void of a fetched rate (UC-INT-018, which the system author never bars) is not undone by the 15:00 run. A void leaves the company to type its own rate of the date.
- **Configuration:** `bba.fx.banguat.enabled`, on in the shared `application.yml`, off in `application-dev.yml` (the local and e2e stacks, and the AWS demo, which runs that profile) and in `application-test.yml`. Same pattern as `bba.periods.jobs.enabled` (ADR-0023).
- **No new table, no new endpoint, no new permission.** The fetched rate is an `exchange_rate` row like a typed one.

## Consequences

- Banguat's statement that the web service is not official is **recorded, not resolved**: the rate is stored as `BANGUAT` and flagged to the accountant (is the service's figure enough for the books, or must a person type the home page's?). BR-INT-015 is Draft for that reason. A person who disagrees voids the rate (another person than the system, which any user is) and types theirs.
- The company's foreign documents take the stored rate as they did before; nothing about conversion changes.
- A company with no user is never given a rate. A company created after the day's run gets its first rate at the next run (or types it).
- **Not measured:** Banguat's availability and the service's real reply (the parse is proven on a recorded shape of the documented reply, not on a live call; no network call is made in tests). Verify once against the live service before relying on it.
- Egress: the production host needs outbound HTTPS to `www.banguat.gob.gt`. A firewall that blocks it makes every run log a warning and write nothing, which is the same as option 1.
- Documents to update when accepted: `docs/architecture/arquitectura-tecnica.md` (section 3.4, the outbound call and the schedule), `backend/CLAUDE.md` ("Modules": `ledger.fx` job, the port, the lock `0x4242_0E16`), root `CLAUDE.md` (the phase line).
- Not built: a second source, a retry within the run, a holiday calendar (a non-business day returns the last published rate, dated that day or earlier; the 7-day window and BR-INT-003's fallback cover it).
