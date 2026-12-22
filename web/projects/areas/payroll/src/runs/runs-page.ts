import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import type { PayrollRunItem, PayrollRunResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatCount,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PrepareRunDialog } from './prepare-dialog';
import { RUN_KINDS, RUN_STATUSES, RUN_STATUS_TONE, type RunKind, type RunStatus } from './runs-rules';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: PayrollRunItem[] };

/**
 * "Planillas" (UC-PRL-017, UC-PRL-018; slice 20d; V231's `btPayrollPanel`): the company's payroll runs, newest first, with their period,
 * kind, status, people, gross, deductions and net; the filters by status and kind in the URL (`?estado=&tipo=`). "Preparar planilla" is
 * for who holds `payroll.prepare`; a run opens on its page. A draft whose period was validated again is marked "Por recalcular".
 */
@Component({
  selector: 'bba-payroll-runs-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    SelectComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'payroll.runs.title' | translate" [subtitle]="'payroll.runs.subtitle' | translate">
      <div actions>
        @if (session.can('payroll.prepare')) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="prepare-run"
            [label]="'payroll.runs.prepareAction' | translate"
            [disabled]="dialogLock.running()"
            (clicked)="prepare()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar>
      <bba-select
        data-testid="filter-status"
        [label]="'payroll.runs.filters.status' | translate"
        [control]="statusControl"
        [options]="statusOptions"
        [emptyLabel]="'payroll.runs.filters.all' | translate"
      />
      <bba-select
        data-testid="filter-kind"
        [label]="'payroll.runs.filters.kind' | translate"
        [control]="kindControl"
        [options]="kindOptions"
        [emptyLabel]="'payroll.runs.filters.all' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.runs.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @let items = $any(load()).items;
        @if (items.length === 0) {
          <bba-empty-state icon="payments" [title]="'payroll.runs.emptyTitle' | translate" [body]="'payroll.runs.emptyBody' | translate" />
        } @else {
          <bba-table data-testid="runs" [label]="'payroll.runs.title' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'payroll.runs.columns.number' | translate }}</th>
                <th scope="col">{{ 'payroll.runs.columns.period' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.runs.columns.kind' | translate }}</th>
                <th scope="col">{{ 'payroll.runs.columns.status' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'payroll.runs.columns.employees' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.runs.columns.gross' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.runs.columns.net' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (run of items; track run.id) {
                <tr data-testid="run-row" [attr.data-number]="run.number">
                  <td class="cell-nowrap">
                    <a class="link mono" data-testid="run-link" [routerLink]="['/nomina/planillas', run.id]" [state]="origin.from()">{{
                      run.number
                    }}</a>
                  </td>
                  <td class="cell-nowrap">{{ date(run.periodStart) }} - {{ date(run.periodEnd) }}</td>
                  <td class="hide-sm">
                    {{ 'payroll.runs.kind.' + run.kind | translate }}
                    @if (run.aguinaldoPart && run.aguinaldoPart !== 'FULL') {
                      <span class="text-secondary">({{ 'payroll.runs.aguinaldoPart.' + run.aguinaldoPart | translate }})</span>
                    }
                  </td>
                  <td class="cell-nowrap">
                    <bba-status-tag [tone]="tone(run.status)" [label]="'payroll.runs.status.' + run.status | translate" />
                    @if (run.stale) {
                      <span class="text-secondary" data-testid="run-stale">{{ 'payroll.runs.stale' | translate }}</span>
                    }
                  </td>
                  <td class="num hide-sm">{{ count(run.employeeCount) }}</td>
                  <td class="num">{{ money(run.gross) }}</td>
                  <td class="num">{{ money(run.net) }}</td>
                </tr>
              }
            </tbody>
          </bba-table>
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
export class PayrollRunsPage implements OnInit {
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  private readonly api = inject(PrlApi);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  /** From the press on "Preparar" until the new run's page shows (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly kindControl = new FormControl<string | null>(null);

  protected readonly statusOptions: SelectOption[] = RUN_STATUSES.map((status) => ({
    value: status,
    label: this.translate.instant(`payroll.runs.status.${status}`)
  }));
  protected readonly kindOptions: SelectOption[] = RUN_KINDS.map((kind) => ({
    value: kind,
    label: this.translate.instant(`payroll.runs.kind.${kind}`)
  }));

  ngOnInit(): void {
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((params) => {
      this.statusControl.setValue(params.get('estado'), { emitEvent: false });
      this.kindControl.setValue(params.get('tipo'), { emitEvent: false });
      void this.fetch(params.get('estado'), params.get('tipo'));
    });
    for (const [control, key] of [
      [this.statusControl, 'estado'],
      [this.kindControl, 'tipo']
    ] as const) {
      control.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((value) => {
        void this.router.navigate([], { queryParams: { [key]: value || null }, queryParamsHandling: 'merge' });
      });
    }
  }

  protected reload(): void {
    const params = this.route.snapshot.queryParamMap;
    void this.fetch(params.get('estado'), params.get('tipo'));
  }

  private async fetch(status: string | null, kind: string | null): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listPayrollRuns({
          query: {
            ...(status ? { status: [status as RunStatus] } : {}),
            ...(kind ? { kind: [kind as RunKind] } : {}),
            size: 100
          }
        })
      );
      this.load.set({ state: 'ready', items: answer.items });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async prepare(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const run: PayrollRunResponse | undefined = await firstValueFrom(
        this.dialog.open(PrepareRunDialog, { ...dialogSize('md') }).afterClosed()
      );
      if (!run) return;
      this.toast.success(this.translate.instant('payroll.runs.prepared', { number: run.number }));
      await this.router.navigate(['/nomina/planillas', run.id]);
    });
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

  protected count(value: number): string {
    return formatCount(value);
  }
}
