import { describe, expect, it } from 'vitest';
import { DEFAULT_FEL_SORT, felQueueQuery, felStateOf, felTone, shownRate, statementMonth } from './centre-rules';

describe('felStateOf', () => {
  it('takes the three states and nothing else', () => {
    expect(felStateOf('RECHAZADO')).toBe('RECHAZADO');
    expect(felStateOf('ANULACION_PENDIENTE')).toBe('ANULACION_PENDIENTE');
    expect(felStateOf('rechazado')).toBeNull();
    expect(felStateOf(undefined)).toBeNull();
  });
});

describe('felQueueQuery', () => {
  it('defaults to the oldest sale first, page 1', () => {
    expect(felQueueQuery({})).toEqual({ sort: DEFAULT_FEL_SORT, page: 1, size: 50 });
  });

  it('keeps a known state, sort and page, and drops the rest', () => {
    expect(felQueueQuery({ estado: 'PENDIENTE', orden: '-attempts', pagina: '3' })).toEqual({
      state: 'PENDIENTE',
      sort: '-attempts',
      page: 3,
      size: 50
    });
    expect(felQueueQuery({ estado: 'X', orden: 'total', pagina: '0' })).toEqual({ sort: 'date', page: 1, size: 50 });
  });
});

describe('felTone', () => {
  it('marks a rejection for attention', () => {
    expect(felTone('RECHAZADO')).toBe('danger');
    expect(felTone('PENDIENTE')).toBe('warning');
    expect(felTone('ANULACION_PENDIENTE')).toBe('info');
  });
});

describe('statementMonth and shownRate', () => {
  it('writes the month and trims the rate', () => {
    expect(statementMonth(2026, 3)).toBe('03/2026');
    expect(statementMonth(null, null)).toBeNull();
    expect(shownRate('7.626350')).toBe('7.62635');
    expect(shownRate('7.626351')).toBe('7.626351');
  });
});
