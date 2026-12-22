import { ChangeDetectionStrategy, Component, inject, input, output } from '@angular/core';
import type { LogRowResponse } from '@bba/api';
import { SessionStore } from '@bba/core';
import { StatusTagComponent, TableComponent, formatInstant } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { detailText, shortId } from './board-rules';

/**
 * The rows of the association's log (UC-ASO-087, BR-ASO-032) as a table: when, what, about which record, who and the detail, a
 * flagged row marked with a tag in words (a difference, a rejection, an exception, a limit or rate change). The report's alerts and
 * its full log, and the log's own tab, all use it. The event is written with the audit log's label for the same action
 * (`association.board.events.<code>`, the audit area's labels of the association's events, copied because an area never loads another's file); one it does not list shows its raw code.
 */
@Component({
  selector: 'bba-log-table',
  imports: [StatusTagComponent, TableComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-table [label]="label()" [paged]="paged()" [page]="page()" [hasNext]="hasNext()" (pageChange)="pageChange.emit($event)">
      <thead>
        <tr>
          <th scope="col">{{ 'association.board.log.at' | translate }}</th>
          <th scope="col">{{ 'association.board.log.event' | translate }}</th>
          <th scope="col" class="hide-sm">{{ 'association.board.log.subject' | translate }}</th>
          <th scope="col" class="hide-sm">{{ 'association.board.log.actor' | translate }}</th>
          <th scope="col" class="hide-sm">{{ 'association.board.log.detail' | translate }}</th>
          <th scope="col">{{ 'association.board.log.flag' | translate }}</th>
        </tr>
      </thead>
      <tbody>
        @for (row of rows(); track row.id) {
          <tr [attr.data-event]="row.event" [attr.data-flagged]="row.flagged">
            <th scope="row" class="cell-nowrap">{{ instant(row.at) }}</th>
            <td>{{ eventText(row.event) }}</td>
            <td class="hide-sm">
              {{ subjectText(row.subjectType) }}
              @if (row.subjectId) {
                <span class="text-secondary mono">{{ row.subjectNumber ?? short(row.subjectId) }}</span>
              }
            </td>
            <td class="hide-sm">
              @if (row.seat) {
                {{ 'association.requests.seat.' + row.seat | translate }}
              } @else if (row.actorId) {
                <span [class.mono]="!row.actor?.name">{{
                  me() === row.actorId ? ('association.board.log.you' | translate) : (row.actor?.name ?? short(row.actorId))
                }}</span>
              } @else {
                <span class="text-secondary">{{ 'association.board.log.system' | translate }}</span>
              }
            </td>
            <td class="hide-sm mono detail">{{ detail(row) }}</td>
            <td>
              @if (row.flagged) {
                <bba-status-tag data-testid="log-flag" tone="warning" [label]="'association.board.log.flagged' | translate" />
              }
            </td>
          </tr>
        }
      </tbody>
    </bba-table>
  `,
  styles: `
    @use 'breakpoints' as bp;
    .detail {
      overflow-wrap: anywhere;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
    @media print {
      .hide-sm {
        display: table-cell;
      }
    }
  `
})
export class LogTable {
  readonly rows = input.required<readonly LogRowResponse[]>();
  readonly label = input.required<string>();
  readonly paged = input(false);
  readonly page = input(1);
  readonly hasNext = input(false);
  readonly pageChange = output<number>();

  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  protected readonly me = () => this.session.me()?.user.id ?? null;

  protected instant(iso: string): string {
    return formatInstant(iso);
  }
  protected short(id: string): string {
    return shortId(id);
  }
  protected detail(row: LogRowResponse): string {
    return detailText(row.detail);
  }
  protected eventText(event: string): string {
    const key = `association.board.events.${event}`;
    const text = this.translate.instant(key) as string;
    return text === key ? event : text;
  }
  protected subjectText(subject: string): string {
    const key = `association.board.subjects.${subject}`;
    const text = this.translate.instant(key) as string;
    return text === key ? subject : text;
  }
}
