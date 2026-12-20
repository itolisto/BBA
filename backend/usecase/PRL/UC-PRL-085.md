### UC-PRL-085: The accounts and banks an advance's cut may name

**Goal:** The preparer of an advance chooses the cut's asset account and bank from a list the payroll serves, without the permissions of the accounts and banks books.

**Description:** T-PRL-RUN RUN-2 (2026-12-19; BR-PRL-055; coordinator decision: a narrow lookup under `payroll.prepare`, `account.read` and `bank.read` not granted, the second showing balances and movements). A read of two lists: the asset accounts the cut may take (active posting accounts under 11204 that no system role claims but `PAYROLL_ADVANCES` and `ADVANCES`, the same test UC-PRL-081 applies when it saves; the one with the role `PAYROLL_ADVANCES` is marked `isDefault`) and the company's active GTQ bank accounts (id, name, bank, the number masked but its last four, and the ledger account each books on, so the page does not offer a pair the save would refuse). No balance, movement or full number is served. The cut's response (UC-PRL-019) carries the saved bank's id and name for a reader with `payroll.read` only.

| Field | Value |
|---|---|
| Primary Actor | Whoever prepares the advance (`payroll.prepare`) |
| Trigger | The cut panel of an advance in `BORRADOR` opens |

**Preconditions:** Permission `payroll.prepare`.

**Postconditions (Success):** None (a read).

**Rules:** BR-PRL-055

**Prototype:** V338 `PayrollGT` L35031, L35040-35044 (the cut's bank and account selects).

**Implementation Status:** Built (T-PRL-RUN RUN-2, 2026-12-19, backend and web): `PayrollAdvanceOptions`, `PayrollAdvanceOptionsController`; TC-PRL-085-01.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/advance-options` |
| 2 | System | Reads the accounts under 11204 with no foreign role and the active GTQ bank accounts |
| 3 | System | `200` with `{accounts[], banks[]}` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

#### API Endpoint

`GET /api/v1/payroll/advance-options`: synchronous, not paged (a company holds a handful of each).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-085-01 | The lookup | An active and an inactive bank account; a cut with a bank saved | `payroll.prepare` reads; `payroll.read` reads; the run's cut for a `payroll.read` reader | `200`; `403`; `200` | One default account (`112040102`), all under 11204; the active bank masked to its last four; the inactive one, the full number and any balance absent; the cut names its bank for the reader | api |

---
