### UC-ASO-032: The loan products, with their terms, seasons and bases

**Goal:** Know what the association lends: each product's term, repayment, season, default maturity and day base.

**Description:** The four products of BR-ASO-011, in a fixed order (`FINANCIAMIENTO`, `EXTRAFINANCIAMIENTO`, `BONO14`, `AGUINALDO`), each with `product`, `repayment` (`INSTALMENTS` or `SINGLE_PAYMENT`), `minTermMonths` and `maxTermMonths` (null for a single payment), `methods` (the methods the product takes: the four instalment ones, or `UNICO`), `seasonMonths` (the months, 1-12, a single payment may be disbursed in; null for an instalment product), `defaultMaturity` (`{month, day}`, null for an instalment product) and `dayBases` (`[365, 360]` for a single payment, null otherwise). The list is code, not data (BR-ASO-011): nothing is stored and it changes only with a release. No filter, sort or pagination (four fixed rows).

| Field | Value |
|---|---|
| Primary Actor | Any association user (`association_member.read`) |
| Trigger | The loan simulator opens |

**Preconditions:** Permission `association_member.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-ASO-011

**Prototype:** V338's association layer (`ASOC338` L40634, L40845, L42438, the list `docs/decisions/lists/v338/T-ASOC.md`, "S3: Loan engine and simulator").

**Counts:** none (four fixed rows).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Web sends `GET /api/v1/association/loan-products` |
| 2 | System | System runs the checks of "Every authenticated request" |
| 3 | System | System answers `200` with the four products |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` (the administrator is refused alike) |

#### Alternative Flows

none.

#### API Endpoint

`GET /api/v1/association/loan-products`: synchronous; four fixed rows, no pagination, filter or sort. Body: none.

**Counts:** none (four fixed rows).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `ASO_NOT_ENABLED` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-032-01 | The four products | none | `GET` | `200` | In order; `FINANCIAMIENTO` 13-60 and `EXTRAFINANCIAMIENTO` 1-12 with the four instalment methods; `BONO14` months 12 and 1-6, maturity 14 July; `AGUINALDO` months 7-11, maturity 15 December; day bases 365 and 360 for the two | api |
| TC-ASO-032-02 | Permission and gate | A user without the permission; a company with no settings | `GET` | `403`; `409` | `AUTH_FORBIDDEN` with `params.permission`; `ASO_NOT_ENABLED` | api |
| TC-ASO-032-03 | The simulator offers the products | The simulator open | Choose each product | Screen | Term bounds, seasons and the maturity field follow the product (the term for the instalment products, the maturity and the base for the single payments; `aso.simulator.spec.ts`) | e2e |

---
