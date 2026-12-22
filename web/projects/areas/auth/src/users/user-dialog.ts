import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { ProfileResponse, UserResponse } from '@bba/api';
import { AuthApi } from '@bba/api/auth';
import { IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

/** What the dialog closes with: the saved user, or the wish to deactivate or reactivate the one it shows (the list asks first and does it). */
export type UserDialogResult = UserResponse | { readonly toggleActive: boolean };

/** What the list hands the dialog: the profiles to choose from, the user to edit (none to invite) and whether it is the caller. */
export interface UserDialogData {
  readonly profiles: readonly ProfileResponse[];
  readonly user: UserResponse | null;
  readonly self: boolean;
}

/**
 * "Invitar usuario" (UC-AUTH-007) and "Editar" (UC-AUTH-008) in one dialog. Inviting sends name, email and profile with one
 * `Idempotency-Key` for the dialog's life; editing sends only the changed fields, and the email (the person's) is read only. A
 * user cannot change their own profile (BR-AUTH-009), so it is read only for the caller. Closes with the saved user.
 */
@Component({
  selector: 'bba-user-dialog',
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
    <h2 mat-dialog-title>{{ (data.user ? 'auth.dialog.editTitle' : 'auth.dialog.inviteTitle') | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-field [label]="'auth.dialog.name' | translate" [control]="form.controls.name" [maxLength]="200" name="name" />
          <bba-field
            [label]="'auth.dialog.email' | translate"
            [control]="form.controls.email"
            type="email"
            name="email"
            [hint]="(data.user ? 'auth.dialog.emailFixed' : 'auth.dialog.emailHint') | translate"
          />
          <bba-select
            [label]="'auth.dialog.profile' | translate"
            [control]="form.controls.profileId"
            [options]="profileOptions"
            [hint]="data.self ? ('auth.dialog.ownProfile' | translate) : null"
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
        @if (data.user && !data.self && canToggle) {
          <!-- The risky action sits here, one step away from the list (AUTH-07), at the start of the row. -->
          <bba-button
            class="toggle"
            variant="text"
            [tone]="data.user.status === 'INACTIVE' ? 'default' : 'warn'"
            [icon]="data.user.status === 'INACTIVE' ? 'how_to_reg' : 'person_off'"
            [attr.data-testid]="data.user.status === 'INACTIVE' ? 'reactivate' : 'deactivate'"
            [label]="(data.user.status === 'INACTIVE' ? 'auth.users.reactivate' : 'auth.users.deactivate') | translate"
            [disabled]="saving()"
            (clicked)="toggle()"
          />
        }
        <bba-button variant="text" [label]="'auth.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          [icon]="data.user ? 'check' : 'send'"
          [label]="(data.user ? 'auth.dialog.save' : 'auth.dialog.invite') | translate"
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
    .toggle {
      margin-inline-end: auto;
    }
  `
})
export class UserDialog {
  protected readonly data = inject<UserDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<UserDialog, UserDialogResult>>(MatDialogRef);
  private readonly api = inject(AuthApi);
  private readonly key = new IdempotencyKey();

  // An inactive profile is not offered (BR-AUTH-012), except the one the user already holds.
  protected readonly profileOptions: SelectOption[] = this.data.profiles
    .filter((profile) => profile.active || profile.id === this.data.user?.profile?.id)
    .map((profile) => ({ value: profile.id, label: profile.name }));
  protected readonly form = new FormGroup({
    name: new FormControl(this.data.user?.name ?? '', { nonNullable: true, validators: [Validators.required, Validators.maxLength(200)] }),
    email: new FormControl(
      { value: this.data.user?.email ?? '', disabled: !!this.data.user },
      { nonNullable: true, validators: [Validators.required, Validators.email, Validators.maxLength(254)] }
    ),
    profileId: new FormControl<string | null>({ value: this.data.user?.profile?.id ?? null, disabled: this.data.self }, [
      Validators.required
    ])
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  /** Whether the caller may deactivate or reactivate: `user.update`, as the list offered it. */
  protected readonly canToggle = inject(SessionStore).can('user.update');

  protected toggle(): void {
    if (this.saving()) return;
    this.ref.close({ toggleActive: this.data.user!.status === 'INACTIVE' });
  }

  protected cancel(): void {
    if (!this.saving()) this.ref.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    const name = this.form.controls.name.value.trim();
    const profileId = this.form.controls.profileId.value!;
    try {
      const user = this.data.user;
      const saved = user
        ? await firstValueFrom(
            this.api.updateUser(
              { path: { id: user.id } },
              {
                ...(name !== user.name ? { name } : {}),
                ...(!this.data.self && profileId !== user.profile?.id ? { profileId } : {})
              }
            )
          )
        : await firstValueFrom(
            this.api.inviteUser(
              { header: { 'Idempotency-Key': this.key.current() } },
              { name, email: this.form.controls.email.value.trim(), profileId }
            )
          );
      this.ref.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VALIDATION_FAILED' && failure.fieldErrors.length > 0) {
        for (const item of failure.fieldErrors) {
          const control = this.form.get(item.field);
          // The one field error with words of its own: the email is already a user of this company (E1).
          const key = item.field === 'email' && item.code === 'NOT_UNIQUE' ? 'auth.dialog.emailInUse' : fieldErrorKey(item.code);
          if (control) control.setErrors({ server: { key, params: item.params } });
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
