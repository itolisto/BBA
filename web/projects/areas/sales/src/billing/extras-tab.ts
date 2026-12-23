import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { ExtraServiceResponse } from '@bba/api';
import { BilApi } from '@bba/api/bil';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { BILLING_REASON, EXTRA_STATUSES, EXTRA_TONE, type ExtraStatus, hoursText, monthOf } from '../billing-rules';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: ExtraServiceResponse[]; hasNext: boolean };

const SIZE = 50;
const ISO = /^\d{4}-\d{2}-\d{2}$/;

/**
 * "Servicios adicionales" (UC-BIL-002, UC-BIL-003): the extra services of a range of work dates (`?desde=&hasta=`, the current
 * month by default, as the API reads it), filtered by status; each with its contract and post, its day, hours, the customer's
 * reference, its status and, once billed, its pre-invoice. "Cancelar" on a pending one for `billing.prepare`, with a reason; a
 * billed one is given back by discarding its pre-invoice first (BR-BIL-007).
 */
@Component({
  selector: 'bba-billing-extras-tab',
  imports: [
    RouterLink,
    CardComponent,
    ButtonComponent,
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
    <bba-card>
      <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
        <bba-select
          class="select"
          data-testid="extra-status-filter"
          [label]="'sales.billing.status' | translate"
          [control]="statusControl"
          [options]="statusOptions"
          [emptyLabel]="'sales.billing.extras.allStatuses' | translate"
        />
        <bba-date-input class="date" name="desde" [label]="'sales.billing.from' | translate" [control]="fromControl" />
        <bba-date-input class="date" name="hasta" [label]="'sales.billing.to' | translate" [control]="toControl" />
      </bba-filters-bar>
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'sales.billing.extras.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if (ready(); as data) {
            @if (data.items.length === 0) {
              <bba-empty-state
                data-testid="extras-empty"
                icon="work_history"
                [variant]="filtered() ? 'filtered' : 'default'"
                [title]="(filtered() ? 'sales.billing.extras.emptyFiltered' : 'sales.billing.extras.empty') | translate"
              />
            } @else {
              <bba-table
                data-testid="extras"
                [label]="'sales.billing.tabs.servicios-adicionales' | translate"
                [paged]="page() > 1 || data.hasNext"
                [page]="page()"
                [hasNext]="data.hasNext"
                (pageChange)="goToPage($event)"
              >
                <thead>
                  <tr>
                    <th scope="col">{{ 'sales.billing.extras.workDate' | translate }}</th>
                    <th scope="col">{{ 'sales.billing.extras.post' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'sales.billing.customer' | translate }}</th>
                    <th scope="col" class="num">{{ 'sales.billing.extras.hours' | translate }}</th>
                    <th scope="col">{{ 'sales.billing.extras.reference' | translate }}</th>
                    <th scope="col">{{ 'sales.billing.status' | translate }}</th>
                    @if (canPrepare) {
                      <th scope="col">
                        <span class="sr-only">{{ 'sales.billing.actions' | translate }}</span>
                      </th>
                    }
                  </tr>
                </thead>
                <tbody>
                  @for (extra of data.items; track extra.id) {
                    <tr
                      data-testid="extra-row"
                      [attr.data-id]="extra.id"
                      [attr.data-reference]="extra.reference"
                      [attr.data-status]="extra.status"
                    >
                      <td class="cell-nowrap">{{ date(extra.workDate) }}</td>
                      <th scope="row">
                        <span class="mono">{{ extra.contract.reference }}</span> · {{ extra.line.number }}
                        {{ extra.line.description ?? '' }}
                        <span class="sub">{{ 'sales.billing.extras.recordedBy' | translate: { name: extra.recordedBy.name ?? '—' } }}</span>
                      </th>
                      <td class="hide-xs">{{ extra.customer.legalName }}</td>
                      <td class="num">{{ hours(extra.hours) }}</td>
                      <td data-testid="extra-reference">{{ extra.reference }}</td>
                      <td>
                        <bba-status-tag data-testid="extra-status" [tone]="tone(extra.status)" [label]="extraLabel(extra.status)" />
                        @if (extra.bill; as bill) {
                          <a
                            class="sub link"
                            data-testid="extra-bill"
                            [routerLink]="['/ventas/facturacion-masiva', bill.id]"
                            [state]="origin.from()"
                            >{{ 'sales.billing.extras.billLink' | translate: { status: billLabel(bill.status) } }}</a
                          >
                        }
                        @if (extra.cancelReason) {
                          <span class="sub" data-testid="extra-cancel-reason">{{ extra.cancelReason }}</span>
                        }
                      </td>
                      @if (canPrepare) {
                        <td class="cell-actions">
                          @if (extra.status === 'PENDIENTE') {
                            <bba-button
                              variant="outlined"
                              tone="warn"
                              size="sm"
                              icon="cancel"
                              data-testid="cancel-extra"
                              [label]="'sales.billing.extras.cancel' | translate"
                              (clicked)="cancelExtra(extra)"
                            />
                          }
                        </td>
                      }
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
      display: block;
    }
    .select {
      flex: 0 0 12rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .date {
      flex: 0 0 10rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .sub {
      display: block;
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
      font-weight: var(--font-weight-regular);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .cell-actions {
      text-align: end;
    }
    .hide-xs {
      @include bp.down(xs) {
        display: none;
      }
    }
  `
})
export class ExtrasTab implements OnInit {
  readonly estado = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly pagina = input<string | undefined>();
  /** Bumped by the page after a record, so the list reads again even when the URL did not move. */
  readonly refresh = input(0);

  private readonly api = inject(BilApi);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  protected readonly canPrepare = inject(SessionStore).can('billing.prepare');

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly ready = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load : null;
  });
  protected readonly statusOptions: SelectOption[] = EXTRA_STATUSES.map((status) => ({ value: status, label: this.extraLabel(status) }));
  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly fromControl = new FormControl('', { nonNullable: true });
  protected readonly toControl = new FormControl('', { nonNullable: true });
  private generation = 0;

  protected readonly page = computed(() => {
    const page = Number(this.pagina());
    return Number.isInteger(page) && page > 1 ? page : 1;
  });
  private readonly status = computed(() =>
    (EXTRA_STATUSES as readonly string[]).includes(this.estado() ?? '') ? (this.estado() as ExtraStatus) : null
  );
  private readonly from = computed(() => (ISO.test(this.desde() ?? '') ? this.desde()! : null));
  private readonly to = computed(() => (ISO.test(this.hasta() ?? '') ? this.hasta()! : null));
  protected readonly filtered = computed(() => this.status() !== null || this.from() !== null || this.to() !== null);
  private readonly query = computed(() => ({
    page: this.page(),
    size: SIZE,
    ...(this.status() ? { status: [this.status()!] } : {}),
    ...(this.from() ? { from: this.from()! } : {}),
    ...(this.to() ? { to: this.to()! } : {})
  }));

  constructor() {
    effect(() => {
      this.query();
      this.refresh();
      untracked(() => void this.reload());
    });
    effect(() => {
      // Without a range the API reads the current month (UC-BIL-002 A1): the boxes show it.
      const month = monthOf(todayInGuatemala())!;
      this.statusControl.setValue(this.status(), { emitEvent: false });
      this.fromControl.setValue(this.from() ?? (this.to() ? '' : month.from), { emitEvent: false });
      this.toControl.setValue(this.to() ?? (this.from() ? '' : month.to), { emitEvent: false });
    });
  }

  ngOnInit(): void {
    this.statusControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.fromControl.valueChanges
      .pipe(debounceTime(150), takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.dateChanged('desde', value));
    this.toControl.valueChanges
      .pipe(debounceTime(150), takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.dateChanged('hasta', value));
  }

  protected tone(status: string) {
    return EXTRA_TONE[status as ExtraStatus] ?? 'neutral';
  }

  protected extraLabel(status: string): string {
    return this.label(`sales.billing.extraStatus.${status}`, status);
  }

  protected billLabel(status: string): string {
    return this.label(`sales.billing.billStatus.${status}`, status);
  }

  protected hours(thousandths: number): string {
    return hoursText(thousandths);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.navigate({ estado: null, desde: null, hasta: null, pagina: null });
  }

  /** UC-BIL-003: a reason of 5 to 200 characters, the version on screen as `If-Match`; a refusal is said in the dialog. */
  protected async cancelExtra(extra: ExtraServiceResponse): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.billing.extras.cancelTitle',
        message: 'sales.billing.extras.cancelMessage',
        params: { reference: extra.reference, date: formatDate(extra.workDate) },
        tone: 'warn',
        confirmLabel: 'sales.billing.extras.cancelConfirm',
        icon: 'cancel',
        reason: { label: 'sales.billing.reason', maxLength: BILLING_REASON.max, singleLine: true },
        action: (reason) =>
          this.api.cancelBillingExtra({ path: { id: extra.id }, header: { 'If-Match': `"${extra.version}"` } }, { reason: reason.trim() }),
        refresh: () => this.reload()
      })
    );
    if (done) this.toast.success('sales.billing.extras.cancelled', { reference: extra.reference });
    else await this.reload();
  }

  /** A date reaches the URL only when complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || ISO.test(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private label(key: string, raw: string): string {
    const text = this.translate.instant(key) as string;
    return text === key ? raw : text;
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listBillingExtras({ query: this.query() }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
