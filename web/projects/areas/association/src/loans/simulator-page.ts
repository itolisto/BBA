import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { LoanInstalmentResponse, LoanProductResponse, LoanSimulationRequest, LoanSimulationResponse, RatesResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { type ApiError, FileDownload, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  type KeyValueItem,
  KeyValueComponent,
  MoneyInputComponent,
  PrintHeaderComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, map, startWith } from 'rxjs';
import { bpsToPercent, parsePercent } from '../members/member-rules';
import {
  DAY_BASES,
  GLOSSARY_TERMS,
  INSTALMENT_METHODS,
  LOAN_POLICIES,
  type LoanPolicy,
  VEHICLE_NOTE_MAX,
  type RequestErrors,
  type SimulatorValues,
  bandOf,
  buildRequest,
  canonical,
  dayMonthText,
  isSimulationDate,
  isSinglePayment,
  productOf,
  rateHint,
  seasonOf,
  termRange
} from './loan-rules';
import { QuoteDialog, type QuoteDialogData } from './quote-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready' };
interface Shown {
  readonly request: LoanSimulationRequest;
  readonly plan: LoanSimulationResponse;
}

const XLSX = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';

/** The form's control names for the fields the server names differently (`termMonths`, `freeRateBps`). */
const CONTROL_OF: Record<string, string> = { termMonths: 'term', freeRateBps: 'freeRate' };

/**
 * "Simulador de préstamos" (UC-ASO-030, UC-ASO-031, UC-ASO-032): the plan a loan would have for a product, an amount, a date, a term
 * and a method, with the rate the policy gives (the tariff, the vehicle exception with its note, or a free rate for simulating only).
 * Nothing is stored. Every figure comes from the server: the plan, the totals, the XLSX (the same body, computed again) and the print
 * view, which is this page's own print layout ("Imprimir / PDF", ADR-0024: the PDF is the browser's, never the server's). An
 * instalment but the last may be changed in its cell: the server recomputes and the last one absorbs the difference (BR-ASO-013).
 */
@Component({
  selector: 'bba-simulator-page',
  imports: [
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    CardComponent,
    DateInputComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FieldComponent,
    KeyValueComponent,
    MoneyInputComponent,
    PrintHeaderComponent,
    ReasonComponent,
    SelectComponent,
    SpinnerComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-print-header
      [title]="(isNew() ? 'association.simulator.titleNew' : 'association.simulator.title') | translate"
      [subtitle]="(isNew() ? 'association.simulator.subtitleNew' : 'association.simulator.subtitle') | translate"
      [printTitle]="'association.simulator.printTitle' | translate"
      [label]="'association.simulator.print' | translate"
      [cut]="cut()"
      [printable]="!!shown()"
    >
      <bba-button
        actions
        variant="outlined"
        icon="download"
        data-testid="download-xlsx"
        [label]="'association.simulator.xlsx' | translate"
        [loading]="exporting()"
        [disabled]="!shown() || running()"
        (clicked)="download()"
      />
      @if (session.can('association_loan.create')) {
        <bba-reason actions data-testid="save-reason" [text]="shown() ? null : 'association.simulator.saveReason'" />
      }
      @if (session.can('association_loan.create')) {
        <bba-button
          actions
          variant="filled"
          icon="request_quote"
          data-testid="save-as-request"
          [label]="'association.simulator.saveRequest' | translate"
          [disabled]="!shown() || running()"
          (clicked)="saveAsRequest()"
        />
      }
    </bba-print-header>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner class="no-print" [label]="'association.simulator.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state class="no-print" [error]="$any(load()).error" (retry)="loadProducts()" />
      }
      @default {
        <bba-card class="no-print" [heading]="'association.simulator.form.heading' | translate">
          <form [formGroup]="form" (ngSubmit)="simulate()" novalidate data-testid="simulator-form">
            <div class="grid">
              <bba-select
                data-testid="sim-product"
                [label]="'association.simulator.form.product' | translate"
                [control]="form.controls.product"
                [options]="productOptions()"
              />
              <bba-money-input
                name="amount"
                data-testid="sim-amount"
                [label]="'association.simulator.form.amount' | translate"
                [control]="form.controls.amount"
              />
              <bba-date-input
                name="disbursedOn"
                data-testid="sim-disbursed"
                [label]="'association.simulator.form.disbursedOn' | translate"
                [hint]="seasonHint()"
                [control]="form.controls.disbursedOn"
              />
              @if (single()) {
                <bba-date-input
                  name="maturity"
                  data-testid="sim-maturity"
                  [label]="'association.simulator.form.maturity' | translate"
                  [hint]="maturityHint()"
                  [control]="form.controls.maturity"
                />
                <bba-select
                  data-testid="sim-daybase"
                  [label]="'association.simulator.form.dayBase' | translate"
                  [control]="form.controls.dayBase"
                  [options]="dayBaseOptions()"
                />
              } @else {
                <bba-field
                  name="term"
                  inputMode="numeric"
                  data-testid="sim-term"
                  [label]="'association.simulator.form.term' | translate"
                  [hint]="termHint()"
                  [control]="form.controls.term"
                  [maxLength]="3"
                />
                <bba-select
                  data-testid="sim-method"
                  [label]="'association.simulator.form.method' | translate"
                  [control]="form.controls.method"
                  [options]="methodOptions()"
                />
                @if (form.controls.method.value === 'PLAN_VARIABLE') {
                  <bba-money-input
                    name="fee"
                    data-testid="sim-fee"
                    [label]="'association.simulator.form.fee' | translate"
                    [hint]="'association.simulator.form.feeHint' | translate"
                    [control]="form.controls.fee"
                  />
                }
              }
              <bba-select
                data-testid="sim-policy"
                [label]="'association.simulator.form.policy' | translate"
                [control]="form.controls.policy"
                [options]="policyOptions"
              />
              @if (policy() === 'VEHICULO') {
                <bba-field
                  name="vehicleNote"
                  data-testid="sim-vehicle-note"
                  [multiline]="true"
                  [label]="'association.simulator.form.vehicleNote' | translate"
                  [hint]="'association.simulator.form.vehicleHint' | translate"
                  [control]="form.controls.vehicleNote"
                  [maxLength]="vehicleNoteMax"
                />
              }
              @if (policy() === 'LIBRE') {
                <bba-field
                  name="freeRate"
                  inputMode="decimal"
                  data-testid="sim-free-rate"
                  [label]="'association.simulator.form.freeRate' | translate"
                  [hint]="'association.simulator.form.freeRateHint' | translate"
                  [control]="form.controls.freeRate"
                />
              }
            </div>
            @if (productNote(); as note) {
              <p class="text-secondary note" data-testid="product-note">{{ note }}</p>
            }
            @if (hint(); as hint) {
              <p class="hint" role="status" data-testid="rate-hint" [attr.data-kind]="hint.kind">
                <mat-icon aria-hidden="true">{{ hint.kind === 'UNDEFINED' ? 'warning' : 'info' }}</mat-icon>
                <span>{{ hint.text }}</span>
              </p>
            }
            @if (failure(); as failure) {
              <div class="form-error" role="alert" data-testid="sim-error">
                <mat-icon aria-hidden="true">error</mat-icon>
                <span>{{ failure.key | translate: failure.params }}</span>
              </div>
            }
            <div class="actions">
              <bba-button
                type="submit"
                variant="filled"
                icon="request_quote"
                data-testid="simulate"
                [label]="'association.simulator.run' | translate"
                [loading]="running()"
              />
            </div>
          </form>
        </bba-card>

        @if (!shown()) {
          <bba-empty-state
            class="no-print"
            icon="request_quote"
            data-testid="sim-empty"
            [title]="'association.simulator.emptyTitle' | translate"
            [body]="'association.simulator.emptyBody' | translate"
          />
        }
        @if (shown(); as shown) {
          @if (stale()) {
            <bba-banner class="no-print" tone="warning" data-testid="sim-stale">{{ 'association.simulator.stale' | translate }}</bba-banner>
          }
          <bba-card class="no-print" [heading]="'association.simulator.result.heading' | translate" data-testid="sim-result">
            <bba-key-value data-testid="sim-summary" [items]="summary()" />
            @if (editable()) {
              <p class="text-secondary note">{{ 'association.simulator.plan.editNote' | translate }}</p>
            }
            <bba-table data-testid="plan" [stickyFirstColumn]="true" [label]="'association.simulator.plan.label' | translate">
              <thead>
                <tr>
                  <th scope="col" class="num">{{ 'association.simulator.plan.number' | translate }}</th>
                  <th scope="col">{{ 'association.simulator.plan.dueOn' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'association.simulator.plan.opening' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.simulator.plan.payment' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.simulator.plan.interest' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.simulator.plan.capital' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.simulator.plan.closing' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (row of shown.plan.instalments; track row.number; let index = $index) {
                  <tr [attr.data-number]="row.number">
                    <th scope="row" class="num">{{ row.number }}</th>
                    <td class="cell-nowrap" data-testid="plan-due">{{ day(row.dueOn) }}</td>
                    <td class="num hide-sm" data-testid="plan-opening">{{ money(row.opening) }}</td>
                    <td class="num cell" data-testid="plan-payment-cell">
                      @if (editable() && index < shown.plan.instalments.length - 1) {
                        <bba-money-input
                          [attr.data-testid]="'plan-payment-' + row.number"
                          [label]="'association.simulator.plan.payment' | translate"
                          [ariaLabel]="
                            'association.simulator.plan.paymentOf' | translate: { number: row.number, count: shown.plan.instalments.length }
                          "
                          [control]="payments()[index]"
                          (focusout)="commit(row, index)"
                          (keydown.enter)="$event.preventDefault(); commit(row, index)"
                        />
                      } @else {
                        <span data-testid="plan-payment">{{ money(row.payment) }}</span>
                      }
                    </td>
                    <td class="num" data-testid="plan-interest">{{ money(row.interest) }}</td>
                    <td class="num" data-testid="plan-capital">{{ money(row.capital) }}</td>
                    <td class="num" data-testid="plan-closing">{{ money(row.closing) }}</td>
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr data-testid="plan-totals">
                  <th scope="row" colspan="3">{{ 'association.simulator.plan.totals' | translate }}</th>
                  <td class="num" data-testid="total-payments">{{ money(shown.plan.totals.payments) }}</td>
                  <td class="num" data-testid="total-interest">{{ money(shown.plan.totals.interest) }}</td>
                  <td class="num" data-testid="total-capital">{{ money(shown.plan.totals.capital) }}</td>
                  <td></td>
                </tr>
              </tfoot>
            </bba-table>
          </bba-card>

          <section class="print-only" data-testid="print-view">
            <bba-key-value data-testid="print-summary" [items]="printSummary()" />
            <bba-table data-testid="print-plan" [label]="'association.simulator.plan.label' | translate">
              <thead>
                <tr>
                  <th scope="col" class="num">{{ 'association.simulator.plan.number' | translate }}</th>
                  <th scope="col">{{ 'association.simulator.plan.dueOn' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.simulator.plan.opening' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.simulator.plan.payment' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.simulator.plan.interest' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.simulator.plan.capital' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.simulator.plan.closing' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (row of shown.plan.instalments; track row.number) {
                  <tr>
                    <th scope="row" class="num">{{ row.number }}</th>
                    <td>{{ day(row.dueOn) }}</td>
                    <td class="num">{{ money(row.opening) }}</td>
                    <td class="num" data-testid="print-payment">{{ money(row.payment) }}</td>
                    <td class="num">{{ money(row.interest) }}</td>
                    <td class="num">{{ money(row.capital) }}</td>
                    <td class="num">{{ money(row.closing) }}</td>
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr data-testid="print-totals">
                  <th scope="row" colspan="3">{{ 'association.simulator.plan.totals' | translate }}</th>
                  <td class="num" data-testid="print-total-payments">{{ money(shown.plan.totals.payments) }}</td>
                  <td class="num" data-testid="print-total-interest">{{ money(shown.plan.totals.interest) }}</td>
                  <td class="num" data-testid="print-total-capital">{{ money(shown.plan.totals.capital) }}</td>
                  <td></td>
                </tr>
              </tfoot>
            </bba-table>
          </section>
        }

        <div class="no-print disclosure">
          <button
            type="button"
            class="toggle"
            data-testid="glossary-toggle"
            [attr.aria-expanded]="glossaryOpen()"
            aria-controls="simulator-glossary"
            (click)="glossaryOpen.set(!glossaryOpen())"
          >
            <mat-icon aria-hidden="true">{{ glossaryOpen() ? 'expand_more' : 'chevron_right' }}</mat-icon>
            <span>{{ 'association.simulator.glossary.title' | translate }}</span>
          </button>
          @if (glossaryOpen()) {
            <div id="simulator-glossary" class="panel" data-testid="glossary">
              <bba-table [label]="'association.simulator.glossary.title' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'association.simulator.glossary.term' | translate }}</th>
                    <th scope="col">{{ 'association.simulator.glossary.meaning' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (term of glossaryTerms; track term) {
                    <tr [attr.data-term]="term">
                      <th scope="row">{{ 'association.simulator.glossary.' + term + '.term' | translate }}</th>
                      <td>{{ 'association.simulator.glossary.' + term + '.meaning' | translate }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            </div>
          }
        </div>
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
    form {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 15rem), 1fr));
      gap: var(--space-3);
    }
    .note {
      margin: 0;
    }
    .hint {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      margin: 0;
    }
    .hint[data-kind='UNDEFINED'] {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .num {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .cell {
      min-width: 9rem;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
    .toggle {
      all: unset;
      display: inline-flex;
      align-items: center;
      gap: var(--space-1);
      cursor: pointer;
      color: var(--accent-text);
      font-weight: var(--font-weight-semibold);
      &:focus-visible {
        outline: 2px solid var(--focus-ring);
        outline-offset: 2px;
        border-radius: var(--radius-sm);
      }
    }
    .panel {
      margin-top: var(--space-3);
    }
    bba-key-value {
      margin-bottom: var(--space-3);
    }
  `
})
export class SimulatorPage {
  /** `?nueva=si`: opened from "Nueva solicitud" (the page then says its job is the request). */
  readonly nueva = input<string | undefined>();
  /** `?socio=<id>`: the member the new request is for. */
  readonly socio = input<string | undefined>();
  protected readonly isNew = computed(() => this.nueva() === 'si');

  private readonly api = inject(AsoApi);
  private readonly files = inject(FileDownload);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly dialog = inject(MatDialog);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly products = signal<readonly LoanProductResponse[]>([]);
  private readonly rates = signal<RatesResponse | null>(null);
  protected readonly shown = signal<Shown | null>(null);
  private readonly overrides = signal<ReadonlyMap<number, number>>(new Map());
  protected readonly payments = signal<FormControl<number | null>[]>([]);
  protected readonly running = signal(false);
  protected readonly exporting = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly glossaryOpen = signal(false);
  protected readonly glossaryTerms = GLOSSARY_TERMS;
  protected readonly vehicleNoteMax = VEHICLE_NOTE_MAX;
  private ratesGeneration = 0;

  protected readonly form = new FormGroup({
    product: new FormControl<string | null>('FINANCIAMIENTO'),
    amount: new FormControl<number | null>(null),
    disbursedOn: new FormControl(todayInGuatemala(), { nonNullable: true }),
    term: new FormControl('24', { nonNullable: true }),
    method: new FormControl<string | null>('ANTICIPADA'),
    fee: new FormControl<number | null>(null),
    policy: new FormControl<string | null>('TARIFARIO'),
    vehicleNote: new FormControl('', { nonNullable: true }),
    freeRate: new FormControl('', { nonNullable: true }),
    maturity: new FormControl('', { nonNullable: true }),
    dayBase: new FormControl<string | null>('365')
  });
  private readonly values = toSignal(
    this.form.valueChanges.pipe(
      startWith(null),
      map((): SimulatorValues => this.form.getRawValue())
    ),
    { initialValue: this.form.getRawValue() }
  );

  protected readonly product = computed(() => productOf(this.products(), this.values().product));
  protected readonly single = computed(() => isSinglePayment(this.product()));
  protected readonly policy = computed<LoanPolicy>(() => {
    const policy = this.values().policy;
    return (LOAN_POLICIES as readonly string[]).includes(policy ?? '') ? (policy as LoanPolicy) : 'TARIFARIO';
  });
  protected readonly editable = computed(() => (this.shown()?.plan.termMonths ?? null) !== null);
  protected readonly stale = computed(() => {
    const shown = this.shown();
    if (!shown) return false;
    const built = buildRequest(this.values(), this.products(), this.overrides());
    return !built.ok || canonical(built.body) !== canonical(shown.request);
  });

  protected readonly productOptions = computed<SelectOption[]>(() =>
    this.products().map((item) => ({ value: item.product, label: this.text(`product.${item.product}`) }))
  );
  protected readonly methodOptions = computed<SelectOption[]>(() =>
    (this.product()?.methods ?? INSTALMENT_METHODS).map((value) => ({ value, label: this.text(`method.${value}`) }))
  );
  protected readonly dayBaseOptions = computed<SelectOption[]>(() =>
    (this.product()?.dayBases?.map(String) ?? [...DAY_BASES]).map((value) => ({ value, label: this.text(`dayBase.${value}`) }))
  );
  protected readonly policyOptions: SelectOption[] = LOAN_POLICIES.map((value) => ({ value, label: this.text(`policy.${value}`) }));

  protected readonly termHint = computed(() => {
    const range = termRange(this.product());
    return range ? (this.translate.instant('association.simulator.form.termHint', range) as string) : null;
  });
  protected readonly seasonHint = computed(() => {
    const months = seasonOf(this.product());
    return months.length === 0
      ? null
      : (this.translate.instant('association.simulator.form.seasonHint', { months: this.monthsText(months) }) as string);
  });
  protected readonly maturityHint = computed(() => {
    const day = dayMonthText(this.product()?.defaultMaturity);
    return day === '' ? null : (this.translate.instant('association.simulator.form.maturityHint', { day }) as string);
  });
  protected readonly productNote = computed(() => {
    const product = this.product();
    if (!product) return null;
    // The instalment products' term range is the hint under "Plazo" already: only the single-payment note adds something.
    if (!isSinglePayment(product)) return null;
    return this.translate.instant('association.simulator.productNote.SINGLE_PAYMENT', {
      months: this.monthsText(seasonOf(product)),
      maturity: dayMonthText(product.defaultMaturity),
      bases: (product.dayBases ?? []).join(' / ')
    }) as string;
  });

  /** The rate hint under the form (UC-ASO-030, step 4): the rate in force for the band and the date, none yet, or a free rate. */
  protected readonly hint = computed<{ kind: string; text: string } | null>(() => {
    const values = this.values();
    const policy = this.policy();
    const free = policy === 'LIBRE' ? parsePercent(values.freeRate) : undefined;
    const found = rateHint(policy, bandOf(policy, values.amount), this.rates(), typeof free === 'number' ? free : null);
    switch (found.kind) {
      case 'FREE':
        return {
          kind: found.kind,
          text: this.translate.instant(
            found.bps === null ? 'association.simulator.hint.free' : 'association.simulator.hint.freeValue',
            found.bps === null ? {} : { rate: bpsToPercent(found.bps) }
          ) as string
        };
      case 'RATE':
        return {
          kind: found.kind,
          text: this.translate.instant('association.simulator.hint.rate', {
            band: this.translate.instant(`association.rates.band.${found.band}`),
            date: formatDate(this.rates()?.date ?? values.disbursedOn),
            rate: bpsToPercent(found.bps)
          }) as string
        };
      case 'UNDEFINED':
        return { kind: found.kind, text: this.translate.instant('association.simulator.hint.undefined') as string };
      default:
        return null;
    }
  });

  protected readonly summary = computed<KeyValueItem[]>(() => this.summaryItems(true));
  /** The same facts for paper: no test ids, which the screen's own already hold. */
  protected readonly printSummary = computed<KeyValueItem[]>(() => this.summaryItems(false));

  private summaryItems(testIds: boolean): KeyValueItem[] {
    const shown = this.shown();
    if (!shown) return [];
    const plan = shown.plan;
    const items: KeyValueItem[] = [
      { label: this.text('result.product'), value: this.text(`product.${plan.product}`) },
      { label: this.text('result.amount'), value: this.money(plan.amount) },
      {
        label: this.text('result.rate'),
        value: `${bpsToPercent(plan.rateBps)} %`,
        tag: {
          tone: plan.formalisable ? 'success' : 'warning',
          label: this.text(plan.formalisable ? 'result.formalisable' : 'result.notFormalisable'),
          testId: testIds ? 'sim-formalisable' : undefined
        }
      },
      { label: this.text('result.source'), value: this.text(`result.${plan.rateSource}`) },
      { label: this.text('result.method'), value: this.text(`method.${plan.method}`) },
      { label: this.text('result.policy'), value: this.text(`policy.${plan.policy}`) },
      { label: this.text('result.disbursedOn'), value: formatDate(plan.disbursedOn) }
    ];
    if (plan.termMonths != null)
      items.push({
        label: this.text('result.term'),
        value: this.translate.instant('association.simulator.result.termValue', { count: plan.termMonths }) as string
      });
    items.push({ label: this.text('result.maturity'), value: formatDate(plan.maturity) });
    if (plan.dayBase != null) items.push({ label: this.text('result.dayBase'), value: this.text(`dayBase.${plan.dayBase}`) });
    return items;
  }

  /** What the printed heading adds under the document's name. */
  protected readonly cut = computed(() => {
    const plan = this.shown()?.plan;
    return plan ? `${this.text(`product.${plan.product}`)} · ${this.money(plan.amount)} · ${formatDate(plan.disbursedOn)}` : '';
  });

  constructor() {
    this.form.controls.product.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.onProduct());
    // Changing the method recomputes a plan already on screen (UC-ASO-030, TC-ASO-030-19): the instalments the user changed go.
    this.form.controls.method.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
      if (this.shown() && !this.running()) void this.simulate();
    });
    // The rates are read at the disbursement date: the hint follows it.
    const date = computed(() => (isSimulationDate(this.values().disbursedOn) ? this.values().disbursedOn : null));
    effect(() => {
      const at = date();
      untracked(() => void this.loadRates(at));
    });
    void this.loadProducts();
  }

  protected async loadProducts(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listAssociationLoanProducts());
      this.products.set(answer.items);
      this.load.set({ state: 'ready' });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private async loadRates(at: string | null): Promise<void> {
    const generation = ++this.ratesGeneration;
    if (!at) {
      this.rates.set(null);
      return;
    }
    try {
      const rates = await firstValueFrom(this.api.getAssociationRates({ query: { date: at } }));
      if (generation === this.ratesGeneration) this.rates.set(rates);
    } catch {
      // The hint is a courtesy: the server's answer to "Simular" is the one that counts.
      if (generation === this.ratesGeneration) this.rates.set(null);
    }
  }

  /** Another product: its own default term and method, and the fields it does not take cleared. */
  private onProduct(): void {
    // The control's own change comes before the form's: read the product from the control, not from `values`.
    const product = productOf(this.products(), this.form.controls.product.value);
    if (!product) return;
    const quiet = { emitEvent: false };
    if (isSinglePayment(product)) {
      this.form.patchValue({ method: 'UNICO', term: '', fee: null, maturity: '', dayBase: '365' }, quiet);
    } else {
      const range = termRange(product);
      const term = range ? Math.min(range.max, Math.max(range.min, product.product === 'FINANCIAMIENTO' ? 24 : 6)) : 12;
      const current = this.form.controls.method.value;
      this.form.patchValue(
        { term: String(term), method: current && current !== 'UNICO' ? current : 'ANTICIPADA', maturity: '', dayBase: '365' },
        quiet
      );
    }
    this.form.updateValueAndValidity();
  }

  protected async simulate(): Promise<void> {
    if (this.running()) return;
    this.form.markAllAsTouched();
    const built = buildRequest(this.form.getRawValue(), this.products());
    if (!built.ok) {
      this.showFieldErrors(built.errors);
      return;
    }
    await this.execute(built.body);
  }

  /** The plan with one more instalment changed (or one back to the calculated): the same request with the new overrides. */
  protected async commit(row: LoanInstalmentResponse, index: number): Promise<void> {
    const current = this.shown();
    const control = this.payments()[index];
    if (!current || !control || this.running()) return;
    const next = new Map(this.overrides());
    if (control.value === null || control.invalid) {
      // Emptied or not an amount: back to the calculated instalment.
      if (!next.delete(row.number)) {
        control.setValue(row.payment);
        return;
      }
    } else if (control.value === row.payment) {
      return;
    } else {
      next.set(row.number, control.value);
    }
    const { customInstalments: _previous, ...request } = current.request;
    const custom = [...next.entries()].sort(([a], [b]) => a - b).map(([number, payment]) => ({ number, payment }));
    const ok = await this.execute({ ...request, ...(custom.length > 0 ? { customInstalments: custom } : {}) }, next);
    // A refused change leaves the plan as it was: the cell shows the instalment the server holds.
    if (!ok) control.setValue(row.payment);
  }

  private async execute(body: LoanSimulationRequest, overrides: ReadonlyMap<number, number> = new Map()): Promise<boolean> {
    this.running.set(true);
    this.failure.set(null);
    try {
      // write-lock-ignore: a calculation that stores nothing (UC-ASO-030); simulate() and commit() wait while `running`
      const plan = await firstValueFrom(this.api.simulateAssociationLoan(body));
      this.shown.set({ request: body, plan });
      this.overrides.set(new Map(overrides));
      this.payments.set(plan.instalments.map((row) => new FormControl<number | null>(row.payment)));
      return true;
    } catch (error) {
      this.showFailure(toApiError(error));
      return false;
    } finally {
      this.running.set(false);
    }
  }

  protected async download(): Promise<void> {
    const current = this.shown();
    if (!current || this.exporting()) return;
    this.exporting.set(true);
    this.failure.set(null);
    try {
      await this.files.post(
        '/api/v1/association/loan-simulations/export',
        { format: 'xlsx' },
        current.request,
        XLSX,
        'simulacion-prestamo.xlsx'
      );
    } catch (error) {
      this.showFailure(toApiError(error));
    } finally {
      this.exporting.set(false);
    }
  }

  /**
   * "Guardar como solicitud" (UC-ASO-040): the terms the plan on screen was computed for, with the member and the purpose, become a
   * quote with its folio; the server computes the plan again from them. The loan's page opens after it.
   */
  protected async saveAsRequest(): Promise<void> {
    const current = this.shown();
    if (!current) return;
    const saved = await firstValueFrom(
      this.dialog
        .open<QuoteDialog, QuoteDialogData, { id: string }>(QuoteDialog, {
          ...dialogSize('md'),
          data: { request: current.request, memberId: this.socio() ?? null },
          // The member picker would open its list on focus and cover the actions.
          autoFocus: 'dialog'
        })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success('association.requests.quote.saved');
    void this.router.navigate(['/asociacion/solicitudes', saved.id]);
  }

  private showFieldErrors(errors: RequestErrors): void {
    for (const [field, error] of Object.entries(errors)) {
      const control = this.form.get(field);
      control?.setErrors({ [error]: true });
      control?.markAsTouched();
    }
  }

  private showFailure(failure: ApiError): void {
    const code = failure.code;
    const params = failure.params;
    if (code === 'ASO_SEASON_INVALID') {
      this.failure.set({
        key: 'association.simulator.errors.ASO_SEASON_INVALID',
        params: { product: this.text(`product.${String(params['product'])}`), month: this.text(`month.${String(params['month'])}`) }
      });
    } else if (code === 'ASO_INSTALMENT_BELOW_INTEREST') {
      this.failure.set({
        key: 'association.simulator.errors.ASO_INSTALMENT_BELOW_INTEREST',
        params: { instalment: params['instalment'], interest: formatMoney(Number(params['interest'] ?? 0)) }
      });
    } else if (code === 'ASO_AMOUNT_BELOW_TERM') {
      this.failure.set({ key: 'association.simulator.errors.ASO_AMOUNT_BELOW_TERM', params: { instalments: params['instalments'] } });
    } else if (code === 'ASO_RATE_UNDEFINED') {
      this.failure.set({ key: 'association.simulator.errors.ASO_RATE_UNDEFINED', params: {} });
    } else if (failure.fieldErrors.length > 0) {
      for (const field of failure.fieldErrors) {
        const control = this.form.get(CONTROL_OF[field.field] ?? field.field);
        control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        control?.markAsTouched();
      }
      this.failure.set({ key: errorKey(code), params });
    } else {
      this.failure.set({ key: errorKey(code), params });
    }
  }

  private text(key: string): string {
    return this.translate.instant(`association.simulator.${key}`) as string;
  }

  private monthsText(months: readonly number[]): string {
    return months.map((month) => this.text(`month.${month}`)).join(', ');
  }

  protected money(cents: number): string {
    return `Q ${formatMoney(cents)}`;
  }

  protected day(iso: string): string {
    return formatDate(iso);
  }
}
