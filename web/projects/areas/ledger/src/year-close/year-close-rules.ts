import type { YearCloseResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';

/** The tone of a closing's state (the table of components.md): posted success, pending warning, rejected and voided neutral. */
export function statusTone(status: YearCloseResponse['status']): StatusTone {
  switch (status) {
    case 'CONTABILIZADO':
      return 'success';
    case 'PENDIENTE':
      return 'warning';
    default:
      return 'neutral';
  }
}

/** Whether a closing is live (it holds the year: a new request is refused, BR-JRN-020). */
export function isLive(status: YearCloseResponse['status']): boolean {
  return status === 'PENDIENTE' || status === 'CONTABILIZADO';
}
