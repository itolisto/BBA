### UC-CLI-027: Create a draft of the store-credit matrix

**Goal:** The commercial manager starts a new version of the instalment matrix: a copy of the version in force to change, or V270's example when the company has none.

**Description:** Creates a draft `BORRADOR` (BR-CLI-020). While a version is in force, the draft copies its ranges as they stand and names it (`basedOn`); while none is, the draft starts from V270's example ranges (ceilings 50000, 100000, 150000 and 200000 cents with 4 and 2, 6 and 3, 6 and 3, 6 and 3 instalments for the first and the second purchase: V270 `ejemploRangos`, L28740; read as cents, a call of the V270 build plan). The number is the next of the company, never reused. The company has at most one version in the works (a draft or one in approval). A draft carries no reason: the list names none (unlike the budget's UC-REP-012).

| Field | Value |
|---|---|
| Primary Actor | Matrix preparer |
| Trigger | "Nueva versión" on the tab "Matriz general de cuotas" |

**Preconditions:** Permission `store_credit_matrix.prepare`; the company has no version `BORRADOR` or `EN_APROBACION`.

**Postconditions (Success):** A `store_credit_matrix` `BORRADOR` with the next number, created by the caller, with its ranges (a copy, or the example); an `audit_event` `store_credit_matrix.create` (entity type `store_credit_matrix`) with the number, `basedOn` and the range count.

**Rules:** BR-CLI-019, BR-CLI-020, BR-APR-005

**Prototype:** V270 starts from `ejemploRangos` (L28740) and saves a new matrix over the last one with no approval (L28866-28871); here a new version, approved by another person (R-36). Parity table "V270 (`PlanillaBBA`, slice A1)".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Nueva versión" and confirms |
| 2 | Web | Sends `POST /api/v1/store-credit-matrices` with an `Idempotency-Key` and no body |
| 3 | System | Takes the company's transaction-level advisory lock for the matrix, then locks the version in force `FOR SHARE` if there is one; checks the company has no version `BORRADOR` or `EN_APROBACION` |
| 4 | System | In one transaction: inserts the version `BORRADOR` with the next number of the company (`store_credit_matrix_number_uq` behind it) and `based_on_id` the version in force (or `null`); inserts its ranges (a copy, or the example, A1), rows numbered 1 to n; inserts the `audit_event` |
| 5 | System | Answers `201` with the version as UC-CLI-031 shows it, `Location` and `ETag` |
| 6 | Web | Opens the draft in the tab, its ranges editable by its creator (UC-CLI-028) |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit_matrix.prepare`.

**E2: A version in the works** (at Step 3) `CLI_MATRIX_OPEN` (BR-CLI-020): `409` with `params.matrixId`, the draft or the version in approval; nothing is written. Two creations at once: the advisory lock (Step 3) makes the second wait for the first, then it sees the first's draft and answers the same code with its id; `store_credit_matrix_open_uq` stays as the database's line behind it.

#### Alternative Flows

**A1: The first version** (at Step 4) (BR-CLI-019): with no version in force (a company that has never had one approved, or whose versions are all discarded), `basedOn` is `null` and the ranges are V270's example. A copy of a version in force keeps its ranges exactly, even when they would no longer be offered as the example.

**A2: Replay** (at Step 2) [api]: the same `Idempotency-Key` answers the stored `201`; without the header `400 VALIDATION_FAILED` naming it (`API_CONVENTIONS.md`, section on idempotency).

#### API Endpoint

`POST /api/v1/store-credit-matrices`: synchronous. **`Idempotency-Key` required.** No body. `201` with the version (UC-CLI-031's shape), `Location`, `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `CLI_MATRIX_OPEN` (409), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-027-01 | The first draft is V270's example | No version | `POST` | `201`, number 1, `BORRADOR`, `basedOn` `null`, four ranges | Ceilings 50000, 100000, 150000, 200000 with 4/2, 6/3, 6/3, 6/3; `audit_event` `store_credit_matrix.create` with the number and 4 ranges; `Location` and `ETag` | api |
| TC-CLI-027-02 | A copy of the version in force | Version 1 approved with its ranges changed from the example | `POST` | `201`, number 2, `basedOn` 1 | The ranges equal version 1's, row for row; after the draft is discarded the next `POST` is number 3 (a number is never reused) | api |
| TC-CLI-027-03 | One version in the works | A draft; a version in approval; two `POST` at once for a free company | `POST` for each; the two at once | `409 CLI_MATRIX_OPEN` with `matrixId` ×2; of the two at once one `201` and one `409` | | api |
| TC-CLI-027-04 | Idempotency, permission, tenant | | Replay with the same key; no key; a user without `store_credit_matrix.prepare`; tenant B creates while tenant A has a draft | The stored `201`; `400 VALIDATION_FAILED`; `403 AUTH_FORBIDDEN`; `201` in B with number 1 | A's draft never blocks B | api |

---
