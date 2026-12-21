### UC-ASO-080: "Integración contable": the movements to post, and those posted, with their lines

**Goal:** Show the accountant the association's savings records, manual payments and applied lots that wait for their entry (or have it), with the lines each would post.

**Description:** `GET /api/v1/association/postings?state=&kind=&month=&page=&size=&sort=`. The permission is `association_entry.read`. One list of **three kinds of movement** (`kind`): `SAVING` (a live `REGISTRADO` savings record, dated by its date), `PAYMENT` (a live manual payment, dated by its paid date; **a lot's own `LOTE` payments are never listed**) and `LOT` (an `APLICADO` lot, dated by its applied return's payroll entry date), each with its number, date, total (a saving's parts' absolute sum, a payment's amount, a lot's applied total), the member (a lot has none), the version and its `state`: `UNPOSTED` (the default) or `POSTED`. A movement with a total of zero is not listed (nothing to post). **Lines:** an unposted movement carries the lines it would post (`role`, `side`, `amount`, the account resolved from the defaults when it has one, `fixed` for a payment's or a lot's capital line, whose account is the loan's stored receivable account and cannot be changed); the counterpart's account is empty when it has no default (BR-ASO-029), so the web asks for it. A posted one carries its entry (`id`, `number`, `date`) and the entry's own lines, with who posted it and when. **Filters (a whitelist):** `state`, `kind` (`SAVING`, `PAYMENT`, `LOT`) and `month` (`YYYY-MM`, the month of the movement's date). **Sort:** `date`, `number`, `total`, `postedAt`; default `date` ascending, then the kind and the id. **Pagination:** offset (`page`, `size` up to 200, 50 by default) with `hasNext` and no total.

| Field | Value |
|---|---|
| Primary Actor | A holder of `association_entry.read` (provisional: `CONTADOR`, `AUDITOR`, `ADMIN`) |
| Trigger | The "Integración contable" tab |

**Preconditions:** Permission `association_entry.read`; the company is an association.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-029, BR-ASO-002

**Prototype:** V338's "Integración contable" (`ASOC338` L41126-41160, checked 2026-12-20: the queue L41126-41160, the counterpart L41147, a payroll saving L41129, a payment L41134-41135, a lot L41137-41139, the reference L41156, a closed month L10935-10937 and L40419-40428). **Deliberate:** a paged API with `hasNext`; the lot is one movement; the counterpart is a chart account chosen by the poster, not a treasury bank account (provisional, BR-ASO-029).

**Counts:** none (hasNext): the queue is read by `UNION ALL` of three partial indexes (`association_*_unposted_ix`, `association_*_posted_ix`); the close check counts the same rows (UC-PER-006).

**Implementation Status:** Backend built (T-ASOC S6 stage 1, 2026-12-20): controller, service, api tests `TC-ASO-080-*`. Web pending.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/association/postings?state=UNPOSTED&month=2026-12` |
| 2 | System | Runs the checks of "Every authenticated request", the association's gate and reads the list parameters |
| 3 | System | Reads `size + 1` movements of the three kinds by the sort, then the kind and the id |
| 4 | System | Resolves each movement's lines (the proposal, or the entry's own) and its accounts' codes and names |
| 5 | System | Answers `200` with the items and `page.hasNext` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_entry.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: A bad list parameter** (at Step 2) `SORT_FIELD_INVALID`, `QUERY_PARAM_INVALID`, `PAGE_SIZE_INVALID` (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: a sort field out of the four; a `state`, `kind` or `month` outside its values, repeated, or an unknown parameter (`QUERY_PARAM_INVALID`, `params.param`); a size over 200 |

#### Alternative Flows

**A1: A lot's payments** (at Step 3) (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The lot is listed once; its `LOTE` payments never are, and the close check does not count them singly either |

**A2: A posting voided** (at Step 3) (BR-ASO-029)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The movement is `UNPOSTED` again, its version one more, in the same place of the queue |

#### API Endpoint

`GET /api/v1/association/postings?state=&kind=&month=&page=&size=&sort=`: synchronous. Offset pagination, `hasNext` and no `total`; filter whitelist `state`, `kind`, `month`; sort whitelist `date`, `number`, `total`, `postedAt`, default `date` ascending then kind and id. No `If-Match`, no `Idempotency-Key`.

**Sample Response** `200` (invented data)

```json
{ "items": [ { "kind": "SAVING", "id": "0193d0a0-5a00-7a10-8c01-000000000601", "number": "AH-2026-000012", "reference": "AS-AH-2026-000012", "date": "2026-12-15",
               "total": 60000, "state": "UNPOSTED", "memberId": "0193d0a0-5a00-7a10-8c01-000000000101", "memberNumber": "ASO-2026-000003", "memberName": "Asociado demo 3", "version": 1,
               "lines": [ { "role": "SAVINGS_ORDINARY", "side": "CREDIT", "amount": 30000, "accountId": "0193d0a0-5a00-7a10-8c01-000000000a01", "accountCode": "2101", "accountName": "Ahorro ordinario", "fixed": false },
                          { "role": "EMPLOYER_CONTRIBUTION", "side": "CREDIT", "amount": 30000, "accountId": "0193d0a0-5a00-7a10-8c01-000000000a02", "accountCode": "2103", "accountName": "Aporte patronal", "fixed": false },
                          { "role": "COUNTERPART", "side": "DEBIT", "amount": 60000, "accountId": "0193d0a0-5a00-7a10-8c01-000000000a03", "accountCode": "1105", "accountName": "Cuentas por cobrar al empleador", "fixed": false } ] } ],
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `ASO_NOT_ENABLED` (409), `SORT_FIELD_INVALID` (400), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-080-01 | The queue of the three kinds | A live saving, a manual payment, an applied lot with two `LOTE` payments, a voided saving | `GET` | `200` | The three movements `UNPOSTED` with their lines; the lot once and its payments not listed; the voided saving not listed | api |
| TC-ASO-080-02 | Posted and filters | One movement posted, others not | `?state=POSTED`; `?kind=PAYMENT`; `?month=` | `200` | Only the posted one with its entry and its lines; only payments; only that month's movements | api |
| TC-ASO-080-03 | Default order, a tie and paging | Three movements of the same date; more than a page | `GET`; `?sort=-total`; `?size=2&page=2` | `200` | Date ascending then kind and id; total descending; no row repeated or skipped; `hasNext`, no `total` | api |
| TC-ASO-080-04 | Invalid values | None | `?sort=member`; `?state=ALL`; `?kind=X`; `?month=2026-13`; `?foo=1`; `?size=201` | `400` | `SORT_FIELD_INVALID` with `params.field`; `QUERY_PARAM_INVALID` with `params.param`; `PAGE_SIZE_INVALID` | api |
| TC-ASO-080-05 | Permission, gate and tenant | A user without `association_entry.read`; a company without settings; two companies | `GET` as each | `403`; `409`; each sees its own | `AUTH_FORBIDDEN` with `params.permission`; `ASO_NOT_ENABLED`; no movement of the other company | api |
| TC-ASO-080-06 | The proposal | A payroll saving and a deposit; a payment of a loan with its disbursement; defaults set but the counterpart's | `GET` | `200` | A payroll saving's counterpart is `EMPLOYER_RECEIVABLE`; a deposit's and a payment's counterpart has no account; the payment's capital line is `fixed` with the loan's receivable account | api |
| TC-ASO-080-20 | The tab on screen | Unposted movements | Open "Integración contable" | Screen | The queue with its lines and the counterpart to choose (`aso.ledger.spec.ts`; web pending) | e2e |

---
