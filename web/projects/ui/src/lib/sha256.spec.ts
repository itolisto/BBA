import { sha256Hex } from './sha256';

const bytes = (text: string) => new TextEncoder().encode(text);
const VECTORS: [string, Uint8Array<ArrayBuffer>, string][] = [
  ['empty', bytes(''), 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'],
  ['abc', bytes('abc'), 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad'],
  [
    '56 bytes (two blocks)',
    bytes('abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq'),
    '248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1'
  ],
  ['1,000 bytes of "a"', bytes('a'.repeat(1000)), '41edece42d63e8d9bf515a9ba6932e1c20cbc9f5a5d134645adb5db1b9737ea3'],
  ['a million bytes of "a"', bytes('a'.repeat(1_000_000)), 'cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0']
];

describe('sha256Hex', () => {
  describe('with crypto.subtle', () => {
    it.each(VECTORS)('hashes %s', async (_name, input, expected) => {
      expect(typeof crypto.subtle?.digest).toBe('function');
      expect(await sha256Hex(input)).toBe(expected);
    });
  });

  describe('without crypto.subtle (plain HTTP, not a secure context)', () => {
    let original: SubtleCrypto;

    beforeEach(() => {
      original = crypto.subtle;
      Object.defineProperty(crypto, 'subtle', { value: undefined, configurable: true });
    });

    afterEach(() => {
      Object.defineProperty(crypto, 'subtle', { value: original, configurable: true });
    });

    it.each(VECTORS)('hashes %s', async (_name, input, expected) => {
      expect(crypto.subtle).toBeUndefined();
      expect(await sha256Hex(input)).toBe(expected);
    });

    it('agrees with crypto.subtle on every length around the block edges and on non-ASCII text', async () => {
      const inputs = [
        ...Array.from({ length: 140 }, (_, n) => new Uint8Array(n).map((_, i) => (i * 31 + n) & 0xff)),
        bytes('Préstamo ñandú € 😀')
      ];
      const fallback = await Promise.all(inputs.map((input) => sha256Hex(input)));
      Object.defineProperty(crypto, 'subtle', { value: original, configurable: true });
      const native = await Promise.all(inputs.map((input) => sha256Hex(input)));
      expect(fallback).toEqual(native);
    });
  });
});
