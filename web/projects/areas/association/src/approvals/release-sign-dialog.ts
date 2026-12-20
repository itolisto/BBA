import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AssociationLoanResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ButtonComponent, FieldComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Failure, failureOf } from '../loans/dialog-failure';

export interface ReleaseSignDialogData {
  readonly loanId: string;
  /** The loan's version as the screen read it: sent as `If-Match`. */
  readonly version: number;
  readonly folio: string;
  /** The seats the person holds that have not signed: the ones they may sign as, never empty. */
  readonly seats: readonly string[];
}

/** The longest text of the act that gives the signer the seat (UC-ASO-050). */
const ACT_MAX = 100;

/**
 * "Firmar liberación" (UC-ASO-050, BR-ASO-020): the caller signs as ONE seat, the one chosen here (always sent, so a person who
 * holds several is never ambiguous), and may cite the act that gives them the seat. The second signature authorises the loan,
 * numbers it and issues its disbursement order; the server refuses the same person twice and whoever made the credit, shown here.
 * Closes with the loan, or `conflict` after a `412`.
 */
@Component({
  selector: 'bba-release-sign-dialog',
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
    <h2 mat-dialog-title>{{ 'association.approvals.sign.title' | translate: { folio: data.folio } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">{{ 'association.approvals.sign.note' | translate }}</p>
          <bba-select
            data-testid="sign-seat"
            [label]="'association.approvals.sign.seat' | translate"
            [control]="form.controls.seat"
            [options]="seatOptions"
          />
          <bba-field
            name="actReference"
            data-testid="sign-act"
            [label]="'association.approvals.sign.act' | translate"
            [hint]="'association.approvals.sign.actHint' | translate"
            [control]="form.controls.actReference"
            [maxLength]="actMax"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="sign-error">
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
          icon="how_to_reg"
          data-testid="save-sign"
          [label]="'association.approvals.sign.save' | translate"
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
export class ReleaseSignDialog {
  protected readonly data = inject<ReleaseSignDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ReleaseSignDialog, AssociationLoanResponse | 'conflict'>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);

  protected readonly actMax = ACT_MAX;
  protected readonly seatOptions: SelectOption[] = this.data.seats.map((value) => ({
    value,
    label: this.translate.instant(`association.requests.seat.${value}`) as string
  }));
  protected readonly form = new FormGroup({
    seat: new FormControl<string | null>(this.data.seats[0] ?? null, { validators: [Validators.required] }),
    actReference: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(ACT_MAX)] })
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
    if (this.form.invalid || !raw.seat) return;
    const act = raw.actReference.trim();
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.signAssociationLoanRelease(
          { path: { id: this.data.loanId }, header: { 'If-Match': `"${this.data.version}"` } },
          { seat: raw.seat as 'PRESIDENCIA' | 'VICEPRESIDENCIA' | 'TESORERIA', ...(act !== '' ? { actReference: act } : {}) }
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
