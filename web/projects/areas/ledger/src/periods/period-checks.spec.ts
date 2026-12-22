import { sortChecks, canDecide, checkLink, checkStateKey, checkTone, isKnownCheck, lastOpenDay, reopenLastDay } from './period-checks';

describe('the close checks on screen (UC-PER-006)', () => {
  it('says each state in words and tones', () => {
    expect([checkTone({ passed: true, severity: 'BLOCKING' }), checkStateKey({ passed: true, severity: 'BLOCKING' })]).toEqual([
      'success',
      'ledger.periods.checks.passed'
    ]);
    expect([checkTone({ passed: false, severity: 'BLOCKING' }), checkStateKey({ passed: false, severity: 'BLOCKING' })]).toEqual([
      'warning',
      'ledger.periods.checks.pending'
    ]);
    expect([checkTone({ passed: false, severity: 'WARNING' }), checkStateKey({ passed: false, severity: 'WARNING' })]).toEqual([
      'info',
      'ledger.periods.checks.warning'
    ]);
  });

  it('links each known check to its list and an unknown one to none', () => {
    expect(checkLink('POS_CLOSES_IN_REVIEW')).toEqual({ route: '/ventas/caja/sesiones', query: { estado: 'EN_REVISION' } });
    expect(checkLink('TRE_RECONCILIATIONS_OPEN')).toEqual({ route: '/tesoreria/conciliacion', query: { estado: 'ABIERTO' } });
    expect(checkLink('PUR_INVOICES_WAITING')).toEqual({ route: '/compras/facturas', query: { estado: 'PENDIENTE_AUTORIZACION' } });
    expect(checkLink('AST_DEPRECIATION_MISSING')).toEqual({ route: '/activos-fijos/depreciacion', query: {} });
    expect(checkLink('PRL_PERIODS_UNPAID')).toEqual({ route: '/nomina/planillas', query: {} });
    expect(checkLink('ASO_MOVEMENTS_UNPOSTED')).toEqual({ route: '/asociacion/integracion-contable', query: {} });
    expect(checkLink('DEPOSITS_IN_TRANSIT')).toBeNull();
    expect([isKnownCheck('AST_DEPRECIATION_MISSING'), isKnownCheck('ASO_MOVEMENTS_UNPOSTED'), isKnownCheck('DEPOSITS_IN_TRANSIT')]).toEqual(
      [true, true, false]
    );
  });
});

describe('the reopening on screen (UC-PER-004, UC-PER-005)', () => {
  it('shows the last open day, the day before the limit, in Guatemala', () => {
    // The start of 15/12/2026 in Guatemala (UTC-6): open through the 14th.
    expect(lastOpenDay('2026-12-15T06:00:00Z')).toBe('2026-12-14');
  });

  it('counts the 7 days from the approval’s day, across a month', () => {
    expect(reopenLastDay('2026-12-08')).toBe('2026-12-14');
    expect(reopenLastDay('2026-12-28')).toBe('2027-01-03');
  });

  it('offers the decision only to another person', () => {
    const pending = {
      pendingReopen: { id: 'r', reason: 'x', requestedAt: '', requestedBy: 'u1', requester: { id: 'u1', name: 'Ana' }, version: 0 }
    };
    expect([canDecide(pending, 'u2'), canDecide(pending, 'u1'), canDecide({ pendingReopen: null }, 'u2')]).toEqual([true, false, false]);
  });
});

describe('the order of the checks in the close dialog', () => {
  it('lists the blocking pending ones first, then the warnings, then the correct ones', () => {
    const sorted = sortChecks([
      { code: 'a', passed: true, severity: 'BLOCKING' },
      { code: 'b', passed: false, severity: 'WARNING' },
      { code: 'c', passed: false, severity: 'BLOCKING' }
    ]);
    expect(sorted.map((item) => item.code)).toEqual(['c', 'b', 'a']);
  });
});
