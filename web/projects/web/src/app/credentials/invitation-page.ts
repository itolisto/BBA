import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal, viewChild } from '@angular/core';
import { FormControl, FormGroup, FormGroupDirective, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { InvitationResponse } from '@bba/api';
import { AuthApi } from '@bba/api/auth';
import { type ApiError, SessionService, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { AuthCardComponent } from '@bba/ui/auth-card';
import { BannerComponent } from '@bba/ui/banner';
import { ButtonComponent } from '@bba/ui/button';
import { FieldComponent } from '@bba/ui/field';
import { SpinnerComponent } from '@bba/ui/spinner';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PASSWORD_MAX, PASSWORD_MIN, passwordsMatch, takeLinkToken } from './link-token';

type Step = 'checking' | 'invalid' | 'new' | 'current';

/**
 * Accepting an invitation (UC-AUTH-010). The token comes from the link's fragment and leaves the address bar at once. The first
 * call says which form the person needs: a new password typed twice (a person who never had one), or their own password (a
 * person who is a user of another company). Once accepted, the page signs the person in to the inviting company (UC-AUTH-001).
 */
@Component({
  selector: 'bba-invitation-page',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    FieldComponent,
    ButtonComponent,
    BannerComponent,
    AuthCardComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../sign-in/sign-in-page.scss',
  template: `
    <bba-auth-card
      data-testid="invitation"
      [title]="title() | translate: { company: invitation()?.tenant?.name }"
      [subtitle]="subtitle() | translate: { company: invitation()?.tenant?.name }"
    >
      @switch (step()) {
        @case ('checking') {
          <bba-spinner [label]="'web.invitation.checking' | translate" />
        }
        @case ('invalid') {
          <bba-banner tone="danger" data-testid="invitation-invalid">{{ 'web.invitation.invalidBody' | translate }}</bba-banner>
          <a class="link" routerLink="/ingresar">{{ 'web.invitation.toSignIn' | translate }}</a>
        }
        @default {
          <form class="form-stack" [formGroup]="form" (ngSubmit)="submit()" novalidate>
            @if (failure(); as failure) {
              <bba-banner tone="danger" data-testid="invitation-error">{{ failure.key | translate: failure.params }}</bba-banner>
            }
            <bba-field [label]="'web.invitation.email' | translate" [control]="email" type="email" name="email" autocomplete="username" />
            @if (step() === 'new') {
              <bba-field
                [label]="'web.invitation.password' | translate"
                [control]="form.controls.password"
                type="password"
                name="new-password"
                autocomplete="new-password"
                [hint]="'web.invitation.passwordHint' | translate: { min: min }"
              />
              <bba-field
                [label]="'web.invitation.repeat' | translate"
                [control]="form.controls.repeat"
                type="password"
                name="repeat-password"
                autocomplete="new-password"
              />
            } @else {
              <bba-field
                [label]="'web.invitation.currentPassword' | translate"
                [control]="form.controls.password"
                type="password"
                name="password"
                autocomplete="current-password"
              />
            }
            <bba-button
              type="submit"
              variant="accent"
              [fullWidth]="true"
              [label]="(step() === 'new' ? 'web.invitation.create' : 'web.invitation.accept') | translate"
              [loading]="sending()"
            />
          </form>
        }
      }
    </bba-auth-card>
  `
})
export class InvitationPage implements OnInit {
  private readonly api = inject(AuthApi);
  private readonly session = inject(SessionService);
  private readonly router = inject(Router);

  protected readonly min = PASSWORD_MIN;
  protected readonly step = signal<Step>('checking');
  /** The card's title and subtitle (translation keys) for the step: none while the link is being checked. */
  protected readonly title = computed(() =>
    this.step() === 'checking' ? '' : this.step() === 'invalid' ? 'web.invitation.invalidTitle' : 'web.invitation.welcome'
  );
  protected readonly subtitle = computed(() =>
    this.step() === 'new' ? 'web.invitation.newBody' : this.step() === 'current' ? 'web.invitation.currentBody' : ''
  );
  protected readonly invitation = signal<InvitationResponse | null>(null);
  protected readonly sending = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly email = new FormControl({ value: '', disabled: true }, { nonNullable: true });
  protected readonly form = new FormGroup(
    {
      password: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(PASSWORD_MAX)] }),
      repeat: new FormControl('', { nonNullable: true })
    },
    { validators: passwordsMatch('password', 'repeat') }
  );
  private readonly formDirective = viewChild(FormGroupDirective);
  private token: string | null = null;
  /** Set once the invitation is accepted: the link is spent, so a retry after a failed sign-in only signs in. */
  private accepted: InvitationResponse | null = null;

  async ngOnInit(): Promise<void> {
    this.token = takeLinkToken();
    if (!this.token) {
      this.step.set('invalid');
      return;
    }
    try {
      // write-lock-ignore: no button; the link's check runs once as the page opens and accepts nothing without a password.
      this.answered(await firstValueFrom(this.api.acceptInvitation({ token: this.token })));
    } catch (error) {
      this.refused(toApiError(error));
    }
  }

  protected async submit(): Promise<void> {
    if (this.sending() || !this.token) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.sending.set(true);
    this.failure.set(null);
    const password = this.form.controls.password.value;
    try {
      if (!this.accepted) {
        const body =
          this.step() === 'new' ? { token: this.token, newPassword: password } : { token: this.token, currentPassword: password };
        const answer = await firstValueFrom(this.api.acceptInvitation(body));
        if (answer.status !== 'ACCEPTED') {
          // A2: the step changed meanwhile (another tab set a password). Nothing was set; the other form is shown.
          this.answered(answer);
          this.failure.set({ key: 'web.invitation.stepChanged', params: {} });
          return;
        }
        this.accepted = answer;
      }
      await firstValueFrom(this.session.signIn({ email: this.accepted.email, password, tenantId: this.accepted.tenant.id }));
      await this.router.navigateByUrl('/');
    } catch (error) {
      this.refused(toApiError(error));
      // Accepted but not signed in: the password exists now, so the form asks for it (once) instead of creating it again.
      if (this.accepted && this.step() === 'new') this.showStep('current');
    } finally {
      this.sending.set(false);
    }
  }

  private answered(answer: InvitationResponse): void {
    this.invitation.set(answer);
    this.email.setValue(answer.email);
    this.showStep(answer.status === 'NEW_PASSWORD_REQUIRED' ? 'new' : 'current');
  }

  /** The empty form of [step], with its validators; what the page says above it (`failure`) stays. */
  private showStep(step: 'new' | 'current'): void {
    const password = this.form.controls.password;
    password.setValidators(
      step === 'new'
        ? [Validators.required, Validators.minLength(PASSWORD_MIN), Validators.maxLength(PASSWORD_MAX)]
        : [Validators.required, Validators.maxLength(PASSWORD_MAX)]
    );
    this.form.controls.repeat.setValidators(step === 'new' ? [Validators.required] : []);
    // A step changed after a submit (A2) starts as not submitted; on the first call the form is not rendered yet.
    const directive = this.formDirective();
    if (directive) directive.resetForm();
    else this.form.reset();
    this.step.set(step);
  }

  private refused(error: ApiError): void {
    if (error.code === 'AUTH_LINK_INVALID') {
      this.step.set('invalid');
      return;
    }
    if (error.code === 'VALIDATION_FAILED' && error.fieldErrors.length > 0) {
      for (const item of error.fieldErrors) {
        const control = item.field === 'newPassword' || item.field === 'currentPassword' ? this.form.controls.password : null;
        if (control) control.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
        else this.failure.set({ key: fieldErrorKey(item.code), params: item.params });
      }
      return;
    }
    if (this.step() === 'checking') {
      this.step.set('invalid');
      return;
    }
    const params: Record<string, unknown> = { ...error.params };
    if (typeof error.params['retryAfterSeconds'] === 'number')
      params['minutes'] = Math.max(1, Math.ceil(error.params['retryAfterSeconds'] / 60));
    this.failure.set({ key: errorKey(error.code), params });
    this.form.controls.password.reset('');
  }
}
