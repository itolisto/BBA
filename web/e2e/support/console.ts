import type { Page } from '@playwright/test';

/**
 * The errors the app logs in the browser while a spec runs: uncaught ones (`pageerror`) and those Angular's ErrorHandler writes
 * to the console, such as a template reading a field of null. A test passes through them when the screen still shows what it
 * looks for, so a spec that wants none watches its pages and asserts the list is empty. Left out: the browser's own line for an
 * answer of 4xx or 5xx ("Failed to load resource"), which a spec's deliberate refusals produce.
 */
export class ConsoleErrors {
  private readonly seen: string[] = [];

  /** Starts collecting [page]'s errors; returns the page. */
  watch(page: Page): Page {
    page.on('pageerror', (error) => this.seen.push(`${page.url()} uncaught: ${error.message}`));
    page.on('console', (message) => {
      if (message.type() !== 'error' || message.text().startsWith('Failed to load resource')) return;
      this.seen.push(`${page.url()} console: ${message.text()}`);
    });
    return page;
  }

  get messages(): readonly string[] {
    return [...this.seen];
  }
}
