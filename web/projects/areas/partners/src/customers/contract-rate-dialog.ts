import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { ContractLineView, CustomerContractView } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, DateInputComponent, MoneyInputComponent, formatDate, formatMoney, todayInGuatemala } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

export interface ContractRateDialogData {
  readonly customerId: string;
  readonly contract: CustomerContractView;
  readonly line: ContractLineView;
}

/**
 * "Nueva tarifa" (UC-CLI-024; BR-BIL-006): a line's rate from a date, IVA included, per hour of a post or per unit of a rental.
 * Added, never edited: the rate in force on a date is the latest starting on or before it. Closes with `true` once saved.
 */
@Component({
  selector: 'bba-contract-rate-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ 'partners.contracts.rates.title' | translate: { reference: data.contract.reference, number: data.line.number } }}
    </h2>
    <mat-dialog-content>
      <form class="form-stack" [formGroup]="form" (ngSubmit)="save()" novalidate>
        <p class="text-secondary">
          {{ (data.line.kind === 'PUESTO' ? 'partners.contracts.rates.perHour' : 'partners.contracts.rates.perUnit') | translate }}
          @if (data.line.rate; as rate) {
            {{ 'partners.contracts.rates.current' | translate: { rate: money(rate.rate), date: date(rate.validFrom) } }}
          }
        </p>
        <bba-date-input data-testid="rate-from" [label]="'partners.contracts.rates.validFrom' | translate" [control]="validFrom" />
        <bba-money-input data-testid="rate-amount" [label]="'partners.contracts.rates.rate' | translate" [control]="rate" />
        <button type="submit" hidden></button>
      </form>
      @if (failure(); as failure) {
        <div class="form-error" role="alert">
          <mat-icon aria-hidden="true">error</mat-icon>
          <span>{{ failure }}</span>
        </div>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button variant="text" [label]="'partners.contracts.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
      <bba-button
        variant="filled"
        icon="check"
        data-testid="rate-save"
        [label]="'partners.contracts.rates.save' | translate"
        [loading]="saving()"
        (clicked)="save()"
      />
    </mat-dialog-actions>
  `,
  styles: `
    p {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class ContractRateDialog {
  protected readonly data = inject<ContractRateDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<ContractRateDialog, boolean>>(MatDialogRef);
  private readonly api = inject(CliApi);
  private readonly translate = inject(TranslateService);

  protected readonly validFrom = new FormControl(todayInGuatemala(), { nonNullable: true });
  protected readonly rate = new FormControl<number | null>(null);
  /** The group makes Angular handle the submit: a bare `<form>` would submit natively on Enter and reload the page. */
  protected readonly form = new FormGroup({ validFrom: this.validFrom, rate: this.rate });
  protected readonly saving = signal(false);
  protected readonly failure = signal<string | null>(null);

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected cancel(): void {
    if (!this.saving()) this.ref.close(false);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    const validFrom = this.validFrom.value;
    const rate = this.rate.value;
    if (!validFrom || rate === null || rate < 1) {
      this.failure.set(this.translate.instant('partners.contracts.rates.missing') as string);
      return;
    }
    this.saving.set(true);
    this.ref.disableClose = true;
    try {
      await firstValueFrom(
        this.api.addCustomerContractRate(
          { path: { id: this.data.customerId, contractId: this.data.contract.id, lineId: this.data.line.id } },
          { validFrom, rate }
        )
      );
      this.ref.close(true);
    } catch (error) {
      const failure = toApiError(error);
      const field = failure.fieldErrors[0];
      this.failure.set(
        field
          ? (this.translate.instant('partners.contracts.refused', {
              field: this.translate.instant(`partners.contracts.rates.field.${field.field}`),
              problem: this.translate.instant(fieldErrorKey(field.code))
            }) as string)
          : (this.translate.instant(errorKey(failure.code), failure.params) as string)
      );
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }
}
