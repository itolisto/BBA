### UC-TRE-038: Change a commitment

**Goal:** The treasurer corrects a planned commitment; a new amount or date keeps its reason.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.update`) |
| Trigger | "Editar" on a planned commitment |

**Preconditions:** Permission `cash_flow_plan.update`; the commitment `PLANIFICADO`; its version as `If-Match`.

**Postconditions (Success):** the fields changed, the version one up; a change record when the amount or the date moved; an audit event `cash_flow_commitment.update`.

**Rules:** BR-TRE-021, BR-TRE-017

**Prototype:** V231 `changeDate` L26343.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Changes any of rubro, description, counterparty, amount and date; a reason when the amount or the date moves |
| 2 | Web | Sends `PATCH /api/v1/cash-flow/commitments/{id}` with `If-Match` and the fields changed, plus `reason` |
| 3 | System | Locks the commitment `FOR NO KEY UPDATE`, compares the version, checks it planned (E5) |
| 4 | System | A new rubro locked `FOR SHARE` and checked active (E4); the reason required when the amount or the date changes (E3) |
| 5 | System | Writes the change record (old and new values, the reason, the new version) then the commitment, and the audit event |
| 6 | System | Answers `200` with the commitment and its `ETag` |

#### Alternative Flows

**A1: Nothing changes** the body's values equal the stored ones: `200` with the commitment as it is, no write, no event.

#### Error Flows

**E1: Invalid body** `VALIDATION_FAILED` (400), as UC-TRE-037 E1 for each field sent; `direction` cannot change (`UNKNOWN_FIELD`); `reason` above 500.

**E2: Stale or missing version** `VERSION_CONFLICT` (412) with `params.current`; no `If-Match` `VERSION_REQUIRED` (428). Unknown or another company's id: `RESOURCE_NOT_FOUND` (404).

**E3: No reason** `VALIDATION_FAILED` (400) with `reason` `REQUIRED` when the amount or the date changes (BR-TRE-021).

**E4: Unknown or inactive rubro** as UC-TRE-037 E2, E3.

**E5: Closed** `TRE_COMMITMENT_STATUS_INVALID` (409) with `status` (BR-TRE-021: a closed commitment never changes).

#### API Endpoint

`PATCH /api/v1/cash-flow/commitments/{id}`: synchronous. **`If-Match` required.** No `Idempotency-Key`.

**Sample Request**

```json
{ "amount": 4500000, "reason": "Incluye bono" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `TRE_RUBRO_INACTIVE` (422), `TRE_COMMITMENT_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-038-01 | Change the amount with its reason | A planned commitment | The sample | `200`, version 2, `changes` has the old and new amount and the reason | The `audit_event` `cash_flow_commitment.update` with the reason | api |
| TC-TRE-038-02 | No reason; description alone | | The amount without `reason`; the description alone | `400 REQUIRED` on `reason`; `200` with no change record | | api |
| TC-TRE-038-03 | Closed, stale, tenant, the database | A cancelled commitment; tenant B's | A change of it; an old `If-Match`; B's id; as the owner role a date changed with no record, a change record no update made, one of amount 0 | `409 TRE_COMMITMENT_STATUS_INVALID`; `412`; `404`; refused by the guard; by the agreement trigger at commit; by `cash_flow_commitment_change_bounds_ck` | | api |
