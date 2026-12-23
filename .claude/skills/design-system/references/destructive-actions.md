# Destructive and irreversible actions

An action is destructive when it loses data, removes access, changes an accounting state that other people rely on, costs money or notifies other people. In BBA CORE: void a posted entry, close or reopen a period, reject an approval, deactivate a supplier, customer, account or user, revoke a permission profile, delete a draft, cancel a purchase order, certify a DTE (FEL) and sign out.

## When to confirm

| Situation | Treatment |
|---|---|
| Irreversible, or it affects other people or the books | `ConfirmDialogService` with `tone: 'warn'` |
| Reversible but costly to redo (deactivate, archive) | Confirm; `tone: 'warn'` only if it removes access or hides records |
| Trivially reversible and only affects the current user (clear a filter, collapse a group) | No confirmation |
| Bulk version of any of the above | Confirm, and state the count: "¿Anular 12 partidas?" |

Never trigger a destructive action from a single click, a swipe or a toggle without confirmation.

## Void, never delete

A posted accounting record is never deleted or edited: voiding creates a reversal that references the original (BR-JRN-005, `backend/rules/BR-JRN.md`). So the action is always **"Anular"**, the dialog says a reversal entry will be created, and the voided record stays visible with its `bba-status-tag` (tone `neutral`) and a link to the reversal. "Eliminar" exists only for drafts (`BORRADOR`) that were never posted or sent.

## How: `ConfirmDialogService`

```ts
this.confirm.confirm({
  title: 'journal.void.title',          // "¿Anular la partida {{number}}?"
  message: 'journal.void.message',      // "Se creará una partida de reversión que la referencia. La original queda visible como anulada."
  warning: 'journal.void.warning',      // optional: "Esta acción no se puede deshacer."
  params: { number: entry.number },
  tone: 'warn',
  confirmLabel: 'journal.void.confirm', // "Anular"
  icon: 'block',
  action: () => this.journal.void(entry.id, entry.version),
  refresh: () => this.load(),           // awaited before the dialog closes
  errorMessage: 'journal.void.failed',
}).subscribe(voided => {
  if (voided) this.toast.success('journal.void.success', { number: entry.number });
});
```

- With `action`, the dialog runs the request: spinner on the confirm button, Cancel disabled, Escape and backdrop blocked, the API error code shown inline on failure, `true` emitted only after success.
- With `refresh` (the read that brings the page up to date), the dialog stays locked until it settles, so the old record's buttons are never pressed (`states.md`, "Write buttons"). Its failure is ignored (the action succeeded; the page shows its own error) and the wait ends after 10 s. Ignored without `action`.
- Without `action`, it emits `true` as soon as the user confirms; only when the caller must do several things first.
- A dedicated dialog is written **only** when the confirmation needs input: a rejection reason, typing the entry number to confirm, choosing a replacement approver. It follows `dialogs.md` with a `warn` primary.

## Copy

- **Title:** a question naming the verb and the object. "¿Anular la partida 2026-000418?", "¿Cerrar el período 2026-10?", "¿Desactivar al proveedor Seguridad Total, S.A.?"
- **Message:** what will happen, concretely, including the consequence for other people and linked records.
- **Warning** (optional): irreversibility or a side effect.
- **Confirm button:** the same verb as the title: "Anular", "Cerrar período", "Rechazar". Never "OK", "Sí" or "Confirmar".
- **Cancel button:** "Cancelar". When the action itself is "Cancelar orden", the dismiss button reads "Conservar orden".
- **Success toast:** past tense, one sentence: "Partida 2026-000418 anulada."

Keys live in the feature's translation namespace, Spanish first (`web/CLAUDE.md`).

## Placement

- **Row actions:** last item in the `more_vert` menu, after a divider, in `danger`.
- **Record pages:** an `outlined` `tone="warn"` button in the header actions, or a "Zona de riesgo" card at the end of a settings page. Never the page's filled primary.
- **Dialogs:** a destructive primary is `filled` `tone="warn"`. No delete button inside an edit dialog.
- **Approvals:** "Rechazar" is `outlined warn` beside the filled "Aprobar"; segregation of duties is enforced by the API (BR-APR-002) and a refusal is explained from the error code, never by hiding the button from someone who holds the permission.

## Permissions

Hide destructive actions from users who lack the permission (`backend/PERMISSIONS.md`). If the user has it but the state blocks the action (a closed period, an invoice with payments), show the action disabled with a `bba-reason` line saying why (in a menu, where no line fits, the item is left out and the page's own reason line says it).
