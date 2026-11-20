# ADR-0014: Outgoing email

- **Status:** Accepted (2026-11-20: Amazon SES for production, "go with recommendation")
- **Date:** 2026-11-20
- **Deciders:** Mauricio Flores

## Context

Increment 1 of the roadmap (2026-11-20) needs the first email the system sends: the invitation that lets a new user set a first password, and the reset link a person asks for (BR-AUTH-006, amended by the roadmap's approval so that no administrator ever sets a password). Later modules will send more (approvals waiting, FEL documents to customers, payroll slips), so the mechanism is shared, not built for one use case.

Forces:

- **The stack is AWS** (`docs/architecture/arquitectura-tecnica.md`, section 2) and nothing there sends email yet; the document does not mention it.
- **The backend sends codes, never text** (`backend/CLAUDE.md`, "Errors are codes, not text"), with one open point: "documents and messages the server itself produces for people (emails, FEL/PDF printouts, exports) need a locale. Decide per use case; until then they are Spanish." The CSV exports already set the precedent: the server writes Spanish text for a document a person keeps.
- **A link in an email is a credential.** Whoever holds an invitation or reset link can set the password of that person, who may be a user of several companies (BR-AUTH-005).
- **An email must not leave for a change that rolled back,** and a mail server that is down for a minute must not fail the invitation itself.
- **Some emails have no company.** A person asks for a reset link with no session and no tenant, and may be a user of several companies (BR-AUTH-005). Under forced RLS nothing can be written without a tenant bound (ADR-0004), and `platform` cannot list the tenants (`auth` owns them). The identity data that must work before a tenant is known already lives outside RLS, reached only through definer functions (ADR-0004, amended).
- **A public endpoint that sends email** can be used to flood someone's inbox and to spend the sender's reputation.
- **Development and tests must not send real email**, and the e2e specs must be able to read the message to follow its link.
- The prototype sends no email (prototype inventory of 2026-11-20).

## Options considered

1. **Amazon SES, reached over SMTP, with a transactional outbox.** The change and the message are written in one transaction; a sender in `platform` delivers queued messages after commit and retries. SMTP is the same protocol for production (SES's SMTP endpoint) and for development (a mail catcher), so there is one code path. Cost: an outbox table and a sender job; SES needs the sending domain verified (SPF, DKIM, DMARC) and the account taken out of the SES sandbox before production.
2. **SES through its HTTP API (AWS SDK) instead of SMTP.** Richer answers (message ids, quotas) and no SMTP credentials. Cost: a second path for development (the catcher speaks SMTP), or SES emulation locally.
3. **A third-party transactional provider** (Postmark, SendGrid, Mailgun). Good deliverability tooling. Cost: another vendor and contract, personal data (emails, names) leaving AWS, its own credentials to keep.
4. **Send directly in the request, without an outbox.** Simplest. Cost: an email can leave for a transaction that then rolls back, and a provider outage fails the user's action.

## Decision

Option 1, with these rules:

- **Delivery:** Spring's mail sender over SMTP. Production: Amazon SES's SMTP endpoint in the AWS region of the deployment, with credentials from the secret store; the sending domain and the `From` address are chosen before the first production release (open: which domain). Development: **Mailpit** in `docker-compose.yml` (SMTP on 1025, web UI and API on 8025); e2e specs read the message through Mailpit's API. Tests use the same catcher or a test double; nothing in development reaches a real inbox.
- **Outbox:** `outgoing_email`, owned by `platform`, is platform-level: outside RLS, with no privilege for `bba_app`, reached only through three definer functions in the manner of `db/CLAUDE.md` (enqueue one message; claim a batch of pending ones; mark one sent or failed). A message is enqueued in the transaction of the change that caused it, with the tenant it belongs to when it has one (an invitation) and none when it does not (a reset). A scheduled sender in `platform` (one instance at a time, `FOR UPDATE SKIP LOCKED` inside the claim function) delivers after commit, retries with back-off up to a limit and leaves failures for an operator; it needs no tenant, so it never lists tenants. Once a message is sent its body is cleared (the link in it is a credential), keeping the recipient, the template and the times; the nightly housekeeping purges the rows after 30 days.
- **Text:** an email is a document the server produces for a person, like a CSV, so its text lives in the backend: one template per message and language in the resources of the module that sends it (`auth` for the invitation and the reset), Spanish (`es-GT`) only for now, plain text and simple HTML, values escaped by the renderer. `platform` provides the renderer and the sender; no feature text lives in `platform`.
- **Links:** a link carries a random token of at least 128 bits; only its hash is stored, by the module that owns it (`auth`); it is used once and expires (the lifetimes are business rules, BR-AUTH-007: 72 hours for an invitation, 60 minutes for a reset). The base URL of the web application is configuration.
- **No enumeration:** asking for a reset answers the same whether or not the email is registered (BR-AUTH-004); the email is sent only when it is. Inviting an email that is already registered gives the administrator the same answer as inviting a new one.
- **Limits:** a reset request is limited per network address, with a count of its own (sign-in's lock, BR-AUTH-003, is not touched), and per person: past a few links in an hour, a new request sends nothing. The figures are business rules (BR-AUTH-008).

## Consequences

- New: `outgoing_email` and its sender in `platform`, a Mailpit service in `docker-compose.yml`, mail settings in `application.yml` per profile, a housekeeping step, Mailpit helpers in `web/e2e/support/`.
- Delivery is at least once: a sender that dies between the mail server's answer and its mark leaves the message to be sent again when its claim runs out. A claim is fenced by its attempt number, so a sender whose claim was lost cannot undo another's (db review of 2026-11-20).
- The application role can claim messages, so a compromised application could read the links still waiting. A database role of its own for the sender is the later hardening; recorded, not built.
- `backend/CLAUDE.md`, "Errors are codes, not text": the open point on server-produced documents gets its answer for email (link this ADR).
- `docs/architecture/arquitectura-tecnica.md`, revision 1.6 in the same change as the implementation (done 2026-11-20, §3.4.1 and §3.4): a short section on outgoing email (SES, the platform-level outbox, no real email outside production), and the sentence of section 3.4 that says a password changes only by a link the person asks for or from inside the application gains the invitation link (BR-AUTH-006 as amended).
- Before production: verify the sending domain in SES (SPF, DKIM, DMARC), leave the SES sandbox, and decide how bounces and complaints are handled (SES notifications); added to the go-live list.
- BR-AUTH gains the link lifetimes and the one-time use; BR-AUTH-006 records the invitation link as the third way (approved with the roadmap on 2026-11-20).
