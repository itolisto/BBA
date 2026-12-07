import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { AuthApi } from '@bba/api/auth';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent } from '@bba/ui/button';
import { FieldComponent } from '@bba/ui/field';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PASSWORD_MAX, PASSWORD_MIN, passwordsMatch } from './link-token';

/**
 * "Cambiar contraseña" from the rail (UC-AUTH-013): the current password and the new one twice. Closes with `true` once changed;
 * the person's other sessions have ended then, and this one stays.
 */
@Component({
  selector: 'bba-change-password-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'web.changePassword.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-field
            [label]="'web.changePassword.current' | translate"
            [control]="form.controls.current"
            type="password"
            name="current-password"
            autocomplete="current-password"
          />
          <bba-field
            [label]="'web.changePassword.new' | translate"
            [control]="form.controls.password"
            type="password"
            name="new-password"
            autocomplete="new-password"
            [hint]="'web.invitation.passwordHint' | translate: { min: min }"
          />
          <bba-field
            [label]="'web.changePassword.repeat' | translate"
            [control]="form.controls.repeat"
            type="password"
            name="repeat-password"
            autocomplete="new-password"
          />
        </div>
        <p class="text-caption">{{ 'web.changePassword.note' | translate }}</p>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'web.changePassword.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button type="submit" variant="filled" icon="key" [label]="'web.changePassword.save' | translate" [loading]="saving()" />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .text-caption,
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class ChangePasswordDialog {
  private readonly api = inject(AuthApi);
  private readonly ref = inject<MatDialogRef<ChangePasswordDialog, boolean>>(MatDialogRef);

  protected readonly min = PASSWORD_MIN;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly form = new FormGroup(
    {
      current: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(PASSWORD_MAX)] }),
      password: new FormControl('', {
        nonNullable: true,
        validators: [Validators.required, Validators.minLength(PASSWORD_MIN), Validators.maxLength(PASSWORD_MAX)]
      }),
      repeat: new FormControl('', { nonNullable: true, validators: [Validators.required] })
    },
    { validators: passwordsMatch('password', 'repeat') }
  );

  protected cancel(): void {
    if (!this.saving()) this.ref.close(false);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      const { current, password } = this.form.getRawValue();
      await firstValueFrom(this.api.changeMyPassword({ currentPassword: current, newPassword: password }));
      this.ref.close(true);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'AUTH_PASSWORD_INCORRECT') {
        this.form.controls.current.reset('');
        this.form.controls.current.setErrors({ server: { key: errorKey(failure.code), params: {} } });
      } else if (failure.code === 'AUTH_PASSWORD_REUSED') {
        this.form.controls.password.setErrors({ server: { key: errorKey(failure.code), params: failure.params } });
      } else if (failure.code === 'VALIDATION_FAILED' && failure.fieldErrors.length > 0) {
        for (const item of failure.fieldErrors) {
          const control = item.field === 'currentPassword' ? this.form.controls.current : this.form.controls.password;
          control.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
        }
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }
}
