import { BreakpointObserver } from '@angular/cdk/layout';
import { ChangeDetectionStrategy, Component, DestroyRef, Injector, computed, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { MatSidenav, MatSidenavContainer, MatSidenavContent } from '@angular/material/sidenav';
import { NavigationEnd, Router, RouterOutlet } from '@angular/router';
import { PageLeave, SessionService, SessionStore } from '@bba/core';
import { BREAKPOINTS } from '@bba/ui/breakpoints';
import { ButtonComponent } from '@bba/ui/button';
import { SidenavComponent } from '@bba/ui/sidenav';
import { ThemeToggleComponent } from '@bba/ui/theme-toggle';
import { TranslatePipe } from '@ngx-translate/core';
import { filter, firstValueFrom, map } from 'rxjs';
import { MENU } from './menu';
import { PendingCount } from './pending-count';
import { buildRail } from './rail';

/**
 * The signed-in frame: the side menu filtered by permissions with the user and "Cerrar sesión" at its navy foot (UC-AUTH-004 step 5,
 * UC-AUTH-003; ADR-0024) and the content area. No top bar (ADR-0024, 1f): below md a floating button opens the menu. The landing,
 * V231's splash, fills the content area edge to edge. The footer also holds the light/dark toggle (ADR-0024, amendment 2026-12-21);
 * the password change, the theme switch and the version are on "Mi cuenta" (1c).
 */
@Component({
  selector: 'bba-shell-layout',
  imports: [
    MatSidenavContainer,
    MatSidenav,
    MatSidenavContent,
    RouterOutlet,
    SidenavComponent,
    ButtonComponent,
    ThemeToggleComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './shell-layout.html',
  styleUrl: './shell-layout.scss'
})
export class ShellLayout {
  private readonly store = inject(SessionStore);
  private readonly session = inject(SessionService);
  private readonly injector = inject(Injector);
  private readonly pendingCount = inject(PendingCount);
  private readonly pageLeave = inject(PageLeave);
  /** When the count of "Por atender" was last read, so coming back to the tab reads it again at most once in three minutes. */
  private countedAt = 0;

  protected readonly me = this.store.me;
  protected readonly menu = computed(() => {
    const permissions = this.store.permissions();
    // "Próximamente" entries show once the user holds any permission; a user with none sees only "Por atender" and "Mi cuenta".
    // The count of "Por atender" shows as a badge on its entry and on its group's header (UX-4).
    return buildRail(MENU, (permission) => permissions.has(permission), permissions.size > 0, { pending: this.pendingCount.count() ?? 0 });
  });
  protected readonly narrow = toSignal(
    inject(BreakpointObserver)
      .observe(BREAKPOINTS.belowMd)
      .pipe(map((state) => state.matches)),
    {
      initialValue: false
    }
  );
  protected readonly signingOut = signal(false);
  protected readonly hasSeveralCompanies = computed(() => (this.me()?.companies.length ?? 0) > 1);
  /** The sign-out confirmation is loading or open: a second click while its chunk loads opens no second dialog. */
  private dialogOpen = false;
  private readonly drawer = viewChild.required(MatSidenav);
  private readonly router = inject(Router);
  /** The splash, the landing (`/`), takes the content area without its padding. */
  protected readonly atSplash = signal(this.isSplash(this.router.url));

  constructor() {
    void this.refreshCount();
    // The count is read when the shell starts, whenever "Por atender" opens (the person has just seen the lines, and may have
    // acted on them) and when the tab comes back to the front after three minutes away; never on every navigation (UX-4).
    const visible = () => {
      if (document.visibilityState === 'visible' && Date.now() - this.countedAt > 180_000) void this.refreshCount();
    };
    document.addEventListener('visibilitychange', visible);
    inject(DestroyRef).onDestroy(() => {
      document.removeEventListener('visibilitychange', visible);
      // Signing out leaves the shell: the next person to sign in on this page starts with no count.
      this.pendingCount.clear();
    });
    // Below md the menu is an overlay: it closes once the user has chosen.
    this.router.events
      .pipe(
        filter((event) => event instanceof NavigationEnd),
        takeUntilDestroyed(inject(DestroyRef))
      )
      .subscribe((event) => {
        this.atSplash.set(this.isSplash(event.urlAfterRedirects));
        if (event.urlAfterRedirects.split(/[?#]/)[0] === '/por-atender') void this.refreshCount();
        if (this.narrow()) void this.drawer().close();
      });
  }

  private async refreshCount(): Promise<void> {
    this.countedAt = Date.now();
    await this.pendingCount.refresh();
  }

  private isSplash(url: string): boolean {
    return url.split(/[?#]/)[0] === '/';
  }

  protected toggleMenu(): void {
    void this.drawer().toggle();
  }

  /** The page on show is sending and may not be left (UC-SAL-003 A11): the person is told why, and nothing else opens. */
  private async sayBusy(): Promise<void> {
    const state = this.pageLeave.state();
    if (state.kind !== 'busy') return;
    const { ToastService } = await import('@bba/ui/toast');
    this.injector.get(ToastService).error(state.message, state.params);
  }

  /** UC-AUTH-020: the dialog switches the session; the app then reloads at `/`, so nothing of the old company survives. */
  protected async changeCompany(): Promise<void> {
    if (this.dialogOpen) return;
    if (this.pageLeave.state().kind === 'busy') {
      await this.sayBusy();
      return;
    }
    this.dialogOpen = true;
    try {
      const [{ MatDialog }, { dialogSize }, { ChangeCompanyDialog }] = await Promise.all([
        import('@angular/material/dialog'),
        import('@bba/ui/dialog'),
        import('../company-switch/change-company-dialog')
      ]);
      const switched = await firstValueFrom(
        this.injector
          .get(MatDialog)
          .open<InstanceType<typeof ChangeCompanyDialog>, void, boolean>(ChangeCompanyDialog, {
            ...dialogSize('sm'),
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      // The new company starts as a sign-in does (UX-4): "Por atender" when something waits for the person there, else the splash.
      if (switched) {
        const waiting = await this.pendingCount.refresh();
        // The dialog already said what the reload loses: the browser does not ask again.
        this.pageLeave.release();
        location.assign(waiting ? '/por-atender' : '/');
      }
    } finally {
      this.dialogOpen = false;
    }
  }

  /** UC-AUTH-003 step 1: the user is asked first; cancelling keeps the session. */
  protected async signOut(): Promise<void> {
    if (this.signingOut() || this.dialogOpen) return;
    if (this.pageLeave.state().kind === 'busy') {
      await this.sayBusy();
      return;
    }
    this.dialogOpen = true;
    // One question, not two: what the page would lose is its warning line, and the guard passes once signed out.
    const leave = this.pageLeave.state();
    const open = leave.kind === 'open' ? leave : null;
    let confirmed: boolean;
    try {
      // Loaded when asked, like the password dialog: the confirmation's reason field is not part of the initial bundle.
      const { ConfirmDialogService } = await import('@bba/ui/confirm-dialog');
      confirmed = await firstValueFrom(
        this.injector.get(ConfirmDialogService).confirm({
          title: 'web.shell.signOutConfirm.title',
          message: 'web.shell.signOutConfirm.message',
          warning: open?.message,
          params: { ...open?.params, company: this.me()?.tenant.name },
          tone: 'warn',
          confirmLabel: 'web.shell.signOutConfirm.confirm',
          icon: 'logout'
        })
      );
    } finally {
      this.dialogOpen = false;
    }
    if (!confirmed) return;
    this.signingOut.set(true);
    try {
      await this.session.signOut();
    } finally {
      this.signingOut.set(false);
    }
  }
}
