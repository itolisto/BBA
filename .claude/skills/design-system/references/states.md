# States

Every data-driven view handles **loading → (error | empty | filtered-empty | content)**, and every action handles **idle → in-flight → (success | failure)**. The page header and the filters bar stay outside the state block, so they remain visible while loading, on error and when empty.

```html
@if (loading()) {
  <bba-spinner label="…" />
} @else if (error()) {
  <bba-error-state [error]="error()" (retry)="load()" />
} @else if (items().length === 0) {
  @if (hasActiveFilters()) {
    <bba-empty-state variant="filtered" (clearFilters)="resetFilters()" />
  } @else {
    <bba-empty-state icon="receipt_long" title="…" body="…">
      @if (canCreate()) { <bba-button icon="add" label="…" (clicked)="create()" /> }
    </bba-empty-state>
  }
} @else {
  …content…
}
```

## View states

| State | Component | Rules |
|---|---|---|
| Loading (first load) | `bba-skeleton` (table rows, cards, KPI tiles) or `bba-spinner` (`compact` inside cards, tabs and dialogs) | Reserve the layout's height so nothing jumps. One indicator per region; never a second spinner inside the table. |
| Reloading (paging, sorting, filtering) | Keep the rows visible and show `bba-progress` indeterminate at the top of the table surface | Never blank the table on a filter change. |
| Error (load failed) | `bba-error-state` | Message from the error **code** (translated by the web, `web/CLAUDE.md`), the `traceId` shown, a Retry button unless the code is a permission error (`AUTH_FORBIDDEN`-class codes: no retry, explain). |
| Empty (nothing exists) | `bba-empty-state` with icon, title, body and one projected action | Explain what the list holds and how the first record appears. Show the action only if the user has the permission. |
| Filtered-empty | `bba-empty-state variant="filtered"` with Clear filters | When search or filters are active and return nothing. |
| Content | — | |
| Forbidden | Prevented by guards and the permission-filtered menu. If one section answers 403, `bba-error-state` without retry | Authorization is the server's (root `CLAUDE.md`); the UI explains, it does not hide the reason. |

Dashboard widgets and workspace zones each own their state (`compact` variants), so one failing region never blanks the page. A long-running job (batch billing, SAT import) shows `bba-progress` determinate with the job's progress while it is polled (`backend/API_CONVENTIONS.md`, jobs).

## Interactive element states

Global styles handle these; features never override them.

| State | Treatment |
|---|---|
| Hover | `bg-sunken` on rows, options, menu items and clickable cards. Buttons change colour only (`motion.fast`). Nothing lifts or casts a shadow on hover. |
| Focus-visible | `focus-ring` (`focus-ring-on-dark` on the navigation), `focus.ring-width` solid with `focus.ring-offset`; negative offset inside rows and cards so the ring stays inside the surface. Never `outline: none` without a replacement. |
| Active navigation item | The `nav-active-bg`→`nav-active-bg-end` gradient, `nav-active-text`, bold, icon `FILL=1`, an `accent-light` dot, `aria-current="page"`. |
| Navigation item "Próximamente" | `nav-text-muted`, the tag "Próximamente", `aria-disabled="true"`, no `href`, not focusable. |
| Selected (row, tree node, card, filter-rail button) | `bg-selected` plus a cue that is not colour (its checked control, a check icon, or `aria-pressed`/`aria-checked` with the visible pressed style). No outline, no left edge. |
| Checked (checkbox, radio, switch) | `brand` fill with `on-brand` mark; a switch shows its state word beside it. |
| Disabled | `text-muted` on `bg-sunken`, the outline kept, `cursor: not-allowed`. Never opacity. A disabled or blocked action always says why in a `bba-reason` line (below, "Disabled with a reason"). |
| Loading (action) | `bba-button [loading]`: spinner and disabled; conflicting siblings disabled too (Cancel while saving). |
| Error (field) | The error line of `bba-field` with the translated validation or API `fieldErrors[].code`. |
| Error (request) | `.form-error` above the dialog actions, or `ToastService.error` when no form is open. |
| Success | `ToastService.success`, and the UI reflects the change: the row updates, the tag changes, the entry shows as posted. |

## Write buttons (GEN-10)

A button that creates, updates or deletes is locked from the first press until the action fails, or until the fresh data or the next screen shows (register GEN-10).

- **Confirmed actions:** `ConfirmDialogService` with `action`, and `refresh` for the read that follows it (`destructive-actions.md`).
- **A dialog with a form:** its `saving` guard, held until it closes (`dialogs.md`, "Behaviour").
- **Everything else:** an `ActionLock` of `@bba/core` per action: the confirmation, the request and the awaited reload or navigation go inside `lock.run`, the button binds `lock.running()`. Never set and unset by hand. A button that opens a dialog uses `runFromTrigger(lock, ...)`, which gives the button its focus back.
- **A file picker:** `bba-file-upload [disabled]` while its file is being sent.
- **A retry after a failure** keeps the request's `Idempotency-Key` (`dialogs.md`, "Idempotency").

## Disabled with a reason (UX-1)

A button that is disabled, or an action the page already knows the server will refuse, never stays silent: a short line says why, in words the user can act on. A disabled native button is not focusable, so a `title` or a description attached to it is never read; the line is visible text instead, in the reading order beside the action.

```html
<mat-dialog-actions align="end">
  <bba-reason [text]="postBlock()" />                                  <!-- null when nothing blocks: renders nothing -->
  <bba-button variant="text" label="common.cancel" [dialogClose]="true" />
  <bba-button variant="filled" label="ledger.post" [disabled]="!!postBlock()" … />
</mat-dialog-actions>
```

- **Where:** beside the action it explains, on the start side of a dialog's or a card's action row (it takes the free space and wraps under it on a phone), or under a page header's action; in a list row, the cell of the action. A blocked action with no button at all (a request that cannot be made, an approval the user may not decide) is the same line where the button would be, with the reason ("Usted lo registró", "El ejercicio no tiene resultado que cerrar").
- **Words:** the cause, then the way out when there is one ("Falta el motivo", "El período 03/2026 está cerrado: pida reabrirlo", "Usted registró este documento: lo aprueba otra persona"). Never a permission code or a business-rule id (UX-6); a missing permission is "No tiene permiso para…" or the action is hidden (`destructive-actions.md`).
- **One line, one reason:** the first blocking cause. Hide the line when nothing blocks.
- **Tone:** `default` (secondary text with an info icon); `warning` when the user can still go ahead ("Superaría el disponible", UX-20) and the line says the document can continue.
- **Not for:** a validation error (it belongs to its field, `bba-field`), a failed request (`.form-error`), an explanation of a field or a term (a `bba-info-tip`).

## Posting, approving, voiding

An action that changes an accounting state (post, approve, reject, void, close period) is never optimistic: the button shows `[loading]`, the record is reloaded from the response (its `version` changes, `backend/API_CONVENTIONS.md`), and the new state appears in the `bba-status-tag` and the approval `bba-stepper`. A `412 VERSION_CONFLICT` reloads the record and tells the user what changed; it never retries silently (`dialogs.md`).

## Optimistic updates

Only for low-risk, per-user toggles (collapse a group, pin a filter, mark a notice read). Update the signal, call the API, revert and `toast.error` on failure. Never for money, posting, approvals, permissions or deletions.

## Never

- A blank area while loading or on error.
- `console.error` as the only handling: errors reach the user as a translated code.
- `alert()`, `confirm()`, `prompt()` (the prototype used all three).
- A spinner for under 200 ms of blocking work; keep the content and show the progress bar.
- Swallowing an error into an empty list unless the empty result is the expected case.
