# Dialogs

Global styling applies automatically: `bg-surface`, `radius.lg`, `shadow.xl`, title in `heading` size 600, content and actions padded with `space.6` (`space.4` at xs). Dialogs trap focus, open on the first field, close on Escape unless `disableClose`, and return focus to the trigger (`accessibility.md`). Every dialog is capped to the viewport minus a `space.4` gutter.

## Sizes

Always open with `dialogSize()`, never with a raw width:

```ts
this.dialog.open(SupplierDialogComponent, { ...dialogSize('md'), data: { supplier } })
```

| Size | Width | Use |
|---|---|---|
| `sm` | 440 px | Confirmations (`ConfirmDialogService`), single-field prompts (a rejection reason), simple choices |
| `md` | 640 px | Standard create/edit forms: supplier, account, dimension, user |
| `lg` | 760 px | Two-column forms, record detail with a preview, approval review |
| `xl` | 1060 px (V136's wide form) | An embedded table or a short line-item editor (a quick payment against invoices), bulk import mapping |

Journal entry capture, purchase orders, batch billing and anything with an open-ended line grid are **pages**, not dialogs. The prototype's single modal (620, then 780, 1060 and 1500 px for everything) is dropped (`prototype-audit.md`). Widths stay in px on purpose (a dialog is screen geometry); everything inside still uses tokens.

A dialog opened from a navy-workspace screen (ADR-0024, 1i; the suppliers) passes the look: `dialogSize('lg', { look: 'navy' })` adds the pane class `navy-dialog`. Its title sits on a navy band (`ws-header-bg`, `on-ws-header`), its corners are `lg` and its shadow `shadow.ws-dialog` (V231's `.bp137-modal`), its footer white under a hairline, and its confirm is the re-mapped accent, navy (`ws-accent`, `on-ws-accent`; V231's "Guardar solicitud"; a light blue in dark), never the page's orange. The anatomy and behaviour below are unchanged. A confirmation through `ConfirmDialogService` takes the look by itself when asked on a navy screen (stage 5b); its `warn` confirm stays `danger`.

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
- **Actions:** `align="end"`; Cancel as a `text` button, then the one `filled` primary. A destructive primary is `tone="warn"`. Never three or more actions: extras go into the content.
- **Close X:** only for read-only detail dialogs with no Cancel: `bba-button variant="icon" icon="close" ariaLabel="common.close" [dialogClose]="true"` in the title row.
- **Scrolling:** only the content scrolls; title and actions stay. No heights set.
- **Width inside:** fields take the full width; never `min-width` on content.

## Behaviour

- **One component for create and edit:** `data: { item?: Item }`, `isEdit = computed(() => !!data.item)`, the title computed from it.
- **The dialog owns its request.** On submit: (0) `if (this.saving()) return;` since Enter re-submits while the button spins; (1) validate, `markAllAsTouched()` and stop if invalid; (2) set `saving`, clear `error`, `disableClose = true`; (3) on success `dialogRef.close(result)`; (4) on failure set `error` from the response (code + `fieldErrors[]` mapped onto the fields), reset `saving` and `disableClose`, keep the user's input.
- **Concurrency:** every PATCH carries `If-Match` from the record's `version` (`web/CLAUDE.md`). A `412 VERSION_CONFLICT` keeps the dialog open, reloads the record, shows a `bba-banner tone="warning"` saying who changed it and when, and lets the user re-apply or cancel. Never overwrite silently.
- **Idempotency:** a create or action that the API marks idempotent reuses one `Idempotency-Key` for the whole dialog session, so a retry after a timeout does not duplicate the record.
- **The parent reacts in `afterClosed()`:** with a result, `toast.success(...)` and reload or patch the list; without one, nothing.
- **Unsaved changes:** forms with more than five fields open with `disableClose: true` and confirm discarding on Cancel when `form.dirty` (`ConfirmDialogService`, "Descartar cambios").
- **Keyboard:** Enter submits (`type="submit"` with `form=`), Escape cancels, focus lands on the first field.
- **Data in, result out:** both typed (`MatDialogRef<Cmp, Result>`, `inject<Data>(MAT_DIALOG_DATA)`), the data interface exported beside the component.

## Phones

At xs the dialog is nearly full width (`space.4` gutters), padding tightens and actions wrap with the primary on top. Content stays single column: a two-column `.form-row` collapses by a global rule. An embedded table in an `lg`/`xl` dialog uses `.table-scroll`.

## Don'ts

- A dialog inside a dialog, except a confirmation on top of a form dialog.
- `window.confirm` / `alert` / `prompt`.
- A dialog for success messages (use a toast) or for a long flow (use a page or `bba-wizard`).
- Per-dialog overrides of padding, `min-width`, heights or font sizes.
