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
