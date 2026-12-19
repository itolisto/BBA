# Brief: draft one track's use-case lists for the V338 build (2026-12-19)

You draft the use-case lists of one track of the V338 build: what gets built, which use cases and endpoints, which rules are added or revised, the design that shapes the use-case text, and the stages. The user approves every track's lists in one sitting; build agents then write the use cases and the code from them, so they must be precise and checked against the repository.

**You write only the files your prompt names** (normally `docs/decisions/lists/v338/<track>.md`). The rest of the repository is read-only for you. Create no worktree or branch, and run no build and no git command that writes.

## Read first
1. `CLAUDE.md`, then `backend/CLAUDE.md` (the modules, their order, and what each `api` offers), `db/CLAUDE.md` and `web/CLAUDE.md`, as far as your track needs them.
2. **The answers** in `docs/decisions/register.md`, section "V338" (V338:Q1..Q9). They are decided: never ask them again. The ones that shape every list:
   - **V338:Q6, the default policy: V338 wins**, except where it breaks security, segregation of duties (BR-APR-002, BR-APR-007), tenancy (ADR-0004) or integer money. There, build V338's intent our way: approvals by permission on authenticated users, never seat passwords or an approval key; the company chosen after the password; no single-user trial. Every earlier answer (an R-, N-, c-, D- or register row) your list reverses under this policy goes under "Reversed answers", one line each with its id.
   - **V338:Q7, labour law:** V338's behaviour is built provisionally, with an Open-conflicts row each (numbers from your prompt), the use cases marked provisional, and a question for the labour reviewer in `docs/decisions/pending.md`. Two safety fixes stay: the finiquito nets severance already paid, and the judicial deduction gets its own account role.
   - **V338:Q5:** payroll has no month-end close. Payment posts NOM and PROV, and NOM credits the bank.
3. **The review evidence.** The lane reports are in `/private/tmp/claude-501/s/177377491954/scratchpad/v338/lanes/` (P1 payroll calculation, P2 personnel, P3 payment and benefits, ACC accounting, TRE-POS-BUD, SHELL, ASOC). Their card ids (V3-C1, P2-1, C-L1, C-TRE-1, C-JRN1, ...) are the scope. The plan's card map tells which slice owns each card: `/Users/mauricioflores/.claude/plans/ok-there-s-a-new-peppy-hopper-of-b6288a7f-6ac6-4fdc-95b6-b878260a889e.md`. A lane's own "recommendation" yields to V338:Q5..Q9.
4. **The prototype.**
   - V338 (`docs/prototype5/BBA_CORE_V338.html`) is packed. Read only the unpacked payloads: `/private/tmp/claude-501/s/177377491954/scratchpad/v338/core-astra.html` and `core-asoc.html` (rebuild them with `python3 -I scripts/prototype-unpack.py <dir>`).
   - Cite their lines as `ASTRA338 L<n>` and `ASOC338 L<n>`; block diffs are in `.../v338/blocks/`.
   - **The last definition in a file wins.** Never read a payload whole: grep, then small windows.
   - V270 (`docs/prototype4/ASTRA_V270.html`) is history; cite it as `V270 L<n>`.
5. **The format to copy:** `docs/decisions/lists/v270/T-PRL.md` (its depth and section order). The V270 brief, `docs/decisions/lists/v270/BRIEF.md`, holds the standing rules this one does not repeat: menu groups, serial core, the module order, codes.
6. **What your track touches:**
   - `backend/usecase/UseCase-<PREFIX>.md` and its folder, and `backend/rules/BR-<PREFIX>.md`, read by section (`grep -n '^### '` first);
   - `backend/PERMISSIONS.md`, `backend/ERROR_CODES.md`, `backend/rules/README.md` (Open conflicts);
   - the code and migrations where a design point depends on what is built.

## Never copy into any file
- From V338's ASOC payload: a name, email, phone, bank account, member code, statement row, an officer's name, or any amount of the trial balance.
- A person's name or SAP code from any prototype. Sample employees are EM-D codes only.
- A demo password, a seat password or an approval key.

Report counts and structure only.

## The standing rules of this build (register V338:Q2)
- **Small open questions** (a default, a label, an edge case): take your recommendation, write it as decided ("Claude's, provisional, V338 build plan"), and list it under "Taken provisionally".
- **Bigger questions** go under "What the user decides", with options and a recommendation. Keep them few. A question is bigger when it changes scope, money or posting, segregation of duties, or what another track builds, *and* V338:Q5..Q9 do not already answer it.
- **Never resolve a rule conflict silently.** A Confirmed rule is never edited to fit. Under V338:Q6 a Confirmed rule that V338 contradicts (outside the invariants) is listed under "Conflicts" with both ids and the policy that decides it; the build then supersedes it through `add-business-rule`.
- **Draft rules** are revised through `add-business-rule` at the build. List each revision with the card or register id that drives it.
- **An approval subject your track needs** is an ADR-0017 amendment. Draft it in your list: the subject, its step count, its guard, what the round ties to. The orchestrator writes one registration migration for every subject (slice PRL-0).
- **Module order** (`backend/CLAUDE.md`): dependencies point down. `payroll` sits below `purchasing` (PAY); anything a lower module needs from a higher one is an interface declared in the lower module's `api` and implemented by the higher module, with the edge added to the table (the `payroll.api.AttendanceHolds` pattern, `backend/CLAUDE.md`). Never in `app`: it holds no feature code. Name the owner module of each new table.
- **Invariants:**
  - money in integer cents, rates in basis points;
  - `tenant_id` and RLS on every row;
  - authorization decided on the server, by permission codes, never profile names;
  - segregation of duties;
  - ISO dates.
- **Menu:** only T-UI edits `web/projects/web/src/app/shell/rail.ts`. Other tracks declare their entries' `MenuEntry.group`.

## Output: one list per track, one section per slice
Title line: `# <track> use-case lists (draft for approval, 2026-12-19)`. Then one paragraph: what the track delivers, the register ids and cards that drive it, and its provisional points.

Per slice, these sections:
1. Entities
2. Use cases (table: UC id, title, endpoint, permission, rules; new and revised)
3. Rules
4. Design
5. Stages (each ends green on `scripts/verify.sh`; name the e2e specs and the seeds whose counts move)
6. Touches the serial core and other tracks
7. Conflicts
8. Reversed answers
9. Taken provisionally
10. What the user decides
11. V338 parity notes (what V338 does that this slice leaves out, and why: scaffolding, an invariant)

Keep it tight. Cite files as `path:line`, and use only the id ranges your prompt gives.

## Your final message
A short report:
- the file path(s);
- the ids taken per prefix;
- the conflicts;
- the reversed answers;
- the points taken provisionally (one line each);
- what the user decides;
- the serial-core touches;
- the slice order and its waits;
- what you could not verify.
