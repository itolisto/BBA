import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { type ApiError, toApiError } from '@bba/core';
import { EventFormatter } from '@bba/widgets';
import {
  ButtonComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  TableComponent,
  formatInstant
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BenefitApi } from '../benefits/benefits-api';
import type { PayrollEventItem } from '../benefits/benefits-models';
import { EVENT_ENTITIES } from './reports-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready' };

/**
 * "Bitácora de eventos" (UC-PRL-066, T-PRL P4): payroll's audit events, newest first, by date range and entity type, read by cursor
 * ("Cargar más"). It lists what happened (who, what, on which record); the audit log of the Auditoría area is the full trail.
 */
@Component({
  selector: 'bba-events-report',
  imports: [
    ButtonComponent,
    DateInputComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FiltersBarComponent,
    SelectComponent,
    SpinnerComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-filters-bar>
      <bba-date-input
        data-testid="events-from"
        name="dateFrom"
        [label]="'payroll.reports.events.from' | translate"
        [control]="fromControl"
      />
      <bba-date-input data-testid="events-to" name="dateTo" [label]="'payroll.reports.events.to' | translate" [control]="toControl" />
      <bba-select
        data-testid="events-entity"
        [label]="'payroll.reports.events.entity' | translate"
        [control]="entityControl"
        [options]="entityOptions"
        [emptyLabel]="'payroll.reports.events.anyEntity' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.reports.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="fetch(true)" />
      }
      @default {
        @if (items().length === 0) {
          <bba-empty-state
            icon="history"
            [title]="'payroll.reports.emptyTitle' | translate"
            [body]="'payroll.reports.events.emptyBody' | translate"
          />
        } @else {
          <bba-table data-testid="events-report" [label]="'payroll.reports.kind.EVENTS' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'payroll.reports.events.when' | translate }}</th>
                <th scope="col">{{ 'payroll.reports.events.action' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.reports.events.record' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.reports.events.actor' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (event of items(); track event.id) {
                <tr data-testid="event-row" [attr.data-action]="event.action" [attr.data-entity]="event.entityType">
                  <td class="cell-nowrap">{{ instant(event.occurredAt) }}</td>
                  <td data-testid="event-action">{{ actionLabel(event.action) }}</td>
                  <td class="hide-sm">{{ record(event) }}</td>
                  <td class="hide-sm">{{ event.actor.name ?? '—' }}</td>
                </tr>
              }
            </tbody>
          </bba-table>
          @if (next()) {
            <div>
              <bba-button
                variant="outlined"
                data-testid="events-more"
                [label]="'payroll.reports.events.more' | translate"
                [loading]="loadingMore()"
                (clicked)="fetch(false)"
              />
            </div>
          }
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class EventsReportComponent implements OnInit {
  private readonly api = inject(BenefitApi);
  private readonly translate = inject(TranslateService);
  private readonly events = inject(EventFormatter);
  private readonly destroy = inject(DestroyRef);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly items = signal<PayrollEventItem[]>([]);
  protected readonly next = signal<string | null>(null);
  protected readonly loadingMore = signal(false);
  protected readonly fromControl = new FormControl('', { nonNullable: true });
  protected readonly toControl = new FormControl('', { nonNullable: true });
  protected readonly entityControl = new FormControl<string | null>(null);
  protected readonly entityOptions: SelectOption[] = EVENT_ENTITIES.map((value) => ({
    value,
    label: this.translate.instant(`payroll.reports.events.entities.${value}`) as string
  }));

  ngOnInit(): void {
    for (const control of [this.fromControl, this.toControl, this.entityControl]) {
      control.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.fetch(true));
    }
    void this.fetch(true);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  /** The record an event is about: the employee's code the API puts in the summary, else the entity type. */
  /** The action's Spanish name from the widgets catalogue (UX-6); a code the catalogue lacks is shown as stored. */
  protected actionLabel(action: string): string {
    return this.events.label(action).text;
  }

  protected record(event: PayrollEventItem): string {
    const code = event.summary['employeeCode'] ?? event.summary['code'] ?? event.summary['number'];
    return typeof code === 'string' ? code : event.entityType;
  }

  protected async fetch(fresh: boolean): Promise<void> {
    const iso = /^\d{4}-\d{2}-\d{2}$/;
    const from = this.fromControl.value;
    const to = this.toControl.value;
    if ((from && !iso.test(from)) || (to && !iso.test(to))) return;
    if (fresh) {
      this.load.set({ state: 'loading' });
      this.next.set(null);
    } else {
      this.loadingMore.set(true);
    }
    try {
      const entity = this.entityControl.value;
      const answer = await firstValueFrom(
        this.api.events({
          ...(from ? { dateFrom: from } : {}),
          ...(to ? { dateTo: to } : {}),
          ...(entity ? { entityType: [entity] } : {}),
          cursor: fresh ? null : this.next(),
          size: 50
        })
      );
      this.items.set(fresh ? answer.items : [...this.items(), ...answer.items]);
      this.next.set(answer.page.nextCursor ?? null);
      this.load.set({ state: 'ready' });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    } finally {
      this.loadingMore.set(false);
    }
  }
}
