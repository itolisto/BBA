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
});
