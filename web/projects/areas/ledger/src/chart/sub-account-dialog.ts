import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { CoaApi } from '@bba/api/coa';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, KeyValueComponent, type KeyValueItem } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import type { Account } from './chart-tree';

/** What the chart hands the dialog: the grouping account to extend, the code it proposes and the length a code must have. */
export interface SubAccountDialogData {
  readonly parent: Account;
  readonly proposedCode: string | null;
  readonly length: number;
}

/** The codes of UC-COA-005 that belong on the code field rather than above the actions. */
const CODE_ERRORS = new Set(['COA_CODE_IN_USE', 'COA_CODE_NOT_UNDER_PARENT']);

/**
 * "Nueva subcuenta" (UC-COA-005 steps 2 to 4): the parent read only, the proposed code, the name, and what the account will be.
 * The dialog owns its request, with one `Idempotency-Key` for its whole life, and answers the created account.
 */
@Component({
  selector: 'bba-sub-account-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    TranslatePipe,
    ButtonComponent,
    FieldComponent,
    KeyValueComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'ledger.subAccount.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()">
      <mat-dialog-content>
        <bba-key-value [items]="parentFacts" />
        <div class="form-stack fields">
          <bba-field
            [label]="'ledger.subAccount.code' | translate: { digits: data.length }"
            [control]="code"
            inputMode="numeric"
            [maxLength]="data.length"
            [hint]="'ledger.subAccount.codeHint' | translate: { parent: data.parent.code }"
          />
          <bba-field [label]="'ledger.subAccount.name' | translate" [control]="name" [maxLength]="nameLength" />
        </div>
        <p class="role" data-testid="sub-account-role">
          {{ (posting ? 'ledger.subAccount.posting' : 'ledger.subAccount.grouping') | translate }}
        </p>
        <p class="text-caption">{{ 'ledger.subAccount.note' | translate }}</p>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'ledger.subAccount.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button type="submit" variant="filled" icon="add" [label]="'ledger.subAccount.create' | translate" [loading]="saving()" />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .fields,
    .role,
    .form-error {
      margin-top: var(--space-4);
    }
    .role + .text-caption {
      margin-top: var(--space-1);
    }
  `
})
export class SubAccountDialogComponent {
  protected readonly data = inject<SubAccountDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<SubAccountDialogComponent, Account>>(MatDialogRef);
  private readonly api = inject(CoaApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly nameLength = 200;
  protected readonly posting = this.data.length === 9;
  protected readonly code = new FormControl(this.data.proposedCode ?? this.data.parent.code, {
    nonNullable: true,
    validators: [Validators.required]
  });
  protected readonly name = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(200)] });
  /** The two fields as one form, so Enter and "Crear" submit through Angular, never as a page's own form. */
  protected readonly form = new FormGroup({ code: this.code, name: this.name });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly parentFacts: KeyValueItem[] = [
    {
      label: this.translate.instant('ledger.subAccount.parent') as string,
      value: `${this.data.parent.code} · ${this.data.parent.name}`
    }
  ];

  protected cancel(): void {
    if (!this.saving()) this.ref.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.code.markAsTouched();
    this.name.markAsTouched();
    const code = this.code.value.trim();
    // The shape of the code is checked here too, with the API's own text, so a typo does not cost a request (BR-COA-006).
    if (this.code.valid && (!/^\d+$/.test(code) || !code.startsWith(this.data.parent.code) || code.length !== this.data.length)) {
      this.code.setErrors({
        server: { key: errorKey('COA_CODE_NOT_UNDER_PARENT'), params: { parentCode: this.data.parent.code, length: this.data.length } }
      });
    }
    if (this.code.invalid || this.name.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      const created = await firstValueFrom(
        this.api.createAccount(
          { header: { 'Idempotency-Key': this.key.current() } },
          { parentId: this.data.parent.id, code, name: this.name.value.trim() }
        )
      );
      this.ref.close(created);
    } catch (error) {
      const failure = toApiError(error);
      if (CODE_ERRORS.has(failure.code)) {
        this.code.setErrors({ server: { key: errorKey(failure.code), params: failure.params } });
      } else if (failure.code === 'VALIDATION_FAILED' && failure.fieldErrors.length > 0) {
        for (const item of failure.fieldErrors) {
          const control = item.field === 'code' ? this.code : item.field === 'name' ? this.name : null;
          if (control) control.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
          else this.failure.set({ key: fieldErrorKey(item.code), params: item.params });
        }
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      // A refused request did nothing, so the next attempt is a new one; after a lost answer the same key is sent again.
      if (failure.status >= 400 && failure.status < 500) this.key.renew();
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }
}
