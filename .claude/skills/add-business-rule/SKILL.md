---
name: add-business-rule
description: Use whenever a new business rule appears (from a use case, the prototype, a client conversation or the law) to check it against backend/rules/ for duplicates and conflicts before adding it. Also use to review or confirm existing rules.
---

# Add or change a business rule

Format, statuses and the conflict protocol are in `backend/rules/README.md`. This skill is the order of the steps.

## Steps

1. **State the rule** as one testable sentence, and note its source (prototype line, who said it and when, law).
2. **Search the registry.** `grep -ri` the key nouns across `backend/rules/BR-*.md` and read the Open conflicts table. Also check the use cases that touch the same objects.
3. **Classify:**
   - **Duplicate**: do not add; link the source to the existing rule and stop.
   - **Refines**: add as a new rule, cross-link `Related / Conflicts` on both.
   - **New**: add it.
   - **Conflicts**: do not add as Confirmed. Add it as `Draft`, add a row to *Open conflicts*, mark both rules, and **ask the user** which wins. When decided: the loser becomes `Superseded by BR-…`, and every use case that cited it is updated.
4. **Write the rule** in the right `BR-<module>.md` with the next free id (check the highest, never reuse a retired id). Status `Draft` unless the user confirms it now.
5. **Link.** Add the rule to the `**Rules:**` line and an error flow of each use case that enforces it, and to the rule's `Enforced by`.
6. **Set `Last reviewed`** to today.
7. **Record the decision.** An answer that settles the rule (the user, the accountant, the labour reviewer, the client) gets a row in `docs/decisions/register.md`, cited by its id in the rule's Source; a question still open gets an item in `docs/decisions/pending.md` with the provisional choice as built. Plan files are never the home of a decision.

## Reviewing (periodic)

List Draft rules older than 30 days, Confirmed rules with no enforcer, rules cited by no use case, and open conflicts. Present them; do not decide for the user.

## Checklist

- [ ] Registry searched, classification stated to the user
- [ ] Conflicts raised, not resolved silently
- [ ] Id is new and unique
- [ ] Use cases and `Enforced by` linked both ways
