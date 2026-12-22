import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BudgetVersionResponse } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { type ApiError, toApiError, OriginNav } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  formatInstant,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MONTHS, yearChoices, yearOf } from './budget-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; version: BudgetVersionResponse | null };

const MONTH_NUMBERS = Array.from({ length: MONTHS }, (_, index) => index + 1);

/**
 * "Mantenimiento" (UC-REP-033's read of the version in force; V270 N-25): the year's version in force cell by cell, the annual amount
 * and the twelve months, with the version's origin: the segment it was merged from, which its reason names (BR-REP-030), and the
 * version it replaced. It changes nothing: a change is a segment ("Ampliaciones o disminuciones") or a whole version
 * ("Presupuestos"). A business line narrows the grid.
 */
@Component({
  selector: 'bba-budget-maintenance-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    FiltersBarComponent,
    SelectComponent,
    ButtonComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'reporting.maintenance.title' | translate" [subtitle]="'reporting.maintenance.subtitle' | translate">
      <div actions class="header-actions">
        <bba-button
          variant="outlined"
          icon="swap_horiz"
          data-testid="open-revisions"
          [label]="'reporting.maintenance.revisions' | translate"
          (clicked)="openRevisions()"
        />
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="lineControl.value !== null" (clear)="lineControl.setValue(null)">
      <bba-select
        class="year"
        data-testid="year"
        [label]="'reporting.budgets.year' | translate"
        [control]="yearControl"
        [options]="years"
      />
      <bba-select
        class="line"
        data-testid="line-filter"
        [label]="'reporting.budgetPage.businessLine' | translate"
        [control]="lineControl"
        [options]="lineOptions()"
        [emptyLabel]="'reporting.maintenance.allLines' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'reporting.maintenance.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (version(); as v) {
          <dl class="summary" data-testid="maintenance-summary">
            <div>
              <dt>{{ 'reporting.budgets.inForce' | translate }}</dt>
              <dd data-testid="in-force">
                <a class="link" [state]="origin.from()" [routerLink]="['/reportes/presupuestos', v.id]">{{
                  'reporting.budgets.versionNumber' | translate: { number: v.number }
                }}</a>
              </dd>
            </div>
            @if (v.reason) {
              <div>
                <dt>{{ 'reporting.budgets.reason' | translate }}</dt>
                <dd data-testid="in-force-reason">{{ v.reason }}</dd>
              </div>
            }
            @if (v.approvedAt) {
              <div>
                <dt>{{ 'reporting.budgetPage.approvedAt' | translate }}</dt>
                <dd>{{ instant(v.approvedAt) }}</dd>
              </div>
            }
          </dl>
          @if (cells().length === 0) {
            <bba-empty-state variant="filtered" (clearFilters)="lineControl.setValue(null)" />
          } @else {
            <div class="table-wrap">
              <table class="data-table grid" data-testid="maintenance-cells">
                <caption class="sr-only">
                  {{
                    'reporting.maintenance.tableLabel' | translate: { year: v.year, number: v.number }
                  }}
                </caption>
                <thead>
                  <tr>
                    <th scope="col" class="col-account">{{ 'reporting.common.account' | translate }}</th>
                    <th scope="col" class="col-dim">{{ 'reporting.budgetPage.costCenter' | translate }}</th>
                    <th scope="col" class="col-dim">{{ 'reporting.budgetPage.businessLine' | translate }}</th>
                    <th scope="col" class="num">{{ 'reporting.budgetPage.annual' | translate }}</th>
                    @for (month of months; track month) {
                      <th scope="col" class="num">{{ 'reporting.monthShort.' + month | translate }}</th>
                    }
                  </tr>
                </thead>
                <tbody>
                  @for (line of cells(); track line.id) {
                    <tr
                      data-testid="maintenance-cell"
                      [attr.data-account]="line.account.code"
                      [attr.data-cost-center]="line.costCenter?.code ?? ''"
                      [attr.data-business-line]="line.businessLine?.code ?? ''"
                    >
                      <th scope="row" class="account">
                        <span class="mono">{{ line.account.code }}</span> {{ line.account.name }}
                      </th>
                      <td class="dim">
                        {{
                          line.costCenter
                            ? line.costCenter.code + ' · ' + line.costCenter.name
                            : ('reporting.budgetPage.unassigned' | translate)
                        }}
                      </td>
                      <td class="dim">
                        {{
                          line.businessLine
                            ? line.businessLine.code + ' · ' + line.businessLine.name
                            : ('reporting.budgetPage.unassigned' | translate)
                        }}
                      </td>
                      <td class="num amount" data-testid="cell-annual">{{ money(line.annual) }}</td>
                      @for (month of months; track month) {
                        <td class="num amount" [attr.data-month]="month">{{ money(line.months[month - 1]) }}</td>
                      }
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
        } @else {
          <bba-empty-state
            icon="savings"
            [title]="'reporting.maintenance.noneTitle' | translate: { year: yearControl.value }"
            [body]="'reporting.maintenance.noneBody' | translate"
          />
        }
      }
    }
  `,
  styleUrl: './budget-maintenance-page.scss'
})
export class BudgetMaintenancePage implements OnInit {
  protected readonly origin = inject(OriginNav);
  readonly anio = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);

  private readonly today = todayInGuatemala();
  protected readonly months = MONTH_NUMBERS;
  protected readonly load = signal<Load>({ state: 'loading' });
  private generation = 0;

  protected readonly years: SelectOption[] = yearChoices(this.today).map((year) => ({ value: String(year), label: String(year) }));
  protected readonly yearControl = new FormControl<string | null>(null);
  protected readonly lineControl = new FormControl<string | null>(null);
  private readonly lineFilter = signal<string | null>(null);

  protected readonly version = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.version : null;
  });
  protected readonly lineOptions = computed<SelectOption[]>(() => {
    const seen = new Map<string, string>();
    for (const line of this.version()?.lines ?? []) {
      if (line.businessLine) seen.set(line.businessLine.id, `${line.businessLine.code} · ${line.businessLine.name}`);
    }
    return [...seen].map(([value, label]) => ({ value, label })).sort((a, b) => a.label.localeCompare(b.label));
  });
  protected readonly cells = computed(() => {
    const line = this.lineFilter();
    return (this.version()?.lines ?? []).filter((cell) => line === null || cell.businessLine?.id === line);
  });

  constructor() {
    effect(() => {
      this.anio();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.yearControl.setValue(this.anio() && /^\d{4}$/.test(this.anio()!) ? this.anio()! : String(yearOf(undefined, this.today)), {
      emitEvent: false
    });
    this.yearControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((year) => void this.router.navigate([], { queryParams: { anio: year }, queryParamsHandling: 'merge' }));
    this.lineControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.lineFilter.set(value));
  }

  protected openRevisions(): void {
    void this.router.navigate(['/reportes/ampliaciones-presupuestarias'], { queryParams: { anio: this.yearControl.value } });
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const list = await firstValueFrom(this.api.listBudgetVersions({ query: { year: yearOf(this.anio(), this.today) } }));
      const version = list.inForce ? await firstValueFrom(this.api.getBudgetVersion({ path: { id: list.inForce.id } })) : null;
      if (generation !== this.generation) return;
      this.lineControl.setValue(null, { emitEvent: false });
      this.lineFilter.set(null);
      this.load.set({ state: 'ready', version });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
