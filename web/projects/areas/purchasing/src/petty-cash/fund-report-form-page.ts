import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { PettyCashFundResponse, PettyCashVoucherResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, OriginNav, type PageOrigin, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  CheckboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  formatDate,
  formatMoney,
  PageHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  TableComponent,
  ToastService,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { carryOrigin } from '../origin-carry';
import { firstValueFrom } from 'rxjs';
import { MAX_REPORT_VOUCHERS, balanceAfter, fundReportBody, pickedMinDate, pickedTotal } from './petty-cash-rules';

type Load =
  | { state: 'loading' }
  | { state: 'missing' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; fund: PettyCashFundResponse; vouchers: PettyCashVoucherResponse[]; truncated: boolean };

const today = todayInGuatemala();

/**
 * "Reponer caja chica" (UC-PAY-043 of a fund, `/compras/liquidaciones/caja-chica?fondo=<id>`, from the fund's page): the fund's open
 * vouchers, picked whole, become one expense report that another person approves (UC-PAY-044); approving posts each voucher's
 * account against the fund's cash account. The report's total may not exceed what the ledger says the fund holds
 * (`PAY_FUND_BALANCE_BELOW`), so the page shows what would be left, and its date is not before the latest voucher it holds.
 */
@Component({
  selector: 'bba-fund-report-form-page',
  imports: [
    RouterLink,
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    BannerComponent,
    CheckboxComponent,
    DateInputComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SpinnerComponent,
    TableComponent,
    TranslatePipe,
    ReasonComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [back]="backLink()"
      [title]="'purchasing.fundReportForm.title' | translate"
      [subtitle]="'purchasing.fundReportForm.subtitle' | translate"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.fundReportForm.loading' | translate" />
      }
      @case ('missing') {
        <bba-empty-state
          icon="savings"
          [title]="'purchasing.fundReportForm.missingTitle' | translate"
          [body]="'purchasing.fundReportForm.missingBody' | translate"
        >
          @if (canFunds) {
            <a class="link" data-testid="missing-link" [routerLink]="['/tesoreria/cajas-chicas']" [state]="origin.from()">{{
              'purchasing.missing.toFunds' | translate
            }}</a>
          }
        </bba-empty-state>
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="start()" />
      }
      @default {
        @if (fund(); as f) {
          @if (f.status !== 'ACTIVO') {
            <bba-banner tone="warning" data-testid="fund-closed">{{ 'purchasing.fundReportForm.closed' | translate }}</bba-banner>
          }
          <bba-card [heading]="f.name">
            <dl class="facts" data-testid="fund-facts">
              <div>
                <dt class="text-caption">{{ 'purchasing.voucherForm.fundAmount' | translate }}</dt>
                <dd class="amount">Q {{ money(f.amount) }}</dd>
              </div>
              <div>
                <dt class="text-caption">{{ 'purchasing.fundReportForm.ledgerBalance' | translate }}</dt>
                <dd class="amount" data-testid="fund-ledger-balance">Q {{ money(f.ledgerBalance) }}</dd>
              </div>
              <div>
                <dt class="text-caption">{{ 'purchasing.voucherForm.fundOpen' | translate }}</dt>
                <dd class="amount">Q {{ money(f.openVouchers) }}</dd>
              </div>
            </dl>
          </bba-card>

          @if (vouchers().length === 0) {
            <bba-empty-state
              icon="receipt"
              data-testid="no-open-vouchers"
              [title]="'purchasing.fundReportForm.noneTitle' | translate"
              [body]="'purchasing.fundReportForm.noneBody' | translate"
            />
          } @else {
            <bba-card [heading]="'purchasing.fundReportForm.vouchers' | translate">
              @if (truncated()) {
                <bba-banner tone="info" data-testid="truncated">{{
                  'purchasing.fundReportForm.truncated' | translate: { max: maxVouchers }
                }}</bba-banner>
              }
              <bba-table data-testid="open-vouchers" [label]="'purchasing.fundReportForm.vouchers' | translate">
                <thead>
                  <tr>
                    <th scope="col">
                      <bba-checkbox
                        data-testid="pick-all"
                        [label]="'purchasing.fundReportForm.pickAll' | translate"
                        [labelHidden]="true"
                        [checked]="allPicked()"
                        [indeterminate]="somePicked() && !allPicked()"
                        (checkedChange)="pickAll($event)"
                      />
                    </th>
                    <th scope="col">{{ 'purchasing.voucher.number' | translate }}</th>
                    <th scope="col">{{ 'purchasing.voucher.date' | translate }}</th>
                    <th scope="col">{{ 'purchasing.voucher.document' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'purchasing.voucher.description' | translate }}</th>
                    <th scope="col" class="num">{{ 'purchasing.voucher.amount' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (v of vouchers(); track v.id) {
                    <tr [attr.data-id]="v.id" [attr.data-ref]="v.documentRef">
                      <td>
                        <bba-checkbox
                          data-testid="pick-voucher"
                          [label]="'purchasing.fundReportForm.pick' | translate: { n: v.voucherNo }"
                          [labelHidden]="true"
                          [checked]="picked().has(v.id)"
                          (checkedChange)="pick(v.id, $event)"
                        />
                      </td>
                      <th scope="row">{{ v.voucherNo }}</th>
                      <td class="cell-nowrap">{{ date(v.voucherDate) }}</td>
                      <td>{{ v.documentRef }}</td>
                      <td class="hide-sm">{{ v.description }}</td>
                      <td class="num cell-nowrap">{{ money(v.amount) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            </bba-card>

            <bba-card [heading]="'purchasing.fundReportForm.summary' | translate">
              <div class="fields">
                <bba-date-input
                  data-testid="report-date"
                  [label]="'purchasing.expenseReport.date' | translate"
                  [control]="reportDate"
                  [min]="minDate()"
                  [max]="today"
                  name="reportDate"
                />
                <dl class="facts" data-testid="summary">
                  <div>
                    <dt class="text-caption">{{ 'purchasing.expenseReport.total' | translate }}</dt>
                    <dd class="amount" data-testid="summary-total">Q {{ money(total()) }}</dd>
                  </div>
                  <div>
                    <dt class="text-caption">{{ 'purchasing.fundReportForm.balanceAfter' | translate }}</dt>
                    <dd class="amount" data-testid="summary-after">Q {{ money(after()) }}</dd>
                  </div>
                </dl>
                @if (after() < 0) {
                  <bba-banner tone="danger" data-testid="below-balance">{{
                    'purchasing.fundReportForm.below' | translate: { available: money(f.ledgerBalance), total: money(total()) }
                  }}</bba-banner>
                }
              </div>
            </bba-card>

            @if (failure(); as failure) {
              <bba-banner tone="danger" data-testid="fund-report-error">{{ failure.key | translate: failure.params }}</bba-banner>
            }
            <div class="row-actions">
              <bba-reason data-testid="save-reason" [text]="blockReason()" />
              <bba-button
                variant="text"
                [label]="'purchasing.fundReportForm.cancel' | translate"
                [disabled]="saving()"
                (clicked)="back()"
              />
              <bba-button
                type="button"
                variant="filled"
                icon="send"
                data-testid="fund-report-save"
                [label]="'purchasing.fundReportForm.save' | translate"
                [loading]="saving()"
                [disabled]="f.status !== 'ACTIVO' || picked().size === 0 || after() < 0"
                (clicked)="save()"
              />
            </div>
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
    .fields {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(12rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
    }
    .amount {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .row-actions {
      display: flex;
      flex-wrap: wrap;
      justify-content: flex-end;
      gap: var(--space-2);
    }
  `
})
export class FundReportFormPage implements OnInit {
  readonly fondo = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly treasury = inject(TreApi);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  protected readonly canFunds = inject(SessionStore).can('petty_cash.read');
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/liquidaciones',
    label: this.translate.instant('purchasing.expenseReports.title') as string
  });
  /** The link back: where the form was opened from; on a direct link, the record it belongs to, else the list (UX-2). */
  protected readonly backLink = computed<PageOrigin>(() => {
    const id = this.fondo();
    return this.backTo.fromOrigin || !id
      ? this.backTo
      : { url: '/tesoreria/cajas-chicas/' + id, label: this.translate.instant('purchasing.origin.fund') as string };
  });
  private readonly key = new IdempotencyKey();

  protected readonly today = today;
  protected readonly maxVouchers = MAX_REPORT_VOUCHERS;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly picked = signal<ReadonlySet<string>>(new Set());
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly reportDate = new FormControl(today, { nonNullable: true, validators: [Validators.required] });

  protected readonly fund = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.fund : null;
  });
  protected readonly vouchers = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.vouchers : [];
  });
  protected readonly truncated = computed(() => {
    const load = this.load();
    return load.state === 'ready' && load.truncated;
  });
  protected readonly total = computed(() => pickedTotal(this.vouchers(), this.picked()));
  /** Why the report cannot be sent yet (the closed fund has its own banner). */
  protected readonly blockReason = computed(() => {
    if (this.fund()?.status !== 'ACTIVO') return null;
    if (this.picked().size === 0) return 'purchasing.fundReportForm.blockedPick';
    return this.after() < 0 ? 'purchasing.fundReportForm.blockedBelow' : null;
  });
  protected readonly after = computed(() => balanceAfter(this.fund()?.ledgerBalance ?? 0, this.total()));
  protected readonly minDate = computed(() => pickedMinDate(this.vouchers(), this.picked()) ?? '2026-01-01');
  protected readonly allPicked = computed(() => this.vouchers().length > 0 && this.picked().size === this.vouchers().length);
  protected readonly somePicked = computed(() => this.picked().size > 0);

  ngOnInit(): void {
    void this.start();
  }

  protected async start(): Promise<void> {
    const id = this.fondo();
    if (!id) {
      this.load.set({ state: 'missing' });
      return;
    }
    this.load.set({ state: 'loading' });
    try {
      const [fund, vouchers] = await Promise.all([
        firstValueFrom(this.treasury.getPettyCashFund({ path: { id } })),
        firstValueFrom(
          this.api.listPettyCashVouchers({
            query: { fundId: id, status: ['ABIERTO'], sort: 'voucherDate', page: 1, size: MAX_REPORT_VOUCHERS }
          })
        )
      ]);
      this.picked.set(new Set(vouchers.items.map((voucher) => voucher.id)));
      this.load.set({ state: 'ready', fund, vouchers: vouchers.items, truncated: vouchers.page.hasNext });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected pick(id: string, on: boolean): void {
    const next = new Set(this.picked());
    if (on) next.add(id);
    else next.delete(id);
    this.picked.set(next);
  }

  protected pickAll(on: boolean): void {
    this.picked.set(on ? new Set(this.vouchers().map((voucher) => voucher.id)) : new Set());
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** Cancelar: back to where the form was opened from (UX-2), as the header's link does. */
  protected back(): void {
    void this.router.navigateByUrl(this.backLink().url);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    const fund = this.fund();
    this.reportDate.markAsTouched();
    if (!fund || this.reportDate.invalid || this.picked().size === 0) return;
    this.saving.set(true);
    this.failure.set(null);
    try {
      const saved = await firstValueFrom(
        this.api.createExpenseReport(
          { header: { 'Idempotency-Key': this.key.current() } },
          fundReportBody(fund.id, this.reportDate.value, this.vouchers(), this.picked())
        )
      );
      this.toast.success('purchasing.fundReportForm.done', { number: saved.number });
      void this.router.navigate(['/compras/liquidaciones', saved.id], carryOrigin(this.backLink()));
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      if (failure.fieldErrors.length > 0) {
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: this.shaped(failure) });
      }
      this.saving.set(false);
    }
  }

  private shaped(failure: ApiError): Record<string, unknown> {
    const params = { ...failure.params } as Record<string, unknown>;
    for (const name of ['available', 'total', 'balance', 'amount']) {
      if (typeof params[name] === 'number') params[name] = formatMoney(params[name] as number);
    }
    return params;
  }
}
