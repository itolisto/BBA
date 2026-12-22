import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import type { AvailabilityItem, BudgetReservationResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { PayApi } from '@bba/api/pay';
import { PurApi } from '@bba/api/pur';
import { RepApi } from '@bba/api/rep';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  type ComboOption,
  ComboboxComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  FiltersBarComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatInstant,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { HINT_TONES, cellParam, hintOf, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom, merge } from 'rxjs';
import { workableYear, yearChoices, yearOf } from './budget-rules';
import {
  DEBIT_FAMILIES,
  MAX_AMOUNT,
  RESERVATION_DOCUMENTS,
  RESERVATION_STATUSES,
  RESERVATION_TONE,
  REFERENCE_LENGTH,
  type ReservationDocument,
  type ReservationDraft,
  type ReservationStatus,
  draftReady,
  mayRelease,
  monthOf,
  reservationBody,
  startMonth,
  statusOf
} from './budget-reservation-rules';
import { cellText } from './budget-segment-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready' };

/** The rows a page asks for (the API's default page is smaller; a year holds at most hundreds, UC-REP-041). */
const SIZE = 100;
const PAGE = 200;

/**
 * "Reservas y compromisos" (UC-REP-041..043, V270 N-28, BR-REP-033): a year's budget reservations with their cell, month, amount,
 * reference, document, state and what still counts as Comprometido (`counted`; `settled` while the document is posted). "Reservar"
 * (UC-REP-042) sets an amount aside on a debit-side cell for a month, optionally for an order or an invoice to come, with the cell's
 * available budget beside the form (UC-REP-040); "Liberar" (UC-REP-043) gives it back, by its creator or a holder of `budget.approve`.
 * The year, month and state are in the URL (`?anio=2026&mes=3&estado=PENDIENTE`). A holder of `budget.read` sees every reservation,
 * a creator without it only their own (the API's rule).
 */
@Component({
  selector: 'bba-budget-reservations-page',
  imports: [
    ReactiveFormsModule,
    PageHeaderComponent,
    FiltersBarComponent,
    SelectComponent,
    CardComponent,
    FieldComponent,
    ComboboxComponent,
    MoneyInputComponent,
    ButtonComponent,
    BannerComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'reporting.reservations.title' | translate" [subtitle]="'reporting.reservations.subtitle' | translate" />

    <bba-filters-bar [active]="monthFilter() !== null || statusFilter() !== null" (clear)="clearFilters()">
      <bba-select
        class="year"
        data-testid="year"
        [label]="'reporting.budgets.year' | translate"
        [control]="yearControl"
        [options]="years"
      />
      <bba-select
        class="month"
        data-testid="month-filter"
        [label]="'reporting.reservations.month' | translate"
        [control]="monthControl"
        [options]="monthOptions"
        [emptyLabel]="'reporting.reservations.allMonths' | translate"
      />
      <bba-select
        class="status"
        data-testid="status-filter"
        [label]="'reporting.budgets.status' | translate"
        [control]="statusControl"
        [options]="statusOptions"
        [emptyLabel]="'reporting.budgets.allStatuses' | translate"
      />
    </bba-filters-bar>

    @if (canCreate && workable()) {
      <div class="reserve">
        <bba-card [heading]="'reporting.reservations.new.heading' | translate">
          <form class="new" data-testid="reserve-form" (submit)="$event.preventDefault(); create()">
            <bba-select
              class="field-month"
              data-testid="reserve-month"
              [label]="'reporting.reservations.month' | translate"
              [control]="reserveMonth"
              [options]="monthOptions"
            />
            <bba-combobox
              class="field-account"
              data-testid="reserve-account"
              [label]="'reporting.reservations.account' | translate"
              [control]="reserveAccount"
              [options]="accounts()"
              [hint]="'reporting.reservations.accountHint' | translate"
            />
            <bba-combobox
              class="field-center"
              data-testid="reserve-center"
              [label]="'reporting.reservations.costCenter' | translate"
              [control]="reserveCenter"
              [options]="centers()"
              [hint]="'reporting.reservations.optional' | translate"
            />
            <bba-combobox
              class="field-line"
              data-testid="reserve-line"
              [label]="'reporting.reservations.businessLine' | translate"
              [control]="reserveLine"
              [options]="lines()"
              [hint]="'reporting.reservations.optional' | translate"
            />
            <bba-money-input
              class="field-amount"
              data-testid="reserve-amount"
              [label]="'reporting.reservations.amount' | translate"
              [control]="reserveAmount"
            />
            <bba-field
              class="field-reference"
              data-testid="reserve-reference"
              [label]="'reporting.reservations.reference' | translate"
              [control]="reserveReference"
              [maxLength]="referenceLength"
              [hint]="'reporting.reservations.referenceHint' | translate"
            />
            @if (documentTypes().length > 0) {
              <bba-select
                class="field-document-type"
                data-testid="reserve-document-type"
                [label]="'reporting.reservations.documentType' | translate"
                [control]="reserveDocumentType"
                [options]="documentTypes()"
                [emptyLabel]="'reporting.reservations.noDocument' | translate"
              />
              @if (reserveDocumentType.value) {
                <bba-combobox
                  class="field-document"
                  data-testid="reserve-document"
                  [label]="'reporting.reservations.document' | translate"
                  [control]="reserveDocument"
                  [options]="documents()"
                />
              }
            }
            <bba-button
              type="submit"
              variant="filled"
              icon="lock"
              data-testid="reserve"
              [label]="'reporting.reservations.new.button' | translate"
              [loading]="creating()"
              [disabled]="!ready() || creating()"
            />
          </form>
          @if (failure(); as failed) {
            <div class="form-error" role="alert" data-testid="form-error">{{ failed.key | translate: failed.params }}</div>
          }
        </bba-card>

        <bba-card [heading]="'reporting.reservations.availability.heading' | translate">
          @if (availability(); as item) {
            <dl class="figures" data-testid="cell-availability">
              <div>
                <dt>{{ 'reporting.reservations.availability.authorized' | translate }}</dt>
                <dd data-testid="availability-authorized">Q {{ money(item.authorized) }}</dd>
              </div>
              <div>
                <dt>{{ 'reporting.reservations.availability.actual' | translate }}</dt>
                <dd data-testid="availability-actual">Q {{ money(item.actual) }}</dd>
              </div>
              <div>
                <dt>{{ 'reporting.reservations.availability.committed' | translate }}</dt>
                <dd data-testid="availability-committed">Q {{ money(item.committed) }}</dd>
              </div>
              <div>
                <dt>{{ 'reporting.reservations.availability.available' | translate }}</dt>
                <dd data-testid="availability-available">Q {{ money(item.available) }}</dd>
              </div>
            </dl>
            @if (availabilityState(item); as state) {
              <bba-status-tag
                data-testid="availability-state"
                [tone]="tone(state)"
                [label]="'reporting.budgetExecution.state.' + state | translate"
              />
            }
            @if (item.availableAfter !== null && item.availableAfter !== undefined) {
              <p class="text-secondary" data-testid="availability-after">
                {{ 'reporting.reservations.availability.after' | translate: { amount: money(item.availableAfter) } }}
              </p>
            }
            @if (item.warning; as warning) {
              <p class="warning" role="status" data-testid="availability-warning">
                {{ 'widgets.budgetHint.warning.' + warning | translate }}
              </p>
            }
          } @else {
            <p class="text-secondary" data-testid="availability-none">{{ 'reporting.reservations.availability.none' | translate }}</p>
          }
        </bba-card>
      </div>
    }

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'reporting.reservations.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (releaseFailure(); as failed) {
          <bba-banner tone="danger" data-testid="release-error">{{ failed.key | translate: failed.params }}</bba-banner>
        }
        @if (rows().length === 0) {
          @if (monthFilter() !== null || statusFilter() !== null) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="lock"
              [title]="'reporting.reservations.emptyTitle' | translate: { year: year() }"
              [body]="'reporting.reservations.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            [stickyFirstColumn]="true"
            data-testid="budget-reservations"
            [label]="'reporting.reservations.tableLabel' | translate: { year: year() }"
          >
            <thead>
              <tr>
                <th scope="col">{{ 'reporting.reservations.reference' | translate }}</th>
                <th scope="col">{{ 'reporting.reservations.month' | translate }}</th>
                <th scope="col" class="cell-col">{{ 'reporting.reservations.cell' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'reporting.reservations.document' | translate }}</th>
                <th scope="col" class="num">{{ 'reporting.reservations.amount' | translate }}</th>
                <th scope="col" class="num">{{ 'reporting.reservations.counted' | translate }}</th>
                <th scope="col">{{ 'reporting.budgets.status' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'reporting.budgets.createdBy' | translate }}</th>
                <th scope="col" class="actions">
                  <span class="sr-only">{{ 'reporting.reservations.actions' | translate }}</span>
                </th>
              </tr>
            </thead>
            <tbody>
              @for (item of rows(); track item.id) {
                <tr data-testid="budget-reservation" [attr.data-reference]="item.reference" [attr.data-status]="item.status">
                  <th scope="row" class="cell-nowrap">{{ item.reference }}</th>
                  <td class="cell-nowrap">{{ monthName(item.month) }}</td>
                  <td class="cell-col" data-testid="reservation-cell">
                    <span class="cell-account">{{ item.cell.account.code }} {{ item.cell.account.name }}</span>
                    <span class="cell-dimensions text-caption text-secondary">{{ cellDimensions(item) }}</span>
                  </td>
                  <td class="hide-xs cell-nowrap" data-testid="reservation-document">
                    @if (item.document; as document) {
                      {{ 'reporting.reservations.documentName.' + document.type | translate }} {{ document.number ?? '—' }}
                    } @else {
                      —
                    }
                  </td>
                  <td class="num cell-nowrap" data-testid="reservation-amount">{{ money(item.amount) }}</td>
                  <td class="num cell-nowrap" data-testid="reservation-counted">{{ money(item.counted) }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="reservation-status"
                      [tone]="statusTone(item.status)"
                      [label]="'reporting.reservations.status.' + item.status | translate"
                    />
                    @if (item.settled) {
                      <bba-status-tag
                        data-testid="reservation-settled"
                        tone="success"
                        [label]="'reporting.reservations.settled' | translate"
                      />
                    }
                  </td>
                  <td class="hide-xs">{{ item.createdBy.name ?? '—' }} · {{ instant(item.createdAt) }}</td>
                  <td class="actions">
                    @if (releasable(item)) {
                      <bba-button
                        variant="outlined"
                        icon="lock_open"
                        data-testid="release"
                        [label]="'reporting.reservations.release.button' | translate"
                        (clicked)="release(item)"
                      />
                    }
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
          @if (nextCursor() !== null) {
            <div>
              <bba-button
                variant="text"
                icon="expand_more"
                data-testid="more"
                [label]="'reporting.reservations.more' | translate"
                [loading]="more()"
                (clicked)="loadMore()"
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
    .year,
    .month {
      flex: 0 0 11rem;
    }
    .status {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .reserve {
      display: grid;
      grid-template-columns: minmax(0, 2fr) minmax(16rem, 1fr);
      gap: var(--space-4);
      align-items: start;
      @include bp.down(sm) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .new {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      gap: var(--space-3);
    }
    .field-month,
    .field-amount {
      flex: 0 0 11rem;
    }
    .field-account,
    .field-reference,
    .field-document {
      flex: 1 1 20rem;
    }
    .field-center,
    .field-line,
    .field-document-type {
      flex: 1 1 12rem;
    }
    .figures {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--space-2) var(--space-3);
      margin: 0 0 var(--space-3);
    }
    .figures dt {
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .figures dd {
      margin: 0;
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .warning {
      margin: 0;
      color: var(--warning);
      font-weight: var(--font-weight-semibold);
    }
    /* "anywhere" lets the column shrink to one letter per line; break only a word too long for its column, and keep a minimum. */
    .cell-col {
      min-width: 14rem;
      overflow-wrap: break-word;
    }
    .cell-account,
    .cell-dimensions {
      display: block;
    }
    .actions {
      text-align: right;
    }
  `
})
export class BudgetReservationsPage implements OnInit {
  readonly anio = input<string | undefined>();
  readonly mes = input<string | undefined>();
  readonly estado = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly coa = inject(CoaApi);
  private readonly dim = inject(DimApi);
  private readonly purchasing = inject(PurApi);
  private readonly payables = inject(PayApi);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly toast = inject(ToastService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);

  private readonly today = todayInGuatemala();
  protected readonly canCreate = this.session.can('budget_reservation.create');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly reservations = signal<BudgetReservationResponse[]>([]);
  protected readonly nextCursor = signal<string | null>(null);
  protected readonly more = signal(false);
  protected readonly creating = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly releaseFailure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly accounts = signal<ComboOption[]>([]);
  protected readonly centers = signal<ComboOption[]>([]);
  protected readonly lines = signal<ComboOption[]>([]);
  protected readonly documents = signal<ComboOption[]>([]);
  protected readonly availability = signal<AvailabilityItem | null>(null);
  private readonly createKey = new IdempotencyKey();
  private generation = 0;
  private availabilityRun = 0;
  protected readonly referenceLength = REFERENCE_LENGTH;

  protected readonly years: SelectOption[] = yearChoices(this.today).map((year) => ({ value: String(year), label: String(year) }));
  protected readonly yearControl = new FormControl<string | null>(null);
  protected readonly monthControl = new FormControl<string | null>(null);
  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly monthOptions: SelectOption[] = Array.from({ length: 12 }, (_, index) => ({
    value: String(index + 1),
    label: this.translate.instant(`reporting.month.${index + 1}`) as string
  }));
  protected readonly statusOptions: SelectOption[] = RESERVATION_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`reporting.reservations.status.${value}`) as string
  }));

  protected readonly reserveMonth = new FormControl<string | null>(String(startMonth(Number(this.today.slice(0, 4)), this.today)));
  protected readonly reserveAccount = new FormControl<string | null>(null, Validators.required);
  protected readonly reserveCenter = new FormControl<string | null>(null);
  protected readonly reserveLine = new FormControl<string | null>(null);
  protected readonly reserveAmount = new FormControl<number | null>(null, [
    Validators.required,
    Validators.min(1),
    Validators.max(MAX_AMOUNT)
  ]);
  protected readonly reserveReference = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(REFERENCE_LENGTH), Validators.pattern(/\S/)]
  });
  protected readonly reserveDocumentType = new FormControl<string | null>(null);
  protected readonly reserveDocument = new FormControl<string | null>(null);
  private readonly draftVersion = signal(0);

  protected readonly documentTypes = signal<SelectOption[]>([]);

  protected readonly year = computed(() => yearOf(this.anio(), this.today));
  protected readonly monthFilter = computed(() => monthOf(this.mes()));
  protected readonly statusFilter = computed(() => statusOf(this.estado()));
  protected readonly workable = computed(() => workableYear(this.year(), this.today));
  protected readonly rows = computed(() => this.reservations());
  protected readonly ready = computed(() => {
    this.draftVersion();
    return draftReady(this.draft());
  });

  constructor() {
    // The form's month follows the year asked: the current month inside the current year, else January.
    effect(() => {
      const month = startMonth(this.year(), this.today);
      untracked(() => this.reserveMonth.setValue(String(month)));
    });
    effect(() => {
      this.anio();
      this.mes();
      this.estado();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.yearControl.setValue(String(this.year()), { emitEvent: false });
    this.monthControl.setValue(this.monthFilter() === null ? null : String(this.monthFilter()), { emitEvent: false });
    this.statusControl.setValue(this.statusFilter(), { emitEvent: false });
    this.yearControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((year) => this.navigate({ anio: year }));
    this.monthControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((month) => this.navigate({ mes: month }));
    this.statusControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((status) => this.navigate({ estado: status }));
    if (!this.canCreate) return;
    void this.loadChoices();
    const changes = merge(
      this.reserveMonth.valueChanges,
      this.reserveAccount.valueChanges,
      this.reserveCenter.valueChanges,
      this.reserveLine.valueChanges,
      this.reserveAmount.valueChanges,
      this.reserveReference.valueChanges,
      this.reserveDocumentType.valueChanges,
      this.reserveDocument.valueChanges
    );
    changes.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.draftVersion.update((n) => n + 1));
    // The cell's available budget beside the form (UC-REP-040), asked a moment after the last change.
    merge(
      this.reserveMonth.valueChanges,
      this.reserveAccount.valueChanges,
      this.reserveCenter.valueChanges,
      this.reserveLine.valueChanges,
      this.reserveAmount.valueChanges
    )
      .pipe(debounceTime(350), takeUntilDestroyed(this.destroy))
      .subscribe(() => void this.loadAvailability());
    this.reserveDocumentType.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((type) => {
      this.reserveDocument.setValue(null);
      this.documents.set([]);
      if (type) void this.loadDocuments(type as ReservationDocument);
    });
  }

  protected tone(state: NonNullable<AvailabilityItem['state']>) {
    return HINT_TONES[state];
  }

  protected statusTone(status: string) {
    return RESERVATION_TONE[status as ReservationStatus] ?? 'neutral';
  }

  protected money(cents: number | null | undefined): string {
    return formatMoney(cents ?? 0);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected monthName(month: number): string {
    return this.translate.instant(`reporting.month.${month}`) as string;
  }

  /** "centro de costo · línea de negocio" under the account (REP-02), the unassigned ones said in words. */
  protected cellDimensions(item: BudgetReservationResponse): string {
    const none = this.translate.instant('reporting.reservations.unassigned') as string;
    return `${item.cell.costCenter?.code ?? none} · ${item.cell.businessLine?.code ?? none}`;
  }

  /** The state of the cell once the typed amount is added when there is one (UC-REP-040), else the cell's now. */
  protected availabilityState(item: AvailabilityItem): NonNullable<AvailabilityItem['state']> | null {
    return item.stateAfter ?? item.state ?? null;
  }

  protected releasable(item: BudgetReservationResponse): boolean {
    return mayRelease(item, this.session.me()?.user.id ?? null, (code) => this.session.can(code));
  }

  protected clearFilters(): void {
    this.monthControl.setValue(null, { emitEvent: false });
    this.statusControl.setValue(null, { emitEvent: false });
    this.navigate({ mes: null, estado: null });
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private query() {
    const month = this.monthFilter();
    const status = this.statusFilter();
    // `size` and `cursor` are the API's page parameters (API_CONVENTIONS); the operation does not declare them in the contract.
    return { year: this.year(), ...(month ? { month } : {}), ...(status ? { status } : {}), size: SIZE } as { year: number };
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    this.releaseFailure.set(null);
    try {
      const answer = await firstValueFrom(this.api.listBudgetReservations({ query: this.query() }));
      if (generation !== this.generation) return;
      this.reservations.set(answer.items);
      this.nextCursor.set(answer.page.hasNext ? (answer.page.nextCursor ?? null) : null);
      this.load.set({ state: 'ready' });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async loadMore(): Promise<void> {
    const cursor = this.nextCursor();
    if (!cursor || this.more()) return;
    this.more.set(true);
    try {
      const answer = await firstValueFrom(this.api.listBudgetReservations({ query: { ...this.query(), cursor } as { year: number } }));
      this.reservations.update((rows) => [...rows, ...answer.items]);
      this.nextCursor.set(answer.page.hasNext ? (answer.page.nextCursor ?? null) : null);
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    } finally {
      this.more.set(false);
    }
  }

  private draft(): ReservationDraft {
    const type = this.reserveDocumentType.value;
    return {
      year: this.year(),
      month: monthOf(this.reserveMonth.value ?? undefined),
      accountId: this.reserveAccount.value,
      costCenterId: this.reserveCenter.value,
      businessLineId: this.reserveLine.value,
      amount: this.reserveAmount.value,
      reference: this.reserveReference.value,
      documentType: type && (RESERVATION_DOCUMENTS as readonly string[]).includes(type) ? (type as ReservationDocument) : null,
      documentId: type ? this.reserveDocument.value : null
    };
  }

  /** "Reservar" (UC-REP-042): one `Idempotency-Key` per intention, renewed once the reservation exists. */
  protected async create(): Promise<void> {
    const draft = this.draft();
    if (this.creating() || !draftReady(draft)) return;
    this.creating.set(true);
    this.failure.set(null);
    try {
      const created = await firstValueFrom(
        this.api.createBudgetReservation({ header: { 'Idempotency-Key': this.createKey.current() } }, reservationBody(draft))
      );
      this.createKey.renew();
      this.toast.success('reporting.reservations.done.created', { reference: created.reference });
      this.reserveReference.setValue('');
      this.reserveAmount.setValue(null);
      this.reserveDocumentType.setValue(null);
      await this.reload();
      void this.loadAvailability();
    } catch (error) {
      const failed = toApiError(error);
      const params: Record<string, unknown> = { ...failed.params };
      if (failed.code === 'REP_BUDGET_RESERVATION_CELL_INVALID' && typeof params['reason'] === 'string') {
        params['reason'] = this.translate.instant(`reporting.reservations.cellReason.${params['reason']}`) as string;
      }
      this.failure.set({ key: errorKey(failed.code), params });
    } finally {
      this.creating.set(false);
    }
  }

  /** "Liberar" (UC-REP-043): asks first; the list is read again, a refusal is said in the dialog. */
  protected async release(item: BudgetReservationResponse): Promise<void> {
    this.releaseFailure.set(null);
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'reporting.reservations.release.title',
        message: 'reporting.reservations.release.message',
        params: { reference: item.reference, amount: formatMoney(item.amount) },
        tone: 'warn',
        confirmLabel: 'reporting.reservations.release.confirm',
        cancelLabel: 'reporting.reservations.release.keep',
        icon: 'lock_open',
        refresh: () => this.reload(),
        action: async () => {
          await firstValueFrom(this.api.releaseBudgetReservation({ path: { id: item.id }, header: { 'If-Match': `"${item.version}"` } }));
        }
      })
    );
    // After a success the confirmation has already read the list again.
    if (confirmed) this.toast.success('reporting.reservations.done.released', { reference: item.reference });
    else await this.reload();
    void this.loadAvailability();
  }

  /** The cell's available budget in the month asked, with the typed amount when there is one (UC-REP-040). */
  private async loadAvailability(): Promise<void> {
    const draft = this.draft();
    const run = ++this.availabilityRun;
    if (!draft.accountId || draft.month === null) {
      this.availability.set(null);
      return;
    }
    try {
      const answer = await firstValueFrom(
        this.api.getBudgetAvailability({
          query: {
            year: draft.year,
            month: draft.month,
            cell: [
              cellParam(
                { accountId: draft.accountId, costCenterId: draft.costCenterId, businessLineId: draft.businessLineId },
                draft.amount
              )
            ]
          }
        })
      );
      if (run !== this.availabilityRun) return;
      const item = answer.items[0];
      this.availability.set(item && hintOf(item) ? item : null);
    } catch {
      if (run === this.availabilityRun) this.availability.set(null);
    }
  }

  private async loadChoices(): Promise<void> {
    const types: SelectOption[] = [];
    const text = (type: ReservationDocument) => this.translate.instant(`reporting.reservations.documentName.${type}`) as string;
    if (this.session.can('purchase_order.read')) types.push({ value: 'PURCHASE_ORDER', label: text('PURCHASE_ORDER') });
    if (this.session.can('supplier_invoice.read')) types.push({ value: 'SUPPLIER_INVOICE', label: text('SUPPLIER_INVOICE') });
    this.documentTypes.set(types);
    if (this.session.can('dimension.read')) {
      try {
        const values = await loadDimensionOptions(this.dim);
        this.centers.set([...values['cost-centers']]);
        this.lines.set([...values['business-lines']]);
      } catch {
        // The pickers stay empty: "Sin asignar".
      }
    }
    if (!this.session.can('account.read')) return;
    try {
      const options: ComboOption[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.coa.listAccounts({ query: { family: [...DEBIT_FAMILIES], page, size: PAGE } }));
        for (const account of answer.items) {
          if (account.role === 'POSTING' && account.status === 'ACTIVE')
            options.push({ value: account.id, code: account.code, label: account.name });
        }
        if (!answer.page.hasNext) break;
      }
      this.accounts.set(options);
    } catch {
      this.accounts.set([]);
    }
  }

  /** The documents a reservation may be for: orders waiting to be invoiced and invoices waiting to post (UC-REP-042). */
  private async loadDocuments(type: ReservationDocument): Promise<void> {
    try {
      if (type === 'PURCHASE_ORDER') {
        const answer = await firstValueFrom(
          this.purchasing.listPurchaseOrders({ query: { status: ['APROBADA', 'FACTURADA_PARCIAL'], size: PAGE, sort: '-orderDate' } })
        );
        if (this.reserveDocumentType.value !== type) return;
        this.documents.set(answer.items.map((order) => ({ value: order.id, code: order.number, label: order.supplier.legalName })));
      } else {
        const answer = await firstValueFrom(
          this.payables.listSupplierInvoices({ query: { status: ['PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA'], size: PAGE } })
        );
        if (this.reserveDocumentType.value !== type) return;
        this.documents.set(answer.items.map((invoice) => ({ value: invoice.id, code: invoice.number, label: invoice.supplier.legalName })));
      }
    } catch {
      this.documents.set([]);
    }
  }
}
