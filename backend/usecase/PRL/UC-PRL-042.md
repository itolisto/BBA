### UC-PRL-042: See a contribution payment

**Goal:** One payment whole: its amounts per share, its runs, its round and entry.

**Description:** Slice 20g (split from the list's UC-PRL-031).

| Field | Value |
|---|---|
| Primary Actor | Treasury (`payroll.pay`) |
| Trigger | Opens a payment |

**Preconditions:** `payroll.read` or `payroll.pay`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-035

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/contribution-payments/{id}` |
| 2 | System | `200` with `ETag` |

#### Error Flows

**E1: No permission, not found** (at Step 1) `AUTH_FORBIDDEN`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `404` |

#### API Endpoint

`GET /api/v1/payroll/contribution-payments/{id}`: synchronous.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-042-01 | Seen | A payment | GET | `200` | | api |

---
