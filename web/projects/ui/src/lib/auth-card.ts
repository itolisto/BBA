import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';
import { APP_VERSION } from '@bba/core';
import { TranslatePipe } from '@ngx-translate/core';

/**
 * The frame of the pages a person sees before they are in: sign-in, "Elija la empresa", the password recovery and the two emailed
 * links (V136's sign-in, ADR-0020). A wide card on the blue background: a dark band with the product, a headline and three pills,
 * then "Acceso seguro", the page's one `h1`, its subtitle and the page's own content. It owns the `<main>`; the page gives the
 * title and puts its form inside. The band's texts say nothing about a company, because the person has not chosen one yet.
 * Like `bba-page-header` it may hold the page's `h1` (components.md, "Display"); the shell's sign-in pages are its only users.
 */
@Component({
  selector: 'bba-auth-card',
  imports: [TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <main class="page">
      <section class="card">
        <header class="band">
          <p class="brand">
            <span class="chip">{{ 'ui.authCard.chip' | translate }}</span>
            <span class="product">{{ 'ui.authCard.product' | translate }}</span>
          </p>
          <p class="headline">{{ 'ui.authCard.headline' | translate }}</p>
          <p class="lead">{{ 'ui.authCard.lead' | translate }}</p>
          <ul class="pills">
            <li>{{ 'ui.authCard.pillOperation' | translate }}</li>
            <li>{{ 'ui.authCard.pillAccounting' | translate }}</li>
            <li>{{ 'ui.authCard.pillRoles' | translate }}</li>
          </ul>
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
          @if (version) {
            <p class="version" data-testid="app-version">{{ 'ui.authCard.version' | translate: { version } }}</p>
          }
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
  /** The app's release number, shown at the foot of the card when the shell provides one. */
  protected readonly version = inject(APP_VERSION, { optional: true });
}
