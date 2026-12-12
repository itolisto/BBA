### UC-AUD-002: Get an audit event

**Goal:** The auditor sees exactly what one event changed.

**Description:** Returns one event with its `before` and `after`, the network address, the user agent and the trace id. The web shows the changed fields side by side.

| Field | Value |
|---|---|
| Primary Actor | Auditor |
| Trigger | Clicks a row of "Bitácora" |

**Preconditions:** Permission `audit.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-APR-005

**Prototype:** none (the prototype has no detail of an event).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Auditor | Clicks a row |
| 2 | Web | Sends `GET /api/v1/audit-events/{id}` |
| 3 | System | Reads the event under RLS and the actor's name |
| 4 | System | Answers `200` with the event |
| 5 | Web | Opens a dialog: time, user, event, severity, record, then a table "Campo, Antes, Después" with one row per key of `before` or `after` (a key with the same value on both sides, such as the code an event carries to name its record, is not a change and gets no row), then the address, the user agent and the trace id; "Ver historial del registro" closes it and filters the log by that record |

#### Error Flows

**E1: Unknown id or another company's** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`, the same for another company's event and an id that does not exist |

**E2: No permission** (at Step 3) [api] `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `audit.read` |

#### Alternative Flows

**A1: An event with no before or after** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Says the event records no changed fields (a sign-in, say) |

#### API Endpoint

`GET /api/v1/audit-events/{id}`.

**Sample Response** `200`

```json
{
  "id": "0193c2b0-0000-7000-8000-000000000302",
  "occurredAt": "2026-11-20T16:05:40.001Z",
  "severity": "INFO",
  "action": "user.update",
  "entityType": "app_user",
  "entityId": "0193c1a0-0000-7000-8000-000000000201",
  "actor": { "type": "USER", "id": "0193c1a0-0000-7000-8000-000000000200", "name": "María Pérez" },
  "summary": {},
  "before": { "profileId": "0193c1a0-0000-7000-8000-000000000101" },
  "after": { "profileId": "0193c1a0-0000-7000-8000-000000000102" },
  "ip": "203.0.113.7",
  "userAgent": "Mozilla/5.0",
  "traceId": "6a1f0c2b9e7d4f10"
}
```

**Error codes:** `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUD-002-01 | See what changed | The administrator changed a user's profile | Open "Bitácora", click the `user.update` row | The panel shows "Perfil" with the old and the new value | | e2e |
| TC-AUD-002-02 | Read an event | An event with `before`, `after`, address and user agent | `GET /audit-events/{id}` | `200` | Every field of the sample | api |
| TC-AUD-002-03 | Tenant isolation, no permission | An event of tenant B | As A's auditor; a random id; a user without `audit.read` | `404` twice with the same body; `403 AUTH_FORBIDDEN` | | api |
