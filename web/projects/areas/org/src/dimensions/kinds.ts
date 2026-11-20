import type { DimensionValueResponse } from '@bba/api';

/** The `{kind}` of `/api/v1/dimensions/{kind}` (UC-DIM-001..004). */
export type DimensionKind = 'regions' | 'branches' | 'cost-centers' | 'business-lines' | 'projects';

/** The kind's own field beside code and name, as the API names it. */
export type ExtraField = 'owner' | 'legacyCode' | 'department';

export interface KindConfig {
  readonly kind: DimensionKind;
  /** The translation keys of the kind: `org.dim.kinds.<key>.*`. */
  readonly key: string;
  /** BR-DIM-003: digits of the code; a branch's begins with its region's two. */
  readonly codeLength: number;
  readonly extra: ExtraField | null;
}

export const KINDS: Readonly<Record<DimensionKind, KindConfig>> = {
  regions: { kind: 'regions', key: 'region', codeLength: 2, extra: null },
  branches: { kind: 'branches', key: 'branch', codeLength: 4, extra: 'department' },
  'cost-centers': { kind: 'cost-centers', key: 'costCenter', codeLength: 2, extra: 'owner' },
  'business-lines': { kind: 'business-lines', key: 'businessLine', codeLength: 2, extra: 'legacyCode' },
  projects: { kind: 'projects', key: 'project', codeLength: 3, extra: null }
};

/** Guatemala's 22 departments, the prototype's codes (UseCase-DIM.md, "Entities"); the names are the area's translations. */
export const DEPARTMENTS = [
  'GUA',
  'AVE',
  'BVE',
  'IZA',
  'CHI',
  'ZAC',
  'PRO',
  'JUT',
  'JAL',
  'SRO',
  'CHM',
  'SAC',
  'ESC',
  'QUE',
  'SMA',
  'TOT',
  'SOL',
  'RET',
  'SUC',
  'HUE',
  'QUI',
  'PET'
] as const;

/** The usage the API counts up to 1 001 (UC-DIM-001): above 1 000 it reads "1 000+". */
export const USAGE_LIMIT = 1001;

/**
 * The code the dialog proposes for a new value: the next free one after the largest of the kind, padded to its length. For a
 * branch, the next free suffix inside its region. Null when the kind is full.
 */
export function nextCode(values: readonly Pick<DimensionValueResponse, 'code'>[], length: number, prefix = ''): string | null {
  const width = length - prefix.length;
  const used = new Set(values.map((value) => value.code));
  const largest = values
    .filter((value) => value.code.startsWith(prefix) && value.code.length === length)
    .reduce((top, value) => Math.max(top, Number(value.code.slice(prefix.length))), 0);
  const limit = 10 ** width;
  for (let n = largest + 1; n < limit; n++) {
    const code = prefix + String(n).padStart(width, '0');
    if (!used.has(code)) return code;
  }
  for (let n = 1; n < limit; n++) {
    const code = prefix + String(n).padStart(width, '0');
    if (!used.has(code)) return code;
  }
  return null;
}

/** BR-DIM-003, checked before sending: the API checks again. */
export function codeIsValid(code: string, length: number, prefix = ''): boolean {
  return new RegExp(`^\\d{${length}}$`).test(code) && code.startsWith(prefix);
}
