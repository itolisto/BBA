### UC-TRE-027: The account map

**Goal:** The user sees which rubro each account of the chart takes, and which it takes by inheritance.

**Description:** The whole chart, by code, with each account's own rubro, its effective rubro (its own or its nearest mapped ancestor's, BR-TRE-017) and whether it is cash (group 111, which takes none). The accountant reads it to see what falls to "Sin clasificar" (BR-FIN-014). Not paged: a chart of a few hundred rows.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (`report.read`) |
| Trigger | Opens the map ("Rubros de flujo de caja", the map tab), or follows the link of the statement's warning |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-017, BR-FIN-014, BR-APR-005

**Prototype:** none: V231's planning classifies by a regex on origin and concept (L26307), never by account.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the map |
| 2 | Web | Sends `GET /api/v1/cash-flow-map` |
| 3 | System | Reads the chart and the map's rows, and walks each account up its parents to its effective rubro |
| 4 | System | Answers `200` with a row per account, by code |
| 5 | Web | Shows the tree with the own rubro and, in grey, the inherited one |

#### Error Flows

**E1: Unknown parameter** [api] `QUERY_PARAM_INVALID` (BR-APR-005): any query parameter answers `400`.

#### API Endpoint

`GET /api/v1/cash-flow-map`: synchronous, **not paged**, no filter or sort (a fixed order, by code: the chart's pre-order). No `If-Match`.

**Counts:** none (the chart's rows, a few hundred per tenant, `account_tenant_code_uq`).

**Sample Response** `200` (one row)

```json
{
  "items": [
    { "accountId": "0193a5c2-7d10-7001-8a00-0000000a0001", "code": "211010101", "name": "Proveedores Locales", "role": "POSTING",
      "level": 6, "status": "ACTIVE", "parentId": "0193a5c2-7d10-7001-8a00-0000000a0002", "cash": false,
      "own": null,
      "effective": { "rubroId": "0193a5c2-7d10-7001-8a00-0000000c0006", "code": "PROVEEDORES", "name": "Proveedores / compras",
        "activity": "OPERACION", "inheritedFrom": "21101" } }
  ]
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-027-01 | The map on screen | A rubro on a grouping account | Open the map, set a rubro on another account | The own rubro shows in the row, the inherited one in grey in the descendants | | e2e |
| TC-TRE-027-02 | Own and effective | A rubro on a group, another on one of its posting accounts | `GET` | The posting account's own wins; its siblings inherit the group's with `inheritedFrom` | The ancestor's code | api |
| TC-TRE-027-03 | The cash takes none | A rubro on group `11` (above 111) | `GET` | The accounts coded `111` and under it show `cash: true`, no effective rubro | The group above does not reach them | api |
| TC-TRE-027-04 | A company with no map | A new tenant | `GET` | Every row has `own` and `effective` null | | api |
| TC-TRE-027-05 | Unknown parameter, permission, tenant | Tenant B has a map | `?q=a`; no `report.read`; B's session | `400`; `403`; B's accounts and mappings only | | api |
