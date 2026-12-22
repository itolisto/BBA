# UseCase-NUM

## Module Overview

The number series of a tenant: one counter per type and year gives each document or code its number `TIPO-YYYY-NNNNNN` in the transaction that creates it (BR-NUM-001, BR-NUM-002). Taking a number is not an endpoint: it is a call from the module that writes the document (`numbering.api.NumberSequences`), inside that module's transaction. This module's one use case is the read-only list of the series, for support and audit. The UX audit's UX-15 (an administrator setting prefix and start number per year) was designed and withdrawn on 2026-12-21: the user kept BR-NUM-001 and BR-NUM-002 as they are (conflict #64); UC-NUM-002 and BR-NUM-003 are Retired. Backend module `numbering`; web area `org` (`web/CLAUDE.md`, "Workspace layout").

Written 2026-11-18 (user decisions: every type by year, six digits, a read-only list, permission `numbering.read`).

Not written yet, with where each belongs:

- Taking a number: each document's own use case (UC-JRN-001 and UC-JRN-004 today).
- Changing a prefix or a counter: not offered, and the user withdrew it on 2026-12-21 (UX-15, conflict #64). The database refuses any change of a counter but +1 (migration `num_number_sequence`).

## Entities

| Table | Scope | Holds |
|---|---|---|
| `number_sequence` | tenant, RLS (owner `numbering`) | `type`, `year`, `last_value`: one row per type and year, created by the first number of that year |

The list reads at most one row per type of one year: the primary key `(tenant_id, type, year)` serves it. No other index.

## Actors

| Actor | Description |
|---|---|
| Accounting user | A user whose profile grants `numbering.read` |


## Prototype parity

From the inventories of the prototype's winning definitions made for the coverage review of 2026-11-20 (`docs/reviews/2026-11-20-prototype-coverage.md`); the lines behind its findings were re-read in the file, the others come from the inventories (confirm a line before citing it in a rule). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

Numbering: `correlativo()` L705-708 and the journal's own numbers in `crearPartida` L2853.

| Prototype (element and line) | Here | Status |
|---|---|---|
| `PREFIJO-NNNNNN` per document type, one counter for all years, in memory (L705-708) | UC-NUM-001, `number_sequence` | deliberate: one series per type and year, every type restarts each year (user decision 2026-11-18) |
| Journal entries `TIPO-AAAA-NNNNNN` from a count of the year's entries (L2853) | `number_sequence` | same format; deliberate: a counter row, never a count |
| A number taken before the operation fails is lost (`registrarCobro` L1070) | UC-JRN-001 | deliberate: taken in the transaction of the document, so a failure gives it back |
| Lists and quotes numbered by the length of an array (`OC-`, `COT-`, `TRA-`) | none | deliberate: every series is a counter when its module is built |
| No screen shows the counters | UC-NUM-001 | deliberate: a read-only list per year |

---

## Use Cases by Actor

### Accounting user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-NUM-001 | List the number series of a year | `GET /api/v1/number-series` | `numbering.read` | BR-NUM-001, BR-NUM-002, BR-NUM-004, BR-APR-005 |
| UC-NUM-002 | Retired 2026-12-21, id never reused (endpoint removed): was "Set the prefix and the start number of a series" (UX-15, withdrawn) | `PUT /api/v1/number-series/{type}/{year}` | `numbering.read` | BR-APR-005 |

---

## Use Cases

- [UC-NUM-001: List the number series of a year](NUM/UC-NUM-001.md)

- [UC-NUM-002: Retired: Set the prefix and the start number of a series](NUM/UC-NUM-002.md)

## Implementation Status

| UC | Status |
|---|---|
| UC-NUM-001 | Implemented (backend and web); revision UX-17 (the type `AEM`): backend built 2026-12-21 (TC-NUM-001-09); revision ORG-02 (the page grouped by module, searchable, with the types' Spanish names, web only: the API sends no grouping key): designed, web adoption pending |
| UC-NUM-002 | Retired 2026-12-21 (UX-15 withdrawn by the user, conflict #64 decided: the rule wins); never built |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-NUM-001 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-NUM-001 |
| `QUERY_PARAM_INVALID` | 400 | UC-NUM-001 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `numbering.read` | UC-NUM-001 | `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR` |

Audit actions written by this module: none (a read; taking a number is audited by the document that takes it).
