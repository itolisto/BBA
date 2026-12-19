# T-UI use-case lists (draft for approval, 2026-12-19)

T-UI (`track/ui-v338`) brings V338's shell to the built web in five slices:
- **U1, the Nóminas menu:**
  - V338's ten entries, with its labels and in its order;
  - the second-level "Procesos de nómina" panel, built from an ADR-0028 amendment drafted at the end of this file;
  - the 17th group "Atención al asociado" and the Tesorería slot, contracts with T-ASOC;
  - the slot ids that T-PRL-HR declares.
- **U2, the company switch:** an in-session switch to another active company of the same person (new UC-AUTH-020, BR-AUTH-014). It re-issues the token and revokes the old session. Company choice stays after the password (BR-AUTH-004).
- **U3:** the entry screen restyled to V338's brand panel and form card.
- **U4 (C-REP-1):** the simulation's effect on the result before tax.
- **U5 (C-BIL-1):** the return and print navigation between a sale and its entries.

**Driving answers:** V338:Q1 (ASOC is tenant …0003), V338:Q2 (the build gates), V338:Q3 (V338 is the reference) and V338:Q6 (V338 wins, except invariants). The cards are lane SHELL C1..C4 and lane TRE-POS-BUD's C-REP-1 and C-BIL-1.

**Not built:**
- V338's pre-authentication "Empresa" select and its "no access to this company" refusal: an invariant (BR-AUTH-004, V338:Q6);
- the plaintext demo accesses, `#testlogin` and the practice-till changes (plan, "Out").

**Provisional points:**
- the slot ids and their floor codes (U1);
- the switch re-asks the password (U2; decided by the user, V338:Q12);
- the new session's limits start as a sign-in's, since the password is typed (U2);
- the effect computed by the server (U4);
- a route-based return in place of V338's print window (U5).

Measured values: `/private/tmp/claude-501/s/177377491954/scratchpad/v338/render/MEASUREMENTS.md` (2026-12-19), cited as "render §n".

**Reconciled 2026-12-19:** the merge queue (U1 stage 1 early and parallel; U2's backend a floating serial merge), the menu contract with T-PRL-HR (`payroll-staff-control` the fifth "Proceso" child) and with T-ASOC (13 entries in `associates`, `loan-disbursements` in `treasury`) are in `docs/decisions/lists/v338/RECONCILE.md`, which wins where it differs.

**Ids taken:**
- AUTH: UC-AUTH-020, BR-AUTH-014;
- REP: BR-REP-038;
- Open conflict #60.

**Unused:** UC-AUTH-021, UC-AUTH-022, BR-AUTH-015, BR-AUTH-016, UC-REP-048..050, BR-REP-039 and BR-REP-040.

---

## U1: The Nóminas group, the second-level "Proceso" panel, the ASOC group

### 1. Entities
None. Web and docs only: no endpoint, table, permission or error code.

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUTH-004 (rev., web text only) | Get the current user and permissions: the menu gains V338's Nóminas, the second panel and the ASOC group | `GET /api/v1/me`, unchanged by U1 (U2 adds `companies`) | none (session) | BR-APR-005, BR-APR-006 |

**Text changes:**
- `backend/usecase/AUTH/UC-AUTH-004.md:20`: "Web, ADR-0028" gains the amendment: the second panel, V338's Nóminas, and "Atención al asociado".
- The parity rows `backend/usecase/UseCase-AUTH.md:90-91`: V338's `buildMenu22` (ASTRA338 L14561) gates by profile through `NominaGT.allow` and `visibleRoles` (ASTRA338 L36149, L36505); we gate by code.
- The menu e2e keep being named by UC id, as today (`web/e2e/menu.rail.spec.ts`); no new TC id.

### 3. Rules
None new or revised. BR-APR-005 (Confirmed) holds: every entry, the second panel's trigger included, is gated by permission codes. V338's `visibleRoles` by profile name stays a recorded difference.

### 4. Design
**Model (`web/projects/core/src/lib/access/menu.ts`):**
- `RAIL_GROUP_IDS` (`menu.ts:37-55`) gains `associates`, after `payroll`, so there are 17 groups (render §4: ASOC's group sits after Nóminas, before Integraciones).
- New `RailSubmenu { kind: 'submenu'; id; label; icon; title; back; entries: readonly (RailLink | RailSoon)[] }`. `RailGroup.entries` (`menu.ts:96-101`) becomes `RailLink | RailSoon | RailHeading | RailSubmenu`.
- **One level only:** a submenu never holds a submenu.

**Catalogue (`web/projects/web/src/app/shell/rail.ts`):**
- `RailGroupDefinition.entries` (`rail.ts:26`) also takes:
  - `{ id, label }`: a built entry shown under a label of the rail's own (`web` namespace), when V338 names it differently from its area;
  - `{ submenu, label, icon, title, back, entries }`.
- `buildRail` (`rail.ts:295-332`):
  - resolves a submenu's children as it resolves entries: built link, else soon;
  - drops a submenu with no visible child (V338: `nomProcess` = `hr` or `payroll`, ASTRA338 L36507);
  - counts the children as listed, so their `MenuEntry.group` is ignored.

**The Nóminas group** (`rail.ts:215-232`, replacing V270's six slots; V338 MENU22, ASTRA338 L14549-14553; render §2):

| # | V338 entry (route) | Our id | Label shown | State | Codes |
|---|---|---|---|---|---|
| 1 | Proceso de grabación de nóminas (`nomina`) | `payroll-process` (a submenu, `rail.ts`'s own id; no screen, no route) | `web.menu.payrollProcess` | shown when a child shows | its children's |
| 1a | Altas (`rrhhAltasGT`) | `payroll-hires` | the area's | soon until T-PRL-HR HR-1 | `payroll.read` (floor) |
| 1b | Bajas (`rrhhBajasGT`) | `payroll-terminations` | the area's | soon, HR-1 | `payroll.read` (floor) |
| 1c | Suspensiones del IGSS (`rrhhSuspensionesGT`) | `payroll-suspensions` | the area's | soon, HR-1 | `payroll.read` (floor) |
| 1c′ | Control de personal (ours: V338 reaches `rrhhControlGT` from the panel's flow, L39076-39099; reconciled 2026-12-19) | `payroll-staff-control` | the area's | soon until T-PRL-HR HR-2 | `payroll.read` (floor) |
| 1d | Grabación de nóminas (`nomGrabarGT`) | `payroll` (built: the runs, `/nomina/planillas`) | override "Grabación de nóminas" | built | the area's (`payroll.read`) |
| 2 | Expedientes y sueldos | `labour-files` | the area's (already V338's) | built | the area's |
| 3 | Cambios de sueldo y prestaciones (`nomCambiosGT`) | `payroll-changes` | the area's | soon until T-PRL-HR HR-3 | `payroll.read` (floor) |
| 4 | Autorizaciones | `payroll-approvals` | the area's | built | the area's |
| 5 | Reportes e impresión | `payroll-reports` | override "Reportes e impresión" (area: "Reportes de nómina") | built | the area's |
| 6 | Partidas contables | `payroll-entries` | the area's | built | `journal.read` |
| 7 | Libro de salarios | `salary-book` | the area's | built | the area's |
| 8 | Liquidaciones y finiquitos (`nomLiquidacionesGT`) | `payroll-settlements` | the area's | soon until T-PRL-HR HR-5 | `payroll.read` (floor) |
| 9 | Lotes de pago (`nomLotesGT`) | `payroll-batches` (also 2nd in Tesorería, "Lotes de nómina", as today) | override "Lotes de pago" in Nóminas only | built | the area's |
| 10 | Rubros y tablas (`nomRubrosGT`) | `legal-rules` | override "Rubros y tablas" (area: "Reglas Guatemala"; V338's `rules()`, ASTRA338 L38711, is the legal parameters plus the account map) | built | the area's |
| then | ours with no V338 slot (ADR-0024 1g c) | `employees`, `attendance`, `payroll-contributions` | the areas' | built | the areas' |

**The submenu:**
- Its title is "Procesos de nómina" and its back control "‹ Menú de nóminas" (render §3).
- Its children, in order: `payroll-hires`, `payroll-terminations`, `payroll-suspensions`, `payroll-staff-control`, `payroll`. "Cambios" is not a child: it has its own entry (ASTRA338 L39056). V338's panel has four; the fifth, "Control de personal", is ours (reconciled 2026-12-19: HR-2's gate must be reachable before "Grabación de nóminas", whose run it unlocks).

**The cross-track contract:**
- The six soon ids above are the ids T-PRL-HR's screens declare (T-PRL-HR, "Menu entries"). Each may set a `query` when one screen serves several of them (for example, one movements screen with `?tipo=`).
- `MenuEntry.group` stays `'payroll'`. The rail ignores it once the id is listed.
- An entry whose id the catalogue lists replaces the "Próximamente" with no edit to `rail.ts`.
- **Placeholders, not hidden entries:** every one of the six lands in this wave, and a soon entry names a code so it never shows to everyone (V270 T-UI §4). Its floor is `payroll.read`, the module's read code. V338's `hr` audience (RRHH, ADMIN, FIN_GER, CONTADOR, AUDITOR) is exactly the holders of `payroll.read`. The real screen brings its own code.

**Treasury and ASOC:**
- **Tesorería, "Desembolso de préstamos"** (ASOC338 L14496, second in that group): T-ASOC declares `loan-disbursements` with `group: 'treasury'`. Until then it sits at the end of Tesorería.
  - Once T-ASOC's entry has merged, a one-line follow-up of U1 lists it in `rail.ts:182-193` after `bank-accounts` and before `payroll-batches`. That order also holds for a tenant that has both.
  - It is not listed earlier, because `rail.spec.ts:277` ("gives every listed id a screen") refuses a listed id that is neither declared nor soon, and its ASOC code is T-ASOC's to name.
- New group `associates` ("Atención al asociado", icon `diversity_3`), after `payroll`, with `entries: []`:
  - T-ASOC's 13 entries declare `group: 'associates'` and follow in the order of its own menu file (render §4 lists V338's order; "Casos de referencia" is out, V338:Q15); its 14th, `loan-disbursements`, declares `group: 'treasury'`;
  - nothing in `rail.ts` names them, so T-ASOC needs no id contract beyond the group id;
  - the group shows only to who holds an ASOC code. Whether ASTRA's `ADMIN` holds those codes is T-ASOC's seed decision (ADR-0030): the menu follows the codes, never the tenant's name.

**The panel:** as the ADR-0028 amendment at the end of this file.
- **Data attributes:**
  - the trigger is `button[data-submenu="payroll-process"]` in the group's panel, with `aria-expanded`, `aria-controls` and `data-entries` (its children's link ids);
  - the second panel is `nav[data-subpanel="payroll-process"]`, with `[data-subpanel-back]` and the children as `[data-menu]` / `[data-soon]`;
  - the group head's `data-entries` (`sidenav.ts:80`) also lists the children, so `menuIds` still returns every openable id.
- **e2e helper** (`web/e2e/support/menu.ts:8-13`): `openMenuEntry` opens the group. When `[data-menu=id]` is not in the panel, it clicks `[data-submenu][data-entries~=id]` first. `expectCurrentEntry` does the same.

**Search:** a search lists the children as entries of Nóminas, flattened under that group's results heading; the trigger itself is not listed.

**`payroll-entries`:** keeps `q: 'PL-'` (`payroll.menu.ts`). If T-PRL-RUN's RUN-1 (V338:Q5) numbers the month's entries under another prefix (NOM, PROV), that slice changes the query in its own menu file. Flagged to T-PRL-RUN.

**Files that change:**
- Code: `menu.ts`, `rail.ts`, `rail.spec.ts`, `web/projects/ui/src/lib/sidenav.ts` (`sidenav.spec.ts`), `web/e2e/support/menu.ts`, and `web/projects/web/i18n/es.json` (`web.menu.payrollProcess`, the subpanel's title and back, the four overrides, `web.menu.group.associates`, the six soon labels).
- Design system: `components.md:31` (`bba-sidenav`: the second panel, the trigger, the "Cambiar empresa" row of U2), `patterns.md` (navigation), `accessibility.md` (the nested disclosure), `prototype-audit.md` (`#bbaPayrollSubmenu`). The artifact is republished at merge.
- Docs:
  - `web/CLAUDE.md` "Decided" (V338's Nóminas, the second panel, 17 groups for ASOC);
  - `docs/architecture/arquitectura-tecnica.md:33` ("el menú el V338"), with its version line in `docs/status.md`;
  - `docs/demo/manual-demo.es.md` (the Nóminas entries).

### 5. Stages (each green on `scripts/verify.sh` with the e2e named; no seed changes, so no counts move)
1. **Data and panel:** the model, `rail.ts`, `buildRail`, the sidenav's trigger and second panel (md up and the drill-in below md), the helper.
   - `rail.spec.ts`:
     - `:107` becomes 17 ids;
     - the payroll order;
     - the submenu dropped with no visible child;
     - the overrides;
     - a soon child by its code;
     - `listed` (`rail.spec.ts:105` and `rail.ts:300`) also flattens the submenu's children and the `{ id, label }` overrides, so `:267`, `:277` and `:282` keep holding;
     - the empty `associates` group is dropped by `buildRail` for a user with no ASOC code.
   - `menu.rail.spec.ts`:
     - `:360` "Elaboración de nómina" becomes the child "Grabación de nóminas", inside the second panel;
     - `:363` `payroll-batches` count 0 in Nóminas becomes 1, labelled "Lotes de pago".
     - New cases:
       - the 10 entries in order for ADMIN;
       - the second panel's keys, as in the amendment;
       - the narrow drill-in's three levels;
       - an AUDITOR seeing the trigger and the runs (`payroll.read`);
       - a TESORERIA user without `payroll.read` not seeing the trigger.
   - **Checked unchanged:** the 78 specs that call `openMenuEntry` (no spec opens `payroll` through it today); `auth.sign-in.spec.ts` `built` (no area id added).
   - **Merge order:** it merges as soon as it is green, behind the plan's "Payroll merges first".
     - Only T-ASOC's menu file depends on it (`group: 'associates'` compiles only after it).
     - T-PRL-HR's entries show without it, at the end of Nóminas through `MenuEntry.group`, until it lands.
     - T-PRL-RUN also edits `menu.rail.spec.ts` (its list's specs): whichever merges second rebases.
2. **Values and docs:**
   - The measured values (render §2-§3) on today's tokens; no new colour token.
   - Stage 2's dark case in `menu.rail.spec.ts` (both panels on `nav-panel-bg` dark).
   - `design-audit.sh -v` adds no hits; `contrast-check.py` passes with no new pair.
   - The docs above.

### 6. Touches the serial core and other tracks
- **Serial core:** none.
- **T-PRL-HR:** declares `payroll-hires`, `payroll-terminations`, `payroll-suspensions` (HR-1), `payroll-changes` (HR-3) and `payroll-settlements` (HR-5) with these ids. Renaming one changes this list.
  - Its list (`T-PRL-HR.md`, "Menu entries") agrees on `payroll-changes`, `payroll-settlements`, the group and `payroll.read` (with `anyOf` `payroll.employee`).
  - **Reconciled 2026-12-19:** "Control de personal" (HR-2) is the fifth child `payroll-staff-control`, after "Suspensiones del IGSS" (the table above).
  - Its HR-1 route is `/nomina/personal/:kind`, so the three ids need no `query`.
- **T-PRL-RUN:** `payroll-entries`' query (above). It asks T-UI for the label of `payroll-batches`, which is "Lotes de pago" in Nóminas and "Lotes de nómina" in Tesorería; `payroll-approvals` stays "Autorizaciones".
- **T-ASOC:**
  - waits for stage 1 for `associates`;
  - declares `loan-disbursements` with `group: 'treasury'`, which the follow-up then lists;
  - never edits `rail.ts`;
  - keeps ASOC codes out of tenant …0001's profiles. Otherwise ASTRA's ADMIN sees "Atención al asociado" and `menu.rail.spec.ts`'s group count for ADMIN moves.
- **T-FIN:** none in U1.

### 7. Conflicts
None. `backend/rules/` searched for menu, rail, submenu, Próximamente: no rule governs the menu's form. BR-APR-005 is the gate and holds.

### 8. Reversed answers
- **V270 T-UI list, "Taken provisionally": "Built entries keep their areas' labels"** (approved 2026-12-14 with the list batch). Under V338:Q6 the Nóminas group shows V338's labels: "Grabación de nóminas", "Reportes e impresión", "Lotes de pago" and "Rubros y tablas", through the rail's overrides. The areas' own labels are unchanged.

### 9. Taken provisionally (Claude's, provisional, V338 build plan)
- The ids:
  - `payroll-process`, `payroll-hires`, `payroll-terminations`, `payroll-suspensions`, `payroll-staff-control`, `payroll-changes`, `payroll-settlements`;
  - `loan-disbursements`;
  - the group id `associates` and its icon.
- The floor code `payroll.read` for the six soon entries. "Liquidaciones" shows greyed to CONTADOR and AUDITOR until HR-5 brings its code: V338's `exit` audience is narrower.
- **Relabelling in `rail.ts`** (override), not in the payroll area's `es.json`, so T-UI never edits a file the payroll tracks edit.
- **`payroll-batches` in two groups with two labels**, one id and one route. The entry is active in the group it was chosen from (ADR-0028's books rule).
- **Search:** the submenu's children show in results; V338 lists only the trigger.
- **The ASOC group** is empty in `rail.ts`, its order taken from T-ASOC's menu file.

### 10. What the user decides
Nothing new: the amendment's points go with the list.

### 11. V338 parity notes
- **Left out:**
  - gating by profile name (`visibleRoles`);
  - `NominaGT.resetMenuPeriod` on opening Nóminas, `rrhhRevisionGT` reopening the panel, and the trigger's route `nomina`, which opens the start page with the panel;
  - the group subtitles (`desc`, hidden as in V270);
  - "Centro de reportería" and "Organización y centros", as today.
- **The 648 px shift** (ASTRA338 L31101-31102) is dead CSS in V338 itself (render §3: the content moves 324, never 648). It is not built: ADR-0028 4a holds.
- **V338's covering mode**, when the room on the right is under 238 px, never occurs at md and up (276 + 324 + 324 = 924 < 960). Below md the drill-in replaces it.

---

## U2: Switching company inside a session

### 1. Entities
No new table, column or migration.
- **Membership read:**
  - the session's user's `app_user.identity_id` (RLS, the session's tenant);
  - then the existing definer function `auth_list_memberships(identity)` (`backend/modules/auth/src/main/kotlin/com/bbacore/auth/Credentials.kt:131`), which returns the person's active, accepted users, ordered by company name then id.
  - This is a new use of ADR-0004's platform exception: it was used at sign-in only, and now runs inside a session, for the same person.
- **Revocation:**
  - reuses `RevocationReason.REPLACED` and `SessionService.replace` (`SessionService.kt:141-161`), so `auth_session_reason_ck` (`V20261120150000__auth_users_and_links.sql:116`) is not restated;
  - `REPLACED` also hides from company A's log that the person went to another company (a new sign-in in the same company gives the same reason).
- **The password (V338:Q12, decided by the user 2026-12-19):** the switch re-authenticates. The body carries the person's password, checked as UC-AUTH-010 checks a current password (`AUTH_PASSWORD_INCORRECT`, counted against the address's password-check limit, BR-AUTH-008); with the password typed, the new session's limits start as a sign-in's (ADR-0006 unchanged: the 8 h count from a sign-in with the password, which a switch now is). `SessionService.start` is unchanged.
- **Audit:**
  - company B: `auth.sign_in` with `after.method` `SWITCH` (actor: B's user; entity: the new session); no id or name of company A;
  - company A: `auth.session_revoked`, reason `REPLACED`, as UC-AUTH-001 A3 writes it;
  - each in its own transaction with its tenant bound;
  - `web/projects/areas/audit/src/log/describe.ts` labels `method`.

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUTH-020 (new) | Switch to another company of mine, typing my password again | `POST /api/v1/auth/switch`, body `{ tenantId, password }` | none (session) | BR-AUTH-014, BR-AUTH-008, ADR-0004, ADR-0006 |
| UC-AUTH-004 (rev.) | `me` gains `companies`: the person's active companies `[{id, name}]`, ordered by name then id, the current one included | `GET /api/v1/me` | none (session) | BR-AUTH-014, BR-APR-005, BR-APR-006 |
| UC-AUTH-001 (rev.) | The sample `me` gains `companies`; A3 stays the model of the revocation; BR-AUTH-005 becomes BR-AUTH-014 in its rules; web text for U3 | `POST /api/v1/auth/sign-in`, unchanged otherwise | none (public) | BR-AUTH-005 becomes BR-AUTH-014 |
| UC-AUTH-007, 008, 010 (rev., citations only) | BR-AUTH-005 becomes BR-AUTH-014 | unchanged | unchanged | BR-AUTH-014 |

**UC-AUTH-020, the shape the build writes:**
- **Main flow:**
  1. The person clicks "Cambiar empresa" in the rail, picks a company in the dialog and types their password.
  2. The web sends `POST /api/v1/auth/switch`.
  3. The system runs checks 1 to 3 of "Every authenticated request" (`UseCase-AUTH.md:23-29`; non-GET, so CSRF too).
  4. It reads the person's active companies.
  5. `tenantId` must be one of them and not the session's.
  6. It checks the password against the session's person (the address's password-check limit claimed first, BR-AUTH-008).
  7. In B's transaction: it starts a new session and writes `auth.sign_in` (`SWITCH`).
  8. In A's transaction: it revokes the old session (`REPLACED`) and writes `auth.session_revoked`.
  9. It sets both cookies and answers `200` `{ status: 'SIGNED_IN', me, tenants: null }`, UC-AUTH-001's shape.
  10. The web reloads at `/`.
- **E1:** a `tenantId` that is unknown, another person's, a company where the person is inactive or not accepted, or the current one: `400 VALIDATION_FAILED` with `tenantId` `REFERENCE_NOT_FOUND`, the same body in every case, and no audit. It never says which (BR-AUTH-004's idea; ADR-0004: nothing confirms that a company exists). It is answered before the password is checked, so it costs no password attempt.
- **E1b:** a wrong password: `422 AUTH_PASSWORD_INCORRECT`, counted (BR-AUTH-008); once the limit is reached, `429 RATE_LIMITED` with `Retry-After`, as UC-AUTH-010 (`AUTH_ACCOUNT_LOCKED` is the sign-in lock's, BR-AUTH-003, and is not used). `ERROR_CODES.md`'s rows of both codes gain UC-AUTH-020. The session stays as it was.
- **E2:** no session, or a revoked or expired one: `401 AUTH_UNAUTHENTICATED`.
- **E3:** CSRF: `403 CSRF_TOKEN_INVALID`.
- **E4:** a body that is not `{tenantId: uuid, password: string}`: `400 VALIDATION_FAILED` (`REQUIRED`, `INVALID_FORMAT`, `UNKNOWN_FIELD`).
- **A1:** the user in B was deactivated between the bootstrap and the click. That is E1, and the dialog reloads `me`.
- **A2:** two switches in a row (A to B to A). Each types the password and starts fresh limits.
- No `If-Match` and no `Idempotency-Key`: a repeat starts another session and revokes the one it carries, as sign-in does.
- **Tests:**
  - api:
    - TC-AUTH-020-01: cookies, body, the session visible only under B;
    - TC-AUTH-020-02: the old session's refresh is refused and its access token is refused at the next request (check 2);
    - TC-AUTH-020-03: a wrong password is refused and counted, the session unchanged;
    - TC-AUTH-020-04: the four E1 cases answer identical bodies;
    - TC-AUTH-020-05: the audit rows in A and B, neither naming the other company;
    - TC-AUTH-020-06: CSRF;
    - TC-AUTH-020-07: a deactivated target;
  - e2e TC-AUTH-020-08: `externo@example.test` switches from "Empresa Demo, S.A." to "Otra Empresa Demo, S.A."; the rail shows the new company and profile; no password is in browser storage.
  - UC-AUTH-004 gains TC-AUTH-004-09 (`companies` for a person with one and with two companies).

### 3. Rules
- **BR-AUTH-014 (new, V338:Q6; ASTRA338 L40187-40235): "One person, several companies, and the switch".** It restates BR-AUTH-005 whole and adds the switch.
  - **Statement:**
    - A person can be a user of more than one company, with a separate profile and active flag in each; a session belongs to exactly one company (BR-AUTH-005's text).
    - The person chooses that company at sign-in among the companies where they are an active user, or later by a switch.
    - A signed-in person may move their session to another company where they are an active user by typing their password again (V338:Q12).
    - The switch starts a session in the chosen company and revokes the current one.
    - The new session's limits start as a sign-in's.
    - The company is taken only from the person's own active users, and every later request's tenant only from the new token (ADR-0004).
    - A company that is not one of them is refused with one answer.
    - Each company's log records only its own side.
    - Whether the switch is offered depends on the person's memberships, never on a profile or a user code.
  - **Status:** Confirmed: BR-AUTH-005's part by the user on 2026-11-12, the switch under V338:Q6 and its password under V338:Q12 (user, 2026-12-19).
  - **Enforced by:** UC-AUTH-001, 004, 007, 010 and 020.
- **BR-AUTH-008 (rev., V338:Q12):** its list of passwords typed outside sign-in gains the company switch's, counted against the same limit of the network address; through `add-business-rule`.
- **BR-AUTH-005 (Confirmed) becomes "Superseded by BR-AUTH-014"** (#60), through `add-business-rule`, as the brief asks of a Confirmed rule V338 contradicts.
  - Its text stays for history.
  - The AUTH use cases (`UseCase-AUTH.md`, UC-AUTH-001, 007, 008, 010) and the cross-references in `BR-AUTH.md` cite BR-AUTH-014 instead.
  - Code comments citing BR-AUTH-005 are left as they are, since a superseded id stays valid history.
- **BR-AUTH-004 (Draft):** unchanged. V338's pre-authentication select is not built.

### 4. Design
**API and ADRs:**
- `backend/API_CONVENTIONS.md:13`: "No endpoint takes a tenant id, with one exception: sign-in" becomes two exceptions (sign-in and the switch), each accepted only for a company of the person's.
- **ADR-0004 note** (orchestrator, `write-adr`; advisor first): the platform read of memberships is also made inside a session (`/me` and the switch), for the session's own person only. The tenant of every request still comes only from the token.
- **ADR-0006:** unchanged; a switch types the password, so it starts limits as a sign-in does.
- `docs/architecture/arquitectura-tecnica.md:190` ("Única excepción: al iniciar sesión…"): revised with its version line.

**The rail row "Cambiar empresa"** (render §4; ADR-0028 amendment B):
- shown when `me.companies.length > 1`, for any profile;
- `data-testid="change-company"`;
- the sidenav gets it as a projected `[company-switch]` slot, so `ui` knows nothing of the session.

**The dialog:**
- loaded on click with `import()`, outside the initial bundle (`web/CLAUDE.md`, "The initial bundle");
- title "Cambiar empresa", then "Sesión de {nombre}";
- the person's other companies as outlined buttons, like the chooser of `sign-in-page.html:31-43`, and "Cancelar";
- a password field under the companies (`autocomplete="current-password"`), the company buttons enabled once it is typed;
- a focus trap; Escape and "Cancelar" return focus to the row.
- `SessionService` gains `switchCompany(tenantId)`.

**After a switch:**
- `location.assign('/')`, a full reload: the `If-Match` version cache, the areas' signals and the open drafts are company A's and must not survive. V338 reloads too.
- **Other tabs:** they share the cookies. A `BroadcastChannel('bba-session')` message `company-switched` makes every other tab of the app reload at `/`, so a stale tab never writes into B with A's screen. A browser without `BroadcastChannel` falls back to its next `/me`, whose tenant differs, which reloads.

**Seeds:**
- The e2e use `externo@example.test`, already in …0001 and …0002 (`db/seeds/030_demo_users.sql:52`).
- `USERS.admin` never gets a second company: every spec's sign-in would answer `TENANT_SELECTION_REQUIRED`.
- **The ASTRA and ASOC demo** (V338's `bba` switching between ASTRA and Asociación): a new person `direccion@example.test`, "Dirección", ADMIN in …0001 and in …0003, in `030_demo_users.sql`. It is coordinated with T-ASOC's seed of …0003, and `scripts/demo-data.py` and `docs/demo/manual-demo.es.md` gain the switch.
- No spec asserts a user or profile count (`auth.users.spec.ts:8`, `auth.profiles.spec.ts:5`). Other specs that list users by name were not swept: the build runs the whole `verify.sh --e2e` at the wave's end.

### 5. Stages
1. **Backend:**
   - UC-AUTH-020 and the UC-AUTH-004 and UC-AUTH-001 revisions, written with `write-usecase`;
   - BR-AUTH-014, BR-AUTH-005 superseded, and the citations re-pointed, all through `add-business-rule`;
   - `SwitchService` (the password check as UC-AUTH-010's) and the controller;
   - the TC-AUTH-020-01..07 and TC-AUTH-004-09 api tests;
   - `API_CONVENTIONS.md`, the ADR-0004 note, `openapi.json` regenerated.
   - Advisor before the merge (sign-in, tenancy).
2. **Web:**
   - the row, the dialog, the reload and the broadcast;
   - the audit label;
   - e2e: TC-AUTH-020-08 in a new `web/e2e/auth.switch.spec.ts`, plus `auth.sign-in.spec.ts` and `auth.session.spec.ts` (`me` gains a field).
   - Seed: `030_demo_users.sql` (+1 person, a user in …0001 and in …0003); no spec's count moves.

### 6. Touches the serial core and other tracks
- **Serial core:** sign-in and the session (`auth`), and tenancy (ADR-0004). Advisor and the user's commit request, per root `CLAUDE.md`.
- **T-ASOC:** the demo person in …0003 and its profile there.
- **The orchestrator:** the ADR-0004 note.
- **The merge queue (RECONCILE.md):** U2's backend is a floating serial merge (sign-in and tenancy): it takes the next free serial slot after PRL-0, never beside another serial merge.

### 7. Conflicts
- **#60 (new row):** BR-AUTH-005 (Confirmed) against BR-AUTH-014 (new). BR-AUTH-005 has the company chosen "at sign-in"; V338 switches inside a session (ASTRA338 L40211-40220).
  - **Decided under V338:Q6** (V338 wins; built our way: by membership, a new token, the old session revoked, the tenant still only from the token).
  - BR-AUTH-005 becomes "Superseded by BR-AUTH-014", which restates it and adds the switch.
  - **The alternative**, the precedent of conflicts #18 to #34, is to widen the Confirmed rule's text in place. It is not taken: the brief asks the build to supersede.
- **Not opened:**
  - V338's company select before the password, and its refusal "Este usuario no tiene acceso a Asociación Solidarista", against BR-AUTH-004 and UC-AUTH-001 A1. An invariant under V338:Q6 (lane SHELL A1): ours stands.
  - V338's eligibility by user code `bba` and profile `ADMIN`, against BR-APR-005: the intent is built by membership (lane SHELL A3).

### 8. Reversed answers
None. `UseCase-AUTH.md:11` ("Switching company inside a session. Until then the person signs out and signs in again") is a note of what was not yet written, not an answer; it is revised.

### 9. Taken provisionally (Claude's, provisional, V338 build plan)
- The limits start afresh (the password is typed).
- `REPLACED` reused, so there is no migration and A's log does not reveal B.
- E1 as `400 REFERENCE_NOT_FOUND` on `tenantId`, with no new error code.
- `companies` in `me`, not a separate endpoint; the current company is included.
- The full reload and the `BroadcastChannel` notice.
- The row for any person with two companies or more.
- The demo person `direccion@example.test`.

### 10. Decided (V338:Q12)
**D-UI-1: yes, the switch asks for the password again.** Re-authentication, counted against the address's password-check limit (BR-AUTH-008). A departure from V338 (ASTRA338 L40207-40214 hides both fields), chosen by the user for a session left open on a shared computer. Conflict #60 stays as drafted otherwise.

### 11. V338 parity notes
- **Left out:**
  - the pre-authentication "Empresa" select and its eligibility by user code (invariants, above);
  - the one-shot `sessionStorage` handoff `BBA_CORE.empresa.entrada`;
  - a switch screen that hides the app (ours is a dialog);
  - "Volver al menú" (ours: "Cancelar"; Escape works in both).
- **Same:** the old company's state is dropped by a reload; signing out lands on the sign-in screen.

---

## U3: The entry screen and the company badge

### 1. Entities
None.

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-AUTH-001 (rev., web text only) | Sign in: V338's entry layout (brand panel and form card), the company still chosen after the password | unchanged | none (public) | BR-AUTH-001, BR-AUTH-004, BR-AUTH-005 |

No new TC: TC-AUTH-001-01, 04 and 18 (e2e) keep their assertions (headings, labels, the chooser's buttons).

### 3. Rules
None new or revised.

### 4. Design
- **`bba-auth-card`** (`web/projects/ui/src/lib/auth-card.ts`) takes V338's layout (ASTRA338 L8532-8587; render §1). It frames five pages: sign-in, "Elija la empresa", recovery, reset and invitation. All five change, and the band stays tenant-neutral.
- **The layout:** two columns in a card centred on the page, brand left and form right (render: 1020 × 575, 52 % / 48 %).
  - **Brand panel:**
    - the splash's art on its tokens: `splash-bg-*` gradient, `splash-dots` grid, a 3 px right edge in `splash-accent` (V338 `#BB985F`, one value per role);
    - the wordmark "Blue Business" in `font-family.display`;
    - `web/projects/web/assets/splash-core.webp` (`alt=""`; the client's permission is still pending, ADR-0024);
    - "BBA CORE" and "Plataforma de gestión empresarial";
    - at its foot the release line "Versión {APP_VERSION}". V338's "Entorno de ensayo" is not shown.
  - **Form panel:** white (`bg-surface`); "Acceso seguro", the `h1` "Iniciar sesión", the fields stacked (V338) and "Ingresar", `filled`, `fullWidth`.
  - **Below `sm`:** one column, the brand a compact band above the form, the image beside the wordmark (V338 at 730 px).
- **Tokens:**
  - `layout.auth-card-width` 1020 px is new;
  - the radius reuses `radius.card`;
  - the rest are existing tokens;
  - `contrast-check.py`: the splash pairs already hold.
- **Unchanged and out:**
  - The labels are ours: "Correo electrónico", since sign-in is by email (BR-AUTH-001), not V338's "Usuario".
  - **No "Empresa" field.** The chooser after the password stays as buttons.
  - No "Accesos de ensayo" and no prefilled values.
- **The company badge** is already built: `[data-testid="company-name"]` in the rail's brand card (`sidenav.ts:52-55`). V338's pill (render §2) is the same fact, so no change.
- **Docs:**
  - `patterns.md:86` and `components.md:18` (the new frame);
  - `foundations.md` and `web/CLAUDE.md` "Decided": Open Sans 800 also for the entry's wordmark, which widens "only for the splash's signature";
  - the ADR-0020 amendment note at the end of this file.

### 5. Stages
1. The frame, its tokens and the five pages checked.
   - e2e: `auth.sign-in.spec.ts`, `auth.password.spec.ts`, `auth.invitation.spec.ts`, `auth.session.spec.ts`; a narrow viewport case in `auth.sign-in.spec.ts`.
   - `design-audit.sh -v` adds no hits. No seeds.

### 6. Touches the serial core and other tracks
None: only the look of the sign-in pages; the flow is untouched.

### 7. Conflicts
None. `backend/rules/` was searched for sign-in, entrada and acceso: BR-AUTH-004 holds, since the screen asks nothing before the password.

### 8. Reversed answers
None. ADR-0020's V136 frame gives way under V338:Q6; that is a design decision, recorded by the note below, not a register answer.

### 9. Taken provisionally (Claude's, provisional, V338 build plan)
- The frame for all five pages, not sign-in only.
- No "Entorno de ensayo".
- `radius.card` for V338's 14 px.
- The chooser kept as buttons, not V338's select.
- The stacked fields.

### 10. What the user decides
None.

### 11. V338 parity notes
- **Left out:**
  - the pre-authentication company select;
  - "Accesos de ensayo" (two plaintext accesses);
  - the prefilled fields;
  - the cashier's demo-login button (`#entry-pos`);
  - V338's inconsistent version labels.
- **Ours:** the field is the email; the version is the release number.

---

## U4: The simulation's effect on the result before tax (C-REP-1)

### 1. Entities
None. A read and a computation in `reporting.rep`; nothing is stored.

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-REP-045 (rev.) | Simulate: the answer gains `resultBeforeTax` `{ base: [12], projected: [12] }` for the request's scope | `POST /api/v1/budget-simulations`, unchanged otherwise | as today | BR-REP-035, BR-REP-038, BR-FIN-004, BR-REP-036, BR-REP-030 |

**Request:**
- gains an optional `scope: { costCenterId?, businessLineId? }`, UC-REP-044's filters;
- a caller with `budget_segment.prepare` alone is limited to their lines, as E7.

**Response:**
- `base[m]` is the result before tax (BR-FIN-004) of the base year's actual (BR-REP-036) in the scope, every income-statement account, month m;
- `projected[m]` is `base[m]` plus the sum over the request's rows of (the row's result in month m less the row's sent months in month m), each signed by its account's section (BR-FIN-004). The footer's variation therefore always equals the rows' change, whatever the scope's other accounts hold.

**Text and tests:**
- "Counts" (`UC-REP-045.md:28`) gains the scope's per-account read; there is no cell cap (aggregated by account).
- New tests:
  - TC-REP-045-12 (api): the effect equals the signed change of the rows;
  - TC-REP-045-13 (api): the financial-income account 6130102 (family 6) adds to the result, and 6130101 subtracts from it, as BR-FIN-004 cuts them;
  - TC-REP-045-14 (api): a line manager's scope;
  - TC-REP-045-15 (e2e): the period selector and the footer.

### 3. Rules
- **BR-REP-038 (new, C-REP-1; ASTRA338 L32760-32768, L33009-33016, L33203-33215):**
  - **Statement:**
    - A simulation answers, for its scope, the base year's result before tax and the projected one, by month, in cents, by BR-FIN-004's sections over the accounts' codes.
    - The projection replaces the simulated cells' months by their results and keeps every other account at its base.
    - The effect is projected − base, for the year or for one month.
    - A rise reads "Aumento", a fall "Disminución", zero "Sin cambio".
  - **Status:** Draft. Enforced by UC-REP-045.
- **BR-REP-035:** unchanged ("stores nothing" holds).

### 4. Design
- **Why the server:** BR-FIN-004 cuts the sections by code (`backend/rules/BR-FIN.md:35`: family 41 less 4110105 and 4110205, family 42, 6130102 less 6130101), applied through `IncomeSection.of(code)` (`backend/modules/reporting/src/main/kotlin/com/bbacore/reporting/fin/Statements.kt:316-360`). The current and projected figures need the whole statement of the scope, not only the simulated rows, so the server reads it. Whether the web could map sections from `creditSide` was not checked; the whole statement settles the choice either way.
- **The service:** reuses `IncomeSection` and `BudgetBase`'s actual read (`DimensionActuals`) per account in the same read-only snapshot.
- **Screen** (`web/projects/areas/reporting/src/budgets/budget-simulation-page.ts`, result block `:185-230`):
  - a "Período" select ("Todo el año", then the 12 months);
  - the figure "Efecto anual en utilidad antes de impuestos", or "Efecto de {mes} en utilidad antes de impuestos";
  - under the result table a `tfoot` row "Utilidad antes de impuestos" with "Utilidad actual", "Utilidad proyectada", "Variación Q" and the direction in words. The sign is in the text, never colour alone. With a scope narrower than the company the row notes "Total del estado de resultados del alcance".
  - **Labels:** "Resultado" becomes "Utilidad antes de impuestos" on this page (V338 wording).
  - The month choice is the web's (a sum or one month of the answer's arrays); `?mes=` keeps it in the URL.

### 5. Stages
1. **Backend:** UC-REP-045 and BR-REP-038 written; the service and DTO; TC-REP-045-12..14; `openapi.json` regenerated.
2. **Web:** e2e `reporting.budget-simulation.spec.ts` (TC-REP-045-01 extended, TC-REP-045-15). No seed changes.

### 6. Touches the serial core and other tracks
- **Serial core:** none (a read).
- **T-FIN** owns `reporting.fin` (books). U4 only calls `IncomeSection` and edits `rep/BudgetSimulation.kt` and its service: no shared file.
- No other track edits the budget simulation in this build.

### 7. Conflicts
None. `backend/rules/` was searched for utilidad, resultado antes, efecto, simulación: BR-REP-035, 036 and 037 and BR-FIN-004 agree.

### 8. Reversed answers
None.

### 9. Taken provisionally (Claude's, provisional, V338 build plan)
- Computed by the server inside UC-REP-045, not a new endpoint.
- The scope's base is the whole income statement of the base year: V338's "Utilidad actual" is the plan base's statement in the area (ASTRA338 L32761); ours is BR-REP-036's actual.
- `?mes=` in the URL.
- V338's "Resultado" relabelled on this page only.

### 10. What the user decides
None.

### 11. V338 parity notes
- **Left out:**
  - V338's "Rubros / Cuentas" switch with a per-section statement inside the simulation: our budgeted statement is UC-REP-046's page;
  - the drill into an expense heading;
  - the sticky dark profit row's CSS (cosmetic).

---

## U5: A sale, its entries and their print: back, reprint, focus return (C-BIL-1)

### 1. Entities
None. Web only.

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-SAL-002 (rev., web text) | See a sale: "Volver" returns to where the sale was opened from (the sales list with its query, a cash session), else `/ventas`; an entry link opens the entry with a return to the sale; after the ticket's print, focus returns to "Imprimir ticket" | `GET /api/v1/sales/{id}`, unchanged | `sale.read` | BR-SAL-010 |
| UC-JRN-003 (rev., web text) | Get one journal entry: opened with `?volver=` (a path inside the app, checked as `safeReturnUrl`, `web/projects/core/src/lib/session/session.service.ts:12-15`), the back button reads "Regresar al comprobante" and returns there, the focus going back to the link that opened it | `GET /api/v1/journal-entries/{id}`, unchanged | `journal.read` | BR-JRN-017 |

**Tests:** TC-SAL-002-08 (e2e: sale, entry, back, focus on the entry link; ticket print, focus back). TC-JRN-003-13, the first id after T-FIN's -11 and -12 (e2e: `?volver=` outside the app falls back to the register).

### 3. Rules
None new or revised.

### 4. Design
- **V338's intent** (ASTRA338 L8313-8368, L8483-8513): the sale's detail, "Ver partida contable", the entry with "Regresar al comprobante" (or "Regresar a Ventas del día" from the list), and "Imprimir / guardar PDF" in a print view with "Regresar", a reprint and Escape returning focus to the opener. V338's own block does not parse in either company (render §5: `FacturaTienda` is undefined), so the intent is ported, not observed.
- **Ours, without a pop-up** (`patterns.md:94`: never a pop-up window):
  - **Sale page** (`web/projects/areas/sales/src/sales/sale-page.ts`):
    - `back()` (`:865-867`) uses the router's previous in-app URL when there is one, else `/ventas`;
    - the entry links (`:223`, `:237`, `:252`) add `?volver=/ventas/<id>` and the router state `{ focus: 'entry-link' | 'cost-entry-link' | 'reversal-link' }`;
    - the page focuses that link once loaded;
    - after `afterprint` (`:70`) focus returns to `[data-testid=print-ticket]`; "Imprimir ticket" again is the reprint;
    - Escape in the print dialog is the browser's.
  - **Entry page** (`web/projects/areas/ledger/src/journal/detail-page.ts:288-290`, `detail-page.html:9`, `:25`): with `volver`, the back button's label and target change; without it, as today. Its "Imprimir" (the voucher) is T-FIN's C-JRN1.
  - **The day's sales:** our list `/ventas` ("Facturación y ventas") and the cash session (`/ventas/caja/:id`). The return goes to whichever opened the sale.

### 5. Stages
1. **Web:** e2e `sales.ticket.spec.ts` (TC-SAL-002-08), `journal.spec.ts` (TC-JRN-003). No seed changes.

### 6. Touches the serial core and other tracks
- **T-FIN** edits `detail-page.*` for C-JRN1 (the voucher and its print). U5 runs after T-FIN's voucher stage merges and rebases onto it. Alternatively, T-FIN takes the `volver` parameter into its stage, which the orchestrator decides when it schedules.
- No serial core.

### 7. Conflicts
None. V338's print window against `patterns.md:94` is a design-system rule, not a business rule: ours stands.

### 8. Reversed answers
None.

### 9. Taken provisionally (Claude's, provisional, V338 build plan)
- The route-based return with `?volver=` and the router state for focus, not a modal entry over the sale.
- The print stays the browser's dialog, with focus returned after it.
- The order after T-FIN.

### 10. What the user decides
None.

### 11. V338 parity notes
- **Left out:** the print pop-up (`window.open`) and its own toolbar; the practice-invoice reconstruction texts (practice till, out).
- **To tell the client:** V338's store-invoice and entry views are broken in both payloads (a syntax error in `FacturaTienda`, render §5), so what V338 shows there could not be checked in a browser.

---

## Slice order and waits
U1 stage 1 goes first: it unblocks T-ASOC's `associates` and T-PRL-HR's slot ids. Then U2, U3, U4, and U5 last.
- **U1 stage 2:** done, using the render's values.
- **U2:** advisor before the merge; the demo person waits for T-ASOC's …0003 seed.
- **U3:** none.
- **U4:** none to start. It calls the result classifier: merged before T-ASOC's S1 stage 1, its call is rerouted by S1 to `IncomeSection.of(account)` (and covered by S1's byte-identical ASTRA test); merged after, it calls `IncomeSection.of(account)` itself.
- **U5:** waits for T-FIN's F1 (C-JRN1) merge.
- **Serial slots (RECONCILE.md):** only U2's backend (floating serial); U1, U3, U4, U5 merge when green.

---

## Draft: ADR-0028 amendment 1 (V338's second-level panel and the company row), for the orchestrator to move into `docs/adr/0028-v270-menu-panel-and-rail.md`

**Amendment 1 (proposed 2026-12-19, V338 build; for acceptance with the T-UI list).**

**Context:**
- **The prototype:** V338 (`docs/prototype5/BBA_CORE_V338.html`, the reference since V338:Q3) keeps V270's rail and panel unchanged and adds three things to the shell (measured in Chromium on 2026-12-19; the values are restated here, and the render is recorded with the review `docs/reviews/2026-12-19-prototype-v338.md`):
  - a second-level panel, `#bbaPayrollSubmenu` (ASTRA338 L22494-22760, CSS L31074-31102), opened from the first entry of Nóminas, "Proceso de grabación de nóminas";
  - a row "Cambiar empresa" under the brand card;
  - for the association, a 17th group "Atención al asociado".
- **V338's behaviour, measured at 1440:**
  - The trigger is a disclosure (`aria-expanded`, `aria-controls`).
  - A click, Enter, Space or ArrowRight on it (not during a search) opens the second panel beside the first and moves focus to its first entry.
  - ArrowUp and ArrowDown wrap.
  - Escape, ArrowLeft inside it, or "‹ Menú de nóminas" closes only the second panel and returns focus to the trigger; a second Escape closes the first panel and returns focus to the group header.
  - A pointer or focus outside the rail and both panels closes both, and so does choosing an entry.
  - The first panel stays operable; V338 makes it `inert` only when the second must cover it (under 238 px of room).
  - Values: 324 px wide, the same surface, header and entries as the first panel (entries 46 px), z 351 over 350; the trigger's open state is `#215776` with a 3 px inset `#E4AE69` edge.
  - **The shift:** V338's CSS asks a 648 px content shift on the start page from 1400 px, but a later rule wins, and the page moves 324 px as in V270 (measured: the 648 px rule is dead CSS).
  - **No dark theme.**

**Decision (Claude's, for the user's review with the T-UI list):**
1. **A group's panel may hold one disclosure entry**, a submenu, whose entries open in a second panel. Only Nóminas uses one now. A submenu holds no submenu.
   - It shows when at least one of its entries shows; each entry is filtered by permission codes, never by profile names (BR-APR-005).
   - Its entries are listed in the group's `data-entries` and found by the search under their group.
2. **Over the content, beside the first panel (4a holds):**
   - from md, at `left: rail + panel`, `min(nav-panel-width, 100vw − rail − panel)` wide, full height;
   - nothing shifts on any page, the splash included;
   - at md and up the room is always there (276 + 324 + 324 = 924 px < 960 px), so V338's covering mode is not built and the first panel is never inert.
3. **Below md (5a extended):** a second drill-in level inside the rail's overlay: the group list, then the group's entries, then the submenu's entries under "‹ Menú de nóminas". Escape goes back one level at a time: the submenu, the group, the list, then the overlay closes. Choosing an entry closes the overlay.
4. **Keys and focus are V338's** (the context above). The trigger and the back control are `button`s; the second panel is a `nav` labelled by its title ("Procesos de nómina"); there is no focus trap.
   - The trigger carries `data-current` when one of its entries is the active page, as the group header does.
   - Print hides both panels.
5. **Values:** the first panel's tokens, unchanged.
   - Entries `layout.nav-panel-entry-height` (45 px; V338's 46, one value per role).
   - The trigger's open state `nav-panel-hover-bg` with a 3 px inset edge in `splash-accent`, as the open group header.
   - A left border `nav-panel-border`; z `z-index.nav-panel`, above the first panel by DOM order.
   - The title Arial 700 21 px, the back control at `caption` (op. 6 holds).
   - No new colour token and no new contrast pair.
6. **Dark theme (ours):** the second panel takes the first panel's dark values; the two are told apart by `nav-panel-border` and the shadow, not by a new surface.
7. **"Cambiar empresa" (B):**
   - a full-width row of the rail between the brand card and the search, shown only when the person has more than one active company (BR-AUTH-014), never by user code or profile;
   - on the footer's tokens (`nav-footer-bg`, `nav-footer-text`, `nav-footer-border` above), `control-height` high, the focus ring `focus-ring-on-dark`;
   - it opens the switch dialog (UC-AUTH-020).
8. **The 17th group (C):** "Atención al asociado" (`associates`), after Nóminas. Its entries are T-ASOC's, shown by their codes, so a company without ASOC codes never sees the group.

**Consequences:**
- **Built by T-UI** (U1, U2): `core` (`RailSubmenu`, `associates`), `rail.ts`, `bba-sidenav`, the helper `web/e2e/support/menu.ts` (it opens the second level when the entry is inside it), `menu.rail.spec.ts` (keys, drill-in, dark).
- **Design system:** `components.md:31`, `patterns.md`, `accessibility.md`, `prototype-audit.md`; the artifact is republished.
- **Docs:** `web/CLAUDE.md` "Decided"; `docs/architecture/arquitectura-tecnica.md:33` with its version line.
- No backend or rule change; BR-APR-005 holds as written.
- **For the user's review:** the second level below md (three drill-in levels), and the row "Cambiar empresa" on the footer's tokens.

## Draft: ADR-0020 amendment note (U3, the entry frame)

**Proposed amendment (2026-12-19, V338:Q6, T-UI U3; for acceptance with the T-UI list):**
- The sign-in frame takes V338's layout (ASTRA338 L8532-8611; measured 1020 × 575 px, 52 % / 48 %): a two-column card with the splash's brand panel (tokens `splash-*`, the client's image, the wordmark in Open Sans 800) and a white form panel. It stacks below `sm`.
- It still names no company, asks for the email and the password before any company (BR-AUTH-004, UC-AUTH-001 A1), shows no demo access and is shared by the five pages before sign-in.
- The rest of this ADR stands.

---

## Build log (provisional)

- 2026-12-19, U1: the submenu trigger's icon is `work_history` and the six "Próximamente" slots reuse icons already in the subset (`person_add`, `person_off`, `block`, `fact_check`, `swap_horiz`, `request_quote`); only `diversity_3` (the associates group) was added to `icon_names=` and the font refetched. Why: fewest new glyphs.
- 2026-12-19, U1: the rail's label overrides live under `web.menu.label.*` and the soon labels under `web.menu.soon.*`, all in the `web` namespace; the payroll area's `es.json` is untouched. Why: T-UI edits no file the payroll tracks edit.
- 2026-12-19, U1: a second click on the open trigger closes the second panel (V338 only opens it). Why: a disclosure toggles.
- 2026-12-19, U1: in the first panel ArrowUp and ArrowDown walk the submenu trigger as well as the links. Why: the trigger is an entry; skipping it would make it unreachable by the arrows.
- 2026-12-19, U1: a user with `payroll.pay` and no `payroll.read` (TESORERIA) sees the group Nóminas with only "Lotes de pago" (the entry opens for `payroll.pay`), and no trigger. Why: V338 lists `payroll-batches` in Nóminas; BR-APR-005 gates by code.
- 2026-12-19, U1: the `loan-disbursements` one-line follow-up in Tesorería is not made; it waits for T-ASOC's declaration, as the list says.
- 2026-12-19, U3: the card's brand image is the fixed asset `/assets/splash-core.webp` inside `bba-auth-card` (the five pages share it); the card's corner is `radius-card` (18 px, not V338's 14 px) and the 3 px accent edge is the panel's `border-right`; the wordmark takes `font-size-heading`. Why: tokens only, no new radius token.
- 2026-12-19, U4: the result before tax is read for the whole income statement of the base year (not only the simulated cells), so a month's effect equals the rows' signed change whatever else the scope holds; an account outside families 4 to 6 weighs 0; December is each cell's average while its period is not closed (BR-REP-036). Why: BR-REP-038's statement; the simplest reading that keeps the effect equal to the rows' change.
- 2026-12-19, U4: a line manager (`budget_segment.prepare` alone) may omit `scope.businessLineId`; their base then holds only the cells of the lines they manage, and a `scope.businessLineId` they do not manage answers `REP_BUDGET_LINE_NOT_MANAGED`. Why: existing clients send no scope; the conservative option keeps what a manager reads inside BR-REP-030.
- 2026-12-19, U2: the switch's wrong password is recorded as `auth.password_check_failed` (`after.reason` `SWITCH`) in the company the session is in, as UC-AUTH-013's is (`CHANGE`); the list named no audit for it. Why: the same check, the same trail.
- 2026-12-19, U2: `me.companies` is read inside `SessionService.describe` with the platform function `auth_list_memberships` called from SQL through the session's own user, so no new store call outside the session's transaction; sign-in's `me` carries it too.
- 2026-12-19, U2: the dialog's "company no longer available" case (E1/A1) reloads `me` through `SessionService.start()`; the other tabs' reload listens once per tab (`BroadcastChannel('bba-session')`, started by `start()`).
- 2026-12-19, U2: the demo person `direccion@example.test` is seeded ADMIN in the first and third companies (`030_demo_users.sql`); the third company's ADMIN profile already exists there, so no coordination with T-ASOC's seed is needed beyond keeping that profile.
- 2026-12-19, U2: `docs/architecture/arquitectura-tecnica.md` is bumped to 1.47 for the second exception to "tenant from the token"; if another track bumps it too, keep the higher number and both lines of `docs/status.md`.
- 2026-12-19, U5: the return to the sale carries the opener's link as `?foco=<data-testid>` inside `volver` (not router state), so it survives a reload of the entry; the sale drops `foco` after focusing. Why: the plan allowed either; a query value is visible, testable and needs no navigation state.
- 2026-12-19, U5: "Volver" on the sale returns only to the sales list (with its query) or a cash session (`/ventas/caja/:id`); any other opener (the entry, a customer, a quote) goes to `/ventas`, so a way back from the entry never lands on the entry again. Why: the plan says "the sales list with its query, a cash session, else `/ventas`".
- 2026-12-19, U5: the focus for an entry's reversal link goes to the first reversal when a sale has several (they share one test id). Why: a sale has at most a few; no V338 evidence for more.
