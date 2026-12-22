import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { ProfileResponse } from '@bba/api';
import { AuthApi } from '@bba/api/auth';
import { IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, CheckboxComponent, FieldComponent, ToastService } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ACTIONS, RESOURCES, groupPermissions } from '../permission-groups';

/** "Copiar perfil" asks for a code and a name; "Editar" shows the profile's name and its matrix of codes. */
export type ProfileDialogData =
  { readonly mode: 'copy'; readonly source: ProfileResponse } | { readonly mode: 'edit'; readonly profile: ProfileResponse };

const KNOWN_RESOURCES = new Set<string>(RESOURCES);
const KNOWN_ACTIONS = new Set<string>(ACTIONS);

/**
 * UC-AUTH-016 (copy) and UC-AUTH-017 (edit) in one dialog. A copy sends the source, the code and the name with one
 * `Idempotency-Key` for the dialog's life. An edit sends the name and the whole set of codes: the matrix lists the codes the
 * profile holds and those the editor holds, so a code the editor lacks is shown only when the profile already has it, and can
 * then only be taken off (BR-AUTH-013). Closes with the saved profile.
 */
@Component({
  selector: 'bba-profile-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    CheckboxComponent,
    FieldComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ (data.mode === 'copy' ? 'auth.profiles.copyTitle' : 'auth.profiles.editTitle') | translate }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (data.mode === 'copy') {
            <p class="text-secondary">{{ 'auth.profiles.copyIntro' | translate: { name: data.source.name } }}</p>
            <bba-field
              [label]="'auth.profiles.code' | translate"
              [control]="form.controls.code"
              [maxLength]="30"
              name="code"
              [hint]="'auth.profiles.codeHint' | translate"
            />
          }
          <bba-field [label]="'auth.profiles.name' | translate" [control]="form.controls.name" [maxLength]="120" name="name" />
          @if (data.mode === 'edit') {
            <p class="text-secondary">{{ 'auth.profiles.matrixIntro' | translate }}</p>
            <div class="matrix" data-testid="profile-matrix">
              @for (group of groups(); track group.resource) {
                <fieldset class="group">
                  <legend>{{ resourceLabel(group.resource) }}</legend>
                  @for (action of group.actions; track action) {
                    <bba-checkbox
                      [label]="actionLabel(action)"
                      [checked]="picked().has(group.resource + '.' + action)"
                      [disabled]="!picked().has(group.resource + '.' + action) && !mine.has(group.resource + '.' + action)"
                      (checkedChange)="toggle(group.resource + '.' + action, $event)"
                    />
                  }
                </fieldset>
              }
            </div>
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'auth.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          [label]="(data.mode === 'copy' ? 'auth.profiles.copy' : 'auth.dialog.save') | translate"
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
    .matrix {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .group {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-1) var(--space-4);
      margin: 0;
      padding: var(--space-2) var(--space-3);
      border: 1px solid var(--border);
      border-radius: var(--radius-sm);
    }
    .group legend {
      padding: 0 var(--space-1);
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class ProfileDialog {
  protected readonly data = inject<ProfileDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<ProfileDialog, ProfileResponse>>(MatDialogRef);
  private readonly api = inject(AuthApi);
  private readonly translate = inject(TranslateService);
  private readonly toast = inject(ToastService);
  private readonly key = new IdempotencyKey();
  /** The codes the editor holds: the only ones the matrix lets them add. */
  protected readonly mine = inject(SessionStore).permissions();

  private readonly initial: readonly string[] = this.data.mode === 'edit' ? this.data.profile.permissions : [];
  protected readonly picked = signal<ReadonlySet<string>>(new Set(this.initial));
  protected readonly groups = computed(() => groupPermissions([...new Set([...this.initial, ...this.mine])]));

  protected readonly form = new FormGroup({
    code: new FormControl('', {
      nonNullable: true,
      validators: this.data.mode === 'copy' ? [Validators.required, Validators.pattern(/^[A-Z][A-Z0-9_]{2,29}$/)] : []
    }),
    name: new FormControl(this.data.mode === 'edit' ? this.data.profile.name : '', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(120)]
    })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  /** A known resource has a label; an unknown code is shown as it is, never through translate (a code equal to a namespace would draw an object). */
  protected resourceLabel(code: string): string {
    return KNOWN_RESOURCES.has(code) ? this.translate.instant(`auth.resources.${code}`) : code;
  }

  protected actionLabel(code: string): string {
    return KNOWN_ACTIONS.has(code) ? this.translate.instant(`auth.actions.${code}`) : code;
  }

  protected toggle(code: string, on: boolean): void {
    const next = new Set(this.picked());
    if (on) next.add(code);
    else next.delete(code);
    this.picked.set(next);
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
    try {
      const data = this.data;
      const saved =
        data.mode === 'copy'
          ? await firstValueFrom(
              this.api.copyProfile(
                { header: { 'Idempotency-Key': this.key.current() } },
                { copyOf: data.source.id, code: this.form.controls.code.value.trim(), name }
              )
            )
          : await firstValueFrom(
              this.api.updateProfile({ path: { id: data.profile.id } }, { name, permissions: [...this.picked()].sort() })
            );
      this.ref.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        // Someone changed the profile meanwhile: close, and the page reloads it so the next edit starts from what is stored.
        this.toast.error(errorKey(failure.code), failure.params);
        this.ref.close();
        return;
      }
      if (failure.code === 'VALIDATION_FAILED' && failure.fieldErrors.length > 0) {
        for (const item of failure.fieldErrors) {
          const control = this.form.get(item.field);
          if (control) control.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
          else this.failure.set({ key: fieldErrorKey(item.code), params: item.params });
        }
      } else if (failure.code === 'AUTH_PROFILE_CODE_TAKEN') {
        this.form.controls.code.setErrors({ server: { key: errorKey(failure.code), params: failure.params } });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      if (failure.status >= 400 && failure.status < 500) this.key.renew();
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }
}
