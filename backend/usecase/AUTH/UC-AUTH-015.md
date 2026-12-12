### UC-AUTH-015: A supervisor co-signs an operation on another user's screen

**Goal:** A supervisor authorises one operation of another user (the requester) on the requester's own screen, without signing in there.

**Description:** The requester's screen asks the supervisor for their email, their password and a reason (c-66 a: a price other than the list, a manual discount; slice 15 adds its own). The server checks the requester's request first, then the supervisor's credentials and permission under two limits of their own, the requester's and the pair's (BR-AUTH-010, revised 2026-12-07), and keeps a proof that the requester's next request uses once (BR-AUTH-011). Each operation is a **purpose**, declared by the module that owns it (`auth.api.CoSignPurpose`): it reads the request's `subject`, checks it for the requester, and states the values the proof binds and the permission the co-signer needs. A later purpose is a new declaration, never a new endpoint. Since slice 12d stage 3 (built 2026-12-07) `sales` declares `PRICE_OVERRIDE` (subject `branchId`, `customerId`, `productId`, `quantity`, `unitPrice`; bound with the server's `listPrice`, refused at the list price with `NOT_ALLOWED_VALUE` on `subject.unitPrice`) and `SALE_DISCOUNT` (subject `branchId`, `customerId`, `subtotal`, `discount`, the discount below the subtotal), each for `sale.create` and co-signed with `price_override.approve` (BR-SAL-023; UC-SAL-003 consumes them, TC-SAL-003-35..37).

| Field | Value |
|---|---|
| Primary Actor | Signed-in user (the requester), with a supervisor beside them (the co-signer) |
| Trigger | The requester's screen needs an authorisation (stage 3: "Autorización del supervisor" on a sale line or the discount) |

**Preconditions:** A session (checks 1 to 3 of "Every authenticated request"; no permission: the purpose names the requester's and the co-signer's codes, the stated exception of `PERMISSIONS.md`).

**Postconditions (Success):** A `co_signature` row, unused, expiring 5 minutes after it was made; an `audit_event` `auth.cosign` (INFO) in the company, actor the requester, entity the proof, `after` `{purpose, cosignerId, bound, reason, expiresAt}`; both attempts given back. No session, cookie or token is made, and no session is touched.

**Postconditions (Failure):** Nothing is created. A failure at steps 6 and 7 stays counted on both limits and on the email's alert count (A3) and writes `auth.cosign_failed` (WARNING) in the company, actor the requester; a limit's stop writes it too, and counts on nothing.

**Rules:** BR-AUTH-010, BR-AUTH-011, BR-AUTH-004

**Prototype:** none (V136's till cannot change a price, L11464).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Supervisor | Types "Correo", "Contraseña" and "Motivo" in the requester's dialog and confirms |
| 2 | Web | Sends `POST /api/v1/auth/co-signatures` with `purpose`, `subject`, `reason`, `email` and `password`, and clears the password field at once |
| 3 | System | Validates the body (E1); checks the requester holds the purpose's own code (E2); asks the purpose's owner to read and check `subject` for the requester, which answers the bound values and the co-signer's code (E2). Nothing is counted |
| 4 | System | Refuses an email that is the requester's own, or names the requester's own person (E3), uncounted |
| 5 | System | Claims one attempt on the requester's limit, then one on the pair's, the requester with the email (BR-AUTH-010: 5 and 3 failures in 15 minutes). Both are keyed on the requester's person, never the company or the session's user, so one person in several companies has one budget. The email counts on the person it names, so every spelling of one person's email shares it, and as typed when it names nobody. A limit in force refuses (E5) |
| 6 | System | Checks the password against the person the email names, with the same work for an unknown email (BR-AUTH-004) |
| 7 | System | Finds the person's user in this company: active, accepted, and granted the co-signer's code now (`auth.api.UserGrants`' test) (E4) |
| 8 | System | In one transaction: inserts the proof (a random UUID v4, `expires_at` 5 minutes after the application's clock) and writes `auth.cosign`; then gives both attempts back |
| 9 | System | Answers `201` with `{id, purpose, expiresAt, cosigner: {id, name}, bound}` |
| 10 | Web | Keeps only `id` on the line or the document it authorises, and sends it with the operation (stage 3: UC-SAL-003, which consumes it, BR-AUTH-011) |

#### Error Flows

**E1: Body not valid** (at Step 3) `VALIDATION_FAILED` (400)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with the body's field errors: `purpose` `REQUIRED` or `NOT_ALLOWED_VALUE` (no such purpose; answered alone, since there is nothing to read the subject against); `subject` `REQUIRED`, and `UNKNOWN_FIELD` for a field of `subject.` the purpose does not take; `reason` `REQUIRED`, `TOO_SHORT` (5), `TOO_LONG` (200) or `INVALID_FORMAT` (a control character or a line break); `email` `REQUIRED` or `TOO_LONG` (254); `password` `REQUIRED` or `TOO_LONG` (128); `UNKNOWN_FIELD`. The purpose's own field errors in `subject.` (a value out of range, say) come only once the body is clean and the requester may ask, in a second answer (step 3's order). Nothing counted |

**E2: The requester may not ask, or the subject is refused** (at Step 3) `AUTH_FORBIDDEN` (403), or the purpose's own codes

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without the purpose's requester code: `403 AUTH_FORBIDDEN` with `params.permission`. A subject the purpose refuses answers the purpose's code (stage 3: `VALIDATION_FAILED` for a price equal to the list). Nothing counted |

**E3: The requester's own email** (at Step 4) `AUTH_COSIGN_SELF` (422) (BR-AUTH-010, BR-APR-002, BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, before the password is looked at; nothing counted, nothing audited. The administrator is bound like anyone else |
| 2 | Web | "No puede autorizar su propia operación." |

**E4: Not authorised** (at Steps 6 and 7) `AUTH_COSIGN_REFUSED` (422) (BR-AUTH-010, BR-AUTH-004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown email, a wrong password, a person with no user here, a user inactive or not yet accepted, and a user whose profile lacks the co-signer's code all answer the same `422` with no params: never `401`, which the web reads as the end of the session. Both attempts stay counted, the one that reaches a limit included, and the failure counts toward the email's alert (A3) |
| 2 | System | `auth.cosign_failed` (WARNING), actor the requester, entity the co-signer's user when this company has one (`USER`, else no entity), `after` `{purpose, reason}`: `NOT_A_USER` for an unknown email and for a person with no user here alike, so this company's audit never tells whether an email exists elsewhere; otherwise `WRONG_PASSWORD`, `INACTIVE` or `NOT_PERMITTED`. The typed email and the password are never recorded |
| 3 | Web | "No se pudo autorizar. Verifique el correo y la contraseña del supervisor." and clears the password |

**E5: A limit in force** (at Step 5) `AUTH_COSIGN_LOCKED` (429) (BR-AUTH-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The requester has 5 failures in the window, in any company, or 3 naming this email: `429` with `params.retryAfterSeconds` and `params.scope` `REQUESTER` or `PAIR`, and the `Retry-After` header; the password is not checked. A requester's claim made before the pair's stop is given back. `auth.cosign_failed` with `after.reason` `LOCKED` and `after.scope`, the co-signer's user as entity for `PAIR` when this company has one. Other requesters naming the email are not stopped. Sign-in is never affected, the supervisor's included |
| 2 | Web | `REQUESTER`: "Demasiados intentos fallidos desde su usuario. Intente de nuevo en N minutos."; `PAIR`: "Demasiados intentos fallidos con este supervisor desde su usuario. Intente de nuevo en N minutos." |

**E6: No session, or a missing XSRF header** (at Step 2) [api] `AUTH_UNAUTHENTICATED` (401), `CSRF_TOKEN_INVALID` (403)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As every request; nothing counted |

#### Alternative Flows

**A1: The supervisor cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Supervisor | Clicks "Cancelar"; nothing is sent |

**A2: A repeat** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A second request is a second co-signature: a second proof, counted and audited as its own. The first expires unused |

**A3: Many failures naming one email** (at E4) (BR-AUTH-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Each E4 failure counts once on the company and the email (the person it names, or the email as typed), from any requester of this company, each less than an hour after the one before; each company counts only its own (user decision 2026-12-07); never given back, so a success does not lower it, and a stop (E5) does not count |
| 2 | System | The tenth writes `auth.cosign_alert` (WARNING) in this company, for its administrator, in the same transaction as its `auth.cosign_failed`: actor the requester, entity the co-signer's user when this company has one, `after` `{purpose, failures: 10, windowMinutes: 60}`; never the typed email. No other alert for that email in this company in the hour that follows. Nothing is stopped, and the request answers E4 as any failure |

#### API Endpoint

`POST /api/v1/auth/co-signatures`: open to a session; the purpose names the codes. **No `Idempotency-Key`**: API_CONVENTIONS §8 stores a hash of the request, which here would derive from the password, so this endpoint never calls the store and ignores the header (as `POST /me/password`, UC-AUTH-013); a repeat is A2. No `Location`: a proof is not read on its own (stage 3: UC-SAL-013 lists the co-signatures).

**Headers Required:** `Content-Type: application/json`, `X-XSRF-TOKEN`.

**Sample Request** (stage 3's purpose)

```json
{
  "purpose": "PRICE_OVERRIDE",
  "subject": { "branchId": "0190f0a0-0000-7000-8000-000000000001", "customerId": "0190f0a0-0000-7000-8000-000000000002", "productId": "0190f0a0-0000-7000-8000-000000000003", "quantity": 2000, "unitPrice": 4250 },
  "reason": "Cliente frecuente, precio acordado",
  "email": "supervisora@example.test",
  "password": "la clave de la supervisora"
}
```

**Sample Response** `201`

```json
{
  "id": "6f1d2c3b-4a59-4e8f-9a0b-1c2d3e4f5a6b",
  "purpose": "PRICE_OVERRIDE",
  "expiresAt": "2026-12-07T21:05:00Z",
  "cosigner": { "id": "0190f0a0-0000-7000-8000-000000000009", "name": "Supervisora de tienda" },
  "bound": { "branchId": "0190f0a0-0000-7000-8000-000000000001", "customerId": "0190f0a0-0000-7000-8000-000000000002", "productId": "0190f0a0-0000-7000-8000-000000000003", "quantity": 2000, "listPrice": 4500, "unitPrice": 4250 }
}
```

**Error codes:** `VALIDATION_FAILED` (400), `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_COSIGN_SELF` (422), `AUTH_COSIGN_REFUSED` (422), `AUTH_COSIGN_LOCKED` (429), and the purpose's own codes.

#### Test Cases

The api tests use a purpose declared in the tests only (`TEST_PURPOSE`); the sale's purposes are tested with UC-SAL-003 (TC-SAL-003-35..37, in `integrations`).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AUTH-015-01 | Co-sign | A requester with the purpose's code; a co-signer with the co-signer's code | Their email, password, a reason | `201` with id, `expiresAt` 5 minutes ahead, the co-signer and `bound` | One unused `co_signature`; `auth.cosign` (actor the requester, entity the proof); no `Set-Cookie`; both sessions as they were; no idempotency record | api |
| TC-AUTH-015-02 | One identical refusal | A wrong password; an unknown email; a person of another company only; an inactive user; a pending user; a user without the code | Each in turn, from fresh requesters; then a malformed body | `422 AUTH_COSIGN_REFUSED`, the same body each time | `auth.cosign_failed` reasons `WRONG_PASSWORD`, `NOT_A_USER` twice, `INACTIVE` twice, `NOT_PERMITTED`; the email and password in no `audit_event` and no `co_signature`, and the passwords in no log line | api |
| TC-AUTH-015-03 | The pair's limit (revised 2026-12-07) | One requester, one email | Three wrong passwords naming it, then the right one | Three `422`, then `429 AUTH_COSIGN_LOCKED` `scope` `PAIR` | An upper-case, padded spelling of the email is stopped too; the requester co-signs with another supervisor; another requester co-signs with this one; the co-signer still signs in; the stops audited with `scope` `PAIR`; an unknown email stops after three as well; past 15 minutes (clock moved) the right password co-signs | api |
| TC-AUTH-015-04 | The requester's limit | One requester, five emails | Five wrong passwords, then a right one naming a sixth co-signer | Five `422`, then `429` `scope` `REQUESTER` | Another requester co-signs; the requester and the co-signers still sign in; past 15 minutes it works | api |
| TC-AUTH-015-05 | Sign-in is never affected | Six failed co-signatures from one address | Sign-in from that address | `200` | The sign-in lock's count for the address is untouched | api |
| TC-AUTH-015-06 | Self | A requester who also holds the co-signer's code | Their own email | `422 AUTH_COSIGN_SELF` | Nothing counted (a right co-signature follows on both limits), nothing audited | api |
| TC-AUTH-015-07 | The requester may not ask; the body | A requester without the purpose's code; bodies with errors | — | `403 AUTH_FORBIDDEN`; `400 VALIDATION_FAILED`: `reason` `TOO_SHORT`; `purpose` `NOT_ALLOWED_VALUE`; `subject.x` `UNKNOWN_FIELD`; then, the body clean, `subject.amount` `OUT_OF_RANGE` | Nothing counted, nothing audited | api |
| TC-AUTH-015-08 | Another company | The co-signer is a user of another company only, with the code there | Their email and right password | `422 AUTH_COSIGN_REFUSED` | Reason `NOT_A_USER` | api |
| TC-AUTH-015-09 | The proof, once | A proof for the requester | By another user, an unknown id, another company's transaction, other values, another purpose; in a transaction rolled back; by the requester (`CoSignatures.consume`); again; a second proof after 5 minutes | `NOT_FOUND` three times, `MISMATCH` twice; the rolled-back use leaves it unused; the requester's use works; then `USED`; then `EXPIRED` | The row's `used_*` set once; the database refuses a second use and any other change; (slice 12d stage 3) `MISMATCH` carries the proof's bound values (`stored`), `NOT_FOUND` none; `CoSignatures.find` answers who co-signed both proofs, used or not, and nothing for an unknown id or in another company | api |
| TC-AUTH-015-10 | No session, no XSRF header | none; then signed in without the header | `POST /auth/co-signatures` | `401 AUTH_UNAUTHENTICATED`; `403 CSRF_TOKEN_INVALID` | Nothing counted | api |
| TC-AUTH-015-11 | The alert, once (A3) | Four requesters, one co-signer | Three wrong passwords from each of three, then one from the fourth; then a success, a failure and two more from new requesters | Every failure `422`; the success `201` | No `auth.cosign_alert` after nine; exactly one after the tenth (actor the fourth requester, entity the co-signer, WARNING, no email); still one at the end; the co-signer still signs in | api |
| TC-AUTH-015-12 | One budget in every company | One person, a requester in companies A and B; a co-signer in both | Two wrong passwords from A and one from B naming the co-signer; then one failure on an unknown email from each | `429` `scope` `PAIR` in both companies after the third; `429` `scope` `REQUESTER` in both after the fifth | Each failure audited in the company where it happened; sign-in untouched in both | api |
| TC-AUTH-015-13 | The alert counts per company (A3) | A co-signer with a user in companies A and B; three requesters in each | Three wrong passwords from each requester, nine per company; then one more in A | Every failure `422` | No `auth.cosign_alert` in either company after eighteen; after the tenth in A, one in A and none in B | api |

---
