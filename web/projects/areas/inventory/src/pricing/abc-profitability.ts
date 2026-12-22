import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import type { AbcResponse, BranchRef } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { type ApiError, FileDownload, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  InfoTipComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { monthToDate } from './family-margins';
import { abcTone, formatPercent } from './pricing-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: AbcResponse };

const PATH = '/api/v1/reports/abc-profitability';
const GROUPS = ['ITEM', 'CLASS', 'FAMILY', 'BUSINESS_LINE', 'SUPPLIER'] as const;

/**
 * "Rentabilidad ABC" of "Fijación de precios" (UC-REP-021, `report.read` with `stock_cost.read`; T-PRICE stage 3): the range's sales
 * by item, class, family, business line or main supplier, with their gain, share and class (BR-REP-026). Before 15d no credit note
 * is allocated: the banner "Sin notas de crédito" says so. CSV and print.
 */
@Component({
  selector: 'bba-abc-profitability',
  imports: [
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FiltersBarComponent,
    SelectComponent,
    SpinnerComponent,
    InfoTipComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-filters-bar class="no-print" [active]="false">
      <bba-select
        class="select"
        data-testid="abc-group"
        [label]="'inventory.pricing.abc.groupBy' | translate"
        [control]="groupBy"
        [options]="groupOptions"
      />
      <bba-date-input class="date" [label]="'inventory.pricing.report.from' | translate" [control]="from" name="from" />
      <bba-date-input class="date" [label]="'inventory.pricing.report.to' | translate" [control]="to" name="to" />
      <bba-select
        class="select"
        [label]="'inventory.common.branch' | translate"
        [control]="branch"
        [options]="branchOptions()"
        [emptyLabel]="'inventory.pricing.report.allBranches' | translate"
      />
      <bba-button
        variant="filled"
        icon="refresh"
        data-testid="abc-run"
        [label]="'inventory.pricing.report.run' | translate"
        (clicked)="reload()"
      />
      <bba-button
        variant="outlined"
        icon="download"
        data-testid="csv"
        [label]="'inventory.pricing.report.csv' | translate"
        [loading]="downloading()"
        [disabled]="load().state !== 'ready'"
        (clicked)="download()"
      />
      <bba-button
        variant="outlined"
        icon="print"
        data-testid="print"
        [label]="'inventory.pricing.report.print' | translate"
        [disabled]="load().state !== 'ready'"
        (clicked)="print()"
      />
    </bba-filters-bar>
    <p class="print-only cut">{{ 'inventory.pricing.tabs.abc' | translate }} · {{ from.value }} – {{ to.value }}</p>
    <p class="date-note" data-testid="date-note">{{ 'inventory.pricing.report.dateNote' | translate }}</p>
    @if (rangeError(); as failed) {
      <div class="form-error" role="alert">{{ failed | translate }}</div>
    }
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.pricing.report.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (answer(); as report) {
          @if (report.items.length === 0) {
            <bba-empty-state
              icon="bar_chart"
              [title]="'inventory.pricing.report.emptyTitle' | translate"
              [body]="'inventory.pricing.report.emptyBody' | translate"
            />
          } @else {
            <bba-table data-testid="abc-table" [stickyFirstColumn]="true" [label]="'inventory.pricing.tabs.abc' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'inventory.pricing.abc.group.' + report.groupBy | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.report.quantity' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.report.netSales' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.report.cost' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.report.gain' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.report.margin' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.abc.share' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.abc.cumulative' | translate }}</th>
                  <th scope="col">
                    {{ 'inventory.pricing.abc.class' | translate }}
                    <bba-info-tip text="inventory.pricing.abc.classTip" [topic]="'inventory.pricing.abc.class' | translate" />
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (row of report.items; track $index) {
                  <tr [attr.data-group]="row.group.code ?? 'NONE'">
                    <th scope="row">
                      @if (row.group.code) {
                        <span class="mono">{{ row.group.code }}</span> {{ row.group.name }}
                      } @else {
                        {{ 'inventory.pricing.abc.unassigned' | translate }}
                      }
                    </th>
                    <td class="num cell-nowrap">{{ quantity(row.quantity) }}</td>
                    <td class="num cell-nowrap">{{ money(row.netSales) }}</td>
                    <td class="num cell-nowrap">{{ money(row.cost) }}</td>
                    <td class="num cell-nowrap">{{ money(row.gain) }}</td>
                    <td class="num cell-nowrap">{{ percent(row.marginBp) }}</td>
                    <td class="num cell-nowrap">{{ percent(row.shareBp) }}</td>
                    <td class="num cell-nowrap">{{ percent(row.cumulativeBp) }}</td>
                    <td data-testid="abc-class">
                      <bba-status-tag [tone]="tone(row.abc)" [label]="'inventory.pricing.abc.classes.' + row.abc | translate" />
                    </td>
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr>
                  <th scope="row">{{ 'inventory.pricing.report.totals' | translate }}</th>
                  <td class="num cell-nowrap">{{ quantity(report.totals.quantity) }}</td>
                  <td class="num cell-nowrap" data-testid="abc-total-net">{{ money(report.totals.netSales) }}</td>
                  <td class="num cell-nowrap">{{ money(report.totals.cost) }}</td>
                  <td class="num cell-nowrap">{{ money(report.totals.gain) }}</td>
                  <td class="num cell-nowrap">{{ percent(report.totals.marginBp) }}</td>
                  <td></td>
                  <td></td>
                  <td></td>
                </tr>
              </tfoot>
            </bba-table>
          }
        }
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .date,
    .select {
      flex: 0 0 12rem;
    }
    .cut {
      margin: 0;
    }
    .date-note {
      margin: 0;
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
  `
})
export class AbcProfitability implements OnInit {
  readonly branches = input<readonly BranchRef[]>([]);

  private readonly api = inject(RepApi);
  private readonly files = inject(FileDownload);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);

  protected readonly groupBy = new FormControl<string | null>('FAMILY');
  protected readonly from = new FormControl(monthToDate().from, { nonNullable: true });
  protected readonly to = new FormControl(monthToDate().to, { nonNullable: true });
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly downloading = signal(false);
  protected readonly rangeError = signal<string | null>(null);
  private generation = 0;

  /** The main supplier's name is `supplier.read`'s (UC-REP-021 E3): the grouping is offered only to a holder of it. */
  protected readonly groupOptions: SelectOption[] = GROUPS.filter((group) => group !== 'SUPPLIER' || this.session.can('supplier.read')).map(
    (group) => ({
      value: group,
      label: this.translate.instant(`inventory.pricing.abc.group.${group}`) as string
    })
  );
  protected readonly branchOptions = computed<SelectOption[]>(() =>
    this.branches().map((branch) => ({ value: branch.id, label: `${branch.code} ${branch.name}` }))
  );
  protected readonly answer = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.answer : null;
  });

  ngOnInit(): void {
    void this.reload();
  }

  private query(): { groupBy: (typeof GROUPS)[number]; from: string; to: string; branchId?: string } {
    const groupBy = (GROUPS as readonly string[]).includes(this.groupBy.value ?? '') ? this.groupBy.value! : 'FAMILY';
    return {
      groupBy: groupBy as (typeof GROUPS)[number],
      from: this.from.value,
      to: this.to.value,
      ...(this.branch.value ? { branchId: this.branch.value } : {})
    };
  }

  protected async reload(): Promise<void> {
    this.rangeError.set(null);
    if (!this.from.value || !this.to.value || this.from.value > this.to.value) {
      this.rangeError.set('inventory.pricing.report.rangeInvalid');
      return;
    }
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.getAbcProfitability({ query: this.query() }));
      if (generation === this.generation) this.load.set({ state: 'ready', answer });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async download(): Promise<void> {
    this.downloading.set(true);
    try {
      await this.files.get(PATH, this.query(), 'text/csv', `rentabilidad-abc-${this.from.value}-${this.to.value}.csv`);
    } catch (error) {
      this.toast.error(`core.errors.${toApiError(error).code}`);
    } finally {
      this.downloading.set(false);
    }
  }

  protected print(): void {
    window.print();
  }

  protected tone(abc: string): 'success' | 'info' | 'neutral' | 'warning' | 'danger' {
    return abcTone(abc);
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected percent(bp: number | null | undefined): string {
    return formatPercent(bp);
  }
}
