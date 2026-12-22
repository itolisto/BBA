import { ChangeDetectionStrategy, Component, inject, input, output } from '@angular/core';
import type { LogRowResponse } from '@bba/api';
import { RouterLink } from '@angular/router';
import { OriginNav, SessionStore } from '@bba/core';
import { InfoTipComponent, StatusTagComponent, TableComponent, formatInstant } from '@bba/ui';
import { EventFormatter } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { detailText, shortId, subjectRoute } from './board-rules';

/**
 * The rows of the association's log (UC-ASO-087, BR-ASO-032) as a table: when, what, about which record, who and the detail, a
 * flagged row marked with a tag in words (a difference, a rejection, an exception, a limit or rate change). The report's alerts and
 * its full log, and the log's own tab, all use it. The event and its detail are written by the shared event formatter of `widgets`
 * (UX-6): the action's Spanish name, each field's name and value as a person reads it, never a code, an id or an amount in cents.
 * Who did it is "Usted", the seat or "Sistema" until the response carries the person's name (UC-ASO-087 revision UX-6, Wave C).
 */
@Component({
  selector: 'bba-log-table',
  imports: [InfoTipComponent, RouterLink, StatusTagComponent, TableComponent, TranslatePipe],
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
          <th scope="col">
            {{ 'association.board.log.flag' | translate }}
            <bba-info-tip text="association.board.log.flagTip" [topic]="'association.board.log.flag' | translate" />
          </th>
        </tr>
      </thead>
      <tbody>
        @for (row of rows(); track row.id) {
          <tr [attr.data-event]="row.event" [attr.data-flagged]="row.flagged">
            <th scope="row" class="cell-nowrap">{{ instant(row.at) }}</th>
            <td>{{ eventText(row.event) }}</td>
            <td class="hide-sm">
              @if (subjectLink(row); as link) {
                <a class="link" data-testid="log-subject" [routerLink]="link" [state]="origin.from()">{{ subjectText(row.subjectType) }}</a>
              } @else {
                {{ subjectText(row.subjectType) }}
              }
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
            <td class="hide-sm detail">{{ detail(row) }}</td>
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
  private readonly events = inject(EventFormatter);
  protected readonly origin = inject(OriginNav);
  protected readonly me = () => this.session.me()?.user.id ?? null;

  protected instant(iso: string): string {
    return formatInstant(iso);
  }
  protected short(id: string): string {
    return shortId(id);
  }
  protected detail(row: LogRowResponse): string {
    return detailText(this.events.describe({ action: row.event, payload: row.detail }).rows);
  }
  protected eventText(event: string): string {
    return this.events.label(event).text;
  }
  protected subjectLink(row: LogRowResponse): string[] | null {
    return subjectRoute(row.subjectType, row.subjectId);
  }
  protected subjectText(subject: string): string {
    const key = `association.board.subjects.${subject}`;
    const text = this.translate.instant(key) as string;
    return text === key ? subject : text;
  }
}
