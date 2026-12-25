import { describe, expect, it } from 'vitest';
import { TRAY_CODES, TRAY_KINDS, commitmentChanges, grainOf, listFilterOf, pctOf, trayLink, trayQuery } from './cash-flow-plan-rules';

describe('the treasury tray (UC-REP-025)', () => {
  it('opens for any of the five read codes and links every kind to its page', () => {
    expect([...TRAY_CODES].sort()).toEqual([
      'advance.read',
      'bank.read',
      'cash.read',
      'customer_refund.read',
      'payment.read',
      'receipt.read'
    ]);
    for (const kind of TRAY_KINDS) expect(trayLink(kind, 'x')).not.toBeNull();
    expect(trayLink('SAT_PAYMENT', 'id')).toEqual(['/compras/pagos-sat', 'id']);
    expect(trayLink('CASH_DEPOSIT_CORRECTION', 'session')).toEqual(['/ventas/caja', 'session']);
    expect(trayLink('CASH_DEPOSIT_CONFIRMATION', 'session')).toEqual(['/ventas/caja', 'session']);
    expect(trayLink('SALE_NOTE_REFUND', 'id')).toEqual(['/ventas/notas-de-credito-y-debito', 'id']);
    expect(trayLink('CUSTOMER_REFUND', 'id')).toEqual(['/ventas/reembolsos', 'id']);
    expect(trayLink('UNKNOWN', 'id')).toBeNull();
  });

  it('reads its query from the URL, leaving out what is not valid', () => {
    expect(trayQuery({}, 50)).toEqual({
      from: undefined,
      to: undefined,
      kind: [],
      bankAccountId: undefined,
      status: [],
      sort: '-date',
      page: 1,
      size: 50
    });
    const query = trayQuery(
      {
        desde: '2026-01-01',
        hasta: '31/12/2026',
        tipo: 'RECEIPT,NOPE,BANK_MOVEMENT',
        cuenta: 'not-a-uuid',
        estado: 'ANULADO',
        orden: 'date',
        pagina: '3'
      },
      50
    );
    expect(query.from).toBe('2026-01-01');
    expect(query.to).toBeUndefined();
    expect(query.kind).toEqual(['RECEIPT', 'BANK_MOVEMENT']);
    expect(query.bankAccountId).toBeUndefined();
    expect(query.status).toEqual(['ANULADO']);
    expect(query.sort).toBe('date');
    expect(query.page).toBe(3);
  });

  it('keeps a list filter in the known order', () => {
    expect(listFilterOf('B, A,Z', ['A', 'B', 'C'] as const)).toEqual(['A', 'B']);
    expect(listFilterOf(undefined, ['A'] as const)).toEqual([]);
  });
});

describe('the projection (UC-REP-027, BR-TRE-024)', () => {
  it('reads its grain and scenario from the URL', () => {
    expect(grainOf('meses')).toBe('MONTH');
    expect(grainOf('semanas')).toBe('WEEK');
    expect(grainOf(undefined)).toBe('WEEK');
    expect(pctOf('80')).toBe(80);
    expect(pctOf('0')).toBe(0);
    expect(pctOf('200')).toBe(200);
    expect(pctOf('201')).toBe(100);
    expect(pctOf('-5')).toBe(100);
    expect(pctOf('7.5')).toBe(100);
    expect(pctOf(undefined)).toBe(100);
  });
});

describe('a commitment change (UC-TRE-038, BR-TRE-021)', () => {
  const current = { rubro: { id: 'r1' }, description: 'Alquiler', counterparty: null, amount: 100_000, expectedDate: '2026-12-20' };
  const typed = { rubroId: 'r1', description: 'Alquiler', counterparty: null, amount: 100_000, expectedDate: '2026-12-20' };

  it('sends only what changed, with no reason for a description', () => {
    expect(commitmentChanges(current, typed, 'x')).toEqual({});
    expect(commitmentChanges(current, { ...typed, description: 'Renta' }, 'x')).toEqual({ description: 'Renta' });
  });

  it('asks the reason when the amount or the date changes', () => {
    expect(commitmentChanges(current, { ...typed, amount: 120_000 }, 'Ajuste')).toEqual({ amount: 120_000, reason: 'Ajuste' });
    expect(commitmentChanges(current, { ...typed, expectedDate: '2026-12-27' }, 'Atraso')).toEqual({
      expectedDate: '2026-12-27',
      reason: 'Atraso'
    });
  });
});
