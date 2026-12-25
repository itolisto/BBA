### UC-AUTH-002: Renew the session

**Goal:** A working user keeps the session without typing the password again, inside the idle and absolute limits.

**Description:** The access token lasts 15 minutes. When it expires, the web exchanges the refresh cookie for a new pair. Each refresh token works once; the limits of ADR-0006 are enforced here.

**Clients:** api (no screen; the web's HTTP interceptor calls it)

| Field | Value |
|---|---|
| Primary Actor | Web application |
| Trigger | A request answers `401 AUTH_UNAUTHENTICATED`, or the shell starts and UC-AUTH-004 answers `401` |

**Preconditions:** The browser holds a refresh cookie.

**Postconditions (Success):** The presented refresh token is marked used; a new one exists with a fresh idle expiry (4 h, never past the absolute limit); new cookies are set. No `audit_event`: a renewal happens every 15 minutes and changes no business data.

**Rules:** none. The limits are ADR-0006.

**Prototype:** none. The prototype has no session expiry.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Holds the requests that got a `401`, takes the cross-tab lock, and sends one `POST /api/v1/auth/refresh` for all of them, with `X-XSRF-TOKEN` |
| 2 | System | Checks `Origin` and the XSRF header, then the signature of the refresh token. Its signed claims carry the tenant, the session id and the token id |
| 3 | System | Binds the tenant (ADR-0004) and reads the token and its session under RLS |
| 4 | System | Checks: the token was never used and has not passed its idle expiry; the session is not revoked and is younger than 8 h; the user is active in the session's company |
| 5 | System | In one transaction: marks the token used and creates the next one |
| 6 | System | Sets the new cookies and answers `204` |
| 7 | Web | Releases the lock and repeats the held requests |

#### Error Flows

Every error flow also clears the access and refresh cookies. The web then drops its in-memory user and shows the sign-in screen, remembering the current route.

**E1: No refresh cookie, or a token with a bad signature** (at Step 2) [api] `AUTH_UNAUTHENTICATED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `401 AUTH_UNAUTHENTICATED` |

**E2: Idle limit reached** (at Step 4) `AUTH_SESSION_EXPIRED` (ADR-0006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The token is more than 4 h old. Answers `401 AUTH_SESSION_EXPIRED` |

**E3: Absolute limit reached** (at Step 4) `AUTH_SESSION_EXPIRED` (ADR-0006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session started more than 8 h ago, whatever the activity. Answers `401 AUTH_SESSION_EXPIRED` |

**E4: Refresh token presented a second time** (at Step 4) [api] `AUTH_SESSION_EXPIRED` (ADR-0006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The token is already marked used. Revokes the whole session (reason `REUSE_DETECTED`) and inserts the `audit_event` `auth.session_revoked` (actor: system; entity: the session) |
| 2 | System | Answers `401 AUTH_SESSION_EXPIRED`. Every token of the session, including the newest, is refused from now on |

**E5: Session revoked or user deactivated** (at Step 4) [api] `AUTH_SESSION_EXPIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The session was revoked (sign-out in another tab, UC-AUTH-003; replaced, UC-AUTH-001 A3) or the user is no longer active in the session's company. Answers `401 AUTH_SESSION_EXPIRED` |

**E6: Missing or wrong XSRF header** (at Step 2) [api] `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403`. The token is not consumed and the cookies are kept |

#### Alternative Flows

**A1: Two tabs need a renewal at the same moment** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The tabs share the cookies, so only one may renew. Each tab takes a browser-wide lock (Web Locks API) before calling the endpoint |
| 2 | Web | The tab that waited repeats its held requests first; the cookies were already renewed by the other tab, so it does not call the endpoint |
| 3 | System | If two calls with the same token arrive anyway, the second one is E4 and both tabs return to sign-in |

#### API Endpoint

`POST /api/v1/auth/refresh`: synchronous, no body, answers `204`. No `If-Match`, no `Idempotency-Key`. The refresh cookie is sent only to this path (ADR-0006).

**Headers Required:** `X-XSRF-TOKEN`.

**Sample Error** `401`

```json
{ "code": "AUTH_SESSION_EXPIRED", "params": {}, "fieldErrors": [], "traceId": "4bf92f3577b34da6a3ce929d0e0e4736" }
```

**Error codes:** `AUTH_SESSION_EXPIRED` (401), `AUTH_UNAUTHENTICATED` (401), `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-002-01 | Renewal | Session, access token expired | Refresh cookie | `204`, new cookies | The old token is marked used; the new idle expiry is now plus 4 h | api |
| TC-AUTH-002-02 | Idle limit | Clock moved 4 h 1 min after the last renewal | Refresh cookie | `401 AUTH_SESSION_EXPIRED` | Cookies cleared | api |
| TC-AUTH-002-03 | Absolute limit | Renewals every 30 min, clock at sign-in plus 8 h 1 min | Refresh cookie | `401 AUTH_SESSION_EXPIRED` | The last token was otherwise valid | api |
| TC-AUTH-002-04 | Idle expiry never passes the absolute limit | Renewal at sign-in plus 7 h | Refresh cookie | `204` | The new token expires at sign-in plus 8 h | api |
| TC-AUTH-002-05 | Reused token revokes the session | Token already exchanged | The old token, then the newest one | `401 AUTH_SESSION_EXPIRED` twice | Session revoked with `REUSE_DETECTED`; `audit_event` `auth.session_revoked` exists | api |
| TC-AUTH-002-06 | No cookie | none | No refresh cookie | `401 AUTH_UNAUTHENTICATED` | | api |
| TC-AUTH-002-07 | Deactivated user | Person in A and B, signed in to A; the user in A is set inactive | Valid refresh cookie | `401 AUTH_SESSION_EXPIRED` | An access token issued earlier is refused by the probe within seconds; the same person can still sign in to B | api |
| TC-AUTH-002-08 | Missing XSRF header | Session | No header | `403 CSRF_TOKEN_INVALID` | The token still works afterwards | api |
| TC-AUTH-002-09 | Concurrent requests share one renewal | Access token expired | Three requests at once | One call to the endpoint, three requests repeated | | e2e |
| TC-AUTH-002-10 | Expired session returns to sign-in | Refresh answers `401` (mocked) | Any navigation | Sign-in screen; after signing in, the original route opens | | e2e |
| TC-AUTH-002-11 | Token of one tenant under another | Sessions in tenants A and B | Token whose tenant claim is altered | `401 AUTH_UNAUTHENTICATED` (bad signature) | Rows of tenant A's session are invisible when tenant B is bound | api |
| TC-AUTH-002-12 | Two tabs that need a renewal at the same moment make one call | Signed in in two tabs of one browser, access token expired, the renewal slow | Both tabs open the chart at the same time | One call to the endpoint in total; both tabs show the chart | The second tab waits for the browser-wide lock and repeats its requests without calling the endpoint (A1) | e2e |
| TC-AUTH-002-13 | The session ends with an open ticket (UC-SAL-003 A11) | The seeded cashier with a ticket; the refresh answers `401` (mocked) | "Emitir factura" | Sign-in with no question and no busy message; after signing in, the counter with an empty ticket | | e2e |
