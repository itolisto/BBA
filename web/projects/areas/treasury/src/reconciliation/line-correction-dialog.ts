import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { AccountResponse, CashDepositCorrectionRequest, CashSessionDeposit, CashSessionResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { PosApi } from '@bba/api/pos';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ReasonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  FieldComponent,
  type KeyValueItem,
  KeyValueComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { type DimensionOptions, NO_DIMENSIONS, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import {
  REASON_LENGTH,
  type LineCorrection,
  documentWindow,
  lineCorrection,
  lineWindowEmpty,
  reconciliationError
} from '../reconciliation-rules';

export interface LineCorrectionDialogData {
  readonly statementBankAccountId: string;
  readonly bankAccountName: string;
  readonly lineId: string;
  readonly lineDate: string;
  /** The line's amount, above zero: what the bank credited. */
  readonly lineAmount: number;
  readonly reference: string;
  readonly description: string;
  /** BR-TRE-015: the line's window in the statement's month. */
  readonly min: string;
  readonly max: string;
}

/** What the dialog answers: the deposit's slip and the correction's entry, for the page's notice. */
export interface LineCorrectionResult {
  readonly slip: string;
  readonly entry: string;
}

/** How many closed sessions the picker offers: the latest ones opened on or before the line's date. */
const SESSIONS = 50;

type Dimension = 'costCenterId' | 'businessLineId' | 'projectId';

/**
 * "Corregir depósito de caja" (UC-POS-010 A1), from a pending statement line above zero, for who holds `bank.reconcile`, `cash.read`
 * and `cash.operate`: the treasurer picks the closed session (the latest opened on or before the line's date: no list of deposits
 * exists, so the session first and then its live deposits), then the deposit; the dialog proposes the kind from the line and the
 * deposit ("Se acreditó en otra cuenta" on another account's statement, for the line's amount; on the deposit's own account a
 * shortage or an overage of the difference), the date the window's first day (the later of the line's date, the month's first day
 * and the deposit's date), changeable up to the month end or today, whichever is earlier (BR-TRE-015), and asks for the reason on one line and, for a shortage or an overage,
 * the dimensions of "Diferencias de caja". The correction is matched with the line in the same request (one line to two items for an
 * amount: the deposit's and the correction's). One `Idempotency-Key` per body.
 */
@Component({
  selector: 'bba-line-correction-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    ReasonComponent,
    ComboboxComponent,
    DateInputComponent,
    FieldComponent,
    KeyValueComponent,
    SelectComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'treasury.lineCorrection.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-key-value data-testid="line-correction-line" [items]="facts" />
          @if (afterToday) {
            <bba-banner tone="warning" data-testid="line-after-today">{{
              'treasury.lineWindow.afterToday' | translate: { date: lineDateText }
            }}</bba-banner>
          }
          @if (sessions() === null) {
            <bba-spinner [label]="'treasury.lineCorrection.loadingSessions' | translate" />
          } @else {
            <bba-combobox
              data-testid="line-correction-session"
              [label]="'treasury.lineCorrection.session' | translate"
              [control]="form.controls.sessionId"
              [options]="sessions()!"
              [hint]="sessionsHint()"
            />
          }
          @if (form.controls.sessionId.value) {
            @if (deposits() === null) {
              <bba-spinner [label]="'treasury.lineCorrection.loadingDeposits' | translate" />
            } @else {
              <bba-select
                data-testid="line-correction-deposit"
                [label]="'treasury.lineCorrection.deposit' | translate"
                [control]="form.controls.depositId"
                [options]="depositOptions()"
                [hint]="depositOptions().length === 0 ? ('treasury.lineCorrection.noDeposits' | translate) : null"
              />
            }
          }
          @if (proposal(); as proposed) {
            @if ('problem' in proposed) {
              <bba-banner tone="warning" data-testid="line-correction-problem">{{
                'treasury.lineCorrection.problem.' + proposed.problem | translate: { credited: money(deposit()?.credited ?? 0) }
              }}</bba-banner>
            } @else {
              <p class="proposal" data-testid="line-correction-kind" aria-live="polite">
                {{ 'treasury.lineCorrection.kind.' + proposed.kind | translate: { amount: money(proposed.amount) } }}
              </p>
              <div class="grid">
                <bba-date-input
                  data-testid="line-correction-date"
                  [label]="'treasury.lineCorrection.date' | translate"
                  [control]="form.controls.date"
                  [min]="window()?.min ?? data.min"
                  [max]="window()?.max ?? data.max"
                  name="date"
                />
              </div>
              <bba-field
                data-testid="line-correction-reason"
                [label]="'treasury.lineCorrection.reason' | translate"
                [control]="form.controls.reason"
                [maxLength]="reasonLength"
                [hint]="'treasury.lineCorrection.reasonHint' | translate"
                name="reason"
              />
              @if (proposed.kind !== 'OTRA_CUENTA' && canDimensions) {
                <fieldset class="dimensions">
                  <legend class="text-caption text-secondary">{{ 'treasury.lineCorrection.dimensions' | translate }}</legend>
                  <div class="grid">
                    <bba-combobox
                      [label]="'treasury.movement.costCenter' | translate"
                      [control]="form.controls.costCenterId"
                      [options]="dimensions()['cost-centers']"
                      [hint]="dimensionHint('costCenterId')"
                    />
                    <bba-combobox
                      [label]="'treasury.movement.businessLine' | translate"
                      [control]="form.controls.businessLineId"
                      [options]="dimensions()['business-lines']"
                      [hint]="dimensionHint('businessLineId')"
                    />
                    <bba-combobox
                      [label]="'treasury.movement.project' | translate"
                      [control]="form.controls.projectId"
                      [options]="dimensions().projects"
                      [hint]="dimensionHint('projectId')"
                    />
                  </div>
                </fieldset>
              }
              <p class="text-secondary text-caption note">{{ 'treasury.lineCorrection.note' | translate }}</p>
            }
          }
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="line-correction-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
          @if (failed.systemAccounts) {
            <bba-button
              variant="text"
              icon="account_tree"
              [label]="'treasury.settlementDialog.systemAccounts' | translate"
              (clicked)="openSystemAccounts()"
            />
          }
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-reason data-testid="save-block" [text]="block()" />
        <bba-button variant="text" [label]="'treasury.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="edit"
          data-testid="save-line-correction"
          [label]="'treasury.lineCorrection.save' | translate"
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
    .proposal {
      margin: 0;
      font-weight: var(--font-weight-semibold);
    }
    .dimensions {
      margin: 0;
      padding: 0;
      border: 0;
      min-width: 0;
    }
    .dimensions legend {
      padding: 0;
      margin-bottom: var(--space-2);
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class LineCorrectionDialog implements OnInit {
  protected readonly data = inject<LineCorrectionDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<LineCorrectionDialog, LineCorrectionResult>>(MatDialogRef);
  private readonly pos = inject(PosApi);
  private readonly coa = inject(CoaApi);
  private readonly dim = inject(DimApi);
  private readonly translate = inject(TranslateService);
  private readonly store = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();
  private sentBody: string | null = null;

  protected readonly reasonLength = REASON_LENGTH;
  protected readonly canDimensions = this.store.can('dimension.read');
  /** BR-TRE-015: a line dated after today has an empty window; the dialog says so and records nothing until that day. */
  protected readonly afterToday = lineWindowEmpty(this.data);
  protected readonly lineDateText = formatDate(this.data.lineDate);
  protected readonly facts: KeyValueItem[] = [
    { label: this.t('lineCorrection.bankAccount'), value: this.data.bankAccountName },
    { label: this.t('settlementDialog.lineDate'), value: formatDate(this.data.lineDate) },
    { label: this.t('lineCorrection.lineAmount'), value: `Q ${formatMoney(this.data.lineAmount)}` },
    {
      label: this.t('statement.description'),
      value: [this.data.description, this.data.reference].filter((text) => !!text).join(' · ') || null
    }
  ];

  protected readonly form = new FormGroup({
    sessionId: new FormControl<string | null>(null, Validators.required),
    depositId: new FormControl<string | null>(null, Validators.required),
    date: new FormControl(this.data.min, { nonNullable: true, validators: [Validators.required] }),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(REASON_LENGTH)] }),
    costCenterId: new FormControl<string | null>(null),
    businessLineId: new FormControl<string | null>(null),
    projectId: new FormControl<string | null>(null)
  });
  private readonly values = toSignal(this.form.valueChanges.pipe(startWith(null)), { initialValue: null });

  /** The closed sessions offered, null while they load. */
  protected readonly sessions = signal<ComboOption[] | null>(null);
  protected readonly sessionsHint = signal<string | null>(null);
  /** The picked session's live deposits, null while they load. */
  protected readonly deposits = signal<CashSessionDeposit[] | null>(null);
  private session: CashSessionResponse | null = null;
  protected readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);
  private readonly differenceAccount = signal<AccountResponse | null>(null);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown>; systemAccounts?: boolean } | null>(null);

  protected readonly depositOptions = computed<SelectOption[]>(() =>
    (this.deposits() ?? []).map((deposit) => ({
      value: deposit.id,
      label: [
        formatDate(deposit.depositDate),
        deposit.slipReference,
        `Q ${formatMoney(deposit.amount)}`,
        deposit.bankAccount ? deposit.bankAccount.name : null
      ]
        .filter((part) => !!part)
        .join(' · ')
    }))
  );
  protected readonly deposit = computed(() => {
    this.values();
    const id = this.form.controls.depositId.value;
    return (this.deposits() ?? []).find((deposit) => deposit.id === id) ?? null;
  });
  protected readonly proposal = computed<LineCorrection | null>(() => {
    const deposit = this.deposit();
    if (!deposit) return null;
    return lineCorrection(this.data.lineAmount, this.data.statementBankAccountId, {
      amount: deposit.amount,
      credited: deposit.credited,
      depositDate: deposit.depositDate,
      bankAccountId: deposit.bankAccount?.id ?? null,
      corrected: deposit.corrections.some((correction) => correction.status === 'REGISTRADA'),
      reconciled: !!deposit.reconciliation,
      barred: this.barOf(deposit)
    });
  });
  /** E12: the date from the later of the line's window start and the deposit's date, to the window's end (the month end or today). */
  protected readonly window = computed(() => {
    const deposit = this.deposit();
    return deposit ? documentWindow({ min: this.data.min, max: this.data.max }, deposit.depositDate) : null;
  });
  /** Why "save" waits (states.md, "Disabled with a reason"): the first thing missing. */
  protected readonly block = computed<string | null>(() => {
    this.values();
    if (!this.proposal() || !('kind' in this.proposal()!)) return 'treasury.dialog.block.pick';
    if (this.form.controls.reason.value.trim() === '') return 'treasury.dialog.block.reason';
    return null;
  });
  protected readonly ready = computed(() => {
    this.values();
    const proposal = this.proposal();
    return !!proposal && 'kind' in proposal && this.form.controls.reason.value.trim() !== '' && this.window() !== null;
  });
  private readonly requiredDimensions = computed(() => {
    const account = this.differenceAccount();
    const fields = new Set<Dimension>();
    if (account?.requireCostCenter) fields.add('costCenterId');
    if (account?.requireBusinessLine) fields.add('businessLineId');
    if (account?.requireProject) fields.add('projectId');
    return fields;
  });

  ngOnInit(): void {
    this.form.controls.sessionId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => void this.loadDeposits(id));
    this.form.controls.depositId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => {
      // The control emits before the form: the window is read from the deposit picked now, not from the form's last value.
      const picked = (this.deposits() ?? []).find((deposit) => deposit.id === id);
      const window = picked ? documentWindow({ min: this.data.min, max: this.data.max }, picked.depositDate) : null;
      if (window) this.form.controls.date.setValue(window.min);
      this.failure.set(null);
    });
    void this.loadSessions();
    void this.loadChoices();
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected openSystemAccounts(): void {
    this.dialogRef.close();
    void this.router.navigate(['/contabilidad/cuentas-del-sistema']);
  }

  protected dimensionHint(field: Dimension): string {
    return this.translate.instant(
      this.requiredDimensions().has(field) ? 'treasury.lineCorrection.dimensionRequired' : 'treasury.lineCorrection.optional'
    ) as string;
  }

  /** UC-POS-001: the closed sessions opened on or before the line's date, the latest first. */
  private async loadSessions(): Promise<void> {
    try {
      const page = await firstValueFrom(
        this.pos.listCashSessions({ query: { status: ['CERRADA'], to: this.data.lineDate, sort: '-openedAt', size: SESSIONS } })
      );
      this.sessions.set(
        page.items.map((session) => ({
          value: session.id,
          code: session.number,
          label: `${formatDate(session.openingDate)} · ${session.branch.code} ${session.branch.name} · ${session.cashier.name ?? '—'}`
        }))
      );
      if (page.items.length === 0) this.sessionsHint.set(this.t('lineCorrection.noSessions'));
      else if (page.page.hasNext)
        this.sessionsHint.set(this.translate.instant('treasury.lineCorrection.sessionsLimited', { count: SESSIONS }) as string);
    } catch (error) {
      this.sessions.set([]);
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }

  /** UC-POS-010 E5: the caller is the picked session's cashier or recorded [deposit]; the server decides again. */
  private barOf(deposit: CashSessionDeposit): 'CASHIER' | 'DEPOSIT_AUTHOR' | null {
    const me = this.store.me()?.user.id ?? null;
    if (me === null) return null;
    if (this.session?.cashier.id === me) return 'CASHIER';
    return deposit.createdBy === me ? 'DEPOSIT_AUTHOR' : null;
  }

  /** UC-POS-002: the picked session's live deposits (a voided one takes no correction, E7). */
  private async loadDeposits(id: string | null): Promise<void> {
    this.deposits.set(null);
    this.session = null;
    this.form.controls.depositId.setValue(null);
    if (!id) return;
    try {
      const session = await firstValueFrom(this.pos.getCashSession({ path: { id } }));
      if (this.form.controls.sessionId.value !== id) return;
      this.session = session;
      this.deposits.set((session.cashDeposits ?? []).filter((deposit) => deposit.status === 'PENDIENTE_CONCILIACION'));
    } catch (error) {
      this.deposits.set([]);
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }

  /** The dimensions and "Diferencias de caja" with its defaults (only with `account.read`), as the session's own dialog proposes them. */
  private async loadChoices(): Promise<void> {
    const [dimensions, account] = await Promise.all([
      this.canDimensions ? loadDimensionOptions(this.dim).catch(() => NO_DIMENSIONS) : Promise.resolve(NO_DIMENSIONS),
      this.store.can('account.read') ? this.loadDifferenceAccount().catch(() => null) : Promise.resolve(null)
    ]);
    this.dimensions.set(dimensions);
    this.differenceAccount.set(account);
    if (!account) return;
    const offer = (field: Dimension, options: readonly ComboOption[], ref: { id: string; active: boolean } | null | undefined) => {
      if (ref?.active && !this.form.controls[field].value && options.some((option) => option.value === ref.id)) {
        this.form.controls[field].setValue(ref.id);
      }
    };
    offer('costCenterId', dimensions['cost-centers'], account.defaultCostCenter);
    offer('businessLineId', dimensions['business-lines'], account.defaultBusinessLine);
    offer('projectId', dimensions.projects, account.defaultProject);
  }

  private async loadDifferenceAccount(): Promise<AccountResponse | null> {
    const roles = await firstValueFrom(this.coa.listSystemAccounts());
    const id = roles.items.find((item) => item.role === 'CASH_DIFFERENCE')?.account?.id;
    return id ? firstValueFrom(this.coa.getAccount({ path: { id } })) : null;
  }

  protected async save(): Promise<void> {
    if (this.saving() || !this.ready()) return;
    const proposal = this.proposal();
    const deposit = this.deposit();
    const session = this.session;
    if (!proposal || !('kind' in proposal) || !deposit || !session) return;
    const amountKind = proposal.kind !== 'OTRA_CUENTA';
    for (const field of ['costCenterId', 'businessLineId', 'projectId'] as const) {
      const control = this.form.controls[field];
      control.setValidators(amountKind && this.canDimensions && this.requiredDimensions().has(field) ? Validators.required : null);
      control.updateValueAndValidity({ emitEvent: false });
    }
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const value = this.form.getRawValue();
    const body: CashDepositCorrectionRequest = {
      kind: proposal.kind,
      statementLineId: this.data.lineId,
      date: value.date,
      // UC-POS-010 E3: one line, as the database keeps it.
      reason: value.reason.replace(/[\u0000-\u001f\u007f]+/g, ' ').trim(),
      ...(amountKind && value.costCenterId ? { costCenterId: value.costCenterId } : {}),
      ...(amountKind && value.businessLineId ? { businessLineId: value.businessLineId } : {}),
      ...(amountKind && value.projectId ? { projectId: value.projectId } : {})
    };
    const text = JSON.stringify({ ...body, deposit: deposit.id });
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.pos.correctCashDeposit(
          { path: { id: session.id, depositId: deposit.id }, header: { 'Idempotency-Key': this.key.current() } },
          body
        )
      );
      const after = saved.cashDeposits?.find((item) => item.id === deposit.id);
      this.dialogRef.close({ slip: deposit.slipReference, entry: after?.corrections[0]?.entry.number ?? '—' });
    } catch (error) {
      await this.refused(toApiError(error));
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private async refused(failure: ApiError): Promise<void> {
    const params = { ...failure.params } as Record<string, unknown>;
    switch (failure.code) {
      case 'POS_DEPOSIT_STATUS_INVALID':
      case 'POS_DEPOSIT_HAS_CORRECTIONS':
      case 'POS_SESSION_NOT_CLOSED':
        // The deposit changed elsewhere (voided, corrected first): its session is read again and the refusal said.
        await this.loadDeposits(this.form.controls.sessionId.value);
        this.failure.set({ key: errorKey(failure.code), params });
        return;
      case 'POS_CORRECTION_ABOVE_DEPOSIT':
        this.failure.set({
          key: 'treasury.lineCorrection.aboveCredited',
          params: { available: formatMoney(Number(params['available'] ?? 0)) }
        });
        return;
      case 'POS_CORRECTION_SAME_PERSON':
        // E5: the session's cashier, or whoever recorded the deposit (BR-POS-009 as revised).
        this.failure.set({
          key: params['role'] === 'DEPOSIT_AUTHOR' ? 'treasury.lineCorrection.problem.DEPOSIT_AUTHOR' : 'treasury.lineCorrection.cashier',
          params: {}
        });
        return;
      case 'TRE_LINE_AMOUNT_MISMATCH':
        this.failure.set({
          key: 'treasury.lineCorrection.amountMismatch',
          params: { lineAmount: formatMoney(Number(params['lineAmount'] ?? 0)) }
        });
        return;
      case 'SAL_SYSTEM_ACCOUNT_MISSING':
        this.failure.set({
          key: 'treasury.lineCorrection.roleMissing',
          params: {},
          systemAccounts: this.store.can('account.update')
        });
        return;
      default:
        if (failure.fieldErrors.length > 0) {
          for (const field of failure.fieldErrors) {
            const control = this.form.get(field.field);
            const key =
              field.field === 'reason' && field.code === 'INVALID_FORMAT'
                ? 'treasury.lineCorrection.reasonOneLine'
                : field.field === 'date' && field.code === 'OUT_OF_RANGE'
                  ? 'treasury.lineCorrection.dateOutOfRange'
                  : fieldErrorKey(field.code);
            const shown =
              field.field === 'date'
                ? {
                    min: formatDate(String(field.params['min'] ?? this.data.min)),
                    max: formatDate(String(field.params['max'] ?? this.data.max))
                  }
                : field.params;
            control?.setErrors({ server: { key, params: shown } });
            control?.markAsTouched();
          }
          this.failure.set({ key: 'treasury.lineCorrection.invalid', params: {} });
          return;
        }
        this.failure.set(reconciliationError(failure));
    }
  }

  private t(key: string): string {
    return this.translate.instant(`treasury.${key}`) as string;
  }
}
