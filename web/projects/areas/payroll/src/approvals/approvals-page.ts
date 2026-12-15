import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { PayrollRunItem } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { RUN_STATUS_TONE, type RunStatus, type RunStep, STEP_STATUS, barredFrom, stepsOf } from '../runs/runs-rules';

/** One tray: the step, and the runs waiting for the person to take it. */
interface Tray {
  readonly step: RunStep;
  readonly runs: readonly PayrollRunItem[];
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; trays: Tray[] };

/**
 * "Autorizaciones" (T-PRL P1; the register's N-39): the payroll runs waiting for the person, one tray for each step of the run's flow
 * the person's permissions open: to review (`payroll.review`), to authorize (`payroll.approve`), to close (`payroll.close`) and to pay
 * (`payroll.pay`). Each tray reads the runs list filtered on the step's status and leaves out the runs the person's own part in the run
 * bars them from (a hint: the API decides, BR-PRL-030, BR-PRL-040). A row opens the run's page, where the action is. Later slices add
 * their own trays (P3, P4).
 */
@Component({
  selector: 'bba-payroll-approvals-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    BannerComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'payroll.approvals.title' | translate" [subtitle]="'payroll.approvals.subtitle' | translate" />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.approvals.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="fetch()" />
      }
      @default {
        @if (trays().length === 0) {
          <bba-empty-state
            icon="inbox"
            data-testid="approvals-none"
            [title]="'payroll.approvals.noStepsTitle' | translate"
            [body]="'payroll.approvals.noStepsBody' | translate"
          />
        }
        @for (tray of trays(); track tray.step) {
          <section class="tray" [attr.data-testid]="'tray-' + tray.step">
            <h2 class="heading">
              {{ 'payroll.approvals.trays.' + tray.step | translate }}
              <span class="text-secondary" data-testid="tray-count">({{ tray.runs.length }})</span>
            </h2>
            @if (tray.runs.length === 0) {
              <bba-banner tone="info" data-testid="tray-empty">{{ 'payroll.approvals.empty.' + tray.step | translate }}</bba-banner>
            } @else {
              <bba-table [label]="'payroll.approvals.trays.' + tray.step | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.runs.columns.number' | translate }}</th>
                    <th scope="col">{{ 'payroll.runs.columns.period' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.runs.columns.kind' | translate }}</th>
                    <th scope="col">{{ 'payroll.runs.columns.status' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.runs.preparedBy' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.runs.columns.net' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (run of tray.runs; track run.id) {
                    <tr data-testid="approval-row" [attr.data-number]="run.number">
                      <td class="cell-nowrap">
                        <a class="mono" data-testid="approval-link" [routerLink]="['/nomina/planillas', run.id]">{{ run.number }}</a>
                      </td>
                      <td class="cell-nowrap">{{ date(run.periodStart) }} - {{ date(run.periodEnd) }}</td>
                      <td class="hide-sm">{{ 'payroll.runs.kind.' + run.kind | translate }}</td>
                      <td class="cell-nowrap">
                        <bba-status-tag [tone]="tone(run.status)" [label]="'payroll.runs.status.' + run.status | translate" />
                      </td>
                      <td class="hide-sm">{{ run.preparedByName ?? '—' }}</td>
                      <td class="num">{{ money(run.net) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </section>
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
    .tray {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class PayrollApprovalsPage implements OnInit {
  private readonly api = inject(PrlApi);
  private readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly trays = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.trays : [];
  });

  ngOnInit(): void {
    void this.fetch();
  }

  protected async fetch(): Promise<void> {
    this.load.set({ state: 'loading' });
    const userId = this.session.me()?.user?.id;
    try {
      const steps = stepsOf((code) => this.session.can(code));
      const trays = await Promise.all(
        steps.map(async (step): Promise<Tray> => {
          const answer = await firstValueFrom(this.api.listPayrollRuns({ query: { status: [STEP_STATUS[step]], size: 200 } }));
          return { step, runs: answer.items.filter((run) => !barredFrom(step, run, userId)) };
        })
      );
      this.load.set({ state: 'ready', trays });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected tone(status: string) {
    return RUN_STATUS_TONE[status as RunStatus];
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }
}
