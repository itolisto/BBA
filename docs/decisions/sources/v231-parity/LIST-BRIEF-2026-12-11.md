# Brief: draft a use-case list for the rest of V231 parity (wave of 2026-12-11)

You draft one or more slices' use-case lists. Follow `/Users/mauricioflores/.claude/plans/v136-parity/LIST-BRIEF.md` for the
procedure, the rules you must keep and the output format, with the changes below. The newest list in the same format, to copy its
shape and depth: `/Users/mauricioflores/.claude/plans/v231-parity/lists/15b-v231.md` and `17-rest-v231.md`.

## What is different now
- **The reference is V231**, `docs/prototype3/ASTRA_V231.html` (4.6 MB, 242 blocks, **the last definition wins**; never read it whole:
  grep, then small windows). What V231 changed from V136 and every conflict with our rules: `docs/reviews/2026-12-08-prototype-v231.md`.
  The gap list with every open item (G-NN) and its sources: `/Users/mauricioflores/.claude/plans/v231-parity-plan.md`. Answers so far:
  `/Users/mauricioflores/.claude/plans/v231-parity/answers-2026-12-08.md` (all sessions), the V136 answers
  `/Users/mauricioflores/.claude/plans/v136-parity/decisions-2026-12-07.txt` and cards `v136-parity/drafts/*.json`, and the older
  splits `v136-parity/lists/14-split.md`, `15-split.md`, `18-split.md`, `23-split.md`, `v231-parity/lists/14-v231.md`, `16-v231.md`.
- **Standing decision of the user, 2026-12-11:** "for the remaining work, go with the recommended option, to reach parity as soon as
  possible." So:
  - Every point the user would have decided at your list: **take your recommendation**, write it as decided ("recommended, standing
    decision of 2026-12-11"), and list it under "What the user decides" **as already taken**, one line each, so the user can read and
    overturn it later. Do not leave anything open for the user.
  - Every point waiting on the accountant or the client (an `a-NN` card, an account code, a legal reading): **draft on the
    recommendation, marked provisional**, keep it in an "Accountant flags" section. A provisional account: prefer a **new provisional
    9-digit V41 account** of its own over naming an existing account that a system role or a catalogue node already holds (naming an
    existing one closes it to other uses: the 612010128 lesson; the user's precedent is 612010160 and 612010161).
  - Still never resolve a rule conflict silently: a recommendation that contradicts a **Confirmed** rule goes under "Conflicts" with both
    ids and the recommended resolution, marked "to be recorded in the Open conflicts table as decided under the standing decision". The
    orchestrator records it; you never edit the repo.
  - An ADR amendment the slice needs (ADR-0016 caller list, ADR-0017 subject, a new ADR): name it and draft its decision in two or three
    lines; it is accepted under the standing decision at build.
- **Real personal data:** V231 embeds the client's associates' names and SAP codes (and the payroll's people). Never copy a name, a SAP
  code, a salary or an id of a real person into your list: counts and field names only.
- **Demo passwords** are in the prototypes in plaintext: never copy them.
- **Id ranges:** use only the ranges your prompt gives. Ids another list already reserved (14-v231: UC-PAY-025..029, 031..037, 050..059,
  UC-SUP-010..019; 16-v231: UC-PUR-020..029, BR-PUR-015..022, UC-INT-009..010; 15b: UC-POS-012..020, BR-POS-010..014) are theirs: you
  may revise those rows if your slice is their home, but never give the ids to anything else.
- **Built since the V136 lists:** check the repo for what is already built before you list it (`git log --oneline | head -80`, the root
  `CLAUDE.md` phase paragraph, `backend/CLAUDE.md` "What a module offers"). Slice 15b (terminals, payment references, mixed payment,
  shortage roles and repayment, ticket print) is being built on `track/pos-15b`; read its list, not its code.
- The output goes in `/Users/mauricioflores/.claude/plans/v231-parity/lists/<name>.md` (the name your prompt gives). That is the only
  file you write. Repository read-only.
- Length: as long as the slice needs, tight; one list file may hold several slices, each with its own sections.
- Your final message: the file path, ids taken per prefix, the decisions you took under the standing decision (one line each), the
  provisional accountant points, the conflicts, the serial-core touches with which constraint each restates (`journal_entry_document_ck`,
  `system_account_role_ck`, the approval subject check, `stock_movement` kinds...), the stage order, and what you could not verify.
