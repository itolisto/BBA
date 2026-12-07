import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/**
 * The page title (patterns.md, "Page anatomy"; V136's `.cabecera`): one h1 on a white card, an optional subtitle, key facts in
 * `[meta]` and at most one filled action in `[actions]`. Top-level pages have no back arrow and no breadcrumbs.
 */
@Component({
  selector: 'bba-page-header',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="heading">
      <h1 class="text-title">{{ title() }}</h1>
      @if (subtitle()) {
        <p class="text-secondary">{{ subtitle() }}</p>
      }
      <ng-content select="[meta]" />
    </div>
    <div class="actions"><ng-content select="[actions]" /></div>
  `,
  styles: `
    :host {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      justify-content: space-between;
      gap: var(--space-3);
      padding: var(--space-4) var(--space-5);
      margin-bottom: var(--space-4);
      background: var(--bg-surface);
      border: 1px solid var(--border);
      border-radius: var(--radius-card);
      box-shadow: var(--shadow-card);
    }
    h1 {
      color: var(--brand);
    }
    .heading {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .actions {
      display: flex;
      gap: var(--space-2);
    }
  `
})
export class PageHeaderComponent {
  readonly title = input.required<string>();
  readonly subtitle = input<string | null>(null);
}
