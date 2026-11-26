import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { CashSessionView } from './cash-session-view';

/**
 * A cash session's page (UC-POS-002, `/ventas/caja/{id}`), for `cash.read` (every session) or `cash.operate` (one's own: another
 * person's answers 404, shown as not found with a link to "Caja"). Reached from "Sesiones de caja", "Caja", the counter's header, a
 * sale's or receipt's page and the session's entries.
 */
@Component({
  selector: 'bba-cash-session-page',
  imports: [CashSessionView],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<bba-cash-session-view mode="page" [sessionId]="id()" />`
})
export class CashSessionPage {
  readonly id = input.required<string>();
}
