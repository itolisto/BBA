import { describe, expect, it } from 'vitest';
import { barText, moduleText, subjectNote, subjectText, tierText, unnamedStepText } from './plan-texts';

describe('plan texts (UC-APR-001)', () => {
  it('names one unbounded tier "any amount"', () => {
    expect(tierText([null], 0)).toEqual({ key: 'auth.plans.tier.any', params: {} });
  });

  it('names the purchase order tiers from their inclusive bounds', () => {
    const bounds = [500000, 2500000, null];
    expect(tierText(bounds, 0)).toEqual({ key: 'auth.plans.tier.upTo', params: { to: 'Q 5,000.00' } });
    expect(tierText(bounds, 1)).toEqual({ key: 'auth.plans.tier.between', params: { from: 'Q 5,000.01', to: 'Q 25,000.00' } });
    expect(tierText(bounds, 2)).toEqual({ key: 'auth.plans.tier.above', params: { from: 'Q 25,000.00' } });
  });

  it('gives a plan a short title and, where it helps, a sentence under it', () => {
    expect(subjectText('SUPPLIER').key).toBe('auth.plans.subject.SUPPLIER.title');
    expect(subjectNote('SUPPLIER')?.key).toBe('auth.plans.subject.SUPPLIER.note');
    expect(subjectNote('STOCK_ADJUSTMENT')).toBeNull();
  });

  it('names a module heading, or keeps the raw code of one it does not know', () => {
    expect(moduleText('inventory').key).toBe('auth.plans.module.inventory');
    expect(moduleText('newmodule').key).toBe('newmodule');
  });

  it('says who decides a step that names no permission (AUTH-03)', () => {
    expect(unnamedStepText('ASOC_RELEASE').key).toBe('auth.plans.unnamedStep.ASOC_RELEASE');
    expect(unnamedStepText('BUDGET').key).toBe('auth.plans.unnamedStep.default');
  });

  it('keeps an unknown subject type or bar as its code', () => {
    expect(subjectText('SUPPLIER').key).toBe('auth.plans.subject.SUPPLIER.title');
    expect(subjectText('PERIOD_REOPEN').key).toBe('auth.plans.subject.PERIOD_REOPEN.title');
    expect(subjectText('FIXED_ASSET_MOVEMENT').key).toBe('auth.plans.subject.FIXED_ASSET_MOVEMENT.title');
    expect(subjectText('CUSTOMER_NOTE').key).toBe('auth.plans.subject.CUSTOMER_NOTE.title');
    expect(subjectText('BUDGET').key).toBe('auth.plans.subject.BUDGET.title');
    expect(subjectText('BUDGET_SEGMENT').key).toBe('auth.plans.subject.BUDGET_SEGMENT.title');
    expect(subjectText('PAYROLL_FILE_CHANGE').key).toBe('auth.plans.subject.PAYROLL_FILE_CHANGE.title');
    expect(subjectText('STORE_CREDIT_MATRIX').key).toBe('auth.plans.subject.STORE_CREDIT_MATRIX.title');
    expect(subjectText('ASOC_CREDIT').key).toBe('auth.plans.subject.ASOC_CREDIT.title');
    expect(subjectText('ASOC_RELEASE').key).toBe('auth.plans.subject.ASOC_RELEASE.title');
    expect(subjectText('ASOC_LOT_CANCEL').key).toBe('auth.plans.subject.ASOC_LOT_CANCEL.title');
    expect(subjectText('NEW_SUBJECT').key).toBe('NEW_SUBJECT');
    expect(barText('VALIDATOR_NOT_APPROVE').key).toBe('auth.plans.bar.VALIDATOR_NOT_APPROVE');
    expect(barText('NEW_BAR').key).toBe('NEW_BAR');
  });
});
