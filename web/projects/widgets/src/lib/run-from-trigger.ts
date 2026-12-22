import { type ActionLock } from '@bba/core';

/**
 * `lock.run` for the opener of a dialog whose page is read again when it closes (`states.md`, "Write buttons"). The trigger is
 * disabled while the dialog closes and the page reads, so the focus Material restores is lost: once it is enabled again it gets
 * it back, unless something else took it.
 */
export async function runFromTrigger(lock: ActionLock, work: () => Promise<unknown>): Promise<void> {
  if (lock.running()) return;
  const trigger = document.activeElement as HTMLElement | null;
  await lock.run(work);
  setTimeout(() => {
    if (document.activeElement === document.body) trigger?.focus();
  });
}
