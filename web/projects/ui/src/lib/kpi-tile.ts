import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { InfoTipComponent } from './info-tip';

/**
 * A count or figure with its label (components.md, "bba-kpi-tile"). With [pressed] set it is a toggle button that filters what it
 * counts (`aria-pressed`); the chosen tile carries the selection colour and a border, never colour alone. A plain tile takes
 * projected content under its caption: the figure's level (a status tag) and the link to what explains it (the dashboards).
 */
@Component({
  selector: 'bba-kpi-tile',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (infoTip(); as tip) {
      <bba-info-tip class="tip" [text]="tip" [topic]="label()" />
    }
    @if (pressed() === null) {
      <div class="tile">
        <ng-container *ngTemplateOutlet="content" />
        <ng-content />
      </div>
    } @else {
      <button type="button" class="tile toggle" [attr.aria-pressed]="pressed()" [class.on]="pressed()" (click)="toggled.emit()">
        <ng-container *ngTemplateOutlet="content" />
      </button>
    }
    <ng-template #content>
      <span class="text-overline">{{ label() }}</span>
      <span class="figure mono">{{ value() }}</span>
      @if (caption()) {
        <span class="text-caption">{{ caption() }}</span>
      }
    </ng-template>
  `,
  imports: [NgTemplateOutlet, InfoTipComponent],
  styles: `
    :host {
      display: block;
      position: relative;
    }
    // The ⓘ sits on the tile's corner, a sibling of it and never inside a toggle's button (no control in a control).
    .tip {
      position: absolute;
      inset-block-start: var(--space-1);
      inset-inline-end: var(--space-1);
      z-index: var(--z-base);
    }
    .tile {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: var(--space-1);
      box-sizing: border-box;
      width: 100%;
      height: 100%;
      padding: var(--space-4);
      border: 1px solid var(--border);
      border-radius: var(--radius-card);
      background: linear-gradient(180deg, var(--bg-surface), var(--bg-page));
      box-shadow: var(--shadow-card);
      color: var(--text-primary);
      font: inherit;
      text-align: left;
    }
    .toggle {
      cursor: pointer;
    }
    // The navy workspace (ADR-0024, 1i; V231's .ex-metric): flat white with the 4 px navy rule on the left, the same on every tile,
    // a frame and never a state (foundations.md, "Navy workspace").
    :host-context(.navy-workspace) .tile {
      background: var(--bg-surface);
      border-left: 4px solid var(--ws-header-bg); // design-audit-ignore: the navy workspace tile's frame (foundations.md, ADR-0024)
    }
    .toggle:hover {
      background: var(--bg-sunken);
    }
    .toggle:focus-visible {
      outline: 2px solid var(--focus-ring);
      outline-offset: 2px;
    }
    .toggle.on {
      background: var(--bg-selected);
      border: 2px solid var(--accent);
      padding: calc(var(--space-4) - 1px);
    }
    .figure {
      font-size: var(--font-size-title);
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class KpiTileComponent {
  readonly label = input.required<string>();
  /** Already formatted (formatCount, formatMoney). */
  readonly value = input.required<string>();
  readonly caption = input<string | null>(null);
  /** An ⓘ on the tile's corner explaining the figure: a translation key (components.md, "Help"). */
  readonly infoTip = input<string | null>(null);
  /** null: a plain tile; true or false: a toggle, on or off. */
  readonly pressed = input<boolean | null>(null);
  readonly toggled = output<void>();
}
