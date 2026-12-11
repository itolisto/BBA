# UseCase-NUM

## Module Overview

The number series of a tenant: one counter per type and year gives each document or code its number `TIPO-YYYY-NNNNNN` in the transaction that creates it (BR-NUM-001, BR-NUM-002). Taking a number is not an endpoint: it is a call from the module that writes the document (`numbering.api.NumberSequences`), inside that module's transaction. This module's one use case is the read-only list of the series, for support and audit. Backend module `numbering`; web area `org` (`web/CLAUDE.md`, "Workspace layout").

Written 2026-11-18 (user decisions: every type by year, six digits, a read-only list, permission `numbering.read`).

Not written yet, with where each belongs:

- Taking a number: each document's own use case (UC-JRN-001 and UC-JRN-004 today).
- Changing a prefix or a counter: not offered. The database refuses any change of a counter but +1 (migration `num_number_sequence`).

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
| UC-NUM-001 | List the number series of a year | `GET /api/v1/number-series` | `numbering.read` | BR-NUM-001, BR-NUM-002, BR-APR-005 |

---

## Use Cases

### UC-NUM-001: List the number series of a year

**Goal:** The user sees, for each kind of document, the last number given in a year.

**Description:** Returns every type of the catalogue (BR-NUM-001, BR-NUM-002) for one year, in type order, with the last value and the last number given. A type with no number that year shows `lastValue` 0 and `lastNumber` null. Nothing can be changed from here.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Organización, Series de numeración, or changes the year |

**Preconditions:** Permission `numbering.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-NUM-001, BR-NUM-002, BR-APR-005

**Prototype:** `correlativo()` L705-707 keeps the counters in memory and shows them nowhere. Deliberate differences: the list exists, it is per year, and it only reads.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the series screen; the year is the current one in `America/Guatemala` |
| 2 | Web | Sends `GET /api/v1/number-series?year=2026` |
| 3 | System | Reads the tenant's counters of that year under RLS and joins them to the catalogue of types |
| 4 | System | Answers `200` with one item per type, in type order |
| 5 | Web | Shows each type with its name, the last number ("—" when none) and how many were given |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `numbering.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `year` that is not an integer from 2000 to 2999, or any other parameter, answers `400` with `params.param`. `page`, `size` and `sort` are not accepted: the list is the fixed catalogue |

#### Alternative Flows

**A1: Without `year`** (at Step 2) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Uses the current year in `America/Guatemala` |

#### API Endpoint

`GET /api/v1/number-series`: synchronous. List shape with a fixed set (the catalogue, 23 types since slice 12e, which added `AP` and `RV`; `COT` since slice 15a and `DEP`, the depreciation's entries, since slice 19a stage 4: 25; `INI`, the opening loads of stock, since slice 12f: 26; `MAF`, the assets' movements, since slice 19b: 27; `BAJ`, an asset's write-off's entries, since slice 19b stage 2: 28; `MP`, `AJI` and `PSA` since T-PRICE stage 2, slice 17-adj and slice 14a: 31; `RF`, a cashier's shortage repayment, since slice 15b stage 5: 32; `EMP`, the employee record, since slice 14b stage 4: 33; `ANT`, the advances, and `RAN`, their refunds, since slice 14c-1: 35; `FM`, the batches of pre-invoices, since slice 21a: 36): **not paginated**. Filter whitelist: `year` (integer, default the current year). Sort: `type` ascending, fixed.

**Counts:** none (`lastValue` is the counter itself, read as it is).

**Sample Response** `200`, shortened to three items

```json
{
  "items": [
    { "type": "AJ", "year": 2026, "lastValue": 0, "lastNumber": null },
    { "type": "AP", "year": 2026, "lastValue": 1, "lastNumber": "AP-2026-000001" },
    { "type": "DI", "year": 2026, "lastValue": 418, "lastNumber": "DI-2026-000418" }
  ],
  "page": { "size": 23, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-NUM-001-01 | Series on screen | Entries posted this year | Open the series screen | One row per type with its name (26 types since slice 12f: 19a's `DEP` and 12f's `INI`; 31 since slice 14a's `PSA`, "Pago a SAT"; 32 since slice 15b stage 5's `RF`, "Reintegro de faltante de caja"; 33 since slice 14b stage 4's `EMP`, "Empleado"; 35 since slice 14c-1's `ANT`, "Anticipo", and `RAN`, "Reintegro de anticipo"; 36 since slice 21a's `FM`, "Facturación masiva"); the journal's row shows the last number | Types without numbers read "—" | e2e |
| TC-NUM-001-02 | Body and order | Two DI entries and one void this year | `GET ?year=2026` | `200`, every type of the catalogue | Types in order; DI `lastValue` 2 and `lastNumber` `DI-2026-000002`; RV 1 (AJ until slice 12e, D1); the rest 0 and null; `page.hasNext` false | api |
| TC-NUM-001-03 | Another year | Entries only in 2026 | `GET ?year=2025` | Every type with `lastValue` 0 | | api |
| TC-NUM-001-04 | Default year | Entries this year | `GET` without `year` | The current year in `America/Guatemala` | A clock at 05:00 UTC on 1 January still answers the year before | api |
| TC-NUM-001-05 | Invalid parameters | none | `year=abc`; `year=1999`; `sort=type` | `400 QUERY_PARAM_INVALID` | `params.param` names the parameter | api |
| TC-NUM-001-06 | No permission | User without `numbering.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `numbering.read` | api |
| TC-NUM-001-07 | Tenant isolation | Entries in tenants A and B | `GET` as a user of B | Only B's counters | A's values do not show | api |

---

## Implementation Status

| UC | Status |
|---|---|
| UC-NUM-001 | Implemented (backend and web) |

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
