# Brief: design questions for the "Decisiones BBA CORE" page (V136 parity plan)

Repository: /Users/mauricioflores/Documents/BBA (read-only for you). The user (Mauricio, product owner of BBA CORE, a multi-tenant ERP for
Guatemalan companies; launch tenant ASTRA, a security-guard company) approved a plan to close every gap with prototype V136:
`/Users/mauricioflores/.claude/plans/v136-parity-plan.md` (read sections 2, 5 and 5b first). He asked that **every design question of every
increment be gathered now**, so he can answer them in one sitting on the existing question page. Your job: draft the questions for the
increments named in your prompt. You do not decide anything and you edit no repository file.

## What counts as a question
- A choice that changes what gets built (behaviour, data, who may do what, accounts, approvals, posting, limits), which **no record
  already decides**. Before drafting, check: `docs/reviews/2026-12-01-prototype-v136-and-manuals.md` sections 4a, 4c, 4f, 4g, 4i ("Answers
  that change what is built", "Directions for designs not started", R1-R3), 4j, 4k, 4l; the rules in `backend/rules/BR-*.md` (a Confirmed
  rule is settled; a Draft rule's open point may be asked); the use cases in `backend/usecase/`; and the 135 questions already on the page
  (c-01..c-47, a-01..a-58, b-01..b-25, d-01..d-05). The page's question list is one JSON line: read it with the artifacts tool
  `read_artifact` on slug `2afd6dec-fa7b-46a2-a26c-f1df60aaf321`, offset 241, limit 1 (if that tool is unavailable, rely on review 4i).
  **Never re-ask** something answered there; you may ask a follow-up the answer leaves open (say which answer it follows).
- Ground every question in the records: V136 (`docs/prototype2/ASTRA_V136.html`, 2.8 MB, the LAST definition wins; never read it whole:
  grep, then read small windows; it holds plaintext demo passwords: never copy them), the CFO/CPA manuals' points as summarised in the
  review, and our use cases and rules. Cite file:line in `sources`.
- Prefer fewer, sharper questions: at most the number your prompt says. Skip questions whose answer has an obvious default nobody would
  dispute; skip pure implementation choices (tables, endpoints, frameworks) unless they change what the user sees or the accounting.

## Output
Write ONE JSON file at the path your prompt gives: an array of objects, in build order:

```json
{
  "increment": "12c",
  "section": "Presentaciones y diferencias de precio",
  "title": "¿…?",
  "rules": ["BR-PUR-005"],
  "facts": [
    {"dt": "Hoy en BBA CORE", "dd": "…"},
    {"dt": "En el prototipo V136", "dd": "…"},
    {"dt": "Qué dice el manual", "dd": "… (MT-CO p.5, V135|PROPUESTA)"},
    {"dt": "Recomendación", "dd": "Opción b: … (one sentence why)"}
  ],
  "options": [
    {"k": "a", "l": "Short label", "e": "One-line explanation."},
    {"k": "b", "l": "…", "e": "…"}
  ],
  "addressee": "mauricio",
  "sources": ["backend/rules/BR-PUR.md:40", "docs/prototype2/ASTRA_V136.html:13581"],
  "why_en": "One English line: what this decides and what breaks without it."
}
```

- Spanish for everything the page shows (`section`, `title`, `facts`, `options`): plain, short, formal "usted", as the existing cards;
  dates DD/MM/YYYY, money Q1,234.00. Domain terms as in `docs/domain/glossary.md`. English only in `sources` and `why_en`.
- 2 to 4 options (the page adds "Necesito más información" and "Ninguna de estas opciones" itself). Include the prototype's behaviour as
  an option where it differs from ours, and mark it "Como el prototipo".
- `addressee`: "mauricio" (product decisions) unless the question is purely an accounting or tax fact for the accountant
  ("contabilidad"), labour law ("laboral") or the client's CFO/engineers ("cliente").
- Facts: only the ones that apply; "Recomendación" always, naming one option and why in one sentence.
- Return as your final message a short summary: how many questions, one line each (id-less), and anything you could not settle.
