import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/**
 * The page title (patterns.md, "Page anatomy"): one h1 with the gold rule under it, an optional subtitle, key facts in `[meta]`
 * and at most one filled action in `[actions]`. Top-level pages have no back arrow and no breadcrumbs.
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
      padding-bottom: var(--space-3);
      margin-bottom: var(--space-4);
      border-bottom: 2px solid var(--accent);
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
