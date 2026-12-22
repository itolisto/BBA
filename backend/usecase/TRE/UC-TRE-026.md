### UC-TRE-026: List the cash-flow rubros

**Goal:** The user sees the catalogue of rubros the cash-flow statement classifies under.

**Description:** Every rubro of the company, with how many accounts name it. Fixed order: activity (`OPERACION`, `INVERSION`, `FINANCIAMIENTO`), then code, then id. Not paged: a catalogue of a dozen rows.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (`report.read`) |
| Trigger | Opens "Rubros de flujo de caja", or chooses a rubro in the map |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-017, BR-APR-005

**Prototype:** V231 `categories113` L27005 (the thirteen rubros, with their activity `OP`, `INV` or `FIN`), `planCategory113` L27007.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page of rubros |
| 2 | Web | Sends `GET /api/v1/cash-flow-rubros` |
| 3 | System | Reads the company's rubros and the count of accounts each one is mapped to |
| 4 | System | Answers `200` with every rubro in the fixed order |
| 5 | Web | Shows the rubros' name, activity, accounts and state; the "Código" column only for who holds `profile.read` or `audit.read` (UX-6, UX audit GAP-TREASURY-04: the code is a technical name; the new rubro's dialog proposes it from the name) |

#### Error Flows

**E1: Unknown parameter** [api] `QUERY_PARAM_INVALID` (BR-APR-005): any parameter but `active` answers `400` with `params.param`; `active` other than `true` or `false` too.

#### API Endpoint

`GET /api/v1/cash-flow-rubros`: synchronous, **not paged**, no sort parameter (a fixed order, E1). Filter: `active` (`true`, `false`). No `If-Match`, no `Idempotency-Key`.

**Counts:** COUNT (justified: the rows are tens, the table's own; `mappedAccounts` counts the map's rows by rubro, under a hundred per rubro on a chart of a few hundred accounts).

**Sample Response** `200`

```json
{
  "items": [
    { "id": "0193a5c2-7d10-7001-8a00-0000000c0001", "code": "NOMINA", "name": "Salarios y prestaciones", "activity": "OPERACION",
      "active": true, "mappedAccounts": 0, "version": 1, "createdAt": "2026-12-08T10:00:00Z", "createdBy": null,
      "updatedAt": "2026-12-08T10:00:00Z", "updatedBy": null }
  ]
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-026-01 | The catalogue in its fixed order | Three rubros, one per activity, two of them with accounts mapped | `GET` | Operating first, then investing, then financing, each by code | `mappedAccounts` right; the order has a tie broken by id | api |
| TC-TRE-026-02 | The `active` filter | One inactive rubro | `?active=false`, `?active=maybe` | The inactive one; `400` for the second | | api |
| TC-TRE-026-03 | Unknown parameter, permission, tenant | Tenant B has its own rubros | `?sort=name`; no `report.read`; B's session | `400`; `403`; B's rubros only, never A's | | api |
