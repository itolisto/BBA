# UseCase-NUM

## Module Overview

The number series of a tenant: one counter per type and year gives each document or code its number `TIPO-YYYY-NNNNNN` in the transaction that creates it (BR-NUM-001, BR-NUM-002). Taking a number is not an endpoint: it is a call from the module that writes the document (`numbering.api.NumberSequences`), inside that module's transaction. This module's first use case is the list of the series, for support and audit; since the UX audit (2026-12-21, UX-15) an administrator also sets, per type and year, the prefix of the numbers and the number the series starts from, before the year's first number (UC-NUM-002, BR-NUM-003). Backend module `numbering`; web area `org` (`web/CLAUDE.md`, "Workspace layout").

Written 2026-11-18 (user decisions: every type by year, six digits, a read-only list, permission `numbering.read`).

Not written yet, with where each belongs:

- Taking a number: each document's own use case (UC-JRN-001 and UC-JRN-004 today).
- Changing a prefix or a counter of a series that has started: not offered. The database refuses any change of a counter but +1 (migration `num_number_sequence`). Before the first number of a year, UC-NUM-002 (designed 2026-12-21, not built) sets the prefix and the start number; its build changes that guard (BR-NUM-003, "Build consequences").

## Entities

| Table | Scope | Holds |
|---|---|---|
| `number_sequence` | tenant, RLS (owner `numbering`) | `type`, `year`, `last_value`: one row per type and year, created by the first number of that year |
| `number_series_setting` (designed 2026-12-21, UC-NUM-002, not built) | tenant, RLS (owner `numbering`) | `type`, `year`, `prefix` (2 to 4 capital letters, unique in the company and year), `start_number` (1 to 999 999), standard columns: one row per type and year an administrator set; none means the type's code and 1 (BR-NUM-003) |

The list reads at most one row per type of one year: the primary key `(tenant_id, type, year)` serves it. No other index.

## Actors

| Actor | Description |
|---|---|
| Accounting user | A user whose profile grants `numbering.read` |
| Administrator | A user whose profile grants `company.update` (`ADMIN` in the seeds): sets a series (UC-NUM-002) |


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
| Fixed prefixes, no setting | UC-NUM-002 | deliberate: an administrator sets prefix and start number per type and year before the year's first number (UX-15, BR-NUM-003) |

---

## Use Cases by Actor

### Accounting user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-NUM-001 | List the number series of a year | `GET /api/v1/number-series` | `numbering.read` | BR-NUM-001, BR-NUM-002, BR-NUM-003, BR-NUM-004, BR-APR-005 |

### Administrator Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-NUM-002 | Set the prefix and the start number of a series | `PUT /api/v1/number-series/{type}/{year}` | `company.update` | BR-NUM-003, BR-NUM-001, BR-NUM-002, BR-APR-005 |

---

## Use Cases

- [UC-NUM-001: List the number series of a year](NUM/UC-NUM-001.md)

- [UC-NUM-002: Set the prefix and the start number of a series](NUM/UC-NUM-002.md)

## Implementation Status

| UC | Status |
|---|---|
| UC-NUM-001 | Implemented (backend and web); revision UX-15 and UX-17 (the prefix, start number, next number and `settable` per item, the type `AEM`): designed 2026-12-21, not built, blocked on open conflicts #63 and #64 (BR-NUM-002 Confirmed) |
| UC-NUM-002 | Designed, **blocked on open conflict #64** (BR-NUM-002 Confirmed): not to be built until the user confirms BR-NUM-003 (2026-12-21, UX-15) |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-NUM-001, UC-NUM-002 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-NUM-001, UC-NUM-002 |
| `QUERY_PARAM_INVALID` | 400 | UC-NUM-001 |
| `RESOURCE_NOT_FOUND` | 404 | UC-NUM-002 |
| `VALIDATION_FAILED` | 400 | UC-NUM-002 |

Designed, not yet in `backend/ERROR_CODES.md` (a row there with no enum fails the registry test and the web's i18n check, so it is added with the build): `NUM_SERIES_STARTED` (409; params `type`, `year`, `lastNumber`; BR-NUM-003; UC-NUM-002 E5).

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `numbering.read` | UC-NUM-001 | `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `company.update` | UC-NUM-002 (the company's configuration; no code of its own, so no profile changes) | `ADMIN` |

Audit actions written by this module: since UC-NUM-002 (designed, not built) `number_series.configure` (entity type `number_series`, `INFO`); taking a number is audited by the document that takes it.
