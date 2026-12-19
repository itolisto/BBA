### UC-ASO-026: The month's savings records ("Ahorro por planilla"; flagged first)

**Goal:** List the savings records of a month, with the flagged ones first, so the person in charge reviews the differences.

**Description:** Filters: `month` (`YYYY-MM`) and `kind` (`PLANILLA`, `DEPOSITO`, `RETIRO`), each optional, each once. Each row is the record with its member (id, number, name). Sortable: `flagged`, `date`, `number`, `name`; default sort: flagged first, then the latest date, then the highest number (`-flagged,-date,-number`), then id. Offset pages. The answer also carries `totals` (ordinary, extraordinary, employer) of the `REGISTRADO` records that match the filters, whatever the page, and `page.total`. Void records are listed (with their status) and count for nothing in the totals. Read-only.

| Field | Value |
|---|---|
| Primary Actor | Association user (`association_member.read`) |
| Trigger | "Ahorro por planilla" |

**Preconditions:** Permission `association_member.read`.

**Postconditions (Success):** Nothing is written.

**Rules:** BR-ASO-007

**Prototype:** V338's association layer (`ASOC338`, the list `docs/decisions/lists/v338/T-ASOC.md`, "S2: Savings and contributions"): ported with the deliberate changes of its "V338 parity notes".

**Counts:** COUNT (justified: filtered by month there is at most one payroll record per member, so the count is bounded by the membership; `page.total`). The totals are aggregated in SQL, never summed from the page.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET .../savings?month=2026-03&kind=PLANILLA` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System reads the page, the total count and the totals under the same filters |
| 4 | System | System answers `200` with `items`, `page` and `totals` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

**E3: Invalid filter or sort** (at Step 2) `QUERY_PARAM_INVALID, SORT_FIELD_INVALID, PAGE_SIZE_INVALID` (BR-ASO-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` (a month not `YYYY-MM`, a kind outside the list, a filter given twice, an unknown parameter; a sort field outside the whitelist; a size over 200) |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/association/savings?month=&kind=&page=&size=&sort=`: offset pagination (`page`, `size` up to 200); filter whitelist `month`, `kind`; sort whitelist `flagged`, `date`, `number`, `name`, default `-flagged,-date,-number`, then the record's id. No `Idempotency-Key`, no `If-Match`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `ASO_NOT_ENABLED` (409), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-026-01 | The month's records, flagged first, with totals | A month with two unflagged payroll records, one flagged, one deposit, one voided payroll record | `GET ?month=<month>` | `200` | The flagged record is first, then by the latest date and number; the member's number and name are on each row; `totals` count only `REGISTRADO` records; `page.total` counts all | api |
| TC-ASO-026-02 | Filter by kind and month | Records in two months | `?month=<month>&kind=PLANILLA`; `?kind=RETIRO`; no filter | `200` | Only the matching records; the totals follow the filters | api |
| TC-ASO-026-03 | Default order with a tie, an invalid sort, filters | Two records of one date | `GET`; `?sort=-name`; `?sort=amount`; `?month=2026-3`; `?kind=OTRO`; `?month=a&month=b`; `?size=201`; `?page=2&size=1` | `200`; `200`; `400`; `400` | Ties break by id; `SORT_FIELD_INVALID` with `params.field`; `QUERY_PARAM_INVALID` with `params.param`; `PAGE_SIZE_INVALID`; `hasNext` true on page 1 of 2 | api |
| TC-ASO-026-04 | Permission and tenant | Two companies | A holder of `association_saving.create` only; another company's reader | `403`; no foreign rows | `AUTH_FORBIDDEN`; the list holds only the caller's records | api |
| TC-ASO-026-05 | The month's list on screen | A month with a flagged record | Open "Ahorro por planilla" for the month | Screen | The flagged record is first, marked, with its reason; the totals are shown (`aso.savings.spec.ts`) | e2e |

---
