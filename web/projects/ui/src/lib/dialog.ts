import type { MatDialogConfig } from '@angular/material/dialog';

export type DialogSize = 'sm' | 'md' | 'lg' | 'xl';

/** Widths of the dialog sizes (design-system skill, dialogs.md). A dialog is screen geometry, so these stay in px. */
const WIDTHS: Record<DialogSize, number> = { sm: 440, md: 640, lg: 760, xl: 1060 };

/** The dialog's look: Look A, or the navy workspace's (ADR-0024, 1i; dialogs.md), for a dialog opened from a navy-workspace screen. */
export interface DialogLook {
  readonly look?: 'default' | 'navy';
}

/**
 * Every dialog opens with this, never with a raw width; it is capped to the viewport minus a gutter. `{ look: 'navy' }` puts the
 * pane's class `navy-dialog` (_base.scss): the navy title band, V231's corners and shadow, the confirm in navy.
 */
export function dialogSize(size: DialogSize, options: DialogLook = {}): Pick<MatDialogConfig, 'width' | 'maxWidth' | 'panelClass'> {
  const config = { width: `${WIDTHS[size]}px`, maxWidth: 'calc(100vw - var(--space-8))' };
  return options.look === 'navy' ? { ...config, panelClass: 'navy-dialog' } : config;
}
