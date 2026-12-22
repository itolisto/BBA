import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { StockAdjustmentLineResponse, StockAdjustmentResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, MoneyInputComponent, formatDate, formatMoney, formatQuantity, todayInGuatemala } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { linePath } from '../openings/opening-rules';
import { MAX_VALUE, approvalPrefill, approveBody, exitShort, linesToValue } from './adjustment-rules';

export interface ApproveDialogData {
  /** The adjustment as just read (UC-INV-031): its lines, values and version. */
  readonly adjustment: StockAdjustmentResponse;
}

/** What the dialog closes with: the applied adjustment, or `conflict` when someone changed it meanwhile (412, the page reloads). */
export type ApproveResult = StockAdjustmentResponse | 'conflict';

/**
 * "Aprobar ajuste" (UC-INV-033 step 1): the lines with their values (an exit at the branch's average now, an entry at its value),
 * each entry with no value asking for one, pre-filled at the product's average there (A1), and what the entry posts against, in
 * words (the response names no accounts: the inventory account of each item against the consumption account, or the account the
 * role "Ajustes de inventario" names). "Aprobar" sends the version read as `If-Match` and only the missing values. A refusal is said
 * here (with its figures for the stock); a 412 closes the dialog so the page reloads.
 */
@Component({
  selector: 'bba-adjustment-approve-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    BannerComponent,
    ButtonComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'inventory.adjustmentApprove.title' | translate: { number: adjustment.number } }}</h2>
    <form (submit)="$event.preventDefault(); approveNow()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">
            {{
              'inventory.adjustmentApprove.message'
                | translate
                  : {
                      reason: ('inventory.adjustmentReason.' + adjustment.reason | translate),
                      branch: adjustment.branch.code + ' ' + adjustment.branch.name,
                      date: today
                    }
            }}
          </p>
          <div class="table-wrap">
            <table class="data-table" data-testid="approve-lines">
              <caption class="sr-only">
                {{
                  'inventory.adjustmentPage.lines' | translate
                }}
              </caption>
              <thead>
                <tr>
                  <th scope="col">{{ 'inventory.common.product' | translate }}</th>
                  <th scope="col">{{ 'inventory.adjustmentPage.direction' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.common.quantity' | translate }}</th>
                  <th scope="col" class="num value-col">{{ 'inventory.common.value' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (line of adjustment.lines; track line.lineNo) {
                  <tr data-testid="approve-line" [attr.data-line]="line.lineNo">
                    <th scope="row" class="item">
                      <span class="mono">{{ line.product.code }}</span> {{ line.product.name }}
                    </th>
                    <td>{{ 'inventory.adjustmentDirection.' + line.direction | translate }}</td>
                    <td class="num cell-nowrap">
                      {{ quantity(line.quantity) }} <span class="unit">{{ line.product.unit }}</span>
                    </td>
                    <td class="num">
                      @if (values.get(line.lineNo); as control) {
                        <bba-money-input
                          data-testid="approve-value"
                          [label]="'inventory.adjustmentApprove.entryValue' | translate"
                          [ariaLabel]="
                            'inventory.adjustmentApprove.entryValueOf' | translate: { line: line.lineNo, product: line.product.code }
                          "
                          [control]="control"
                          infoTip="inventory.adjustmentApprove.valueTip"
                        />
                      } @else if (line.direction === 'ENTRADA') {
                        <span class="cell-nowrap">{{ money(line.value) }}</span>
                      } @else if (short(line)) {
                        <span class="short" data-testid="approve-short"
                          ><mat-icon aria-hidden="true">warning</mat-icon
                          >{{ 'inventory.adjustmentPage.short' | translate: { available: quantity(line.available ?? 0) } }}</span
                        >
                      } @else {
                        <span class="cell-nowrap">{{ money(line.estimatedValue) }}</span>
                        <span class="sub text-secondary">{{ 'inventory.adjustmentApprove.atAverage' | translate }}</span>
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
          <bba-banner tone="info" data-testid="approve-posting">
            @if (adjustment.consumptionAccount; as account) {
              {{ 'inventory.adjustmentApprove.postsConsumption' | translate: { account: account.code + ' ' + account.name } }}
            } @else {
              {{ 'inventory.adjustmentApprove.postsAdjustment' | translate }}
            }
          </bba-banner>
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="approve-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'inventory.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="approve-confirm"
          [label]="'inventory.adjustmentApprove.confirm' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .item {
      font-weight: var(--font-weight-regular);
      min-width: 10rem;
    }
    .value-col {
      min-width: 10rem;
    }
    .unit,
    .sub {
      font-size: var(--font-size-caption);
    }
    .sub {
      display: block;
    }
    .unit {
      color: var(--text-secondary);
    }
    .short {
      display: inline-flex;
      gap: var(--space-1);
      align-items: flex-start;
      color: var(--text-primary);
      text-align: left;
    }
    .short mat-icon {
      flex: none;
      width: var(--icon-sm);
      height: var(--icon-sm);
      font-size: var(--icon-sm);
      color: var(--warning);
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class AdjustmentApproveDialog {
  private readonly data = inject<ApproveDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<AdjustmentApproveDialog, ApproveResult>>(MatDialogRef);
  private readonly api = inject(InvApi);

  protected readonly adjustment = this.data.adjustment;
  protected readonly today = formatDate(todayInGuatemala());
  /** One required value per entry line with none (UC-INV-033 A1), pre-filled at the average. */
  protected readonly values = new Map<number, FormControl<number | null>>(
    linesToValue(this.adjustment).map((line) => [
      line.lineNo,
      new FormControl<number | null>(approvalPrefill(line), [Validators.required, Validators.min(1), Validators.max(MAX_VALUE)])
    ])
  );
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected short(line: StockAdjustmentLineResponse): boolean {
    return exitShort(this.adjustment.status, line);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async approveNow(): Promise<void> {
    if (this.saving()) return;
    for (const control of this.values.values()) control.markAsTouched();
    if ([...this.values.values()].some((control) => control.invalid)) {
      this.failure.set({ key: 'inventory.adjustmentApprove.valuesMissing', params: {} });
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    const values = new Map([...this.values].map(([lineNo, control]) => [lineNo, control.value]));
    try {
      const applied = await firstValueFrom(
        this.api.approveStockAdjustment(
          { path: { id: this.adjustment.id }, header: { 'If-Match': `"${this.adjustment.version}"` } },
          approveBody(this.adjustment, values)
        )
      );
      this.dialogRef.close(applied);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        this.dialogRef.close('conflict');
        return;
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
      this.failure.set(this.explain(failure));
    }
  }

  /** A refusal in words: the stock's figures (E4), the line whose value is missing (E5), a field error on its line's value. */
  private explain(failure: ReturnType<typeof toApiError>): { key: string; params: Record<string, unknown> } {
    if (failure.code === 'INV_INSUFFICIENT_STOCK') {
      return {
        key: 'inventory.adjustmentApprove.insufficient',
        params: {
          product: failure.params['product'] ?? '',
          branch: failure.params['branch'] ?? this.adjustment.branch.code,
          available: formatQuantity(Number(failure.params['available'] ?? 0)),
          requested: formatQuantity(Number(failure.params['requested'] ?? 0))
        }
      };
    }
    for (const field of failure.fieldErrors) {
      const { line } = linePath(field.field);
      const lineNo = line === null ? null : (this.approveLines()[line]?.lineNo ?? null);
      const control = lineNo === null ? null : this.values.get(lineNo);
      if (control) {
        control.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        control.markAsTouched();
      }
    }
    if (failure.fieldErrors.length > 0) {
      const first = failure.fieldErrors[0];
      return { key: fieldErrorKey(first.code), params: first.params };
    }
    return { key: errorKey(failure.code), params: failure.params };
  }

  /** The body's lines in the order sent, so a field error `lines[i]` finds its line. */
  private approveLines() {
    return approveBody(this.adjustment, new Map([...this.values].map(([lineNo, control]) => [lineNo, control.value])))?.lines ?? [];
  }
}
