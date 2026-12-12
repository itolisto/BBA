import { isLive, statusTone } from './year-close-rules';

describe('year close rules', () => {
  it('tones each state', () => {
    expect(statusTone('CONTABILIZADO')).toBe('success');
    expect(statusTone('PENDIENTE')).toBe('warning');
    expect(statusTone('RECHAZADO')).toBe('neutral');
    expect(statusTone('ANULADO')).toBe('neutral');
  });

  it('holds the year only while pending or posted', () => {
    expect(isLive('PENDIENTE')).toBe(true);
    expect(isLive('CONTABILIZADO')).toBe(true);
    expect(isLive('RECHAZADO')).toBe(false);
    expect(isLive('ANULADO')).toBe(false);
  });
});
