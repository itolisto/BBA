### UC-PUR-024: Record the DUCA

**Goal:** Record the customs declaration of the shipment, which fixes the file's rate and owes DAI and IVA to SAT.

**Description:** The accountant records the DUCA's number, its date, the DAI and the IVA in quetzal cents (together above zero). The rate is the stored rate of US dollars of the DUCA's date, or the latest of the 7 days before it (BR-INT-003; a-48 c). The DUCA posts one entry `CO` (document `IMPORT_DUCA`, dated as every document, BR-JRN-018): the DAI debited to the role `ADVANCES`'s account (the import cost account, a-52 a), the IVA to `VAT_CREDIT` (a-53 a) and the sum credited to the role `DUCA_PAYABLE`'s account (the payable to SAT), each line with the file's branch. A file has one live DUCA, and a number belongs to one live DUCA of the company. Paying the DUCA through a SAT payment of kind `DUCA` is not built (backlog).

| Field | Value |
|---|---|
| Primary Actor | Accountant |
| Trigger | "Registrar DUCA" on the file |

**Preconditions:** Permission `supplier_invoice.post`; the file is `ABIERTO` with no live DUCA; a stored rate is within reach; the three role accounts are set.

**Postconditions (Success):** An `import_duca` `CONTABILIZADA` with its entry; the file's `rate` and `rate_id` set; an `audit_event` `import_duca.record`.

**Rules:** BR-PUR-017, BR-INT-003, BR-JRN-018

**Prototype:** V231's DUCA card.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-files/{id}/ducas` with `Idempotency-Key` |
| 2 | System | Locks the file; checks its status and that it has no live DUCA; reads the rate `FOR SHARE`; reads the three role accounts `FOR SHARE`; posts the entry through `Postings`; inserts the DUCA; sets the file's rate; audits; answers `201` with the DUCA |

#### Error Flows

**E1: Invalid field** `VALIDATION_FAILED`, `400` (DAI and IVA both zero is `OUT_OF_RANGE` on `iva`).

**E2: The file is not `ABIERTO`** `PUR_IMPORT_STATUS_INVALID`, `409`.

**E3: A live DUCA, or the number is in use** `PUR_DUCA_EXISTS`, `409`.

**E4: No stored rate** `PUR_IMPORT_RATE_MISSING`, `422`.

**E5: A role account missing** `PAY_SYSTEM_ACCOUNT_MISSING`, `422`.

**E6: No permission** `AUTH_FORBIDDEN`, `403`.

#### Alternative Flows

**A1: The DUCA's month is closed** The entry is dated today and the document keeps its date (BR-JRN-018).

#### API Endpoint

`POST /api/v1/import-files/{id}/ducas`: synchronous, **`Idempotency-Key` required**. Body: `ducaNumber`, `ducaDate`, `dai`, `iva`.

**Error codes:** `VALIDATION_FAILED` (400), `PUR_IMPORT_STATUS_INVALID` (409), `PUR_DUCA_EXISTS` (409), `PUR_IMPORT_RATE_MISSING` (422), `PAY_SYSTEM_ACCOUNT_MISSING` (422), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-024-01 | Recorded | A file, a stored rate of today | Record the DUCA | `201`; the file's `rate` is the stored one | DAI and IVA debited, the payable credited for their sum; balances agree; a second DUCA is `409 PUR_DUCA_EXISTS` | api |
| TC-PUR-024-03 | The database proves the rate and the entry | A file with an invoice | The owner inserts a DUCA with another rate; with another document's entry | Each refused with its own clause | `import_duca_agrees` | database |
| TC-PUR-024-02 | Refusals | A file with no stored rate; a cancelled file | Record a DUCA | `422 PUR_IMPORT_RATE_MISSING`; `409 PUR_IMPORT_STATUS_INVALID` | — | api |
