import { IdempotencyKey } from './idempotency-key';

const V4 = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

describe('IdempotencyKey', () => {
  it('stays the same until it is renewed', () => {
    const key = new IdempotencyKey();
    const first = key.current();

    expect(key.current()).toBe(first);
    key.renew();

    expect(key.current()).not.toBe(first);
    expect(key.current()).toMatch(V4);
  });

  describe('where crypto.randomUUID is missing (plain HTTP, not a secure context)', () => {
    let original: typeof crypto.randomUUID;

    beforeEach(() => {
      original = crypto.randomUUID;
      Object.defineProperty(crypto, 'randomUUID', { value: undefined, configurable: true, writable: true });
    });

    afterEach(() => {
      Object.defineProperty(crypto, 'randomUUID', { value: original, configurable: true, writable: true });
    });

    it('still yields version 4 UUIDs, distinct across keys, and renew changes it', () => {
      expect(typeof crypto.randomUUID).toBe('undefined');
      const keys = Array.from({ length: 200 }, () => new IdempotencyKey().current());

      for (const key of keys) expect(key).toMatch(V4);
      expect(new Set(keys).size).toBe(keys.length);

      const key = new IdempotencyKey();
      const first = key.current();
      key.renew();
      expect(key.current()).not.toBe(first);
      expect(key.current()).toMatch(V4);
    });
  });
});
