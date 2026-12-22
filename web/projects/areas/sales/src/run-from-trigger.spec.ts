import { ActionLock } from '@bba/core';
import { runFromTrigger } from './run-from-trigger';

describe('runFromTrigger (GEN-10)', () => {
  it('refuses a second press and gives the trigger its focus back once unlocked', async () => {
    vi.useFakeTimers();
    const trigger = document.body.appendChild(document.createElement('button'));
    trigger.focus();
    const lock = new ActionLock();
    let finish: () => void = () => undefined;
    const work = vi.fn(() => new Promise<void>((resolve) => (finish = resolve)));

    const first = runFromTrigger(lock, work);
    await runFromTrigger(lock, work);
    expect(work).toHaveBeenCalledTimes(1);
    expect(lock.running()).toBe(true);

    // What disabling the focused trigger does to the focus.
    trigger.blur();
    finish();
    await first;
    vi.runAllTimers();
    expect(lock.running()).toBe(false);
    expect(document.activeElement).toBe(trigger);
    trigger.remove();
    vi.useRealTimers();
  });
});
