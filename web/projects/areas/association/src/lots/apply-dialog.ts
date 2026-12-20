import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AssociationLotResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { IdempotencyKey } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  KeyValueComponent,
  type KeyValueItem,
  MoneyInputComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Failure, failureOf } from '../loans/dialog-failure';
import { lastReturn } from './lot-rules';

export interface ApplyDialogData {
  readonly lot: AssociationLotResponse;
}

/**
 * "Aplicar el retorno" (UC-ASO-066, BR-ASO-026): the last clean return is applied once. The operator retypes the payroll entry's total
 * ("Confirmo el total de la póliza", V338 L41935), which must equal the return's; the server compares it and refuses a different one
 * (`ASO_LOT_TOTAL_MISMATCH`). One `Idempotency-Key` per intention, kept on a retry. Closes with `applied` (the lot is reloaded to show
 * its payments) or `conflict` after a `412`.
 */
@Component({
  selector: 'bba-lot-apply-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    KeyValueComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.lots.apply.title' | translate: { number: data.lot.number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-banner tone="warning">{{ 'association.lots.apply.warning' | translate }}</bba-banner>
          <bba-key-value data-testid="apply-summary" [items]="items" />
          <bba-money-input
            name="confirmTotal"
            data-testid="apply-total"
            [label]="'association.lots.apply.confirm' | translate"
            [hint]="'association.lots.apply.confirmHint' | translate"
            [control]="form.controls.confirmTotal"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="apply-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'association.requests.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-apply"
          [label]="'association.lots.apply.save' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class ApplyDialog {
  protected readonly data = inject<ApplyDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ApplyDialog, 'applied' | 'conflict'>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();
  private readonly returned = lastReturn(this.data.lot);
  protected readonly form = new FormGroup({
    confirmTotal: new FormControl<number | null>(null, { validators: [Validators.required, Validators.min(0)] })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  /** The return the apply uses: its entry's reference and date, and the lot's rows; the total is what the operator retypes. */
  protected readonly items: KeyValueItem[] = this.summary();

  private summary(): KeyValueItem[] {
    const t = (key: string) => this.translate.instant(`association.lots.fields.${key}`) as string;
    const last = this.returned;
    return [
      { label: t('number'), value: this.data.lot.number, mono: true },
      { label: t('rows'), value: String(this.data.lot.rowCount) },
      { label: t('expected'), value: `Q ${formatMoney(this.data.lot.expectedTotal)}` },
      ...(last
        ? [
            { label: t('entryReference'), value: last.payrollEntryReference, mono: true },
            { label: t('entryDate'), value: formatDate(last.payrollEntryDate) }
          ]
        : [])
    ];
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      await firstValueFrom(
        this.api.applyAssociationLot(
          { path: { id: this.data.lot.id }, header: { 'If-Match': `"${this.data.lot.version}"`, 'Idempotency-Key': this.key.current() } },
          { confirmTotal: this.form.getRawValue().confirmTotal! }
        )
      );
      this.key.renew();
      this.dialogRef.close('applied');
    } catch (error) {
      const failure = failureOf(error, (field) => this.form.get(field));
      if (failure.code === 'VERSION_CONFLICT') {
        this.dialogRef.close('conflict');
        return;
      }
      this.failure.set(failure);
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
