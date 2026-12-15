import {
  MATRIX_STATUSES,
  MATRIX_TONE,
  PLAN_STATES,
  PLAN_TONE,
  type RangeDraft,
  canStartVersion,
  defaultVersion,
  draftsOf,
  isPlanMonth,
  matrixActions,
  monthText,
  parseCount,
  planMonths,
  planSortIn,
  planStatesOf,
  rangesProblem,
  requestRanges,
  sameDrafts,
  scheduleByGroup,
  sinceOf
} from './store-credit-rules';

const row = (ceiling: number | null, first = '4', second = '2'): RangeDraft => ({ ceiling, first, second });

describe('the months of the plans page (UC-SAL-049)', () => {
  it('offers twelve months ahead and six behind, latest first', () => {
    const months = planMonths('2026-12-14');
    expect(months[0]).toBe('2027-12');
    expect(months).toContain('2026-12');
    expect(months[months.length - 1]).toBe('2026-06');
    expect(months).toHaveLength(19);
  });

  it('never goes below the API floor and keeps a month the URL names', () => {
    expect(planMonths('2026-03-01').at(-1)).toBe('2026-01');
    expect(planMonths('2026-12-14', '2025-12')).not.toContain('2025-12');
    expect(planMonths('2026-12-14', '2030-05')).toContain('2030-05');
  });

  it('knows a plan month from text', () => {
    expect(isPlanMonth('2027-02')).toBe(true);
    expect(isPlanMonth('2027-13')).toBe(false);
    expect(isPlanMonth('2025-12')).toBe(false);
    expect(isPlanMonth(undefined)).toBe(false);
    expect(monthText('2027-02')).toBe('02/2027');
  });

  it('reads the URL: states in the API order, an unknown sort falls back', () => {
    expect(planStatesOf('SOUVENIRS_PENDIENTES,PROGRAMADA,X')).toEqual(['PROGRAMADA', 'SOUVENIRS_PENDIENTES']);
    expect(planStatesOf(undefined)).toEqual([]);
    expect(planSortIn('-saleDate')).toBe('-saleDate');
    expect(planSortIn('balance')).toBe('customer');
  });

  it('groups a schedule with Abarrotes first (UC-SAL-049 A2)', () => {
    const lines = [
      { group: 'SO', no: 1, of: 3, month: '2027-01', amount: 33334 },
      { group: 'AB', no: 1, of: 1, month: '2027-01', amount: 150000 },
      { group: 'SO', no: 2, of: 3, month: '2027-02', amount: 33334 }
    ];
    const groups = scheduleByGroup(lines);
    expect(groups.map((entry) => entry.group)).toEqual(['AB', 'SO']);
    expect(groups[1].lines.map((line) => line.no)).toEqual([1, 2]);
  });

  it('has a tone for every state', () => {
    for (const state of PLAN_STATES) expect(PLAN_TONE[state]).toBeTruthy();
    for (const status of MATRIX_STATUSES) expect(MATRIX_TONE[status]).toBeTruthy();
  });
});

describe('the matrix grid (UC-CLI-028, UC-CLI-031)', () => {
  it('derives "Desde" from the previous ceiling', () => {
    const ceilings = [50000, 100000, null];
    expect(sinceOf(ceilings, 0)).toBe(1);
    expect(sinceOf(ceilings, 1)).toBe(50001);
    expect(sinceOf(ceilings, 2)).toBe(100001);
    expect(sinceOf([null, 5], 1)).toBeNull();
  });

  it('reads a count of one to three digits only', () => {
    expect(parseCount('6')).toBe(6);
    expect(parseCount(' 120 ')).toBe(120);
    expect(parseCount('1.5')).toBeNull();
    expect(parseCount('')).toBeNull();
    expect(parseCount('1000')).toBeNull();
  });

  it('accepts V270 example, its boundaries and refuses the set the way UC-CLI-028 E3 words it', () => {
    expect(rangesProblem([row(50000, '4', '2'), row(100000, '6', '3')])).toBeNull();
    expect(rangesProblem([row(1, '1', '1'), row(1_000_000_000_000, '120', '120')])).toBeNull();
    expect(rangesProblem([])).toEqual({ row: 0, reason: 'EMPTY' });
    expect(rangesProblem([row(0)])).toEqual({ row: 1, reason: 'CEILING' });
    expect(rangesProblem([row(null)])).toEqual({ row: 1, reason: 'CEILING' });
    expect(rangesProblem([row(1_000_000_000_001)])).toEqual({ row: 1, reason: 'CEILING' });
    expect(rangesProblem([row(500), row(500)])).toEqual({ row: 2, reason: 'CEILING' });
    expect(rangesProblem([row(500), row(400)])).toEqual({ row: 2, reason: 'CEILING' });
    expect(rangesProblem([row(500, '0')])).toEqual({ row: 1, reason: 'INSTALMENTS' });
    expect(rangesProblem([row(500, '4', '121')])).toEqual({ row: 1, reason: 'INSTALMENTS' });
    expect(rangesProblem([row(500, '4', '')])).toEqual({ row: 1, reason: 'INSTALMENTS' });
  });

  it('checks the ceiling before the counts of the same row', () => {
    expect(rangesProblem([row(0, '0', '0')])).toEqual({ row: 1, reason: 'CEILING' });
  });

  it('builds the body in the order typed, in cents and months', () => {
    expect(requestRanges([row(50000, '4', '2'), row(100000, '6', '3')])).toEqual([
      { ceiling: 50000, firstPurchase: 4, secondPurchase: 2 },
      { ceiling: 100000, firstPurchase: 6, secondPurchase: 3 }
    ]);
  });

  it('turns a stored version into drafts in row order and compares grids', () => {
    const drafts = draftsOf({
      ranges: [
        { rowNo: 2, ceiling: 100000, firstPurchase: 6, secondPurchase: 3 },
        { rowNo: 1, ceiling: 50000, firstPurchase: 4, secondPurchase: 2 }
      ]
    });
    expect(drafts).toEqual([row(50000, '4', '2'), row(100000, '6', '3')]);
    expect(sameDrafts(drafts, [row(50000, '4', '2'), row(100000, '6', '3')])).toBe(true);
    expect(sameDrafts(drafts, [row(50000, '4', '2')])).toBe(false);
    expect(sameDrafts(drafts, [row(50000, '4', '2'), row(100000, '6', '4')])).toBe(false);
  });
});

describe('who may do what to a version (BR-CLI-020, BR-APR-002)', () => {
  const draft = { status: 'BORRADOR' as const, createdBy: { id: 'u1' }, rounds: [] };
  const inApproval = {
    status: 'EN_APROBACION' as const,
    createdBy: { id: 'u1' },
    rounds: [{ status: 'OPEN', submittedBy: 'u1' }]
  } as never;

  it('lets the creator with prepare edit and discard a draft, not another preparer', () => {
    expect(matrixActions(draft, { me: 'u1', canPrepare: true, canApprove: false })).toEqual({
      edit: true,
      discard: true,
      decide: 'hidden'
    });
    expect(matrixActions(draft, { me: 'u2', canPrepare: true, canApprove: false })).toEqual({
      edit: false,
      discard: false,
      decide: 'hidden'
    });
  });

  it('lets a holder of approve discard another person draft but not edit it', () => {
    expect(matrixActions(draft, { me: 'u2', canPrepare: false, canApprove: true })).toEqual({
      edit: false,
      discard: true,
      decide: 'hidden'
    });
  });

  it('shows the decision disabled for who submitted it and enabled for another approver', () => {
    expect(matrixActions(inApproval, { me: 'u1', canPrepare: true, canApprove: true }).decide).toBe('barred');
    expect(matrixActions(inApproval, { me: 'u2', canPrepare: false, canApprove: true }).decide).toBe('enabled');
    expect(matrixActions(inApproval, { me: 'u2', canPrepare: true, canApprove: false }).decide).toBe('hidden');
  });

  it('offers a new version only to a preparer while none is in the works', () => {
    expect(canStartVersion([{ status: 'APROBADA' }, { status: 'DESCARTADA' }], true)).toBe(true);
    expect(canStartVersion([{ status: 'APROBADA' }], false)).toBe(false);
    expect(canStartVersion([{ status: 'BORRADOR' }], true)).toBe(false);
    expect(canStartVersion([{ status: 'EN_APROBACION' }], true)).toBe(false);
    expect(canStartVersion([], true)).toBe(true);
  });

  it('opens on the asked version, else the one in the works, else the one in force, else the newest', () => {
    const items = [
      { id: 'a', status: 'APROBADA' as const, inForce: true },
      { id: 'b', status: 'EN_APROBACION' as const, inForce: false },
      { id: 'c', status: 'REEMPLAZADA' as const, inForce: false }
    ];
    expect(defaultVersion(items, 'c')?.id).toBe('c');
    expect(defaultVersion(items, 'zzz')?.id).toBe('b');
    expect(defaultVersion([items[0], items[2]], null)?.id).toBe('a');
    expect(defaultVersion([items[2]], null)?.id).toBe('c');
    expect(defaultVersion([], null)).toBeNull();
  });
});
