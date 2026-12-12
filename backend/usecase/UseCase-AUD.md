# UseCase-AUD

## Module Overview

The read side of the audit log (ADR-0010): the company's events newest first, filtered, and one event with what it changed. Backend module `audit`; on the web, the area `audit` (screen "Bitácora"). The write side is `AuditWriter`, called by every module in the transaction of its change; nothing here writes.

Written: UC-AUD-001..002 (increment 1, 2026-11-20) and UC-AUD-003, the export of the log (slice 23a, 2026-12-07). Not written yet: the retention period (a-26, ADR-0010): nothing is purged until it is decided.

**Who did it.** An event's actor is the user of the session's company (UseCase-AUTH.md), or the system. `audit` does not depend on `auth`, so it asks for the users' names through an interface of its own `api` package (`ActorDirectory`), which `auth` implements (`backend/CLAUDE.md`, "Needing something from above"). A user deactivated later keeps their name in the log.

## Entities

| Table | Scope | Holds |
|---|---|---|
| `audit_event` | tenant, RLS | One row per event, append-only: time, severity (`INFO`, `WARNING`, `CRITICAL`), actor type and id, action, entity type and id, `before` and `after` (the changed fields), trace id, network address, user agent (ADR-0010). The application role has `INSERT` and `SELECT` only. Owner: `audit` |

## Actors

| Actor | Description |
|---|---|
| Auditor | A user whose profile grants `audit.read` (`ADMIN` and `AUDITOR` in the seeds); the export also needs `audit.export` (`ADMIN` only until slice 23b) |

## Prototype parity

From the inventory of the prototype's winning definitions made on 2026-11-20 by `prototype-scout`, lines confirmed in the file: `VISTAS.bitacora` L2360-2368, `tablaBitacora` L2371-2385, `log` L710-714.

| Prototype (element and line) | Here | Status |
|---|---|---|
| Title "Bitácora", subtitle "Registro inmutable de eventos" (L2360) | UC-AUD-001 | same |
| Severity filter: all, Información, Alerta, Crítico (L2362-2366) | UC-AUD-001 | same (BR-AUD-001); deliberate: one more choice, "Alerta y crítico" |
| Columns Fecha y hora, Usuario, Evento, Descripción, Severidad (L2375-2376) | UC-AUD-001 | same; deliberate: "Evento" is the action's Spanish name and "Descripción" the record it touched, both built by the web from codes (`backend/CLAUDE.md`, "Errors are codes, not text") |
| The severity badge shows the raw code INFO / ALERTA / CRITICO (L2381) | UC-AUD-001 | deliberate: "Información", "Alerta", "Crítico" as status tags |
| Newest first, by insertion (`unshift`, L711) | UC-AUD-001 | same, by the event's time and id; deliberate: oldest first on request |
| "Usuario" is the user's code, or "—" with no session (L713) | UC-AUD-001 | deliberate: the user's name in this company, "Sistema" for the system |
| A row holds date, user, event, description, severity, no id (L711-714) | UC-AUD-002 | deliberate: the columns of ADR-0010 (entity, before and after, address, user agent, trace) |
| No search, no other filter (L2371-2372) | UC-AUD-001 | deliberate: filters by dates, user, action and record |
| No detail of an event | UC-AUD-002 | deliberate: the detail shows what changed |
| Every event rendered at once; the demo trims to 80 (L2486) | UC-AUD-001 | deliberate: pages of 50 by cursor |
| Empty: "Sin eventos", "No hay registros con ese filtro." (L2383) | UC-AUD-001 | same behaviour; deliberate: the design system's empty states, with "Limpiar filtros" when filtered |
| Fecha y hora as the ISO time in UTC, cut to 19 characters (L711) | UC-AUD-001 | deliberate: `DD/MM/YYYY HH:mm:ss` in Guatemala time (root CLAUDE.md, dates) |
| "Descripción" is free text: the period's name, a reopen's motive (L2340, L2354) | UC-AUD-001, UC-AUD-002 | deliberate: the record the event touched, named from its change ("Período 02/2026", "Cuenta 111010103"); the motive and the rest are in the event's detail |
| No export | UC-AUD-003 | deliberate: "Exportar CSV" of the events on screen, for `audit.export` (slice 23a) |

---

## Use Cases by Actor

### Auditor Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUD-001 | List the audit log | `GET /api/v1/audit-events` | `audit.read` | BR-AUD-001, BR-APR-005 |
| UC-AUD-002 | Get an audit event | `GET /api/v1/audit-events/{id}` | `audit.read` | BR-APR-005 |
| UC-AUD-003 | Export the audit log as CSV | `GET /api/v1/audit-events/export` | `audit.export` | BR-AUD-004, BR-AUD-001, BR-APR-005 |

---

## Use Cases

- [UC-AUD-001: List the audit log](AUD/UC-AUD-001.md)

- [UC-AUD-002: Get an audit event](AUD/UC-AUD-002.md)

- [UC-AUD-003: Export the audit log as CSV](AUD/UC-AUD-003.md)

## Implementation Status

| UC | Status |
|---|---|
| UC-AUD-001 | Implemented (backend and web) |
| UC-AUD-002 | Implemented (backend and web) |
| UC-AUD-003 | Implemented (backend and web; slice 23a stage 3, 2026-12-07) |

Built on 2026-11-20: backend in `audit` (`AuditController`, `AuditLogService`; the users' names through `ActorDirectory`, implemented by `auth`), web in the area `audit` (`/bitacora`). Notes: the severity filter offers each severity and "Alerta y crítico" (two at once); the user filter is a list of the company's users for an auditor who may read them, and a click on a user's name in a row for one who may not. The period events now record the period's year and month, and a profile change the profiles' names, so the log names them (parity check of 2026-11-20); events written before keep their old shape.

**Known gaps** (recorded, not fixed; each a choice for the user):

- **A received DTE's and a batch's events name little in the list** (10b fix round, 2026-11-28): `summary` carries only the keys above, so a row's events read "DTE recibido {número}" and a batch's its kind alone; the series, the issuer and the batch's file name are in the event's detail only (UC-AUD-002). Naming them in the list means a key added to `summary` (`UseCase-INT.md`, "Implementation Status", P2).
- **Six record texts of the web read keys `summary` never carries** (found 2026-11-28, pre-existing: each text was written with its record's increment): `cash_deposit` and `cash_deposit_correction` (`session`, `slipReference`), `bank_movement` (`entry`), `bank_statement` and `bank_match` (`bankAccount`) and `card_settlement` (`processor`, `processorReference`, `entry`) in `web/projects/areas/audit/src/log/describe.ts`, so the list shows those records by their kind alone ("Depósito de caja", "Estado de cuenta", "Liquidación de tarjetas"); their detail shows every field. Either `summary` carries those keys or the texts use only the ones it has.

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUD_EXPORT_TOO_LARGE` | 422 | UC-AUD-003 |
| `AUTH_FORBIDDEN` | 403 | UC-AUD-001, UC-AUD-002, UC-AUD-003 |
| `CURSOR_INVALID` | 400 | UC-AUD-001 |
| `PAGE_SIZE_INVALID` | 400 | UC-AUD-001 |
| `QUERY_PARAM_INVALID` | 400 | UC-AUD-001, UC-AUD-003 |
| `RESOURCE_NOT_FOUND` | 404 | UC-AUD-002 |
| `SORT_FIELD_INVALID` | 400 | UC-AUD-001, UC-AUD-003 |

## Permissions Summary

| Code | Use cases |
|---|---|
| `audit.export` | UC-AUD-003 |
| `audit.read` | UC-AUD-001, UC-AUD-002 |

This module writes one audit action of its own: `audit.export` (UC-AUD-003, WARNING, BR-AUD-004). Reading the log is not logged.
