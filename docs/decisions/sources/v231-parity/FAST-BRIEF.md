# Fast build brief: V231 parity sprint (2026-12-11/12)

You are a builder on one lane of the BBA CORE parity sprint. Your brief names your lane, its stages and the list sections; this file holds the rules every lane shares. Read the root `CLAUDE.md`, then `backend/CLAUDE.md` (or `web/CLAUDE.md` for screens) where you need them. The full procedure, when you need detail, is `/Users/mauricioflores/.claude/plans/v136-parity/BUILD-BRIEF.md`; this file wins where they differ.

## Start
- **Your worktree** was made from main. Run `git merge main` first, then confirm `git log --oneline -1` shows your brief's main commit or later.
- **Your stages run in order.** Commit each stage when its checks are green: `(<parts>) slice <id>: <what>`, ending with the two trailer lines:
  ```
  Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>
  Claude-Session: https://claude.ai/code/session_01B2uCXWCM8CT9fcQuF9LxyV
  ```
- **No version bump. No push.**

## Design and decisions
- Build from the approved list section your brief names. Nothing else is the design.
- The user's standing decision (2026-12-11) is to take each open point's recommended option. Never stop to ask; list your choices in the report.
- Every conflict the list names goes in the Open conflicts table of `backend/rules/README.md`, marked "decided under the standing decision of 2026-12-11", with the recommendation applied. Accountant flags stay provisional.
- A conflict with a Confirmed rule that the list does not name stops your lane. Report it.
- New rules are Draft, written with the `add-business-rule` steps. Use cases and endpoints are written together (`write-usecase`, `add-endpoint`).

## The database
- **Migrations** are numbered from your lane's range in your brief, so lanes never collide.
- **Codes are pre-registered.** The registration migration (`V20261212000000`, once merged) already adds every code the remaining lists add to these constraints:
  - `system_account_role_ck`;
  - the journal type, origin and document checks;
  - the approval subject checks and `approval_subject_steps()`;
  - the statement-claim types, bank-reference kinds and stock-movement kinds.

  **Do not restate those constraints.** If a code you need is missing, stop and report it.
- **When you restate a function or constraint** (any `CREATE OR REPLACE FUNCTION`, any dropped and re-added constraint), copy it from main's newest definition and cite that file in the header:
  ```
  grep -lE "FUNCTION (public\.)?<name>\(|CONSTRAINT <name>" db/migrations/*.sql | sort | tail -1
  ```
  Restate again from main if main changes it before your merge.
- **Reviews:**
  - The `db-reviewer` agent sees every migration.
  - Before committing a stage that posts, voids or approves, ask the advisor once.
  - Break every guard and agreement clause you add with an owner-SQL test that asserts the check's own text.

## Your own verification (no e2e)
Run these per stage:
- the Gradle tests of the modules you touched, through the slot lock: `/private/tmp/claude-501/s/154548166467/scratchpad/tools/gate-slot.sh ./gradlew :modules:<m>:test --max-workers=1 --continue`. Run it from `backend/` with `GRADLE_USER_HOME=$PWD/.gradle-user-home`.
- `ktlintCheck`;
- `python3 -I scripts/contract-check.py`;
- in `web/`, `npm run i18n:check`, `npx ng test <area> --watch=false` for each area you touched, and `npm run boundaries`;
- for screens, `bash .claude/skills/design-system/scripts/design-audit.sh -v <changed paths>`, which must add zero hits.

The e2e suite and the full `scripts/verify.sh` run once on main at the end of the day; do not run them. Still write the e2e specs your use cases name, by their TC ids, and keep the spec hot spots right:
- TC-AUTH-001-01's built list in `web/e2e/auth.sign-in.spec.ts` (every new menu id);
- `coa.chart`'s account and role counts;
- `num.series`' row count (every new series);
- the audit labels.

Before your last test run, `git merge main` again.

## Shared files and labels
- `backend/openapi.json`: regenerate it, never edit it by hand.
- `ERROR_CODES.md` and `PERMISSIONS.md`: one code per row, under your module's heading.
- Every new audit action, entity and field goes in `web/projects/areas/audit/src/log/describe.ts` and the audit `es.json`. Every enum value shown gets a Spanish label.
- `scripts/demo-data.py`: compile only (`python3 -I -m py_compile`). Never run it.

## Environment
- **Shell:** zsh. Write lists out in full, or use `${=VAR}`.
- **Scratch files:** only in `/private/tmp/claude-501/s/154548166467/scratchpad/<your lane>/`. Never write at the scratchpad's top level.
- **Demo password:** export it by pattern only, and never print it:
  ```
  export BBA_DEMO_PASSWORD="$(grep -m1 '^One password for all' db/seeds/README.md | sed -E 's/[^`]*`([^`]+)`.*/\1/')"
  ```
- **Never:**
  - `rm -r`, `git clean`, or `git reset --hard`;
  - touching containers named `bba-*` or `biamx-*` unless your own script started them;
  - copying demo passwords or V231's personal data (associates' names, SAP codes, payroll people);
  - editing root, backend, db or web `CLAUDE.md`, or `docs/architecture/arquitectura-tecnica.md`.
- **What those docs need from you** goes in `/Users/mauricioflores/.claude/plans/v231-parity/docs-owed/<lane>-<stage>.md`, a few lines per doc.
- **Do not hand back while your own test run is going.** If your context runs low, commit what is green, then report exactly what remains.

## Report (30 lines at most)
- **Commits:** one line each.
- **Migrations:** the source of each restatement.
- **Verdicts:** the db-reviewer's and the advisor's, one line each.
- **Tests:** what ran and its counts.
- **Decisions and conflicts recorded:** one line each.
- **Risks and anything not built.**
