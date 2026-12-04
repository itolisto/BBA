import { ChangeDetectionStrategy, Component, effect, input, output, signal } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { TranslatePipe } from '@ngx-translate/core';

/**
 * A small picture from a presigned link (components.md, "Display"; ADR-0019): `sm` in a list row, `lg` on a record page. With no
 * picture, `lg` shows the placeholder and `sm` nothing; a link that fails (expired, removed) shows the placeholder too. With
 * `openable` the picture is a button that emits `open`, named "Ver {alt}".
 */
@Component({
  selector: 'bba-thumbnail',
  imports: [MatIcon, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '[class.lg]': "size() === 'lg'", '[class.sm]': "size() === 'sm'" },
  template: `
    @if (src() && !broken()) {
      @if (openable()) {
        <button type="button" class="frame" [attr.aria-label]="'ui.thumbnail.open' | translate: { name: alt() }" (click)="open.emit()">
          <img [src]="src()" [alt]="alt()" (error)="broken.set(true)" />
        </button>
      } @else {
        <span class="frame"><img [src]="src()" [alt]="alt()" (error)="broken.set(true)" /></span>
      }
    } @else if (size() === 'lg') {
      <span class="frame placeholder" role="img" [attr.aria-label]="'ui.thumbnail.none' | translate">
        <mat-icon aria-hidden="true">image</mat-icon>
        <span class="text-caption">{{ 'ui.thumbnail.none' | translate }}</span>
      </span>
    }
  `,
  styles: `
    :host {
      display: inline-flex;
      flex: none;
      --thumbnail-size: var(--space-10);
    }
    :host(.lg) {
      --thumbnail-size: calc(2 * var(--space-16));
    }
    .frame {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      width: var(--thumbnail-size);
      height: var(--thumbnail-size);
      padding: 0;
      overflow: hidden;
      border: 1px solid var(--border);
      border-radius: var(--radius-sm);
      background: var(--bg-sunken);
    }
    button.frame {
      cursor: zoom-in;
    }
    button.frame:focus-visible {
      outline: var(--focus-ring-width) solid var(--focus-ring);
      outline-offset: var(--focus-ring-offset);
    }
    img {
      width: 100%;
      height: 100%;
      object-fit: cover;
    }
    .placeholder {
      flex-direction: column;
      gap: var(--space-1);
      color: var(--text-secondary);
    }
    .placeholder mat-icon {
      color: var(--text-muted);
      font-size: var(--icon-lg);
      width: var(--icon-lg);
      height: var(--icon-lg);
    }
  `
})
export class ThumbnailComponent {
  readonly src = input<string | null | undefined>(null);
  /** What the picture shows, for its `alt` and the button's name (the product's name). */
  readonly alt = input.required<string>();
  readonly size = input<'sm' | 'lg'>('sm');
  readonly openable = input(false);
  readonly open = output();

  protected readonly broken = signal(false);

  constructor() {
    // A new link (a renewed one, another picture) gets its own chance to load.
    effect(() => {
      this.src();
      this.broken.set(false);
    });
  }
}
