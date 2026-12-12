### UC-INV-013: Create a class, family or subfamily

**Goal:** The logistics manager adds a node to the item catalogue, with the accounts items under it will use.

**Description:** Creates a node under a parent (a class has none). Its code, parent and level never change (BR-INV-014). Naming an inventory, sales or cost account or a default business line also needs `item_account.update` (BR-INV-015).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Nuevo" on "Clases y familias", fills the dialog, "Crear" |

**Preconditions:** Permissions `product.read` and `item_class.create` (and `item_account.update` to name accounts).

**Postconditions (Success):** A node; an `audit_event` `item_class.create` with the code, name, level, parent and the accounts and business line named.

**Rules:** BR-INV-014, BR-INV-015, BR-APR-005

**Prototype:** none: V136's classes are a constant. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Nuevo": code, name, the parent (empty for a class) and, if allowed, the accounts and the business line; clicks "Crear" |
| 2 | Web | Sends `POST /api/v1/item-classes` with the body and an `Idempotency-Key` |
| 3 | System | Validates the body (types, limits, formats; unknown fields refused) |
| 4 | System | Locks the parent `FOR SHARE`: it exists, is active and is not a subfamily; the code is not used by another child of the parent (a class: by another class) |
| 5 | System | Checks each account and the business line under BR-INV-015, and that the caller holds `item_account.update` when any is named |
| 6 | System | In one transaction: inserts the node (the database sets its level and `path`) and the `audit_event` `item_class.create` |
| 7 | System | Answers `201` with the node, `Location` and `ETag` |
| 8 | Web | Closes the dialog, shows "Se creó la clase." (or family, subfamily) and selects the node |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `item_class.create` |
| 2 | Web | A user without it sees no "Nuevo" |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field error in one answer: `REQUIRED` (`code`, `name`), `TOO_LONG`, `INVALID_FORMAT` (`code` not matching `^[A-Z0-9]{1,6}$`), `UNKNOWN_FIELD` (`level`, `path`, `active`, `id`, any other) |

**E3: Code already used among siblings** (at Step 4) `VALIDATION_FAILED` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Another child of the same parent (another class, for a class) has the code, active or not: `NOT_UNIQUE` on `code`. Two requests at once: the unique `(tenant_id, path)` refuses the second the same way |

**E4: Parent not usable** (at Step 4) `VALIDATION_FAILED` (BR-INV-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `parentId` is not a node of the company (or another tenant's): `REFERENCE_NOT_FOUND`; the node is inactive: `REFERENCE_INACTIVE`; the node is a subfamily: `NOT_ALLOWED_VALUE` (a catalogue has three levels). All on `parentId` |

**E5: Account or business line not allowed** (at Step 5) `INV_ITEM_ACCOUNT_NOT_ALLOWED`, `VALIDATION_FAILED` (BR-INV-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E6, for the three accounts and the business line of the node (a node has no kind, so `NOT_ALLOWED_VALUE` for a SERVICIO does not apply). Nothing is saved. Since slice 12a stage 3 the database refuses a controlled account (`OTHER_ROLE`, `BANK_ACCOUNT`, `SUBLEDGER_GROUP`) to the owner too (`item_account_guard`, on a node and a product, for a newly named account only); the accounts are read again after their share lock, so a role named at the same moment answers this code, never the guard's refusal (TC-INV-013-10) |

**E6: No permission to name accounts** (at Step 5) `AUTH_FORBIDDEN` (BR-INV-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body names an account or a business line and the caller lacks `item_account.update`: `403` with `params.permission` = `item_account.update` |

**E7: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-INV-004 E4 |

#### Alternative Flows

**A1: A class** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | With no parent the node is a class (level 1); with a class it is a family; with a family, a subfamily |

#### API Endpoint

`POST /api/v1/item-classes`: synchronous. **`Idempotency-Key` required** (a created row must not duplicate on a retry). Body: `code`, `name`, `parentId`? (absent or `null` for a class), `inventoryAccountId`?, `salesAccountId`?, `costAccountId`?, `businessLineId`?. The node starts active.

**Headers Required:** `Content-Type: application/json`, `Idempotency-Key`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "code": "BEB", "name": "Bebidas", "parentId": "0193c1a0-2b00-7a10-8c01-000000000c00", "salesAccountId": "0193c1a0-2b00-7a10-8c01-000000000a41" }
```

**Sample Response** `201`, `Location: /api/v1/item-classes/{id}`, `ETag: "1"`: the node (`ItemClassResponse`, UC-INV-012) with `level` 2 and `path` `AB/BEB`.

**Error codes:** `VALIDATION_FAILED` (400), `INV_ITEM_ACCOUNT_NOT_ALLOWED` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

**Revision T-PRICE stage 4 (built 2026-12-08; R-21 b, provisional; BR-INV-015 as revised):** the body may carry `branchSalesAccounts`, `[{ branchId, salesAccountId }]`, at most 200, one per branch. Step 5 also checks each branch (a branch of the company, active, locked `FOR SHARE`) and each account as a sales account of the node (E5 with `params.field` `branchSalesAccounts[i].salesAccountId`); naming one needs `item_account.update` (E6). Step 6 inserts the rows (`item_class_branch_account`) with the node; the audit's `after` carries `branchSalesAccounts` (branch id to account id).

**E8: A branch not usable** (at Step 5) [api] `VALIDATION_FAILED` (BR-INV-015)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A branch named twice: `NOT_UNIQUE` on the second `branchSalesAccounts[i].branchId`; a branch that is not the company's: `REFERENCE_NOT_FOUND`; an inactive one: `REFERENCE_INACTIVE`. Nothing is saved |

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-013-01 | Create on screen | The logistics manager of the second demo company | "Nuevo", a class `BE` "Bebidas", then a family under it | The notices; the tree shows both | The family sits under its class | e2e |
| TC-INV-013-02 | Created, audit | A class `AB` | `{ "code": "BEB", "name": "Bebidas", "parentId": <AB> }` | `201`, `Location`, `ETag: "1"` | Level 2, `path` `AB/BEB`, active; one `audit_event` `item_class.create` | api |
| TC-INV-013-03 | Validation | none | No name; `code` `be b`; `level` in the body; 7 characters | `400 VALIDATION_FAILED` for each | `REQUIRED`, `INVALID_FORMAT`, `UNKNOWN_FIELD`, `TOO_LONG`; one answer | api |
| TC-INV-013-04 | Code among siblings | `AB/BEB`; another class `SO` | `BEB` under `AB` again; `BEB` under `SO`; a second class `AB` | `400 NOT_UNIQUE`; `201`; `400 NOT_UNIQUE` | The same code under another parent is allowed; a duplicate path is refused by the unique index even to the owner (the database test) | api |
| TC-INV-013-05 | Parent not usable | An inactive class; a subfamily | The inactive class as parent; the subfamily; another tenant's node; an unknown id | `400`: `REFERENCE_INACTIVE`, `NOT_ALLOWED_VALUE`, `REFERENCE_NOT_FOUND` twice | All on `parentId` | api |
| TC-INV-013-06 | Accounts | The chart | Each reason of `INV_ITEM_ACCOUNT_NOT_ALLOWED` on the three accounts; an unknown or inactive account; a valid set | `422`, `400`, `201` | `params.field` and `params.reason` | api |
| TC-INV-013-07 | Permissions | A user with `item_class.create` only; one with `product.read` only | A body with an account; a body without; any body | `403` with `params.permission` `item_account.update`; `201`; `403` with `item_class.create` | Nothing saved on a refusal | api |
| TC-INV-013-08 | Idempotent replay | none | The same key and body twice; the same key with another body | The stored `201` twice, one node; then `422 IDEMPOTENCY_KEY_REUSED` | One node | api |
| TC-INV-013-09 | The database refuses a controlled account to a node or a product (E5, slice 12a stage 3) | Roles `RECEIVABLES` 112010102 and `SALES` 411010101; a bank account on 111020104 | As the owner: a node naming 112010101 (beside the receivables account) or 111020104 as inventory; a product naming 411010101 as cost; a product naming it as sales, renamed, then naming 111020104 as inventory; a node naming 112010103 as sales | Refused, but the product naming the sales role's account as sales and its rename | Only a newly named account is checked (`item_account_guard`) | api |
| TC-INV-013-10 | A role named at the same moment is seen (E5, slice 12a stage 3) | As the owner, a transaction that locks 111010102 `FOR NO KEY UPDATE` (as UC-COA-007 does) and names it for `CASH`, uncommitted | Create a class naming 111010102 as inventory; commit the role once the request waits for the account | `422 INV_ITEM_ACCOUNT_NOT_ALLOWED` with `reason` `OTHER_ROLE` | Not `500`: `ItemAccountRules` reads the account again after its share lock; no node saved | api |
| TC-INV-013-11 | A node with its sales accounts per branch (T-PRICE stage 4) | Two branches 0901 and 0902 | `POST` with 0902 → 411010203 and 0901 → 411010201; as a user without `item_account.update`; a branch twice; an unknown branch; an inactive one | `201` with `branchSalesAccounts` by branch code, listed by UC-INV-012, the audit carries them; then `403` (`item_account.update`), `400` `NOT_UNIQUE` on `branchSalesAccounts[1].branchId`, `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE` | BR-INV-015 | api |
| TC-INV-013-12 | The database keeps a branch account controlled (T-PRICE stage 4) | The RECEIVABLES role on 112010102 | As the owner: a branch row naming 112010103; one naming 411010201, then an update of it; the CASH role on 411010201; UC-COA-007 for COST_OF_SALES on it | Refused (`23514`) but 411010201's row; the update refused (`never updated`); the role refused; `422 COA_ACCOUNT_HELD` with `holder` `ITEM_ACCOUNT` | BR-INV-015, BR-COA-007 | api |
