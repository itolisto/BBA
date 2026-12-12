### UC-AUTH-011: Ask for a reset link

**Goal:** A person who forgot the password gets a link to set a new one.

**Description:** The visitor types an email. The answer is the same whether or not the email is registered (BR-AUTH-004). When it belongs to a person who has a password and is an active user of some company, the system queues an email with a link valid 60 minutes, which replaces the person's earlier live reset links (BR-AUTH-007). Requests are limited per network address and per person (BR-AUTH-008).

| Field | Value |
|---|---|
| Primary Actor | Visitor |
| Trigger | Clicks "¿Olvidó su contraseña?" on the sign-in screen and submits an email |

**Preconditions:** The browser has the `XSRF-TOKEN` cookie.

**Postconditions (Success):** When the person qualifies and is under the per-person limit: a `RESET` link exists, the earlier live ones do not work, one email is queued, and an `audit_event` `auth.password_reset_requested` exists in each company where the person is an active user (actor: system; entity: the user). Otherwise nothing is written apart from the address's count. The caller cannot tell the cases apart.

**Rules:** BR-AUTH-004, BR-AUTH-007, BR-AUTH-008

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Visitor | On "¿Olvidó su contraseña?", types the email and clicks "Enviar enlace" |
| 2 | Web | Sends `POST /api/v1/auth/password-reset` with `email` |
| 3 | System | Checks the XSRF header and validates the body (`email` required, at most 254 characters) |
| 4 | System | Claims one request of the address's reset limit (BR-AUTH-008); every request counts |
| 5 | System | Normalises the email and looks for the person; continues only if the person has a password and is an active user of at least one company |
| 6 | System | Under the person's limit (3 links in 60 minutes), in one transaction: the `RESET` link (60 minutes) replacing the earlier live ones, the email "Restablecer su contraseña" with `{web}/restablecer#t={token}`, and `auth.password_reset_requested` in each of the person's companies |
| 7 | System | Answers `202` with no body, in every case |
| 8 | Web | Shows "Si el correo está registrado, le enviamos un enlace. Vence en 60 minutos." |

#### Error Flows

**E1: Too many requests from the address** (at Step 4) `RATE_LIMITED` (BR-AUTH-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The sixth request in 15 minutes, and every request while the address is held: `429` with `params.retryAfterSeconds` and `Retry-After`. It depends on the address only, so it reveals nothing about the email |
| 2 | Web | Shows "Demasiadas solicitudes. Intente de nuevo en {minutes} minutos." |

**E2: Invalid body, missing XSRF header** (at Step 3) [api] `VALIDATION_FAILED`, `CSRF_TOKEN_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with the field error, or `403`; nothing is counted |

#### Alternative Flows

**A1: Nobody to send to** (at Step 5) (BR-AUTH-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Unknown email, a person invited who never set a password (the invitation is their way in), or a person with no active user anywhere: nothing is sent; the security log gets the action and the address, never the email (as UC-AUTH-001, "Open points"). Answers `202` |

**A2: Over the person's limit** (at Step 6) (BR-AUTH-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A fourth link in 60 minutes is not created and nothing is sent; answers `202` |

#### API Endpoint

`POST /api/v1/auth/password-reset`: public; `202 Accepted`, no body.

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request**

```json
{ "email": "ana@example.test" }
```

**Email:** subject "Restablecer su contraseña de BBA CORE"; the link and its expiry, and a line saying to ignore the email if the person did not ask. Template `auth/password-reset`.

**Error codes:** `RATE_LIMITED` (429), `VALIDATION_FAILED` (400), `CSRF_TOKEN_INVALID` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-011-01 | Ask on screen | A demo user, local mail catcher | "¿Olvidó su contraseña?", the email | The confirmation text | The catcher holds a message with a link to `/restablecer` | e2e |
| TC-AUTH-011-02 | A registered person | A person with users in A and B | `{email}` | `202` | One queued email with template `auth/password-reset`; a `RESET` link expiring 60 min after the clock whose hash matches the email's token; `auth.password_reset_requested` in A and in B; no token in either | api |
| TC-AUTH-011-03 | The same answer for nobody | Unknown email; a person invited who never set a password; a person whose only user is inactive; a registered person | `{email}` each | `202` four times | Status, headers and body identical; nothing queued for the first three | api |
| TC-AUTH-011-04 | Per-person limit | A registered person | Four requests from four addresses; then the clock moves 61 min and one more | `202` five times | Three emails, then none, then one; only the last link works | api |
| TC-AUTH-011-05 | Per-address limit | One address | Six requests for six unknown emails | Five `202`, then `429 RATE_LIMITED` with `Retry-After` | Sign-in from that address still answers normally | api |
| TC-AUTH-011-06 | A new link replaces the previous one | A registered person | Two requests | `202` twice | The first link answers `AUTH_LINK_INVALID` at UC-AUTH-012; the second works | api |
| TC-AUTH-011-07 | Invalid body, no XSRF header | none | No `email`; an extra field; no header | `400 VALIDATION_FAILED`; `400`; `403 CSRF_TOKEN_INVALID` | The address's count unchanged | api |
