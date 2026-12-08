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
    // The navy workspace (ADR-0024, 1i): V231's flat navy header, white text; outlined actions in white on it, the filled one
    // orange (3:1 on the navy, its label dark). On screen only, as the card's band: paper prints no background.
    @media screen {
      :host-context(.navy-workspace) {
        background: var(--ws-header-bg);
        border-color: var(--ws-header-bg);
        color: var(--on-ws-header);
        --text-primary: var(--on-ws-header);
        --text-secondary: var(--on-ws-header);
        --text-muted: var(--on-ws-header);
        --focus-ring: var(--focus-ring-on-dark);
        --mat-button-outlined-label-text-color: var(--on-ws-header);
        --mat-button-outlined-outline-color: var(--ws-header-control);
        --mat-button-outlined-state-layer-color: var(--on-ws-header);
        --mat-button-text-label-text-color: var(--on-ws-header);
        --mat-button-text-state-layer-color: var(--on-ws-header);
      }
      :host-context(.navy-workspace) h1 {
        color: var(--on-ws-header);
      }
    }
  `
})
export class PageHeaderComponent {
  readonly title = input.required<string>();
  readonly subtitle = input<string | null>(null);
}
