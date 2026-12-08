import { ChangeDetectionStrategy, Component, DestroyRef, effect, inject, input } from '@angular/core';
import { PageFrame } from '@bba/core';

/**
 * The page title (patterns.md, "Page anatomy"; V136's `.cabecera`): one h1 on a white card, an optional subtitle, key facts in
 * `[meta]` and at most one filled action in `[actions]`. Top-level pages have no back arrow and no breadcrumbs. Inside a frame that
 * shows the title (`PageFrame`, the boards' frame of ADR-0024) the header gives the frame its title and draws no h1 and no band:
 * only its subtitle, meta and actions, in a row.
 */
@Component({
  selector: 'bba-page-header',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '[class.framed]': 'framed' },
  template: `
    <div class="heading">
      @if (!framed) {
        <h1 class="text-title">{{ title() }}</h1>
      }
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
    // In a frame: the title is the frame's; what is left sits on the page, without the band (after the navy rule, which it undoes).
    :host(.framed) {
      align-items: center;
      padding: 0;
      background: none;
      border: 0;
      border-radius: 0;
      box-shadow: none;
      color: inherit;
      --text-primary: inherit;
      --text-secondary: inherit;
      --text-muted: inherit;
      --focus-ring: inherit;
      --mat-button-outlined-label-text-color: inherit;
      --mat-button-outlined-outline-color: inherit;
      --mat-button-outlined-state-layer-color: inherit;
      --mat-button-text-label-text-color: inherit;
      --mat-button-text-state-layer-color: inherit;
    }
    // A framed header with nothing left to show ("Inicio ejecutivo": a title only) takes no room.
    :host(.framed):not(:has(.heading > *, .actions > :not(:empty))) {
      display: none;
    }
  `
})
export class PageHeaderComponent {
  readonly title = input.required<string>();
  readonly subtitle = input<string | null>(null);

  private readonly frame = inject(PageFrame, { optional: true });
  protected readonly framed = this.frame !== null;

  constructor() {
    const frame = this.frame;
    if (frame) {
      effect(() => frame.setTitle(this.title()));
      // Leaving: the frame forgets the title unless the next page has already given its own.
      inject(DestroyRef).onDestroy(() => {
        if (frame.title() === this.title()) frame.setTitle(null);
      });
    }
  }
}
