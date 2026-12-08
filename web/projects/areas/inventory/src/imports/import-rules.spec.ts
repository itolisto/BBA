import { describe, expect, it } from 'vitest';
import { DEFAULT_UNIT, chunks, fold, readImportCsv, rowPath, sendable, statusCounts } from './import-rules';

// Synthetic rows only: the shape of the client's file, never its items.
const HEADER =
  'Código,Código de barras,Nombre,Unidad,Tipo,Estado carga,Nota revisión,Clase,Familia código,Familia,Subfamilia código,Subfamilia,Precio,Costo';

function file(...rows: string[]): string {
  return [HEADER, ...rows].join('\r\n');
}

describe('readImportCsv', () => {
  it('folds the header names and reads a ready row, never the price or the cost', () => {
    const read = readImportCsv(file('ab0001,7400000000017,Agua 600 ml,,PRODUCTO,APTO PROPUESTO,,AB,BEB,Bebidas,AGU,Aguas,12.50,8.00'));
    expect(read.kind).toBe('rows');
    if (read.kind !== 'rows') return;
    const [row] = read.rows;
    expect(row.block).toBeNull();
    expect(row.issues).toEqual([]);
    expect(row.request).toEqual({
      code: 'AB0001',
      barcode: '7400000000017',
      name: 'Agua 600 ml',
      unit: DEFAULT_UNIT,
      reviewNote: null,
      classCode: 'AB',
      familyCode: 'BEB',
      familyName: 'Bebidas',
      subfamilyCode: 'AGU',
      subfamilyName: 'Aguas'
    });
    expect(Object.keys(row.request!)).not.toContain('price');
  });

  it('keeps blocked rows apart: their status, a blank kind, a service', () => {
    const read = readImportCsv(
      file(
        'A1,,Uno,unidad,PRODUCTO,NO ACTIVAR,,AB,BEB,Bebidas,AGU,Aguas,,',
        'A2,,Dos,unidad,PRODUCTO,revisar antes de cargar,,AB,BEB,Bebidas,AGU,Aguas,,',
        'A3,,Tres,unidad,,APTO PROPUESTO,,AB,BEB,Bebidas,AGU,Aguas,,',
        'A4,,Cuatro,unidad,SERVICIO,APTO PROPUESTO,,SV,MAN,Mantenimiento,GEN,General,,',
        'A5,,Cinco,unidad,PRODUCTO,REVISAR,Unidad incompleta,AB,BEB,Bebidas,AGU,Aguas,,'
      )
    );
    if (read.kind !== 'rows') throw new Error(read.kind);
    expect(read.rows.map((row) => row.block)).toEqual(['STATUS', 'STATUS', 'NO_KIND', 'NOT_A_GOOD', null]);
    expect(read.rows[4].request?.reviewNote).toBe('Unidad incompleta');
    expect(sendable(read.rows).map((row) => row.code)).toEqual(['A5']);
    expect(statusCounts(read.rows)).toEqual([
      { status: 'APTO PROPUESTO', count: 2 },
      { status: 'NO ACTIVAR', count: 1 },
      { status: 'REVISAR', count: 1 },
      { status: 'REVISAR ANTES DE CARGAR', count: 1 }
    ]);
  });

  it('marks a bad cell and a repeated code or barcode on its later row', () => {
    const read = readImportCsv(
      file(
        'B1,740-1,Uno,unidad,PRODUCTO,,,AB,BEB,Bebidas,AGU,Aguas,,',
        'B1,740-1,Dos,unidad,PRODUCTO,,,AB,BEBIDAS,Bebidas,AGU,,,',
        '-B3,,,unidad,PRODUCTO,,,AB,BEB,Bebidas,AGU,Aguas,,'
      )
    );
    if (read.kind !== 'rows') throw new Error(read.kind);
    expect(read.rows[0].issues).toEqual([]);
    expect(read.rows[1].issues.map((issue) => `${issue.column}:${issue.code}`)).toEqual([
      'familia_codigo:INVALID_FORMAT',
      'subfamilia:REQUIRED',
      'codigo:REPEATED',
      'codigo_barras:REPEATED'
    ]);
    expect(read.rows[1].issues[2].params).toEqual({ line: 2 });
    expect(read.rows[2].issues.map((issue) => `${issue.column}:${issue.code}`)).toEqual(['codigo:INVALID_FORMAT', 'nombre:REQUIRED']);
    expect(read.rows.map((row) => row.request === null)).toEqual([false, true, true]);
  });

  it('names the missing columns, and an empty file', () => {
    expect(readImportCsv('codigo,nombre\r\nA,B')).toEqual({
      kind: 'missing',
      columns: ['clase', 'familia_codigo', 'familia', 'subfamilia_codigo', 'subfamilia']
    });
    expect(readImportCsv('')).toEqual({ kind: 'empty' });
    // A row of empty cells is no row (the separators as many as the header's, so the separator is still found).
    expect(readImportCsv(HEADER + '\r\n' + ','.repeat(13) + '\r\n')).toEqual({ kind: 'empty' });
  });
});

describe('helpers', () => {
  it('folds a header', () => {
    expect(fold(' Código de Barras ')).toBe('codigo_barras');
    expect(fold('Estado de carga')).toBe('estado_carga');
  });

  it('splits into parts of 499', () => {
    expect(chunks(Array.from({ length: 1000 }, (_, i) => i)).map((part) => part.length)).toEqual([499, 499, 2]);
  });

  it('reads a row path', () => {
    expect(rowPath('rows[3].familyCode')).toEqual({ row: 3, field: 'familyCode' });
    expect(rowPath('rows')).toBeNull();
  });
});
