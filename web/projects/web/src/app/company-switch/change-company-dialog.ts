import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { SessionService, SessionStore, errorKey, toApiError } from '@bba/core';
import { ButtonComponent } from '@bba/ui/button';
import { FieldComponent } from '@bba/ui/field';
import { TranslatePipe } from '@ngx-translate/core';
import { map } from 'rxjs';

const PASSWORD_MAX = 128;

/**
 * "Cambiar empresa" from the rail (UC-AUTH-020, BR-AUTH-014): the person's other companies and their password again (V338:Q12).
 * The company buttons are enabled once the password is typed; the first click sends it. Closes with `true` once switched, and the
 * caller reloads the app at `/`; Escape and "Cancelar" close it with `false` and Material returns the focus to the rail row.
 */
@Component({
  selector: 'bba-change-company-dialog',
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
    <h2 mat-dialog-title>{{ 'web.changeCompany.title' | translate }}</h2>
    <mat-dialog-content>
      <p class="session" data-testid="switch-session">{{ 'web.changeCompany.session' | translate: { name: userName() } }}</p>
      <p class="text-caption">{{ 'web.changeCompany.intro' | translate }}</p>
      <bba-field
        data-testid="switch-password"
        [label]="'web.changeCompany.password' | translate"
        [control]="password"
        type="password"
        name="current-password"
        autocomplete="current-password"
      />
      <ul class="companies" data-testid="switch-companies">
        @for (company of others(); track company.id) {
          <li>
            <bba-button
              variant="outlined"
              icon="swap_horiz"
              [fullWidth]="true"
              [label]="company.name"
              [attr.data-testid]="'switch-to'"
              [disabled]="!typed() || switching() !== null"
              [loading]="switching() === company.id"
              (clicked)="switchTo(company.id)"
            />
          </li>
        }
      </ul>
      @if (failure(); as failure) {
        <div class="form-error" role="alert" data-testid="switch-error">
          <mat-icon aria-hidden="true">error</mat-icon>
          <span>{{ failure.key | translate: failure.params }}</span>
        </div>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button
        variant="text"
        data-testid="switch-cancel"
        [label]="'web.changeCompany.cancel' | translate"
        [disabled]="switching() !== null"
        (clicked)="cancel()"
      />
    </mat-dialog-actions>
  `,
  styles: `
    .session {
      margin: 0 0 var(--space-2);
      font-weight: var(--font-weight-bold);
    }
    .companies {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      margin: var(--space-4) 0 0;
      padding: 0;
      list-style: none;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class ChangeCompanyDialog {
  private readonly session = inject(SessionService);
  private readonly store = inject(SessionStore);
  private readonly ref = inject<MatDialogRef<ChangeCompanyDialog, boolean>>(MatDialogRef);

  protected readonly password = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(PASSWORD_MAX)]
  });
  /** The buttons wait for a password; a signal, so the OnPush view follows every keystroke. */
  protected readonly typed = toSignal(this.password.valueChanges.pipe(map((value) => value.length > 0)), { initialValue: false });
  protected readonly switching = signal<string | null>(null);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected userName(): string {
    return this.store.me()?.user.name ?? '';
  }

  /** The person's other companies, the current one left out (BR-AUTH-014). */
  protected others(): { id: string; name: string }[] {
    const me = this.store.me();
    return (me?.companies ?? []).filter((company) => company.id !== me?.tenant.id);
  }

  protected cancel(): void {
    if (this.switching() === null) this.ref.close(false);
  }

  protected async switchTo(tenantId: string): Promise<void> {
    if (this.switching() !== null || !this.typed()) return;
    this.switching.set(tenantId);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      await this.session.switchCompany({ tenantId, password: this.password.value });
      this.ref.close(true);
    } catch (error) {
      const failed = toApiError(error);
      if (failed.code === 'AUTH_PASSWORD_INCORRECT') {
        this.password.reset('');
        this.password.setErrors({ server: { key: errorKey(failed.code), params: {} } });
        this.password.markAsTouched();
      } else if (failed.code === 'VALIDATION_FAILED') {
        // A1, E1: the company is no longer one of the person's. Reload `me` so the list is current.
        this.failure.set({ key: 'web.changeCompany.unavailable', params: {} });
        void this.session.start();
      } else {
        this.failure.set({ key: errorKey(failed.code), params: failed.params });
      }
      this.switching.set(null);
      this.ref.disableClose = false;
    }
  }
}
