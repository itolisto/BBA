import type { FixedAssetClassResponse } from '@bba/api';
import {
  LOAD_TEMPLATE,
  assetTone,
  cutDate,
  loadTotals,
  monthAfter,
  monthText,
  movementCancelState,
  movementDecideState,
  movementTone,
  movementVoidState,
  needsEvidence,
  paddedMonthParams,
  pageOf,
  parseMonthText,
  parsePercent,
  percentText,
  yearMonthText,
  rateText,
  readLoadFile,
  runVoidState,
  assetVoidState,
  uuidOrNull,
  validSalePrice,
  withApiIssues
} from './asset-rules';

const ref = (code: string) => ({ id: code, code, name: code });
const type = (code: string, rateBp: number, active = true): FixedAssetClassResponse => ({
  id: `id-${code}`,
  code,
  name: `Clase ${code}`,
  rateBp,
  active,
  assetCount: 0,
  version: 1,
  assetAccount: ref('1'),
  accumulatedAccount: ref('2'),
  expenseAccount: ref('3')
});
const CLASSES = [type('COMP', 3333), type('MOB', 2000), type('OTR', 1000, false)];
const TODAY = '2026-06-15';
const HEADER =
  'clase,descripcion,serie,custodio,codigo_anterior,referencia,fecha_adquisicion,costo,depreciacion_acumulada,depreciado_hasta,mes_inicio,tasa,sucursal,centro_costo,linea_negocio';

const rowsOf = (...lines: string[]) => {
  const file = readLoadFile([HEADER, ...lines].join('\n'), CLASSES, TODAY);
  if (file.kind !== 'rows') throw new Error(file.kind);
  return file.rows;
};
const issues = (line: string) => rowsOf(line)[0].issues.map((issue) => `${issue.column}:${issue.code}`);

describe('asset rules', () => {
  it('writes rates and months', () => {
    expect(rateText(3333)).toBe('33.33 %');
    expect(rateText(2000)).toBe('20.00 %');
    expect(rateText(500)).toBe('5.00 %');
    expect(percentText(1500)).toBe('15.00');
    expect(monthText('2025-12')).toBe('12/2025');
    expect(monthText(null)).toBe('');
  });

  it('reads months and percents typed by a person', () => {
    expect(parseMonthText('12/2025')).toBe('2025-12');
    expect(parseMonthText('2/2025')).toBe('2025-02');
    expect(parseMonthText('13/2025')).toBeNull();
    expect(parseMonthText('2025-12')).toBeNull();
    expect(parsePercent('33.33')).toBe(3333);
    expect(parsePercent('20')).toBe(2000);
    expect(parsePercent('33,3 %')).toBe(3330);
    expect(parsePercent('12.500')).toBe(1250);
    expect(parsePercent('')).toBeNull();
    expect(parsePercent('12.345')).toBeUndefined();
    expect(parsePercent('abc')).toBeUndefined();
  });

  it('reads the URL', () => {
    expect(uuidOrNull('0193e2a0-1234-7abc-8def-0123456789ab')).toBe('0193e2a0-1234-7abc-8def-0123456789ab');
    expect(uuidOrNull('x')).toBeNull();
    expect(pageOf('3')).toBe(3);
    expect(pageOf('-1')).toBe(1);
    expect(cutDate('2026-02-30', TODAY)).toBe(TODAY);
    expect(cutDate('2026-07-01', TODAY)).toBe(TODAY);
    expect(cutDate('2026-03-31', TODAY)).toBe('2026-03-31');
  });

  it('reads the template into one clean row', () => {
    const file = readLoadFile(LOAD_TEMPLATE, CLASSES, TODAY);
    expect(file.kind).toBe('rows');
    if (file.kind !== 'rows') return;
    const [row] = file.rows;
    expect(row.issues).toEqual([]);
    expect(row.request).toEqual({
      classCode: 'COMP',
      description: 'Laptop Lenovo T14',
      serial: 'PF3XYZ',
      custodian: 'Contabilidad',
      previousCode: 'EQ-114',
      reference: 'FAC 4471',
      acquisitionDate: '2025-02-10',
      cost: 1_250_000,
      openingAccumulated: 381_909,
      depreciatedThrough: '2025-12',
      startMonth: '2025-02',
      rateBp: 3333,
      branchCode: '0101',
      costCenterCode: '01',
      businessLineCode: null
    });
    expect(loadTotals(file.rows)).toEqual({ count: 1, cost: 1_250_000, accumulated: 381_909, bookValue: 868_091 });
  });

  it('finds the columns by name, in any order and with accents', () => {
    const text =
      'Sucursal;Centro costo;Clase;Descripción;Fecha adquisición;Costo;Mes inicio\n0101;01;mob;Escritorio;10/01/2025;1.500,00;01/2025';
    const file = readLoadFile(text, CLASSES, TODAY);
    expect(file.kind).toBe('rows');
    // The amount is read with a point for decimals: "1.500,00" is not an amount.
    if (file.kind === 'rows') expect(file.rows[0].issues.map((issue) => issue.column)).toEqual(['costo']);
    expect(readLoadFile('clase,descripcion\nCOMP,x', CLASSES, TODAY)).toEqual({
      kind: 'missing',
      columns: ['fecha_adquisicion', 'costo', 'mes_inicio', 'sucursal', 'centro_costo']
    });
    expect(readLoadFile('', CLASSES, TODAY)).toEqual({ kind: 'empty' });
    expect(readLoadFile(HEADER, CLASSES, TODAY)).toEqual({ kind: 'empty' });
  });

  it('marks what the API would refuse', () => {
    expect(issues('XX,Silla,,,,,10/01/2025,100.00,,,01/2025,,0101,01,')).toEqual(['clase:UNKNOWN_CLASS']);
    expect(issues('OTR,Silla,,,,,10/01/2025,100.00,,,01/2025,,0101,01,')).toEqual(['clase:INACTIVE_CLASS']);
    // A row with one cell only (a row of empty cells is a blank line, not a row).
    expect(issues(',,PF3,,,,,,,,,,,,')).toEqual([
      'clase:REQUIRED',
      'descripcion:REQUIRED',
      'sucursal:REQUIRED',
      'centro_costo:REQUIRED',
      'fecha_adquisicion:REQUIRED',
      'costo:REQUIRED',
      'mes_inicio:REQUIRED'
    ]);
    expect(issues('MOB,Silla,,,,,16/06/2026,0,,,06/2026,,0101,01,')).toEqual(['fecha_adquisicion:OUT_OF_RANGE', 'costo:OUT_OF_RANGE']);
    expect(issues('MOB,Silla,,,,,10/01/2025,100.00,150.00,12/2025,01/2025,,0101,01,')).toEqual(['depreciacion_acumulada:OUT_OF_RANGE']);
    expect(issues('MOB,Silla,,,,,10/01/2025,100.00,50.00,,01/2025,,0101,01,')).toEqual(['depreciado_hasta:REQUIRED']);
    expect(issues('MOB,Silla,,,,,10/01/2025,100.00,0,12/2025,01/2025,,0101,01,')).toEqual(['depreciado_hasta:NOT_ALLOWED_VALUE']);
    expect(issues('MOB,Silla,,,,,10/03/2025,100.00,50.00,01/2025,02/2025,,0101,01,')).toEqual([
      'mes_inicio:OUT_OF_RANGE',
      'depreciado_hasta:OUT_OF_RANGE'
    ]);
    expect(issues('MOB,Silla,,,,,10/01/2025,100.00,,,01/2025,25,0101,01,')).toEqual(['tasa:ABOVE_CLASS_RATE']);
    expect(issues('MOB,Silla,,,,,10/01/2025,12.5x,,,13/2025,x,0101,01,')).toEqual([
      'costo:INVALID_FORMAT',
      'mes_inicio:INVALID_FORMAT',
      'tasa:INVALID_FORMAT'
    ]);
    // No rate: the class's is shown, and none is sent (the API applies it).
    const [row] = rowsOf('MOB,Silla,,,,,10/01/2025,100.00,,,01/2025,,0101,01,');
    expect(row.rateBp).toBe(2000);
    expect(row.request.rateBp).toBeNull();
    expect(row.request.openingAccumulated).toBe(0);
  });

  it('puts the API errors back on their rows', () => {
    const rows = rowsOf('MOB,Silla,,,,,10/01/2025,100.00,,,01/2025,,0101,01,', 'MOB,Mesa,,,,,10/01/2025,100.00,,,01/2025,,9999,01,');
    const { rows: marked, rest } = withApiIssues(rows, [
      { field: 'rows[1].branchCode', code: 'REFERENCE_NOT_FOUND', params: {} },
      { field: 'fileName', code: 'TOO_LONG', params: {} }
    ]);
    expect(marked[0].issues).toEqual([]);
    expect(marked[1].issues).toEqual([{ column: 'sucursal', code: 'API', apiCode: 'REFERENCE_NOT_FOUND', params: {} }]);
    expect(rest.map((error) => error.field)).toEqual(['fileName']);
  });
});

describe('the depreciation helpers (slice 19a stages 2 and 4)', () => {
  it('gives each asset status its tone', () => {
    expect(assetTone('ACTIVO')).toBe('success');
    expect(assetTone('PENDIENTE')).toBe('warning');
    expect(assetTone('ANULADO')).toBe('neutral');
  });

  it('takes the month after a date, across a year', () => {
    expect(monthAfter('2026-06-10')).toBe('2026-07');
    expect(monthAfter('2026-12-31')).toBe('2027-01');
  });

  it('shows a run month as MM/YYYY', () => {
    expect(yearMonthText(2026, 6)).toBe('06/2026');
    expect(yearMonthText(2026, 11)).toBe('11/2026');
  });

  it('lets another person void a posted run, never its generator (BR-APR-007)', () => {
    const run = { status: 'CONTABILIZADA', createdBy: 'u1' };
    expect(runVoidState(run, true, 'u2')).toBe('allowed');
    expect(runVoidState(run, true, 'u1')).toBe('author');
    expect(runVoidState(run, false, 'u2')).toBe('hidden');
    expect(runVoidState({ status: 'ANULADA', createdBy: 'u1' }, true, 'u2')).toBe('hidden');
  });

  it("says why a posted run's void is off, in the server's order: the generator, a disposed asset, a later month (UC-AST-008)", () => {
    const base = { status: 'CONTABILIZADA', createdBy: 'u1', voidable: false };
    expect(runVoidState({ ...base, blockingMonth: { year: 2026, month: 6 }, disposedAsset: 'AF-1' }, true, 'u1')).toBe('author');
    expect(runVoidState({ ...base, blockingMonth: { year: 2026, month: 6 }, disposedAsset: 'AF-1' }, true, 'u2')).toBe('disposed');
    expect(runVoidState({ ...base, blockingMonth: { year: 2026, month: 6 } }, true, 'u2')).toBe('later');
    expect(runVoidState({ ...base, voidable: true }, true, 'u2')).toBe('allowed');
  });

  it("offers an opening asset's void to another person, never its loader (UC-AST-005 E13)", () => {
    const asset = { status: 'ACTIVO', origin: 'CARGA_INICIAL', createdBy: 'u1', depreciation: [] };
    expect(assetVoidState(asset, true, 'u2')).toBe('allowed');
    expect(assetVoidState(asset, true, 'u1')).toBe('author');
    expect(assetVoidState(asset, false, 'u2')).toBe('hidden');
    expect(assetVoidState({ ...asset, origin: 'FACTURA' }, true, 'u2')).toBe('hidden');
    expect(assetVoidState({ ...asset, status: 'ANULADO' }, true, 'u2')).toBe('hidden');
    expect(assetVoidState({ ...asset, depreciation: [{}] }, true, 'u2')).toBe('hidden');
    expect(assetVoidState({ ...asset, createdBy: null }, true, 'u2')).toBe('allowed');
  });
});

describe('the movement helpers (slice 19b)', () => {
  const pending = { kind: 'TRASLADO', status: 'PENDIENTE', mayDecide: true, mayVoid: false, barredReason: null };
  const writeOff = { kind: 'BAJA', status: 'APROBADO', mayDecide: false, mayVoid: true, barredReason: null };

  it('offers the decision on a waiting movement, disabled to its requester (UC-AST-013, UC-AST-014)', () => {
    expect(movementDecideState(pending)).toBe('allowed');
    expect(movementDecideState({ ...pending, mayDecide: false, barredReason: 'REQUESTER' })).toBe('requester');
    expect(movementDecideState({ ...pending, mayDecide: false, barredReason: 'PERMISSION' })).toBe('hidden');
    expect(movementDecideState({ ...pending, status: 'APROBADO' })).toBe('hidden');
  });

  it("offers an approved write-off's void to another person only (UC-AST-015 A2)", () => {
    expect(movementVoidState(writeOff)).toBe('allowed');
    expect(movementVoidState({ ...writeOff, mayVoid: false, barredReason: 'REQUESTER' })).toBe('requester');
    expect(movementVoidState({ ...writeOff, mayVoid: false, barredReason: 'PERMISSION' })).toBe('hidden');
    expect(movementVoidState({ ...writeOff, kind: 'TRASLADO' })).toBe('hidden');
    expect(movementVoidState({ ...writeOff, status: 'ANULADO' })).toBe('hidden');
  });

  it("offers an approved sale authorisation's cancellation to another person only (UC-AST-016 A2)", () => {
    const sale = { kind: 'VENTA', status: 'APROBADO', mayDecide: false, mayVoid: false, mayCancel: true, barredReason: null };
    expect(movementCancelState(sale)).toBe('allowed');
    expect(movementCancelState({ ...sale, mayCancel: false, barredReason: 'REQUESTER' })).toBe('requester');
    expect(movementCancelState({ ...sale, mayCancel: false, barredReason: 'PERMISSION' })).toBe('hidden');
    expect(movementCancelState({ ...sale, status: 'APLICADO' })).toBe('hidden');
    expect(movementCancelState({ ...sale, kind: 'BAJA' })).toBe('hidden');
  });

  it("checks a sale authorisation's price (UC-AST-011)", () => {
    expect([null, undefined, 0, -5, 1.5, 1, 800_000].map(validSalePrice)).toEqual([false, false, false, false, false, true, true]);
  });

  it('tones, causes and month params', () => {
    expect(['PENDIENTE', 'APROBADO', 'RECHAZADO', 'ANULADO', 'APLICADO', 'CANCELADO'].map(movementTone)).toEqual([
      'warning',
      'success',
      'danger',
      'neutral',
      'success',
      'neutral'
    ]);
    expect(['ROBO', 'EXTRAVIO', 'INSERVIBLE', 'OTRO', null].map(needsEvidence)).toEqual([true, true, false, false, false]);
    expect(paddedMonthParams({ year: 2026, month: 3 })).toEqual({ year: 2026, month: '03' });
    expect(paddedMonthParams({ code: 'X' })).toEqual({ code: 'X' });
  });
});
