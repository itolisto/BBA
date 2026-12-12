### UC-PUR-022: Open an import file

**Goal:** Open the file of one shipment from a supplier abroad, naming the products it brings.

**Description:** The buyer names the supplier from abroad (`EXTERIOR`, `ACTIVO`), the branch that receives the goods, the file's date, the expected arrival date, the shipment reference (bill of lading, container) and from 1 to 500 lines (a product once, the quantity in thousandths of its unit, the amount in US dollar cents). The file takes `IMP-YYYY-NNNNNN` of the file's date's year and starts `ABIERTO` with no rate: the DUCA fixes it (a-48 c).

| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant, logistics manager |
| Trigger | "Nuevo expediente" |

**Preconditions:** Permission `import_file.create`; the supplier is from abroad and active; the branch is active; each product may be bought now (BR-INV-017).

**Postconditions (Success):** An `import_file` with its lines; the `IMP` counter taken; an `audit_event` `import_file.create`.

**Rules:** BR-PUR-015, BR-NUM-002, BR-INV-017

**Prototype:** V231's "Nuevo expediente".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Fills the form and saves |
| 2 | Web | Sends `POST /api/v1/import-files` with `Idempotency-Key` |
| 3 | System | Reads the body (an unknown field is refused); locks the supplier, branch and products `FOR SHARE`; takes the `IMP` number; inserts the file and its lines; audits; answers `201` with `Location` and `ETag` |

#### Error Flows

**E1: Invalid field** `VALIDATION_FAILED`, `400`, with `fieldErrors` (`REQUIRED`, `OUT_OF_RANGE`, `NOT_UNIQUE` for a product twice, `REFERENCE_NOT_ALLOWED` for a local supplier, `UNKNOWN_FIELD`).

**E2: A product that may not be bought, a reference inactive** `INV_PRODUCT_NOT_FOR_PURCHASE`, `REFERENCE_INACTIVE`, `422`.

**E3: No permission** `AUTH_FORBIDDEN`, `403`.

#### Alternative Flows

**A1: The same key again** The stored answer; `IDEMPOTENCY_KEY_REUSED` for another body.

#### API Endpoint

`POST /api/v1/import-files`: synchronous, **`Idempotency-Key` required**. Body: `supplierId`, `branchId`, `fileDate`, `eta`, `shipmentRef`, `lines[]` (`productId`, `quantity`, `amountUsd`).

**Error codes:** `VALIDATION_FAILED` (400), `INV_PRODUCT_NOT_FOR_PURCHASE` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `IDEMPOTENCY_KEY_REUSED` (422), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-022-01 | A file opens | A supplier from abroad | The buyer creates it | `201` | `IMP-` number of the year, `ABIERTO`, `USD`, no rate, total, one line, counter `IMP` at 1 | api |
| TC-PUR-022-02 | Refusals | A local supplier; a product twice; an unknown field; a reader | Each creates | `400`, `400`, `400 UNKNOWN_FIELD`, `403` | — | api |
