import {
  abcTone,
  belowCostRows,
  breakEven,
  formatPercent,
  isoDay,
  lightTone,
  marginPrice,
  mayPrice,
  netOfVat,
  parsePercent,
  percentText,
  scopeOf,
  sortedTiers,
  targetNet
} from './pricing-rules';

describe('marginPrice', () => {
  it('is ceil(cost × (10 000 + IVA) ÷ (10 000 − margin)), as the server (BR-INV-040)', () => {
    expect(marginPrice(800, 2500, 1200)).toBe(1195);
    expect(marginPrice(800, 0, 1200)).toBe(896);
    expect(marginPrice(800, 2000, 1200)).toBe(1120);
    expect(marginPrice(1, 9999, 1200)).toBe(11200);
  });

  it('has no price without a cost, an IVA rate or a margin in range', () => {
    expect(marginPrice(null, 2000, 1200)).toBeNull();
    expect(marginPrice(0, 2000, 1200)).toBeNull();
    expect(marginPrice(800, null, 1200)).toBeNull();
    expect(marginPrice(800, 2000, null)).toBeNull();
    expect(marginPrice(800, 10000, 1200)).toBeNull();
  });
});

describe('lightTone', () => {
  it('maps the three lights and nothing else', () => {
    expect(lightTone('RED')).toBe('danger');
    expect(lightTone('YELLOW')).toBe('warning');
    expect(lightTone('GREEN')).toBe('success');
    expect(lightTone(null)).toBe('neutral');
  });
});

describe('mayPrice', () => {
  it('needs stock_cost.read besides sale_price.update for a good, not for a service (user decision 2026-12-07)', () => {
    expect(mayPrice('PRODUCTO', true, true)).toBe(true);
    expect(mayPrice('PRODUCTO', true, false)).toBe(false);
    expect(mayPrice('SERVICIO', true, false)).toBe(true);
    expect(mayPrice('SERVICIO', false, true)).toBe(false);
  });
});

describe('parsePercent', () => {
  it('reads a percentage with up to two decimals as basis points', () => {
    expect(parsePercent('7.5')).toBe(750);
    expect(parsePercent('7,5')).toBe(750);
    expect(parsePercent(' 7.50 % ')).toBe(750);
    expect(parsePercent('5')).toBe(500);
    expect(parsePercent('0')).toBe(0);
    expect(parsePercent('4.35')).toBe(435);
    expect(parsePercent('0.01')).toBe(1);
    expect(parsePercent('50')).toBe(5000);
  });

  it('refuses what is not a percentage', () => {
    expect(parsePercent('')).toBeNull();
    expect(parsePercent('abc')).toBeNull();
    expect(parsePercent('7.555')).toBeNull();
    expect(parsePercent('-5')).toBeNull();
    expect(parsePercent('1e2')).toBeNull();
    expect(parsePercent('.5')).toBeNull();
  });
});

describe('percentText and formatPercent', () => {
  it('writes basis points as a percentage without trailing zeros', () => {
    expect(percentText(750)).toBe('7.5');
    expect(percentText(500)).toBe('5');
    expect(percentText(1579)).toBe('15.79');
    expect(percentText(5)).toBe('0.05');
    expect(percentText(0)).toBe('0');
    expect(percentText(-250)).toBe('-2.5');
    expect(formatPercent(2000)).toBe('20 %');
    expect(formatPercent(null)).toBe('—');
  });

  it('round-trips what it writes', () => {
    for (const bp of [0, 1, 99, 435, 750, 1579, 5000]) expect(parsePercent(percentText(bp))).toBe(bp);
  });
});

describe('belowCostRows', () => {
  it('reads the branches of INV_PRICE_BELOW_COST, the costs null when hidden', () => {
    expect(
      belowCostRows({
        branches: [
          { branch: '0101', unitPrice: 1120, averageCost: 1000, netPrice: 950 },
          { branch: '0201', unitPrice: 1120, averageCost: null, netPrice: null }
        ]
      })
    ).toEqual([
      { branch: '0101', unitPrice: 1120, averageCost: 1000, netPrice: 950 },
      { branch: '0201', unitPrice: 1120, averageCost: null, netPrice: null }
    ]);
  });

  it('answers no rows for params of another shape', () => {
    expect(belowCostRows({})).toEqual([]);
    expect(belowCostRows({ branches: 'x' })).toEqual([]);
    expect(belowCostRows({ branches: [null, 3] })).toEqual([]);
  });
});

describe('the history filters', () => {
  it('keeps BASE or an id as the branch scope, nothing else', () => {
    expect(scopeOf('BASE')).toBe('BASE');
    expect(scopeOf('0193a5c2-7d10-7001-8a00-000000000001')).toBe('0193a5c2-7d10-7001-8a00-000000000001');
    expect(scopeOf('otra')).toBeNull();
    expect(scopeOf(undefined)).toBeNull();
  });

  it('keeps only real days', () => {
    expect(isoDay('2026-12-07')).toBe('2026-12-07');
    expect(isoDay('2026-02-30')).toBeNull();
    expect(isoDay('07/12/2026')).toBeNull();
    expect(isoDay(undefined)).toBeNull();
  });

  it('orders a row prices by quantity', () => {
    expect(
      sortedTiers([
        { fromQuantity: 12000, unitPrice: 900 },
        { fromQuantity: 0, unitPrice: 1050 }
      ])
    ).toEqual([
      { fromQuantity: 0, unitPrice: 1050 },
      { fromQuantity: 12000, unitPrice: 900 }
    ]);
  });
});

describe('the break-even sheet and the workbench reports (T-PRICE stage 3)', () => {
  it('nets IVA out of a price as the API does, half up', () => {
    expect(netOfVat(1120, 1200)).toBe(1000);
    expect(netOfVat(1000, 1200)).toBe(893);
  });

  it('gives the units that cover the fixed costs, rounded up, and their sales', () => {
    // 11.20 with IVA is 10.00 net; less 6.00 variable leaves 4.00; 1 000.00 of fixed costs need 250 units.
    expect(breakEven(100000, 600, 1120, 1200)).toEqual({ netPrice: 1000, contribution: 400, units: 250, sales: 280000 });
    expect(breakEven(100001, 600, 1120, 1200)?.units).toBe(251);
  });

  it('has no units when the price does not cover the variable cost, and nothing for a missing input', () => {
    expect(breakEven(100000, 1000, 1120, 1200)).toEqual({ netPrice: 1000, contribution: 0, units: null, sales: null });
    expect(breakEven(null, 600, 1120, 1200)).toBeNull();
    expect(breakEven(100000, 600, 0, 1200)).toBeNull();
  });

  it('gives the net sales a target margin needs on a cost, rounded up (BR-REP-025)', () => {
    expect(targetNet(7000, 3000)).toBe(10000);
    expect(targetNet(7001, 3000)).toBe(10002);
    expect(targetNet(7000, null)).toBeNull();
    expect(targetNet(7000, 10000)).toBeNull();
  });

  it('tones the ABC classes', () => {
    expect(['A', 'B', 'C', 'SIN_COSTO', 'SIN_APORTE', 'PERDIDA'].map(abcTone)).toEqual([
      'success',
      'info',
      'neutral',
      'warning',
      'neutral',
      'danger'
    ]);
  });
});
