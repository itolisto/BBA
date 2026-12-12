### UC-PUR-028: Approve the close of an import file

**Goal:** Close the file: spread its costs, post its entry, enter its stock.

**Description:** Another holder of `import_file.approve` than the requester approves. The checks run again and the fingerprint is compared (BR-PUR-018); the costs, the DAI included, are spread over the lines by the GTQ base (BR-PUR-020); one `CO` entry (document `IMPORT_FILE`) debits each line's landed total to its product's fixed inventory account and credits the import cost account, the role `ADVANCES`'s; one `IMPORTACION` movement per line enters at its landed total, dated the approval's business date (a-54 a). The file is `CERRADO` and never changes again; a mistake is corrected by a new document (c-37 a).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Aprobar cierre" |

**Preconditions:** Permission `import_file.approve`; the file `CIERRE_SOLICITADO`; the approver is not the requester (BR-APR-002).

**Postconditions (Success):** The file `CERRADO` with its date and entry; each line's base, allocation and landed total; the round `APPROVED`; the stock movements; an `audit_event` `import_file.close` (WARNING).

**Rules:** BR-PUR-018, BR-PUR-019, BR-PUR-020, BR-APR-002

**Prototype:** V231's close of the file, replaced by this approval (R-10).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/close/approve` with `If-Match` |
| 2 | System | Locks the file; approves the round; locks the documents, DUCA and advances `FOR SHARE`; runs the checks and the fingerprint; locks the products (`fixInventory`); posts the entry; writes the allocation; enters the stock; closes the file; audits; answers `200` |

#### Error Flows

**E1: Not `CIERRE_SOLICITADO`** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E2: The approver is the requester** `APR_SEGREGATION_OF_DUTIES`, `422`.

**E3: A check fails again** `PUR_IMPORT_CHECKS_FAILED`, `422`.

**E4: What the control read changed** `PUR_IMPORT_CLOSE_CHANGED`, `409`.

**E5: The ledger or the stock refuses** (a closed period, a movement before the last at a branch): the ledger's and inventory's codes.

**E6: Stale or missing version; not found** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-files/{id}/close/approve`: synchronous, **`If-Match` required**, no body.

**Error codes:** `PUR_IMPORT_STATUS_INVALID` (409), `PUR_IMPORT_CHECKS_FAILED` (422), `PUR_IMPORT_CLOSE_CHANGED` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-028-01 | Approved by another person | A requested file | Approve | `200`, `CERRADO` | The allocation sums to the costs; the entry's lines; one `IMPORTACION` per line at its landed total | api |
| TC-PUR-028-02 | The requester approves | A requested file | Approve by the requester | `422` | `APR_SEGREGATION_OF_DUTIES`; the requester holds both codes | api |
| TC-PUR-028-03 | The allocation | Costs that do not divide | Spread | The remaining cents go to the largest remainders, ties to the lower line | `allocate` | unit |
| TC-PUR-028-04 | The agreement's clauses | A closed file | Owner SQL breaks each clause | The commit is refused | `import_file_close_agrees` | db |
