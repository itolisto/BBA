---
name: write-usecase
description: Use when writing or changing a use case in backend/usecase/. Produces the use case and its endpoint together, with main, error and alternative flows, linked business rules and test cases. Rules live in backend/rules/, format in backend/usecase/README.md.
---

# Write a use case (with its endpoint)

The format is in `backend/usecase/README.md`; the rules are in `backend/rules/`. This skill is only the order of the steps. A use case and its endpoint are one unit: never write one without the other.

## Steps

1. **Scope.** Name the module (prefix from the README index), the actor, and the functionality. Check `UseCase-<module>.md` (the index: its link lines and "Use Cases by Actor") for an existing use case that already covers it (never duplicate; ids are never reused).
2. **Find the prototype behavior.** Delegate to the `prototype-scout` agent for a neutral inventory of the winning screens: every field, column, filter, button, validation, status, message and `log(...)` event (give it the screens, not your expectation). Read the lines it cites yourself before relying on one. Then write the module file's **Prototype parity** table (format in `backend/usecase/README.md`): every element is `same`, `deliberate` (with the reason or the rule) or `deferred` (with the prefix it waits for). Nothing may be left out silently: the 2026-11-20 review found four elements of built screens that no use case mentioned. The prototype is a reference, not a requirement.
3. **Search the rules registry.** `grep -ri` the key nouns in `backend/rules/`. List the rules that apply. For anything the use case needs that no rule states, run the `add-business-rule` skill first. Stop and ask the user on any conflict.
4. **Plan and get approval.** Present the use case list for the module: UC id, title, actor, endpoint (method, path), permission, rules. Wait for approval.
5. **Write each use case** in its own file `backend/usecase/<module>/UC-<module>-NNN.md` (starting with its `### UC-…: Title` heading), with a link line `- [UC-…: Title](<module>/UC-….md)` in the module file's `## Use Cases`: goal, description, actor, trigger, preconditions, postconditions, `**Rules:**`, `**Prototype:**`, main success scenario, **error flows** (each cites the rule it protects), **alternative flows**, API endpoint section (headers, parameters, sample request and response, error codes), test cases with `Layer`. Always include the tenant-isolation `api` test case.
6. **Update the module file's** actors, "Use Cases by Actor" table, Implementation Status (`Designed`), Error Codes Used, Permissions Summary; and the module index row in `backend/usecase/README.md`.
7. **Update the rules.** In each cited rule's `Enforced by`, add this UC and flow id. A rule that is Confirmed must end with at least one enforcer.
8. **Check.** Every endpoint has a UC and the reverse; every `BR-` reference resolves to a rule that exists; every row of the parity table is accounted for by a use case, a deferral or a reason.
9. **Record the decisions.** Each answer the user gave for this use case gets a row in `docs/decisions/register.md`; each question left open (to the user, the accountant, the labour reviewer, the client) an item in `docs/decisions/pending.md` with the provisional choice as built.

## Checklist

- [ ] No duplicate of an existing UC; new id, never reused
- [ ] Prototype inventory read and the parity table written: every element same, deliberate (with why) or deferred (with the prefix)
- [ ] Rules searched; new rules added; conflicts raised with the user
- [ ] Main, error and alternative flows present; error flows cite rules
- [ ] Endpoint section complete, permission named
- [ ] Tenant-isolation test case present
- [ ] Every error flow names a code from `backend/ERROR_CODES.md` (new ones added there), with its `params`; no message text anywhere
- [ ] New queries: the index that serves each one, and counter evidence when `**Counts:**` says counter (`db/CLAUDE.md`, "Indexes" and "Counters")
- [ ] Counts: `**Counts:**` line with the chosen strategy and why; counter-consistency test case when rows are written (`backend/CLAUDE.md`)
- [ ] List endpoints: default sort, sortable-field whitelist and their test cases (`backend/CLAUDE.md`)
- [ ] Wire contract: only differences from `backend/API_CONVENTIONS.md` are written; pagination mode, filter whitelist, `If-Match`, `Idempotency-Key` and sync/async are stated; stale-version and replayed-key test cases present
- [ ] Permission is a code in `backend/PERMISSIONS.md` (added there if new); writes name their `audit_event` and have a test case for it (ADR-0010)
- [ ] Rule `Enforced by` fields updated
