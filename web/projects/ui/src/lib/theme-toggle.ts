import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { ButtonComponent } from './button';
import { ThemeService } from './theme';

/**
 * The light/dark toggle as one icon button (components.md, "Actions"): `dark_mode` while the theme is light, `light_mode` while it is
 * dark, its name saying where the click goes. It flips `ThemeService`, which remembers the choice in this browser; "Mi cuenta"'s
 * switch follows the same signal. `tone="navy"` is the rail footer's: compact, the footer's text colour and hover ground.
 */
@Component({
  selector: 'bba-theme-toggle',
  imports: [ButtonComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { 'data-testid': 'theme-toggle', '[class.navy]': "tone() === 'navy'" },
  template: `
    <bba-button
      variant="icon"
      [icon]="dark() ? 'light_mode' : 'dark_mode'"
      [ariaLabel]="(dark() ? 'ui.themeToggle.toLight' : 'ui.themeToggle.toDark') | translate"
      (clicked)="theme.toggle()"
    />
  `,
  styles: `
    :host {
      display: inline-flex;
    }
    // On the rail's navy footer: the glyph in the footer's text colour, a compact hit area, the footer's hover ground. The focus ring is
    // the footer's own (focus-ring-on-dark, set by the sidenav on .footer:focus-within).
    :host(.navy) bba-button {
      border-radius: var(--radius-button);
      --mat-icon-button-icon-color: var(--nav-footer-text);
      --mat-icon-button-state-layer-color: var(--nav-footer-text);
      --mat-icon-button-state-layer-size: var(--control-height-compact);
      --mat-icon-button-icon-size: var(--icon-md);
    }
    :host(.navy) bba-button:hover {
      background: var(--nav-footer-hover);
    }
  `
})
export class ThemeToggleComponent {
  protected readonly theme = inject(ThemeService);
  readonly tone = input<'default' | 'navy'>('default');
  protected readonly dark = computed(() => this.theme.theme() === 'dark');
}
