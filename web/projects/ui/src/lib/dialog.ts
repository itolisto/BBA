import type { MatDialogConfig } from '@angular/material/dialog';

export type DialogSize = 'sm' | 'md' | 'lg' | 'xl';

/** Widths of the dialog sizes (design-system skill, dialogs.md). A dialog is screen geometry, so these stay in px. */
const WIDTHS: Record<DialogSize, number> = { sm: 440, md: 640, lg: 760, xl: 1060 };

/** Every dialog opens with this, never with a raw width; it is capped to the viewport minus a gutter. */
export function dialogSize(size: DialogSize): Pick<MatDialogConfig, 'width' | 'maxWidth'> {
  return { width: `${WIDTHS[size]}px`, maxWidth: 'calc(100vw - var(--space-8))' };
}
