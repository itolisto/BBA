import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { AuthApi } from '@bba/api';
import { errorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, FieldComponent, PageHeaderComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

/**
 * "¿Olvidó su contraseña?" (UC-AUTH-011): the person types an email and always gets the same confirmation, whether or not it is
 * registered (BR-AUTH-004). Only the address's limit can refuse (BR-AUTH-008).
 */
@Component({
  selector: 'bba-recover-page',
  imports: [ReactiveFormsModule, RouterLink, FieldComponent, ButtonComponent, BannerComponent, PageHeaderComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../sign-in/sign-in-page.scss',
  template: `
    <main class="page">
      <section class="panel" data-testid="recover">
        <p class="product">BBA CORE</p>
        <bba-page-header [title]="'web.recover.title' | translate" [subtitle]="'web.recover.body' | translate" />
        @if (sent()) {
          <bba-banner tone="info" data-testid="recover-sent">{{ 'web.recover.sent' | translate }}</bba-banner>
        } @else {
          <form class="form-stack" [formGroup]="form" (ngSubmit)="submit()" novalidate>
            @if (failure(); as failure) {
              <bba-banner tone="danger">{{ failure.key | translate: failure.params }}</bba-banner>
            }
            <bba-field
              [label]="'web.signIn.email' | translate"
              [control]="email"
              type="email"
              name="email"
              autocomplete="username"
              [autofocus]="true"
            />
            <bba-button
              type="submit"
              variant="accent"
              [fullWidth]="true"
              [label]="'web.recover.submit' | translate"
              [loading]="sending()"
            />
          </form>
        }
        <a class="link" routerLink="/ingresar">{{ 'web.recover.back' | translate }}</a>
      </section>
    </main>
  `
})
export class RecoverPage {
  private readonly api = inject(AuthApi);

  protected readonly email = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(254)] });
  /** The field as a form, so Enter submits through Angular and never reloads the page. */
  protected readonly form = new FormGroup({ email: this.email });
  protected readonly sending = signal(false);
  protected readonly sent = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected async submit(): Promise<void> {
    if (this.sending()) return;
    this.email.markAsTouched();
    if (this.email.invalid) return;
    this.sending.set(true);
    this.failure.set(null);
    try {
      await firstValueFrom(this.api.requestPasswordReset({ email: this.email.value.trim() }));
      this.sent.set(true);
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    } finally {
      this.sending.set(false);
    }
  }
}
