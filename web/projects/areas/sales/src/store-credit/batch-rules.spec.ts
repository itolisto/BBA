import type { XlsxSheet } from '@bba/ui';
import {
  applyState,
  batchStatusesOf,
  checkReturn,
  quetzalesToCents,
  readReturnSheet,
  refusalParams,
  reconcileKindsOf,
  returnBody,
  returnLines,
  returnTotal,
  shownStatusOf
} from './batch-rules';

const BATCH_ID = '0193aaaa-bbbb-7ccc-8ddd-eeeeeeeeeeee';

/** A PLANILLA sheet: the period in D5, the batch in L7, the headers in row 9 and [data] from row 10 as `[sap, groceries, souvenirs]`. */
function sheet(
  data: readonly (readonly [string, string, string])[],
  options: { period?: string; batch?: string; headers?: boolean } = {}
): XlsxSheet {
  const rows: string[][] = Array.from({ length: 9 + data.length }, () => Array<string>(12).fill(''));
  rows[4][3] = options.period ?? '2027-01';
  rows[6][11] = options.batch ?? BATCH_ID;
  if (options.headers !== false) {
    rows[8][1] = 'Código SAP';
    rows[8][7] = 'Abarrotes';
    rows[8][8] = 'Souvenirs';
  }
  data.forEach(([sap, groceries, souvenirs], index) => {
    rows[9 + index][1] = sap;
    rows[9 + index][7] = groceries;
    rows[9 + index][8] = souvenirs;
  });
  return { rows, numeric: rows.map((row) => row.map(() => false)) };
}

const associates = [
  { customerCode: 'C-1', employeeCode: 'DEMO-0001', legalName: 'Asociado Uno', sentGroceries: 150_000, sentSouvenirs: 33_334 },
  { customerCode: 'C-2', employeeCode: null, legalName: 'Asociado Dos', sentGroceries: 20_000, sentSouvenirs: 0 }
];
const batch = { id: BATCH_ID, month: '2027-01', associates };

describe('quetzalesToCents (BR-SAL-048: cents, never a float)', () => {
  it('reads whole quetzales and one or two decimals exactly', () => {
    expect(quetzalesToCents('1500')).toBe(150_000);
    expect(quetzalesToCents('1500.5')).toBe(150_050);
    expect(quetzalesToCents('1500.05')).toBe(150_005);
    expect(quetzalesToCents('0.1')).toBe(10);
    expect(quetzalesToCents('0')).toBe(0);
    expect(quetzalesToCents(' 233.34 ')).toBe(23_334);
    // A float would turn 1.15 * 100 into 114.99999999999999.
    expect(quetzalesToCents('1.15')).toBe(115);
    expect(quetzalesToCents('19.99')).toBe(1_999);
  });

  it('refuses more than two decimals, a sign, a separator, text and what is above the bound', () => {
    for (const text of ['1.005', '-1', '1,200.00', '1.200,00', 'abc', '', '.5', '1.', '12e3', '10000000000.01']) {
      expect(quetzalesToCents(text), text).toBeNull();
    }
    expect(quetzalesToCents('10000000000.00')).toBe(1_000_000_000_000);
  });
});

describe('readReturnSheet (UC-SAL-055 step 1)', () => {
  it('reads the period, the batch and the rows until the first empty Código SAP', () => {
    const read = readReturnSheet(
      sheet([
        ['DEMO-0001', '1500', '233.34'],
        ['C-2', '', '200.00']
      ])
    );
    expect(read.period).toBe('2027-01');
    expect(read.batch).toBe(BATCH_ID);
    expect(read.problems).toEqual([]);
    expect(read.rows).toEqual([
      { row: 10, sap: 'DEMO-0001', groceries: 150_000, souvenirs: 23_334 },
      { row: 11, sap: 'C-2', groceries: 0, souvenirs: 20_000 }
    ]);
    expect(returnTotal(read.rows)).toBe(193_334);
    expect(returnBody(read)).toEqual({
      batch: BATCH_ID,
      period: '2027-01',
      rows: [
        { sap: 'DEMO-0001', groceries: 150_000, souvenirs: 23_334 },
        { sap: 'C-2', groceries: 0, souvenirs: 20_000 }
      ]
    });
  });

  it('stops at the first empty B and leaves out a row with a bad amount, naming its row, SAP and group', () => {
    const data = sheet([
      ['DEMO-0001', '1500.123', '10'],
      ['C-2', '5', 'abc'],
      ['', '9', '9'],
      ['DEMO-0009', '1', '1']
    ]);
    const read = readReturnSheet(data);
    expect(read.rows).toEqual([]);
    expect(read.problems).toEqual([
      { reason: 'NOT_CENTS', row: 10, sap: 'DEMO-0001', group: 'AB' },
      { reason: 'NOT_CENTS', row: 11, sap: 'C-2', group: 'SO' }
    ]);
  });

  it('says a file that is not the template, and an empty one', () => {
    expect(readReturnSheet(sheet([['DEMO-0001', '1', '1']], { headers: false })).problems).toEqual([{ reason: 'HEADERS' }]);
    expect(readReturnSheet(sheet([])).problems).toEqual([{ reason: 'EMPTY' }]);
    expect(readReturnSheet({ rows: [], numeric: [] }).problems.map((problem) => problem.reason)).toEqual(['HEADERS']);
  });
});

describe('checkReturn (the local mirror of UC-SAL-055 E3)', () => {
  it('accepts a return that fits the batch, a SAP code without case or spaces', () => {
    expect(
      checkReturn(
        readReturnSheet(
          sheet([
            [' demo-0001 ', '1500', '333.34'],
            ['c-2', '200', '0']
          ])
        ),
        batch
      )
    ).toEqual([]);
  });

  it('flags another batch, another month, an unknown associate, a repeated one and a group above what was sent', () => {
    const read = readReturnSheet(
      sheet(
        [
          ['DEMO-0001', '1500', '333.35'],
          ['NOBODY', '1', '1'],
          ['demo-0001', '1', '1'],
          ['C-2', '200.01', '0']
        ],
        {
          batch: '0193ffff-bbbb-7ccc-8ddd-eeeeeeeeeeee',
          period: '2026-12'
        }
      )
    );
    expect(checkReturn(read, batch)).toEqual([
      { reason: 'BATCH' },
      { reason: 'PERIOD' },
      { reason: 'ABOVE_SENT', row: 10, sap: 'DEMO-0001', group: 'SO', sent: 33_334 },
      { reason: 'UNKNOWN', row: 11, sap: 'NOBODY' },
      { reason: 'REPEATED', row: 12, sap: 'demo-0001' },
      { reason: 'ABOVE_SENT', row: 13, sap: 'C-2', group: 'AB', sent: 20_000 }
    ]);
  });

  it('does not check the workbook ids when the cells are empty', () => {
    const read = readReturnSheet(sheet([['DEMO-0001', '1', '1']], { batch: '', period: '' }));
    expect(read.batch).toBeNull();
    expect(checkReturn(read, batch)).toEqual([]);
  });
});

describe('returnLines', () => {
  it('shows the shortfall per associate; one the file does not name returned nothing', () => {
    const read = readReturnSheet(sheet([['DEMO-0001', '1500', '233.34']]));
    expect(returnLines(associates, read.rows)).toEqual([
      {
        sap: 'DEMO-0001',
        customerCode: 'C-1',
        legalName: 'Asociado Uno',
        sentGroceries: 150_000,
        sentSouvenirs: 33_334,
        returnedGroceries: 150_000,
        returnedSouvenirs: 23_334,
        shortfall: 10_000
      },
      {
        sap: 'C-2',
        customerCode: 'C-2',
        legalName: 'Asociado Dos',
        sentGroceries: 20_000,
        sentSouvenirs: 0,
        returnedGroceries: 0,
        returnedSouvenirs: 0,
        shortfall: 20_000
      }
    ]);
  });
});

describe('the holds', () => {
  it('offers the kinds the reasons of a liftable hold allow', () => {
    expect(reconcileKindsOf({ liftable: true, part: 'WHOLE', reasons: ['OUTSIDE_PAYMENT'] })).toEqual(['OUTSIDE_PAYMENT']);
    expect(reconcileKindsOf({ liftable: true, part: 'WHOLE', reasons: ['CHANGED', 'OUTSIDE_PAYMENT'] })).toEqual([
      'OUTSIDE_PAYMENT',
      'CHANGED'
    ]);
    expect(reconcileKindsOf({ liftable: true, part: 'SOUVENIRS', reasons: ['THIRD_PURCHASE'] })).toEqual(['THIRD_PURCHASE']);
    expect(reconcileKindsOf({ liftable: true, part: 'SOUVENIRS', reasons: ['OUT_OF_RANGE', 'THIRD_PURCHASE'] })).toEqual([
      'OUT_OF_RANGE',
      'THIRD_PURCHASE'
    ]);
  });

  it('offers none for a hold the server cannot lift, or one that waits for a matrix', () => {
    expect(reconcileKindsOf({ liftable: false, part: 'WHOLE', reasons: ['OTHER'] })).toEqual([]);
    expect(reconcileKindsOf({ liftable: false, part: 'WHOLE', reasons: ['OTHER', 'OUTSIDE_PAYMENT'] })).toEqual([]);
    expect(reconcileKindsOf({ liftable: true, part: 'SOUVENIRS', reasons: ['NO_MATRIX'] })).toEqual([]);
  });
});

describe('batchStatusesOf', () => {
  it('keeps the known statuses in the API order', () => {
    expect(batchStatusesOf('APLICADA,EMITIDA,x')).toEqual(['EMITIDA', 'APLICADA']);
    expect(batchStatusesOf(undefined)).toEqual([]);
  });
});

describe('applyState (R-36: the emitter never applies)', () => {
  const emitted = { status: 'EMITIDA', emittedBy: 'user-1', returnTotal: 193_334 } as const;

  it('is hidden without store_credit.post and once applied', () => {
    expect(applyState(emitted, { userId: 'user-2', canPost: false })).toBe('hidden');
    expect(applyState({ ...emitted, status: 'APLICADA' }, { userId: 'user-2', canPost: true })).toBe('hidden');
  });

  it('is barred to the emitter, an administrator included, and open to another holder', () => {
    expect(applyState(emitted, { userId: 'user-1', canPost: true })).toBe('emitter');
    expect(applyState(emitted, { userId: 'user-2', canPost: true })).toBe('enabled');
  });

  it('says so when no return is loaded', () => {
    expect(applyState({ ...emitted, returnTotal: null }, { userId: 'user-2', canPost: true })).toBe('no-return');
  });
});

describe('shownStatusOf (UC-SAL-056 A6)', () => {
  it('tells a batch closed without deductions from an applied one', () => {
    expect(shownStatusOf({ status: 'APLICADA', received: 0 })).toBe('SIN_DESCUENTOS');
    expect(shownStatusOf({ status: 'APLICADA', received: 100 })).toBe('APLICADA');
    expect(shownStatusOf({ status: 'EMITIDA', received: null })).toBe('EMITIDA');
  });
});

describe('refusalParams', () => {
  it('shows cents, dates and months the way the screens do, and leaves the rest', () => {
    expect(
      refusalParams({ file: 193_334, received: 150_000, min: '2027-01-01', max: '2027-01-20', month: '2027-01', row: 3, sap: 'DEMO-0001' })
    ).toEqual({
      file: 'Q 1,933.34',
      received: 'Q 1,500.00',
      min: '01/01/2027',
      max: '20/01/2027',
      month: '01/2027',
      row: 3,
      sap: 'DEMO-0001'
    });
    expect(refusalParams({})).toEqual({});
  });
});
