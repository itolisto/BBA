import {
  EMIT_CHUNK,
  authoredBy,
  billableMonths,
  billingPeriod,
  chunks,
  correctionPatch,
  coverageShort,
  coverageText,
  defaultCoverageRange,
  emittable,
  hoursText,
  invoiceDateRange,
  lineBound,
  lineEditProblem,
  monthBounds,
  monthOf,
  periodEnded,
  previousMonth,
  rateMoved,
  reviewable
} from './billing-rules';

describe('the generation period (UC-BIL-004, BR-BIL-003)', () => {
  it('bounds a month, a leap February and refuses what is not a month', () => {
    expect(monthBounds('2026-09')).toEqual({ first: '2026-09-01', last: '2026-09-30' });
    expect(monthBounds('2028-02')).toEqual({ first: '2028-02-01', last: '2028-02-29' });
    expect(monthBounds('2026-13')).toBeNull();
    expect(monthBounds('2026-9')).toBeNull();
  });

  it('names the month, the first and the second quincena, the invoice date its last day', () => {
    expect(billingPeriod('2026-09', null)).toEqual({ start: '2026-09-01', end: '2026-09-30', invoiceDate: '2026-09-30' });
    expect(billingPeriod('2026-11', 'Q1')).toEqual({ start: '2026-11-01', end: '2026-11-15', invoiceDate: '2026-11-15' });
    expect(billingPeriod('2026-02', 'Q2')).toEqual({ start: '2026-02-16', end: '2026-02-28', invoiceDate: '2026-02-28' });
    expect(billingPeriod('nada', null)).toBeNull();
  });

  it('knows a period has ended only from the day after its end', () => {
    expect(periodEnded('2026-11-30', '2026-12-01')).toBe(true);
    expect(periodEnded('2026-12-15', '2026-12-15')).toBe(false);
  });

  it('offers the months from January 2026 to today, newest first, and proposes the previous one', () => {
    expect(billableMonths('2026-03-10')).toEqual(['2026-03', '2026-02', '2026-01']);
    expect(billableMonths('2027-01-05').slice(0, 2)).toEqual(['2027-01', '2026-12']);
    expect(billableMonths('2027-01-05')).toHaveLength(13);
    expect(previousMonth('2026-12-11')).toBe('2026-11');
    expect(previousMonth('2027-01-02')).toBe('2026-12');
  });
});

describe('the coverage (UC-BIL-012)', () => {
  it('reads the current month up to today by default, and a day moves the extras to its month', () => {
    expect(defaultCoverageRange('2026-12-11')).toEqual({ from: '2026-12-01', to: '2026-12-11' });
    expect(monthOf('2026-09-12')).toEqual({ from: '2026-09-01', to: '2026-09-30' });
    expect(monthOf('12/09/2026')).toBeNull();
  });

  it('shows basis points as a percentage, below the contract only under 100 %', () => {
    expect(coverageText(10_556)).toBe('105.56 %');
    expect(coverageText(333)).toBe('3.33 %');
    expect(coverageText(null)).toBe('—');
    expect(coverageShort(9_999)).toBe(true);
    expect(coverageShort(10_000)).toBe(false);
    expect(coverageShort(null)).toBeNull();
  });
});

describe('a correction (UC-BIL-007, BR-BIL-009, BR-BIL-007)', () => {
  const post = { kind: 'PUESTO' as const, contractedHours: 360_000, verifiedHours: 12_000, extraHours: null, billableHours: 12_000 };
  const full = { ...post, verifiedHours: 380_000, billableHours: 360_000 };
  const extras = {
    kind: 'ADICIONAL' as const,
    contractedHours: 180_000,
    verifiedHours: 190_000,
    extraHours: 12_000,
    billableHours: 10_000
  };

  it('bounds a post by the lesser of verified and contracted, extras by what the post covered beyond, a rental not at all', () => {
    expect(lineBound(post)).toBe(12_000);
    expect(lineBound(full)).toBe(360_000);
    expect(lineBound(extras)).toBe(10_000);
    expect(lineBound({ ...extras, verifiedHours: 170_000 })).toBe(0);
    expect(lineBound({ kind: 'RENTA', contractedHours: null, verifiedHours: null, extraHours: null })).toBeNull();
  });

  it('asks a reason of 5 characters for a changed line and refuses hours above the bound', () => {
    expect(lineEditProblem(post, { lineNo: 2, billableHours: 12_000, reason: '' })).toBeNull();
    expect(lineEditProblem(post, { lineNo: 2, billableHours: 13_000, reason: 'Una razón' })).toEqual({
      key: 'aboveBound',
      params: { max: 12_000 }
    });
    expect(lineEditProblem(post, { lineNo: 2, billableHours: 10_000, reason: ' abc ' })?.key).toBe('reasonShort');
    expect(lineEditProblem(post, { lineNo: 2, billableHours: null, reason: 'Una razón' })?.key).toBe('hoursInvalid');
    expect(lineEditProblem(post, { lineNo: 2, billableHours: 10_000, reason: 'Horas no prestadas' })).toBeNull();
  });

  it('sends only what changed, and nothing when nothing did', () => {
    const bill = {
      invoiceDate: '2026-09-30',
      description: 'Servicios',
      lines: [
        { lineNo: 1, billableHours: 360_000 },
        { lineNo: 2, billableHours: 12_000 }
      ]
    };
    const unchanged = [
      { lineNo: 1, billableHours: 360_000, reason: '' },
      { lineNo: 2, billableHours: 12_000, reason: '' }
    ];
    expect(correctionPatch(bill, unchanged, '2026-09-30', 'Servicios ')).toBeNull();
    expect(
      correctionPatch(bill, [{ lineNo: 1, billableHours: 350_000, reason: ' Horas no prestadas ' }, unchanged[1]], '2026-09-28', 'Otro')
    ).toEqual({
      lines: [{ lineNo: 1, billableHours: 350_000, reason: 'Horas no prestadas' }],
      invoiceDate: '2026-09-28',
      description: 'Otro'
    });
  });

  it("keeps the invoice date within the period's month", () => {
    expect(invoiceDateRange('2026-11-15')).toEqual({ min: '2026-11-01', max: '2026-11-30' });
  });

  it('marks a rate that moved since the generation, or that is gone', () => {
    expect(rateMoved({ rate: 4_500, rateNow: 4_500 })).toBe(false);
    expect(rateMoved({ rate: 4_500, rateNow: 4_800 })).toBe(true);
    expect(rateMoved({ rate: 4_500, rateNow: null })).toBe(true);
  });
});

describe('the review (UC-BIL-009, UC-BIL-013 A1, BR-BIL-009)', () => {
  const bill = { status: 'BORRADOR' as const, generatedBy: { id: 'a' }, changedBy: [{ id: 'b' }] };

  it('bars whoever generated or changed it, and offers only drafts', () => {
    expect(authoredBy(bill, 'a')).toBe(true);
    expect(authoredBy(bill, 'b')).toBe(true);
    expect(authoredBy(bill, 'c')).toBe(false);
    expect(authoredBy(bill, null)).toBe(false);
    expect(reviewable(bill, 'c')).toBe(true);
    expect(reviewable(bill, 'b')).toBe(false);
    expect(reviewable({ ...bill, status: 'REVISADA' }, 'c')).toBe(false);
  });
});

describe('the emission of reviewed pre-invoices (UC-BIL-010)', () => {
  it('only a reviewed pre-invoice may be emitted', () => {
    expect(emittable({ status: 'REVISADA' })).toBe(true);
    expect(emittable({ status: 'BORRADOR' })).toBe(false);
    expect(emittable({ status: 'EMITIDA' })).toBe(false);
  });

  it('sends a selection in requests of at most 100, in order', () => {
    const ids = Array.from({ length: 250 }, (_, i) => i);
    const pieces = chunks(ids, EMIT_CHUNK);
    expect(pieces.map((piece) => piece.length)).toEqual([100, 100, 50]);
    expect(pieces.flat()).toEqual(ids);
    expect(chunks([], EMIT_CHUNK)).toEqual([]);
  });
});

describe('hours for reading (UX audit SALES-19)', () => {
  it('shows at most one decimal and the unit', () => {
    expect(hoursText(360_000)).toBe('360 h');
    expect(hoursText(12_500)).toBe('12.5 h');
    expect(hoursText(1_248_340)).toBe('1,248.3 h');
    expect(hoursText(0)).toBe('0 h');
  });

  it('rounds half up to the tenth, and keeps the sign as text', () => {
    expect(hoursText(8_050)).toBe('8.1 h');
    expect(hoursText(8_049)).toBe('8 h');
    expect(hoursText(-12_500)).toBe('-12.5 h');
  });
});
