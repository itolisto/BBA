import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';
import { SessionStore } from '@bba/core';
import { ButtonComponent } from '@bba/ui/button';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { filter } from 'rxjs';

/** One board of the frame's tabs: its path under `/tableros`, and the permission its page needs (none: every user with one). */
interface BoardTab {
  readonly id: string;
  readonly label: string;
  readonly path: string;
  readonly permission?: string;
}

/**
 * The boards' frame (ADR-0024, 1d): full screen, no rail, beside the shell as a parent route of its own (`/tableros`). V231's
 * header on the workspace navy: the company under "BBA CORE", the tabs of the boards built so far, "Imprimir / PDF" and "Menú
 * principal", which goes back to the splash. V231's other tabs ("Panel de control", "Gerencia", "Rentabilidad por línea de
 * negocio") come with round 7 (slice T-DASH): today "Inicio ejecutivo" holds the first two, and the last is a report. Each board
 * keeps its own h1 in its page; the frame's tabs are its navigation, not its title.
 */
@Component({
  selector: 'bba-board-layout',
  imports: [RouterOutlet, RouterLink, ButtonComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="frame navy-workspace">
      <header class="band no-print" data-testid="board-frame">
        <div class="top">
          <p class="eyebrow" data-testid="board-company">{{ 'web.boards.eyebrow' | translate: { company: company() } }}</p>
          <div class="actions">
            <bba-button
              variant="outlined"
              size="sm"
              icon="print"
              data-testid="board-print"
              [label]="'web.boards.print' | translate"
              (clicked)="print()"
            />
            <a class="home" routerLink="/" data-testid="board-home">{{ 'web.boards.home' | translate }}</a>
          </div>
        </div>
      </header>
      <nav class="tabs no-print" [attr.aria-label]="'web.boards.label' | translate">
        @for (tab of tabs(); track tab.id) {
          <a
            class="tab"
            [routerLink]="tab.path"
            [class.active]="active() === tab.id"
            [attr.aria-current]="active() === tab.id ? 'page' : null"
            [attr.data-testid]="'board-tab-' + tab.id"
            >{{ tab.label }}</a
          >
        }
      </nav>
      <main class="content">
        <router-outlet />
      </main>
    </div>
  `,
  styles: `
    @use 'breakpoints' as bp;

    :host {
      display: block;
      min-height: 100vh;
      background: var(--ws-page-bg);
    }
    .band {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      padding: var(--space-4) var(--content-padding);
      background: var(--ws-header-bg);
      border-bottom: 3px solid var(--ws-action);
      color: var(--on-ws-header);
      --focus-ring: var(--focus-ring-on-dark);
      @include bp.down(xs) {
        padding-inline: var(--space-4);
      }
    }
    .top {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
    }
    .eyebrow {
      margin: 0;
      font-size: var(--font-size-caption);
      font-weight: var(--font-weight-bold);
      letter-spacing: var(--letter-spacing-overline);
      text-transform: uppercase;
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
      --mat-button-outlined-label-text-color: var(--on-ws-header);
      --mat-button-outlined-outline-color: var(--ws-header-control);
      --mat-button-outlined-state-layer-color: var(--on-ws-header);
    }
    // "Menú principal": V231's orange main action of the frame (ADR-0024, 1e), a link because it navigates.
    .home {
      display: inline-flex;
      align-items: center;
      min-height: var(--control-height-compact);
      padding: 0 var(--space-4);
      border-radius: var(--radius-ws);
      background: var(--ws-action);
      color: var(--on-ws-action);
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-bold);
      text-decoration: none;
    }
    .home:hover {
      background: color-mix(in srgb, var(--ws-action) 88%, var(--on-ws-action));
    }
    // V231's white tab bar: each board an outlined tab, the chosen one filled navy.
    .tabs {
      display: flex;
      gap: var(--space-2);
      padding: var(--space-2) var(--content-padding);
      overflow-x: auto;
      background: var(--bg-surface);
      border-bottom: 1px solid var(--ws-border);
      @include bp.down(xs) {
        padding-inline: var(--space-4);
      }
    }
    .tab {
      flex: none;
      padding: var(--space-2) var(--space-4);
      border: 1px solid var(--border-control);
      border-radius: var(--radius-ws);
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
      text-decoration: none;
      white-space: nowrap;
    }
    .tab:hover {
      background: var(--bg-sunken);
    }
    .tab.active {
      border-color: var(--ws-tab-active-bg);
      background: var(--ws-tab-active-bg);
      color: var(--on-ws-tab-active);
    }
    .content {
      padding: var(--content-padding);
      @include bp.down(xs) {
        padding: var(--space-4);
      }
    }
  `
})
export class BoardLayout {
  private readonly store = inject(SessionStore);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly document = inject(DOCUMENT);

  protected readonly company = computed(() => this.store.me()?.tenant.name ?? '');
  protected readonly tabs = computed<BoardTab[]>(() => {
    const permissions = this.store.permissions();
    const all: BoardTab[] = [
      { id: 'executive-home', label: 'web.menu.executiveHome', path: '/tableros/inicio-ejecutivo' },
      { id: 'board', label: 'web.boards.board', path: '/tableros/junta-directiva', permission: 'report.read' }
    ];
    return all
      .filter((tab) => !tab.permission || permissions.has(tab.permission))
      .map((tab) => ({ ...tab, label: this.translate.instant(tab.label) as string }));
  });
  private readonly path = signal(this.router.url);
  /** The tab of the board on screen, by its path (a board's query, `?anio=`, does not change it). */
  protected readonly active = computed(() => {
    const path = this.path().split(/[?#]/)[0];
    return this.tabs().find((tab) => tab.path === path)?.id ?? null;
  });

  constructor() {
    this.router.events
      .pipe(
        filter((event) => event instanceof NavigationEnd),
        takeUntilDestroyed(inject(DestroyRef))
      )
      .subscribe((event) => this.path.set(event.urlAfterRedirects));
  }

  protected print(): void {
    this.document.defaultView?.print();
  }
}
