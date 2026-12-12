### UC-PUR-025: Void a DUCA

**Goal:** Take back a DUCA recorded in error, by another person.

**Description:** A holder of `supplier_invoice.void` other than whoever recorded the DUCA voids it with a reason (BR-APR-007). The DUCA's entry is reversed through `Postings` (BR-JRN-019) and the file's rate is cleared, so a new DUCA may follow. Refused while a live invoice of the file bills merchandise at the rate the DUCA fixed. Refused too while a payment to SAT of kind `DUCA` (UC-PAY-020 A2) is pending or posted (E9, since slice 16f).

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular DUCA" |

**Preconditions:** Permission `supplier_invoice.void`; the DUCA is `CONTABILIZADA` and its file `ABIERTO`; the caller did not record it.

**Postconditions (Success):** The DUCA `ANULADA` with its reason, time and actor; its entry reversed; the file's rate null; an `audit_event` `import_duca.void` (WARNING).

**Rules:** BR-PUR-017, BR-APR-007

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/import-ducas/{id}/void` with `If-Match` and the reason |
| 2 | System | Locks the file, then the DUCA; checks the version, the author, the status and the invoices; reverses the entry; marks the DUCA; clears the file's rate; audits; answers `200` |

#### Error Flows

**E1: The recorder voids it** `JRN_VOID_BY_AUTHOR`, `422`.

**E2: Not `CONTABILIZADA`, or the file not `ABIERTO`** `PUR_DUCA_STATUS_INVALID`, `PUR_IMPORT_STATUS_INVALID`, `409`.

**E3: A live invoice bills merchandise at its rate** `PUR_DUCA_IN_USE`, `409`.

**E9: A payment to SAT holds the DUCA** `PUR_DUCA_PAID`, `409`, `params.duca` and `params.payment` (BR-PUR-017; since slice 16f). Checked after the version and before the reversal; the database's `import_duca_guard` refuses the same.

**E4: Stale or missing version; not found; invalid reason** `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`, `VALIDATION_FAILED`.

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/import-ducas/{id}/void`: synchronous, **`If-Match` required** (the DUCA's version). Body: `reason`.

**Error codes:** `JRN_VOID_BY_AUTHOR` (422), `PUR_DUCA_STATUS_INVALID` (409), `PUR_IMPORT_STATUS_INVALID` (409), `PUR_DUCA_IN_USE` (409), `PUR_DUCA_PAID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PUR-025-01 | Voided by another person | A DUCA | One without the void's code, the recorder holding both codes, then another | `403`; `422 JRN_VOID_BY_AUTHOR`; `200` | Rate cleared, entry reversed, a new DUCA accepted | api |
| TC-PUR-025-02 | A cited rate is not voided | A live DUCA | Void its rate (UC-INT-018) | `409 INT_RATE_IN_USE` | — | api |
| TC-PUR-025-03 | The database refuses a void by its recorder or with merchandise billed | A DUCA; a merchandise invoice | The owner voids it | Each refused with its own clause | `import_duca_guard` | database |
| TC-PAY-003-90 | Merchandise is billed | A live invoice with merchandise | Void the DUCA | `409 PUR_DUCA_IN_USE` | See UC-PAY-003 | api |
