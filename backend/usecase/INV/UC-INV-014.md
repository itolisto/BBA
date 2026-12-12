### UC-INV-014: Change a catalogue node

**Goal:** The logistics manager renames a node, takes it out of use or brings it back, or changes the accounts and the business line its items inherit.

**Description:** Changes the name, the active flag, the three accounts and the business line. The code, the parent and the level are refused as unknown fields (BR-INV-014). In slice 12a nothing posts through these accounts yet; from slice 12b a change of the inventory account reaches only the items that have no stock movement (BR-INV-015: an item's inventory account is fixed at its first movement), and the sales and cost accounts and the business line apply from the next posting.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Editar" on a node, changes, "Guardar"; or "Desactivar" / "Activar" |

**Preconditions:** Permissions `product.read` and `item_class.update` (and `item_account.update` to change an account or the business line).

**Postconditions (Success):** The node changed, `version` one higher; an `audit_event` `item_class.update` with the code and the changed fields before and after.

**Rules:** BR-INV-014, BR-INV-015, BR-APR-005

**Prototype:** none: V136's classes are a constant. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar" opens the dialog with the node (code, parent and level shown, not editable); changes fields; clicks "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/item-classes/{id}` with the changed fields and `If-Match: "<version>"` |
| 3 | System | Validates the body (`null` clears an account or the business line; `name` and `active` cannot be `null`) |
| 4 | System | In one transaction: locks the node where the id and the version match; for a deactivation checks the children, for a reactivation the parent; checks each account and the business line under BR-INV-015 and that the caller holds `item_account.update` when any changes |
| 5 | System | Updates the node and inserts the `audit_event` `item_class.update` |
| 6 | System | Answers `200` with the node and the new `ETag` |
| 7 | Web | Shows "Se guardó la clase." and refreshes the tree |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `item_class.update` |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |

**E3: Invalid body** (at Step 3) [api] `VALIDATION_FAILED` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `code`, `parentId`, `level` and `path` give `UNKNOWN_FIELD`; `name` or `active` as `null` gives `REQUIRED`; `TOO_LONG` for a name over 100 |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E6: The node has active children** (at Step 4) `INV_CLASS_HAS_ACTIVE_CHILDREN` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A deactivation of a node with active child nodes answers `409` with `params.count`; nothing is saved |

**E7: The parent is inactive** (at Step 4) `INV_CLASS_PARENT_INACTIVE` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A reactivation of a node whose parent is inactive answers `409`; nothing is saved |

**E8: Account or business line not allowed** (at Step 4) `INV_ITEM_ACCOUNT_NOT_ALLOWED`, `VALIDATION_FAILED` (BR-INV-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-013 E5 |

**E9: No permission to name accounts** (at Step 4) `AUTH_FORBIDDEN` (BR-INV-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body changes an account or the business line and the caller lacks `item_account.update`: `403` with `params.permission` = `item_account.update`; a body of the other fields needs only `item_class.update` |

#### Alternative Flows

**A1: Nothing changes** (at Step 5) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values. Answers `200` with the node as it is: same `version`, no `audit_event`. The `If-Match` check still applies |

**A2: Deactivate a node with products** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A node with active products may be deactivated (only active child nodes refuse it, E6): its products keep the class and keep working; the node can no longer be chosen for a new product, a new child or a change of class (BR-INV-014) |

#### API Endpoint

`PATCH /api/v1/item-classes/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "inventoryAccountId": "0193c1a0-2b00-7a10-8c01-000000000a13", "businessLineId": null }
```

**Sample Response** `200`, `ETag: "2"`: the node with the new account and no business line.

**Error codes:** `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `INV_CLASS_HAS_ACTIVE_CHILDREN` (409), `INV_CLASS_PARENT_INACTIVE` (409), `INV_ITEM_ACCOUNT_NOT_ALLOWED` (422), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

**Revision T-PRICE stage 4 (built 2026-12-08; R-21 b, provisional; BR-INV-015 as revised):** the body may carry `branchSalesAccounts`, the whole set (`[]` removes them all; absent keeps them). Step 4 compares it with the stored rows under the node's lock: a row removed or re-pointed is deleted, a new or re-pointed one inserted, a row that stays is not written (the database guard checks only a newly named account); the new branches and accounts are checked as in UC-INV-013 (E8 there, E8 and E9 here). A change of the branch accounts alone raises the node's version and is audited (`branchSalesAccounts` before and after); the same set again is A1.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-014-01 | Rename and deactivate on screen | A family with no children | "Editar", a new name, "Guardar"; then "Desactivar" | The notices; the tree shows the name and the state | An inactive node is still listed | e2e |
| TC-INV-014-02 | Change, audit | A class | `{ "name": "Abarrotes y más", "salesAccountId": <valid> }` | `200`, `version` +1 | One `audit_event` `item_class.update` with before and after | api |
| TC-INV-014-03 | Code, parent, level refused | A family | `{ "code": "X" }`; `{ "parentId": null }`; `{ "level": 1 }`; `{ "name": null }` | `400 VALIDATION_FAILED` | `UNKNOWN_FIELD` three times; `REQUIRED` on `name`; the node unchanged | api |
| TC-INV-014-04 | Stale and missing `If-Match` | A node at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | Node unchanged; no audit event | api |
| TC-INV-014-05 | Children and parent | A class with an active family; an inactive family under an inactive class | Deactivate the class; reactivate the family | `409 INV_CLASS_HAS_ACTIVE_CHILDREN` with `params.count` 1; `409 INV_CLASS_PARENT_INACTIVE` | Nothing changed | api |
| TC-INV-014-06 | A node with products | A family with 3 active products | `{ "active": false }` | `200` | The products keep the class and their accounts; that a new product cannot choose the node (`REFERENCE_INACTIVE`) is UC-INV-004 E5, stage 2 | api |
| TC-INV-014-07 | Accounts | The chart | Each reason of `INV_ITEM_ACCOUNT_NOT_ALLOWED`; `null` clears an account | `422`; `200` | `params.field` and `params.reason`; the cleared account falls back to the ancestor's or the role's in `effective` | api |
| TC-INV-014-08 | Permissions | A user with `item_class.update` only | `{ "name": "X" }`; `{ "salesAccountId": <valid> }` | `200`; `403` with `params.permission` `item_account.update` | Nothing saved on the refusal | api |
| TC-INV-014-09 | The effective accounts follow the change | A class with two items and a family under it, none with its own inventory account | Change the class's inventory account | `200` | `effective` of the class, the family and both items shows the new account with the right `source`; since slice 12b an item of the family with a movement keeps the account its movement fixed (`PRODUCT`), and one without follows the class (`NODE`) | api |
| TC-INV-014-10 | Not found, nothing changes | Another tenant's node; a node | `PATCH` the other tenant's id; `{}` | `404`; `200` with the same version | No audit event for `{}` | api |
| TC-INV-014-11 | The sales accounts per branch changed as a set (T-PRICE stage 4) | A node with 0901 → 411010201 and 0902 → 411010203 | The same set again; 0902 → 411010204; 0901 → 112010103; `[]`; a user without `item_account.update` | Version 1 kept (A1); version 2, 0901's row not rewritten, audited; `422 INV_ITEM_ACCOUNT_NOT_ALLOWED` with `field` `branchSalesAccounts[0].salesAccountId`; none left; `403`, while a name change passes | BR-INV-015 | api |
| TC-INV-014-12 | The sales accounts per branch on screen (T-PRICE stage 4) | The first company's Souvenirs class with its nine; the second company's administrator | The class's card; then "Nueva clase" with 411010206 for 0101 | The card lists 0101 → 411010201 .. 0404 → 411010210; the new class's card lists 0101 → 411010206 | BR-INV-015 | e2e |

---
