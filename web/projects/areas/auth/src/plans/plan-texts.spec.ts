import { describe, expect, it } from 'vitest';
import { barText, permissionParts, subjectText, tierText } from './plan-texts';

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

  it('names a permission by its action and resource, or not at all', () => {
    expect(permissionParts('supplier.review')).toEqual({ action: 'auth.actions.review', resource: 'auth.resources.supplier' });
    expect(permissionParts('purchase_order.approve_unlimited')).toEqual({
      action: 'auth.actions.approve_unlimited',
      resource: 'auth.resources.purchase_order'
    });
    expect(permissionParts('budget.approve')).toEqual({ action: 'auth.actions.approve', resource: 'auth.resources.budget' });
    expect(permissionParts('widget.approve')).toBeNull();
    expect(permissionParts('odd')).toBeNull();
  });

  it('keeps an unknown subject type or bar as its code', () => {
    expect(subjectText('SUPPLIER').key).toBe('auth.plans.subject.SUPPLIER');
    expect(subjectText('PERIOD_REOPEN').key).toBe('auth.plans.subject.PERIOD_REOPEN');
    expect(subjectText('FIXED_ASSET_MOVEMENT').key).toBe('auth.plans.subject.FIXED_ASSET_MOVEMENT');
    expect(subjectText('CUSTOMER_NOTE').key).toBe('auth.plans.subject.CUSTOMER_NOTE');
    expect(subjectText('BUDGET').key).toBe('auth.plans.subject.BUDGET');
    expect(subjectText('BUDGET_SEGMENT').key).toBe('auth.plans.subject.BUDGET_SEGMENT');
    expect(subjectText('PAYROLL_FILE_CHANGE').key).toBe('auth.plans.subject.PAYROLL_FILE_CHANGE');
    expect(subjectText('STORE_CREDIT_MATRIX').key).toBe('auth.plans.subject.STORE_CREDIT_MATRIX');
    expect(subjectText('ASOC_CREDIT').key).toBe('auth.plans.subject.ASOC_CREDIT');
    expect(subjectText('ASOC_RELEASE').key).toBe('auth.plans.subject.ASOC_RELEASE');
    expect(subjectText('ASOC_LOT_CANCEL').key).toBe('auth.plans.subject.ASOC_LOT_CANCEL');
    expect(subjectText('NEW_SUBJECT').key).toBe('NEW_SUBJECT');
    expect(barText('VALIDATOR_NOT_APPROVE').key).toBe('auth.plans.bar.VALIDATOR_NOT_APPROVE');
    expect(barText('NEW_BAR').key).toBe('NEW_BAR');
  });
});
