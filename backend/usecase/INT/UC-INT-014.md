### UC-INT-014: Remove an equivalence

**Goal:** The accountant removes a mapping that is wrong or no longer used.

**Description:** Slice 17-rest (designed 2026-12-10; BR-INT-010). Deletes one equivalence (a configuration row, not a document: the audit event keeps what it was). Lines of later reads answer `NO_MAP` for its key; nothing recorded changes. "Eliminar" on the equivalences' list, with the confirmation "¿Eliminar esta equivalencia? Las facturas ya registradas no cambian."

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Eliminar" on a row of "Equivalencias de proveedor"; confirms |

**Preconditions:** Permission `dte_import.create`; `If-Match` the equivalence's version.

**Postconditions (Success):** the row deleted; an `audit_event` `dte_item_map.remove` (INFO) with the NIT, the key, the item's code and the factor.

**Rules:** BR-INT-010, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Eliminar", confirms |
| 2 | Web | Sends `DELETE /api/v1/dte-item-map/{id}` with `If-Match` |
| 3 | System | In one transaction: deletes the row of that id and version (E2, E3); writes the audit event |
| 4 | System | Answers `204` |
| 5 | Web | Shows "Equivalencia eliminada." and reloads the list |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `dte_import.create` |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The id does not exist (removed since), belongs to another tenant, or is not a UUID: `404` |

**E3: Stale or missing version** (at Step 3) `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; missing: `428`; nothing removed |

#### Alternative Flows

None.

#### API Endpoint

`DELETE /api/v1/dte-item-map/{id}`: synchronous, tag `INT`. **`If-Match` required.** Answer `204`. A configuration row's removal (as a price tier's), not a document's: `API_CONVENTIONS.md` section 4's "drafts only" is about documents.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-014-01 | Remove | An equivalence at version 2 and a row whose line it resolves | `DELETE` with `If-Match: "2"`; again | `204`; `404` | One `dte_item_map.remove` event with the key and the item; the line now `NO_MAP` | api |
| TC-INT-014-02 | Versions, permissions and tenants | An equivalence of tenant A at version 1; the auditor | `If-Match: "2"`; none; as the auditor; as a user of B | `412` with `current` 1; `428`; `403`; `404` | Still there after each | api |
| TC-INT-014-03 | Remove on screen | The accountant; an equivalence the spec saves | "Eliminar", confirm | "Equivalencia eliminada."; the row gone | Not run | e2e |
