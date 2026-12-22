import { ChangeDetectionStrategy, Component, inject, input, signal, viewChild } from '@angular/core';
import { FormControl, FormGroup, FormGroupDirective, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { SignInResponse, TenantView } from '@bba/api';
import { type ApiError, SessionService, errorKey, fieldErrorKey, safeReturnUrl, toApiError } from '@bba/core';
import { AuthCardComponent } from '@bba/ui/auth-card';
import { BannerComponent } from '@bba/ui/banner';
import { ButtonComponent } from '@bba/ui/button';
import { FieldComponent } from '@bba/ui/field';
import { TranslatePipe } from '@ngx-translate/core';
import { PendingCount } from '../shell/pending-count';

type Step = 'credentials' | 'company';

/**
 * Sign-in (UC-AUTH-001): email and password, starting empty; a person with several companies chooses one in "Elija la empresa"
 * (A1). The password stays in this component's memory until the page is left (going back to the form clears it), never in browser
 * storage. A success keeps the form as typed, loading, until the landing opens. A refusal shows the translated code, keeps the
 * email and clears the password (E1); a lock shows the waiting time in minutes (E2, E3).
 */
@Component({
  selector: 'bba-sign-in-page',
  imports: [ReactiveFormsModule, RouterLink, FieldComponent, ButtonComponent, BannerComponent, AuthCardComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './sign-in-page.html',
  styleUrl: './sign-in-page.scss'
})
export class SignInPage {
  /** Where to go afterwards (`?volver=`), only ever a path inside the app. */
  readonly volver = input<string | undefined>();

  private readonly session = inject(SessionService);
  private readonly router = inject(Router);
  private readonly pending = inject(PendingCount);

  protected readonly form = new FormGroup({
    email: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(254)] }),
    password: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(128)] })
  });
  protected readonly step = signal<Step>('credentials');
  protected readonly tenants = signal<readonly TenantView[]>([]);
  protected readonly sending = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private readonly password = viewChild<FieldComponent>('passwordField');
  private readonly formDirective = viewChild(FormGroupDirective);

  protected submit(): void {
    if (this.sending()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.send(null);
  }

  protected choose(tenant: TenantView): void {
    if (this.sending()) return;
    this.send(tenant.id);
  }

  protected back(): void {
    this.form.controls.password.reset('');
    this.tenants.set([]);
    this.failure.set(null);
    this.step.set('credentials');
  }

  private send(tenantId: string | null): void {
    this.sending.set(true);
    this.failure.set(null);
    const { email, password } = this.form.getRawValue();
    // write-lock-ignore: both callers (submit, choose) return while `sending` is set, and it stays set until the landing shows.
    this.session.signIn({ email, password, tenantId }).subscribe({
      next: (response) => this.answered(response),
      error: (error: unknown) => this.refused(toApiError(error))
    });
  }

  private answered(response: SignInResponse): void {
    if (response.status === 'TENANT_SELECTION_REQUIRED') {
      this.sending.set(false);
      this.tenants.set(response.tenants ?? []);
      this.step.set('company');
      return;
    }
    void this.land();
  }

  /**
   * Where the person lands (UX-4, amending ADR-0024 1a): a `?volver=` path wins; with none, "Por atender" when something waits for
   * them and the splash otherwise. The count is read before the first navigation, so the page never flashes the splash and then
   * moves; a failed read lands on the splash. The page stays busy until the navigation ends, so no second sign-in can be sent.
   */
  private async land(): Promise<void> {
    try {
      let target = safeReturnUrl(this.volver());
      if (target === '/' && ((await this.pending.refresh()) ?? 0) > 0) target = '/por-atender';
      await this.router.navigateByUrl(target);
    } finally {
      this.sending.set(false);
    }
  }

  private refused(error: ApiError): void {
    this.sending.set(false);
    if (error.code === 'VALIDATION_FAILED' && error.fieldErrors.length > 0) {
      for (const fieldError of error.fieldErrors) {
        const control = this.form.get(fieldError.field);
        control?.setErrors({ server: { key: fieldErrorKey(fieldError.code), params: fieldError.params } });
        control?.markAsTouched();
      }
      return;
    }
    const params: Record<string, unknown> = { ...error.params };
    if (typeof error.params['retryAfterSeconds'] === 'number')
      params['minutes'] = Math.max(1, Math.ceil(error.params['retryAfterSeconds'] / 60));
    this.failure.set({ key: errorKey(error.code), params });
    // The form counts as not submitted again, so the emptied password does not show "required" under the refusal.
    const directive = this.formDirective();
    if (directive) directive.resetForm({ email: this.form.controls.email.value, password: '' });
    else this.form.controls.password.reset('');
    this.step.set('credentials');
    this.password()?.focus();
  }
}
