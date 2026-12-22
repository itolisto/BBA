import { ActionLock } from './action-lock';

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
