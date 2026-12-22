import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import type { BranchRef, FamilyMarginRow, FamilyMarginsResponse } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { type ApiError, FileDownload, toApiError } from '@bba/core';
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
  ToastService,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_MARGIN_BP, formatPercent, parsePercent, targetNet } from './pricing-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: FamilyMarginsResponse };

const PATH = '/api/v1/reports/family-margins';

/** The first day of the current month and today, `YYYY-MM-DD`, in the browser's calendar (the API checks the day in Guatemala). */
export function monthToDate(now = new Date()): { from: string; to: string } {
  const pad = (n: number) => String(n).padStart(2, '0');
  const to = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
  return { from: `${to.slice(0, 8)}01`, to };
}

/**
 * "Márgenes por familia" of "Fijación de precios" (UC-REP-020, `report.read` with `stock_cost.read`; T-PRICE stage 3): the range's
 * sales of goods by family with their cost, gain and margin. A target margin typed on a row shows the net sales and the gain at it
 * (BR-REP-025: the cost ÷ (1 − target), rounded up); "Revisar artículos" opens "Modificar precios" with the family and the margin
 * (UC-INV-041). CSV and print.
 */
@Component({
  selector: 'bba-family-margins',
  imports: [
    ReactiveFormsModule,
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
    <bba-filters-bar class="no-print" [active]="false">
      <bba-date-input class="date" [label]="'inventory.pricing.report.from' | translate" [control]="from" name="from" />
      <bba-date-input class="date" [label]="'inventory.pricing.report.to' | translate" [control]="to" name="to" />
      <bba-select
        class="select"
        data-testid="report-branch"
        [label]="'inventory.common.branch' | translate"
        [control]="branch"
        [options]="branchOptions()"
        [emptyLabel]="'inventory.pricing.report.allBranches' | translate"
      />
      <bba-button
        variant="filled"
        icon="refresh"
        data-testid="report-run"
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
    <p class="print-only cut">{{ 'inventory.pricing.tabs.families' | translate }} · {{ from.value }} – {{ to.value }}</p>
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
            <bba-table data-testid="family-margins" [stickyFirstColumn]="true" [label]="'inventory.pricing.tabs.families' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'inventory.pricing.report.family' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.report.quantity' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.report.netSales' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.report.cost' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.report.gain' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.report.margin' | translate }}</th>
                  <th scope="col" class="num no-print">{{ 'inventory.pricing.report.target' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.report.targetNet' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.report.targetGain' | translate }}</th>
                  <th scope="col" class="no-print">
                    <span class="visually-hidden">{{ 'inventory.pricing.list.actions' | translate }}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (row of report.items; track $index) {
                  <tr [attr.data-family]="row.family?.code ?? row.klass?.code ?? 'NONE'">
                    <th scope="row">{{ label(row) }}</th>
                    <td class="num cell-nowrap">{{ quantity(row.quantity) }}</td>
                    <td class="num cell-nowrap" data-testid="family-net">{{ money(row.netSales) }}</td>
                    <td class="num cell-nowrap">{{ money(row.cost) }}</td>
                    <td class="num cell-nowrap">{{ money(row.gain) }}</td>
                    <td class="num cell-nowrap" data-testid="family-margin">{{ percent(row.marginBp) }}</td>
                    <td class="num no-print">
                      <input
                        class="target"
                        inputmode="decimal"
                        maxlength="6"
                        [attr.aria-label]="('inventory.pricing.report.target' | translate) + ' ' + label(row)"
                        [value]="targets()[$index] ?? ''"
                        (input)="setTarget($index, $any($event.target).value)"
                      />
                    </td>
                    <td class="num cell-nowrap" data-testid="family-target-net">{{ money(simulated(row, $index)?.net) }}</td>
                    <td class="num cell-nowrap">{{ money(simulated(row, $index)?.gain) }}</td>
                    <td class="no-print">
                      @if (row.family && targetBp($index) !== null) {
                        <bba-button
                          variant="text"
                          icon="sell"
                          [label]="'inventory.pricing.report.review' | translate"
                          (clicked)="review(row, $index)"
                        />
                      }
                    </td>
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr>
                  <th scope="row">{{ 'inventory.pricing.report.totals' | translate }}</th>
                  <td class="num cell-nowrap">{{ quantity(report.totals.quantity) }}</td>
                  <td class="num cell-nowrap" data-testid="family-total-net">{{ money(report.totals.netSales) }}</td>
                  <td class="num cell-nowrap">{{ money(report.totals.cost) }}</td>
                  <td class="num cell-nowrap">{{ money(report.totals.gain) }}</td>
                  <td class="num cell-nowrap">{{ percent(report.totals.marginBp) }}</td>
                  <td class="no-print"></td>
                  <td></td>
                  <td></td>
                  <td class="no-print"></td>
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
    .target {
      width: 5rem;
      font: inherit;
      text-align: end;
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
export class FamilyMargins implements OnInit {
  readonly branches = input<readonly BranchRef[]>([]);

  private readonly api = inject(RepApi);
  private readonly files = inject(FileDownload);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);

  protected readonly from = new FormControl(monthToDate().from, { nonNullable: true });
  protected readonly to = new FormControl(monthToDate().to, { nonNullable: true });
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly downloading = signal(false);
  protected readonly rangeError = signal<string | null>(null);
  protected readonly targets = signal<Record<number, string>>({});
  private generation = 0;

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

  private query(): { from: string; to: string; branchId?: string } {
    return { from: this.from.value, to: this.to.value, ...(this.branch.value ? { branchId: this.branch.value } : {}) };
  }

  protected async reload(): Promise<void> {
    this.rangeError.set(null);
    if (!this.from.value || !this.to.value || this.from.value > this.to.value) {
      this.rangeError.set('inventory.pricing.report.rangeInvalid');
      return;
    }
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    this.targets.set({});
    try {
      const answer = await firstValueFrom(this.api.getFamilyMargins({ query: this.query() }));
      if (generation === this.generation) this.load.set({ state: 'ready', answer });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async download(): Promise<void> {
    this.downloading.set(true);
    try {
      await this.files.get(PATH, this.query(), 'text/csv', `margenes-por-familia-${this.from.value}-${this.to.value}.csv`);
    } catch (error) {
      this.toast.error(`core.errors.${toApiError(error).code}`);
    } finally {
      this.downloading.set(false);
    }
  }

  protected print(): void {
    window.print();
  }

  protected setTarget(index: number, text: string): void {
    this.targets.update((all) => ({ ...all, [index]: text }));
  }

  protected targetBp(index: number): number | null {
    const bp = parsePercent(this.targets()[index] ?? '');
    return bp === null || bp > MAX_MARGIN_BP ? null : bp;
  }

  /** BR-REP-025: the net sales that would have covered the same cost at the target, and the gain at it. */
  protected simulated(row: FamilyMarginRow, index: number): { net: number; gain: number } | null {
    const bp = this.targetBp(index);
    const net = targetNet(row.cost, bp);
    return net === null ? null : { net, gain: net - row.cost };
  }

  /** UC-INV-041 with the family and the margin: "Modificar precios" previews each product's price. */
  protected review(row: FamilyMarginRow, index: number): void {
    const bp = this.targetBp(index);
    if (!row.family?.id || bp === null) return;
    void this.router.navigate(['/inventario/precios'], {
      queryParams: { vista: 'modificar', nodo: row.family.id, margen: bp, lista: this.branch.value ?? null }
    });
  }

  protected label(row: FamilyMarginRow): string {
    if (row.family) return `${row.family.code} ${row.family.name}`;
    if (row.klass) return this.t('inventory.pricing.report.classAlone', { klass: `${row.klass.code} ${row.klass.name}` });
    return this.t('inventory.pricing.report.noNode');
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

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(key, params) as string;
  }
}
