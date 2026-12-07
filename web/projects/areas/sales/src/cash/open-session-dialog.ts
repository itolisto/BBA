import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { CashSessionResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { PosApi } from '@bba/api/pos';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, MoneyInputComponent, type SelectOption, SelectComponent, formatMoney } from '@bba/ui';
import { loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_OPENING_FLOAT, openBranchChoice } from '../cash-rules';
import { lastSessionBranch, myOpenSessions } from './cash-choices';

/** UC-POS-003 E2: the float is 0 or more and at most Q1,000,000.00, said in the field's own words. */
function floatRange(control: AbstractControl<number | null>): ValidationErrors | null {
  const value = control.value;
  if (value === null) return null;
  if (value < 0) return { server: { key: 'sales.cash.open.floatNegative', params: {} } };
  return value > MAX_OPENING_FLOAT
    ? { server: { key: 'sales.cash.open.floatTooHigh', params: { max: formatMoney(MAX_OPENING_FLOAT) } } }
    : null;
}

/**
 * "Apertura de caja" (UC-POS-003): the branch (the company's active branches, without those where the user already has an open
 * session; proposed: the branch of the user's last session) and the float, Q0.00 by default; it says the float must be in the drawer
 * and that the user's cash sales and cash receipts at that branch count in the session. One `Idempotency-Key` for the dialog's life
 * (a refusal stores nothing). E3, a session already open there, is said with a way to open it. Closes with the opened session.
 */
@Component({
  selector: 'bba-open-session-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    SelectComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.cash.open.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (loadFailed()) {
            <div class="load-failed">
              <bba-banner tone="danger">{{ 'sales.cash.open.loadFailed' | translate }}</bba-banner>
              <bba-button variant="text" icon="refresh" [label]="'sales.cash.retry' | translate" (clicked)="loadChoices()" />
            </div>
          } @else if (loaded() && branches().length === 0) {
            <bba-banner tone="info" data-testid="no-branch-left">{{ 'sales.cash.open.noBranchLeft' | translate }}</bba-banner>
          }
          <bba-select
            data-testid="open-branch"
            [label]="'sales.cash.branch' | translate"
            [control]="form.controls.branchId"
            [options]="branches()"
          />
          <bba-money-input
            data-testid="open-float"
            [label]="'sales.cash.open.float' | translate"
            [control]="form.controls.openingFloat"
            [hint]="'sales.cash.open.floatHint' | translate"
            name="openingFloat"
          />
          <p class="text-secondary note">{{ 'sales.cash.open.note' | translate }}</p>
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="open-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
          @if (failed.sessionId; as sessionId) {
            <bba-button
              variant="text"
              icon="point_of_sale"
              data-testid="open-existing"
              [label]="'sales.cash.open.goToSession' | translate: failed.params"
              (clicked)="goTo(sessionId)"
            />
          }
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'sales.cash.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="point_of_sale"
          data-testid="confirm-open"
          [label]="'sales.cash.open.confirm' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .note {
      margin: 0;
    }
    .load-failed {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class OpenSessionDialog implements OnInit {
  private readonly dialogRef = inject<MatDialogRef<OpenSessionDialog, CashSessionResponse>>(MatDialogRef);
  /** The branch to propose instead of the last session's (the counter's chosen one), when it is offered. */
  private readonly data = inject<{ readonly branchId?: string | null } | null>(MAT_DIALOG_DATA, { optional: true });
  private readonly api = inject(PosApi);
  private readonly dim = inject(DimApi);
  private readonly router = inject(Router);
  private readonly key = new IdempotencyKey();

  protected readonly form = new FormGroup({
    branchId: new FormControl<string | null>(null, Validators.required),
    openingFloat: new FormControl<number | null>(0, [Validators.required, floatRange])
  });
  protected readonly branches = signal<SelectOption[]>([]);
  protected readonly loaded = signal(false);
  protected readonly loadFailed = signal(false);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown>; sessionId?: string } | null>(null);

  ngOnInit(): void {
    void this.loadChoices();
  }

  protected async loadChoices(): Promise<void> {
    this.loadFailed.set(false);
    try {
      const [dimensions, open, last] = await Promise.all([
        loadDimensionOptions(this.dim),
        myOpenSessions(this.api),
        lastSessionBranch(this.api)
      ]);
      const options = dimensions.branches.map((branch) => ({ value: branch.value, label: `${branch.code ?? ''} ${branch.label}`.trim() }));
      const choice = openBranchChoice(
        options,
        open.map((session) => session.branch.id),
        this.data?.branchId ?? last
      );
      this.branches.set(choice.options);
      if (!this.form.controls.branchId.value && choice.proposed) this.form.controls.branchId.setValue(choice.proposed);
      this.loaded.set(true);
    } catch {
      this.loadFailed.set(true);
    }
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected goTo(sessionId: string): void {
    this.dialogRef.close();
    void this.router.navigate(['/ventas/caja', sessionId]);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const value = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const opened = await firstValueFrom(
        this.api.openCashSession(
          { header: { 'Idempotency-Key': this.key.current() } },
          { branchId: value.branchId!, openingFloat: value.openingFloat ?? 0 }
        )
      );
      this.dialogRef.close(opened);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        this.failure.set({ key: 'sales.cash.invalid', params: {} });
      } else if (failure.code === 'POS_SESSION_ALREADY_OPEN') {
        const sessionId = typeof failure.params['sessionId'] === 'string' ? failure.params['sessionId'] : undefined;
        // E3: a session of the branch whose close waits for review (BR-POS-007) holds the branch as an open one does.
        const key = failure.params['status'] === 'EN_REVISION' ? 'sales.cash.open.inReview' : errorKey(failure.code);
        this.failure.set({ key, params: failure.params, ...(sessionId ? { sessionId } : {}) });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      // A refusal stores nothing: a new try is a new intention with its own key.
      this.key.renew();
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
