import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AdvanceResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ReasonComponent,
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
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { documentWindow, lineWindowEmpty, reconciliationError, refundCandidates, refundFloor } from '../reconciliation-rules';

export interface LineRefundDialogData {
  readonly bankAccountId: string;
  readonly bankAccountName: string;
  readonly lineId: string;
  readonly lineDate: string;
  /** The line's amount, above zero: the supplier's deposit. */
  readonly lineAmount: number;
  readonly reference: string;
  readonly description: string;
  readonly min: string;
  readonly max: string;
}

/** What the dialog answers: the refund and its entry, for the page's notice. */
export interface LineRefundResult {
  readonly number: string;
  readonly entry: string;
}

/** The advances read to find the line's amount: the paid ones with a balance, a page. */
const ADVANCES = 200;
/** UC-PAY-033 E2: the deposit's reference, 1 to 40 on one line. */
const REFERENCE_LENGTH = 40;

/**
 * "Registrar reintegro de anticipo" (UC-PAY-033 A1; slice 14c-1 stage d), from a pending statement line above zero, for who holds
 * `bank.reconcile`, `advance.read` and `advance_refund.create`: the treasurer picks the paid advance the supplier gives money back
 * from (its balance at least the line's amount), the date (the line's window, not before the advance nor the payment that paid it,
 * BR-TRE-015) and the deposit's reference (the line's, editable). The refund posts its IN entry and is matched with the line in the
 * same request, through purchasing's endpoint (`@bba/api`); one `Idempotency-Key` per body.
 */
@Component({
  selector: 'bba-line-refund-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    ReasonComponent,
    DateInputComponent,
    FieldComponent,
    KeyValueComponent,
    SelectComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'treasury.lineRefund.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-key-value data-testid="line-refund-line" [items]="facts" />
          @if (afterToday) {
            <bba-banner tone="warning" data-testid="line-after-today">{{
              'treasury.lineWindow.afterToday' | translate: { date: lineDateText }
            }}</bba-banner>
          }
          @if (advances() === null) {
            <bba-spinner [label]="'treasury.lineRefund.loading' | translate" />
          } @else {
            <bba-select
              data-testid="line-refund-advance"
              [label]="'treasury.lineRefund.advance' | translate"
              [control]="form.controls.advanceId"
              [options]="options()"
              [hint]="advancesHint()"
            />
          }
          @if (advance(); as picked) {
            <p class="text-secondary note" data-testid="line-refund-balance">
              {{
                'treasury.lineRefund.balance'
                  | translate: { supplier: picked.supplier.legalName, balance: money(picked.balance), amount: money(data.lineAmount) }
              }}
            </p>
            @if (detailLoading()) {
              <bba-spinner [label]="'treasury.lineRefund.loadingAdvance' | translate" />
            } @else if (window(); as span) {
              <div class="grid">
                <bba-date-input
                  data-testid="line-refund-date"
                  [label]="'treasury.lineRefund.date' | translate"
                  [control]="form.controls.date"
                  [min]="span.min"
                  [max]="span.max"
                  name="date"
                />
              </div>
            } @else if (detail()) {
              <bba-banner tone="warning" data-testid="line-refund-no-window">{{ 'treasury.lineRefund.noWindow' | translate }}</bba-banner>
            }
            <bba-field
              data-testid="line-refund-reference"
              [label]="'treasury.lineRefund.reference' | translate"
              [control]="form.controls.reference"
              [maxLength]="referenceLength"
              name="reference"
            />
            <p class="text-secondary text-caption note">{{ 'treasury.lineRefund.note' | translate }}</p>
          }
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="line-refund-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-reason data-testid="save-block" [text]="block()" />
        <bba-button variant="text" [label]="'treasury.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="savings"
          data-testid="save-line-refund"
          [label]="'treasury.lineRefund.save' | translate"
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
export class LineRefundDialog implements OnInit {
  protected readonly data = inject<LineRefundDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<LineRefundDialog, LineRefundResult>>(MatDialogRef);
  private readonly pay = inject(PayApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();
  private sentBody: string | null = null;

  protected readonly referenceLength = REFERENCE_LENGTH;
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
    advanceId: new FormControl<string | null>(null, Validators.required),
    date: new FormControl(this.data.min, { nonNullable: true, validators: [Validators.required] }),
    // The line's reference is the deposit's by default; it may be empty or longer than the refund takes, so it stays editable.
    reference: new FormControl(this.data.reference.trim().slice(0, REFERENCE_LENGTH), {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(REFERENCE_LENGTH)]
    })
  });
  private readonly values = toSignal(this.form.valueChanges.pipe(startWith(null)), { initialValue: null });

  protected readonly advances = signal<AdvanceResponse[] | null>(null);
  protected readonly advancesHint = signal<string | null>(null);
  /** The advance as read on its own: its payments give the date floor (UC-PAY-033 E9). */
  protected readonly detail = signal<AdvanceResponse | null>(null);
  protected readonly detailLoading = signal(false);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly options = computed<SelectOption[]>(() =>
    (this.advances() ?? []).map((advance) => ({
      value: advance.id,
      label: [
        advance.number,
        advance.supplier.legalName,
        `${this.t('lineRefund.balanceShort')} Q ${formatMoney(advance.balance)}`,
        formatDate(advance.advanceDate)
      ].join(' · ')
    }))
  );
  protected readonly advance = computed(() => {
    this.values();
    const id = this.form.controls.advanceId.value;
    return (this.advances() ?? []).find((advance) => advance.id === id) ?? null;
  });
  /** The line's window from the advance's floor: its date and its posted payment's (BR-TRE-015, UC-PAY-033 E9). */
  protected readonly window = computed(() => {
    const picked = this.detail();
    return picked ? documentWindow({ min: this.data.min, max: this.data.max }, refundFloor(picked)) : null;
  });
  /** Why "save" waits (states.md, "Disabled with a reason"): the first thing missing. */
  protected readonly block = computed<string | null>(() => {
    this.values();
    if (!this.advance()) return 'treasury.dialog.block.pick';
    if (this.form.controls.reference.value.trim() === '') return 'treasury.dialog.block.reference';
    return null;
  });
  protected readonly ready = computed(() => {
    this.values();
    return !!this.advance() && this.window() !== null && this.form.controls.reference.value.trim() !== '';
  });

  ngOnInit(): void {
    this.form.controls.advanceId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => {
      this.failure.set(null);
      void this.loadDetail(id);
    });
    void this.loadAdvances();
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  /** UC-PAY-027 with `open=true`: the paid advances with a balance, the latest first; those that hold the line's amount are offered. */
  private async loadAdvances(): Promise<void> {
    this.advances.set(null);
    try {
      const page = await firstValueFrom(
        this.pay.listAdvances({
          query: { open: true, kind: ['PROVEEDOR', 'IMPORTACION'], to: this.data.max, sort: '-advanceDate', size: ADVANCES }
        })
      );
      const found = refundCandidates(page.items, this.data.lineAmount);
      this.advances.set(found);
      if (found.length === 1) this.form.controls.advanceId.setValue(found[0].id);
      if (found.length === 0) {
        this.advancesHint.set(
          this.translate.instant(page.page.hasNext ? 'treasury.lineRefund.noneInLatest' : 'treasury.lineRefund.none', {
            amount: formatMoney(this.data.lineAmount),
            count: ADVANCES
          }) as string
        );
      } else if (page.page.hasNext) {
        this.advancesHint.set(this.translate.instant('treasury.lineRefund.latestOnly', { count: ADVANCES }) as string);
      } else {
        this.advancesHint.set(null);
      }
    } catch (error) {
      this.advances.set([]);
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }

  /** UC-PAY-028: the advance with its payments, for the date its refund may not precede. */
  private async loadDetail(id: string | null): Promise<void> {
    this.detail.set(null);
    if (!id) return;
    this.detailLoading.set(true);
    try {
      const advance = await firstValueFrom(this.pay.getAdvance({ path: { id } }));
      if (this.form.controls.advanceId.value !== id) return;
      this.detailLoading.set(false);
      this.detail.set(advance);
      const window = documentWindow({ min: this.data.min, max: this.data.max }, refundFloor(advance));
      if (window) this.form.controls.date.setValue(window.min);
    } catch (error) {
      if (this.form.controls.advanceId.value !== id) return;
      this.detailLoading.set(false);
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }

  protected async save(): Promise<void> {
    if (this.saving() || !this.ready()) return;
    const advance = this.advance();
    if (!advance) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const value = this.form.getRawValue();
    const body = {
      advanceId: advance.id,
      bankAccountId: this.data.bankAccountId,
      refundDate: value.date,
      amount: this.data.lineAmount,
      reference: value.reference.trim(),
      statementLineId: this.data.lineId
    };
    const text = JSON.stringify(body);
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(this.pay.createAdvanceRefund({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close({ number: saved.number, entry: saved.entry.number });
    } catch (error) {
      await this.refused(toApiError(error));
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private async refused(failure: ApiError): Promise<void> {
    const params = { ...failure.params } as Record<string, unknown>;
    switch (failure.code) {
      case 'PAY_ADVANCE_STATUS_INVALID':
      case 'PAY_REFUND_ABOVE_BALANCE':
        // E3, E4: the advance was applied, refunded or cancelled since the list was read: read it again and say so.
        await this.loadAdvances();
        this.failure.set({ key: 'treasury.lineRefund.changed', params: {} });
        return;
      case 'TRE_REFERENCE_DUPLICATE':
        this.form.controls.reference.setErrors({ server: { key: 'treasury.lineRefund.referenceUsed', params: {} } });
        this.form.controls.reference.markAsTouched();
        this.failure.set({ key: errorKey(failure.code), params });
        return;
      case 'TRE_LINE_AMOUNT_MISMATCH':
        this.failure.set({ key: 'treasury.lineRefund.amountMismatch', params: { amount: formatMoney(Number(params['amount'] ?? 0)) } });
        return;
      case 'JRN_PERIOD_CLOSED':
        this.failure.set({
          key: 'treasury.lineReturn.periodClosed',
          params: { month: String(params['month'] ?? '').padStart(2, '0'), year: params['year'] ?? '' }
        });
        return;
      default:
        if (failure.fieldErrors.length > 0) {
          for (const field of failure.fieldErrors) {
            const name = field.field === 'refundDate' ? 'date' : field.field;
            const control = this.form.get(name);
            const date = name === 'date' && field.code === 'OUT_OF_RANGE';
            control?.setErrors({
              server: {
                key: date ? 'treasury.lineCorrection.dateOutOfRange' : fieldErrorKey(field.code),
                params: date
                  ? {
                      min: formatDate(String(field.params['min'] ?? this.data.min)),
                      max: formatDate(String(field.params['max'] ?? this.data.max))
                    }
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
  }

  private t(key: string): string {
    return this.translate.instant(`treasury.${key}`) as string;
  }
}
