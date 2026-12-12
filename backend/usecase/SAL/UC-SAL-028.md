### UC-SAL-028: See a customer note

**Goal:** A reader sees one note whole: its customer, accounts, applications, approval round and entry.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036). An abono lists its applications (the documents it lowers, with their balances now); a cargo shows its open `balance` (its amount less what posted receipts and abonos applied) and the fee case's return and bank movement. A posted note shows its entry and, once voided, the reversal, the reason, the date and the person.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager (holder of `receipt.read`) |
| Trigger | A row of UC-SAL-027, or the link of a message |

**Preconditions:** Permission `receipt.read`.

**Postconditions (Success):** Nothing changes. `ETag` is the note's `version`.

**Rules:** BR-SAL-036, BR-SAL-037, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/customer-notes/{id}` |
| 2 | System | Reads the note and, in the same read-only transaction, its applications, its round (who requested, who decided, a rejection's reason) and its entries |
| 3 | System | Answers `200` with the note, `applications` and `balance` filled, and the `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `receipt.read`.

**E2: Not found** [api] `RESOURCE_NOT_FOUND` (ADR-0004): an unknown id, another company's or not a UUID: `404`.

#### API Endpoint

`GET /api/v1/customer-notes/{id}`: synchronous. `@RequiresPermission("receipt.read")`.

**Sample Response** `200`, `ETag: "2"`:

```json
{ "id": "…", "number": "NRC-2026-000004", "status": "CONTABILIZADA", "kind": "ABONO", "customer": { "id": "…", "code": "CLI-2026-000012", "legalName": "…" },
  "noteDate": "2026-12-10", "dueDate": null, "amount": 50000, "branch": { "id": "…", "code": "0101", "name": "…" },
  "counterAccount": { "id": "…", "code": "612010199", "name": "…" }, "reason": "Descuento pactado con el cliente",
  "round": { "id": "…", "requestedBy": { "id": "…", "name": "…" }, "decidedBy": { "id": "…", "name": "…" } },
  "entry": { "id": "…", "number": "AJ-2026-000007", "status": "POSTED" },
  "applications": [ { "lineNo": 1, "documentType": "SALE", "documentId": "…", "number": "VTA-2026-000031", "total": 120000, "balance": 70000, "amount": 50000 } ],
  "version": 2 }
```

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-028-01 | An abono and a cargo | A posted abono of two sales; a posted cargo collected in part | `GET` each | `200` with `ETag` | The abono's applications with their balances; the cargo's `balance` and `applications` empty; the entry's number | api |
| TC-SAL-028-02 | The fee case | A fee cargo | `GET` it | `200` | `fee` with the return, its receipt number and the movement | api |
| TC-SAL-028-03 | Not found, permission, tenancy (E1, E2) | A note of company A | An unknown id; a reader without `receipt.read`; company B's reader | `404`, `403`, `404` | `params.permission` `receipt.read` | api |
