import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { ImportFileResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { PurApi } from '@bba/api/pur';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, type ComboOption, ComboboxComponent, formatMoney } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { attachableAdvances } from '../import-rules';

export interface AdvanceAttachDialogData {
  readonly file: ImportFileResponse;
}

/**
 * "Asociar anticipo" (UC-PUR-031): the file's supplier's import advances that are paid, have a balance and are not attached to this
 * file (UC-PAY-027 with `kind=IMPORTACION` and `open=true`, for who holds `advance.read`); one is attached whole. One that another
 * file holds is refused by the API (`PUR_IMPORT_ADVANCE_ATTACHED`). Closes with the file as stored.
 */
@Component({
  selector: 'bba-advance-attach-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    ComboboxComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'purchasing.imports.attachDialog.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">
          {{ 'purchasing.imports.attachDialog.intro' | translate: { number: data.file.number, supplier: data.file.supplierName } }}
        </p>
        @if (loading()) {
          <p class="text-secondary" data-testid="attach-loading">{{ 'purchasing.imports.attachDialog.loading' | translate }}</p>
        } @else if (options().length === 0) {
          <p class="text-secondary" data-testid="attach-none">{{ 'purchasing.imports.attachDialog.none' | translate }}</p>
        } @else {
          <bba-combobox
            data-testid="attach-advance"
            [label]="'purchasing.imports.attachDialog.advance' | translate"
            [control]="form.controls.advanceId"
            [options]="options()"
            [hint]="'purchasing.imports.attachDialog.hint' | translate"
          />
        }
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="attach-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button
          variant="text"
          [label]="'purchasing.imports.attachDialog.cancel' | translate"
          [disabled]="saving()"
          (clicked)="cancel()"
        />
        <bba-button
          type="submit"
          variant="filled"
          icon="link"
          data-testid="attach-save"
          [label]="'purchasing.imports.attachDialog.save' | translate"
          [loading]="saving()"
          [disabled]="options().length === 0"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .intro {
      margin: 0 0 var(--space-3);
    }
  `
})
export class AdvanceAttachDialog implements OnInit {
  protected readonly data = inject<AdvanceAttachDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<AdvanceAttachDialog, ImportFileResponse>>(MatDialogRef);
  private readonly api = inject(PurApi);
  private readonly advances = inject(PayApi);

  protected readonly loading = signal(true);
  protected readonly options = signal<ComboOption[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly form = new FormGroup({ advanceId: new FormControl<string | null>(null, Validators.required) });

  ngOnInit(): void {
    void this.loadAdvances();
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  private async loadAdvances(): Promise<void> {
    try {
      const answer = await firstValueFrom(
        this.advances.listAdvances({
          query: { supplierId: this.data.file.supplierId, kind: ['IMPORTACION'], open: true, sort: 'advanceDate', size: 100 }
        })
      );
      this.options.set(
        attachableAdvances(answer.items, this.data.file).map((advance) => ({
          value: advance.id,
          code: advance.number,
          label: `Q ${formatMoney(advance.balance)} · ${advance.purpose}`
        }))
      );
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    } finally {
      this.loading.set(false);
    }
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.attachImportAdvance({ path: { id: this.data.file.id } }, { advanceId: this.form.controls.advanceId.value! })
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      const first = failure.fieldErrors[0];
      this.failure.set(
        first ? { key: fieldErrorKey(first.code), params: first.params } : { key: errorKey(failure.code), params: failure.params }
      );
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
