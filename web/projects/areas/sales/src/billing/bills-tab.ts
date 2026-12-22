import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  OnInit,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { BatchResponse, BillResponse, BillResult, GenerateResponse } from '@bba/api';
import { BilApi } from '@bba/api/bil';
import { ActionLock, type ApiError, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  CheckboxComponent,
  ConfirmDialogService,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { BILL_STATUSES, BILL_TONE, type BillStatus, EMIT_CHUNK, authoredBy, chunks, emittable, reviewable } from '../billing-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: BillResponse[]; hasNext: boolean };

const SIZE = 50;
const ISO = /^\d{4}-\d{2}-\d{2}$/;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** A refused review: the pre-invoice it names and the reason, translated. */
interface Refusal {
  readonly id: string;
  readonly label: string;
  readonly key: string;
  readonly params: Record<string, unknown>;
}

/**
 * "Pre-facturas" (UC-BIL-013, UC-BIL-005, UC-BIL-009; A1 of each): the pre-invoices filtered by "Lote" (the batches of the year,
 * each with its counts by status), "Estado" (`BORRADOR` is "Por revisar") and the period's end; each row links to its page. For
 * `billing.review`, the drafts another person generated carry a tick and "Revisar seleccionadas" reviews them, each on its own: a
 * refused one is listed with its reason; a draft the reader generated or changed reads "Generada por usted" and has no tick (the
 * server decides, BR-BIL-009). The last generation's answer is shown above the list: its batch and the contracts it skipped.
 */
@Component({
  selector: 'bba-billing-bills-tab',
  imports: [
    RouterLink,
    CardComponent,
    BannerComponent,
    ButtonComponent,
    CheckboxComponent,
    ReasonComponent,
    FiltersBarComponent,
    SelectComponent,
    DateInputComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (generated(); as answer) {
      <bba-card class="generated" data-testid="generated" [heading]="'sales.billing.generate.resultTitle' | translate">
        @if (answer.batch; as batch) {
          <p class="line" data-testid="generated-batch">
            {{
              'sales.billing.generate.result'
                | translate
                  : {
                      number: batch.number,
                      count: batch.bills,
                      total: money(batch.total),
                      from: date(batch.periodStart),
                      to: date(batch.periodEnd)
                    }
            }}
          </p>
        } @else {
          <p class="line" data-testid="generated-nothing">{{ 'sales.billing.generate.nothing' | translate }}</p>
        }
        @if (answer.skipped.length > 0) {
          <h3 class="subheading">{{ 'sales.billing.generate.skipped' | translate }}</h3>
          <ul class="skipped" data-testid="generated-skipped">
            @for (skip of answer.skipped; track skip.contract.id) {
              <li [attr.data-contract]="skip.contract.reference">
                <span class="mono">{{ skip.contract.reference }}</span> · {{ skip.contract.unit }}:
                {{ 'sales.billing.skipReason.' + skip.reason | translate }}
              </li>
            }
          </ul>
        }
        <bba-button
          variant="text"
          icon="close"
          [label]="'sales.billing.generate.dismiss' | translate"
          (clicked)="dismissGenerated.emit()"
        />
      </bba-card>
    }

    <bba-card>
      <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
        <bba-select
          class="select wide"
          data-testid="batch-filter"
          [label]="'sales.billing.bills.batch' | translate"
          [control]="batchControl"
          [options]="batchOptions()"
          [emptyLabel]="'sales.billing.bills.allBatches' | translate"
        />
        <bba-select
          class="select"
          data-testid="status-filter"
          [label]="'sales.billing.status' | translate"
          [control]="statusControl"
          [options]="statusOptions"
          [emptyLabel]="'sales.billing.bills.allStatuses' | translate"
        />
        <bba-date-input class="date" name="desde" [label]="'sales.billing.bills.from' | translate" [control]="fromControl" />
        <bba-date-input class="date" name="hasta" [label]="'sales.billing.bills.to' | translate" [control]="toControl" />
      </bba-filters-bar>

      @if (chosenBatch(); as batch) {
        <p class="line batch" data-testid="batch-summary">
          <span class="mono">{{ batch.number }}</span>
          · {{ 'sales.billing.bills.batchPeriod' | translate: { from: date(batch.periodStart), to: date(batch.periodEnd) } }} ·
          {{ 'sales.billing.frequency.' + batch.frequency | translate }}
          @for (count of batch.bills; track count.status) {
            ·
            {{
              'sales.billing.bills.countOf'
                | translate: { status: statusLabel(count.status), count: count.count, total: money(count.total) }
            }}
          }
        </p>
      }

      @if (canReview || canEmit) {
        <div class="review-bar">
          @if (canReview) {
            <bba-reason [text]="reviewCount() === 0 ? 'sales.billing.bills.block.review' : null" />
            <bba-button
              variant="filled"
              icon="task_alt"
              data-testid="review-selected"
              [label]="'sales.billing.bills.reviewSelected' | translate: { count: reviewCount() }"
              [disabled]="reviewCount() === 0"
              [loading]="reviewing()"
              (clicked)="reviewSelected()"
            />
          }
          @if (canEmit) {
            <bba-reason [text]="emitCount() === 0 ? 'sales.billing.bills.block.emit' : null" />
            <bba-button
              variant="filled"
              icon="receipt_long"
              data-testid="emit-selected"
              [label]="'sales.billing.bills.emitSelected' | translate: { count: emitCount() }"
              [disabled]="emitCount() === 0"
              [loading]="emitting()"
              (clicked)="emitSelected()"
            />
          }
        </div>
      }
      @if (emission(); as done) {
        <bba-banner tone="success" data-testid="emit-done">
          <p class="line">{{ 'sales.billing.bills.emitted' | translate: { count: done.emitted } }}</p>
          @if (done.numbers.length > 0) {
            <p class="line mono">{{ done.numbers.join(', ') }}</p>
          }
        </bba-banner>
      }
      @if (emitRefusals().length > 0) {
        <bba-banner tone="warning" data-testid="emit-refusals">
          <p class="line">{{ 'sales.billing.bills.notEmitted' | translate }}</p>
          <ul class="skipped">
            @for (refusal of emitRefusals(); track refusal.id) {
              <li>{{ refusal.label }}: {{ refusal.key | translate: refusal.params }}</li>
            }
          </ul>
        </bba-banner>
      }
      @if (refusals().length > 0) {
        <bba-banner tone="warning" data-testid="review-refusals">
          <p class="line">{{ 'sales.billing.bills.refused' | translate }}</p>
          <ul class="skipped">
            @for (refusal of refusals(); track refusal.id) {
              <li>{{ refusal.label }}: {{ refusal.key | translate: refusal.params }}</li>
            }
          </ul>
        </bba-banner>
      }

      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'sales.billing.bills.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if (ready(); as data) {
            @if (data.items.length === 0) {
              <bba-empty-state
                data-testid="bills-empty"
                icon="receipt"
                [variant]="filtered() ? 'filtered' : 'default'"
                [title]="(filtered() ? 'sales.billing.bills.emptyFiltered' : 'sales.billing.bills.empty') | translate"
                [body]="canPrepare && !filtered() ? ('sales.billing.bills.emptyBody' | translate) : null"
              />
            } @else {
              <bba-table
                data-testid="bills"
                [label]="'sales.billing.tabs.pre-facturas' | translate"
                [paged]="page() > 1 || data.hasNext"
                [page]="page()"
                [hasNext]="data.hasNext"
                (pageChange)="goToPage($event)"
              >
                <thead>
                  <tr>
                    @if (canReview || canEmit) {
                      <th scope="col" class="tick">
                        <bba-checkbox
                          [label]="'sales.billing.bills.selectAll' | translate"
                          [labelHidden]="true"
                          [checked]="allSelected()"
                          [indeterminate]="selected().size > 0 && !allSelected()"
                          [disabled]="selectable().length === 0"
                          (checkedChange)="selectAll($event)"
                        />
                      </th>
                    }
                    <th scope="col">{{ 'sales.billing.contract' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'sales.billing.customer' | translate }}</th>
                    <th scope="col">{{ 'sales.billing.period' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'sales.billing.invoiceDate' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'sales.billing.bills.batch' | translate }}</th>
                    <th scope="col" class="num">{{ 'sales.billing.total' | translate }}</th>
                    <th scope="col">{{ 'sales.billing.status' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (bill of data.items; track bill.id) {
                    <tr data-testid="bill-row" [attr.data-id]="bill.id" [attr.data-status]="bill.status">
                      @if (canReview || canEmit) {
                        <td class="tick">
                          @if (mayTick(bill)) {
                            <bba-checkbox
                              [label]="'sales.billing.bills.selectOne' | translate: { contract: bill.contract.reference }"
                              [labelHidden]="true"
                              [checked]="selected().has(bill.id)"
                              (checkedChange)="toggle(bill, $event)"
                            />
                          }
                        </td>
                      }
                      <th scope="row">
                        <a
                          class="mono link"
                          data-testid="bill-link"
                          [routerLink]="['/ventas/facturacion-masiva', bill.id]"
                          [state]="origin.from()"
                          >{{ bill.contract.reference }}</a
                        >
                        <span class="sub">{{ bill.contract.unit }}</span>
                      </th>
                      <td class="hide-xs">{{ bill.customer.legalName }}</td>
                      <td class="cell-nowrap">{{ date(bill.periodStart) }} – {{ date(bill.periodEnd) }}</td>
                      <td class="hide-sm cell-nowrap">{{ date(bill.invoiceDate) }}</td>
                      <td class="hide-sm mono cell-nowrap">{{ bill.batch.number }}</td>
                      <td class="num cell-nowrap" data-testid="bill-total">{{ money(bill.total) }}</td>
                      <td>
                        <bba-status-tag data-testid="bill-status" [tone]="tone(bill.status)" [label]="statusLabel(bill.status)" />
                        @if (bill.status === 'BORRADOR' && mine(bill)) {
                          <span class="sub" data-testid="bill-mine">{{ 'sales.billing.bills.mine' | translate }}</span>
                        }
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          }
        }
      }
    </bba-card>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .select {
      flex: 0 0 12rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .wide {
      flex-basis: 18rem;
    }
    .date {
      flex: 0 0 10rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .line {
      margin: 0;
    }
    .batch {
      margin: var(--space-2) 0;
      color: var(--text-secondary);
    }
    .subheading {
      margin: var(--space-3) 0 var(--space-1);
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .skipped {
      margin: 0 0 var(--space-2);
      padding-inline-start: var(--space-4);
    }
    .review-bar {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: flex-end;
      margin: var(--space-2) 0;
    }
    .tick {
      width: var(--control-height);
    }
    .sub {
      display: block;
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .hide-xs {
      @include bp.down(xs) {
        display: none;
      }
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class BillsTab implements OnInit {
  readonly estado = input<string | undefined>();
  readonly lote = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly pagina = input<string | undefined>();
  readonly generated = input<GenerateResponse | null>(null);
  readonly dismissGenerated = output<void>();

  private readonly api = inject(BilApi);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly session = inject(SessionStore);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly canReview = this.session.can('billing.review');
  protected readonly canEmit = this.session.can('billing.emit');
  protected readonly canPrepare = this.session.can('billing.prepare');
  private readonly me = computed(() => this.session.me()?.user.id ?? null);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly ready = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load : null;
  });
  protected readonly batches = signal<BatchResponse[]>([]);
  protected readonly batchOptions = computed<SelectOption[]>(() =>
    this.batches().map((batch) => ({
      value: batch.id,
      label: `${batch.number} · ${formatDate(batch.periodStart)} – ${formatDate(batch.periodEnd)}`
    }))
  );
  protected readonly statusOptions: SelectOption[] = BILL_STATUSES.map((status) => ({
    value: status,
    label: this.statusLabel(status)
  }));
  protected readonly batchControl = new FormControl<string | null>(null);
  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly fromControl = new FormControl('', { nonNullable: true });
  protected readonly toControl = new FormControl('', { nonNullable: true });
  protected readonly selected = signal<ReadonlySet<string>>(new Set());
  /** One press at a time from the question on; the button locks from the request on, so "Cancelar" gives it the focus back. */
  private readonly reviewAskLock = new ActionLock();
  private readonly emitAskLock = new ActionLock();
  private readonly reviewLock = new ActionLock();
  private readonly emitLock = new ActionLock();
  protected readonly reviewing = this.reviewLock.running;
  protected readonly emitting = this.emitLock.running;
  protected readonly emitRefusals = signal<Refusal[]>([]);
  /** The last emission's answer: how many pre-invoices became sales and the numbers of those sales (UC-BIL-010). */
  protected readonly emission = signal<{ emitted: number; numbers: string[] } | null>(null);
  protected readonly refusals = signal<Refusal[]>([]);
  private generation = 0;

  protected readonly page = computed(() => {
    const page = Number(this.pagina());
    return Number.isInteger(page) && page > 1 ? page : 1;
  });
  /** An unknown status is dropped, never sent (the API answers 400 for it). */
  private readonly status = computed(() =>
    (BILL_STATUSES as readonly string[]).includes(this.estado() ?? '') ? (this.estado() as BillStatus) : null
  );
  private readonly batch = computed(() => (UUID.test(this.lote() ?? '') ? this.lote()! : null));
  private readonly from = computed(() => (ISO.test(this.desde() ?? '') ? this.desde()! : null));
  private readonly to = computed(() => (ISO.test(this.hasta() ?? '') ? this.hasta()! : null));
  protected readonly filtered = computed(
    () => this.status() !== null || this.batch() !== null || this.from() !== null || this.to() !== null
  );
  protected readonly chosenBatch = computed(() => this.batches().find((batch) => batch.id === this.batch()) ?? null);
  private readonly query = computed(() => ({
    page: this.page(),
    size: SIZE,
    ...(this.status() ? { status: [this.status()!] } : {}),
    ...(this.batch() ? { batchId: this.batch()! } : {}),
    ...(this.from() ? { from: this.from()! } : {}),
    ...(this.to() ? { to: this.to()! } : {})
  }));
  protected readonly selectable = computed(() => (this.ready()?.items ?? []).filter((bill) => this.mayTick(bill)));
  protected readonly allSelected = computed(() => {
    const selectable = this.selectable();
    return selectable.length > 0 && selectable.every((bill) => this.selected().has(bill.id));
  });

  constructor() {
    effect(() => {
      this.query();
      untracked(() => void this.reload());
    });
    effect(() => {
      this.statusControl.setValue(this.status(), { emitEvent: false });
      this.batchControl.setValue(this.batch(), { emitEvent: false });
      this.fromControl.setValue(this.from() ?? '', { emitEvent: false });
      this.toControl.setValue(this.to() ?? '', { emitEvent: false });
    });
    // A new generation lists its batch: read the batches again.
    effect(() => {
      this.generated();
      untracked(() => void this.loadBatches());
    });
  }

  ngOnInit(): void {
    this.statusControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.batchControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ lote: value, pagina: null }));
    this.fromControl.valueChanges
      .pipe(debounceTime(150), takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.dateChanged('desde', value));
    this.toControl.valueChanges
      .pipe(debounceTime(150), takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.dateChanged('hasta', value));
  }

  protected mayTick(bill: BillResponse): boolean {
    return (this.canReview && reviewable(bill, this.me())) || (this.canEmit && emittable(bill));
  }

  /** The ticked drafts a review takes and the ticked reviewed ones an emission takes (the two buttons share the ticks). */
  private ticked(): BillResponse[] {
    return (this.ready()?.items ?? []).filter((bill) => this.selected().has(bill.id));
  }

  protected readonly reviewCount = computed(
    () => (this.ready()?.items ?? []).filter((bill) => this.selected().has(bill.id) && reviewable(bill, this.me())).length
  );
  protected readonly emitCount = computed(
    () => (this.ready()?.items ?? []).filter((bill) => this.selected().has(bill.id) && emittable(bill)).length
  );

  protected mine(bill: BillResponse): boolean {
    return authoredBy(bill, this.me());
  }

  protected tone(status: string) {
    return BILL_TONE[status as BillStatus] ?? 'neutral';
  }

  /** A status's label, or its raw code when it has none. */
  protected statusLabel(status: string): string {
    const key = `sales.billing.billStatus.${status}`;
    const text = this.translate.instant(key) as string;
    return text === key ? status : text;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected toggle(bill: BillResponse, checked: boolean): void {
    const next = new Set(this.selected());
    if (checked) next.add(bill.id);
    else next.delete(bill.id);
    this.selected.set(next);
  }

  protected selectAll(checked: boolean): void {
    this.selected.set(checked ? new Set(this.selectable().map((bill) => bill.id)) : new Set());
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.navigate({ estado: null, lote: null, desde: null, hasta: null, pagina: null });
  }

  /** UC-BIL-009: the ticked drafts with the versions on screen, each reviewed on its own; the refused ones listed with their reason. */
  protected async reviewSelected(): Promise<void> {
    await this.reviewAskLock.run(async () => {
      const items = this.ticked().filter((bill) => reviewable(bill, this.me()));
      if (items.length === 0) return;
      const total = items.reduce((sum, bill) => sum + bill.total, 0);
      const confirmed = await firstValueFrom(
        this.confirm.confirm({
          title: 'sales.billing.bills.reviewTitle',
          message: 'sales.billing.bills.reviewMessage',
          params: { count: items.length, total: formatMoney(total) },
          confirmLabel: 'sales.billing.bills.reviewConfirm',
          icon: 'task_alt'
        })
      );
      if (!confirmed) return;
      await this.reviewLock.run(async () => {
        this.refusals.set([]);
        try {
          const answer = await firstValueFrom(
            this.api.reviewBillingBills({ bills: items.map((bill) => ({ id: bill.id, version: bill.version })) })
          );
          const byId = new Map(items.map((bill) => [bill.id, bill]));
          const refused = answer.results.filter((result: BillResult) => result.error);
          const done = answer.results.length - refused.length;
          this.refusals.set(
            refused.map((result) => ({
              id: result.id,
              label: byId.get(result.id)?.contract.reference ?? result.id,
              key: errorKey(result.error!.code),
              params: result.error!.params
            }))
          );
          if (done > 0) this.toast.success('sales.billing.bills.reviewed', { count: done });
          this.selected.set(new Set());
        } catch (error) {
          const failure = toApiError(error);
          this.toast.error(errorKey(failure.code), failure.params);
        }
        await Promise.all([this.reload(), this.loadBatches()]);
      });
    });
  }

  /**
   * UC-BIL-010: the ticked reviewed pre-invoices with the versions on screen, in requests of at most 100, each one emitted on its own
   * transaction; the sales' numbers are listed and each one not emitted with its reason.
   */
  protected async emitSelected(): Promise<void> {
    await this.emitAskLock.run(async () => {
      const items = this.ticked().filter((bill) => emittable(bill));
      if (items.length === 0) return;
      const total = items.reduce((sum, bill) => sum + bill.total, 0);
      const confirmed = await firstValueFrom(
        this.confirm.confirm({
          title: 'sales.billing.bills.emitTitle',
          message: 'sales.billing.bills.emitMessage',
          params: { count: items.length, total: formatMoney(total) },
          confirmLabel: 'sales.billing.bills.emitConfirm',
          icon: 'receipt_long'
        })
      );
      if (!confirmed) return;
      await this.emitLock.run(async () => {
        this.emitRefusals.set([]);
        this.emission.set(null);
        const byId = new Map(items.map((bill) => [bill.id, bill]));
        const refused: Refusal[] = [];
        const numbers: string[] = [];
        let emitted = 0;
        try {
          for (const piece of chunks(items, EMIT_CHUNK)) {
            const answer = await firstValueFrom(
              this.api.emitBillingBills({ bills: piece.map((bill) => ({ id: bill.id, version: bill.version })) })
            );
            for (const result of answer.results) {
              if (result.error) {
                refused.push({
                  id: result.id,
                  label: byId.get(result.id)?.contract.reference ?? result.id,
                  key: errorKey(result.error.code),
                  params: result.error.params
                });
              } else {
                emitted += 1;
                if (result.sale) numbers.push(result.sale.number);
              }
            }
          }
        } catch (error) {
          const failure = toApiError(error);
          this.toast.error(errorKey(failure.code), failure.params);
        } finally {
          this.emitRefusals.set(refused);
          if (emitted > 0) this.emission.set({ emitted, numbers });
          this.selected.set(new Set());
          await Promise.all([this.reload(), this.loadBatches()]);
        }
      });
    });
  }

  /** A date reaches the URL only when complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || ISO.test(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** The year's batches for the selector (UC-BIL-005, its default range); a failure leaves the selector empty. */
  private async loadBatches(): Promise<void> {
    try {
      const answer = await firstValueFrom(this.api.listBillingBatches({ query: { size: 200 } }));
      this.batches.set(answer.items);
    } catch {
      // The selector stays empty; the list still reads.
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listBillingBills({ query: this.query() }));
      if (generation !== this.generation) return;
      this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
      const shown = new Set(answer.items.map((bill) => bill.id));
      this.selected.set(new Set([...this.selected()].filter((id) => shown.has(id))));
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
