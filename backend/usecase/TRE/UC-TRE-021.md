### UC-TRE-021: List a statement's book items

**Goal:** The treasurer sees what the books hold for the bank account that the bank's lines are matched with.

**Description:** Returns the book items of the statement's bank account (BR-TRE-011) dated on or before its month end: by default the unmatched ones, any date (an October cheque still pending shows in November); with `matched=true` those matched in this statement. Each item names its entry, its document, its bank reference and party (through `treasury.api.BookItemDetails`), its amount with sign and its match. A voided entry's line and its reversal's are left out, unless inside a live match (UC-TRE-011 A2).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens the "Pendientes" or "Conciliadas" tab of a statement |

**Preconditions:** Permission `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-011, BR-APR-005

**Revision, slice 14a (2026-12-10):** A posted supplier payment's book item shows its bank amount (`bank_amount`, the total less the ISR withheld), the amount its bank credit carries; a payment to SAT's book item shows its BancaSAT reference (empty until UC-PAY-024 completes it) and the party "SAT" (`BookItemDetails`, implemented by `purchasing`). UC-TRE-022 scores on the reference unchanged.

**Prototype:** the sketch's "ERP · CUENTA POR COBRAR" and "ERP · CUENTA POR PAGAR" rows with a document's number and its partner (`reconciliation` L5340, L5345): designed here.

**Revision 14b stage 1** (2026-12-11, UC-PAY-025): each item adds `lot`, the bank's lot of an ACH or electronic supplier payment once completed (null for every other document); its `bankReference` is the payment's current reference, completed after posting or not.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/bank-statements/{id}/book-items` |
| 2 | System | Validates the parameters; reads the statement and its bank account's ledger account; reads `account_book_lines(account, month end)` anti-joined with the live match items (or joined with this statement's), ordered, one page plus one row; asks `BookItemDetails` of each module for the page's documents |
| 3 | System | Answers `200` with the page |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `bank.read` |

**E2: Invalid parameters or not found** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, `matched` not `true` or `false`, `q` over 50, a malformed `from` or `to`, a `page` whose rows lie past the first 10 000 (`QUERY_PARAM_INVALID` on `page`, as UC-TRE-016; fix round of 10a, security review LOW-5); a sort outside the whitelist; `size` above 200. The statement unknown or another tenant's: `404` |

#### Alternative Flows

**A1: Filters** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `matched`, `from` and `to` (the entry's date), `q` (the entry's number, reference and concept, ignoring case and accents), `amount` (exact cents, signed) |

#### API Endpoint

`GET /api/v1/bank-statements/{id}/book-items`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `matched`, `from`, `to`, `q`, `amount`. Sortable fields: `date`, `amount`; default `date` ascending, then the entry's posting order, the line number. Served by the ledger's `journal_entry_line_account_book_idx (tenant_id, account_id, entry_date, posting_seq, line_no)` through `account_book_lines`, and `bank_match_item_line_uq (tenant_id, entry_id, line_no) WHERE active` for the anti-join.

**Counts:** none (`hasNext`): the unmatched items of an account are few in a reconciled account, but the first months may hold many, and the screen shows the totals from UC-TRE-019.

**Sample Response** `200`, one item

```json
{ "items": [ { "entryId": "0193d0b1-2c00-7a10-8c01-000000000e09", "lineNo": 2, "entryNumber": "EG-2026-000014", "date": "2026-11-02",
               "type": "EG", "origin": "PURCHASING", "document": { "type": "SUPPLIER_PAYMENT", "id": "…" }, "reference": "PAG-2026-000009",
               "bankReference": "123", "party": "Distribuidora La Fe, S.A.", "concept": "Pago a proveedor", "description": null,
               "amount": -849600, "entryStatus": "POSTED", "counterpartEntryId": null, "match": null } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-021-01 | What is a book item | On the bank account's ledger account: a bank movement; a voided one and its reversal; a payment; a receipt; a deposit; a manual entry; a payment dated after the month end; a line of another account | `GET` | The live movement, the payment, the receipt, the deposit and the manual entry | The voided pair, the later payment and the other account are absent; signs: the payment below zero; `bankReference` and `party` from the documents' modules; a manual entry's `document` `null` | api |
| TC-TRE-021-02 | Default order, tie, filters | Five items on three dates, two in one entry's order; one matched in this statement | none; `matched=true`; `amount=-849600`; `q=PAG-2026`; `sort=-amount`; `size=2&page=2` | Date, posting order, line; the matched one only with `matched=true` | No row repeated or skipped across pages | api |
| TC-TRE-021-03 | Invalid parameters, isolation, permission | A statement of tenant A | `sort=party`; `matched=si`; `foo=1`; as B; as a user without `bank.read` | `400` each (`SORT_FIELD_INVALID` with `allowed` `["date","amount"]`); `404`; `403`; a `page` past the first 10 000 rows `400 QUERY_PARAM_INVALID` on `page` (fix round of 10a) | | api |
