# T-FIN use-case lists (draft for approval, 2026-12-19)

**Track:** T-FIN, branch `track/fin-v338`, three slices.
- **F1, the voucher and the search.** The printable "Comprobante contable" of an entry (C-JRN1) and a wide "Consultar partidas" search in the register (C-JRN2), with entry numbers linking to the entry from the journal book (C-FIN1).
- **F2, "Todas las cuentas".** The trial balance (C-FIN2) and the general ledger (C-FIN3) can list accounts with nothing on them.
- **F3, a sub-account from the chart's header.** The chart's header gets "Nueva subcuenta" with a parent picker (C-COA1), and a posting sub-account can be created with its dimension defaults and "Exigir" flags (C-COA2).

**Drivers:** the ACC lane report (`.../scratchpad/v338/lanes/ACC-accounting.md`, cards C-JRN1, C-JRN2, C-FIN1..3, C-COA1, C-COA2), the plan's card map (T-FIN row) and V338:Q6 (V338 wins except invariants).

**The serial core is untouched (confirmed):**
- No journal guard, period, posting date, posting or void path changes.
- The writes are one column-grant migration on `account` (F3, `ledger.coa`, not the journal) and a widened read in `ledger.jrn` (F1).
- One fallback, named in F1, would add an index on `journal_entry_line`. It is taken only if the measurement fails, and it is not guard work either.

**What this list adds and what it does not:**
- No new use case, permission or error code.
- Two new Draft rules: BR-JRN-023 and BR-JRN-024.
- Revised Draft rules: BR-FIN-003, BR-FIN-011, BR-COA-004, BR-COA-006 and BR-DIM-002.
- No Confirmed rule is contradicted.
- The provisional points are listed per slice under "Taken provisionally".

**Slice order:**
1. **F3 first.** T-ASOC S1 edits the same use case (UC-COA-005) and rebases on F3.
2. **Then F2.**
3. **Then F1.** It needs the two cross-module `api` additions.

**Reconciled 2026-12-19 (`docs/decisions/lists/v338/RECONCILE.md`, which wins where it differs):** F3 is the third serial merge (after PRL-0 and T-TRE's stage 1), because T-ASOC's S1 stage 1 (ledger core, the fourth) rebases onto its UC-COA-005 and BR-COA-006 text; F3's migration is stamped at its final rebase. F2 and F1 merge when green. F2 edits `reporting.fin` books where S1 stage 1 reroutes the result classifier (`Statements.kt`): whichever merges second rebases, and S1's byte-identical ASTRA statements test covers F2's "Todas las cuentas" output too. TC numbers stay: TC-COA-005-19..24 here, 25..28 T-ASOC's; TC-JRN-003-11, 12 here, 13 T-UI's.

---

## F1: the voucher, the wide search, the journal book's links (C-JRN1, C-JRN2, C-FIN1)

### What already exists (checked 2026-12-19)

**The entry's answer and page:**
- UC-JRN-003 answers `createdBy` as a UUID only (`backend/usecase/JRN/UC-JRN-001.md:257`; `JournalModels.kt:88,145`).
- The `ledger` module already turns user ids into names through `audit.api.ActorDirectory.namesOf` (`ledger/fx/ExchangeRateService.kt:82,122`, which answers `createdByName`). `auth` implements it (`auth/AuthActorDirectory.kt:14`).
- The entry page has no print (`web/projects/areas/ledger/src/journal/detail-page.html:24-37`).
- The posting banner offers "Ver la partida" and "Registrar otra" (`entry-page.html:7-14`).

**How the web prints today:**
- Through the browser, `.print-only` / `.no-print`, and `.print-landscape` for wide documents (`.claude/skills/design-system/references/patterns.md:94`).
- The sale ticket is the document pattern (`areas/sales/src/sales/sale-page.ts:48-70`, `afterprint`).
- The reports' paper heading reads the company's legal name and NIT from `OrgApi.getCompany()` (`areas/reporting/src/shared/report-header.ts:139,172-175`). One area may not import another (`web/CLAUDE.md:51`).

**The register's search (UC-JRN-002 A1):**
- `q` matches the number or the concept only, ILIKE, case-insensitive and not accent-insensitive (`backend/usecase/JRN/UC-JRN-002.md:51`; `JournalService.kt:314-321`).
- A `q` binds the range to 366 days.
- No index can serve the search. A trigram GIN index was tried and dropped because ILIKE is not leakproof under forced RLS (`db/migrations/V20261118100300__jrn_performance.sql:147-150`).
- **Stale comment to fix:** `JournalService.kt:315` still names a `journal_entry_search_idx` that does not exist.
- **The budget:** `JournalIndexPlanTest.SEARCH_BUDGET_MS` = 150 ms over one year of a busy tenant (360 000 entries, 720 000 lines in three years; `backend/modules/ledger/src/test/kotlin/com/bbacore/ledger/jrn/JournalIndexPlanTest.kt:140-148,201,233-234`). The register runs under `statement_timeout = 5s` (`JournalService.kt:323`).
- **How lines are reached:** by `journal_entry_line_entry_uq (tenant_id, entry_id, line_no)` (`V20261117110300__jrn_journal_entry.sql:85`), by account (`journal_entry_line_account_book_idx`), and by each dimension through a partial index (`V20261120170200__jrn_line_dimensions.sql:63-68`). No line index leads with the date.

**Partners:**
- Only manual entries name one (BR-JRN-017).
- `journal_entry_partner_idx` serves `partner_id` (`V20261207150200__jrn_entry_partner.sql:290`).
- `ledger.api.PartnerDirectory` maps ids to names, only for the codes a caller may read (`ledger/api/PartnerDirectory.kt:27-44`). There is no lookup by text.

**Dimensions:** `org.api.Dimensions.all(kind)` lists every value of a kind, tens per company (`org/api/Dimensions.kt:45`).

**The books' links:**
- The journal book's entries carry `id` (`reporting/fin/Books.kt:30-31`), but the number is plain text (`areas/reporting/src/journal-book/journal-book-page.html:59-63`).
- The general ledgers already link the number to `/contabilidad/partidas/:id` (`general-ledger-page.html:120,237`). They do so **without checking `journal.read`**.
- `TESORERIA` holds `report.read` without `journal.read` (`db/seeds/020_demo_profiles.sql:311`; `backend/PERMISSIONS.md:365-368`), so for it that link opens a 403.

**V338:**
- **The voucher** is `receipts337` (ASTRA338 L17499-17703):
  - gated on `puede('reportes')` (L17503);
  - posted and voided entries (L17504);
  - the sheet (L17526-17558): number, status, "Fecha contable", "Referencia", "Sucursal / Agencia" ("Varias" when the lines differ), "Origen", "Concepto", "Socio de negocios" when there is one partner, the void and reversal notes, and the lines with account, description, cost centre, business line / project, debit and credit, then "Totales de la partida";
  - the signature block: "Registrada por" (`p.autor`, the user's name, L8824), "Fecha de registro" (`createdAt` in `America/Guatemala`) and "Diferencia" (L17556);
  - letter landscape (L17574);
  - "Imprimir" on the save banner (`saved` L17684-17690);
  - numbers link to the voucher in the journal book (L21764) and in the general ledger (L21835).
- **The search** is "Consultar partidas" (L17636-17680):
  - every token must match (L17649-17658) somewhere in: the number (also without punctuation), the reference, the concept, the origin, the date (DD/MM/YYYY and ISO), the partner, the author, the total (as "1250.00" and formatted), and each line's account code and name, description, cost centre, business line, project, partner and branch;
  - a "q" before digits and thousands commas are stripped;
  - accents are folded (`norm18`);
  - filters: one "Fecha contable" day and the status;
  - 25 a page, newest first, over all history.
- **The buttons:** "Consultar partidas" on the entry screen (`open18` L17714) and on the journal book (L21915).

### 1. Entities
- **No new table.** Owners: `ledger` (`ledger.jrn`) and `reporting` (web only).
- **One read migration only if the measurement fails** (see "Design", the fallback).
- **No audit event:** reads and the print write nothing, as every print in the web.
- **Cross-module `api` additions.** Each is a method on an interface the lower module declares and the upper one implements (`backend/CLAUDE.md`, "Needing something from above"):
  - `audit.api.ActorDirectory.idsNamed(text: String, limit: Int): Set<UUID>`: the company's users whose name contains `text`, ignoring case and accents, at most `limit`, by name then id. Implemented in `auth` (`AuthActorDirectory`), under the bound tenant.
  - `ledger.api.PartnerDirectory.matching(text: String, permissions: Set<String>, limit: Int): Set<PartnerRef>`: customers, suppliers and employees whose code or name contains `text`, ignoring case and accents. A kind is searched only when `permissions` holds its read code (`customer.read`, `supplier.read`, `employee.read`, as `names` decides). At most `limit` per kind, by code. Implemented in `partners` (`common/JdbcPartnerDirectory.kt`).

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-JRN-003 (rev.) | The entry answers `createdByName` (the recorder's name, `null` for an entry no user recorded or a user gone); the page gains "Imprimir" (the "Comprobante contable", letter landscape) | `GET /api/v1/journal-entries/{id}` (unchanged path) | `journal.read` | BR-JRN-023 (new), BR-JRN-017, BR-APR-005 |
| UC-JRN-002 (rev.) | "Consultar partidas": `q` searches by tokens across the entry, its lines, its partner and its recorder; a button on the entry screen and on the journal book opens the register | `GET /api/v1/journal-entries` (unchanged path; `q` widened) | `journal.read` | BR-JRN-024 (new), BR-JRN-017, BR-FIN-001, BR-APR-005 |
| UC-JRN-001 (rev., web only) | The posting banner adds "Imprimir": it opens the entry's page and prints it | `POST /api/v1/journal-entries` (unchanged) | `journal.post` (to post, `UC-JRN-001.md:12`); `journal.read` (to print) | BR-JRN-023 |
| UC-FIN-002 (rev., web only) | Each entry number of the journal book links to the entry for a holder of `journal.read`. The book gets "Consultar partidas". The general ledgers' existing links get the same `journal.read` gate | `GET /api/v1/reports/journal-book` (unchanged) | `report.read` (+ `journal.read` for the links) | BR-FIN-001, BR-APR-005 |

- **Error flows, UC-JRN-002 E2:** `QUERY_PARAM_INVALID` (`params.param` `q`) when `q` has more than 8 tokens after normalisation. Everything else is as today: 100 characters, 366 days.
- **Error flows, UC-JRN-003:** none new.
- **Test cases:**
  - **api:**
    - TC-JRN-003-11: `createdByName` for an entry the caller posted; for a module's entry, the document's poster; `null` where `created_by` names no user of the company; never another tenant's user.
    - TC-JRN-002-19: a token per field (reference, account code, account name, line description, cost centre name, business line code, project name, branch code, author's name, amount `q 1,250.00` and `1250`, date `15/03/2026`); two tokens ANDed.
    - TC-JRN-002-20: a partner's name finds the entry for `supplier.read` and nothing for a caller without it; an employee's for `employee.read`. It lives in `partners`' `common/JournalPartnerApiTest.kt`, where TC-JRN-002-18 and TC-JRN-003-09 live (a `ledger` test cannot reach `partners`).
    - TC-JRN-002-21: 9 tokens refused; `%` and `_` taken as text; another tenant's account or user name finds nothing.
  - **volume:** TC-JRN-002-22, in `JournalIndexPlanTest`: the wide search over one year with one rare token and with 8 rare tokens (the worst case: 8 `EXISTS` per entry), each asserted under `SEARCH_BUDGET_MS`. `LedgerSeed.volume` writes no line description, so the test first gives a share of the busy tenant's lines one, with the user triggers off and a `VACUUM (ANALYZE)` after, as `namePartners` does (`JournalIndexPlanTest.kt:60-80`).
  - **e2e:**
    - TC-JRN-003-12: "Imprimir" on a voided entry. The print layout shows "ANULADA", the reason, the reversal's number, the lines with their dimensions, "Registrada por" with the user's name, and "Diferencia Q 0.00".
    - TC-JRN-001-57: the banner's "Imprimir" opens the entry and its print layout.
    - TC-JRN-002-23: "Consultar partidas" from the entry screen, then a search by an account name.
    - TC-FIN-002-13: a journal book number opens the entry for `contador`. `tesoreria` sees plain numbers and no "Consultar partidas".

### 3. Rules (through `add-business-rule`)
- **BR-JRN-023 (new, Draft): the voucher of an entry** (C-JRN1; ASTRA338 L17499-17703).
  - The "Comprobante contable" is the entry's own record, printed from it as it stands. It has no number, stored copy or status of its own.
  - It shows the entry's facts, its lines with their dimensions, and the totals.
  - It shows the recorder's current name and the time of recording in `America/Guatemala`.
  - For a voided entry: its reason and its reversal. For a reversal: the entry it reverses.
  - The partner shows only to who may read its kind (BR-JRN-017).
  - Who may print it is who may read the entry (`journal.read`).
- **BR-JRN-024 (new, Draft): the search of the register** (C-JRN2; ASTRA338 L17649-17658).
  - **Tokens:** the text splits into at most 8 tokens; each must match; matching ignores case.
  - **Where a token may match:**
    - the number, the reference, the concept or a line's description;
    - a line's account code or name;
    - a line's branch, cost centre, business line or project, by code or name;
    - the recorder's name;
    - the partner's code or name (matched on its kind and id together), **only for a partner kind the caller may read** (BR-JRN-017);
    - a token that reads as an amount: the total or a line's debit or credit, to the cent;
    - a token that reads as a date (`DD/MM/YYYY`): the entry's date.
  - **The range:** a search reads at most 366 days (the bound of 2026-11-18).
  - **Accents:** matching folds the Spanish accents (á é í ó ú ü ñ) on both sides, as V338's `norm18` does.
- **BR-FIN-001:** "Enforced by" gains UC-JRN-002's search, which finds posted and voided entries alike.
- **BR-JRN-025:** spare.

### 4. Design
**The voucher (web, area `ledger`):**
- A `bba-entry-voucher` component on the entry page (`detail-page`), `.print-only`, with the page `.no-print` while it prints. The page host takes `.print-landscape` (letter landscape).
- It is drawn from the UC-JRN-003 answer already loaded (one data path: `patterns.md:94`), never from V338's shadow-DOM sheet (L17569-17594).
- "Imprimir" (icon `print`) sits in the page header's actions.
- The banner's "Imprimir" navigates to `/contabilidad/partidas/:id?imprimir=1`. The page prints once the entry has loaded, then drops the parameter.
- **The heading:** the company's legal name and NIT (UC-ORG-001, open to any session). The issuer heading of `report-header.ts:65-70` is promoted to `widgets` as `bba-print-issuer` (its second use: `web/CLAUDE.md:36`), and `reporting`'s header uses it.
- **The facts:** "Fecha contable", "Referencia", "Sucursal / Agencia" ("Varias" when the lines differ), "Origen" (the type's and origin's labels the page already shows), "Concepto", and "Socio de negocios" when the answer names a partner the caller may read.
- **The lines:** account code and name, description, cost centre, business line, and the project when any line has one, as a second line under the business line; debit; credit.
- **The foot:** "Totales de la partida", then "Registrada por" (`createdByName`, "—" if `null`), "Fecha de registro" (`createdAt`, `es-GT`, `America/Guatemala`, 24 h) and "Diferencia" (debits less credits of the lines answered: always Q 0.00, BR-JRN-001).
- Spanish keys under `ledger.voucher.*`.

**`createdByName`:** `JournalService.get` asks `ActorDirectory.namesOf(setOf(createdBy))` after the read. It is added to the detail answer only, not to the register's items (V338's list has no author column). `backend/openapi.json` is regenerated.

**The search (`JournalService.list`):**
1. **Normalise:** fold accents and lower the case (Kotlin for the id sets; in SQL `translate(lower(x), 'áéíóúüñ', 'aeiouun')` on each text column, the token folded the same way; no index serves the ILIKE anyway, so the fold costs nothing an index would have saved; it is measured with the rest). Strip a `q`/`Q` directly before digits (with spaces) and the thousands commas, as V338 does (L17649). Split on whitespace; more than 8 tokens answers `QUERY_PARAM_INVALID`.
2. **Resolve each token to id sets** before the statement:
   - the tenant's accounts by code or name (the chart, hundreds of rows, read once per request);
   - the four dimension kinds through `Dimensions.all`, filtered in Kotlin;
   - partners through `PartnerDirectory.matching(token, session.permissions, 500)`, grouped by kind;
   - users through `ActorDirectory.idsNamed(token, 500)`;
   - an amount: `^\d+(\.\d{1,2})?$` read as cents;
   - a date: `DD/MM/YYYY`.
3. **Build one condition per token,** ANDed (all values are bound parameters; sets go as arrays):
   ```
   (e.number ILIKE :tN ESCAPE '\' OR e.reference ILIKE :tN … OR e.concept ILIKE :tN … OR e.total = :amtN OR e.entry_date = :dateN
    OR (e.partner_kind = 'SUPPLIER' AND e.partner_id = ANY(:suppliersN)) OR (… 'CUSTOMER' …) OR (… 'EMPLOYEE' …)
    OR e.created_by = ANY(:usersN)
    OR EXISTS (SELECT 1 FROM journal_entry_line l WHERE l.tenant_id = e.tenant_id AND l.entry_id = e.id
               AND (l.description ILIKE :tN … OR l.account_id = ANY(:accountsN) OR l.branch_id = ANY(:branchesN)
                    OR l.cost_center_id = ANY(:centersN) OR l.business_line_id = ANY(:linesN) OR l.project_id = ANY(:projectsN)
                    OR l.debit = :amtN OR l.credit = :amtN)))
   ```
   An empty set or an absent amount or date drops its term.
4. **Order and paging:** the order, the paging, the 366-day bound and the 5 s timeout stay as they are.

**Volume:**
- `JournalIndexPlanTest` adds the wide search with a rare term (no id set matches) and with a common account name, over one year. Both are asserted under `SEARCH_BUDGET_MS` (150 ms). The plans and times go to `UseCase-JRN.md` "Entities" and to the stale comment's place.
- **If the rare-term plan fails the budget,** the build records the figure and takes the cheaper fix that passes, as a provisional call reported at the wave's end:
  - (i) an index `journal_entry_line (tenant_id, entry_date, entry_id)`. This is a `ledger` migration that adds write cost to every posting: re-measure `JournalPostingCostTest`; db-reviewer. It is not guard, period or posting-date work.
  - (ii) the line description dropped from the search, keeping the account and dimension terms, which the existing indexes serve.
- **Ruled out:** a stored, trigger-written search text on `journal_entry`. It would change the journal's guarded write path (serial ledger core).

**Buttons and links (web):**
- "Consultar partidas" (icon `search`) on the entry screen's header beside "Ir al registro" (`entry-page.html:2`), and on the journal book's header. Both are shown only for `journal.read`. They open `/contabilidad/partidas` with the search box focused.
- The journal book's numbers link like the general ledger's.
- Every such link (journal book, `general-ledger-page.html:120,237`) renders as plain text without `journal.read` (`session.can`).
- No menu change; nothing in `rail.ts`.

### 5. Stages (each ends green on `scripts/verify.sh`)
1. **F1-1, the voucher.**
   - Backend: `createdByName`, BR-JRN-023, TC-JRN-003-11 in `JournalReadApiTest`.
   - Web: `bba-print-issuer` promoted, the voucher, the banner's "Imprimir".
   - Specs: `web/e2e/journal.spec.ts` (TC-JRN-003-12, TC-JRN-001-57, with TC-JRN-003-01 and TC-JRN-003-10 still passing), and `fin.reports.spec.ts`, which asserts the print heading (`print-company`).
2. **F1-2, the search.**
   - Backend:
     - the two `api` methods with their implementations in `auth` and `partners` (tests in those modules: tenant-bound, the permission filter);
     - UC-JRN-002 revised, BR-JRN-024, TC-JRN-002-19..21 in `JournalReadApiTest`;
     - TC-JRN-002-22 in `JournalIndexPlanTest` (`verify.sh --full`);
     - the stale comment fixed.
   - Web: the buttons and the links.
   - Specs: `journal.spec.ts` (TC-JRN-002-23, TC-JRN-002-01, TC-JRN-002-14), `fin.reports.spec.ts` (TC-FIN-002-13, TC-FIN-002-12).
   - No seed or demo count moves.

### 6. Touches the serial core and other tracks
- **Serial core:** none. Reads only: no posting, void, period, posting date or journal guard.
- **The advisor's merge gate:** applies only if the fallback (i) migration is taken.
- **`auth` (T-UI's module):** F1-2 adds one method to `AuthActorDirectory`. T-UI's company switch does not touch it; whichever merges second rebases.
- **`partners`:** one method on `JdbcPartnerDirectory`. T-PRL-HR edits the employee record, not this class.
- **The interfaces' implementers:** `AuthActorDirectory` is the only implementation of `ActorDirectory`, and `JdbcPartnerDirectory` the only one of `PartnerDirectory`. No test stub implements either (grep of 2026-12-19), so the new methods break nothing else.
- **`reporting` web (T-UI's C-REP-1):** T-UI works on other pages. `areas/reporting/i18n/es.json` and `report-header.ts` (the issuer moves to `widgets`) are shared; T-FIN merges its F1-1 first and T-UI rebases.
- **T-ASOC:** the ASOC tenant's entries print and search the same way. Its chart's codes and names are what the voucher shows.

### 7. Conflicts
None. BR-JRN-017 (Draft) holds: a partner's name is neither shown nor searchable without its kind's read code. BR-APR-005 (Confirmed) holds: the voucher and the search stay behind `journal.read`.

### 8. Reversed answers
None.

### 9. Taken provisionally (Claude's, provisional, V338 build plan)
- **The permission is `journal.read`, not V338's `reportes` (L17503).** The voucher, the search and the books' links to an entry all need it. `TESORERIA` (which has `report.read` only) sees plain numbers; an administrator may grant it `journal.read`.
- **The general ledgers' existing links** are gated on `journal.read` too: today a holder of only `report.read` follows them to a 403.
- **"Diferencia"** is shown, computed from the lines (always Q 0.00). V338's mismatch warning (L17533, L17555) is left out: BR-JRN-001 and the database make it impossible.
- **"Registrada por" is the recorder's current name.** No name is stored on the entry.
- **The search's amount** matches the total or any line's amount exactly. V338 matches the total as a substring.
- **The search stays bounded to 366 days.** V338 searches all history; ours reads at most a year because no index can serve it (`V20261118100300:147-150`). Accents are folded as V338 does, with `translate()` (no `unaccent` extension is installed).
- **No origin labels in the search.** Origin and type stay filters, as today. The number without punctuation is not matched.
- **At most 8 tokens,** if the 8-token case passes the budget; otherwise the cap is lowered to the largest count that passes, and the figure is reported. Partner and user id sets are capped at 500 per token. A broader token is matched on the other fields only, which the use case states.
- **The date filter stays a range** (from, to). V338 has one day. The status filter is unchanged.
- **The banner's "Imprimir"** opens the entry's page and prints it, rather than printing over the entry screen.
- **The issuer heading** is promoted to `widgets` (`bba-print-issuer`) for its second use.
- **If the search misses its budget,** the fallback is the cheaper of the index and dropping the line description, reported at the wave's end.

### 10. What the user decides
Nothing. Every point is a small call, listed in section 9.

### 11. V338 parity notes
- **Left out:**
  - the search as a modal dialog over the entry screen (L17602-17682): ours is the register page, which already holds the filters and the pages;
  - "Volver a resultados", and Ctrl+P bound inside the dialog;
  - the exclusion of `NOMINA_ENSAYO` (practice entries do not exist here).
- **Same result:** V338's `own()` check of the company on each line (L17504). Here the tenant is the company (ADR-0004), and V338 itself offers only "EMPRESA" (L17710).
- **Out per the prompt:** company "Consolidado"/"Todas" (V338 removed them; ADR-0004); the payroll practice book merged into the journal book (L21612, the ANT split).

---

## F2: "Todas las cuentas" in the trial balance and the general ledger (C-FIN2, C-FIN3)

### What already exists (checked 2026-12-19)

**The trial balance (UC-FIN-001):**
- It leaves out "rows with nothing in any column" (`backend/usecase/FIN/UC-FIN-001.md:5`), at a level from 1 to 6.
- It takes the four dimension filters (V270 F1).

**The general ledger of many accounts (UC-FIN-010):**
- It lists every posting account in the code range, **in any status**, with an opening other than zero or a line in the range (`BR-FIN-011`, `backend/rules/BR-FIN.md:80-89`; `UC-FIN-010.md:5`).
- It pages by a cursor whose `size` counts lines, where "an account with an opening and no line counts as one" (`UC-FIN-010.md:81-83`).
- The print and CSV keep the books' limits: 50 000 lines, about 5 000 rows, `FIN_EXPORT_TOO_LARGE` (`backend/ERROR_CODES.md:168`).

**The web:**
- The general ledger's "Alcance" offers "Una cuenta" (UC-FIN-003), "Todas las cuentas" and "Rango de cuentas" (`web/projects/areas/reporting/i18n/es.json:144-149`).
- **Our "Todas las cuentas" is V338's "Con saldo o movimiento".**

**V338:**
- **Trial balance** (`renderBC` L21733-21750): "Detalle" "Con saldo o movimiento" / "Todas las cuentas" (`solAll`, L21880, L21906). With "Todas" every posting account counts (`leaf()`, L21530: the official ones, inactive included), grouped to the level, zero rows included (L21736).
- **General ledger** (`majorChoice337` L21791-21794, `renderMA` L21795-21840): "Todas las cuentas" (`@all`, every posting account; one without movement shows a single row "Sin movimiento · Saldo anterior = saldo final", L21818-21823), "Con saldo o movimiento" (`@activity`) or one account (L21907).

### 1. Entities
None: reads of `reporting.fin`. No migration, permission or error code.

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-FIN-001 (rev.) | Trial balance: `accounts=ALL` adds every account at the level that has a posting account under it (and every posting account above the level), any status, zero rows included; `WITH_ACTIVITY` (default) as today | `GET /api/v1/reports/trial-balance` + `accounts` (CSV alike) | `report.read` | BR-FIN-003 (rev.), BR-FIN-016, BR-FIN-001 |
| UC-FIN-010 (rev.) | General ledger of many accounts: `accounts=ALL` lists every posting account in the code range, any status. One with neither opening nor line is a block with its opening (zero) and the flag `idle` (the web: "Sin movimiento · Saldo anterior = saldo final") | `GET /api/v1/reports/general-ledger-book` + `accounts` (CSV alike) | `report.read` | BR-FIN-011 (rev.), BR-FIN-016, BR-FIN-007 |

- **Error flows:** an `accounts` value outside `ALL`, `WITH_ACTIVITY` answers `400 QUERY_PARAM_INVALID` (`params.param` `accounts`). The limits are unchanged (`FIN_EXPORT_TOO_LARGE`).
- **Test cases:**
  - **api:**
    - TC-FIN-001-16: `ALL` at levels 4 and 6 holds a zero row for an account never used and for an inactive one; the totals and the three checks equal `WITH_ACTIVITY`'s; under a branch filter the same rows, with the filtered figures; the CSV alike.
    - TC-FIN-010-13: `ALL` over a code range holds an idle block (counted as one against `size`; the cursor crosses it); the totals equal `WITH_ACTIVITY`'s; the CSV row "Sin movimiento"; the parameter checked.
  - **e2e:**
    - TC-FIN-001-17: "Detalle: Todas las cuentas" on screen, in the URL.
    - TC-FIN-010-14: "Alcance: Todas las cuentas" shows an idle account; "Con saldo o movimiento" is the former "Todas las cuentas".

### 3. Rules (through `add-business-rule`)
- **BR-FIN-003 (Draft) revised** (C-FIN2; ASTRA338 L21736, L21906). "Rows with nothing in any column are left out" becomes the default. On request, every account of the level that a posting account reaches, and every posting account above the level, is shown, any status, zero rows included. The checks and totals do not change.
- **BR-FIN-011 (Draft) revised** (C-FIN3; ASTRA338 L21791-21823).
  - The scope "with an opening or a line" stays the default; it is renamed "Con saldo o movimiento".
  - A second scope, "Todas las cuentas", takes every posting account in the code range, any status. An account with neither opening nor line shows its zero opening as its closing, "Sin movimiento".
  - It counts as one row against the books' limits, which stay at 50 000 lines and about 5 000 rows (user 2026-12-07).
- **BR-FIN-020..022:** not used.

### 4. Design
- **The parameter:** one name for both books, `accounts`, with values `WITH_ACTIVITY` (default; the answer as today) and `ALL`. The CSV takes it, and its `report.export` event carries it.
- **The trial balance:**
  - With `ALL`, the rows come from the chart: every posting account, grouped to its ancestor at the level as today.
  - An account with no figure enters with zeros, so a group with only idle descendants shows as a zero row. A grouping account with no posting descendant shows nothing, as in V338.
  - Under a dimension filter, the same rows with the filtered figures.
- **The general ledger:**
  - With `ALL`, the account list is every posting account whose code is in the range (the existing `accountFrom`/`accountTo` rule), by code.
  - An idle account is a block with `opening` 0, no lines, `closing` 0 and `idle: true`. It counts as one unit against `size`, as an opening-only block does today.
  - The cursor and the limits are unchanged.
  - The V41 chart has 251 posting accounts of 364 (`db/seeds/data/chart_of_accounts_v41.csv`), plus the company's own: `ALL` adds at most that many rows to the 5 000.
- **Web** (area `reporting`):
  - Trial balance: a `bba-select` "Detalle" with "Con saldo o movimiento" / "Todas las cuentas", URL `detalle=todas`.
  - General ledger: "Alcance" becomes "Una cuenta", "Todas las cuentas" (new, `ALL`), "Con saldo o movimiento" (the former "Todas las cuentas") and "Rango de cuentas" (`WITH_ACTIVITY` over the range).
  - The URL: `?alcance=todas` (today's value for "Todas las cuentas", `general-ledger-page.ts:55`) moves to the new `ALL`, whose label it matches; "Con saldo o movimiento" takes `?alcance=movimiento`. An old link then shows the superset, idle blocks included, and nothing less.
  - An idle block shows its heading and one row "Sin movimiento" with the opening as closing.
  - Spanish keys under `reporting.trialBalance.detail.*` and `reporting.generalLedger.scope.*`.
- **Volume:** no new measure. `ALL` reads the chart, which is already read, and the same balances.

### 5. Stages (each ends green on `scripts/verify.sh`)
1. **F2-1, backend:**
   - UC-FIN-001 and UC-FIN-010 revised; BR-FIN-003 and BR-FIN-011 revised;
   - tests in `TrialBalanceDatesApiTest`/`ReportApiTest` and `GeneralLedgerBookApiTest`;
   - `openapi.json` regenerated;
   - the `UseCase-FIN.md` parity rows re-pointed to ASTRA338.
2. **F2-2, web:**
   - `web/e2e/fin.reports.spec.ts`: TC-FIN-001-17 and TC-FIN-010-14 new; TC-FIN-001-01, TC-FIN-001-15 and the general ledger's existing scope tests updated for the renamed option.
   - No seed or demo count moves.

### 6. Touches the serial core and other tracks
- **Serial core:** none.
- **T-UI:** shares `areas/reporting/i18n/es.json` (different keys).
- **T-ASOC:** the ASOC tenant's 192-account chart has 5- and 7-digit posting codes (V338:Q8). "Todas las cuentas" lists whatever posting accounts its chart has, so it needs nothing of F2. Its level scheme is T-ASOC's (see F3).

### 7. Conflicts
None. BR-FIN-003 and BR-FIN-011 are Draft. B4 (`docs/decisions/register.md:356`, "adopt" V136's general ledger) is kept as the default scope, not reversed.

### 8. Reversed answers
None.

### 9. Taken provisionally (Claude's, provisional, V338 build plan)
- **The default stays "Con saldo o movimiento" in both books and in the API.** V338's general ledger opens on "Todas las cuentas" (L21793). A chart of idle blocks spends the 5 000-row limit for nothing.
- **"Todas las cuentas" includes inactive accounts,** as V338's `leaf()` does (L21530) and as UC-FIN-010 already lists accounts "in any status".
- **The web offers `ALL` only as the whole chart.** A range of codes keeps "Con saldo o movimiento". The API accepts `ALL` with a range.
- **A grouping account with no posting account under it** shows no row in the trial balance, as in V338.
- **One parameter name, `accounts`,** for both books.
- **`?alcance=todas` moves to the new "Todas las cuentas".** An old link shows the superset.

### 10. What the user decides
Nothing.

### 11. V338 parity notes
- **Left out:** V338's "Folio inicial propuesto" (L21908) is not new; the legal folios stay BR-REP-001's.
- **Already ours:** the region and branch filters (V270 F1, BR-FIN-016); the general ledger's links to the entry (F1 only gates them).

---

## F3: "Nueva subcuenta" from the chart's header, with its settings (C-COA1, C-COA2)

### What already exists (checked 2026-12-19)

**UC-COA-005 today:**
- It is opened from the card of an active grouping account (`backend/usecase/COA/UC-COA-005.md:13,24`; `web/projects/areas/ledger/src/chart/account-card.html:94-95`, `sub-account-dialog.ts`).
- Step 5 accepts only `parentId`, `code` and `name`; any other field is `UNKNOWN_FIELD` (`UC-COA-005.md:28,72`).
- The account is created with "the four control settings off" (`:17`).
- The parity rows (`backend/usecase/UseCase-COA.md:66-67`) record the header button as a deliberate difference.

**UC-COA-004** sets the flags and the defaults:
- through `PATCH /accounts/{id}`, needing `account.update` (`UC-COA-004.md:13-36`);
- defaults read through `org.api.Dimensions`; an inactive one answers `COA_DEFAULT_DIMENSION_INACTIVE`;
- a grouping account answers `COA_ACCOUNT_NOT_POSTING` (`backend/ERROR_CODES.md:142,147`).
- The default branch is not ported (`UseCase-COA.md:13,62`; BR-DIM-002).

**The database:**
- `bba_app` may INSERT on `account` only `tenant_id, code, name, parent_id, role` and the audit columns (`db/migrations/V20261120130000__coa_company_account.sql:77`).
- The flags and defaults are UPDATE grants (`V20261113120400__coa_account.sql:73`, `V20261120170100__coa_account_default_dimensions.sql:42`).
- `account_settings_ck` keeps the flags and the defaults off grouping accounts (`V20261113120400__coa_account.sql:57`, restated whole in `V20261120170100__coa_account_default_dimensions.sql:35-40`).
- `account_code_ck` admits lengths 1, 2, 3, 5, 7 and 9, starting 1-6 (`:47`).
- The only triggers on `account`: `account_company_guard_tg` (BEFORE INSERT), `account_system_role_guard_tg` and `account_status_guard_tg`.

**Profiles:** in the demo, only `ADMIN` holds `account.create` and `account.update` (`db/seeds/020_demo_profiles.sql:101,103`).

**V338** (`createAccount41` ASTRA338 L20968-21150, the only definition):
- The header button is always enabled (L20948).
- "Cuenta superior" is a picker of active grouping accounts (L20972-20973, L21023-21024), preselected to the selected group or to a selected posting account's parent, with the hint "La nueva subcuenta quedará al mismo nivel que …" (L21078).
- The level is shown (L21055).
- The code proposed is the largest suffix plus one, else the first free (L21064-21068).
- The role follows the level (L21069-21073).
- For a posting account: "Sucursal" ("Según usuario y documento"), "Centro de costo", "Línea de negocio" and "Proyecto" defaults, and the three "Exigir" checks (L21031-21037, read at L21102).
- The name is at most 120 characters (L21029).
- The `assoc` branch (L20970, L20980-20981, L21074-21077, L21096-21101: bank use, "Función en otros módulos", posting accounts at 5 and 7 digits) is T-ASOC's.

### 1. Entities
- **Owner:** `ledger` (`ledger.coa`).
- **Migration `coa_account_create_settings`:** `GRANT INSERT (require_cost_center, require_business_line, require_project, default_cost_center_id, default_business_line_id, default_project_id) ON account TO bba_app`.
  - It is one statement with its header citing UC-COA-005 and BR-COA-004; db-reviewer.
  - Not journal, period or posting-date work.
  - One INSERT keeps `version` 1 and `ETag "1"`.
  - `account_settings_ck`, as restated with the defaults (`V20261120170100__coa_account_default_dimensions.sql:35-40`), already refuses flags and defaults on a grouping account at insert, as the database's second line.
- **Audit:** the one `account.create` event's `after` adds the settings sent, the defaults as the values' codes, as `account.update` writes them (`UC-COA-004.md:33`).

### 2. Use cases
| UC | Title | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-COA-005 (rev.) | Create a sub-account from the card or from the chart's header (parent picker); a posting sub-account may carry `requireCostCenter`, `requireBusinessLine`, `requireProject`, `defaultCostCenterId`, `defaultBusinessLineId`, `defaultProjectId`, saved with the account in one transaction and one audit event | `POST /api/v1/accounts` | `account.create`; **plus `account.update` when any setting is sent** | BR-COA-006 (rev.), BR-COA-004 (rev.), BR-DIM-002 (rev.), BR-COA-001, BR-COA-005, BR-APR-005 |

**New flows in UC-COA-005:**
- **A3: from the chart's header** (C-COA1).
  - "Nueva subcuenta" opens the dialog with "Cuenta superior", a picker of the active grouping accounts (from the chart already loaded by UC-COA-002, by code).
  - It is preselected to the selected grouping account, or to the parent of a selected posting account, with the hint "La nueva subcuenta quedará al mismo nivel que {code}".
  - Changing the parent re-proposes the code, the level and the role.
  - The card's button stays and opens the dialog with its parent fixed.
- **A4: a posting sub-account with its settings** (C-COA2).
  - At level 6, for a holder of `account.update`, the dialog shows "Dimensiones y configuración de movimientos": "Centro de costo" ("Según operación"), "Línea de negocio" ("Según operación") and "Proyecto" ("Sin proyecto preasignado"), each the active values read with UC-DIM-001, and the checks "Exigir centro de costo", "Exigir línea de negocio" and "Exigir proyecto".
  - Only the fields set are sent.
  - Step 6 also reads each default through `Dimensions`, as UC-COA-004 step 4 does.

**New error flows in UC-COA-005:**
- **E9 `AUTH_FORBIDDEN`** (403, `params.permission` `account.update`): any of the six fields sent, whatever its value, by a caller without `account.update`. Checked after the body is parsed, before the parent is read. Nothing is created.
- **E10 `COA_ACCOUNT_NOT_POSTING`** (422): a setting sent for a grouping sub-account (levels 2 to 5).
- **E11 `COA_DEFAULT_DIMENSION_INACTIVE`** (422, `field`, `code`): an inactive default.
- **E5 widened:**
  - a default that is not a UUID gives `INVALID_FORMAT`;
  - a default that is not a value of its kind in the tenant gives `REFERENCE_NOT_FOUND`;
  - a flag that is not a boolean or is `null` gives `INVALID_FORMAT` or `REQUIRED`;
  - `budgetable` and `partnerKind` remain `UNKNOWN_FIELD`.

**Test cases** (TC-COA-005-19..23 api, -24 e2e):
- **api:**
  - TC-COA-005-19: a posting sub-account with two flags and two defaults: `201`, `version` 1, the settings in the answer and in `GET`, one `account.create` event with them.
  - TC-COA-005-20: settings without `account.update`: 403, nothing created, no event.
  - TC-COA-005-21: settings on a level-5 code: `COA_ACCOUNT_NOT_POSTING`.
  - TC-COA-005-22: an inactive default; another tenant's default; another kind's id.
  - TC-COA-005-23: an entry on the new account without its required cost centre is refused (`JRN_LINE_DIMENSION_REQUIRED`, BR-JRN-013). The prefill of the default on the entry screen is TC-COA-005-24's.
- **e2e:**
  - TC-COA-005-24: the header's "Nueva subcuenta" with a posting account selected proposes its parent; a changed parent re-proposes the code; the settings are saved and shown on the new card; a new entry line on the account starts with its default cost centre.
  - TC-COA-005-01 and TC-COA-005-17 still pass.

### 3. Rules (through `add-business-rule`)
- **BR-COA-006 (Draft) revised** (C-COA1, C-COA2). "Enforced by" adds the header's path. The statement adds: a posting sub-account may be created with its control settings (BR-COA-004) and its default dimensions (BR-DIM-002).
- **BR-COA-004 (Draft) revised** (C-COA2). The settings may be set at creation as well as later. Both ways need `account.update`. Grouping accounts take none.
- **BR-DIM-002 (Draft) revised** (C-COA2). "Enforced by" adds UC-COA-005. The default branch stays out.
- **BR-COA-010, BR-COA-011:** not used.

### 4. Design
- **The permission exception.** One endpoint needs a second code when the body carries settings. It is written in UC-COA-005's API section and in the exceptions of `backend/PERMISSIONS.md:11`, as UC-PUR-007's `purchase_order.approve_unlimited` is. Reason: the settings are `account.update`'s (UC-COA-004), and creating an account must not open a second path around it. No profile changes: only `ADMIN` holds `account.create`.
- **Service** (`ledger.coa`):
  - The body reader takes the six optional fields.
  - The check order is: body, `account.update`, parent, code, settings.
  - Then one `INSERT` naming the settings sent and one `AuditWriter.write`.
  - Defaults are read with the same `Dimensions` call as UC-COA-004.
- **Web** (area `ledger`; no menu change):
  - The chart page header gets "Nueva subcuenta" (icon `add`), shown for `account.create`.
  - `sub-account-dialog.ts` takes either a fixed parent (the card) or a picker (the header).
  - The settings section shows only for level 6 and only for `account.update`.
  - Its labels are the card's (UC-COA-004 step 1), so the keys are shared.
- **`UseCase-COA.md`:** the parity rows (`:66-67`) are re-pointed to ASTRA338 L20948, L20968-21150. "On the card" becomes "on the card and in the header".

### 5. Stages (each ends green on `scripts/verify.sh`)
1. **F3-1, backend:**
   - the migration (db-reviewer, then the advisor's merge gate for a migration);
   - UC-COA-005 revised; BR-COA-004, BR-COA-006 and BR-DIM-002 revised;
   - `PERMISSIONS.md`'s exception line; `ERROR_CODES.md` "Raised by" for `COA_ACCOUNT_NOT_POSTING` and `COA_DEFAULT_DIMENSION_INACTIVE`;
   - tests in `AccountCreateApiTest` (TC-COA-005-19..22), and TC-COA-005-23 in `AccountDefaultsApiTest`;
   - `openapi.json` regenerated.
2. **F3-2, web:**
   - `web/e2e/coa.chart.spec.ts` (TC-COA-005-24; TC-COA-005-01 and TC-COA-005-17 still pass).
   - No seed or demo count moves.

### 6. Touches the serial core and other tracks
- **Serial core:** none. The migration is a column grant on `account`; no journal guard, period or posting-date object.
- **T-ASOC (S1) also revises UC-COA-005 and BR-COA-006** for the association's chart: posting accounts at 5 and 7 digits, against `account_code_ck`'s level scheme and BR-COA-006's "posting at level 6"; "Función en otros módulos" at creation (ASTRA338 L20980-20981, L21074-21077, L21096-21101).
  - **F3 merges first** (it is T-FIN's first slice), and T-ASOC rebases its revision onto F3's text.
  - Its own fields go through the same exception if they are `account.update`'s.
  - F3 does not touch the code-length rules.

### 7. Conflicts
None. BR-COA-004, BR-COA-006 and BR-DIM-002 are Draft. BR-APR-005 (Confirmed) is kept: the settings still need `account.update`.

### 8. Reversed answers
None.
- The parity row that placed the button only on the card (`UseCase-COA.md:66`) was a design choice, not a register answer.
- The default branch not ported (7d, `UseCase-COA.md:13`) is kept. V338's "Sucursal" default reads "Según usuario y documento" (L21031), which is our behaviour.

### 9. Taken provisionally (Claude's, provisional, V338 build plan)
- **Creation takes V338's six settings only** (three flags, three defaults). `budgetable` and `partnerKind` stay UC-COA-004's: V338's dialog has neither, and accounts are created with `budgeted: false` (L21112).
- **Any setting sent, whatever its value, needs `account.update`.** The web sends only what was set and shows the section only to holders of `account.update`.
- **A column-grant migration rather than insert-then-update,** so the row is created whole at version 1.
- **The name keeps our 200-character limit.** V338 allows 120.
- **The card's button stays beside the header's.**
- **V338's weaker parent check** (`eligible`, L20972, L21094) is not ported: UC-COA-005's E1 to E4 stand.

### 10. What the user decides
Nothing.

### 11. V338 parity notes
- **Left out:**
  - the default branch (BR-DIM-002, decided before);
  - V338's undo-on-storage-failure logic (L21103-21128), which is browser storage scaffolding;
  - the `assoc` branch, which is T-ASOC's.
- **Same result:** the proposed code, the role by level and the first free code (BR-COA-006 as built; `UC-COA-005.md:25`).

## Build log (provisional)

- 2026-12-19, F3: the header picker offers the active grouping accounts of the open drawer (the chart UC-COA-002 loaded), not the whole chart; a parent in another family needs that drawer opened first. Why: no extra request, UC-COA-005 A3 said "from the chart already loaded".
- 2026-12-19, F3: with nothing selected, or a selected account with no active grouping parent, the picker preselects the first grouping account of the drawer. Why: the dialog always needs a parent.
- 2026-12-19, F3: the insert names all six settings columns (false and null when not sent) instead of only those sent; same stored row, one statement. A `null` default in the body counts as "sent" for the `account.update` check, as the list says (whatever its value).
- 2026-12-19, F3: the defaults pickers in the dialog also need `dimension.read` (as the card); the three flags need only `account.update`.
- 2026-12-19, F3: TC-COA-005-23 lives in `JournalDimensionApiTest` (it needs the journal test World), not `AccountDefaultsApiTest`.
- 2026-12-19, F2: the idle account's row is flagged by `idle` on the block (absent when false), not by a new endpoint or a second list; the web hides the block's totals row for it and shows the "Sin movimiento" row.
- 2026-12-19, F2: the web's "Todas las cuentas" scope has no code range (as the list says); the old `?alcance=todas` URL now means `ALL`, "Con saldo o movimiento" is `?alcance=movimiento`. The two existing e2e specs that picked "Todas las cuentas" (TC-FIN-010-01, TC-FIN-003-12) now pick "Con saldo o movimiento", which is what they meant.
- 2026-12-19, F2: `accounts=ALL` in the trial balance reads posting accounts by `role = 'POSTING'` (new `FinData.postingAccounts()`), not by level 6, so it holds for T-ASOC's 5- and 7-digit posting codes.
- 2026-12-19, F1: `createdByName` is on the entry's detail answer only (also the posting answer, which is the same type); the register's items do not carry it. The recorder is asked of `ActorDirectory.namesOf` once per read.
- 2026-12-19, F1: the voucher reads the reversal's number of a voided entry with one more `GET` of the reversal when "Imprimir" is pressed (the answer holds only its id); for a reversal the original's number is the entry's `reference`.
- 2026-12-19, F1: `bba-print-issuer` loads the company on demand (`load()`), as the report header did at the first print, so no report or entry page reads the company before printing.
- 2026-12-19, F1: the search tokens and the new `api` methods: `q` before digits is dropped only when glued to or followed by spaces and then digits, and the commas of thousands only between a digit and three digits; a date token is `DD/MM/YYYY` only (no ISO). The id sets are capped at 500 per token and per kind.
- 2026-12-19, F1: TC-JRN-002-19 and -21 live in a new `JournalSearchApiTest` (the search has its own fixtures: dimensions, a second user), TC-JRN-003-11 in `JournalReadApiTest`, TC-JRN-002-20 in `partners` (`JournalPartnerApiTest`); `searchCondition` is `internal` so that `JournalIndexPlanTest` plans the very statement the service builds.
- 2026-12-19, F1: the general ledgers' number links were already gated on `journal.read` on main (checked 2026-12-19); the journal book's links, the register's `?buscar=1` focus (`bba-search` gets a `focus` input) and "Consultar partidas" on the entry screen and the journal book are new. The entry's detail page has "Imprimir" only, not "Consultar partidas".
- 2026-12-19, F1: **the line's description is not searched** (the list's fallback (ii)): the first volume run of the wide search with one rare token took 297 ms against the 150 ms `SEARCH_BUDGET_MS` (the planner hashes a sequential read of every line of the tenant, 180 ms of it, for the description). No index migration was taken (the fallback (i) would add write cost to every posting and would not bring a year's lines under the budget). V338 matches it; ours does not. Reported for the user.
- 2026-12-19, F1: volume figures (`JournalIndexPlanTest`): the wide search with one rare token 100.6 ms (budget 150 ms); with 8 tokens naming the account on every entry 0.8 ms (the first 51 entries match at once). The 8-token worst case where the early entries fail is not separately measured.
