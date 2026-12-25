import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { RouterLink } from '@angular/router';
import type { ReceiptResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, type ConfirmErrorLink, FieldComponent, TableComponent, formatDate, formatMoney } from '@bba/ui';
import { reconciledVoidLink, reconciledVoidParams } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { RETURN_REASON_LENGTH, balancesAfterReturn, isStopped } from '../receipt-rules';

export interface ReturnDialogData {
  /** `record`: "Registrar cheque devuelto" (UC-SAL-011); `void`: "Anular devolución" (UC-SAL-012). */
  readonly mode: 'record' | 'void';
  readonly receipt: ReceiptResponse;
}

/** The receipt after the write, or a refusal that changed what the page shows (another state or version). */
export type ReturnDialogResult = { readonly saved: ReceiptResponse } | { readonly reload: true };

/**
 * A cheque's return and its void, on the receipt's page.
 *
 * - "Registrar cheque devuelto" (UC-SAL-011 step 1): names the receipt, the customer, the cheque's number, the amount and, for
 *   `bank.read`, the bank account; lists the sales it reopens with their balance after the return and their due dates; says the
 *   return posts today and that the customer will owe it again (and, A3, that a stopped customer shows a balance again), with a link
 *   to "Bloquear cliente" for who holds `customer.block`; asks for the reason. Sends the receipt's version on screen as `If-Match`
 *   and one `Idempotency-Key` for the dialog.
 * - "Anular devolución" (UC-SAL-012 step 1): names the return and its entry, lists the sales the receipt pays again with their
 *   balance after the void, says that a confirmation of the cheque's funds is removed (A3), and asks for the reason; `If-Match` the receipt's version, no key (the version guards it).
 *
 * A refusal is said under the form with what to do; a change of state elsewhere (E5 of either, a `412`) closes the dialog so the page
 * reads the receipt again.
 */
@Component({
  selector: 'bba-return-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    RouterLink,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ titleKey | translate: { number: receipt.number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <dl class="facts" data-testid="return-receipt">
            <div>
              <dt class="text-caption">{{ 'sales.receipt.customer' | translate }}</dt>
              <dd>{{ receipt.customer.legalName }}</dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.return.cheque' | translate }}</dt>
              <dd class="mono">{{ receipt.reference ?? '—' }}</dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.receipt.amount' | translate }}</dt>
              <dd class="figure">Q {{ money(receipt.amount) }}</dd>
            </div>
            @if (receipt.bankAccount; as bank) {
              <div>
                <dt class="text-caption">{{ 'sales.receipt.account' | translate }}</dt>
                <dd>{{ bank.name }} · {{ bank.bankName }}</dd>
              </div>
            }
            @if (mode === 'void' && receipt.return; as live) {
              <div>
                <dt class="text-caption">{{ 'sales.return.entry' | translate }}</dt>
                <dd class="mono">{{ live.entry.number }}</dd>
              </div>
              <div>
                <dt class="text-caption">{{ 'sales.return.date' | translate }}</dt>
                <dd>{{ date(live.returnDate) }}</dd>
              </div>
            }
          </dl>
          <!-- The table's own caption is for screen readers; this heading says the same on screen and wraps on a phone. -->
          <p class="text-caption text-secondary table-heading" aria-hidden="true">
            {{ tableKey | translate }}
          </p>
          <bba-table data-testid="return-sales" [label]="tableKey | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'sales.receiptPage.invoice' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'sales.receiptPage.dueDate' | translate }}</th>
                <th scope="col" class="num hide-xs">{{ 'sales.receipt.applied' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.return.balanceAfter' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of rows; track row.lineNo) {
                <tr [attr.data-sale]="row.number">
                  <th scope="row" class="mono cell-nowrap">
                    {{ row.number }}
                    <span class="caption text-secondary show-xs">{{ date(row.dueDate) }}</span>
                  </th>
                  <td class="cell-nowrap hide-xs">{{ date(row.dueDate) }}</td>
                  <td class="num cell-nowrap hide-xs">{{ money(row.amount) }}</td>
                  <td class="num cell-nowrap" data-testid="return-balance-after">
                    @if (row.after === null) {
                      <span class="text-secondary">{{ 'sales.return.voidedSale' | translate }}</span>
                    } @else {
                      {{ money(row.after) }}
                    }
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
          @if (mode === 'record') {
            <p class="note">
              {{
                (voided ? 'sales.return.noteVoidedSale' : 'sales.return.note')
                  | translate: { customer: receipt.customer.legalName, amount: money(receipt.amount) }
              }}
            </p>
            @if (stopped) {
              <bba-banner tone="info" data-testid="return-stopped">{{
                'sales.return.stopped' | translate: { status: stoppedStatus }
              }}</bba-banner>
            }
            @if (canBlock && !stopped) {
              <a
                class="link"
                data-testid="return-block-customer"
                [routerLink]="['/socios/clientes', receipt.customer.id]"
                (click)="cancel()"
                >{{ 'sales.return.blockCustomer' | translate }}</a
              >
            }
          } @else {
            <p class="note">{{ 'sales.returnVoid.note' | translate }}</p>
            @if (receipt.chequeConfirmation) {
              <bba-banner tone="info" data-testid="return-unconfirms">{{ 'sales.returnVoid.unconfirms' | translate }}</bba-banner>
            }
          }
          <bba-field
            data-testid="return-reason"
            [label]="(mode === 'record' ? 'sales.return.reason' : 'sales.returnVoid.reason') | translate"
            [control]="reason"
            [multiline]="true"
            [rows]="2"
            [maxLength]="reasonLength"
            [hint]="'sales.return.reasonHint' | translate"
            [autofocus]="true"
          />
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="return-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
          @if (failed.link; as link) {
            <a class="link error-link" data-testid="return-failure-link" [routerLink]="link.route" (click)="cancel()">{{
              link.label | translate: link.params
            }}</a>
          }
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'sales.cash.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          [tone]="mode === 'void' ? 'warn' : 'default'"
          [icon]="mode === 'void' ? 'block' : 'undo'"
          data-testid="confirm-return"
          [label]="(mode === 'record' ? 'sales.return.confirm' : 'sales.returnVoid.confirm') | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    @use 'breakpoints' as bp;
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
    .figure {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .table-heading {
      margin: 0;
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
      font-weight: var(--font-weight-regular);
    }
    .show-xs {
      display: none;
      @include bp.down(xs) {
        display: block;
      }
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
    .error-link {
      display: inline-block;
      margin-top: var(--space-2);
    }
  `
})
export class ReturnDialog {
  private readonly data = inject<ReturnDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ReturnDialog, ReturnDialogResult>>(MatDialogRef);
  private readonly api = inject(SalApi);
  private readonly translate = inject(TranslateService);
  private readonly store = inject(SessionStore);
  private readonly key = new IdempotencyKey();

  protected readonly mode = this.data.mode;
  protected readonly receipt = this.data.receipt;
  protected readonly titleKey = this.mode === 'record' ? 'sales.return.title' : 'sales.returnVoid.title';
  protected readonly reasonLength = RETURN_REASON_LENGTH;
  protected readonly canBlock = this.store.can('customer.block');
  protected readonly stopped = isStopped(this.receipt.customer.status);
  protected readonly stoppedStatus = this.stopped
    ? this.areaLabel(`customerStatusLower.${this.receipt.customer.status}`, this.receipt.customer.status)
    : '';
  protected readonly rows = balancesAfterReturn(this.receipt.applications ?? [], this.mode);
  /** A voided sale among them: what a returned cheque does to it is not "owed again" as for a live one (BR-SAL-050). */
  protected readonly voided = this.rows.some((row) => row.after === null);
  protected readonly tableKey =
    this.mode === 'void' ? 'sales.returnVoid.paysAgain' : this.voided ? 'sales.return.cheques' : 'sales.return.reopens';
  protected readonly reason = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(RETURN_REASON_LENGTH)]
  });
  /** The form the reason belongs to: without `[formGroup]` the browser would submit the page itself (components.md). */
  protected readonly form = new FormGroup({ reason: this.reason });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown>; link: ConfirmErrorLink | null } | null>(null);

  protected money(cents: number): string {
    return formatMoney(cents);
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
    const reason = this.reason.value.trim();
    // SALES-08: validated on submit, the error under the field (a blank text counts as none).
    if (!reason) this.reason.setErrors({ required: true });
    if (!reason || this.reason.invalid) return;
    const version = { 'If-Match': `"${this.receipt.version}"` };
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      let saved: ReceiptResponse;
      if (this.mode === 'record') {
        saved = await firstValueFrom(
          this.api.returnReceipt(
            { path: { id: this.receipt.id }, header: { ...version, 'Idempotency-Key': this.key.current() } },
            { reason }
          )
        );
      } else {
        saved = await firstValueFrom(this.api.voidReceiptReturn({ path: { id: this.receipt.id }, header: version }, { reason }));
      }
      this.dialogRef.close({ saved });
    } catch (error) {
      if (this.refused(toApiError(error))) return;
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The refusal in words; true when the dialog closed so the page reads the receipt again. */
  private refused(failure: ApiError): boolean {
    const params = { ...failure.params } as Record<string, unknown>;
    switch (failure.code) {
      case 'SAL_RECEIPT_STATUS_INVALID':
      case 'VERSION_CONFLICT':
        // E5 (UC-SAL-011 and UC-SAL-012 E4, E5): voided, returned or applied again elsewhere; the page shows what is stored now.
        this.dialogRef.close({ reload: true });
        return true;
      case 'SAL_RECEIPT_ABOVE_BALANCE':
        // UC-SAL-012 E7: another receipt collected the sale since the return; it is voided first, or the return stays.
        this.failure.set({
          key: 'sales.returnVoid.aboveBalance',
          params: {
            sale: params['sale'] ?? '',
            balance: formatMoney(Number(params['balance'] ?? 0)),
            amount: formatMoney(Number(params['amount'] ?? 0))
          },
          link: null
        });
        return false;
      case 'SAL_SALE_NOT_COLLECTABLE':
        // UC-SAL-012 E8: a sale voided (or its void pending) since the return.
        this.failure.set({ key: 'sales.returnVoid.notCollectable', params: { sale: params['sale'] ?? '' }, link: null });
        return false;
      case 'JRN_VOID_BY_AUTHOR':
        this.failure.set({ key: 'sales.receiptPage.returnVoidBarred', params: {}, link: null });
        return false;
      case 'JRN_PERIOD_CLOSED': {
        const period = `${String(params['month'] ?? '').padStart(2, '0')}/${String(params['year'] ?? '')}`;
        this.failure.set({
          key: this.mode === 'record' ? 'sales.return.periodClosed' : 'sales.returnVoid.periodClosed',
          params: { period },
          link: null
        });
        return false;
      }
      case 'TRE_ENTRY_RECONCILED':
        // UC-SAL-012 E10: the month's bank reconciliation is reopened first (UC-TRE-024); its link for who reads it.
        this.failure.set({
          key: errorKey(failure.code),
          params: reconciledVoidParams(failure),
          link: reconciledVoidLink(this.store.can('bank.read'))(failure)
        });
        return false;
      default:
        if (failure.fieldErrors.length > 0) {
          const onReason = failure.fieldErrors.find((field) => field.field === 'reason');
          if (onReason) {
            this.reason.setErrors({ server: { key: fieldErrorKey(onReason.code), params: onReason.params } });
            this.reason.markAsTouched();
          }
        }
        this.failure.set({ key: errorKey(failure.code), params, link: null });
        return false;
    }
  }

  private areaLabel(key: string, raw: string): string {
    const full = `sales.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }
}
