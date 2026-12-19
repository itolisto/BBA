### UC-SAL-058: The ledger per associate ("Cédula analítica")

**Goal:** Whoever prepares or audits the store credit sees one associate's whole account: each credit purchase with its Abarrotes and its Souvenirs apart, what was scheduled, what the batches and the outside payments collected and what is still owed.

**Description:** V270 build, track T-AR, slice A2 (designed 2026-12-14; BR-SAL-049, BR-SAL-046; V270's tab "Cédula analítica", L29136-L29179, the plans and the payments applied L29204-L29205, the labels L28998; the user's decision N-34: with this track). It is the "UC-SAL-047 (rev.)" ledger of the task list, numbered here (UC-SAL-047, slice 20f's list, was retired by slice A3). A computed read, one associate at a time, as of a month: every live certified `CREDITO` sale of the associate with its plan (not one slice 20f recovers, until slice A3), its schedule lines (BR-SAL-046) with what each has collected, and the payments the batches applied, one row per batch line. The print on A4 landscape is the web's (the browser's print of the page); the workbook is UC-SAL-059. Served by `sales`.

| Field | Value |
|---|---|
| Primary Actor | Store-credit reader |
| Trigger | The tab "Cédula analítica" of "Descuentos por planilla": the associate picker and the month |

**Preconditions:** Permission `store_credit.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-049, BR-SAL-046, BR-APR-005

**Prototype:** V270 `PlanillaBBA`'s ledger: the employee picker, "Descargar cédula en Excel", "Imprimir / PDF" (L29165-L29179), the plans and the payments applied (L29204-L29205), the purchase labelled Primera, Segunda or Plazo anterior (L28998). Parity table "V270 (`PlanillaBBA`, track T-AR slice A2)".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/store-credit/ledger?month=&customerId=` |
| 2 | System | Validates the parameters (E2): `customerId` required once, a UUID; `month` `YYYY-MM`, not before 2026-01, at most once (default the current month in Guatemala); the customer is the company's and a `SOCIO` (E3) |
| 3 | System | In one read-only transaction reads the associate's live certified `CREDITO` sales with a plan whose `first_month` is on or before `month` (the computation of UC-SAL-050, for this customer), their schedule lines (BR-SAL-046) and, per line, what the receipts of batches (`store_credit_application` of a `CONTABILIZADO` receipt) and the reconciliations' outside amounts collected, oldest line first within each group (BR-SAL-048) |
| 4 | System | Builds per plan the lines of both groups (`group`, `instalment`, `ofInstalments`, `month`, `scheduled`, `paid`, `left`; Abarrotes first), the purchase label (BR-SAL-049) and the plan's holds (BR-SAL-047, `held`: the whole-invoice reasons then the Souvenirs reasons) |
| 5 | System | Reads the payments applied: one row per batch line paid, with its batch month, receipt (`receiptNumber`, `receiptDate`, `receiptStatus`), sale, `group` and `amount`, in the order of batch month, receipt number, sale number, group, line; and totals per group: `scheduled`, `paid` and `due` (the `left` of the lines due on or before `month`) |
| 6 | System | Answers `200` |
| 7 | Web | The associate's header (Código SAP, name), the plans with the Abarrotes and Souvenirs lines apart (the web filters `group`) and their labels, the payments applied, the totals; "Descargar cédula en Excel" (UC-SAL-059) and "Imprimir / PDF" |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `store_credit.read`.

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`: a missing, repeated or malformed `customerId`, a `month` not `YYYY-MM`, before 2026-01 or repeated: `400` with `params.param`. Other parameters are ignored.

**E3: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND`: `404` for a customer that is unknown, another company's (ADR-0004) or not a `SOCIO`.

#### Alternative Flows

**A1: The labels** (at Step 4) (BR-SAL-049): a plan with Souvenirs is labelled in `purchase` `PRIMERA` (turn 1), `SEGUNDA` (turn 2), `NUMBER` (turn 3 or more, the web writes "{n}ª") or `PLAZO_ANTERIOR` (no turn but instalments: set by hand, UC-SAL-057; slice A3 carries no plan from before, so the label comes only from a hand-set plan); a plan with no Souvenirs, or whose Souvenirs are still pending, has `purchase` `null`. The label is per plan, not per line: the Abarrotes lines of a plan are the lines with `group` `AB`.

**A2: What `month` changes** (at Step 3): it cuts the plans (a plan whose first month is after it is not listed) and the `due` totals; `paid` and `payments` are as of now, whatever the month.

**A3: A voided receipt** (at Step 3): a batch receipt that was voided (UC-SAL-010 A4) no longer counts as `paid`: its lines have `left` again, and the payment is still listed, with `receiptStatus` `ANULADO`.

**A4: No plans** (at Step 3): an associate with no credit sale answers `200` with empty `plans` and `payments` and 0 totals. A voided sale is not listed.

#### API Endpoint

`GET /api/v1/store-credit/ledger`: synchronous, read-only. Not a list: one associate's plans, a few dozen at most, so no paging, no sort parameter (plans by sale date, then id; lines Abarrotes first, then by instalment) and no filter other than `month` and `customerId`. **Counts:** none. Volume plan: the customer's plans through `sale_store_credit_customer_idx`, the applications through `store_credit_application`'s key and `receipt_application_sale_idx`. No `If-Match`, no `Idempotency-Key`.

**Sample Response** `200` (invented associate, abridged)

```json
{ "month": "2027-02", "customerId": "0193…", "customerCode": "CLI-000012", "employeeCode": "DEMO-0001", "legalName": "Asociado de Prueba Uno",
  "plans": [ { "saleId": "0193…", "saleNumber": "VTA-2026-000117", "saleDate": "2026-12-20", "purchase": "PRIMERA", "turn": 1,
    "groceries": 150000, "souvenirs": 100001, "other": 0, "instalments": 3, "held": [],
    "lines": [ { "group": "AB", "instalment": 1, "ofInstalments": 1, "month": "2027-01", "scheduled": 150000, "paid": 150000, "left": 0 },
               { "group": "SO", "instalment": 1, "ofInstalments": 3, "month": "2027-01", "scheduled": 33334, "paid": 33334, "left": 0 },
               { "group": "SO", "instalment": 2, "ofInstalments": 3, "month": "2027-02", "scheduled": 33334, "paid": 0, "left": 33334 },
               { "group": "SO", "instalment": 3, "ofInstalments": 3, "month": "2027-03", "scheduled": 33333, "paid": 0, "left": 33333 } ] } ],
  "payments": [ { "batchId": "0193…", "batchMonth": "2027-01", "receiptId": "0193…", "receiptNumber": "REC-2027-000002", "receiptDate": "2027-02-05",
                  "receiptStatus": "CONTABILIZADO", "saleId": "0193…", "saleNumber": "VTA-2026-000117", "group": "AB", "amount": 150000 } ],
  "totals": { "groceriesScheduled": 150000, "groceriesPaid": 150000, "groceriesDue": 0,
              "souvenirsScheduled": 100001, "souvenirsPaid": 33334, "souvenirsDue": 33334 } }
```

**Error codes:** `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-058-01 | The ledger of an associate (BR-SAL-049; with TC-SAL-059-01) | Invented `DEMO-T001` with a first purchase (AB 100000, SO 40000 in 4 instalments); a batch applied with a return of AB 100000 and SO 5000 | `GET ?month=&customerId=`; `customerId` `x`; an unknown id; a user with `sale.read` only | `200`; `400`; `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN` | `purchase` `PRIMERA`, 5 lines (1 of Abarrotes, 4 of Souvenirs); `groceriesScheduled`, `groceriesPaid` 100000, `souvenirsScheduled` 40000, `souvenirsPaid` 5000, `souvenirsDue` 5000; 2 `payments` | api |
| TC-SAL-058-02 | The payments applied, and a receipt voided (A1, BR-SAL-049) | The two associates' batch applied; then another person voids the first associate's receipt | `GET /api/v1/store-credit/ledger?customerId=` before and after the void | `200` | Two payments, ordered by the batch's month, the receipt's number, the sale and the group: each with `batchId`, `batchMonth`, `receiptId`, `receiptNumber`, `receiptDate`, `receiptStatus` `CONTABILIZADO`, `saleNumber`, `group` and `amount` (Abarrotes 100000 first, then Souvenirs 10000); `totals` paid 100000 and 10000 and due 0; after the void both payments stay, `receiptStatus` `ANULADO`, and the lines have `paid` 0 and `left` 100000, `totals` paid 0 and due 100000 and 10000; the other associate's payment stays `CONTABILIZADO` | api |
| TC-SAL-058-03 | Money outside the batches and the holds on the ledger (A2, A3, BR-SAL-047, BR-SAL-049) | The first associate with a sale; an associate with three Souvenirs purchases | `GET` the ledger; an ordinary receipt of 30000; `POST` `OUTSIDE_PAYMENT` 20000 and 10000; `GET`; another receipt; `GET`; the third associate's ledger; `POST` `THIRD_PURCHASE` with 5 instalments; `GET` | `200` | No hold at first; after the receipt `held` is `OUTSIDE_PAYMENT` and `payments` is empty; after the reconciliation the hold is gone, `payments` stay empty and the lines count the outside money as paid (Abarrotes 20000 paid and 80000 left, the first Souvenirs instalment 10000 paid, the second 0; `totals` paid 20000 and 10000, due 80000 and 0); another receipt holds it again; the third purchase's plan has no label, `held` `THIRD_PURCHASE` and no lines, and after the instalments are set its `purchase` is `PLAZO_ANTERIOR`, `instalments` 5, no hold and 5 lines of 8000 | api |
| TC-SAL-058-04 | The month cuts the plans and the amounts due, and defaults to the current one (A4, BR-SAL-049) | A first purchase with its first month the current one, its batch applied; an associate with no credit sale | `GET ?month=` the month before, the current one and two months later; the ledger of the associate with no plan; with no `month`, the clock at 02:00 UTC of the first of the next month; the workbook with no `month` | `200` | The month before the plan lists no plan and `totals` scheduled 0, but `payments` as of now (2); the current month lists the plan with `souvenirsScheduled` 40000, paid 10000 and due 0; two months later the due amount is 20000 for Souvenirs with the same 5 lines; an associate with no plan answers no plan, no payment and every total 0; the default month is Guatemala's, in the answer and in the workbook's file name | api |
| TC-SAL-058-05 | The ledger's parameters, customer, company and permission (E1, E2, E3, E4) | An associate; a second company with its own associate; a customer that is not a `SOCIO` | `GET` with no `customerId`, `x`, or twice; `month` of `2026-13`, `2025-12`, `abc`, `2027-1`, or twice; another parameter; an unknown customer; a customer that is not a SOCIO; the other company's customer and the other company's session; as `sale.read` only; as `store_credit.prepare` only; with no session | `400 QUERY_PARAM_INVALID`; `404 RESOURCE_NOT_FOUND`; `403 AUTH_FORBIDDEN`; `401 AUTH_UNAUTHENTICATED`; `200` | `params.param` names `customerId` or `month`; another parameter is ignored; the `403` carries `params.permission` `store_credit.read` | api |

---
