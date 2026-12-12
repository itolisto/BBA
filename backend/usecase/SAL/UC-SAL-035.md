### UC-SAL-035: See a sale's fiscal note

**Goal:** A reader sees one note whole: its sale, lines, DTE, round and entry.

**Description:** Designed and built with slice 15d stage 2. Answers the note's fields: `number`, `type`, `status`, the sale (`saleId`, `saleNumber`), the customer and the receiver copied from the sale, `reasonKind` and `reason`, `noteDate`, `base`, `vat`, `total`, `refundForm`, the `lines` (`saleLineNo`, `quantityReturned`, `amount`, `base`, `vat`), `fel` (`status`, `series`, `number`, `uuid`, `certifiedAt`, `bookDate`, `rejectCode`, `cancelRefusalCode`), who requested, authorised, rejected and cancelled it and when, `entryId` and `entryNumber`, `voidableUntil` (the last day of the note's month while it is cancellable) and `version`.

| Field | Value |
|---|---|
| Primary Actor | Holder of `sale.read` |
| Trigger | A row of UC-SAL-034, or the link of a message |

**Preconditions:** Permission `sale.read`; the note is the company's (another company's answers `404`, ADR-0004).

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-038, BR-APR-005

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/sale-notes/{id}` |
| 2 | System | Reads the note, its lines and its entry |
| 3 | System | Answers `200` with the note and `ETag` its version |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (403, BR-APR-005). **E2: Unknown or another company's** `RESOURCE_NOT_FOUND` (404).

#### API Endpoint

`GET /api/v1/sale-notes/{id}`: synchronous. `@RequiresPermission("sale.read")`.

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-035-01 | The page of an authorised note, and of another company's | An authorised note | `GET` as a reader; as company B | `200`; `404` | The sale, the entry number, the DTE (in TC-SAL-034-01) | api |
