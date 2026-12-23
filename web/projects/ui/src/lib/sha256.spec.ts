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
  it.each(VECTORS)('hashes %s', async (_name, input, expected) => {
    expect(await sha256Hex(input)).toBe(expected);
  });
});
