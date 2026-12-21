### UC-PRL-050: Lotes de nómina: the runs waiting for payment and the paid ones

**Goal:** Treasury sees every payroll batch in one list: what waits to be paid, and what was paid, how, from which bank and under which reference.

**Description:** T-PRL P1 (N-42; V270's "Lotes de nómina" in Tesorería). A `payroll` read, because `treasury` sits below `payroll` and needs nothing of it (UC-TRE-045..049 stay unused). Offset-paged list of runs in `CERRADA` (waiting for payment) and `PAGADA`, and, from T-PRL P2 (built 2026-12-14), the `APROBADA` runs of kind `ANTICIPO`, which wait for payment too (they are never `CERRADA`; R-44): an advance has no `plEntryNumber`, its payment's `entryNumber` once paid, and its payment's void returns it to `APROBADA`, among the waiting. The same runs make the "to pay" line of "Por atender" (UC-REP-004). Each row: the run's `id` and `number`, `kind`, the period (`start`, `end`), `status`, `netTotal` (cents), the method split (`transferTotal`, `transferCount`, `chequeTotal`, `chequeCount`), and, from the live payment, the `bankAccount` (`id`, name), `transferReference`, the payment's `date` and `entryNumber` (the payment's entry EG); the run's own entry PL (`plEntryNumber`). A waiting run has no payment: its split is computed from each employee's method now (the method is read at payment, so it is a forecast until then) and its bank, reference, date and payment entry are `null`. A payment voided returns its run to `CERRADA`, so it appears among the waiting ones again. Filters `status` (`CERRADA`, `PAGADA`, and from P2 `APROBADA`, which answers only `ANTICIPO` runs), `kind`, `year` (the period's); default sort `-number`, then id; sortable `number`, `periodStart` (each served by the runs' index that starts with `tenant_id`; no index is added for the totals). No per-employee figure: the list shows totals only, so it is gated by `payroll.pay` or `payroll.read` like UC-PRL-043.

**T-PRL-RUN RUN-1 (2026-12-19; V338 L14546, L14553).** "Lotes de pago" lists **lots**, not runs: each row is a lot with its `number`, `status` (`POR_PAGAR`, `PAGADO`), run, cut, `amount`, the method split, the bank, the transfer reference, the payment's date, the entries' numbers (NOM and PROV) and, for a lot of a held case, its case. Filters `status`, `kind`, `year`, `runId`; default sort `-number`, then `id`; sortable `number`, `periodStart`. An `ANULADO` lot is not listed. A legacy `CERRADA` run unpaid is listed as a lot-less row, as built. The endpoint stays `GET /api/v1/payroll/batches`; "Por atender" counts the lots to pay (`PAYROLL_LOT_TO_PAY`, UC-REP-004).

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | Opens "Lotes de nómina" (menu entry `payroll-batches`, group "Tesorería") |

**Preconditions:** Permission `payroll.pay` or `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Entities:** reads `payroll_run`, `payroll_payment` and `payroll_payment_cheque`, and `payroll_employee.payment_method` for a waiting run; no table of its own.

**Rules:** BR-PRL-033, BR-PRL-021, BR-APR-005, BR-PRL-051

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web): lots in the list; TC-PRL-050-11. Before RUN-1: The advances: backend built 2026-12-14 (T-PRL P2; web built 2026-12-15, stage 3: the status filter offers "Autorizada", the advance's row reads "Anticipo quincenal" and "Pagar" opens it; TC-PRL-050-10): an `APROBADA` `ANTICIPO` run is in the list (the default, and the filter `status=APROBADA`, answer advances only), its split all by transfer, `plEntryNumber` null; "Por atender" counts it for a payer who is none of its preparer, reviewer and approver and no longer counts it among the runs to close; TC-PRL-050-09. Implemented (T-PRL P1; backend stage 2, 2026-12-14; web stage 3, 2026-12-15: "Lotes de nómina", menu entry `payroll-batches` in Tesorería through `MenuEntry.group`, route `/nomina/lotes` for `payroll.pay` or `payroll.read`, the filters `?estado=&tipo=&anio=`, the sort `?orden=` and the page `?pagina=` in the URL, "Pagar" opening the run for `payroll.pay`). `PayrollBatchController`, `PayrollBatchService` (`@AuthenticatedOnly`, the service refuses a session with neither `payroll.pay` nor `payroll.read`). One query pages the runs with their live payment and both entries; the waiting runs' split is one aggregate per page over the run's lines and each file's current `payment_method`, the paid ones' from `payroll_payment.transfer_amount` and `payroll_payment_cheque`; the bank's name through `treasury.api.BankAccounts`. TC-PRL-050-01..06 (`PayrollRunApiTest`); TC-PRL-050-07 and TC-PRL-050-08 on screen (`payroll.batches.spec.ts`).

**Prototype:** V270's "Lotes de nómina" list (N-42, the register): the treasury's list of batches with their method and reference.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/batches` with the filters |
| 2 | System | Reads the tenant's `CERRADA` and `PAGADA` runs with their live payment, computes the waiting runs' split |
| 3 | System | `200` with the page |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`; the holder of neither `payroll.pay` nor `payroll.read` |

**E2: Invalid query** (at Step 1) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: a `status` other than `CERRADA`, `PAGADA` or `APROBADA`, a `year` that is not a number, a sort field outside the whitelist |

#### API Endpoint

`GET /api/v1/payroll/batches`: synchronous; offset paging; filters `status`, `kind`, `year`; default sort `-number`, then `id`; sortable `number`, `periodStart`. `ETag` none (a list).

**Counts:** `COUNT` (a few dozen runs a year, as UC-PRL-018).

```json
{ "items": [ { "runId": "0193…", "number": "NOM-2026-000012", "kind": "ORDINARIA", "period": { "start": "2026-12-01", "end": "2026-12-15" },
  "status": "PAGADA", "netTotal": 18250000, "transferTotal": 17400000, "transferCount": 40, "chequeTotal": 850000, "chequeCount": 2,
  "bankAccount": { "id": "0193…", "name": "Banco Industrial 01" }, "transferReference": "TR-0015", "paymentDate": "2026-12-16",
  "entryNumber": "EG-2026-000231", "plEntryNumber": "PL-2026-000012" } ], "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-050-01 | Waiting and paid, default order | A closed run, a paid run with two cheques, a draft and an approved run | `GET` | `200` | Only `CERRADA` and `PAGADA` rows, `-number` then id; the paid row's `netTotal` = `transferTotal` + `chequeTotal`, `chequeCount` 2, its bank, reference, date and entry; the waiting row's payment fields `null` | api |
| TC-PRL-050-02 | Method split of a waiting run | A closed run with one `CHEQUE` employee | `GET` | `200` | `chequeCount` 1 and `chequeTotal` the employee's net; the split follows a change of the employee's method | api |
| TC-PRL-050-03 | A voided payment | A paid run whose payment is voided | `GET` | `200` | The run `CERRADA` among the waiting, its payment fields `null` | api |
| TC-PRL-050-04 | Filters and invalid query | Runs of two years | `status=PAGADA`; `year=2026`; `sort=foo`; `status=BORRADOR` | `200`, `200`, `400`, `400` | `SORT_FIELD_INVALID`; `QUERY_PARAM_INVALID` | api |
| TC-PRL-050-05 | Permission | A holder of `payroll.pay` only; a holder of `payroll.read` only; neither | `GET` each | `200`, `200`, `403` | | api |
| TC-PRL-050-06 | Another tenant | Runs of company B | Company A lists | `200` | None of B's rows | api |
| TC-PRL-050-07 | On screen | Treasury opens "Lotes de nómina" | The list; the status filter | Waiting and paid rows with their split; "Pagar" opens the run | | e2e |
| TC-PRL-050-08 | A reader of payroll without payment, a user with neither | A holder of `payroll.read` only; a holder of neither | Opens "Lotes de nómina" | The first sees the list without "Pagar"; the second is refused | | e2e |
| TC-PRL-050-09 | The advances (T-PRL P2) | An `APROBADA` `ANTICIPO` run, a paid one, an `APROBADA` `ORDINARIA` run and a closed run | `GET`; `status=APROBADA`; the paid advance's payment voided | `200`, `200`, `200` | The unpaid advance among the waiting with its split and no payment fields; the paid one with its bank, reference, date and `entryNumber`, no `plEntryNumber`; `status=APROBADA` lists the advance only, never the `ORDINARIA` run; the voided advance back among the waiting | api |
| TC-PRL-050-10 | The advance on screen (T-PRL P2) | Treasury opens "Lotes de nómina" with an approved advance | The list; "Pagar" | The advance row with kind "Anticipo"; the run opens | | e2e |
| TC-PRL-050-11 | Lots, not runs (RUN-1) | A run with a paid first lot and an unpaid complementary lot; a legacy closed run unpaid | List | `200` | Three rows: `LOT-2026-000001` `PAGADO`, the complementary lot `POR_PAGAR`, the legacy row; the dropped lot absent; the split, bank and reference from the payment | api |

---
