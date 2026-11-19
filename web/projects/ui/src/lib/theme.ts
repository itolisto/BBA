import { DOCUMENT } from '@angular/common';
import { EnvironmentProviders, Injectable, inject, makeEnvironmentProviders, provideAppInitializer, signal } from '@angular/core';
import { MAT_ICON_DEFAULT_OPTIONS } from '@angular/material/icon';

export type Theme = 'light' | 'dark';

const STORAGE_KEY = 'bba.theme';

/**
 * Sets `light-theme` or `dark-theme` on <body>; without one every colour token is undefined (foundations.md, "Theming"). The first
 * visit follows `prefers-color-scheme`, then the user's choice is remembered in this browser.
 */
@Injectable({ providedIn: 'root' })
export class ThemeService {
  private readonly document = inject(DOCUMENT);
  readonly theme = signal<Theme>('light');

  start(): void {
    const view = this.document.defaultView;
    this.apply(this.stored() ?? (view?.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'));
    // Paper is light: a page printed from the dark theme uses the light tokens while it prints (responsive.md, "Print").
    view?.addEventListener('beforeprint', () => this.paint('light'));
    view?.addEventListener('afterprint', () => this.paint(this.theme()));
  }

  toggle(): void {
    const next: Theme = this.theme() === 'dark' ? 'light' : 'dark';
    this.apply(next);
    try {
      localStorage.setItem(STORAGE_KEY, next);
    } catch {
      // Storage blocked: the choice lasts for this page only.
    }
  }

  private stored(): Theme | null {
    try {
      const value = localStorage.getItem(STORAGE_KEY);
      return value === 'light' || value === 'dark' ? value : null;
    } catch {
      return null;
    }
  }

  private apply(theme: Theme): void {
    this.paint(theme);
    this.theme.set(theme);
  }

  /** Sets the class without changing the user's choice. */
  private paint(theme: Theme): void {
    const body = this.document.body;
    body.classList.remove('light-theme', 'dark-theme');
    body.classList.add(`${theme}-theme`);
  }
}

/** The theme and the icon font for the whole app; provided once in app.config.ts, never per feature. */
export function provideTheme(): EnvironmentProviders {
  return makeEnvironmentProviders([
    { provide: MAT_ICON_DEFAULT_OPTIONS, useValue: { fontSet: 'material-symbols-outlined' } },
    provideAppInitializer(() => inject(ThemeService).start())
  ]);
}
