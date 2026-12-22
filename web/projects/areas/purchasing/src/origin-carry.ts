import type { NavigationExtras } from '@angular/router';
import { ORIGIN_STATE_KEY, type PageOrigin } from '@bba/core';

/**
 * The navigation extras that hand a form's origin on to the record it has just saved (UX-2): the new record's "Volver" then goes
 * where the form was started from (the list with its filters, the advance, the invoice), not to a fixed list.
 */
export function carryOrigin(origin: PageOrigin): NavigationExtras {
  return { state: { [ORIGIN_STATE_KEY]: { url: origin.url, label: origin.label } } };
}
