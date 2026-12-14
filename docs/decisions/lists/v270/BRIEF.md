# Brief: draft one track's use-case lists for the V270 build (2026-12-14)

You draft the use-case lists of one track of the V270 build: what gets built, which use cases and endpoints, which rules are added or revised, the design that shapes the use-case text, and the stages. The user approves your lists (several tracks in one sitting); a build agent then writes the use cases and the code from them, so they must be precise and checked against the repository.

**You write one file only**: `docs/decisions/lists/v270/<track>.md`, the name your prompt gives. The rest of the repository is read-only for you. Create no worktree or branch, and run no build and no git command that writes.

## Read first
1. `CLAUDE.md`, then `backend/CLAUDE.md` (the modules, and what each `api` offers), `db/CLAUDE.md` and `web/CLAUDE.md`, as far as your track needs them.
2. **The review** `docs/reviews/2026-12-13-prototype-v270.md`:
   - §2: V270 by area;
   - §3: the conflicts R-24..R-51 and the features N-23..N-50;
   - §4: the answers;
   - §5: the tracks and their slices, "Build plan (2026-12-14)".
3. **The answers** in `docs/decisions/register.md`, section "V270" (every R and N row, the ADR rows and the build-plan rows). They are decided: never ask them again.
4. **The accepted ADRs:** ADR-0028 (the menu) and ADR-0029 (budgets: the warning, the reservations, the actual). Also ADR-0017 (the approval engine: how a subject is added, amendments 9 and 12), ADR-0016 (posting from modules) and ADR-0015 (dimensions).
5. **The format to copy**, with its depth: `docs/decisions/sources/v231-parity/lists/18c.md` (frozen history; copy the shape, not its decisions). The procedures the build will follow, to know what it needs (read them, do not run them): `.claude/skills/write-usecase/SKILL.md`, `.claude/skills/add-business-rule/SKILL.md`, `.claude/skills/add-entity/SKILL.md`.
6. **What your track touches:**
   - `backend/usecase/UseCase-<PREFIX>.md` and `backend/rules/BR-<PREFIX>.md`, read by section: `grep -n '^### '` first, never whole;
   - `backend/PERMISSIONS.md`, `backend/ERROR_CODES.md`, `backend/rules/README.md` (Open conflicts);
   - the code and the migrations where a design point depends on what is built.

**V270** (`docs/prototype4/ASTRA_V270.html`, 5.3 MB): **the last definition in the file wins.** Never read it whole: grep, then read small windows, starting from the line numbers the review cites. Its manuals are beside it (`pdftotext -layout` into the session scratchpad, never into the repository). Never copy into your list:
- a person's name, a SAP code, a salary or an id of a real person (the associates' list at V270 L28286, the payroll samples EM-D01..EM-D03): counts and EM-D codes only;
- a demo password;
- the budget "approval key".

## The standing rules of this build (the user, 2026-12-14; register "V270 build plan")
- **Small questions the rounds left open** (a field's default, a label, an edge case): take your recommendation, write it as decided ("Claude's, provisional, V270 build plan"), and list it under "Taken provisionally" (one line each), so the user can overturn it at the wave's end. **Bigger questions** go under "What the user decides" with a recommendation; keep them few. A question is bigger when it changes scope, money or posting, segregation of duties, or what another track builds.
- **Never resolve a rule conflict silently.** A Confirmed rule is never edited to fit, and a new contradiction with one goes under "Conflicts" with both ids. Open conflicts #39 (BR-PRL-002) and #40 (BR-PRL-011) are already recorded. Use cases built on them cite the conflict, are marked provisional, and leave both rules untouched.
- **Draft rules** are revised through `add-business-rule` at the build; list each revision with the register id that drives it.
- **An approval subject your track needs** is an ADR-0017 amendment. Draft it in your list (the subject, its step count, its guard, what the round ties to). The user accepts it with the list; the orchestrator writes one registration migration for every subject.
- **Permission and error codes:** name each with its module prefix and list it. They land with the use cases that use them.
- **The module order** (`backend/CLAUDE.md`): dependencies point down; anything needed from above is an interface in the lower module's `api`. Say which module owns each new table.
- **Invariants:**
  - money in integer cents, quantities in thousandths;
  - `tenant_id` and RLS on every row;
  - authorization decided on the server;
  - segregation of duties (BR-APR-002, BR-APR-007);
  - ISO dates.
- **Menu:** a new screen's entry declares `MenuEntry.group` with the group id of ADR-0028 (`budgets`, `payroll`, `receivables`, `treasury`...). Only T-UI edits `web/projects/web/src/app/shell/rail.ts`.
- **"Touches the serial core"**: name anything in the journal's posting or void, the period close, sign-in, the approval engine, or a constraint several tracks restate (`journal_entry_document_ck`, `system_account_role_ck`, `approval_round_subject_type_ck`, `stock_movement` kinds).

## Output: one list file per track, one section per slice
Start with a title line `# <track> use-case lists (draft for approval, 2026-12-14)` and one paragraph: what the track delivers, the answers that drive it (R-, N- and register ids) and its provisional points. Then, **per slice**, these sections in this order:

1. **Entities:** the owner module, new tables and columns, guards, lock order, audit actions.
2. **Use cases:** a table of UC id, title, endpoint, permission and rules, for new and revised use cases.
3. **Rules:** new and revised, one bullet each, with the deciding id.
4. **Design:** what the use-case text needs (database guards, locks, what a void does, the screens, where they sit in the menu).
5. **Stages:** each one ends green on `scripts/verify.sh`. The web follows as soon as the endpoint's contract is fixed. Name the e2e specs and the seeds whose counts move.
6. **Touches the serial core and other tracks.**
7. **Conflicts.**
8. **Taken provisionally.**
9. **What the user decides.**
10. **V270 parity notes:** what V270 does that this slice leaves out, and why.

Keep it tight. Cite files as `path:line`, and use only the id ranges your prompt gives.

## Your final message
A short report:
- the file path;
- the ids taken per prefix;
- the conflicts;
- the points taken provisionally (one line each);
- what the user decides;
- the serial-core touches;
- the slice order, and what each slice waits for;
- what you could not verify.
