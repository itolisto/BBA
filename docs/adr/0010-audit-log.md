# ADR-0010: Audit log

- **Status:** Accepted (2026-11-11)
- **Date:** 2026-11-04
- **Deciders:** Mauricio Flores

## Context
The product is an accounting system with segregation of duties (BR-APR-002) and a prototype `Bitácora`. The architecture doc and ADR-0004 already require audit entries to carry the tenant and platform staff access to be audited, but no convention says what is logged, where, or how it is protected. Every write path depends on it, so it must be fixed before the first use case is implemented.

## Options considered
1. Application log lines only: cheap, but not queryable per tenant, easy to lose, and not tamper-evident.
2. An append-only `audit_event` table written in the same transaction as the change: queryable, consistent with the data, protected by grants.
3. Database triggers capturing every row change: nothing escapes, but there is no business context (actor intent, action code, trace) and noisy diffs.

## Decision
Option 2.

- Table `audit_event`, tenant-scoped and under RLS (ADR-0004): `id` (UUIDv7), `tenant_id`, `occurred_at`, actor (`actor_type` user, system or platform staff; `actor_id`), `action` (code, for example `journal.post`), `entity_type`, `entity_id`, `before` and `after` (JSON diff of the changed fields), `trace_id`, `ip`, `user_agent`.
- Written in the same transaction as the change it records; if the audit insert fails, the change fails.
- The application role has `INSERT` and `SELECT` only: no `UPDATE`, no `DELETE`.
- Audited: every write and state transition, authentication events, permission and profile changes, exports, and every platform-staff read of tenant data.
- Never recorded: passwords, tokens, or whole sensitive documents. The diff keeps field names and ids, not secrets.
- The audit log is listed by the cursor mode of `API_CONVENTIONS.md` section 5.

**Open:** retention. It should follow the legal conservation period for accounting records in Guatemala. The candidates found on 2026-11-09 (4-year prescription, records kept until prescription, 5 years for documents) are listed in `docs/domain/guatemala.md`, "Record retention", but they rest on a 2022 copy of the Código Tributario and an unofficial copy of the Código de Comercio, so the accountant has to decide the period.

**Amended 2026-11-11.** The table is created with the first slice, because the retention period does not change its shape. The period is decided before the first production release; until then nothing purges `audit_event`.

**Amended 2026-11-18 (user decision).** Each event has a `severity`: `INFO` (the default), `WARNING` or `CRITICAL` (the prototype's ALERTA and CRITICO, BR-AUD-002), set by the code that writes the event, in its own column so the audit viewer (UC-AUD) can filter by it. It replaces the interim `after.severity` of UC-PER-003 and UC-PER-004. No index on it until UC-AUD names a query that needs one.

## Consequences
- `backend/CLAUDE.md` and `db/CLAUDE.md` get the coding rule and link here.
- The `UC-AUD` module is the read side of this table; its permission is `audit.read` (`backend/PERMISSIONS.md`).
- Platform staff access to tenants must use the `platform staff` actor type; its design stays with `UC-AUTH` (ADR-0004).
- Glossary: `Bitácora` maps to `auditLog` (the table is `audit_event`).
