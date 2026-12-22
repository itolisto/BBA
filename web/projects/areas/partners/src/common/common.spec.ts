import { ActionLock } from '@bba/core';
import { allPages } from './all-pages';
import { partnerFieldErrorKey } from './field-errors';
import { runFromTrigger } from './run-from-trigger';
import { clearedMarks, withMarksAgain } from './verification-marks';
import { CUSTOMER_MARK_RULES } from '../customers/customer-rules';
import { SUPPLIER_MARK_RULES, sensitiveChange } from '../suppliers/supplier-rules';

describe('partners common', () => {
  describe('runFromTrigger (GEN-10)', () => {
    it('refuses a second press and gives the trigger its focus back once unlocked', async () => {
      vi.useFakeTimers();
      const trigger = document.body.appendChild(document.createElement('button'));
      trigger.focus();
      const lock = new ActionLock();
      let finish: () => void = () => undefined;
      const work = vi.fn(() => new Promise<void>((resolve) => (finish = resolve)));

      const first = runFromTrigger(lock, work);
      await runFromTrigger(lock, work);
      expect(work).toHaveBeenCalledTimes(1);
      expect(lock.running()).toBe(true);

      // What disabling the focused trigger does to the focus.
      trigger.blur();
      finish();
      await first;
      vi.runAllTimers();
      expect(lock.running()).toBe(false);
      expect(document.activeElement).toBe(trigger);
      trigger.remove();
      vi.useRealTimers();
    });
  });

  describe('verification marks (BR-SUP-009, BR-CLI-011)', () => {
    const stored = { fiscalVerified: true, bankVerified: true, legalName: 'A', nit: '1234567' };

    it('clears the fiscal mark on a change of the legal name or the NIT, and the bank mark on a change of the bank details', () => {
      expect(clearedMarks(CUSTOMER_MARK_RULES, { legalName: 'B' }, stored)).toEqual(['fiscalVerified']);
      expect(clearedMarks(CUSTOMER_MARK_RULES, { nit: '7654321' }, stored)).toEqual(['fiscalVerified']);
      expect(clearedMarks(CUSTOMER_MARK_RULES, { phone: '2222-0000' }, stored)).toEqual([]);
      expect(clearedMarks(SUPPLIER_MARK_RULES, { legalName: 'B', bankAccountNumber: '1' }, stored)).toEqual([
        'fiscalVerified',
        'bankVerified'
      ]);
      expect(clearedMarks(SUPPLIER_MARK_RULES, { vatRegime: 'EXENTO' }, stored)).toEqual(['fiscalVerified']);
      // A mark that is off has nothing to clear.
      expect(clearedMarks(CUSTOMER_MARK_RULES, { legalName: 'B' }, { ...stored, fiscalVerified: false })).toEqual([]);
    });

    it('sends a cleared mark the form holds on as marked again, a sensitive change; off it is left as the diff says', () => {
      const again = withMarksAgain(CUSTOMER_MARK_RULES, { legalName: 'B' }, stored, { legalName: 'B', fiscalVerified: true });
      expect(again).toEqual({ legalName: 'B', fiscalVerified: true });
      expect(sensitiveChange(again)).toBe(true);
      const off = withMarksAgain(CUSTOMER_MARK_RULES, { legalName: 'B', fiscalVerified: false }, stored, { fiscalVerified: false });
      expect(off).toEqual({ legalName: 'B', fiscalVerified: false });
      expect(sensitiveChange({ legalName: 'B', fiscalVerified: false })).toBe(false);
      // Nothing the mark verified changed: the unchanged mark is not sent.
      expect(withMarksAgain(CUSTOMER_MARK_RULES, { phone: '1' }, stored, { fiscalVerified: true })).toEqual({ phone: '1' });
    });
  });

  it('reads every page of a list until one has no next', async () => {
    const pages = [
      { items: [1, 2], page: { hasNext: true } },
      { items: [3, 4], page: { hasNext: true } },
      { items: [5], page: { hasNext: false } }
    ];
    const asked: number[] = [];
    const items = await allPages((page) => {
      asked.push(page);
      return Promise.resolve(pages[page - 1]);
    });
    expect(items).toEqual([1, 2, 3, 4, 5]);
    expect(asked).toEqual([1, 2, 3]);
    expect(await allPages(() => Promise.resolve({ items: [], page: { hasNext: false } }))).toEqual([]);
  });

  it("names a NIT already used with the partner's own text, any other field error generically", () => {
    expect(partnerFieldErrorKey('partners.dialog.nitTaken', 'nit', 'NOT_UNIQUE')).toBe('partners.dialog.nitTaken');
    expect(partnerFieldErrorKey('partners.dialog.nitTaken', 'nit', 'INVALID_FORMAT')).toBe('core.fieldErrors.INVALID_FORMAT');
    expect(partnerFieldErrorKey('partners.dialog.nitTaken', 'legalName', 'NOT_UNIQUE')).toBe('core.fieldErrors.NOT_UNIQUE');
  });
});
