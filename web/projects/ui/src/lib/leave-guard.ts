import { inject } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { CanDeactivateFn } from '@angular/router';
import { PageLeave, SessionStore } from '@bba/core';
import { finalize } from 'rxjs';
import { ConfirmDialogService } from './confirm-dialog';
import { ToastService } from './toast';

/**
 * A route's `canDeactivate` over the state its page holds in `PageLeave` (patterns.md, "Leaving with unsaved work"). In this order:
 * signed out, it passes (an ended session never asks and is never held, even while the page is sending); busy, it refuses and says
 * why; open, it asks. A change of the query string alone does not run it. While the question is open, the browser's Back or Forward
 * closes it as "stay" (a dialog closes on a history change); a navigation the app starts (the session ended) replaces this one, and
 * the question closes with it.
 */
export const leaveGuard: CanDeactivateFn<unknown> = () => {
  if (inject(SessionStore).status() === 'signedOut') return true;
  const state = inject(PageLeave).state();
  if (state.kind === 'free') return true;
  if (state.kind === 'busy') {
    inject(ToastService).error(state.message, state.params);
    return false;
  }
  const dialogs = inject(MatDialog);
  const answer = inject(ConfirmDialogService).confirm({
    title: state.title,
    message: state.message,
    params: state.params,
    tone: 'warn',
    confirmLabel: state.confirmLabel,
    cancelLabel: state.cancelLabel,
    icon: 'logout'
  });
  // `confirm` has opened the dialog by now; nothing else closes it when the app navigates elsewhere meanwhile.
  const opened = dialogs.openDialogs.at(-1);
  return answer.pipe(finalize(() => opened?.close(false)));
};
