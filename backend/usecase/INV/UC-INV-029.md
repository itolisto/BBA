### UC-INV-029: See the margin-light rules

**Goal:** The price manager sees which thresholds colour each part of the catalogue and who changed them.

**Description:** The company's rule (the root's), the effective rule at the root (its own, else 2 000 / 3 000), every catalogue node in path order with its own rule if any and the rule in force for it (its own, else the nearest node's above, else the root's, else the default, BR-INV-027), and the latest 100 changes of any rule, newest first. Serves V231's tab "Semáforo de márgenes". T-PRICE stage 1 (backend built 2026-12-08).

| Field | Value |
|---|---|
| Primary Actor | Reader (price manager) |
| Trigger | "Inventario › Fijación de precios", the tab "Semáforo de márgenes" |

**Preconditions:** Permission `stock_cost.read` (the thresholds tell what margin the company holds acceptable).

**Postconditions (Success):** None (read only).

**Rules:** BR-INV-027, BR-APR-005

**Prototype:** V231 margin rules per catalogue path (L6861-6870), their editor (L25070).

**Counts:** none: one company's catalogue (a few hundred nodes at most) and its rules, unpaged; the record capped at 100 rows.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab |
| 2 | Web | Sends `GET /api/v1/margin-light-rules` |
| 3 | System | Checks `stock_cost.read`; refuses any query parameter; reads every rule, every node by path (active or not), the latest 100 changes; names the users |
| 4 | System | Answers `200` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_cost.read` |

**E2: A query parameter** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param` |

#### Alternative Flows

**A1: No rule anywhere** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `root` `null`, `rootEffective` 2 000 / 3 000 `DEFAULT`, every node's `rule` `null` and `effective` the default |

#### API Endpoint

`GET /api/v1/margin-light-rules`: synchronous, unpaged. Nodes by `path` (the catalogue's order); the record by `changedAt` descending, then id descending.

**Sample Response** `200`

```json
{ "root": { "startBp": 1000, "endBp": 2000, "version": 2, "updatedAt": "…", "updatedBy": { "id": "…", "name": "Ana López" } },
  "rootEffective": { "startBp": 1000, "endBp": 2000, "source": "ROOT", "nodeId": null },
  "nodes": [ { "node": { "id": "…", "code": "AB", "name": "Abarrotes", "path": "AB", "level": 1, "parentId": null, "active": true },
      "rule": { "startBp": 1500, "endBp": 2500, "version": 1, "updatedAt": "…", "updatedBy": { "id": "…", "name": "Ana López" } },
      "effective": { "startBp": 1500, "endBp": 2500, "source": "NODE", "nodeId": "…" } } ],
  "history": [ { "id": "…", "node": { "id": "…", "code": "AB", "name": "Abarrotes", "path": "AB", "level": 1, "parentId": null, "active": true },
      "before": null, "after": { "startBp": 1500, "endBp": 2500 }, "reason": "Abarrotes", "changedBy": { "id": "…", "name": "Ana López" },
      "changedAt": "…" } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-029-01 | The rules, each node's effective rule, the record | A class AB with a family BEB, no rule; then a rule on AB | `GET` before and after | Before: `root` `null`, the default, the nodes by path; after: AB's own rule at version 1, BEB's effective rule AB's (`NODE`), the record's row with no `before` and the reason | | api |
| TC-INV-029-02 | The tab on screen | The administrator of the second demo company | "Semáforo de márgenes" | The root's rule, and the classes and families with the rule in force on each | | e2e |
