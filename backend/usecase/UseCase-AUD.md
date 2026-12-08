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

### UC-AUD-001: List the audit log

**Goal:** The auditor reads what happened in the company, newest first, and narrows it down.

**Description:** Lists the company's audit events by time, newest first, a page at a time by cursor (the log only grows). Filters: severity, a range of dates, the user who did it, the action, and the record it touched.

| Field | Value |
|---|---|
| Primary Actor | Auditor |
| Trigger | Opens "Bitácora" |

**Preconditions:** Permission `audit.read`.

**Postconditions (Success):** none; a read. Reading the log is not itself logged.

**Rules:** BR-AUD-001, BR-APR-005

**Prototype:** `VISTAS.bitacora` L2360, `tablaBitacora` L2371. Differences: "Prototype parity" above.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Auditor | Opens "Bitácora" |
| 2 | Web | Sends `GET /api/v1/audit-events` with the filters in the address bar |
| 3 | System | Validates the parameters and reads the company's events under RLS, newest first (time, then id, both descending), one more than the page |
| 4 | System | Asks `ActorDirectory` for the names of the users among the actors |
| 5 | System | Answers `200` with the items, `hasNext` and `nextCursor` |
| 6 | Web | Shows a table: Fecha y hora (`DD/MM/YYYY HH:mm:ss`, Guatemala time), Usuario, Evento, Descripción, Severidad (tags "Información", "Alerta", "Crítico"); "Cargar más" asks for the next page |

#### Error Flows

**E1: Bad parameter or cursor** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `CURSOR_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter or a value that does not parse (a severity outside the three, `dateTo` before `dateFrom`, a range over 366 days): `400` with `params.param`. A cursor of another sort or other filters: `400 CURSOR_INVALID` |

**E2: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `audit.read` |
| 2 | Web | No "Bitácora" in the menu without `audit.read` |

#### Alternative Flows

**A1: Filter** (at Step 2) (BR-AUD-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Auditor | Picks a severity, a date range, a user (the picker lists the company's users when the auditor also holds `user.read`; otherwise the auditor clicks a user's name in a row), an action, or opens an event and chooses "Ver historial del registro" to see that record's history |
| 2 | System | Lists only matching events; with none, the web says no event matches and offers to clear the filters |

**A2: Oldest first** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Auditor | Sorts "Fecha y hora" ascending: `sort=occurredAt` |

#### API Endpoint

`GET /api/v1/audit-events`: cursor mode, `size` default 50.

**Query parameters:** `sort` (default `-occurredAt`; whitelist `occurredAt`, either direction; the id is always the last key, in the same direction); `severity` (`INFO`, `WARNING`, `CRITICAL`, repeatable); `dateFrom`, `dateTo` (`YYYY-MM-DD`, inclusive, days in `America/Guatemala`, at most 366 days apart); `actorId` (UUID); `action` (repeatable, at most 20, each a code such as `period.close`); `entityType` and `entityId` (the record; `entityId` needs `entityType`); `cursor`, `size`.

**Sample Response** `200`

```json
{
  "items": [
    {
      "id": "0193c2b0-0000-7000-8000-000000000301",
      "occurredAt": "2026-11-20T16:02:11.482Z",
      "severity": "CRITICAL",
      "action": "period.close",
      "entityType": "accounting_period",
      "entityId": "0193c2b0-0000-7000-8000-000000000401",
      "actor": { "type": "USER", "id": "0193c1a0-0000-7000-8000-000000000200", "name": "María Pérez" },
      "summary": { "year": 2026, "month": 10 }
    }
  ],
  "page": { "size": 50, "hasNext": true, "nextCursor": "eyJ0IjoiMjAyNi0xMS0yMFQxNjowMjoxMS40ODJaIiwiaWQiOiIwMTkzYzJiMCJ9" }
}
```

`actor.name` is null for the system. `summary` holds at most the keys `code`, `number`, `name`, `year`, `month`, `email` and `role` (a system account's, UC-COA-007) of the event's `after` (or `before` when there is no `after`), the values the web needs to name the record ("Período 10/2026"); everything else is in UC-AUD-002.

**Counts:** none (`hasNext`): the log is unbounded and the filters are free.

**Indexes:** newest first with no filter, a severity other than `INFO`, one user, one record and an action are each served by an index starting with `tenant_id` and ending with the time and the id (migration V20261120160000). Measured at three years of a busy company (600 000 events, 0.5% `WARNING`, 0.05% `CRITICAL`, next to 20 small companies; `AuditIndexPlanTest`, run by `scripts/verify.sh --full`), warm, a page of 51: no filter 0.026 ms, `severity=CRITICAL` 0.118 ms, one user 0.031 ms, one record 0.035 ms, a rare action (36 period closes) 0.031 ms. Without the action index that last one walked the time index in 59.7 ms, so it was added. The same test asserts the pages after the first and the combinations (db review of 2026-11-20); the plans, warm, a page of 51:

| Query | Index | Rows read | Time |
|---|---|---|---|
| No filter, page 1 | `audit_event_tenant_occurred_idx` | 51 | 0.03 ms |
| Page 2 newest first; oldest first (keyset in `Index Cond`) | `audit_event_tenant_occurred_idx`, forward and backward | 51 | 0.03 ms |
| `severity=CRITICAL` | `audit_event_tenant_notable_idx` (partial) | 51 + 396 filtered | 1.3 ms |
| One user; page 2 | `audit_event_tenant_actor_idx` (partial) | 51 | 0.04 ms |
| One record | `audit_event_tenant_entity_idx` | its events | 0.03 ms |
| One rare action; two rare; two common | `audit_event_tenant_action_idx` | 51 or fewer | 0.02 to 0.04 ms |
| A record type alone | `audit_event_tenant_entity_idx` | 51 | 0.03 ms |
| A user and a common action they never did (nothing found) | `audit_event_tenant_actor_idx`, the action as a filter | 15 000 (all of the user's) | 2.9 ms |
| A user and `CRITICAL` | `audit_event_tenant_notable_idx`, the user as a filter | the company's rare events | 0.8 ms |
| A month and a user, an action or `CRITICAL` | the filter's index, the month in `Index Cond` | 51 or fewer | 0.01 to 0.04 ms |

The costliest shape is a filter that matches nothing behind a large index: it reads every entry of that user. 15 000 events a user in three years is the volume measured; a user with ten times that would read ten times as much. A date range bounds it. Not measured: the cost the four new indexes add to every audit insert (estimated at tens of microseconds by the review).

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `CURSOR_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUD-001-01 | Read the log on screen | The administrator closed a period and asked its reopening, the finance manager approved it (slice 13a) | Open "Bitácora", pick "Crítico" | The three period events, newest first: the approval with the finance manager's name, the request and the close with the administrator's, and "Crítico" | The filter is in the address bar; clearing it shows the other events | e2e |
| TC-AUD-001-02 | Default order and a tie | Events at three times, two of them at the same instant | `GET /audit-events` | `200` | Time descending, then id descending; `actor.name` of each user; null for the system | api |
| TC-AUD-001-03 | Pages by cursor | 120 events | `size=50` three times following `nextCursor` | 50, 50, 20 | No event repeated or skipped; `hasNext` false on the last; a cursor sent with another filter gives `400 CURSOR_INVALID` | api |
| TC-AUD-001-04 | Filters | Events of two users, three severities, several actions and records | Each filter alone, `severity=WARNING&severity=CRITICAL`, and two combined | Only the matching events | `dateFrom`/`dateTo` cut at midnight in Guatemala, not UTC | api |
| TC-AUD-001-05 | Bad parameters | none | `severity=ALERTA`; `dateTo` before `dateFrom`; a 400-day range; `entityId` without `entityType`; `sort=action`; `size=500`; an unknown parameter | `400` each | `QUERY_PARAM_INVALID` with `params.param`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID` | api |
| TC-AUD-001-06 | Tenant isolation | Events in A and B | `GET /audit-events` as A's auditor, also with `actorId` of B's user | Only A's events; with B's user, none | | api |
| TC-AUD-001-07 | Oldest first | Events at three times | `sort=occurredAt` | `200` | Time ascending, then id ascending; paging by cursor works the same way | api |
| TC-AUD-001-08 | No permission | User without `audit.read` | `GET /audit-events` | `403 AUTH_FORBIDDEN` | `params.permission` is `audit.read` | api |
| TC-AUD-001-09 | The summary holds only named keys | An event whose `after` has `code`, `name` and other keys | `GET /audit-events` | `200` | `summary` has `code` and `name` only | api |

### UC-AUD-002: Get an audit event

**Goal:** The auditor sees exactly what one event changed.

**Description:** Returns one event with its `before` and `after`, the network address, the user agent and the trace id. The web shows the changed fields side by side.

| Field | Value |
|---|---|
| Primary Actor | Auditor |
| Trigger | Clicks a row of "Bitácora" |

**Preconditions:** Permission `audit.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005

**Prototype:** none (the prototype has no detail of an event).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Auditor | Clicks a row |
| 2 | Web | Sends `GET /api/v1/audit-events/{id}` |
| 3 | System | Reads the event under RLS and the actor's name |
| 4 | System | Answers `200` with the event |
| 5 | Web | Opens a dialog: time, user, event, severity, record, then a table "Campo, Antes, Después" with one row per key of `before` or `after` (a key with the same value on both sides, such as the code an event carries to name its record, is not a change and gets no row), then the address, the user agent and the trace id; "Ver historial del registro" closes it and filters the log by that record |

#### Error Flows

**E1: Unknown id or another company's** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`, the same for another company's event and an id that does not exist |

**E2: No permission** (at Step 3) [api] `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `audit.read` |

#### Alternative Flows

**A1: An event with no before or after** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Says the event records no changed fields (a sign-in, say) |

#### API Endpoint

`GET /api/v1/audit-events/{id}`.

**Sample Response** `200`

```json
{
  "id": "0193c2b0-0000-7000-8000-000000000302",
  "occurredAt": "2026-11-20T16:05:40.001Z",
  "severity": "INFO",
  "action": "user.update",
  "entityType": "app_user",
  "entityId": "0193c1a0-0000-7000-8000-000000000201",
  "actor": { "type": "USER", "id": "0193c1a0-0000-7000-8000-000000000200", "name": "María Pérez" },
  "summary": {},
  "before": { "profileId": "0193c1a0-0000-7000-8000-000000000101" },
  "after": { "profileId": "0193c1a0-0000-7000-8000-000000000102" },
  "ip": "203.0.113.7",
  "userAgent": "Mozilla/5.0",
  "traceId": "6a1f0c2b9e7d4f10"
}
```

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUD-002-01 | See what changed | The administrator changed a user's profile | Open "Bitácora", click the `user.update` row | The panel shows "Perfil" with the old and the new value | | e2e |
| TC-AUD-002-02 | Read an event | An event with `before`, `after`, address and user agent | `GET /audit-events/{id}` | `200` | Every field of the sample | api |
| TC-AUD-002-03 | Tenant isolation, no permission | An event of tenant B | As A's auditor; a random id; a user without `audit.read` | `404` twice with the same body; `403 AUTH_FORBIDDEN` | | api |

### UC-AUD-003: Export the audit log as CSV

**Goal:** The auditor takes the events of a period out of the system, with what each one changed, for an outside review.

**Description:** Writes the events the filters of UC-AUD-001 match, in its order, as one CSV file for a range of at most 366 days, at most 50 000 events. The export is itself logged (BR-AUD-004).

| Field | Value |
|---|---|
| Primary Actor | Auditor |
| Trigger | Clicks "Exportar CSV" on "Bitácora" |

**Preconditions:** Permission `audit.export` (`ADMIN` in the seeds until slice 23b).

**Postconditions (Success):** A file is downloaded; an `audit_event` `audit.export` of severity WARNING (entity type `audit_log`, no id) holds the filters, the sort, the format and the number of events.

**Rules:** BR-AUD-004, BR-AUD-001, BR-APR-005

**Prototype:** none (the prototype exports no log).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Auditor | On "Bitácora", with a range of dates chosen, clicks "Exportar CSV" |
| 2 | Web | Downloads `GET /api/v1/audit-events/export` with the filters and the sort on screen |
| 3 | System | Validates the parameters as UC-AUD-001 does, both dates required |
| 4 | System | In one REPEATABLE READ transaction: reads the matching events under RLS, at most 50 000 and one more to know; asks `ActorDirectory` for the users' names; inserts the `audit_event` `audit.export` |
| 5 | System | Answers `200`, `text/csv`, `bitacora-{dateFrom}-{dateTo}.csv`: UTF-8 with a byte order mark, comma-separated, CRLF, every text cell quoted (as the books' files, UseCase-FIN.md, "Common to every report"). Columns: Fecha y hora (Guatemala, `YYYY-MM-DD HH:mm:ss`), Usuario (the user's name in the company, "Sistema" for the system), Acción (the code, `period.close`), Tipo de registro (the code), Id del registro, Severidad ("Información", "Alerta", "Crítico"), Antes and Después (the changed fields as compact JSON), Dirección IP, Navegador, Traza |

#### Error Flows

**E1: Bad parameter** (at Step 3) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID` (BR-AUD-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-AUD-001 E1, and also a missing `dateFrom` or `dateTo`, or `cursor` or `size` (the file has no pages): `400` with `params.param`; nothing is logged |
| 2 | Web | Checks before asking: without both dates, or with more than 366 days between them, it says so ("Elija Desde y Hasta para exportar.") and sends nothing; a refusal of the server shows its code's text |

**E2: Too many events** (at Step 4) `AUD_EXPORT_TOO_LARGE` (BR-AUD-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | More than 50 000 events match: `422` with `params.max`; nothing is logged, since nothing left |
| 2 | Web | Asks the user to shorten the range or filter more |

**E3: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `audit.export` |
| 2 | Web | No "Exportar CSV" without `audit.export` (an auditor with `audit.read` only reads the log) |

#### Alternative Flows

**A1: No event matches** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The file holds the header row only; the export is logged with 0 events |

#### API Endpoint

`GET /api/v1/audit-events/export`: `text/csv`.

**Query parameters:** those of UC-AUD-001 without `cursor` and `size`; `dateFrom` and `dateTo` required, at most 366 days apart.

**Sample Response** `200` (`Content-Disposition: attachment; filename="bitacora-2026-06-01-2026-06-30.csv"`; shown without the byte order mark)

```
"Fecha y hora (Guatemala)","Usuario","Acción","Tipo de registro","Id del registro","Severidad","Antes","Después","Dirección IP","Navegador","Traza"
"2026-06-15 12:00:00","María Pérez","account.update","account","0193c2b0-0000-7000-8000-000000000401","Información","{""name"":""Caja""}","{""name"":""Caja general""}","203.0.113.7","Mozilla/5.0","6a1f0c2b9e7d4f10"
```

**Counts:** none: the file is bounded by reading one row more than its limit.

**Indexes:** the list's (UC-AUD-001): a 366-day range with no other filter walks `audit_event_tenant_occurred_idx` for at most 50 001 rows. Measured by `AuditIndexPlanTest` (`-PvolumeTests`, `verify.sh --full`; not in the default gate): a year of the busy company (600 000 events over three years) read to the bound walks `audit_event_tenant_occurred_idx` with no sort, 9.1 ms (2026-12-07, budget 1 000 ms); the file's writing is not measured.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUD_EXPORT_TOO_LARGE` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUD-003-01 | Export on screen | The administrator on "Bitácora" | Choose a range of dates, "Exportar CSV" | A file `bitacora-….csv` downloads | The auditor (`audit.read` only) sees no "Exportar CSV" | e2e |
| TC-AUD-003-02 | The file | Events of a user and of the system, one with before, after, address, user agent and trace; one at 03:00 UTC on the first of the next month | `GET /audit-events/export` with June | `200` `text/csv` with the file name | The byte order mark; the header row; newest first; Guatemala time (the 03:00 UTC event is 30 June at 21:00); "Sistema"; compact JSON; the event of 1 July in Guatemala left out; `sort=occurredAt` oldest first | api |
| TC-AUD-003-03 | Filters and tenant isolation | Events of two companies | Severity, record | Only the matching events of the caller's company | | api |
| TC-AUD-003-04 | The export's event | As TC-AUD-003-02 | The export | One `audit.export` event | WARNING; the exporter; the dates, the action filter, `csv` and the number of events | api |
| TC-AUD-003-05 | Too many events | 50 001 matching events | The export | `422 AUD_EXPORT_TOO_LARGE` | `params.max` 50 000; no `audit.export` event | api |
| TC-AUD-003-06 | Bad parameters | none | No `dateFrom`; no `dateTo`; 366 days apart and one more; `cursor`; `size`; `severity=ALERTA`; `sort=action` | `400` each | `QUERY_PARAM_INVALID` with `params.param`; `SORT_FIELD_INVALID`; no event | api |
| TC-AUD-003-07 | No permission | A user with `audit.read` only | The export | `403 AUTH_FORBIDDEN` | `params.permission` is `audit.export` | api |

---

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
