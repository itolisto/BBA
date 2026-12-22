import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { RouterLink } from '@angular/router';
import type { BankStatementResponse, CashDepositListItem, StatementLineResponse } from '@bba/api';
import { PosApi } from '@bba/api/pos';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CheckboxComponent,
  DateInputComponent,
  FieldComponent,
  type KeyValueItem,
  KeyValueComponent,
  RadioGroupComponent,
  type RadioOption,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { REASON_LENGTH, documentWindow, lineDateWindow, reconciliationError } from '../reconciliation-rules';
import { loadAllBankAccounts } from '../reconciliation/shared';
import { confirmationDifference, depositCandidates, lineCandidates, pairFits, pairReason } from './deposit-rules';

/** A statement line the dialog confirms from: given by the reconciliation (A2), or picked in the dialog. */
export interface ConfirmLine {
  readonly bankAccountId: string;
  readonly bankAccountName: string;
  readonly lineId: string;
  readonly lineDate: string;
  readonly lineAmount: number;
  readonly reference: string;
  readonly description: string;
  /** The line's window (BR-TRE-015, `lineDateWindow`). */
  readonly min: string;
  readonly max: string;
}

/**
 * Who opens the dialog: "Confirmar" on "Depósitos en tránsito" gives the deposit and lets the line be picked; "Sin acreditar" gives the
 * deposit alone (A1); "Confirmar depósito" on a reconciliation's credit line gives the line and lets the deposit be picked (A2).
 */
export type ConfirmDepositDialogData =
  | { readonly mode: 'credited'; readonly deposit: CashDepositListItem }
  | { readonly mode: 'unpaid'; readonly deposit: CashDepositListItem }
  | { readonly mode: 'fromLine'; readonly line: ConfirmLine };

/** What the dialog answers: the confirmation's entry, for the page's notice. */
export interface ConfirmDepositResult {
  readonly entry: string;
  readonly slip: string;
}

/** The deposits in transit read for a line (the list answers at most 200 a page; a company rarely has more in transit). */
const IN_TRANSIT = 200;
/** The pending lines read per open statement. */
const LINES = 200;
/** A pair's two slips and their separators come after the person's reason (A3), within the 500 characters. */
const PAIR_ROOM = 70;

/**
 * "Confirmar depósito" (UC-POS-021, BR-POS-015, BR-POS-016), for who holds `bank.reconcile`: the deposit in transit confirmed from an
 * unmatched credit line of an open statement of an active GTQ bank account (the deposit's intended account first), matched with it in
 * the same request, the difference with its reason and, for a shortage, who bears it; or never credited (A1), the whole amount a
 * shortage. A2 starts from the line. A3: two deposits credited as one line, the first confirmed from it with the second's amount as
 * its overage, then the second never credited with the company as its bearer; the two difference lines net to zero. One
 * `Idempotency-Key` per body.
 */
@Component({
  selector: 'bba-confirm-deposit-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    RouterLink,
    BannerComponent,
    ButtonComponent,
    CheckboxComponent,
    DateInputComponent,
    FieldComponent,
    KeyValueComponent,
    RadioGroupComponent,
    ReasonComponent,
    SelectComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ (unpaid ? 'treasury.deposits.unpaidTitle' : 'treasury.deposits.confirmTitle') | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (fromLine) {
            <bba-key-value data-testid="confirm-line-facts" [items]="lineFacts" />
            @if (deposits() === null) {
              <bba-spinner [label]="'treasury.deposits.loading' | translate" />
            } @else {
              <bba-select
                data-testid="confirm-deposit-pick"
                [label]="'treasury.deposits.deposit' | translate"
                [control]="form.controls.depositId"
                [options]="depositOptions()"
                [hint]="deposits()!.length === 0 ? ('treasury.deposits.noneInTransit' | translate) : null"
              />
            }
          } @else {
            <bba-key-value data-testid="confirm-deposit-facts" [items]="depositFacts" />
          }

          @if (unpaid) {
            <bba-banner tone="warning">{{ 'treasury.deposits.unpaidNote' | translate: { amount: money(depositAmount()) } }}</bba-banner>
            <p class="note text-secondary" data-testid="unpaid-partial">{{ 'treasury.deposits.unpaidPartial' | translate }}</p>
          } @else if (!fromLine) {
            <bba-select
              data-testid="confirm-bank-account"
              [label]="'treasury.deposits.bankAccount' | translate"
              [control]="form.controls.bankAccountId"
              [options]="accountOptions()"
            />
            @if (lines() === null) {
              <bba-spinner [label]="'treasury.deposits.loadingLines' | translate" />
            } @else {
              <bba-select
                data-testid="confirm-line-pick"
                [label]="'treasury.deposits.line' | translate"
                [control]="form.controls.lineId"
                [options]="lineOptions()"
                [hint]="lines()!.length === 0 ? ('treasury.deposits.noLines' | translate) : null"
              />
              @if (lines()!.length === 0) {
                <a
                  class="link"
                  data-testid="import-statement-link"
                  routerLink="/tesoreria/conciliacion/importar"
                  [queryParams]="form.controls.bankAccountId.value ? { cuenta: form.controls.bankAccountId.value } : {}"
                  >{{ 'treasury.deposits.importStatement' | translate }}</a
                >
              }
            }
          }

          @if (deposit() && (unpaid || line())) {
            @if (!unpaid) {
              <p class="note" data-testid="confirm-difference">
                {{
                  'treasury.deposits.differenceText'
                    | translate: { credited: money(credited()), deposit: money(depositAmount()), difference: money(difference()) }
                }}
              </p>
              @if (window(); as w) {
                <div class="grid">
                  <bba-date-input
                    data-testid="confirm-date"
                    [label]="'treasury.deposits.date' | translate"
                    [control]="form.controls.date"
                    [min]="w.min"
                    [max]="w.max"
                    name="date"
                  />
                </div>
              } @else {
                <bba-banner tone="warning" data-testid="confirm-window-empty">{{ 'treasury.deposits.windowEmpty' | translate }}</bba-banner>
              }
              @if (difference() > 0 && fromLineOrPicked()) {
                <bba-checkbox
                  data-testid="confirm-pair"
                  [checked]="form.controls.pair.value"
                  (checkedChange)="form.controls.pair.setValue($event)"
                  [label]="'treasury.deposits.pair' | translate"
                />
                @if (form.controls.pair.value) {
                  <bba-select
                    data-testid="confirm-pair-deposit"
                    [label]="'treasury.deposits.pairDeposit' | translate"
                    [control]="form.controls.pairId"
                    [options]="pairOptions()"
                    [hint]="pairHint()"
                  />
                }
              }
            }
            @if (shortage()) {
              <bba-radio-group
                data-testid="confirm-bearer"
                [label]="'treasury.deposits.bearer' | translate"
                [control]="form.controls.bearer"
                [options]="bearerOptions"
              />
            }
            @if (difference() !== 0 || unpaid) {
              <bba-field
                data-testid="confirm-reason"
                [label]="'treasury.deposits.reason' | translate"
                [control]="form.controls.reason"
                [multiline]="true"
                [rows]="2"
                [maxLength]="reasonLength()"
                [required]="true"
                name="reason"
              />
            }
          }
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="confirm-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-reason data-testid="confirm-block" [text]="block()" />
        <bba-button variant="text" [label]="'treasury.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          [icon]="unpaid ? 'cancel' : 'task_alt'"
          data-testid="save-confirmation"
          [label]="(unpaid ? 'treasury.deposits.saveUnpaid' : 'treasury.deposits.save') | translate"
          [loading]="saving()"
          [disabled]="!ready()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(12rem, 100%), 1fr));
      gap: var(--space-3) var(--space-4);
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class ConfirmDepositDialog implements OnInit {
  protected readonly data = inject<ConfirmDepositDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ConfirmDepositDialog, ConfirmDepositResult>>(MatDialogRef);
  private readonly pos = inject(PosApi);
  private readonly tre = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();
  private readonly pairKey = new IdempotencyKey();
  private sentBody: string | null = null;
  /** A3: the first deposit's entry once its confirmation is saved; a retry then sends only the second's. */
  private firstEntry: string | null = null;
  private readonly today = todayInGuatemala();

  protected readonly unpaid = this.data.mode === 'unpaid';
  protected readonly fromLine = this.data.mode === 'fromLine';
  private readonly given = this.data.mode === 'fromLine' ? null : this.data.deposit;
  private readonly givenLine = this.data.mode === 'fromLine' ? this.data.line : null;

  protected readonly bearerOptions: RadioOption[] = ['CASHIER', 'COMPANY'].map((value) => ({
    value,
    label: this.t(`deposits.bearerOf.${value}`),
    hint: this.t(`deposits.bearerHint.${value}`)
  }));

  protected readonly form = new FormGroup({
    depositId: new FormControl<string | null>(this.given?.id ?? null),
    bankAccountId: new FormControl<string | null>(this.given?.bankAccount?.id ?? null),
    lineId: new FormControl<string | null>(null),
    date: new FormControl('', { nonNullable: true }),
    pair: new FormControl(false, { nonNullable: true }),
    pairId: new FormControl<string | null>(null),
    bearer: new FormControl<string | null>(null, Validators.required),
    reason: new FormControl('', { nonNullable: true })
  });
  private readonly values = toSignal(this.form.valueChanges.pipe(startWith(null)), { initialValue: null });

  /** A2: the deposits in transit; also the pair's second deposit (A3). Null while loading. */
  protected readonly deposits = signal<CashDepositListItem[] | null>(null);
  protected readonly accountOptions = signal<SelectOption[]>([]);
  /** The pending credit lines of the chosen account's open statements, each with its statement. Null while loading. */
  protected readonly lines = signal<{ line: StatementLineResponse; statement: BankStatementResponse; account: string }[] | null>(null);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly depositFacts: KeyValueItem[] = this.given
    ? [
        { label: this.t('deposits.slip'), value: this.given.slipReference },
        { label: this.t('deposits.session'), value: `${this.given.session.number} · ${this.given.session.cashier.name ?? ''}` },
        { label: this.t('deposits.depositDate'), value: formatDate(this.given.depositDate) },
        { label: this.t('deposits.amount'), value: `Q ${formatMoney(this.given.amount)}` },
        { label: this.t('deposits.intended'), value: this.given.bankAccount?.name ?? null }
      ]
    : [];
  protected readonly lineFacts: KeyValueItem[] = this.givenLine
    ? [
        { label: this.t('lineCorrection.bankAccount'), value: this.givenLine.bankAccountName },
        { label: this.t('settlementDialog.lineDate'), value: formatDate(this.givenLine.lineDate) },
        { label: this.t('lineCorrection.lineAmount'), value: `Q ${formatMoney(this.givenLine.lineAmount)}` },
        {
          label: this.t('statement.description'),
          value: [this.givenLine.description, this.givenLine.reference].filter((text) => !!text).join(' · ') || null
        }
      ]
    : [];

  protected readonly deposit = computed(() => {
    this.values();
    if (this.given) return this.given;
    const id = this.form.controls.depositId.value;
    return (this.deposits() ?? []).find((deposit) => deposit.id === id) ?? null;
  });
  protected readonly depositAmount = computed(() => this.deposit()?.amount ?? 0);
  /** The line confirmed from: the reconciliation's, or the one picked. */
  protected readonly line = computed<ConfirmLine | null>(() => {
    this.values();
    if (this.givenLine) return this.givenLine;
    const id = this.form.controls.lineId.value;
    const found = (this.lines() ?? []).find((item) => item.line.id === id);
    if (!found) return null;
    return {
      bankAccountId: found.statement.bankAccount.id,
      bankAccountName: found.account,
      lineId: found.line.id,
      lineDate: found.line.date,
      lineAmount: found.line.amount,
      reference: found.line.reference ?? '',
      description: found.line.description ?? '',
      ...lineDateWindow(found.line, found.statement, this.today)
    };
  });
  protected readonly credited = computed(() => (this.unpaid ? 0 : (this.line()?.lineAmount ?? 0)));
  protected readonly difference = computed(() => confirmationDifference(this.credited(), this.depositAmount()));
  protected readonly shortage = computed(() => this.unpaid || this.difference() < 0);
  /** BR-TRE-015 (E9): the line's window, from the deposit's date at the earliest; null when empty. */
  protected readonly window = computed(() => {
    const line = this.line();
    const deposit = this.deposit();
    return line && deposit ? documentWindow({ min: line.min, max: line.max }, deposit.depositDate) : null;
  });
  protected readonly fromLineOrPicked = computed(() => !this.unpaid && this.line() !== null);
  protected readonly pairDeposit = computed(() => {
    this.values();
    if (!this.form.controls.pair.value) return null;
    const id = this.form.controls.pairId.value;
    return (this.deposits() ?? []).find((deposit) => deposit.id === id) ?? null;
  });
  protected readonly pairOptions = computed<SelectOption[]>(() =>
    (this.deposits() ?? [])
      .filter((deposit) => deposit.id !== this.deposit()?.id && deposit.status === 'EN_TRANSITO')
      .map((deposit) => ({ value: deposit.id, label: this.depositLabel(deposit) }))
  );
  protected readonly pairHint = computed(() =>
    this.pairDeposit() && !pairFits(this.credited(), this.depositAmount(), this.pairDeposit()!.amount)
      ? this.t('deposits.pairMismatch')
      : null
  );
  protected readonly reasonLength = computed(() => (this.form.controls.pair.value ? REASON_LENGTH - PAIR_ROOM : REASON_LENGTH));
  protected readonly depositOptions = computed<SelectOption[]>(() =>
    (this.deposits() ?? []).map((deposit) => ({ value: deposit.id, label: this.depositLabel(deposit) }))
  );
  protected readonly lineOptions = computed<SelectOption[]>(() =>
    (this.lines() ?? []).map(({ line }) => ({
      value: line.id,
      label: [formatDate(line.date), `Q ${formatMoney(line.amount)}`, line.reference, line.description].filter((part) => !!part).join(' · ')
    }))
  );
  protected readonly ready = computed(() => {
    this.values();
    if (!this.deposit() || this.saving()) return false;
    const reason = this.form.controls.reason.value.trim();
    if ((this.unpaid || this.difference() !== 0) && reason === '') return false;
    if (this.shortage() && !this.form.controls.bearer.value) return false;
    if (this.unpaid) return true;
    if (!this.line() || !this.window()) return false;
    if (this.form.controls.pair.value) return pairFits(this.credited(), this.depositAmount(), this.pairDeposit()?.amount ?? null);
    return true;
  });

  /** Why "Confirmar" / "Registrar" is disabled: the first cause, in words the person can act on (UX-1); null when nothing blocks. */
  protected readonly block = computed<string | null>(() => {
    this.values();
    if (this.saving()) return null;
    if (!this.deposit()) return 'treasury.deposits.block.deposit';
    if (!this.unpaid) {
      if (!this.line()) return (this.lines()?.length ?? 1) === 0 ? 'treasury.deposits.block.noLines' : 'treasury.deposits.block.line';
      if (!this.window()) return 'treasury.deposits.block.window';
    }
    if ((this.unpaid || this.difference() !== 0) && this.form.controls.reason.value.trim() === '') return 'treasury.deposits.block.reason';
    if (this.shortage() && !this.form.controls.bearer.value) return 'treasury.deposits.block.bearer';
    if (
      !this.unpaid &&
      this.form.controls.pair.value &&
      !pairFits(this.credited(), this.depositAmount(), this.pairDeposit()?.amount ?? null)
    ) {
      return 'treasury.deposits.block.pair';
    }
    return null;
  });

  ngOnInit(): void {
    if (this.fromLine || (!this.unpaid && this.data.mode === 'credited')) void this.loadDeposits();
    if (this.data.mode === 'credited') {
      void this.loadAccounts();
      this.form.controls.bankAccountId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => void this.loadLines(id));
      void this.loadLines(this.form.controls.bankAccountId.value);
    }
    // The date starts at the window's first day once a line or a deposit is picked.
    const reset = () => {
      const window = this.window();
      if (window) this.form.controls.date.setValue(window.min, { emitEvent: false });
      this.failure.set(null);
    };
    this.form.controls.lineId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => queueMicrotask(reset));
    this.form.controls.depositId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => queueMicrotask(reset));
    queueMicrotask(reset);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  private depositLabel(deposit: CashDepositListItem): string {
    return [
      deposit.slipReference,
      `Q ${formatMoney(deposit.amount)}`,
      formatDate(deposit.depositDate),
      deposit.session.number,
      deposit.bankAccount?.name
    ]
      .filter((part) => !!part)
      .join(' · ');
  }

  /** UC-POS-023: the deposits in transit, ordered for the line (A2) or, for a pair, all of them. */
  private async loadDeposits(): Promise<void> {
    try {
      const page = await firstValueFrom(this.pos.listCashDeposits({ query: { status: ['EN_TRANSITO'], size: IN_TRANSIT } }));
      const line = this.givenLine;
      this.deposits.set(line ? depositCandidates(page.items, line.bankAccountId, line.lineAmount) : page.items);
    } catch (error) {
      this.deposits.set([]);
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }

  /** The active GTQ bank accounts the bank may have credited (E7), the deposit's intended one first. */
  private async loadAccounts(): Promise<void> {
    try {
      const accounts = (await loadAllBankAccounts(this.tre)).filter((account) => account.active && account.currency === 'GTQ');
      const intended = this.given?.bankAccount?.id;
      accounts.sort((a, b) => (a.id === intended ? -1 : b.id === intended ? 1 : a.name.localeCompare(b.name)));
      this.accountOptions.set(accounts.map((account) => ({ value: account.id, label: `${account.name} · ${account.bankName}` })));
    } catch {
      this.accountOptions.set([]);
    }
  }

  /** The pending credit lines of [bankAccountId]'s open statements (UC-TRE-020), nearest the deposit's amount first. */
  private async loadLines(bankAccountId: string | null): Promise<void> {
    this.form.controls.lineId.setValue(null, { emitEvent: false });
    if (!bankAccountId) {
      this.lines.set([]);
      return;
    }
    this.lines.set(null);
    try {
      const statements = await firstValueFrom(this.tre.listBankStatements({ query: { bankAccountId, status: ['ABIERTO'], size: 24 } }));
      const found: { line: StatementLineResponse; statement: BankStatementResponse; account: string }[] = [];
      for (const statement of statements.items) {
        const page = await firstValueFrom(
          this.tre.listBankStatementLines({ path: { id: statement.id }, query: { status: ['PENDIENTE'], size: LINES } })
        );
        const account = `${statement.bankAccount.name} · ${statement.bankAccount.bankName}`;
        found.push(...page.items.map((line) => ({ line, statement, account })));
      }
      const order = lineCandidates(
        found.map((item) => item.line),
        this.depositAmount()
      );
      this.lines.set(order.map((line) => found.find((item) => item.line.id === line.id)!));
    } catch (error) {
      this.lines.set([]);
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }

  protected async save(): Promise<void> {
    if (!this.ready()) return;
    const deposit = this.deposit()!;
    const value = this.form.getRawValue();
    const pair = this.pairDeposit();
    const reason = value.reason.trim();
    const body: Record<string, unknown> = this.unpaid
      ? { kind: 'NO_ACREDITADO', shortageBearer: value.bearer, reason }
      : {
          kind: 'ACREDITADO',
          statementLineId: this.line()!.lineId,
          date: value.date,
          ...(this.shortage() ? { shortageBearer: value.bearer } : {}),
          ...(this.difference() !== 0 ? { reason: pair ? pairReason(reason, deposit.slipReference, pair.slipReference) : reason } : {})
        };
    const text = JSON.stringify({ ...body, deposit: deposit.id, pair: pair?.id ?? null });
    if (this.firstEntry === null && this.sentBody !== null && this.sentBody !== text) {
      this.key.renew();
      this.pairKey.renew();
    }
    this.sentBody = text;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      if (this.firstEntry === null) {
        const saved = await firstValueFrom(
          this.pos.confirmCashDeposit({ path: { id: deposit.id }, header: { 'Idempotency-Key': this.key.current() } }, body as never)
        );
        this.firstEntry = saved.confirmation?.entry.number ?? '—';
      }
      if (pair) {
        // A3 step 2: the second deposit never credited, borne by the company, with the same reason; its shortage nets the overage.
        await firstValueFrom(
          this.pos.confirmCashDeposit(
            { path: { id: pair.id }, header: { 'Idempotency-Key': this.pairKey.current() } },
            { kind: 'NO_ACREDITADO', shortageBearer: 'COMPANY', reason: pairReason(reason, deposit.slipReference, pair.slipReference) }
          )
        );
      }
      this.dialogRef.close({ entry: this.firstEntry ?? '—', slip: deposit.slipReference });
    } catch (error) {
      this.refused(toApiError(error));
      // A3: the first deposit is confirmed and the second is not; the dialog says so and a retry sends the second alone.
      if (this.firstEntry !== null && pair) {
        this.failure.set({
          key: 'treasury.deposits.pairSecondFailed',
          params: { first: deposit.slipReference, entry: this.firstEntry, second: pair.slipReference }
        });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private refused(failure: ApiError): void {
    const params = { ...failure.params } as Record<string, unknown>;
    if (failure.code === 'POS_DEPOSIT_NOT_IN_TRANSIT' || failure.code === 'POS_CONFIRMATION_SAME_PERSON') {
      this.failure.set({ key: errorKey(failure.code), params });
      return;
    }
    if (failure.code === 'JRN_PERIOD_CLOSED') {
      this.failure.set({
        key: 'treasury.lineReturn.periodClosed',
        params: { month: String(params['month'] ?? '').padStart(2, '0'), year: params['year'] ?? '' }
      });
      return;
    }
    if (failure.fieldErrors.length > 0) {
      for (const field of failure.fieldErrors) {
        const name = field.field === 'shortageBearer' ? 'bearer' : field.field === 'statementLineId' ? 'lineId' : field.field;
        const control = this.form.get(name);
        const date = field.field === 'date' && field.code === 'OUT_OF_RANGE';
        control?.setErrors({
          server: {
            key: date ? 'treasury.lineCorrection.dateOutOfRange' : fieldErrorKey(field.code),
            params: date
              ? { min: formatDate(String(field.params['min'] ?? '')), max: formatDate(String(field.params['max'] ?? '')) }
              : field.params
          }
        });
        control?.markAsTouched();
      }
      this.failure.set({ key: 'treasury.lineCorrection.invalid', params: {} });
      return;
    }
    this.failure.set(reconciliationError(failure));
  }

  private t(key: string): string {
    return this.translate.instant(`treasury.${key}`) as string;
  }
}
