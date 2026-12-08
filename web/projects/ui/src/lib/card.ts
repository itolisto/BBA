import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** A white card with a hairline and V136's soft shadow (components.md, "Display"): a heading, the body, and `[footer]` actions. */
@Component({
  selector: 'bba-card',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (heading()) {
      <header>
        <h2 class="text-card-heading">{{ heading() }}</h2>
        <ng-content select="[meta]" />
      </header>
    }
    <ng-content />
    <footer><ng-content select="[footer]" /></footer>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
      padding: var(--space-4);
      background: var(--bg-surface);
      border: 1px solid var(--border);
      border-radius: var(--radius-card);
      box-shadow: var(--shadow-card);
    }
    header {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    // The navy workspace (ADR-0024, 1i): V231's title band, the heading in white on the navy across the card's top. On screen only:
    // paper keeps no background by default, and white on white would vanish.
    @media screen {
      :host-context(.navy-workspace) header,
      :host-context(.navy-dialog) header {
        margin: calc(var(--space-4) * -1) calc(var(--space-4) * -1) 0;
        padding: var(--space-3) var(--space-4);
        border-radius: calc(var(--radius-card) - 1px) calc(var(--radius-card) - 1px) 0 0;
        background: var(--ws-header-bg);
        color: var(--on-ws-header);
        --text-primary: var(--on-ws-header);
        --text-secondary: var(--on-ws-header);
        --text-muted: var(--on-ws-header);
        --accent-text: var(--on-ws-header);
        --focus-ring: var(--focus-ring-on-dark);
      }
    }
    footer:empty {
      display: none;
    }
    footer {
      display: flex;
      justify-content: flex-end;
      gap: var(--space-2);
    }
  `
})
export class CardComponent {
  readonly heading = input<string | null>(null);
}
