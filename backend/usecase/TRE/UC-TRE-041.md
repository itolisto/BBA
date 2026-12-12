### UC-TRE-041: Clear a moved date

**Goal:** The treasurer puts an open item back on its due date.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.update`) |
| Trigger | "Volver al vencimiento" on a moved row |

**Preconditions:** Permission `cash_flow_plan.update`; the row's version as `If-Match`.

**Postconditions (Success):** the row deleted; an audit event `cash_flow_expected_date.clear`.

**Rules:** BR-TRE-022

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Volver al vencimiento" |
| 2 | Web | Sends `DELETE /api/v1/cash-flow/expected-dates/{documentType}/{documentId}` with `If-Match` |
| 3 | System | Locks the row, compares the version, deletes it, writes the audit event; answers `204` |

#### Error Flows

**E1: Nothing to clear** `RESOURCE_NOT_FOUND` (404): no moved date for the document (any type or id). A closed document's row may be cleared.

**E2: Stale or missing version** `VERSION_CONFLICT` (412); `VERSION_REQUIRED` (428).

#### API Endpoint

`DELETE /api/v1/cash-flow/expected-dates/{documentType}/{documentId}`: synchronous. **`If-Match` required.** Answers `204`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-041-01 | Clear | A moved sale | `DELETE` with its version | `204`; the projection places it on its due date | The `audit_event` | api |
| TC-TRE-041-02 | Nothing to clear, stale, tenant | No row; tenant B's row | `DELETE`; the old version | `404`; `412`; `404` | | api |
