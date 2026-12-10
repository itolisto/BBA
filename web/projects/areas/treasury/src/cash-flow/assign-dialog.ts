import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { CashFlowMapRow, CashFlowRubroResponse } from '@bba/api';
import { TreApi } from '@bba/api/tre';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

export interface AssignDialogData {
  readonly account: CashFlowMapRow;
  readonly rubros: readonly CashFlowRubroResponse[];
}

/**
 * "Asignar rubro" (UC-TRE-030): the rubro an account's cash movements are classified under, chosen among the active rubros (the
 * account's own stays offered even if it has been deactivated since). It sends the version of the account's mapping, 0 for an
 * account with none, as `If-Match`; a `412` takes the version the API names and says so, the choice kept. The account's
 * sub-accounts without a rubro of their own take it, which the dialog says. Closes with true once saved.
 */
@Component({
  selector: 'bba-assign-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'treasury.flow.assign.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="account" data-testid="assign-account">
            <span class="mono">{{ data.account.code }}</span> {{ data.account.name }}
          </p>
          @if (conflict()) {
            <bba-banner tone="warning" data-testid="conflict">{{ 'treasury.flow.assign.conflict' | translate }}</bba-banner>
          }
          <bba-select
            [label]="'treasury.flow.fields.rubro' | translate"
            [control]="rubro"
            [options]="options"
            [hint]="(data.account.role === 'GROUP' ? 'treasury.flow.assign.groupHint' : 'treasury.flow.assign.postingHint') | translate"
            data-testid="assign-rubro"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'treasury.flow.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-assign"
          [label]="'treasury.flow.assign.save' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .account {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class AssignDialog {
  protected readonly data = inject<AssignDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<AssignDialog, boolean>>(MatDialogRef);
  private readonly api = inject(TreApi);
  private readonly translate = inject(TranslateService);

  /** The version of the account's mapping: 0 when it has none (UC-TRE-030 E2). */
  private version = this.data.account.own?.version ?? 0;
  protected readonly options: SelectOption[] = this.data.rubros
    .filter((rubro) => rubro.active || rubro.id === this.data.account.own?.rubroId)
    .map((rubro) => ({
      value: rubro.id,
      label: `${rubro.name} · ${this.translate.instant(`treasury.flow.activity.${rubro.activity}`) as string}${rubro.active ? '' : ` (${this.translate.instant('treasury.flow.state.inactive') as string})`}`
    }));
  protected readonly rubro = new FormControl<string | null>(this.data.account.own?.rubroId ?? null, { validators: [Validators.required] });

  /** The group makes Angular handle the submit: a bare `<form>` would submit natively and reload the page. */
  protected readonly form = new FormGroup({ rubro: this.rubro });

  protected readonly saving = signal(false);
  protected readonly conflict = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.rubro.markAsTouched();
    if (this.rubro.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      await firstValueFrom(
        this.api.setCashFlowMapAccount(
          { path: { accountId: this.data.account.accountId }, header: { 'If-Match': `"${this.version}"` } },
          { rubroId: this.rubro.value! }
        )
      );
      this.dialogRef.close(true);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT' && typeof failure.params['current'] !== 'undefined') {
        // UC-TRE-030 E2: someone mapped the account meanwhile; the next save compares with what is stored now.
        this.version = Number(failure.params['current']);
        this.conflict.set(true);
      } else if (failure.fieldErrors.length > 0) {
        this.failure.set({ key: fieldErrorKey(failure.fieldErrors[0].code), params: failure.fieldErrors[0].params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
