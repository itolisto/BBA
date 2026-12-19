# Decisions

Where the business decisions live: what was asked, what was answered, by whom, and what is still waiting for an answer.

| File | Holds |
|---|---|
| `register.md` | One row per decision id: question, options, answer, date, who decided, the rule, ADR or use case it produced, and its source. Read by section (`grep -n '^## ' docs/decisions/register.md`). |
| `pending.md` | Every decision still waiting, grouped by who decides (the user, the accountant, the labour reviewer, the client), with the question, the options, what is built provisionally and what an answer would change. |
| `lists/v270/` | The per-track use-case lists of the V270 build (since 2026-12-14) and the brief their drafting agents work under (`BRIEF.md`). A list is the user's to approve; once approved, its decisions are copied here, into `register.md`. Editable, unlike `sources/`. |
| `lists/v338/` | The same for the V338 build (since 2026-12-19), under its own `BRIEF.md`. |
| `sources/` | The original question pages, answer files, parity plans and per-slice lists, archived verbatim on 2026-12-12 from the planning folder they were written in (`~/.claude/plans/`, not versioned). Frozen: never edited (`.claude/settings.json` denies it). |

## How a decision is recorded

- A decision the user, the accountant, the labour reviewer or the client takes gets a row in `register.md` in the same change that uses it, and leaves `pending.md` if it was there.
- An open question gets an item in `pending.md`, with the provisional choice as built.
- A rule cites the register id in its Source (`backend/rules/README.md`). An architecture decision is still an ADR (`docs/adr/`); the register links to it.
- Plan files and session notes are never the home of a decision: copy what was decided here before relying on it.

## The sources

| File (under `sources/`) | Date | What it is | Ids it defines |
|---|---|---|---|
| `questions-2026-12-01.md` | 2026-12-01 | The question cards of the page "Decisiones BBA CORE" (a claude.ai artifact) for the V136 prototype and the CFO/CPA manuals; the answers are in `docs/reviews/2026-12-01-prototype-v136-and-manuals.md` §4i | plan of the cards; the texts are in `decisions-page-2026-12-01.html` |
| `decisions-page-2026-12-01.html` | 2026-11-18..12-02 | The page "Decisiones BBA CORE" itself (a claude.ai artifact, version 1796673892-5e0e), saved 2026-12-12: every card of the first round with its question and options | a-01..a-58, b-01..b-25, c-01..c-47, d-01..d-05 (full texts) |
| `decisions-page-answers.json` | 2026-11-18..12-07 | The page's `answers` collection, one entry per card: the letter chosen, a free answer, a note, the time (who answered is left out) | answers to every card on the page |
| `v136-parity/v136.js` | 2026-12-06..07 | The page's second-round cards (the V136 parity plan's design questions), loaded by the page | a-59..a-79, c-48..c-137 (full texts) |
| `v136-parity/drafts/*.json`, `drafts/BRIEF.md` | 2026-12-07 | The drafts of those cards by area, with every option | options of the second round |
| `v136-parity/decisions-2026-12-07.txt` | 2026-12-07 | The second round of cards, with the options and the answer chosen | a-59..a-79, c-48..c-137 |
| `v136-parity/v136-parity-plan.md` | 2026-12-06 | The V136 parity plan; cited as "plan §5x" | plan sections |
| `v136-parity/lists/*.md` | 2026-12-07..10 | Per-slice design lists of the V136 parity work, each with numbered decisions and conflicts | `<list>:Decision N` |
| `v231-parity/answers-2026-12-08.md` | 2026-12-08..11 | The user's answers to the V231 review (`docs/reviews/2026-12-08-prototype-v231.md`), round by round, and the standing decision of 2026-12-11 | R-1..R-23, N-1..N-22, Q-, F- answers |
| `v231-parity/rounds/*.md` | 2026-12-08 | The seven question rounds behind those answers, with the options | option meanings |
| `v231-parity/answers-2026-12-11-payroll.md` | 2026-12-11 | Payroll slices 20a–20c: the choices taken under the standing decision (provisional) | standing decision |
| `v231-parity/v231-parity-plan.md` | 2026-12-10 | The V231 parity plan and its gap checklist | G-01..G-55 |
| `v231-parity/lists/*.md` | 2026-12-08..12 | Per-slice design lists of the V231 parity work | `<list>:Decision N`, `<list>:conflict N` |
| `v136-parity/BUILD-BRIEF.md`, `v231-parity/FAST-BRIEF.md`, `LIST-BRIEF-2026-12-11.md` | 2026-12-07..11 | The briefs the build sessions worked under, including the standing decision's scope (`BUILD-BRIEF.md` is cited by ADR-0025) | standing decision |
| `increment-12-foundations-proposal.md` | 2026-12-01 | The proposal cited by the V136 review | increment 12 |

Left outside: the render screenshots and `MEASUREMENTS.md` of the V231 look (ADR-0024), which are measurements, not decisions; `REGISTERED-CODES.md`, cited by one migration comment that cannot be edited. From `~/.claude/plans/v136-parity/`: `answers-2026-12-07.txt` (the chosen letters only, which `decisions-2026-12-07.txt` and the page's answers already hold) and `LIST-BRIEF.md` (the drafting agents' brief, no decisions); the build scripts and the page's earlier copy `v136.before-a73.js`.

**These files are history, not instructions.** The briefs and lists address the build sessions of their day ("take the recommended option", track names, merge steps); none of it is a standing order now. What still binds is in the rules, the ADRs, the CLAUDE.md files and `register.md`.

Original names and places (the reviews and ADRs cite them): `questions-2026-12-01.md` was `~/.claude/plans/based-on-the-pdf-jazzy-ripple-of-a8ad7544-….md`; `v136-parity/v136-parity-plan.md` and `v231-parity/v231-parity-plan.md` were at the top of `~/.claude/plans/`; the page's two files came from the artifact; every other file kept its name and folder under `~/.claude/plans/`. `questions-2026-12-01.md` and the page carry the private claude.ai links of the decisions page.

## Privacy check of the archive (2026-12-12)

Every file was scanned by script before it was committed, and the whole archive again after (values compared, never printed):

- **Passwords:** the 8 distinct demo password values of V231, V136 and V52 (`pass:` entries and `DEFAULT_PASSWORDS`), next to a password word: no hit. The word "password" appears only describing features.
- **Associates:** V231's roster of 183 (`sociosPlanilla`): every 5-digit SAP code, and every line holding two or more name tokens (letters only, stopwords dropped, any order and case): no hit.
- **Item master:** V231's 2,641 catalogue rows: codes, names, costs and reference costs. The only matches were single numbers that are years, V41 account codes or legal amounts (checked one by one): no item data.
- **Other people in the prototype:** its users, activity-log names, demo providers' names and NITs, and e-mail addresses: no hit; the only e-mail is a commit trailer. The page's answers lost their `by` field (the answering account's id).
- **Numbers that look like NITs:** 348 are 9-digit V41 account codes, 56 are 7-digit legacy account codes, 2 are artifact version ids.

Each scanner was checked against a file known to hold its data (the seed `astra_items.csv`, the prototype's password and user lines, the roster). Not covered: names of real people other than the prototype's (the client's staff, the reviewers), which no list exists to scan for; the sources were read for them by eye only in part. Nothing was redacted.
