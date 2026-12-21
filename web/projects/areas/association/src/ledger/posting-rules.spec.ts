import type { AssociationPostingLine } from '@bba/api';
import {
  accountReasonKey,
  editableLines,
  fieldOf,
  kindOf,
  postingBody,
  recentMonths,
  sideTotal,
  stateOf,
  viewOf,
  voidStateOf
} from './posting-rules';

const line = (role: AssociationPostingLine['role'], side: 'DEBIT' | 'CREDIT', amount: number, fixed = false): AssociationPostingLine => ({
  role,
  side,
  amount,
  fixed
});

const PAYMENT = [line('CAPITAL', 'CREDIT', 90000, true), line('INTEREST', 'CREDIT', 10000), line('COUNTERPART', 'DEBIT', 100000)];

describe('the queue of the ledger integration (UC-ASO-080)', () => {
  it('reads the tab and the kind from the address', () => {
    expect([viewOf(undefined), viewOf('contabilizadas'), viewOf('x')]).toEqual(['pendientes', 'contabilizadas', 'pendientes']);
    expect([stateOf('pendientes'), stateOf('contabilizadas')]).toEqual(['UNPOSTED', 'POSTED']);
    expect([kindOf('LOT'), kindOf('lot'), kindOf(null)]).toEqual(['LOT', null, null]);
  });

  it('lists the last months, newest first, across a year', () => {
    expect(recentMonths('2026-02', 4)).toEqual(['2026-02', '2026-01', '2025-12', '2025-11']);
  });
});

describe('the accounts a poster chooses (UC-ASO-081)', () => {
  it('leaves a capital line out: it is fixed', () => {
    expect(fieldOf(PAYMENT[0])).toBeNull();
    expect(editableLines(PAYMENT).map((item) => item.field)).toEqual(['interestAccountId', 'counterpartAccountId']);
  });

  it('sends accounts only, and only for the lines the movement has', () => {
    const body = postingBody(PAYMENT, {
      interestAccountId: 'i',
      counterpartAccountId: 'c',
      ordinaryAccountId: 'not a line of a payment'
    });
    expect(body).toEqual({ interestAccountId: 'i', counterpartAccountId: 'c' });
  });

  it('leaves an empty choice out', () => {
    expect(postingBody(PAYMENT, { interestAccountId: null, counterpartAccountId: 'c' })).toEqual({ counterpartAccountId: 'c' });
  });

  it('keeps one field for a lot with several capital lines', () => {
    const lot = [line('CAPITAL', 'CREDIT', 5, true), line('CAPITAL', 'CREDIT', 6, true), line('COUNTERPART', 'DEBIT', 11)];
    expect(editableLines(lot)).toHaveLength(1);
  });

  it('sums each side of a proposal', () => {
    expect([sideTotal(PAYMENT, 'DEBIT'), sideTotal(PAYMENT, 'CREDIT')]).toEqual([100000, 100000]);
  });
});

describe('who may void a posting (UC-ASO-082, BR-APR-007)', () => {
  it('bars the poster and offers it to another person', () => {
    expect(voidStateOf({ state: 'POSTED', postedBy: 'a' }, 'a')).toBe('AUTHOR');
    expect(voidStateOf({ state: 'POSTED', postedBy: 'a' }, 'b')).toBe('OK');
    expect(voidStateOf({ state: 'UNPOSTED', postedBy: null }, 'b')).toBe('NONE');
  });
});

describe('why an account is refused (BR-ASO-029)', () => {
  it('names the reason of a not-allowed account and leaves other errors to the generic text', () => {
    expect(accountReasonKey({ code: 'NOT_ALLOWED_VALUE', params: { reason: 'BANK_ACCOUNT' } })).toBe(
      'association.ledger.post.accountReason.BANK_ACCOUNT'
    );
    expect(accountReasonKey({ code: 'NOT_ALLOWED_VALUE', params: { reason: 'OTHER' } })).toBeNull();
    expect(accountReasonKey({ code: 'REQUIRED', params: {} })).toBeNull();
  });
});
