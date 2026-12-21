import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { APP_VERSION, SessionStore } from '@bba/core';
import { ButtonComponent } from '@bba/ui/button';
import { CardComponent } from '@bba/ui/card';
import { dialogSize } from '@bba/ui/dialog';
import { KeyValueComponent } from '@bba/ui/key-value';
import { PageHeaderComponent } from '@bba/ui/page-header';
import { SwitchComponent } from '@bba/ui/switch';
import { ThemeService } from '@bba/ui/theme';
import { ToastService } from '@bba/ui/toast';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import type { ChangePasswordDialog } from '../credentials/change-password-dialog';

/**
 * "Mi cuenta" (ADR-0024, 1c): every signed-in user's own page, with no permission (cashiers included). V231's rail footer holds
 * only the name, the profile and "Cerrar sesión", so what our footer and topbar held moved here: the password change (UC-AUTH-013,
 * only the person, BR-AUTH-006), the light/dark switch, the version, and "Su sesión" (from the old "Inicio", UC-REP-003).
 */
@Component({
  selector: 'bba-my-account-page',
  imports: [PageHeaderComponent, CardComponent, KeyValueComponent, ButtonComponent, SwitchComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'web.myAccount.title' | translate" [subtitle]="'web.myAccount.subtitle' | translate" />
    <div class="cards">
      <bba-card data-testid="session-card" [heading]="'web.myAccount.session' | translate">
        <bba-key-value [items]="facts()" />
      </bba-card>
      <bba-card data-testid="password-card" [heading]="'web.myAccount.password' | translate">
        <p class="text-secondary">{{ 'web.myAccount.passwordBody' | translate }}</p>
        <div footer>
          <bba-button
            variant="outlined"
            icon="key"
            data-testid="change-password"
            [label]="'web.shell.changePassword' | translate"
            (clicked)="changePassword()"
          />
        </div>
      </bba-card>
      <bba-card data-testid="appearance-card" [heading]="'web.myAccount.appearance' | translate">
        <bba-switch data-testid="dark-theme" [label]="'web.myAccount.darkTheme' | translate" [control]="dark" />
        <p class="text-caption">{{ 'web.myAccount.themeNote' | translate }}</p>
      </bba-card>
      @if (version) {
        <p class="version text-caption" data-testid="app-version">{{ 'web.shell.version' | translate: { version } }}</p>
      }
    </div>
  `,
  styles: `
    .cards {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
      max-width: 45rem;
    }
    .version {
      margin: 0;
      color: var(--text-secondary);
    }
  `
})
export class MyAccountPage {
  private readonly store = inject(SessionStore);
  private readonly theme = inject(ThemeService);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);

  protected readonly version = inject(APP_VERSION, { optional: true });
  protected readonly dark = new FormControl(this.theme.theme() === 'dark', { nonNullable: true });
  protected readonly facts = computed(() => {
    const me = this.store.me();
    const t = (key: string) => this.translate.instant(key) as string;
    return [
      { label: t('web.myAccount.company'), value: me?.tenant.name ?? null },
      { label: t('web.myAccount.user'), value: me?.user.name ?? null },
      { label: t('web.myAccount.email'), value: me?.user.email ?? null },
      { label: t('web.myAccount.profile'), value: me?.profile?.name ?? t('web.shell.noProfile') }
    ];
  });
  /** A second click while the dialog's chunk loads opens no second dialog. */
  private dialogOpen = false;

  constructor() {
    // The rail's footer toggles the theme too (ADR-0024, amendment 2026-12-21): the switch follows the theme without emitting, so it
    // causes no second toggle.
    effect(() => {
      const dark = this.theme.theme() === 'dark';
      if (this.dark.value !== dark) this.dark.setValue(dark, { emitEvent: false });
    });
    this.dark.valueChanges.pipe(takeUntilDestroyed(inject(DestroyRef))).subscribe((dark) => {
      if (dark !== (this.theme.theme() === 'dark')) this.theme.toggle();
    });
  }

  /** UC-AUTH-013: the dialog changes the password; this session stays and the others end. */
  protected async changePassword(): Promise<void> {
    if (this.dialogOpen) return;
    this.dialogOpen = true;
    try {
      const { ChangePasswordDialog: dialog } = await import('../credentials/change-password-dialog');
      const changed = await firstValueFrom(
        this.dialog.open<ChangePasswordDialog, void, boolean>(dialog, { ...dialogSize('sm'), autoFocus: 'first-tabbable' }).afterClosed()
      );
      if (changed) this.toast.success('web.changePassword.done');
    } finally {
      this.dialogOpen = false;
    }
  }
}
