import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';
import { PageFrame, SessionStore } from '@bba/core';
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
 * header on the workspace navy: the company under "BBA CORE", the board's title (the page's only h1, given by its page header
 * through `PageFrame`), "Imprimir / PDF" and "Menú principal", which goes back to the splash; then V231's five tabs in its order
 * (slice 18b), each to whoever may open it, carrying the period (`?anio=` and `?mes=`, BR-REP-024) from one board to the next.
 * "Imprimir / PDF" is the board's own print (its report header hands it over, with its printed heading: one print path, stage 5b,
 * the user's answer of 2026-12-08; every board prints landscape, "Inicio ejecutivo" since stage 5c, UC-REP-003 A4).
 */
@Component({
  selector: 'bba-board-layout',
  imports: [RouterOutlet, RouterLink, TranslatePipe, ButtonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [PageFrame],
  template: `
    <div class="frame navy-workspace">
      <header class="band no-print" data-testid="board-frame">
        <div class="top">
          <div class="heading">
            <p class="eyebrow" data-testid="board-company">{{ 'web.boards.eyebrow' | translate: { company: company() } }}</p>
            @if (frame.title(); as title) {
              <!-- The board page header's title, handed over through PageFrame: the page's only h1. -->
              <h1 class="title" data-testid="board-title"><!-- design-audit-ignore -->{{ title }}</h1>
            }
          </div>
          <div class="actions">
            @if (frame.print(); as print) {
              <bba-button
                variant="outlined"
                icon="print"
                data-testid="print"
                [label]="'web.boards.print' | translate"
                [loading]="print.loading()"
                [disabled]="print.disabled()"
                (clicked)="print.run()"
              />
            }
            <a class="home" routerLink="/" data-testid="board-home">{{ 'web.boards.home' | translate }}</a>
          </div>
        </div>
      </header>
      <nav class="tabs no-print" [attr.aria-label]="'web.boards.label' | translate">
        @for (tab of tabs(); track tab.id) {
          <a
            class="tab"
            [routerLink]="tab.path"
            [queryParams]="period()"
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
    }
    // The workspace's ground fills the screen; paper gets the page alone.
    @media screen {
      :host {
        min-height: 100vh;
        background: var(--ws-page-bg);
      }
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
      --mat-button-outlined-label-text-color: var(--on-ws-header);
      --mat-button-outlined-outline-color: var(--ws-header-control);
      --mat-button-outlined-state-layer-color: var(--on-ws-header);
      @include bp.down(xs) {
        padding-inline: var(--space-4);
      }
    }
    .heading {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      min-width: 0;
    }
    .title {
      margin: 0;
      font-size: var(--font-size-title);
      font-weight: var(--font-weight-bold);
      line-height: var(--line-height-heading);
      overflow-wrap: anywhere;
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
    }
    // "Menú principal": V231's orange main action of the frame (ADR-0024, 1e), a link because it navigates.
    .home {
      box-sizing: border-box;
      display: inline-flex;
      align-items: center;
      min-height: var(--control-height);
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
      border-color: var(--ws-accent);
      background: var(--ws-accent);
      color: var(--on-ws-accent);
    }
    // V231's boards square their controls (radius 5-6, against 11 on the other navy screens).
    .frame {
      --radius-control: var(--radius-ws);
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

  protected readonly frame = inject(PageFrame);
  protected readonly company = computed(() => this.store.me()?.tenant.name ?? '');
  protected readonly tabs = computed<BoardTab[]>(() => {
    const permissions = this.store.permissions();
    // V231's five tabs, in its order (`tableros-astra` L28966-28970); all but the first need `report.read`.
    const all: BoardTab[] = [
      { id: 'executive-home', label: 'web.menu.executiveHome', path: '/tableros/inicio-ejecutivo' },
      { id: 'control-panel', label: 'web.boards.controlPanel', path: '/tableros/panel-de-control', permission: 'report.read' },
      { id: 'board', label: 'web.boards.board', path: '/tableros/junta-directiva', permission: 'report.read' },
      { id: 'management', label: 'web.boards.management', path: '/tableros/gerencia', permission: 'report.read' },
      { id: 'business-lines', label: 'web.boards.matrix', path: '/tableros/lineas-de-negocio', permission: 'report.read' }
    ];
    return all
      .filter((tab) => !tab.permission || permissions.has(tab.permission))
      .map((tab) => ({ ...tab, label: this.translate.instant(tab.label) as string }));
  });
  private readonly path = signal(this.router.url);
  /**
   * The period the tabs carry from board to board (BR-REP-024): only `?anio=` and `?mes=`, never a board's own filter (`?fecha=`,
   * `?linea=`, `?cuentas=`), which would mean nothing on the next one.
   */
  protected readonly period = computed(() => {
    const query = this.router.parseUrl(this.path()).queryParams;
    return { anio: query['anio'] ?? null, mes: query['mes'] ?? null };
  });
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
}
