import { BreakpointObserver } from '@angular/cdk/layout';
import { ChangeDetectionStrategy, Component, DestroyRef, Injector, computed, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { MatSidenav, MatSidenavContainer, MatSidenavContent } from '@angular/material/sidenav';
import { NavigationEnd, Router, RouterOutlet } from '@angular/router';
import { SessionService, SessionStore } from '@bba/core';
import { BREAKPOINTS } from '@bba/ui/breakpoints';
import { ButtonComponent } from '@bba/ui/button';
import { SidenavComponent } from '@bba/ui/sidenav';
import { TranslatePipe } from '@ngx-translate/core';
import { filter, firstValueFrom, map } from 'rxjs';
import { MENU } from './menu';
import { buildRail } from './rail';

/**
 * The signed-in frame: the side menu filtered by permissions with the user and "Cerrar sesión" at its navy foot (UC-AUTH-004 step 5,
 * UC-AUTH-003; ADR-0024), a top bar with the menu button below md, and the content area. The password change, the theme switch
 * and the version are on "Mi cuenta" (ADR-0024, 1c).
 */
@Component({
  selector: 'bba-shell-layout',
  imports: [MatSidenavContainer, MatSidenav, MatSidenavContent, RouterOutlet, SidenavComponent, ButtonComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './shell-layout.html',
  styleUrl: './shell-layout.scss'
})
export class ShellLayout {
  private readonly store = inject(SessionStore);
  private readonly session = inject(SessionService);
  private readonly injector = inject(Injector);

  protected readonly me = this.store.me;
  protected readonly menu = computed(() => {
    const permissions = this.store.permissions();
    // "Próximamente" entries show once the user holds any permission; a user with none sees only "Inicio".
    return buildRail(MENU, (permission) => permissions.has(permission), permissions.size > 0);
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
  /** The sign-out confirmation is loading or open: a second click while its chunk loads opens no second dialog. */
  private dialogOpen = false;
  private readonly drawer = viewChild.required(MatSidenav);

  constructor() {
    // Below md the menu is an overlay: it closes once the user has chosen.
    inject(Router)
      .events.pipe(
        filter((event) => event instanceof NavigationEnd),
        takeUntilDestroyed(inject(DestroyRef))
      )
      .subscribe(() => {
        if (this.narrow()) void this.drawer().close();
      });
  }

  protected toggleMenu(): void {
    void this.drawer().toggle();
  }

  /** UC-AUTH-003 step 1: the user is asked first; cancelling keeps the session. */
  protected async signOut(): Promise<void> {
    if (this.signingOut() || this.dialogOpen) return;
    this.dialogOpen = true;
    let confirmed: boolean;
    try {
      // Loaded when asked, like the password dialog: the confirmation's reason field is not part of the initial bundle.
      const { ConfirmDialogService } = await import('@bba/ui/confirm-dialog');
      confirmed = await firstValueFrom(
        this.injector.get(ConfirmDialogService).confirm({
          title: 'web.shell.signOutConfirm.title',
          message: 'web.shell.signOutConfirm.message',
          params: { company: this.me()?.tenant.name },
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
