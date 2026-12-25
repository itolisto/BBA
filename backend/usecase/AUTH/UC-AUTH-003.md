### UC-AUTH-003: Sign out

**Goal:** The user ends the session on purpose, and no token of it works afterwards.

**Description:** The system revokes the session named in the access token, clears the cookies and records the event. Signing out is safe to repeat.

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | Clicks "Salir" in the rail |

**Preconditions:** none. The endpoint also answers when the session is already over.

**Postconditions (Success):** The session is revoked (reason `SIGNED_OUT`), so its refresh tokens are refused and the probe stops its access tokens within seconds (ADR-0006). The access and refresh cookies are cleared. An `audit_event` `auth.sign_out` exists.

**Rules:** none (ADR-0006, ADR-0010)

**Prototype:** rail button L548, `window.salir` L5472. Deliberate differences: the sign-out is audited (the winning prototype code logs nothing) and nothing identifying the user stays in browser storage (the prototype leaves `bba27_demo_user`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Salir". The web asks "¿Salir de BBA CORE?" (a confirmation, `destructive-actions.md`, with "Cancelar" focused first) and the user confirms with "Salir". With an open counter ticket (UC-SAL-003 A11) the same one question also says "El ticket tiene {n} producto(s) sin facturar y se perderá." |
| 2 | Web | Sends `POST /api/v1/auth/sign-out` with `X-XSRF-TOKEN` |
| 3 | System | Checks `Origin` and the XSRF header. Reads the access token and checks its signature; the session id is one of its claims. The refresh cookie does not reach this path (ADR-0006), so the access token is what names the session |
| 4 | System | Binds the tenant and, in one transaction, revokes the session and inserts the `audit_event` `auth.sign_out` (actor: the user; entity: the session) |
| 5 | System | Clears the access and refresh cookies and answers `204` |
| 6 | Web | Drops the in-memory user and permissions, shows the sign-in screen and focuses the email field |

#### Error Flows

**E1: Missing or wrong XSRF header, or foreign `Origin`** (at Step 3) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` and keeps the session, so another site cannot sign the user out |

#### Alternative Flows

**A1: The access token has expired** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Accepts a token whose signature is valid even though it expired: an expired token can end its own session and do nothing else. Continues at Step 4 |

**A2: No session to end** (at Step 3) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | There is no access cookie, its signature is invalid, or the session is already revoked. Clears the cookies and answers `204`, with no `audit_event` |

**A3: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar", presses Escape or clicks outside the question |
| 2 | Web | Closes it, sends nothing and returns the focus to "Salir". The session is untouched |

**A4: The counter is sending a sale** (at Step 1) (web; UC-SAL-003 A11)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Asks nothing and sends nothing: "La factura se está emitiendo. Espere a que termine para salir." |

#### API Endpoint

`POST /api/v1/auth/sign-out`: synchronous, no body, answers `204`. No `If-Match`, no `Idempotency-Key`. It is the one endpoint that accepts an expired access token.

**Headers Required:** `X-XSRF-TOKEN`.

**Error codes:** `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-003-01 | Sign out from the rail | Signed in | Click "Salir", confirm "Salir" in the question | Sign-in screen, email field focused | Opening an inner route shows sign-in again | e2e |
| TC-AUTH-003-02 | Session is revoked | Signed in | Sign-out | `204`, cookies cleared | The refresh token gives `401 AUTH_SESSION_EXPIRED`; the old access token gives `401 AUTH_UNAUTHENTICATED` | api |
| TC-AUTH-003-03 | Audit | Signed in | Sign-out | `204` | One `audit_event` `auth.sign_out` with the actor and the session id | api |
| TC-AUTH-003-04 | Expired access token | Access token expired, session alive | Sign-out | `204` | Session revoked, event written | api |
| TC-AUTH-003-05 | Repeated sign-out | Already signed out | Sign-out | `204` | No second `audit_event` | api |
| TC-AUTH-003-06 | Missing XSRF header | Signed in | No header | `403 CSRF_TOKEN_INVALID` | Session still valid | api |
| TC-AUTH-003-07 | Only the own session ends | Sessions of two users, tenants A and B | User of A signs out | `204` | The session of B's user still renews | api |
| TC-AUTH-003-08 | Cancelling keeps the session | Signed in | Click "Salir", then Enter on the focused button, then Escape the second time | The question closes both times, focus returns to "Salir" | The user is still signed in after a reload; no request to the sign-out endpoint | e2e |
| TC-AUTH-003-09 | Signing out with an open ticket | The seeded cashier with AB-002 in the counter's ticket | "Cerrar sesión", "Cancelar"; again, "Salir" | One question with the ticket's warning; cancelling keeps the ticket; then sign-in, with no second question | | e2e |
