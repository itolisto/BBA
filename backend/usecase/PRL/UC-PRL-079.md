### UC-PRL-079: Send a held case back to the accountant with a note

**Goal:** Gerencia does not accept the accountant's answer and asks for another, with a note.

**Description:** T-PRL-RUN RUN-1 (2026-12-19; V338:Q5, V338:Q6; V338 L35857). At the case's version, while it is `GERENCIA`, by a holder of `payroll.approve` with the bars of the release (UC-PRL-078 E3), with an `askNote` of 3 to 400 characters. The engine's `REJECT` closes the case's round `REJECTED`; the case returns to `CONTABILIDAD` with the previous answer cleared (it stays in the audit event) and `ask_note` set; the next answer (UC-PRL-077) opens a new round. The employee stays out of every lot.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.approve`) |
| Trigger | "Devolver al contador" |

**Preconditions:** Permission `payroll.approve`.

**Postconditions (Success):** The case `CONTABILIDAD` with `ask_note`, its round `REJECTED`; an `audit_event` `payroll_held_case.ask`.

**Rules:** BR-PRL-052, BR-PRL-053, BR-APR-002

**Prototype:** V338 `PayrollGT` L35857.

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/held-cases/{id}/ask` with `If-Match` and `{askNote}` |
| 2 | System | Locks the period (shared), the run, the case; checks the case `GERENCIA` |
| 3 | System | Checks the asker is not the run's reviewer, the answerer or a maker |
| 4 | System | The engine's rejection closes the round `REJECTED`; the case `CONTABILIDAD` with the note; writes the audit event |
| 5 | System | `200` with the case |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.approve` |

**E2: Not awaiting Gerencia** (at Step 2) `PRL_CASE_STATUS_INVALID` (BR-PRL-052)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The case is not `GERENCIA`: `409`, `params.stage` |

**E3: The asker is not independent; a bad note** (at Steps 3, 1) `PRL_MAKER_NOT_INDEPENDENT`, `APR_SEGREGATION_OF_DUTIES`, `VALIDATION_FAILED` (BR-PRL-053, BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-078 E3; `askNote` outside 3 to 400 characters (`TOO_SHORT`, `TOO_LONG`): `400` |
**E4: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (another company's id included, ADR-0004); `412` with `params.current`; `428`, as `API_CONVENTIONS.md`, section 8 |

#### API Endpoint

`POST /api/v1/payroll/held-cases/{id}/ask`: synchronous. **`If-Match` required**; `Idempotency-Key` not required.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_CASE_STATUS_INVALID` (409), `PRL_MAKER_NOT_INDEPENDENT` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-079-01 | Sent back and answered again | A case `GERENCIA` | Ask with a note; answer again; release | `200`, `200`, `200` | After the ask `CONTABILIDAD` with `askNote`, the first round `REJECTED`; the second answer opens a new round; the release then closes it `APPROVED` | api |
| TC-PRL-079-02 | Wrong stage, bars, bad note | A case `CONTABILIDAD`; the answering accountant; a note of 2 characters | Ask each | `409`, `422`, `400` | `PRL_CASE_STATUS_INVALID`; `APR_SEGREGATION_OF_DUTIES`; `TOO_SHORT` | api |
| TC-PRL-079-03 | Stale, no permission, another company | A stale `If-Match`; a holder of `payroll.review` only; a case of company B | Ask each | `412`, `403`, `404` | `VERSION_CONFLICT`; `AUTH_FORBIDDEN`; `RESOURCE_NOT_FOUND` | api |

---
