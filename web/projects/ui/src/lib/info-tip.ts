import { CdkConnectedOverlay, CdkOverlayOrigin, type ConnectedPosition } from '@angular/cdk/overlay';
import { ChangeDetectionStrategy, Component, computed, input, signal } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { TranslatePipe } from '@ngx-translate/core';

let nextId = 0;

/** Below the icon first, above it when there is no room; both aligned to the icon's start edge (the page's text direction). */
const POSITIONS: ConnectedPosition[] = [
  { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 4 },
  { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom', offsetY: -4 },
  { originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top', offsetY: 4 },
  { originX: 'end', originY: 'top', overlayX: 'end', overlayY: 'bottom', offsetY: -4 }
];

/**
 * An ⓘ that explains a field, a computed figure or a term (components.md, "Help"; UX-1). A button that opens a popover on a click, Enter
 * or Space; Escape, a click outside or Tab closes it, and touch works as a click: nothing depends on hover. `text` is a translation
 * key (one to three sentences, never a code of the system); `topic` is the already translated name of what it explains, so a screen
 * reader hears "Más información: Crítico" and not just "Más información". Beside a label, a figure or a status tag, never inside a
 * `mat-label` (which takes no pointer events): `bba-field` and `bba-money-input` host one through `[infoTip]`.
 */
@Component({
  selector: 'bba-info-tip',
  imports: [CdkConnectedOverlay, CdkOverlayOrigin, MatIcon, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(keydown.escape)': 'closeAndFocus($event)' },
  template: `
    <button
      #origin="cdkOverlayOrigin"
      cdkOverlayOrigin
      type="button"
      class="trigger"
      [attr.aria-label]="label() | translate: { topic: topic() }"
      [attr.aria-expanded]="open()"
      [attr.aria-controls]="open() ? panelId : null"
      (click)="toggle()"
      (keydown.tab)="close()"
    >
      <mat-icon aria-hidden="true">info</mat-icon>
    </button>
    <ng-template
      cdkConnectedOverlay
      [cdkConnectedOverlayOrigin]="origin"
      [cdkConnectedOverlayOpen]="open()"
      [cdkConnectedOverlayPositions]="positions"
      [cdkConnectedOverlayFlexibleDimensions]="false"
      [cdkConnectedOverlayPush]="true"
      (overlayOutsideClick)="outside($event, origin.elementRef.nativeElement)"
      (detach)="close()"
    >
      <div class="panel" role="status" [id]="panelId">{{ text() | translate: params() }}</div>
    </ng-template>
  `,
  styles: `
    :host {
      display: inline-flex;
      vertical-align: middle;
    }
    // A 24 px target (WCAG 2.2, 2.5.8) around a 20 px icon.
    .trigger {
      all: unset;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      inline-size: var(--space-6);
      block-size: var(--space-6);
      border-radius: var(--radius-lg);
      color: var(--text-secondary);
      cursor: pointer;
      &:hover {
        color: var(--text-primary);
        background: var(--bg-sunken);
      }
      &:focus-visible {
        outline: var(--focus-ring-width) solid var(--focus-ring);
        outline-offset: var(--focus-ring-offset);
      }
    }
    mat-icon {
      font-size: var(--icon-md);
      inline-size: var(--icon-md);
      block-size: var(--icon-md);
    }
    .panel {
      max-inline-size: 20rem;
      padding: var(--space-2) var(--space-3);
      border-radius: var(--radius-md);
      background: var(--tooltip-bg);
      color: var(--tooltip-text);
      box-shadow: var(--shadow-md);
      font-size: var(--font-size-small);
      line-height: var(--line-height-body);
      overflow-wrap: anywhere;
    }
  `
})
export class InfoTipComponent {
  /** The explanation: a translation key. */
  readonly text = input.required<string>();
  readonly params = input<Record<string, unknown>>({});
  /** What it explains, already translated: part of the button's accessible name. */
  readonly topic = input<string | null>(null);

  protected readonly positions = POSITIONS;
  protected readonly panelId = `bba-info-tip-${nextId++}`;
  protected readonly open = signal(false);
  protected readonly label = computed(() => (this.topic() ? 'ui.infoTip.labelFor' : 'ui.infoTip.label'));

  protected toggle(): void {
    this.open.update((value) => !value);
  }

  protected close(): void {
    this.open.set(false);
  }

  /** Escape closes the popover and keeps the focus on the icon; with it shut, Escape belongs to whatever is open around (a dialog). */
  protected closeAndFocus(event: Event): void {
    if (!this.open()) return;
    event.stopPropagation();
    this.close();
  }

  /** A click on the icon itself is its own toggle; any other click outside closes. */
  protected outside(event: MouseEvent, origin: HTMLElement): void {
    if (event.target instanceof Node && origin.contains(event.target)) return;
    this.close();
  }
}
