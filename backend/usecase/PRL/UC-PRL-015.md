### UC-PRL-015: Validate a period's novedades

**Goal:** The operations head confirms a period's attendance and novedades; they freeze and become the verified hours payroll pays and billing bills (c-123 a).

**Description:** Slice 20c. At the period's version, while `ABIERTO` or `REABIERTO`, by a holder of `payroll.validate` who is none of the period's `contributors` (BR-PRL-023; the validation guard checks it in the database too). The period turns `VALIDADO` with who and when; its rows and novedades are frozen by their guards. From then `payroll.api.VerifiedHours` answers its hours (per guard, contract line and day). A period with no row and no novelty may be validated (a month of administrators alone).

**T-PRL P3 (N-40, R-37; built 2026-12-15).** The period's answer, and the validation's, show the validator the days of each employee's approved `AUSENCIA_SIN_GOCE` and `SUSPENSION` documents inside the period (`documentDays`, in thousandths, with the document ids): the run adds them to `AUSENCIA_DIAS` when it computes (UC-PRL-017), the novelty row is never written, so the validator sees them again beside the novedades they confirm (BR-PRL-023, BR-PRL-047). No document is approved for a period once it is `VALIDADO` (UC-PRL-058, E5); a pending one is not counted until approved.

| Field | Value |
|---|---|
| Primary Actor | Operations head (`payroll.validate`) |
| Trigger | "Validar novedades" on the period |

**Preconditions:** Permission `payroll.validate`.

**Postconditions (Success):** The period `VALIDADO`, one version up; an `audit_event` `payroll_period.validate` with its counts.

**Rules:** BR-PRL-023, BR-PRL-047

**Implementation Status:** Revised, backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-18, V270 parity: the attendance screen's section "Días de documentos del personal" lists, for the chosen period, each employee's days of approved suspension and unpaid-absence documents (`documentDays`: the code, the days, the number of documents) with a note that the run adds them to the absences and they are no novedades, or says that nobody has any; e2e TC-PRL-015-06; `PayrollPeriodService` answers `documentDays` (`StaffDocumentService.approvedDays`); TC-PRL-015-05 in `PayChangeApiTest`). As built before it: built (backend and web, slice 20c, 2026-12-11).
**Prototype:** "Jefatura valida" (`PLANS27` L14828); V231's attendance shows a static "VALIDADO" mark.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/periods/{id}/validate` with `If-Match` |
| 2 | System | Locks the period; compares the version; checks the status and the caller against the contributors |
| 3 | System | Updates it `VALIDADO`; writes the audit event |
| 4 | System | `200` with the period and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.validate` |

**E3: Not open** (at Step 2) `PRL_PERIOD_STATUS_INVALID` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Already `VALIDADO`: `409`, `params.status` |

**E4: A contributor** (at Step 2) `PRL_VALIDATOR_IS_CONTRIBUTOR` (BR-PRL-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`; ADMIN included |

**E5: Not found, stale** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412`; `428` |

#### API Endpoint

`POST /api/v1/payroll/periods/{id}/validate`: synchronous, no body. **`If-Match` required.**

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `PRL_PERIOD_STATUS_INVALID` (409), `PRL_VALIDATOR_IS_CONTRIBUTOR` (403), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-015-01 | Validated; the rows frozen | An imported period; a validator who did nothing in it | Validate; then a correction, a novelty and an import | `200`; then `409` three times | `VALIDADO` with who and when; `VerifiedHours` answers its hours; the guards refuse a direct `UPDATE` of a row | api |
| TC-PRL-015-02 | A contributor, twice | The importer holds `payroll.validate` too; a validated period | The importer validates; validate again | `403`, `409` | `PRL_VALIDATOR_IS_CONTRIBUTOR`; `PRL_PERIOD_STATUS_INVALID` | api |
| TC-PRL-015-03 | The database bars a contributor | A period with a contributor | `UPDATE` to `VALIDADO` with `validated_by` the contributor, as the owner | Refused by the guard | | api |
| TC-PRL-015-04 | On screen | The operations head; a `MES` of 2026-07 opened by human resources (reopened afterwards) | "Validar novedades", "Validar" | "Validado" | | e2e |
| TC-PRL-015-05 | The documents' days are shown (T-PRL P3) | A period with an approved three-day suspension and a pending one | Read the period, validate it | `200` | `documentDays` 3 000 with the approved document's id only; validation unchanged | api |
| TC-PRL-015-06 | The documents' days on screen (T-PRL P3, V270 parity) | The operations head; a `MES` with no document; then an approved three-day suspension and a pending unpaid absence of one file | Open the period in "Asistencia y novedades" | The section says nobody has documents; after the approval it lists the file's code with 3 days and one document | The pending absence adds nothing | e2e |

---
