---
name: write-adr
description: Use when an architecture or technology decision is made or needs to be made (stack, tenancy, auth tokens, hosting). Writes docs/adr/NNNN-title.md from the template and flags documents the decision makes stale.
---

# Write an ADR

1. Find the next number in `docs/adr/` (never reuse). Copy `docs/adr/0000-template.md` to `NNNN-kebab-title.md`.
2. Fill Context (forces, constraints from the prototype and `docs/architecture/arquitectura-tecnica.md`), Options (each with its main cost), Decision, Consequences.
3. Status: `Proposed` until the user decides; `Accepted` only on their explicit decision. If it replaces an ADR, mark the old one `Superseded by ADR-NNNN`.
4. **Staleness check.** Search for documents the decision contradicts (especially `docs/architecture/arquitectura-tecnica.md`, `CLAUDE.md` files, use cases, rules) and list them under Consequences. If the architecture doc is now wrong, revise it in the same change and add its version line to `docs/status.md`, "Architecture document revisions".
5. If the decision creates or changes a business rule, run `add-business-rule`.
6. **Record the decision.** A decision the user takes with the ADR gets a row in `docs/decisions/register.md`; a question left open gets an item in `docs/decisions/pending.md`. Plan files are never the home of a decision.
