### UC-NUM-001: List the number series of a year

**Goal:** The user sees, for each kind of document, the last number given in a year.

**Description:** Returns every type of the catalogue (BR-NUM-001, BR-NUM-002) for one year, in type order, with the last value and the last number given. A type with no number that year shows `lastValue` 0 and `lastNumber` null. Nothing can be changed from here.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Organización, Series de numeración, or changes the year |

**Preconditions:** Permission `numbering.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-NUM-001, BR-NUM-002, BR-NUM-004, BR-APR-005

**Prototype:** `correlativo()` L705-707 keeps the counters in memory and shows them nowhere. Deliberate differences: the list exists, it is per year, and it only reads.

**Revision UX-17, ORG-02 (designed 2026-12-21; BR-NUM-004; the type `AEM` built 2026-12-21 (backend), the web parts pending; provisional where noted, Claude's recommendation, user pre-authorised 2026-12-21):** the page stays read-only (the user withdrew UX-15, conflict #64: no prefix or start number is set). The catalogue gains the type `AEM`, "Anticipo a empleado" (BR-NUM-004, Confirmed by the user's UX-17 answer; 37 types), and `ANT` reads "Anticipo a proveedor o de importación". The API is unchanged but for that type: it still sends type codes, not names. The web (the review's ORG-02, provisional) groups the rows by module, adds a search box, and shows each type's Spanish name beside its code (the names live in the web's translations, as every text does); the same names are what the web reuses as tips wherever a prefix appears (the review's LED-03: the journal, reports and lists). The link of "Último número" to its document is not designed (the list carries no document id).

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
    { "type": "DI", "year": 2026, "lastValue": 418, "lastNumber": "DI-2026-000418" },
    { "type": "AP", "year": 2026, "prefix": "AP", "startNumber": 1, "lastValue": 1, "lastNumber": "AP-2026-000001",
      "nextNumber": "AP-2026-000002", "given": 1, "settable": false },
    { "type": "OC", "year": 2027, "prefix": "ORD", "startNumber": 5000, "lastValue": 0, "lastNumber": null,
      "nextNumber": "ORD-2027-005000", "given": 0, "settable": true }
  ],
  "page": { "size": 23, "hasNext": false }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-NUM-001-01 | Series on screen | Entries posted this year | Open the series screen | One row per type with its name (26 types since slice 12f: 19a's `DEP` and 12f's `INI`; 31 since slice 14a's `PSA`, "Pago a SAT"; 32 since slice 15b stage 5's `RF`, "Reintegro de faltante de caja"; 33 since slice 14b stage 4's `EMP`, "Empleado"; 35 since slice 14c-1's `ANT`, "Anticipo", and `RAN`, "Reintegro de anticipo"; 36 since slice 21a's `FM`, "Facturación masiva"; 60 since V338's later types and UX-17's `AEM`, "Anticipo a empleado"); the journal's row shows the last number | Types without numbers read "—" | e2e |
| TC-NUM-001-02 | Body and order | Two DI entries and one void this year | `GET ?year=2026` | `200`, every type of the catalogue | Types in order; DI `lastValue` 2 and `lastNumber` `DI-2026-000002`; RV 1 (AJ until slice 12e, D1); the rest 0 and null; `page.hasNext` false | api |
| TC-NUM-001-03 | Another year | Entries only in 2026 | `GET ?year=2025` | Every type with `lastValue` 0 | | api |
| TC-NUM-001-04 | Default year | Entries this year | `GET` without `year` | The current year in `America/Guatemala` | A clock at 05:00 UTC on 1 January still answers the year before | api |
| TC-NUM-001-05 | Invalid parameters | none | `year=abc`; `year=1999`; `sort=type` | `400 QUERY_PARAM_INVALID` | `params.param` names the parameter | api |
| TC-NUM-001-06 | No permission | User without `numbering.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `numbering.read` | api |
| TC-NUM-001-07 | Tenant isolation | Entries in tenants A and B | `GET` as a user of B | Only B's counters | A's values do not show | api |
| TC-NUM-001-08 | Grouped, searchable, named (revision ORG-02) | The administrator | Open "Series de numeración"; search "anticipo" | The rows grouped by module, each with its Spanish name beside its code | The search keeps `ANT` and `AEM` | e2e (designed ORG-02, not built) |
| TC-NUM-001-09 | The new type (revision UX-17) | An employee's advance and a supplier's advance recorded | `GET` | The two series | `AEM` `lastNumber` `AEM-<year>-000001` and `ANT` `ANT-<year>-000001`; each counts its own | api |

---
