import { userStatusTag } from './user-status';

describe('userStatusTag', () => {
  const now = new Date('2026-11-20T12:00:00Z');

  it('names the three statuses', () => {
    expect(userStatusTag({ status: 'ACTIVE', invitationExpiresAt: undefined }, now).key).toBe('auth.status.ACTIVE');
    expect(userStatusTag({ status: 'INACTIVE', invitationExpiresAt: undefined }, now).tone).toBe('neutral');
    expect(userStatusTag({ status: 'PENDING', invitationExpiresAt: '2026-11-21T12:00:00Z' }, now)).toEqual({
      key: 'auth.status.PENDING',
      tone: 'warning'
    });
  });

  it('says a pending invitation expired once its time is past', () => {
    expect(userStatusTag({ status: 'PENDING', invitationExpiresAt: '2026-11-20T11:59:59Z' }, now).key).toBe('auth.status.EXPIRED');
  });
});
