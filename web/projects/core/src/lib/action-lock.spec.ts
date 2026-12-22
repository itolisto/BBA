import { ActionLock, runFromTrigger } from './action-lock';

describe('ActionLock', () => {
  it('locks before the work starts and refuses a second run without calling it', async () => {
    const lock = new ActionLock();
    let finish!: (value: string) => void;
    let locked: boolean | undefined;
    let second = 0;

    const first = lock.run(() => {
      locked = lock.running();
      return new Promise<string>((resolve) => (finish = resolve));
    });

    expect(locked).toBe(true);
    expect(lock.running()).toBe(true);
    await expect(lock.run(async () => ++second)).resolves.toBeUndefined();
    expect(second).toBe(0);
    expect(lock.running()).toBe(true);

    finish('done');
    await expect(first).resolves.toBe('done');
  });

  it('unlocks after a success', async () => {
    const lock = new ActionLock();

    await lock.run(async () => 1);

    expect(lock.running()).toBe(false);
    await expect(lock.run(async () => 2)).resolves.toBe(2);
  });

  it('unlocks after a rejection and lets the error through', async () => {
    const lock = new ActionLock();

    await expect(lock.run(() => Promise.reject(new Error('refused')))).rejects.toThrow('refused');

    expect(lock.running()).toBe(false);
  });

  it('unlocks after a synchronous throw and lets the error through', async () => {
    const lock = new ActionLock();

    await expect(
      lock.run(() => {
        throw new Error('broken');
      })
    ).rejects.toThrow('broken');

    expect(lock.running()).toBe(false);
  });
});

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
