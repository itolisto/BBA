import { RecordKeys } from './record-keys';

describe('RecordKeys (GEN-10)', () => {
  it('keeps the key of a record, also after another one was tried', () => {
    const keys = new RecordKeys();
    const first = keys.of('a');

    expect(keys.of('b')).not.toBe(first);
    expect(keys.of('a')).toBe(first);
  });

  it('gives a new key once the record is forgotten or all are cleared', () => {
    const keys = new RecordKeys();
    const first = keys.of('a');

    keys.forget('a');
    const second = keys.of('a');
    keys.clear();

    expect(second).not.toBe(first);
    expect(keys.of('a')).not.toBe(second);
  });
});
