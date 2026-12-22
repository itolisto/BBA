### UC-ASO-084: Download the member's self-contained copy of the statement (HTML)

**Goal:** Let staff hand a member a read-only copy of the statement that opens in any browser, offline.

**Description:** `GET /api/v1/association/members/{id}/statement/copy?date=`. The permission is `association_member.read`; the `date` rules are UC-ASO-083's. The answer is `200` with one **self-contained HTML file** (`text/html; charset=utf-8`, `Content-Disposition: attachment; filename="estado-de-cuenta-ASO-NNNNNN-YYYY-MM-DD.html"`, `X-Content-Type-Options: nosniff`) rendered from the same statement call as UC-ASO-083, in Spanish (flagged: the labels are the builder's own, the list's "V338's texts" could not be read; dates `DD/MM/YYYY`, money `Q1,234.56`). The file holds no script and no external resource (a Content-Security-Policy meta forbids both), every stored text (names, references) is HTML-escaped, and its layout reads at 430 px. It carries the member's block and the savings, loans, payments and next instalments of UC-ASO-083, and nothing more (BR-ASO-034: made by staff; **no member sign-in, no link sent to a member**). The copy takes a member's figures out of the system, so it is **audited**, as the plan's export is (UC-ASO-057): one row of the association's log and one audit event `association_statement.copy` (actor, member, date, number of loans), written in the request's transaction.

| Field | Value |
|---|---|
| Primary Actor | Any association user with `association_member.read` |
| Trigger | The statement's "Descargar copia" button |

**Preconditions:** Permission `association_member.read`; the company is an association.

**Postconditions (Success):** One `association_log` row and one `audit_event` (`association_statement.copy`); nothing else is written.

**Rules:** BR-ASO-034, BR-ASO-030, BR-ASO-032

**Prototype:** V338's association layer, "Consulta móvil del asociado" and its downloadable copy (`ASOC338` L40491-40494, L40478-40486 (the copy's body) and L43514 (the 430 px rule; checked 2026-12-20) per the list; not verified here). **Deliberate:** no member sign-in and no link (the V338 portal is not ported); the copy is made by staff.

**Counts:** none (one member's records, read whole).

**Implementation Status:** Backend built (T-ASOC S6 stage 2, 2026-12-20): controller, service, renderer, api tests `TC-ASO-084-*`. Web pending.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/association/members/{id}/statement/copy?date=` |
| 2 | System | System runs the checks of "Every authenticated request" and reads `date` |
| 3 | System | Builds the statement as UC-ASO-083 does, renders the HTML and writes the log row and the audit event |
| 4 | System | Answers `200` with the file as an attachment |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `association_member.read` |

**E2: Not an association** (at Step 2) `ASO_NOT_ENABLED` (BR-ASO-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` |

**E3: A bad date or parameter** (at Step 2) [api] `QUERY_PARAM_INVALID` (BR-ASO-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` with `params.param`, as UC-ASO-083 E3 |

**E4: Member not found** (at Step 3) `RESOURCE_NOT_FOUND` (BR-ASO-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; nothing is written |

#### Alternative Flows

**A1: A member with no loans or savings** (at Step 3) (BR-ASO-030)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with a file that says so ("Sin movimientos registrados a la fecha.", "Sin préstamos vigentes registrados.") |

#### API Endpoint

`GET /api/v1/association/members/{id}/statement/copy?date=`: synchronous. No body, no `If-Match`, no `Idempotency-Key`. Not a list. Answers `200` with the HTML bytes (not JSON). It writes the audit trail, so it is not cached: no `ETag`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `ASO_NOT_ENABLED` (409), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-ASO-084-01 | The copy | A member with savings, a loan and payments | `GET` | `200` | `text/html`, an attachment named for the member and the date; the body holds the member's number, the loan's number, a payment's reference and the amounts as `Q1,234.56`; one `association_log` row and one audit event `association_statement.copy` with the actor and the member | api |
| TC-ASO-084-02 | Self-contained and safe | A member whose name and a reference hold `<script>` and `"` | `GET` | `200` | No `<script`, `src=` or `http` in the body; the stored texts appear escaped; the CSP meta is present; no account number, phone, e-mail or address | api |
| TC-ASO-084-03 | As at a date | As TC-ASO-083-02 | `GET ?date=` | `200` | The file shows the figures of UC-ASO-083 at that date | api |
| TC-ASO-084-04 | Refusals write nothing | A bad date; another company's member; no permission; no settings | `GET` as each | `400`; `404`; `403`; `409` | `QUERY_PARAM_INVALID`; `RESOURCE_NOT_FOUND`; `AUTH_FORBIDDEN`; `ASO_NOT_ENABLED`; no log row and no audit event | api |
| TC-ASO-084-20 | Download on screen | A member with a loan | "Descargar copia" | Screen | The browser saves the HTML; it opens offline (`aso.statement.spec.ts`; web pending) | e2e |

---
