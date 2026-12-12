### UC-AUTH-009: Send the invitation again

**Goal:** The administrator sends a fresh link to a person who has not accepted yet, because the first expired or was lost.

**Description:** Only for a `PENDING` user. Creates a new link valid 72 hours, which replaces the previous one (BR-AUTH-007), and queues the email again.

| Field | Value |
|---|---|
| Primary Actor | Administrator |
| Trigger | Clicks "Reenviar invitación" on a pending user |

**Preconditions:** Permissions `user.read` and `user.create`. The web holds the user's version.

**Postconditions (Success):** A new `INVITE` link exists for the person and the company, the previous one no longer works, one email is queued, the user's invitation time is now and `version` is one higher. An `audit_event` `user.invitation_resend`.

**Rules:** BR-AUTH-007, BR-APR-005

**Prototype:** none (the prototype sends no email).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Administrator | Clicks "Reenviar invitación" on a user shown "Pendiente" or "Invitación vencida" |
| 2 | Web | Sends `POST /api/v1/users/{id}/invitation` with `If-Match` |
| 3 | System | Reads the user with a lock, checks the version and that the user is active and has not accepted |
| 4 | System | In one transaction: a new link (72 hours) that replaces the person's earlier live invitation link for this company; the email, with the template that fits whether the person has a password now; the user's invitation time and version; the `audit_event` `user.invitation_resend` |
| 5 | System | Answers `200` with the user (new `invitationExpiresAt`) and the new `ETag` |
| 6 | Web | Shows "Se reenvió la invitación a {email}." |

#### Error Flows

**E1: The user is not pending** (at Step 3) `AUTH_USER_NOT_PENDING` (BR-AUTH-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The person already accepted, or the user is inactive (reactivate first). Answers `409` with `params.status`; nothing is sent |
| 2 | Web | Offers "Reenviar invitación" only on pending users |

**E2: Stale or missing version, unknown id** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412`, `428` or `404`; nothing is sent. A repeated click with the old version gets `412`, so it cannot send two emails |

**E3: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `user.create` |

#### Alternative Flows

**A1: The person set a password elsewhere meanwhile** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Accepted another company's invitation since the first email: the new email uses the template for a person with a password |

#### API Endpoint

`POST /api/v1/users/{id}/invitation`: an action. **`If-Match` required**; no body, no `Idempotency-Key` (the version makes a repeat fail).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the user as in UC-AUTH-006.

**Error codes:** `AUTH_USER_NOT_PENDING` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-009-01 | Resend on screen | A pending user | "Reenviar invitación" | Toast shown | The catcher holds a second message to the email | e2e |
| TC-AUTH-009-02 | The new link replaces the old | A pending user, clock moved 80 h (the first link expired) | `POST .../invitation` | `200`, `version` +1 | New `invitationExpiresAt`; the old link answers `AUTH_LINK_INVALID`, the new one works (UC-AUTH-010); one more queued email; `user.invitation_resend` | api |
| TC-AUTH-009-03 | Not pending | An accepted user; an inactive pending user | `POST .../invitation` | `409 AUTH_USER_NOT_PENDING` both | `params.status` `ACTIVE`, `INACTIVE`; nothing queued | api |
| TC-AUTH-009-04 | Stale version, other company, no permission | A pending user | Old `If-Match`; B's user; a caller without `user.create` | `412`; `404`; `403` | Nothing queued | api |
