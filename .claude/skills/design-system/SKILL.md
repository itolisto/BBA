---
name: design-system
description: BBA CORE design system rules for any Angular UI work (page, dialog, form, table, filter, button, icon, status tag, loading/empty/error state, confirmation, toast, colours, typography, spacing, dark/light, responsive, accessibility, print). Load before creating or reviewing UI; tokens first, components only through the catalogue.
---

# BBA CORE design system

Direction: the prototype's original paper, navy and gold (ADR-0008), Angular Material + CDK with a custom theme, light and dark from day one. Everything lives in `references/`:

| You need | Read |
|---|---|
| A colour, size, spacing, radius, shadow, z-index, breakpoint | `references/tokens.json` (values) and `foundations.md` (use) |
| A component, its variants and states | `references/components.md` |
| How components combine (forms, lists, approvals, workspace, print) | `references/patterns.md` |
| Why a prototype style was dropped or replaced | `references/prototype-audit.md` |

## Rules

- [ ] **Tokens, not values.** No hex, `rgb()`, named colours, magic pixels, raw z-index or font sizes in feature code. The only exception is `transparent`. No `var(--x, #fallback)`. Only token names that exist in `tokens.json`.
- [ ] **No `!important`**, no restyling Material locally for a one-off look.
- [ ] **Shared before local.** If `components.md` has it, use the `bba-` component; a pattern needed in two places is added to the catalogue first.
- [ ] **Every state designed:** default, hover, focus-visible, active, disabled, loading, empty, error.
- [ ] **Both themes** checked, and at 375, 768 and 1280 px.
- [ ] **A new or changed colour token** passes `python3 -I scripts/contrast-check.py` before it is used.
- [ ] Text uses `text-primary` / `text-secondary`; gold text uses `accent-text`, never `accent`; `text-muted` only for icons, placeholders, disabled.
- [ ] Control boundaries use `border-control`, not `border-strong`.
- [ ] Destructive actions: explicit verb, `ConfirmDialogService`, `tone: warn`, count for bulk. Posted accounting records are voided (reversal), never deleted.
- [ ] No `alert()`, `confirm()`, `prompt()`. Success uses `ToastService`; request errors show the translated API error code.
- [ ] No user-facing string from the backend: the API sends codes, the web translates (`backend/CLAUDE.md`, "Errors are codes, not text").
- [ ] Amounts use `bba-amount` / `formatMoney` (es-GT, from integer cents); statuses use `bba-status-tag`; dates `DD/MM/YYYY` from ISO.
- [ ] Lists: server-side sort on whitelisted columns, default order from the API, counts per the use case's `**Counts:**` line.
- [ ] Dialogs open through `dialogSize()`; larger than xl means a page.
- [ ] Icons: the single icon set, sized from tokens, accessible name on icon-only controls.

## Adding or changing

1. Token: edit `tokens.json`, run the contrast script, update `foundations.md` if the meaning changes.
2. Component: add it to `components.md` (variants, states, what it wraps, what it replaces) before writing code.
3. Pattern: add it to `patterns.md`.
4. Prototype parity: if the screen exists in the prototype, check `prototype-audit.md` for what was kept or dropped, and use `prototype-scout` for behaviour.

## Not yet decided

Typeface (*Proposed*: Inter, self-hosted), icon set (*Proposed*: Material Symbols Outlined), charts library. Ask the user before fixing them in code.
