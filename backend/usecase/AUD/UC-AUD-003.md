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
