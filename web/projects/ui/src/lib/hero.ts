import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/**
 * The home page's hero (components.md, "Display"; V136's `.hero`, ADR-0020): a blue gradient panel with the page's one `h1`, a
 * subtitle and, as `pills`, a few facts (the company, today). Only "Inicio" has one; every other page opens with
 * `bba-page-header`. The text is `on-hero`; the gradient is the same in both themes.
 */
@Component({
  selector: 'bba-hero',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (pills().length) {
      <ul class="pills">
        @for (pill of pills(); track pill) {
          <li class="pill">{{ pill }}</li>
        }
      </ul>
    }
    <h1 class="text-title">{{ title() }}</h1>
    @if (subtitle()) {
      <p class="subtitle">{{ subtitle() }}</p>
    }
  `,
  styles: `
    :host {
      position: relative;
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      margin-bottom: var(--space-4);
      padding: var(--space-8);
      overflow: hidden;
      background: linear-gradient(135deg, var(--hero-start), var(--hero-mid) 52%, var(--hero-end));
      border-radius: var(--radius-hero);
      box-shadow: var(--shadow-hero);
      color: var(--on-hero);
    }
    // Two soft circles in a corner, as V136's: decoration, never text behind it.
    :host::before,
    :host::after {
      content: '';
      position: absolute;
      border-radius: var(--radius-full);
      background: color-mix(in srgb, var(--on-hero) 6%, transparent);
      pointer-events: none;
    }
    :host::before {
      top: calc(var(--space-16) * -1);
      right: calc(var(--space-12) * -1);
      width: calc(var(--space-16) * 4);
      height: calc(var(--space-16) * 4);
    }
    :host::after {
      bottom: calc(var(--space-16) * -2);
      left: calc(var(--space-16) * 2);
      width: calc(var(--space-16) * 3);
      height: calc(var(--space-16) * 3);
    }
    .pills {
      position: relative;
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    h1 {
      position: relative;
      font-size: var(--font-size-display);
    }
    .subtitle {
      position: relative;
      font-size: var(--font-size-subheading);
    }
    .pill {
      padding: var(--space-1) var(--space-3);
      background: color-mix(in srgb, var(--on-hero) 12%, transparent);
      border: 1px solid color-mix(in srgb, var(--on-hero) 24%, transparent);
      border-radius: var(--radius-full);
      font-size: var(--font-size-small);
      font-weight: var(--font-weight-bold);
    }
  `
})
export class HeroComponent {
  readonly title = input.required<string>();
  readonly subtitle = input<string | null>(null);
  /** Short facts shown as pills above the title: already formatted and translated. */
  readonly pills = input<readonly string[]>([]);
}
