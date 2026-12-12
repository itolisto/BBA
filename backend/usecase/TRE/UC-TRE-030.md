### UC-TRE-030: Set an account's rubro

**Goal:** The accountant says which rubro an account's cash movements are classified under.

**Description:** Sets the rubro of an account of the chart, a grouping account included (all its descendants without a rubro of their own then take it). The cash, the account coded `111` and every account under it, takes none (BR-TRE-017). Setting an account that already has a rubro replaces it.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`cash_flow_map.update`) |
| Trigger | Chooses a rubro for an account in the map |

**Preconditions:** Permission `cash_flow_map.update`; the account's version as `If-Match`, `"0"` when it has no rubro of its own.

**Postconditions (Success):** the account's row is created or changed; an audit event `cash_flow_map.set`. No statement is stored, so every statement reads the new map at once.

**Rules:** BR-TRE-017, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks an account and a rubro |
| 2 | Web | Sends `PUT /api/v1/cash-flow-map/{accountId}` with `If-Match` |
| 3 | System | Reads the account and the rubro, checks that the account is not cash and the rubro is active |
| 4 | System | Locks the account's row (or inserts it for the first time), compares the version |
| 5 | System | Writes the row and the audit event in one transaction |
| 6 | System | Answers `200` with the account's map row and its new `ETag` |

#### Error Flows

**E1: Account not found** `RESOURCE_NOT_FOUND` (404): an unknown id, or another company's (ADR-0004).

**E2: Stale version** `VERSION_CONFLICT` (412) with `params.current` (0 for an account with no row); no `If-Match` answers `VERSION_REQUIRED` (428). Two first settings at once: the second waits, then answers the real version.

**E3: A cash account** `TRE_CASH_FLOW_ACCOUNT_IS_CASH` (422) with `params.accountId` and `params.code` (BR-TRE-017): the account is coded `111` or lies under it. The database refuses it too, behind this check. An account's code and parent never change after its creation (the application role has no `UPDATE` on them), so no mapped account can move under 111.

**E4: Rubro not usable** `VALIDATION_FAILED` on `rubroId`: `REQUIRED`, `REFERENCE_NOT_FOUND` (an unknown rubro, or another company's), `REFERENCE_INACTIVE` (BR-TRE-017).

#### Alternative Flows

**A1: Nothing changes:** the account already has that rubro of its own: `200`, no write, no audit event, the version unchanged.

#### API Endpoint

`PUT /api/v1/cash-flow-map/{accountId}`: synchronous. **`If-Match` required.** No `Idempotency-Key` (a PUT of the whole state). Body: `rubroId`.

**Sample Request**

```json
{ "rubroId": "0193a5c2-7d10-7001-8a00-0000000c0006" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `TRE_CASH_FLOW_ACCOUNT_IS_CASH` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-030-01 | Set, then replace | An account with no row | `If-Match: "0"` with a rubro; then the next version with another | `200` each, version 1 then 2 | The `audit_event` `cash_flow_map.set` with the account's code and the rubros' | api |
| TC-TRE-030-02 | A group maps its descendants | A group with posting children, one with a rubro of its own | Set the group | The children without one take the group's in UC-TRE-027, the other keeps its own | | api |
| TC-TRE-030-03 | The cash is refused | none | The account `111`, `111020101`, the petty-cash fund | `422` `TRE_CASH_FLOW_ACCOUNT_IS_CASH` with the account's code | A group above 111 is accepted and does not reach the cash | api |
| TC-TRE-030-04 | Rubro not usable | An inactive rubro | An inactive rubro; an unknown id; none | `REFERENCE_INACTIVE`, `REFERENCE_NOT_FOUND`, `REQUIRED` on `rubroId` | | api |
| TC-TRE-030-05 | Stale or missing version, same value | A mapped account | The old `If-Match`; none; the rubro it has | `412`; `428`; `200` with no new version | No audit event for the last | api |
| TC-TRE-030-06 | The database refuses a cash account | none | An insert of a mapping to an account under 111 as the owner | A check violation | | api |
| TC-TRE-030-07 | Another company's account or rubro, permission | Tenant B has its own | B's account id; B's rubro id; no permission | `404`; `REFERENCE_NOT_FOUND`; `403` | | api |
| TC-TRE-030-08 | The database keeps the invariants | A rubro, an inactive rubro, an account with a rubro | Owner statements: change a rubro's code, skip a version, move an account, point a row at an inactive or another company's rubro, break the code, activity or name checks, a name twice whatever the case | Each refused with its own error; an account keeps the inactive rubro it already has | The guards of `cash_flow_rubro` and `account_cash_flow_rubro` (BR-TRE-017) | api |
