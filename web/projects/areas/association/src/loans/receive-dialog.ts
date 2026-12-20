import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AssociationLoanResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ButtonComponent, FieldComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Failure, failureOf } from './dialog-failure';
import { ANALYSIS_MAX, REFERENCE_MAX } from './request-rules';

export interface ReceiveDialogData {
  readonly loan: AssociationLoanResponse;
}

/**
 * "Recibir solicitud firmada y registrar dictamen" (UC-ASO-044): the reference of the member's signed request, the analyst's result
 * and the analysis text. The caller is the analyst; the server refuses whoever wrote the quote (`APR_SEGREGATION_OF_DUTIES`), a
 * past date, a changed rate and a duplicate reference, all shown here. A favourable analysis sends the credit to its approval, an
 * unfavourable one ends the request. Closes with the loan, or `conflict` after a `412`.
 */
@Component({
  selector: 'bba-receive-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.requests.receive.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">{{ 'association.requests.receive.note' | translate }}</p>
          <bba-field
            name="requestReference"
            data-testid="receive-reference"
            [label]="'association.requests.receive.reference' | translate"
            [hint]="'association.requests.receive.referenceHint' | translate"
            [control]="form.controls.requestReference"
            [maxLength]="referenceMax"
          />
          <bba-select
            data-testid="receive-result"
            [label]="'association.requests.receive.result' | translate"
            [control]="form.controls.analysisResult"
            [options]="resultOptions"
          />
          <bba-field
            name="analysisText"
            data-testid="receive-text"
            [multiline]="true"
            [rows]="4"
            [label]="'association.requests.receive.text' | translate"
            [hint]="'association.requests.receive.textHint' | translate"
            [control]="form.controls.analysisText"
            [maxLength]="analysisMax"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="receive-error">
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
          data-testid="save-receive"
          [label]="'association.requests.receive.save' | translate"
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
export class ReceiveDialog {
  private readonly data = inject<ReceiveDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ReceiveDialog, AssociationLoanResponse | 'conflict'>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);

  protected readonly referenceMax = REFERENCE_MAX;
  protected readonly analysisMax = ANALYSIS_MAX;
  protected readonly resultOptions: SelectOption[] = ['FAVORABLE', 'DESFAVORABLE'].map((value) => ({
    value,
    label: this.translate.instant(`association.requests.analysis.${value}`) as string
  }));
  protected readonly form = new FormGroup({
    requestReference: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(REFERENCE_MAX)] }),
    analysisResult: new FormControl<string | null>('FAVORABLE', { validators: [Validators.required] }),
    analysisText: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(ANALYSIS_MAX)] })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    if (raw.requestReference.trim() === '') this.form.controls.requestReference.setErrors({ required: true });
    if (raw.analysisText.trim() === '') this.form.controls.analysisText.setErrors({ required: true });
    if (this.form.invalid || !raw.analysisResult) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const loan = this.data.loan;
      const saved = await firstValueFrom(
        this.api.receiveAssociationLoanRequest(
          { path: { id: loan.id }, header: { 'If-Match': `"${loan.version}"` } },
          {
            requestReference: raw.requestReference.trim(),
            analysisResult: raw.analysisResult as 'FAVORABLE' | 'DESFAVORABLE',
            analysisText: raw.analysisText.trim()
          }
        )
      );
      this.dialogRef.close(saved);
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
