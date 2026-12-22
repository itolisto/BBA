import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { BankMovementResponse, CustomerNoteResponse, ReceiptResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { SalApi } from '@bba/api/sal';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { canLookUpDimensions, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { CUSTOMER_NOTE_REASON_LENGTH, feeRequestBody } from '../customer-note-rules';
import { noteRefusalParams } from './note-errors';

export interface FeeDialogData {
  /** A `DEVUELTO` receipt with its live return (`receipt.return`) and its bank account. */
  readonly receipt: ReceiptResponse;
}

/** The cargo requested, or nothing when the dialog was cancelled. */
export type FeeDialogResult = CustomerNoteResponse | undefined;

const MOVEMENTS = 100;

/**
 * "Cargar comisión al cliente" (UC-SAL-029 A1, slice 15c): the bank's fee for a returned cheque, charged to the customer as a cargo.
 * It names the return (the receipt, the customer, the date), lists the bank's debit notes (`NOTA_DEBITO_BANCARIA`, registered) of the
 * receipt's bank account from the return's date on, asks the date, the branch and the reason, and requests the cargo with the
 * return and the movement: the customer, the amount and the counter account are theirs, so none is sent. Another person approves
 * it (UC-SAL-030). Needs `customer_note.create` and `bank.read`; one `Idempotency-Key` per body.
 */
@Component({
  selector: 'bba-fee-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    ReasonComponent,
    SelectComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.fee.title' | translate: { number: receipt.number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <dl class="facts" data-testid="fee-receipt">
            <div>
              <dt class="text-caption">{{ 'sales.receipt.customer' | translate }}</dt>
              <dd>{{ receipt.customer.legalName }}</dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.return.cheque' | translate }}</dt>
              <dd class="mono">{{ receipt.reference ?? '—' }}</dd>
            </div>
            @if (receipt.return; as live) {
              <div>
                <dt class="text-caption">{{ 'sales.return.date' | translate }}</dt>
                <dd>{{ date(live.returnDate) }}</dd>
              </div>
            }
            @if (receipt.bankAccount; as bank) {
              <div>
                <dt class="text-caption">{{ 'sales.receipt.account' | translate }}</dt>
                <dd>{{ bank.name }} · {{ bank.bankName }}</dd>
              </div>
            }
          </dl>
          @if (loading()) {
            <bba-spinner [label]="'sales.fee.loading' | translate" />
          } @else if (loadFailure(); as failed) {
            <bba-banner tone="danger" data-testid="fee-load-failure">{{ failed.key | translate }}</bba-banner>
          } @else if (movementOptions().length === 0) {
            <bba-banner tone="info" data-testid="fee-no-movements">{{ 'sales.fee.noMovements' | translate }}</bba-banner>
          } @else {
            <bba-select
              data-testid="fee-movement"
              [label]="'sales.fee.movement' | translate"
              [control]="movementId"
              [options]="movementOptions()"
              [hint]="'sales.fee.movementHint' | translate"
            />
          }
          <bba-date-input
            data-testid="fee-date"
            [label]="'sales.fee.date' | translate"
            [control]="noteDate"
            [min]="receipt.return?.returnDate ?? null"
            [max]="today"
            name="noteDate"
          />
          @if (canDimensions) {
            <bba-select
              data-testid="fee-branch"
              [label]="'sales.fee.branch' | translate"
              [control]="branchId"
              [options]="branchOptions()"
            />
          }
          <bba-field
            data-testid="fee-reason"
            [label]="'sales.fee.reason' | translate"
            [control]="reason"
            [multiline]="true"
            [rows]="2"
            [maxLength]="reasonLength"
            [hint]="'sales.fee.reasonHint' | translate"
          />
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="fee-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-reason data-testid="fee-blocked" [text]="blocked()" />
        <bba-button variant="text" [label]="'sales.cash.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="request_quote"
          data-testid="confirm-fee"
          [label]="'sales.fee.confirm' | translate"
          [loading]="saving()"
          [disabled]="loading() || !!blocked()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(10rem, 100%), 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
      overflow-wrap: anywhere;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class FeeDialog implements OnInit {
  private readonly data = inject<FeeDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<FeeDialog, FeeDialogResult>>(MatDialogRef);
  private readonly api = inject(SalApi);
  private readonly bank = inject(TreApi);
  private readonly dimensions = inject(DimApi);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  private readonly key = new IdempotencyKey();
  private sentBody: string | null = null;

  protected readonly receipt = this.data.receipt;
  protected readonly today = todayInGuatemala();
  protected readonly canDimensions = canLookUpDimensions((code) => this.session.can(code));
  protected readonly reasonLength = CUSTOMER_NOTE_REASON_LENGTH;
  protected readonly movementId = new FormControl<string | null>(null, Validators.required);
  protected readonly noteDate = new FormControl(this.today, { nonNullable: true, validators: Validators.required });
  protected readonly branchId = new FormControl<string | null>(null, Validators.required);
  protected readonly reason = new FormControl('', {
    nonNullable: true,
    validators: [
      Validators.required,
      Validators.maxLength(CUSTOMER_NOTE_REASON_LENGTH),
      (c) => (c.value.trim() === '' ? { required: true } : null)
    ]
  });
  /** The form the controls belong to: without `[formGroup]` the browser would submit the page itself (components.md). */
  protected readonly form = new FormGroup({
    movementId: this.movementId,
    noteDate: this.noteDate,
    branchId: this.branchId,
    reason: this.reason
  });
  protected readonly loading = signal(true);
  protected readonly loadFailure = signal<{ key: string } | null>(null);
  protected readonly movements = signal<readonly BankMovementResponse[]>([]);
  protected readonly branches = signal<SelectOption[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly movementOptions = computed<SelectOption[]>(() =>
    this.movements().map((movement) => ({
      value: movement.id,
      label: this.translate.instant('sales.fee.movementOption', {
        date: formatDate(movement.date),
        reference: movement.bankReference,
        amount: formatMoney(movement.amount),
        concept: movement.concept
      }) as string
    }))
  );
  protected readonly branchOptions = computed(() => this.branches());
  /**
   * Why the cargo cannot be requested from here, said beside the button (UX-1): without a bank debit note of the return's account there
   * is nothing to charge, and without the dimension lookup the branch the note requires cannot be chosen. The reason's text is not one:
   * the button stays enabled and the field says what is missing on submit.
   */
  protected readonly blocked = computed(() => {
    if (this.loading() || this.loadFailure()) return null;
    if (this.movementOptions().length === 0) return 'sales.fee.blocked.noMovements';
    return this.canDimensions ? null : 'sales.fee.blocked.noBranch';
  });
  constructor() {
    // One look per module (UX-5): the dialog is Cuentas por cobrar's wherever it is opened from.
    this.dialogRef.addPanelClass('navy-dialog');
  }

  ngOnInit(): void {
    void this.start();
  }

  /** The bank account's fee notes since the return, and the branches; a failure is said in place of the movements. */
  private async start(): Promise<void> {
    try {
      const account = this.receipt.bankAccount;
      const from = this.receipt.return?.returnDate;
      const [answer, options] = await Promise.all([
        account
          ? firstValueFrom(
              this.bank.listBankMovements({
                query: {
                  bankAccountId: account.id,
                  kind: ['NOTA_DEBITO_BANCARIA'],
                  status: ['REGISTRADO'],
                  ...(from ? { from } : {}),
                  sort: '-date',
                  page: 1,
                  size: MOVEMENTS
                }
              })
            )
          : Promise.resolve({ items: [] as BankMovementResponse[] }),
        this.canDimensions ? loadDimensionOptions(this.dimensions) : Promise.resolve(null)
      ]);
      this.movements.set(answer.items);
      if (options)
        this.branches.set(
          options.branches.map((branch) => ({ value: branch.value, label: `${branch.code ?? ''} ${branch.label}`.trim() }))
        );
    } catch (error) {
      this.loadFailure.set({ key: errorKey(toApiError(error).code) });
    } finally {
      this.loading.set(false);
    }
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const returnId = this.receipt.return?.id;
    if (!returnId || this.form.invalid || this.reason.value.trim() === '') return;
    const body = feeRequestBody({
      receiptReturnId: returnId,
      bankMovementId: this.movementId.value!,
      noteDate: this.noteDate.value,
      branchId: this.branchId.value!,
      reason: this.reason.value
    });
    const text = JSON.stringify(body);
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(this.api.requestCustomerNote({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.key.renew();
      this.dialogRef.close(saved);
    } catch (error) {
      this.refused(toApiError(error));
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The refusal in words (`SAL_FEE_MOVEMENT_INVALID` carries the reason in params); field errors go under their fields. */
  private refused(failure: ApiError): void {
    for (const item of failure.fieldErrors) {
      const control = this.form.get(item.field);
      if (control) {
        control.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
        control.markAsTouched();
      }
    }
    const params = noteRefusalParams(failure, (key, raw) => {
      const full = `sales.${key}`;
      const text = this.translate.instant(full) as string;
      return text === full ? raw : text;
    });
    this.failure.set({ key: errorKey(failure.code), params });
  }
}
