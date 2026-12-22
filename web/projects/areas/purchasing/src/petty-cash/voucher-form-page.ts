import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { PettyCashFundResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { PayApi } from '@bba/api/pay';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, OriginNav, type PageOrigin, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  SelectComponent,
  type SelectOption,
  SpinnerComponent,
  ToastService,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { carryOrigin } from '../origin-carry';
import { BudgetHintComponent, type HintInput, budgetHints } from '@bba/widgets';
import { firstValueFrom, startWith } from 'rxjs';
import { type DimensionChoices, loadDimensionChoices, loadPostingAccountChoices } from '../account-choices';
import {
  MAX_VOUCHER_AMOUNT,
  VOUCHER_DESCRIPTION_LENGTH,
  VOUCHER_DOCUMENT_KINDS,
  VOUCHER_DOCUMENT_REF_LENGTH,
  VOUCHER_ISSUER_LENGTH,
  VOUCHER_NIT_LENGTH,
  type VoucherDocumentKind,
  voucherBody,
  voucherComplete
} from './petty-cash-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; funds: PettyCashFundResponse[] };

const today = todayInGuatemala();
const FUNDS_PAGE = 200;

/**
 * "Nuevo comprobante de caja chica" (UC-PAY-065, `/compras/comprobantes-caja-chica/nuevo?fondo=<id>`): what the custodian spent
 * from a fund, with its receipt or invoice, the account it is charged to, the branch (the fund's by default) and optional
 * dimensions. Only the fund's custodian records, so the page offers the active funds this user keeps; the open vouchers may not
 * exceed the fund's amount (the page shows what is left, the API decides, `PAY_FUND_OVER_AMOUNT`). The comprobante posts nothing: it
 * waits, open, for the report that replenishes it.
 */
@Component({
  selector: 'bba-petty-cash-voucher-form-page',
  imports: [
    RouterLink,
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    BannerComponent,
    ComboboxComponent,
    DateInputComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FieldComponent,
    MoneyInputComponent,
    SelectComponent,
    SpinnerComponent,
    BudgetHintComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [back]="backLink()"
      [title]="'purchasing.voucherForm.title' | translate"
      [subtitle]="'purchasing.voucherForm.subtitle' | translate"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.voucherForm.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="start()" />
      }
      @default {
        @if (fundOptions().length === 0) {
          <bba-empty-state
            icon="savings"
            data-testid="no-fund"
            [title]="'purchasing.voucherForm.noFundTitle' | translate"
            [body]="'purchasing.voucherForm.noFundBody' | translate"
          >
            @if (canFunds) {
              <a class="link" data-testid="missing-link" [routerLink]="['/tesoreria/cajas-chicas']" [state]="origin.from()">{{
                'purchasing.missing.toFunds' | translate
              }}</a>
            }
          </bba-empty-state>
        } @else {
          <form class="form-stack" [formGroup]="form" (ngSubmit)="save()" novalidate>
            <bba-card [heading]="'purchasing.voucherForm.fund' | translate">
              <div class="fields">
                <bba-select
                  data-testid="voucher-fund"
                  [label]="'purchasing.voucher.fund' | translate"
                  [control]="form.controls.fundId"
                  [options]="fundOptions()"
                />
                @if (fund(); as f) {
                  <dl class="facts" data-testid="fund-facts">
                    <div>
                      <dt class="text-caption">{{ 'purchasing.voucherForm.fundAmount' | translate }}</dt>
                      <dd class="amount">Q {{ money(f.amount) }}</dd>
                    </div>
                    <div>
                      <dt class="text-caption">{{ 'purchasing.voucherForm.fundOpen' | translate }}</dt>
                      <dd class="amount">Q {{ money(f.openVouchers) }}</dd>
                    </div>
                    <div>
                      <dt class="text-caption">{{ 'purchasing.voucherForm.fundRoom' | translate }}</dt>
                      <dd class="amount" data-testid="fund-room">Q {{ money(room()) }}</dd>
                    </div>
                  </dl>
                }
              </div>
            </bba-card>

            <bba-card [heading]="'purchasing.voucherForm.document' | translate">
              <div class="fields">
                <div class="pair">
                  <bba-select
                    data-testid="voucher-kind"
                    [label]="'purchasing.voucher.documentKind' | translate"
                    [control]="form.controls.documentKind"
                    [options]="kindOptions"
                  />
                  <bba-field
                    data-testid="voucher-document-ref"
                    [label]="'purchasing.voucher.documentRef' | translate"
                    [control]="form.controls.documentRef"
                    [maxLength]="documentRefLength"
                    name="documentRef"
                  />
                </div>
                <div class="pair">
                  <bba-date-input
                    data-testid="voucher-date"
                    [label]="'purchasing.voucher.date' | translate"
                    [control]="form.controls.voucherDate"
                    [max]="today"
                    name="voucherDate"
                  />
                  <bba-money-input
                    data-testid="voucher-amount-input"
                    [label]="'purchasing.voucher.amount' | translate"
                    [control]="form.controls.amount"
                    name="amount"
                  />
                </div>
                <div class="pair">
                  <bba-field
                    data-testid="voucher-issuer"
                    [label]="'purchasing.voucher.issuer' | translate"
                    [control]="form.controls.issuerName"
                    [maxLength]="issuerLength"
                    name="issuerName"
                  />
                  <bba-field
                    data-testid="voucher-nit"
                    [label]="'purchasing.voucher.issuerNit' | translate"
                    [control]="form.controls.issuerNit"
                    [maxLength]="nitLength"
                    name="issuerNit"
                  />
                </div>
                <bba-field
                  data-testid="voucher-description"
                  [label]="'purchasing.voucher.description' | translate"
                  [control]="form.controls.description"
                  [maxLength]="descriptionLength"
                  name="description"
                />
              </div>
            </bba-card>

            <bba-card [heading]="'purchasing.voucherForm.charge' | translate">
              <div class="fields">
                <bba-combobox
                  data-testid="voucher-account"
                  [label]="'purchasing.voucher.account' | translate"
                  [control]="form.controls.accountId"
                  [options]="accounts()"
                />
                <bba-combobox
                  data-testid="voucher-branch"
                  [label]="'purchasing.voucher.branch' | translate"
                  [control]="form.controls.branchId"
                  [options]="dimensions().branches"
                />
                <div class="trio">
                  <bba-combobox
                    [label]="'purchasing.voucher.costCenter' | translate"
                    [control]="form.controls.costCenterId"
                    [options]="dimensions().costCenters"
                  />
                  <bba-combobox
                    [label]="'purchasing.voucher.businessLine' | translate"
                    [control]="form.controls.businessLineId"
                    [options]="dimensions().businessLines"
                  />
                  <bba-combobox
                    [label]="'purchasing.voucher.project' | translate"
                    [control]="form.controls.projectId"
                    [options]="dimensions().projects"
                  />
                </div>
                <bba-budget-hint [hint]="hints().get(0)" />
              </div>
            </bba-card>

            @if (failure(); as failure) {
              <bba-banner tone="danger" data-testid="voucher-error">{{ failure.key | translate: failure.params }}</bba-banner>
            }
            <div class="row-actions">
              <bba-button variant="text" [label]="'purchasing.voucherForm.cancel' | translate" [disabled]="saving()" (clicked)="back()" />
              <bba-button
                type="submit"
                variant="filled"
                icon="check"
                data-testid="voucher-save"
                [label]="'purchasing.voucherForm.save' | translate"
                [loading]="saving()"
              />
            </div>
          </form>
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
    .form-stack,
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
    .pair,
    .trio {
      display: grid;
      gap: var(--space-3);
      grid-template-columns: 1fr 1fr;
      @include bp.down(xs) {
        grid-template-columns: 1fr;
      }
    }
    .trio {
      grid-template-columns: repeat(3, minmax(0, 1fr));
      @include bp.down(sm) {
        grid-template-columns: 1fr;
      }
    }
    .row-actions {
      display: flex;
      flex-wrap: wrap;
      justify-content: flex-end;
      gap: var(--space-2);
    }
  `
})
export class PettyCashVoucherFormPage implements OnInit {
  readonly fondo = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly treasury = inject(TreApi);
  private readonly coa = inject(CoaApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensionsApi = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  protected readonly canFunds = inject(SessionStore).can('petty_cash.read');
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/comprobantes-caja-chica',
    label: this.translate.instant('purchasing.vouchers.title') as string
  });
  /** The link back: where the form was opened from; on a direct link, the record it belongs to, else the list (UX-2). */
  protected readonly backLink = computed<PageOrigin>(() => {
    const id = this.fondo();
    return this.backTo.fromOrigin || !id
      ? this.backTo
      : { url: '/compras/comprobantes-caja-chica?fondo=' + id, label: this.translate.instant('purchasing.vouchers.title') as string };
  });
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly key = new IdempotencyKey();

  protected readonly today = today;
  protected readonly descriptionLength = VOUCHER_DESCRIPTION_LENGTH;
  protected readonly documentRefLength = VOUCHER_DOCUMENT_REF_LENGTH;
  protected readonly issuerLength = VOUCHER_ISSUER_LENGTH;
  protected readonly nitLength = VOUCHER_NIT_LENGTH;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly accounts = signal<ComboOption[]>([]);
  protected readonly dimensions = signal<DimensionChoices>({ branches: [], costCenters: [], businessLines: [], projects: [] });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly kindOptions: SelectOption[] = VOUCHER_DOCUMENT_KINDS.map((value) => ({
    value,
    label: this.translate.instant(`purchasing.voucherKind.${value}`) as string
  }));

  protected readonly form = new FormGroup({
    fundId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    documentKind: new FormControl<string | null>('FACTURA', { validators: [Validators.required] }),
    documentRef: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(VOUCHER_DOCUMENT_REF_LENGTH)]
    }),
    voucherDate: new FormControl(today, { nonNullable: true, validators: [Validators.required] }),
    issuerName: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(VOUCHER_ISSUER_LENGTH)] }),
    issuerNit: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(VOUCHER_NIT_LENGTH)] }),
    description: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(VOUCHER_DESCRIPTION_LENGTH)]
    }),
    accountId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    branchId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    costCenterId: new FormControl<string | null>(null),
    businessLineId: new FormControl<string | null>(null),
    projectId: new FormControl<string | null>(null),
    amount: new FormControl<number | null>(null, {
      validators: [Validators.required, Validators.min(1), Validators.max(MAX_VOUCHER_AMOUNT)]
    })
  });
  private readonly fundId = signal<string | null>(null);
  private readonly formChanges = toSignal(this.form.valueChanges.pipe(startWith(null)));
  /**
   * BR-REP-034 (UC-PAY-065 A1): the voucher's one line, its own cell (the account and dimensions it is charged to) and amount in the
   * voucher date's month. The voucher is not recorded yet, so it names no document.
   */
  private readonly hintInput = computed<HintInput | null>(() => {
    this.formChanges();
    const value = this.form.getRawValue();
    return {
      date: value.voucherDate,
      lines: [
        {
          amount: value.amount ?? null,
          cell: { accountId: value.accountId, costCenterId: value.costCenterId, businessLineId: value.businessLineId }
        }
      ]
    };
  });
  protected readonly hints = budgetHints(() => this.hintInput());

  protected readonly funds = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.funds : [];
  });
  protected readonly fundOptions = computed<SelectOption[]>(() =>
    this.funds().map((fund) => ({ value: fund.id, label: `${fund.name} · ${fund.branch.name}` }))
  );
  protected readonly fund = computed(() => this.funds().find((fund) => fund.id === this.fundId()) ?? null);
  /** What the fund can still take in open vouchers before its amount (BR-PAY-048). */
  protected readonly room = computed(() => {
    const fund = this.fund();
    return fund ? Math.max(0, fund.amount - fund.openVouchers) : 0;
  });

  ngOnInit(): void {
    this.form.controls.fundId.valueChanges.subscribe((id) => {
      this.fundId.set(id);
      const fund = this.funds().find((candidate) => candidate.id === id);
      if (fund) this.form.controls.branchId.setValue(fund.branch.id);
    });
    void this.start();
  }

  protected async start(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const me = this.session.me()?.user.id ?? null;
      const [answer, accounts, dimensions] = await Promise.all([
        firstValueFrom(this.treasury.listPettyCashFunds({ query: { status: 'ACTIVO', page: 1, size: FUNDS_PAGE } })),
        this.session.can('account.read') ? loadPostingAccountChoices(this.coa) : Promise.resolve([]),
        loadDimensionChoices(this.inventory, this.dimensionsApi, (code) => this.session.can(code))
      ]);
      // Only the fund's custodian records its vouchers (UC-PAY-065 E3): the others would be refused.
      const mine = answer.items.filter((fund) => fund.custodian.id === me);
      this.accounts.set(accounts);
      this.dimensions.set(dimensions);
      this.load.set({ state: 'ready', funds: mine });
      const asked = mine.find((fund) => fund.id === this.fondo()) ?? (mine.length === 1 ? mine[0] : null);
      if (asked) this.form.controls.fundId.setValue(asked.id);
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** Cancelar: back to where the form was opened from (UX-2), as the header's link does. */
  protected back(): void {
    void this.router.navigateByUrl(this.backLink().url);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const v = this.form.getRawValue();
    const draft = { ...v, documentKind: v.documentKind as VoucherDocumentKind };
    if (!voucherComplete(draft)) return;
    this.saving.set(true);
    this.failure.set(null);
    try {
      const saved = await firstValueFrom(
        this.api.createPettyCashVoucher({ header: { 'Idempotency-Key': this.key.current() } }, voucherBody(v.fundId!, draft))
      );
      this.toast.success('purchasing.voucherForm.done', { number: saved.voucherNo });
      void this.router.navigate(['/compras/comprobantes-caja-chica', saved.id], carryOrigin(this.backLink()));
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
    for (const name of ['available', 'amount']) {
      if (typeof params[name] === 'number') params[name] = formatMoney(params[name] as number);
    }
    return params;
  }
}
