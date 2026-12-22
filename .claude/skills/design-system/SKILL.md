---
name: design-system
description: BBA CORE design system rules for any Angular UI work (page, dialog, form, table, filter, button, icon, status tag, loading/empty/error state, confirmation, toast, colours, typography, spacing, dark/light, responsive, accessibility, print). Load before creating or reviewing UI; tokens first, components only through the catalogue.
---

# BBA CORE design system

**Version 0.4.0** (the UX audit's rules, 2026-12-21; 0.3.0 was V270's menu, ADR-0028), published to the Design System artifact `https://claude.ai/artifact/1MN71kvvswYemNbDDnFNfa` (artifact version 17, 2026-12-19, under review, not yet approved). The repository is the source of truth: `references/tokens.json` and the files in `references/` are the system written down; the artifact is generated from them (`scripts/export-design-system.py`) and is where the user reviews, comments and decides ("Polishing in Claude Design", below). Since 2026-11-14 the components the first slice needs are built in `web/projects/ui/` (the list is in `references/components.md`, "Built"); the rest of the catalogue is not. A component, variant or script named here that does not exist yet is the contract its first implementation must meet.

Direction (ADR-0008, amended by ADR-0020 and ADR-0024): the look of the prototype's shell as V231 has it (navy rail, pale-blue page, blue action, rounded cards), Arial 15 px; Angular Material + CDK with a custom Material 3 theme; `bba-` wrapper components; light and dark from day one. One visual language for one audience: accountants, buyers, treasurers and approvers of a Guatemalan company, dense by default, on desktops first. The chrome is tenant-neutral (ASTRA is the launch tenant, not the brand).

## Principles

1. **Tokens, not values.** Every colour, size, space, radius, shadow, z-index, icon size and duration comes from `tokens.json` through its CSS variable. Never a hex, `rgb()`, named colour or magic pixel in a feature; the only `px` are 1 px and 2 px hairlines.
2. **Shared before local.** If `components.md` has it, use the `bba-` component; a pattern needed in two places is added to the catalogue first. Never restyle Material locally.
3. **Every state is designed.** Loading, reloading, empty, filtered-empty, error, disabled, selected and success are part of the feature. Never a blank screen, never `alert()`.
4. **Both themes, three widths.** Light and dark, at 375, 768 and 1280 px, before any UI work is finished.
5. **Accessible by default.** WCAG 2.2 AA proven by `scripts/contrast-check.py`, keyboard reachable, one visible focus ring, translated names, status never by colour alone.
6. **One density, no per-feature sizes.** Forms are comfortable, tables compact, both from the density variables; a feature never writes a height, a font size or a density.
7. **Accounting semantics.** Amounts are integer cents shown tabular, right-aligned, es-GT, sign as text; debit and credit have their colours only in accounting views; a posted record is voided by reversal, never deleted (BR-JRN-005); segregation of duties is the API's and the UI explains a refusal from the error code.
8. **One colour, one meaning.** The action blue means "do this / here / chosen" (gold before ADR-0020); a status colour means the state of a thing; debit/credit mean the side of an amount; neutral means everything else. Never two meanings for one colour on one screen, never two tinted backgrounds on one card.

## Non-negotiable rules

- [ ] Buttons are `bba-button`, never a raw `mat-*-button`; the one exception is a `mat-menu` trigger. One `filled` primary per view or dialog; labels are verbs.
- [ ] Destructive actions go through `ConfirmDialogService` with `tone: 'warn'`, the verb in the title and on the button, the count for bulk. Posted accounting records are **voided** (a reversal), never deleted.
- [ ] Dialogs open with `dialogSize('sm'|'md'|'lg'|'xl')`, never a raw width; more than `xl` is a page. Actions right-aligned: text Cancel, then the filled primary.
- [ ] Page titles use `bba-page-header` (one `h1`). Record and sub-pages pass `[back]` ("Volver a <the page the user came from>", `OriginNav`, `patterns.md`); top-level pages have none, except a list or report other pages link into, which passes `OriginNav.arrived()` (the origin or null).
- [ ] Loading uses `bba-skeleton`/`bba-spinner` for content and `[loading]` on the button for actions; errors use `bba-error-state` with the translated code and `traceId`; empty lists use `bba-empty-state` (`variant="filtered"` when filters are active).
- [ ] Statuses use `bba-status-tag` with a row in the tone table of `components.md`, never a locally coloured span. On a card that already carries a colour, the state is in words.
- [ ] Amounts use `bba-amount` / `formatMoney` (es-GT, from integer cents); quantities `formatQuantity` (thousandths); dates `DD/MM/YYYY` from ISO. No `toFixed`, no browser-locale pipes.
- [ ] Lists: `bba-filters-bar` above `bba-table`, server-side sort on whitelisted columns with the API's default order, counts only as the use case defines them (`backend/CLAUDE.md`), sort and filters in the URL.
- [ ] Fields use `bba-field` with a label (never a placeholder as label), the `required` validator, translated validation and API `fieldErrors[]` codes. Every submit handler starts with the in-flight guard.
- [ ] No user-facing string from the backend: the API sends codes, the web translates (`backend/CLAUDE.md`, "Errors are codes, not text"). Every string is a translation key, Spanish first.
- [ ] Help is visible or one click away, never hover (UX-1): a disabled or blocked action says why in a `bba-reason` line; a field, figure or term to explain gets a `bba-info-tip` (ⓘ popover). No `bba-tooltip`, `title=` or `matTooltip` (the charts' value tooltips are the one exception). Success feedback is `ToastService.success()`.
- [ ] 8 px (`space-2`) between action buttons, in dialogs and `bba-page-header` `[actions]`, set globally (UX-7); a page adds no margin of its own.
- [ ] One look per module (UX-5, ADR-0024 amendment): every page and dialog of a module navy or light; provisionally navy is the boards and Cuentas por cobrar (register UX-5).
- [ ] Links are `<a class="link">`, never a page-local style (`patterns.md`, "Links").
- [ ] Required fields carry the asterisk (the `required` validator, or `[required]`); optional ones are not marked.
- [ ] Histories show Spanish labels and formatted values through the event formatter of `@bba/widgets`, never a raw code, id, cents or payload dump (UX-6; `components.md`, "Events").
- [ ] Text colours are `text-primary` / `text-secondary`; action-blue text is `accent-text`, never `accent`; `text-muted` only for icons, placeholders and disabled. Control boundaries use `border-control`.
- [ ] Only the CSS variables in the token inventory of `references/foundations.md` exist; no `var(--x, #fallback)`, no `--mat-sys-*`, no `!important`, no `::ng-deep`.
- [ ] Media queries use the `bp.*` mixins and CDK `BreakpointObserver`, never literal widths.
- [ ] Icons are Material Symbols Outlined through `mat-icon`, sized from `--icon-*`; a new name is added to the subset in `web/projects/web/src/index.html` (then `npm run icons:fetch`); icon-only controls carry a translated name.
- [ ] A new or changed colour passes `python3 -I .claude/skills/design-system/scripts/contrast-check.py` (its pairs added to `tokens.json`) before it is used, and the inventory is regenerated.

## Where to look

| You are… | Read |
|---|---|
| Picking a colour, size, spacing, radius, shadow, z-index, breakpoint, density; adding a token | `references/foundations.md` (use) and `references/tokens.json` (values) |
| Using or adding a component, its variants and sizes, a status tone, an icon | `references/components.md` |
| Building a page: header, breadcrumbs, forms, list screen, record page, approvals, workspace, dashboard, settings, sign-in, print | `references/patterns.md` |
| Handling loading / reloading / empty / error / disabled / selected / success, or a posting action | `references/states.md` |
| Building any dialog | `references/dialogs.md` |
| Adding void, close period, reject, deactivate, delete or any irreversible action | `references/destructive-actions.md` |
| Making it work on tablets and phones, printing | `references/responsive.md` |
| Checking contrast, focus, keyboard, ARIA, language | `references/accessibility.md` |
| Why a prototype style was dropped or replaced | `references/prototype-audit.md` |
| Reviewing a UI change | `references/review-checklist.md` and `scripts/design-audit.sh` |

Where things live in the Angular project: components in `web/projects/ui/src/lib/` (one file each, exported from `web/projects/ui/src/public-api.ts`), the generated tokens, the Material theme and overrides, the bp mixins and the global classes in `web/projects/ui/src/styles/`, the `ui.*` texts in `web/projects/ui/i18n/`. Code templates are deferred to the `add-screen` skill (harness principle: a skill records a task done by hand once).

## Quick decision tree

- **A new top-level screen** (a sidenav entry) → `patterns.md` "List screens"; no back arrow; a permission-filtered menu entry.
- **A screen reached from another** (a record, its sub-page) → `patterns.md` "Record pages"; `bba-page-header [back]` (`OriginNav.back`).
- **Create or edit a record** → one dialog component for both modes, `dialogSize('md')` (`dialogs.md`); a line-item document (entry, purchase order) is a page.
- **Post, void, close a period, reject, deactivate** → `destructive-actions.md`; "Anular", never "Eliminar", for a posted record; the API decides, the UI explains.
- **An approval step** → `patterns.md` "Approvals": `bba-stepper`, one filled "Aprobar", `outlined warn` "Rechazar".
- **Chart of accounts or dimensions** → `patterns.md` "Workspace": record card, `bba-tree-table`, `bba-filter-rail`.
- **Show an amount** → `bba-amount` (`debit`/`credit` only in accounting views); a total is `text-primary`.
- **Show a status** → `bba-status-tag` with its row in the tone table; words on a coloured card.
- **Mark something as current or chosen** → the active nav item's gradient and dot; a selected row or node is `bg-selected` plus a non-colour cue. Never a left colour edge.
- **A yes/no setting** → `bba-switch` with its state word beside its label; **pick several** → checkbox; **2–5 exclusive visible options** → radio group.
- **Something needs a size** → a token; if none fits, the design is wrong, not the token list.
- **Why is this button disabled / blocked?** → a `bba-reason` line beside it (`states.md`, "Disabled with a reason"); **what does this field, figure or term mean?** → a `bba-info-tip` beside it (`components.md`, "Help").
- **A history of events** → the event formatter of `@bba/widgets`, never a hand-kept label map per page.
- **Something failed** → load: `bba-error-state` with retry; in a form: `.form-error` inline; elsewhere: `ToastService.error`. A `412 VERSION_CONFLICT` reloads and asks (`dialogs.md`).
- **Something worked** → `ToastService.success(key)`, past tense, one sentence.
- **A book or statement to print** → `patterns.md` "Print": same data, print layout, light theme, never a pop-up.
- **A chart** → `components.md` "Charts" (`bba-column-chart` for ordered categories, `bba-bar-chart` ranked or diverging), the colours of `foundations.md` "Chart colours", the `dataviz` skill's method; always with "Ver tabla".

## Audit

`bash .claude/skills/design-system/scripts/design-audit.sh [-v] [path…]` lists violations of the rules above (raw Material buttons, `alert()`, `title=`, hex and px literals, unknown tokens against the inventory, icons outside the subset, forms without a submit button, …). Without paths it scans `web/projects`; the shared components (`web/projects/ui/`) and the global styles (`web/projects/ui/src/styles/`) are the only places raw Material and token values are allowed. Run it on the files you touched before finishing UI work; new code adds zero hits. `python3 -I .claude/skills/design-system/scripts/contrast-check.py --check-inventory` fails when `foundations.md`'s inventory is stale.

## Polishing in Claude Design

The artifact is the review surface; the repository stays the source.

1. Decisions are taken on the artifact (comments and threads on the brand book, the tokens and the component cards). The open questions of the current round are listed at the end of the artifact's README (`artifact/open-questions.md`).
2. A decision is applied in the repository: `references/tokens.json` (and its `pairs`) → `contrast-check.py` passes → `--inventory` refreshed in `foundations.md` → the references edited; an accepted direction that contradicts ADR-0008 gets a new ADR (`write-adr` skill).
3. `python3 -I .claude/skills/design-system/scripts/export-design-system.py` regenerates `artifact/project/` (tokens in the artifact's list shape, the README assembled from `artifact/preamble.md` + the references + the contrast report + the open questions, one README per previewed component, the index). Republish to the **same url** with `root` = `.claude/skills/design-system/artifact`; bump the version line above and note the artifact version.
4. Previews (`artifact/project/components/<Comp>/preview.html`, the shared `components/bundle.css`, the cover) are hand-written and edited in the repository, never on the page.
5. If a token was edited on the page: `read` `project/tokens.json` from the artifact, diff against a fresh export, port the decision by hand into `references/tokens.json`, never the reverse.

## Adding or changing

1. Token: edit `tokens.json`, run the contrast script, regenerate the inventory, update `foundations.md` if the meaning changes.
2. Component: add it to `components.md` (variants, states, what it wraps, what it replaces) before writing code; a status gets its row in the tone table.
3. Pattern: add it to `patterns.md`.
4. Prototype parity: if the screen exists in the prototype, check `prototype-audit.md` for what was kept or dropped, and use the `prototype-scout` agent for behaviour.

## Not yet decided

The questions of the current polish round: `artifact/open-questions.md`. Typeface (Arial, a system font, ADR-0020; Inter before it) and icon set (Material Symbols Outlined, ADR-0008) are decided. Charts are decided (user, 2026-12-01; ADR-0008, "Amendment (2026-12-01)"): our own SVG components `bba-column-chart` and `bba-bar-chart` in `@bba/ui`, no library, with the chart tokens (`references/components.md`, "Charts"; `references/foundations.md`, "Chart colours").
