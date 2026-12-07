import { BreakpointObserver } from '@angular/cdk/layout';
import { ChangeDetectionStrategy, Component, DestroyRef, Injector, computed, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { MatDialog } from '@angular/material/dialog';
import { MatSidenav, MatSidenavContainer, MatSidenavContent } from '@angular/material/sidenav';
import { NavigationEnd, Router, RouterOutlet } from '@angular/router';
import { APP_VERSION, SessionService, SessionStore } from '@bba/core';
import { BREAKPOINTS } from '@bba/ui/breakpoints';
import { ButtonComponent } from '@bba/ui/button';
import { dialogSize } from '@bba/ui/dialog';
import { SidenavComponent } from '@bba/ui/sidenav';
import { ThemeService } from '@bba/ui/theme';
import { ToastService } from '@bba/ui/toast';
import { TranslatePipe } from '@ngx-translate/core';
import { filter, firstValueFrom, map } from 'rxjs';
import type { ChangePasswordDialog } from '../credentials/change-password-dialog';
import { MENU } from './menu';
import { buildRail } from './rail';

/**
 * The signed-in frame: the side menu filtered by permissions with the user and "Salir" at its foot (UC-AUTH-004 step 5,
 * UC-AUTH-003), a top bar with the menu button below md and the theme switch, and the content area.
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
  protected readonly theme = inject(ThemeService);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);

  protected readonly version = inject(APP_VERSION, { optional: true });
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
  /** A dialog of the rail is loading or open: a second click while its chunk loads opens no second dialog. */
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

  /** UC-AUTH-013: the dialog changes the password; this session stays and the others end. */
  protected async changePassword(): Promise<void> {
    if (this.dialogOpen) return;
    this.dialogOpen = true;
    try {
      // Loaded when opened: its form (Material form field, Angular forms) is not part of the initial bundle (web/CLAUDE.md).
      const { ChangePasswordDialog: dialog } = await import('../credentials/change-password-dialog');
      const changed = await firstValueFrom(
        this.dialog.open<ChangePasswordDialog, void, boolean>(dialog, { ...dialogSize('sm'), autoFocus: 'first-tabbable' }).afterClosed()
      );
      if (changed) this.toast.success('web.changePassword.done');
    } finally {
      this.dialogOpen = false;
    }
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
