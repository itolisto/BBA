# UI review checklist

Run `bash .claude/skills/design-system/scripts/design-audit.sh -v <changed paths>` first; new code adds zero hits. Each item names the file that owns the rule.

## Structure
- [ ] The page uses `bba-page-header` (one `h1`) and the content padding of the shell; no second gutter (`patterns.md`).
- [ ] Record and sub-pages pass `[back]` (origin-aware "Volver a …", `OriginNav.back`, never `history.back()`); top-level pages have none (`patterns.md`).
- [ ] List screens: header → `bba-filters-bar` → `bba-table` with its paginator inside the surface (`patterns.md`).
- [ ] No local copy of a shared pattern or component; repeated UI is promoted to the catalogue first (`components.md`).

## Components
- [ ] `bba-button` everywhere except native menu triggers; one `filled` per view; verb labels (`components.md`).
- [ ] Statuses through `bba-status-tag` with a row in the tone table; words on cards that already carry a colour (`components.md`).
- [ ] Dialogs: `dialogSize()`, the anatomy, Cancel text then one filled primary, the dialog owns its request, `412` handled (`dialogs.md`).
- [ ] Destructive: `ConfirmDialogService` `tone: warn`, question title with the object, same verb on the button, count for bulk, "Anular" never "Eliminar" for posted records (`destructive-actions.md`).
- [ ] Forms: `bba-field` with a label, `required` validator, translated validation and API `fieldErrors[]` codes, in-flight guard on submit (`patterns.md`, `dialogs.md`).
- [ ] Money and quantities through `bba-money-input`/`bba-quantity-input` and `bba-amount`/`formatMoney`; dates through `bba-date-input` (`components.md`).
- [ ] A disabled or blocked action has its `bba-reason` line; a field, figure or term that needs explaining has a `bba-info-tip`; toasts through `ToastService`; no `bba-tooltip`, `title=` or `matTooltip`, no `alert()`/`confirm()`/`prompt()` (`states.md`, `components.md`).
- [ ] Required fields carry the asterisk; links are `.link`; histories go through the event formatter (`patterns.md`, `components.md`).
- [ ] New icon names added to the subset in `web/projects/web/src/index.html` (then `npm run icons:fetch` in `web/`) (`foundations.md`).

## States
- [ ] Loading (skeleton), reloading (progress bar), error (code + `traceId` + retry), empty (with the next action), filtered-empty and success are all present (`states.md`).
- [ ] Header and filters stay visible during loading, error and empty.
- [ ] Buttons show `[loading]`; conflicting actions are disabled; posting/approving/voiding is never optimistic (`states.md`).
- [ ] Selected = `bg-selected` plus a non-colour cue; disabled = `text-muted` on `bg-sunken`, never opacity; the reason for a disabled action is a visible `bba-reason` line (`states.md`).

## Visual
- [ ] Only tokens from the inventory in `foundations.md`; no hex, `rgb()`, named colours, `var(--x, fallback)`, `--mat-sys-*`, `!important` (`foundations.md`).
- [ ] No `px` in feature styles except 1 px and 2 px hairlines: text through `bba-text`, heights through the density variables, spacing through `--space-*`, corners through `--radius-*`, icons through `--icon-*`, layers through `--z-*`.
- [ ] Text colours are `text-primary`/`text-secondary`; coloured text is `accent-text`, `debit`, `credit` or a status colour; `text-muted` never on text.
- [ ] One colour, one meaning: the action blue only for "do this/here/chosen", status colour only for state, debit/credit only on amounts, one background per card (`foundations.md`).
- [ ] Amounts right-aligned, tabular, sign as text, totals in a `tfoot` (`foundations.md`, `components.md`).
- [ ] Cards and the table surface have a hairline and no shadow at rest; nothing lifts on hover (`foundations.md`).
- [ ] Checked in light and dark at 375, 768 and 1280 px (`responsive.md`).

## Responsive
- [ ] Media queries only through the `bp.*` mixins; `BreakpointObserver` in TypeScript (`responsive.md`).
- [ ] At 375 px: no horizontal page scroll, header and filters stack, dialogs fit, table cards carry `data-label`; reports use `.table-scroll`.
- [ ] At 768 px: sidenav overlay, cards, filters wrap, workspace rail as toggle row.

## Accessibility
- [ ] Icon-only controls have translated names; decorative icons are `aria-hidden` (`accessibility.md`).
- [ ] Everything works by keyboard; the focus ring is visible; clickable rows handle Enter and Space with the target guard; the tree table handles arrow keys.
- [ ] Heading order h1 → h2 → h3; `aria-current`, `aria-pressed`, `aria-sort` where the pattern asks; status never by colour alone.
- [ ] Every new colour combination has a row in `tokens.json` `pairs` and the script passes.

## Language and data
- [ ] Every string is a translation key, Spanish first; API codes are translated by the web, never shown raw except with a generic message and the `traceId` (`web/CLAUDE.md`).
- [ ] Dates ISO in the model and `DD/MM/YYYY` on screen; money integer cents in the model and `es-GT` on screen (`accessibility.md`, "Language").
- [ ] Lists sort server-side on whitelisted columns and show counts only as the use case defines them (`patterns.md`).
- [ ] An empty value reads "—", never a bare hyphen or blank.
