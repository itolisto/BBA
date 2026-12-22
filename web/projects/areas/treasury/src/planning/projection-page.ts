import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type {
  CashFlowCommitmentResponse,
  CashFlowProjectionResponse,
  CashFlowRubroResponse,
  ProjectionItemsResponse,
  ProjectionItem
} from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { TreApi } from '@bba/api/tre';
import { ActionLock, type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ButtonToggleGroupComponent,
  CardComponent,
  type ColumnChartSeries,
  ColumnChartComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  KpiTileComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  dialogSize,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { FormControl } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { LIGHT_TONE, type Grain, type ReserveLight, grainOf, pctOf } from '../cash-flow-plan-rules';
import { areaLabel } from '../reconciliation/shared';
import { CommitmentDialog, type CommitmentDialogData } from './commitment-dialog';
import { CloseCommitmentDialog, MoveDateDialog, ReserveDialog } from './plan-dialogs';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: CashFlowProjectionResponse };
type Cell = { period: number; rubroId: string | null; direction: 'ENTRADA' | 'SALIDA' };
type Items = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: ProjectionItemsResponse };

const PCTS = Array.from({ length: 21 }, (_, i) => i * 10);
const HISTORIES = [0, 3, 6, 12];

/**
 * "Flujo de caja histórico y proyectado" (UC-REP-027, slice 14g; G-08): the months before from the cash-flow statement, then the cash
 * at today carried through 13 weeks or 12 months of open items, moved dates and planned commitments by rubro, the scenario's two
 * percentages and the minimum reserve's light, all in the URL (`?vista=semanas|meses&historia=&cobros=&pagos=`). A figure opens the
 * flows behind it, each with "Mover fecha" for a sale or an invoice (UC-TRE-040); below, the planned commitments (UC-TRE-036..039).
 */
@Component({
  selector: 'bba-projection-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    CardComponent,
    ColumnChartComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    InfoTipComponent,
    KpiTileComponent,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './projection-page.html',
  styleUrl: './projection-page.scss'
})
export class ProjectionPage {
  readonly vista = input<string | undefined>();
  readonly historia = input<string | undefined>();
  readonly cobros = input<string | undefined>();
  readonly pagos = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly tre = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly session = inject(SessionStore);

  protected readonly canUpdate = this.session.can('cash_flow_plan.update');
  protected readonly nonZero = (amount: number) => amount !== 0;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly cell = signal<Cell | null>(null);
  protected readonly items = signal<Items>({ state: 'loading' });
  protected readonly commitments = signal<CashFlowCommitmentResponse[] | null>(null);
  private rubros: CashFlowRubroResponse[] = [];
  protected readonly acting = new ActionLock();
  private generation = 0;

  protected readonly grain = computed<Grain>(() => grainOf(this.vista()));
  protected readonly history = computed(() => {
    const n = Number(this.historia());
    return HISTORIES.includes(n) && this.historia() !== undefined ? n : 6;
  });
  protected readonly collectionPct = computed(() => pctOf(this.cobros()));
  protected readonly paymentPct = computed(() => pctOf(this.pagos()));

  protected readonly grainOptions = [
    { value: 'semanas', label: this.translate.instant('treasury.projection.weeks') as string },
    { value: 'meses', label: this.translate.instant('treasury.projection.months') as string }
  ];
  protected readonly historyControl = new FormControl<string | null>(null);
  protected readonly collectionControl = new FormControl<string | null>(null);
  protected readonly paymentControl = new FormControl<string | null>(null);
  protected readonly historyOptions: SelectOption[] = HISTORIES.map((n) => ({
    value: String(n),
    label: this.translate.instant('treasury.projection.historyMonths', { count: n }) as string
  }));
  protected readonly pctOptions: SelectOption[] = PCTS.map((n) => ({ value: String(n), label: `${n} %` }));

  /** The chart: the history's months, then the projected periods; inflows and outflows as columns, the closing as a line. */
  protected readonly categories = computed(() => {
    const load = this.load();
    if (load.state !== 'ready') return [];
    return [
      ...load.answer.history.map((m) => this.monthLabel(m.year, m.month)),
      ...load.answer.periods.map((p) => this.periodLabel(p.from))
    ];
  });
  protected readonly series = computed<ColumnChartSeries[]>(() => {
    const load = this.load();
    if (load.state !== 'ready') return [];
    const { history, periods } = load.answer;
    return [
      {
        key: 'inflow',
        label: this.translate.instant('treasury.projection.inflow') as string,
        kind: 'column',
        color: 'chart-positive',
        values: [...history.map((m) => m.inflow), ...periods.map((p) => p.inflow)]
      },
      {
        key: 'outflow',
        label: this.translate.instant('treasury.projection.outflow') as string,
        kind: 'column',
        color: 'chart-negative',
        values: [...history.map((m) => m.outflow), ...periods.map((p) => p.outflow)]
      },
      {
        key: 'closing',
        label: this.translate.instant('treasury.projection.closing') as string,
        kind: 'line',
        color: 'chart-series-1',
        values: [...history.map((m) => m.closing), ...periods.map((p) => p.closing)]
      }
    ];
  });

  constructor() {
    effect(() => {
      this.grain();
      this.history();
      this.collectionPct();
      this.paymentPct();
      untracked(() => {
        this.historyControl.setValue(String(this.history()), { emitEvent: false });
        this.collectionControl.setValue(String(this.collectionPct()), { emitEvent: false });
        this.paymentControl.setValue(String(this.paymentPct()), { emitEvent: false });
        this.cell.set(null);
        void this.reload();
      });
    });
    this.historyControl.valueChanges.subscribe((v) => this.navigate({ historia: v === '6' ? null : v }));
    this.collectionControl.valueChanges.subscribe((v) => this.navigate({ cobros: v === '100' ? null : v }));
    this.paymentControl.valueChanges.subscribe((v) => this.navigate({ pagos: v === '100' ? null : v }));
    void this.loadCommitments();
    if (this.canUpdate) void this.loadRubros();
  }

  protected grainChanged(selected: readonly string[]): void {
    const vista = selected[0];
    if (vista) this.navigate({ vista: vista === 'semanas' ? null : vista });
  }

  protected lightTone(light: string) {
    return LIGHT_TONE[light as ReserveLight] ?? 'neutral';
  }

  protected lightLabel(light: string): string {
    return areaLabel(this.translate, `light.${light}`, light);
  }

  protected rubroLabel(row: CashFlowProjectionResponse['rubros'][number]): string {
    return row.rubro ? row.rubro.name : (this.translate.instant('treasury.projection.unclassified') as string);
  }

  protected sourceLabel(source: string): string {
    return areaLabel(this.translate, `projectionSource.${source}`, source);
  }

  protected statusLabel(status: string): string {
    return areaLabel(this.translate, `commitmentStatus.${status}`, status);
  }

  protected directionLabel(direction: string): string {
    return areaLabel(this.translate, `plan.direction.${direction}`, direction);
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected periodLabel(from: string): string {
    return this.grain() === 'WEEK' ? formatDate(from).slice(0, 5) : this.monthLabel(Number(from.slice(0, 4)), Number(from.slice(5, 7)));
  }

  private monthLabel(year: number, month: number): string {
    return `${this.translate.instant(`treasury.projection.month.${month}`) as string} ${String(year).slice(2)}`;
  }

  protected movable(item: ProjectionItem): boolean {
    return this.canUpdate && (item.source === 'SALE' || item.source === 'SUPPLIER_INVOICE');
  }

  protected open(cell: Cell): void {
    this.cell.set(cell);
    void this.loadItems(cell);
  }

  protected closeCell(): void {
    this.cell.set(null);
  }

  protected moveDate(item: ProjectionItem): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const ref = this.dialog.open(MoveDateDialog, { ...dialogSize('sm'), data: { item }, autoFocus: 'first-tabbable' });
      if (await firstValueFrom(ref.afterClosed())) await this.refresh();
    });
  }

  protected editReserve(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const ref = this.dialog.open(ReserveDialog, { ...dialogSize('sm'), autoFocus: 'first-tabbable' });
      if (await firstValueFrom(ref.afterClosed())) await this.refresh();
    });
  }

  protected editCommitment(commitment: CashFlowCommitmentResponse | null): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      if (this.rubros.length === 0) await this.loadRubros();
      const data: CommitmentDialogData = { commitment, rubros: this.rubros.filter((r) => r.active || r.id === commitment?.rubro.id) };
      const ref = this.dialog.open(CommitmentDialog, { ...dialogSize('md'), data, autoFocus: 'first-tabbable' });
      await firstValueFrom(ref.afterClosed());
      await this.refresh();
    });
  }

  protected closeCommitment(commitment: CashFlowCommitmentResponse, status: 'CUMPLIDO' | 'CANCELADO'): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      // The candidates of a fulfilment: the open items the projection places in the commitment's period, in its direction.
      let items: readonly ProjectionItem[] = [];
      const load = this.load();
      const period =
        load.state === 'ready'
          ? load.answer.periods.find((p) => p.from <= commitment.expectedDate && commitment.expectedDate <= p.to)
          : undefined;
      if (status === 'CUMPLIDO' && period) {
        try {
          const answer = await firstValueFrom(
            this.api.getCashFlowProjectionItems({ query: { grain: this.grain(), period: period.index, direction: commitment.direction } })
          );
          items = answer.items;
        } catch {
          items = [];
        }
      }
      const ref = this.dialog.open(CloseCommitmentDialog, {
        ...dialogSize('sm'),
        data: { commitment, status, items },
        autoFocus: 'first-tabbable'
      });
      if (await firstValueFrom(ref.afterClosed())) await this.refresh();
    });
  }

  private async refresh(): Promise<void> {
    await Promise.all([this.reload(), this.loadCommitments()]);
    const cell = this.cell();
    if (cell) await this.loadItems(cell);
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.getCashFlowProjection({
          query: { grain: this.grain(), history: this.history(), collectionPct: this.collectionPct(), paymentPct: this.paymentPct() }
        })
      );
      if (generation === this.generation) this.load.set({ state: 'ready', answer });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private async loadItems(cell: Cell): Promise<void> {
    this.items.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.getCashFlowProjectionItems({
          query: { grain: this.grain(), period: cell.period, rubroId: cell.rubroId ?? 'NONE', direction: cell.direction }
        })
      );
      if (this.cell() === cell) this.items.set({ state: 'ready', answer });
    } catch (error) {
      if (this.cell() === cell) this.items.set({ state: 'error', error: toApiError(error) });
    }
  }

  private async loadCommitments(): Promise<void> {
    try {
      const answer = await firstValueFrom(this.tre.listCashFlowCommitments({ query: { status: ['PLANIFICADO'], size: 200 } }));
      this.commitments.set(answer.items);
    } catch {
      this.commitments.set([]);
    }
  }

  private async loadRubros(): Promise<void> {
    try {
      this.rubros = (await firstValueFrom(this.tre.listCashFlowRubros())).items;
    } catch {
      this.rubros = [];
    }
  }
}
