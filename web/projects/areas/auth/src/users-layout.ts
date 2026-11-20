import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { SessionStore } from '@bba/core';
import { PageHeaderComponent, type TabLink, TabsComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';

/**
 * "Usuarios y perfiles": the header and the two tabs (UC-AUTH-005, UC-AUTH-014), each a route, so the chosen tab is in the URL.
 * The profiles tab shows only to a user who may read profiles.
 */
@Component({
  selector: 'bba-users-layout',
  imports: [PageHeaderComponent, TabsComponent, RouterOutlet, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'auth.users.title' | translate" [subtitle]="'auth.users.subtitle' | translate" />
    <bba-tabs [label]="'auth.users.title' | translate" [tabs]="tabs()">
      <router-outlet />
    </bba-tabs>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
  `
})
export class UsersLayout {
  private readonly session = inject(SessionStore);
  private readonly translate = inject(TranslateService);

  protected readonly tabs = computed<TabLink[]>(() => {
    this.session.permissions();
    return [
      { id: 'users', label: this.translate.instant('auth.tabs.users') as string, route: '/usuarios' },
      ...(this.session.can('profile.read')
        ? [{ id: 'profiles', label: this.translate.instant('auth.tabs.profiles') as string, route: '/usuarios/perfiles' }]
        : [])
    ];
  });
}
