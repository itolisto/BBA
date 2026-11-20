import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { AuthApi } from '@bba/api';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, FieldComponent, PageHeaderComponent, ToastService } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PASSWORD_MAX, PASSWORD_MIN, passwordsMatch, takeLinkToken } from './link-token';

/**
 * Setting a new password with the reset link (UC-AUTH-012). The token comes from the fragment and leaves the address bar at once;
 * the password is typed twice. Afterwards every session of the person has ended, so the page goes to sign-in.
 */
@Component({
  selector: 'bba-reset-page',
  imports: [ReactiveFormsModule, RouterLink, FieldComponent, ButtonComponent, BannerComponent, PageHeaderComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../sign-in/sign-in-page.scss',
  template: `
    <main class="page">
      <section class="panel" data-testid="reset">
        <p class="product">BBA CORE</p>
        @if (invalid()) {
          <bba-page-header [title]="'web.reset.invalidTitle' | translate" />
          <bba-banner tone="danger" data-testid="reset-invalid">{{ 'web.reset.invalidBody' | translate }}</bba-banner>
          <a class="link" routerLink="/recuperar">{{ 'web.reset.askAgain' | translate }}</a>
        } @else {
          <bba-page-header [title]="'web.reset.title' | translate" [subtitle]="'web.reset.body' | translate" />
          <form class="form-stack" [formGroup]="form" (ngSubmit)="submit()" novalidate>
            @if (failure(); as failure) {
              <bba-banner tone="danger">{{ failure.key | translate: failure.params }}</bba-banner>
            }
            <bba-field
              [label]="'web.reset.password' | translate"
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
            <bba-button type="submit" variant="accent" [fullWidth]="true" [label]="'web.reset.submit' | translate" [loading]="sending()" />
          </form>
        }
      </section>
    </main>
  `
})
export class ResetPage implements OnInit {
  private readonly api = inject(AuthApi);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);

  protected readonly min = PASSWORD_MIN;
  protected readonly invalid = signal(false);
  protected readonly sending = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly form = new FormGroup(
    {
      password: new FormControl('', {
        nonNullable: true,
        validators: [Validators.required, Validators.minLength(PASSWORD_MIN), Validators.maxLength(PASSWORD_MAX)]
      }),
      repeat: new FormControl('', { nonNullable: true, validators: [Validators.required] })
    },
    { validators: passwordsMatch('password', 'repeat') }
  );
  private token: string | null = null;

  ngOnInit(): void {
    this.token = takeLinkToken();
    if (!this.token) this.invalid.set(true);
  }

  protected async submit(): Promise<void> {
    if (this.sending() || !this.token) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.sending.set(true);
    this.failure.set(null);
    try {
      await firstValueFrom(this.api.confirmPasswordReset({ token: this.token, newPassword: this.form.controls.password.value }));
      this.form.reset();
      this.toast.success('web.reset.done');
      await this.router.navigateByUrl('/ingresar');
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'AUTH_LINK_INVALID') this.invalid.set(true);
      else if (failure.code === 'VALIDATION_FAILED' && failure.fieldErrors.length > 0) {
        for (const item of failure.fieldErrors) {
          if (item.field === 'newPassword')
            this.form.controls.password.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
          else this.failure.set({ key: fieldErrorKey(item.code), params: item.params });
        }
      } else if (failure.code === 'AUTH_PASSWORD_REUSED') {
        this.form.controls.password.setErrors({ server: { key: errorKey(failure.code), params: failure.params } });
      } else this.failure.set({ key: errorKey(failure.code), params: failure.params });
    } finally {
      this.sending.set(false);
    }
  }
}
