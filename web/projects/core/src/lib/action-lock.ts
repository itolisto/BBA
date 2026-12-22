import { type Signal, signal } from '@angular/core';

/**
 * The lock of one write button, or of several that must not overlap: locked from the first press until the action fails, or until
 * the fresh data or the next screen shows (design-system, `states.md`, "Write buttons"). The caller puts the confirmation, the
 * request AND the awaited reload or navigation inside `run`, and binds `running` to `[loading]` or `[disabled]`; it never sets and
 * unsets a flag by hand.
 */
export class ActionLock {
  private readonly busy = signal(false);
  readonly running: Signal<boolean> = this.busy.asReadonly();

  /** Runs `work` unless one is running, in which case it answers `undefined` without calling it. An error goes through. */
  async run<T>(work: () => Promise<T>): Promise<T | undefined> {
    if (this.busy()) return undefined;
    this.busy.set(true);
    try {
      return await work();
    } finally {
      this.busy.set(false);
    }
  }
}

/**
 * `lock.run` for the opener of a dialog. The trigger is disabled while the dialog closes and the page reads again, so the focus
 * Material restores is lost: once it is enabled again it gets it back, unless something else took it.
 */
export async function runFromTrigger(lock: ActionLock, work: () => Promise<unknown>): Promise<void> {
  if (lock.running()) return;
  const trigger = document.activeElement as HTMLElement | null;
  await lock.run(work);
  setTimeout(() => {
    if (document.activeElement === document.body) trigger?.focus();
  });
}
