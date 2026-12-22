import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AssociationLoanResponse, LoanQuoteRequest, LoanSimulationRequest } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { IdempotencyKey } from '@bba/core';
import { ButtonComponent, FieldComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MemberPicker } from '../savings/member-picker';
import { type Failure, failureOf } from './dialog-failure';
import { PURPOSE_MAX } from './request-rules';

export interface QuoteDialogData {
  /** The body the simulator showed: what is saved is what the person saw (UC-ASO-040). */
  readonly request: LoanSimulationRequest;
  /** The member the request is for when the simulator was opened from a member (`?socio=`); the picker starts with them. */
  readonly memberId?: string | null;
}

/**
 * "Guardar como solicitud" (UC-ASO-040): the member and the purpose of the credit, added to the simulated terms. The server computes
 * the plan again from the same terms and numbers the quote with its folio; it refuses a free rate and a band with no rate
 * (`ASO_RATE_NOT_FORMALISABLE`) and an inactive member, which show here. Closes with the saved loan.
 */
@Component({
  selector: 'bba-quote-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    MemberPicker,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.requests.quote.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">{{ 'association.requests.quote.note' | translate }}</p>
          <div data-testid="quote-member">
            <bba-member-picker
              [label]="'association.requests.quote.member' | translate"
              [control]="form.controls.memberId"
              [preselected]="data.memberId ?? null"
            />
          </div>
          <bba-field
            name="purpose"
            data-testid="quote-purpose"
            [multiline]="true"
            [label]="'association.requests.fields.purpose' | translate"
            [control]="form.controls.purpose"
            [maxLength]="purposeMax"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="quote-error">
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
          data-testid="save-quote"
          [label]="'association.requests.quote.save' | translate"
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
export class QuoteDialog {
  protected readonly data = inject<QuoteDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<QuoteDialog, AssociationLoanResponse>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly key = new IdempotencyKey();

  protected readonly purposeMax = PURPOSE_MAX;
  protected readonly form = new FormGroup({
    memberId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    purpose: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(PURPOSE_MAX)] })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const purpose = this.form.controls.purpose.value.trim();
    if (purpose === '') this.form.controls.purpose.setErrors({ required: true });
    const memberId = this.form.controls.memberId.value;
    if (this.form.invalid || !memberId) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      // The simulation's day base is the integer 360 or 365 at run time (the generator types it as its text).
      const body = { ...this.data.request, memberId, purpose } as unknown as LoanQuoteRequest;
      const saved = await firstValueFrom(this.api.createAssociationLoanQuote({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(saved);
    } catch (error) {
      this.failure.set(failureOf(error, (field) => this.form.get(field)));
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
