# Dialogs

Global styling applies automatically: `bg-surface`, `radius.lg`, `shadow.xl`, title in `heading` size 600, content and actions padded with `space.6` (`space.4` at xs), `space.4` of air between the title's divider and the first line of content (a confirmation's text and a form's first floating label never touch the line, UX-7), and `space.2` (8 px) between the action buttons (UX-7). A page never adds its own margin between two buttons. Dialogs trap focus, open on the first field, close on Escape unless `disableClose`, and return focus to the trigger (`accessibility.md`). Every dialog is capped to the viewport minus a `space.4` gutter.

## Sizes

Always open with `dialogSize()`, never with a raw width:

```ts
this.dialog.open(SupplierDialogComponent, { ...dialogSize('md'), data: { supplier } })
```

| Size | Width | Use |
|---|---|---|
| `sm` | 440 px | Confirmations (`ConfirmDialogService`; one whose title is longer than 46 characters opens at `md`, so a long title never wraps over three lines), single-field prompts (a rejection reason), simple choices |
| `md` | 640 px | Standard create/edit forms: supplier, account, dimension, user |
| `lg` | 760 px | Two-column forms, record detail with a preview, approval review |
| `xl` | 1060 px (V136's wide form) | An embedded table or a short line-item editor (a quick payment against invoices), bulk import mapping |

Journal entry capture, purchase orders, batch billing and anything with an open-ended line grid are **pages**, not dialogs. The prototype's single modal (620, then 780, 1060 and 1500 px for everything) is dropped (`prototype-audit.md`). Widths stay in px on purpose (a dialog is screen geometry); everything inside still uses tokens.

One look per module (UX-5, ADR-0024 amendment 2026-12-21): a dialog opened from a page wears the look of the page's module, navy or light, never the other; provisionally the boards and Cuentas por cobrar are navy and every other module light (`patterns.md`). A dialog opened from a navy-workspace screen (ADR-0024, 1i; the suppliers) passes the look: `dialogSize('lg', { look: 'navy' })` adds the pane class `navy-dialog`. Its title sits on a navy band (`ws-header-bg`, `on-ws-header`), its corners are `lg` and its shadow `shadow.ws-dialog` (V231's `.bp137-modal`), its footer white under a hairline, and its confirm is the re-mapped accent, navy (`ws-accent`, `on-ws-accent`; V231's "Guardar solicitud"; a light blue in dark), never the page's orange. The anatomy and behaviour below are unchanged. A confirmation through `ConfirmDialogService` takes the look by itself when asked on a navy screen (stage 5b); its `warn` confirm stays `danger`.

## Anatomy

```html
<h2 mat-dialog-title>{{ 'suppliers.dialog.editTitle' | translate }}</h2>

<mat-dialog-content>
  <bba-text variant="body" text="suppliers.dialog.lead" />                 <!-- optional lead -->
  <form id="supplier-form" class="form-stack" [formGroup]="form" (ngSubmit)="save()">
    …bba-field…
  </form>
  @if (error()) {
    <div class="form-error" role="alert"><mat-icon aria-hidden="true">error</mat-icon><span>{{ error() | apiError }}</span></div>
  }
</mat-dialog-content>

<mat-dialog-actions align="end">
  <bba-button variant="text" label="common.cancel" [dialogClose]="true" [disabled]="saving()" />
  <bba-button type="submit" form="supplier-form" variant="filled" label="common.save" [loading]="saving()" />
</mat-dialog-actions>
```

- **Title:** a short noun phrase for forms ("Editar proveedor") or a question for confirmations ("¿Anular la partida 2026-000418?"). Never "Diálogo" or "Formulario".
- **Actions:** `align="end"`; Cancel as a `text` button, then the one `filled` primary, 8 px apart (global). A disabled primary has its reason in a `bba-reason` line at the start of the row (`states.md`, "Disabled with a reason"); a required field has its asterisk, so a silently disabled primary is never the only sign of what is missing. A destructive primary is `tone="warn"`. Never three or more actions: extras go into the content.
- **Close X:** only for read-only detail dialogs with no Cancel: `bba-button variant="icon" icon="close" ariaLabel="common.close" [dialogClose]="true"` in the title row.
- **Scrolling:** only the content scrolls; title and actions stay. No heights set.
- **Width inside:** fields take the full width; never `min-width` on content. A row of fields is a `.form-row` (it wraps, `patterns.md`); a grid of selects or comboboxes is `.form-grid` (`minmax(0, 1fr)` columns), never `repeat(n, 1fr)`: a combobox's own width would stretch the track past the dialog.

## Behaviour

- **One component for create and edit:** `data: { item?: Item }`, `isEdit = computed(() => !!data.item)`, the title computed from it.
- **The dialog owns its request.** On submit: (0) `if (this.saving()) return;` since Enter re-submits while the button spins; (1) validate, `markAllAsTouched()` and stop if invalid; (2) set `saving`, clear `error`, `disableClose = true`; (3) on success `dialogRef.close(result)`; (4) on failure set `error` from the response (code + `fieldErrors[]` mapped onto the fields), reset `saving` and `disableClose`, keep the user's input.
- **Concurrency:** every PATCH carries `If-Match` from the record's `version` (`web/CLAUDE.md`). A `412 VERSION_CONFLICT` keeps the dialog open, reloads the record, shows a `bba-banner tone="warning"` saying who changed it and when, and lets the user re-apply or cancel. Never overwrite silently. The example is payroll's `bba-conflict-notice` over `RecordConflict` (`web/projects/areas/payroll/src/conflict/`, GEN-11): what moved in a table, "Sobrescribir" or "Usar lo guardado" for a record, and never an overwrite for a decision.
- **Idempotency:** a create or action that the API marks idempotent reuses one `Idempotency-Key` (`IdempotencyKey` of `@bba/core`) for the whole dialog session, so a retry after a timeout does not duplicate the record. Never `renew()` after a failure or because the form changed: the server stores a key only with a success. A changed form after a lost answer goes out with the same key, and `IDEMPOTENCY_KEY_REUSED` then says the first one was saved.
- **The parent reacts in `afterClosed()`:** with a result, `toast.success(...)` and reload or patch the list; without one, nothing.
- **Unsaved changes:** forms with more than five fields open with `disableClose: true` and confirm discarding on Cancel when `form.dirty` (`ConfirmDialogService`, "Descartar cambios").
- **A required reason** (a void's, a rejection's, a reopening's; UX audit, shared piece 1): the field is marked with the asterisk and says what the text is for ("Obligatorio: queda en la bitácora"); the primary **stays enabled** and, with the reason empty, validation runs on submit (`markAllAsTouched()`, the field's own error line) instead of the button sitting disabled with no word. `ConfirmDialogService`'s `reason` follows it since 2026-12-22 (UX final pass): the asterisk, the hint "Obligatorio: queda en la bitácora" (`reason.hint` replaces it), the confirm enabled, and on a press with the text empty or shorter than `reason.minLength` (3 by default, trimmed) the field's own error line and no request. A new dialog follows this rule, and a disabled confirm that remains (a date not valid yet) says why in a `bba-reason` line.
- **Keyboard:** Enter submits (`type="submit"` with `form=`), Escape cancels, focus lands on the first field.
- **Data in, result out:** both typed (`MatDialogRef<Cmp, Result>`, `inject<Data>(MAT_DIALOG_DATA)`), the data interface exported beside the component.

## Phones

At xs the dialog is nearly full width (`space.4` gutters), padding tightens and actions wrap with the primary on top. Content stays single column: a two-column `.form-row` collapses by a global rule. An embedded table in an `lg`/`xl` dialog uses `.table-scroll`.

## Don'ts

- A dialog inside a dialog, except a confirmation on top of a form dialog.
- `window.confirm` / `alert` / `prompt`.
- A dialog for success messages (use a toast) or for a long flow (use a page or `bba-wizard`).
- Per-dialog overrides of padding, `min-width`, heights or font sizes.
