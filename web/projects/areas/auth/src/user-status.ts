import type { StatusTone } from '@bba/ui';
import type { UserResponse } from '@bba/api';

/** The tag of a user's status (components.md, tone table: "Activo", "Pendiente", "Invitación vencida", "Inactivo"). */
export interface UserStatusTag {
  readonly key: string;
  readonly tone: StatusTone;
}

/** UC-AUTH-005 step 5: a pending user whose last invitation is past reads "Invitación vencida". */
export function userStatusTag(user: Pick<UserResponse, 'status' | 'invitationExpiresAt'>, now: Date): UserStatusTag {
  switch (user.status) {
    case 'ACTIVE':
      return { key: 'auth.status.ACTIVE', tone: 'success' };
    case 'INACTIVE':
      return { key: 'auth.status.INACTIVE', tone: 'neutral' };
    default:
      return user.invitationExpiresAt && new Date(user.invitationExpiresAt) <= now
        ? { key: 'auth.status.EXPIRED', tone: 'danger' }
        : { key: 'auth.status.PENDING', tone: 'warning' };
  }
}
