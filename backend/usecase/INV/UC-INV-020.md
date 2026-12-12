### UC-INV-020: See an opening load

**Goal:** See one load: its lines, its entry and, when voided, who voided it and why.

**Description:** The load with its lines in line order (product, quantity, value and unit cost), its entry's number and state with its reversal, and the void's reason, time and person. Slice 12f.

| Field | Value |
|---|---|
| Primary Actor | Reader (with costs) |
| Trigger | A load on the list |

**Preconditions:** Permission `stock_cost.read`.

**Postconditions (Success):** None (a read).

**Rules:** BR-INV-021, BR-INV-022, BR-APR-005

**Prototype:** none (V136 has no load document).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens a load |
| 2 | Web | Sends `GET /api/v1/stock-openings/{id}` |
| 3 | System | Checks `stock_cost.read`; reads the load, its lines and its entry's state (`ledger.api.Postings.states`) |
| 4 | System | Answers `200` with the load and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_cost.read` |

**E2: Not found** (at Step 3) `RESOURCE_NOT_FOUND` [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: no such load, or another company's (ADR-0004) |

#### API Endpoint

`GET /api/v1/stock-openings/{id}`: synchronous. `ETag` the load's `version`.

**Sample Response** `200`, `ETag: "1"`

```json
{ "id": "0194…", "version": 1, "number": "INI-2026-000002", "branch": { "id": "…", "code": "SUC-02", "name": "Zona 10" },
  "cutDate": "2026-12-01", "counterAccount": { "id": "…", "code": "311010101", "name": "Capital social" }, "costCenter": null,
  "lineCount": 1, "total": 1250000, "status": "CONTABILIZADA", "source": "MANUAL",
  "lines": [ { "lineNo": 1, "product": { "id": "…", "code": "AB-BEB-00001", "name": "Agua pura 600 ml", "unit": "unidad" },
               "quantity": 100000, "value": 1250000, "unitCost": 12500 } ],
  "entry": { "id": "…", "number": "AP-2026-000003", "status": "POSTED", "reversalId": null, "reversalNumber": null },
  "voidReason": null, "voidedAt": null, "voidedBy": null,
  "createdAt": "2026-12-08T15:00:00Z", "createdBy": { "id": "…", "name": "Ana López" } }
```

`unitCost` is the line's value per unit, cents, round half up (`value × 1 000 / quantity`), for display only; the line's value is what posts.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-020-01 | A load and a voided one | A load of two lines; another voided | Both ids | `200` | Lines in order with their unit cost; the entry's number; the voided one's reason, person and reversal number | api |
| TC-INV-020-02 | Another company's id; no permission | A load of another company | Its id; a user with `stock.read` only | `404`; `403` | | api |
