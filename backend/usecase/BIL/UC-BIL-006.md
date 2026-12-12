### UC-BIL-006: See a pre-invoice

**Goal:** A reader sees what a pre-invoice bills and why: contracted against verified hours per post, the rate, the coverage, the extras and the rentals.

**Description:** The pre-invoice with its lines as generated or corrected, and beside them what holds now: the rate in force at the period's end (`rateNow`, so a rate changed since shows before emission refuses it, UC-BIL-010 E3) and the verified hours now.

| Field | Value |
|---|---|
| Primary Actor | Reader (`billing.read`) |
| Trigger | A row of "Pre-facturas" |

**Preconditions:** Permission `billing.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-BIL-001, BR-BIL-008, BR-APR-005

**Prototype:** V231 `btBillingPanel` L16708 (the draft's detail).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/billing/bills/{id}` |
| 2 | System | Finds the pre-invoice of the tenant (E2); reads its lines, its extras, the rates in force at the period's end (`CustomerContracts`) and the verified hours now (`VerifiedHours`) in one transaction, read-write because `VerifiedHours` holds payroll's periods `FOR SHARE` (as built in 21a); it writes nothing |
| 3 | System | Answers `200` with the pre-invoice's shape, `lines` (`lineNo`, `kind`, `contractLine` `{ id, number, description, schedule }`, `contractedHours`, `verifiedHours`, `reliefHours`, `extraHours`, `billableHours`, `verifiedHoursNow` (built in 21a: a post's verified hours now, null for a rental), `rate`, `rateNow`, `amount`, `base`, `vat`, `correctionReason`), `extras` (UC-BIL-001's shape) and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `billing.read` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not an id, or not a pre-invoice of the tenant: `404` |

#### Alternative Flows

**A1: The page** (Web)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Per post "Contratadas", "Verificadas" (with "de ellas relevo"), "Facturables", "Tarifa", "Monto"; a rate that moved marked "Tarifa cambió: Q …"; the actions the status and the user's permissions allow ("Corregir", "Reconstruir", "Revisar", "Emitir", "Descartar"); an emitted one links to its sale for `sale.read` |

#### API Endpoint

`GET /api/v1/billing/bills/{id}`: synchronous. `ETag` is the version.

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-BIL-006-01 | Lines and what moved | TC-BIL-004-02's pre-invoice; then post A's rate changed from the 10th | See it before and after | `200` | The lines as generated; `rateNow` equal, then the new rate; the relief hours inside the verified | api |
| TC-BIL-006-02 | Tenancy and permission | Company A's pre-invoice | As B; not an id; without `billing.read` | `404`; `404`; `403` | | api |
| TC-BIL-006-03 | On screen | TC-BIL-004-01's pre-invoice | Open it | Its page | The posts with "Contratadas", "Verificadas", "Facturables" and the total | e2e |
