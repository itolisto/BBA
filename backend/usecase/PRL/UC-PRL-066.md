### UC-PRL-066: Payroll's event log (its audit events)

**Goal:** Human resources, the accountant and the auditors see who did what in payroll, from the audit log, without holding the general permission to read it.

**Description:** T-PRL P4 (N-43; built 2026-12-15). The `audit_event` rows (ADR-0010) whose entity type is one payroll writes: `payroll_settings`, `payroll_employee`, `payroll_period`, `payroll_novelty`, `payroll_run`, `payroll_payment`, `payroll_contribution`, `payroll_pay_change`, `payroll_file_change` (V338 HR-3), `payroll_loan`, `payroll_staff_document`, `payroll_benefit_opening` and `payroll_benefit_application` (the part of each audit action before the dot; the build keeps the list in one constant and a test fails when payroll writes an entity type that is not in it). Each event shows its time, severity, action, entity, the actor's name and a `summary` of the same keys as UC-AUD-001 (a code, a number, a name, a year and month): **no amount and no salary**, which are in the event's `before` and `after` that only UC-AUD-002 shows to a holder of `audit.read`. **`audit.api` offers no filtered read today:** the build adds one (a read of `audit_event` by entity types, dates, actor and action, cursor-paged and sorted by time, for a module that reads its own events) and `payroll` calls it. `audit` stays the owner of the table and of the read; the permission check is payroll's (`payroll.read`), so the read does not ask for `audit.read`, and the interface accepts only the entity types the caller names.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | "Partidas contables y bitácora de nómina" in "Reportes de nómina" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-015

**Prototype:** V270's payroll log (N-43). The "partidas contables" link of the same menu entry is a filter of the journal's list (UC-JRN) by origin `PAYROLL`, a web link and no endpoint of this module.

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)): `PayrollEventLog` over `audit.api.AuditEvents` (`JdbcAuditEvents` in `audit`; TC-PRL-066-01 to -04 in `PayrollContributionApiTest`, -05 in `PayrollEventTypesTest`, tests written, run green by `scripts/verify.sh` on 2026-12-18 (releases 0.231.9 and 0.231.10)).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/reports/events` with the filters |
| 2 | System | Reads `audit_event` of the payroll entity types, newest first, through `audit.api` |
| 3 | System | `200` with the page |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: A bad filter, sort, page or cursor** (at Step 1) `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`, `CURSOR_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A severity, date, id or entity type that is not one; a range of more than 366 days; `entityId` with no `entityType`; more than 20 actions (`QUERY_PARAM_INVALID`, `params.param`); a sort field outside `occurredAt` (`SORT_FIELD_INVALID`); `size` above 200 (`PAGE_SIZE_INVALID`); a cursor of another sort or filters (`CURSOR_INVALID`): `400` |

#### API Endpoint

`GET /api/v1/payroll/reports/events`: synchronous; cursor mode (the log is unbounded), `size` default 50; filters `dateFrom`, `dateTo` (inclusive, days in `America/Guatemala`, at most 366 days apart), `entityType` (repeatable, from the list above), `entityId` (needs one `entityType`), `action` (repeatable, at most 20), `actorId`, `severity` (repeatable); default sort `-occurredAt`, sortable `occurredAt` in either direction, the id the last key in the same direction.

```json
{ "items": [ { "id": "0193…", "occurredAt": "2027-03-03T15:02:11Z", "severity": "INFO", "action": "payroll_benefit_application.pay",
               "entityType": "payroll_benefit_application", "entityId": "0193…",
               "actor": { "type": "USER", "id": "0193…", "name": "Tesorería" }, "summary": { "number": "EG-2027-000012" } } ],
  "page": { "size": 50, "hasNext": false, "nextCursor": null } }
```

**Counts:** none (`hasNext`), as UC-AUD-001: the log is unbounded and the filters are free. Index: `audit_event_tenant_entity_idx` serves one entity type with its id; a read of several entity types in time order is not served by it, so the build measures it (`ReportPlanTest`) and, if it needs one, adds `audit_event (tenant_id, entity_type, occurred_at DESC, id DESC)` with the db-reviewer.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `CURSOR_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-066-01 | Payroll's events only | A run's close, an opening, a salary change, a journal entry and a customer's change in the log | GET | `200` | Only the payroll entity types' events, newest first, the tie broken by `id`; the `summary` holds no amount | api |
| TC-PRL-066-02 | Filters | Events of several types, actors and days | `entityType`; `entityType` and `entityId`; `action`; `actorId`; `dateFrom`, `dateTo`; `severity=WARNING` | `200` | Each narrows; a void's event is `WARNING` | api |
| TC-PRL-066-03 | Cursor paging | 120 events | `size=50` three times by `nextCursor` | `200` | No event repeated or skipped; a cursor of another sort answers `CURSOR_INVALID` | api |
| TC-PRL-066-04 | Refusals | `entityId` alone; `entityType=journal_entry`; a 400-day range; `sort=action`; `size=500`; no `payroll.read` (an `audit.read` holder alone); another tenant | GET each | `400` five times, `403` | `QUERY_PARAM_INVALID` with `params.param`; `SORT_FIELD_INVALID`; `PAGE_SIZE_INVALID`; `params.permission` `payroll.read`; none of the other tenant's | api |
| TC-PRL-066-05 | The entity types are complete | The payroll module's tests | Run every payroll write | | Each `audit_event.entity_type` payroll wrote is in the constant | api |
| TC-PRL-066-06 | On screen | Human resources | "Reportes de nómina", the log | The events with their actors | | e2e |

---
