import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';
import { APP_VERSION } from '@bba/core';
import { ErrorStateMatcher } from '@angular/material/core';
import { TranslatePipe } from '@ngx-translate/core';
import { ShowOnSubmitOrEditErrorStateMatcher } from './entry-error-matcher';
import { ThemeToggleComponent } from './theme-toggle';

/**
 * The frame of the pages a person sees before they are in: sign-in, "Elija la empresa", the password recovery and the two emailed
 * links. V338's entry layout (ADR-0020 amendment, 2026-12-19; ASTRA338 L8532-8587): a card centred on the page with two columns, the
 * splash's brand panel on the left (its gradient, dotted grid and amber edge, the "Blue Business" wordmark, the client's image,
 * "BBA CORE", the platform line and the release) and a white form panel on the right with "Acceso seguro", the page's one `h1`, its
 * subtitle and the page's own content. Below `sm` it is one column with a compact brand band above the form. It owns the `<main>`;
 * the page gives the title and puts its form inside. The brand panel says nothing about a company, because the person has not
 * chosen one yet (BR-AUTH-004). Like `bba-page-header` it may hold the page's `h1` (components.md, "Display"); the shell's sign-in
 * pages are its only users, which is why the image is the app's own splash artwork. A field inside it shows its error only after
 * the form was submitted or after the person typed in it and left it (`ShowOnSubmitOrEditErrorStateMatcher`). The form panel's top-right corner holds the light/dark toggle
 * (`bba-theme-toggle`), so the person can change the theme before signing in; it comes last in the markup so the form keeps the focus order.
 */
@Component({
  selector: 'bba-auth-card',
  imports: [ThemeToggleComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  // `providers`, not `viewProviders`: the fields are projected content, so the matcher must be visible to them.
  providers: [{ provide: ErrorStateMatcher, useClass: ShowOnSubmitOrEditErrorStateMatcher }],
  template: `
    <main class="page">
      <section class="card">
        <header class="brand-panel">
          <p class="wordmark">{{ 'ui.authCard.signature' | translate }}</p>
          <img class="image" src="/assets/splash-core.webp" alt="" width="830" height="510" />
          <div class="product-block">
            <p class="product">{{ 'ui.authCard.product' | translate }}</p>
            <p class="platform">{{ 'ui.authCard.platform' | translate }}</p>
          </div>
          @if (version) {
            <p class="release" data-testid="app-version">{{ 'ui.authCard.version' | translate: { version } }}</p>
          }
        </header>
        <div class="body">
          <p class="overline">{{ 'ui.authCard.secure' | translate }}</p>
          @if (title()) {
            <h1>{{ title() }}</h1>
          }
          @if (subtitle()) {
            <p class="subtitle">{{ subtitle() }}</p>
          }
          <ng-content />
          <bba-theme-toggle class="theme-toggle" />
        </div>
      </section>
    </main>
  `,
  styleUrl: './auth-card.scss'
})
export class AuthCardComponent {
  /** The page's `h1`; none while a step is still loading. */
  readonly title = input<string | null>(null);
  readonly subtitle = input<string | null>(null);
  /** The app's release number, shown at the foot of the brand panel when the shell provides one. */
  protected readonly version = inject(APP_VERSION, { optional: true });
}
