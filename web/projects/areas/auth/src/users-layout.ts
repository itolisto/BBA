import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterOutlet } from '@angular/router';
import { SessionStore } from '@bba/core';
import { PageHeaderComponent, type TabLink, TabsComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { filter, map } from 'rxjs';

/**
 * "Usuarios y perfiles": the header and its tabs (UC-AUTH-005, UC-AUTH-014, UC-APR-001), each a route, so the chosen tab is in the
 * URL. Each tab shows only to a user who may open it: an auditor with `approval_plan.read` alone sees the plans' two tabs. The
 * header's title and lead follow the tab (AUTH-04): the plans tab is about documents, not people.
 */
@Component({
  selector: 'bba-users-layout',
  imports: [PageHeaderComponent, TabsComponent, RouterOutlet, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'auth.tabs.title.' + current() | translate" [subtitle]="'auth.tabs.lead.' + current() | translate" />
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
  private readonly router = inject(Router);

  /** Which tab is showing, from the address: `users`, `profiles`, `plans` or `segregation`. */
  protected readonly current = toSignal(
    this.router.events.pipe(
      filter((event) => event instanceof NavigationEnd),
      map(() => tabOf(this.router.url))
    ),
    { initialValue: tabOf(this.router.url) }
  );

  protected readonly tabs = computed<TabLink[]>(() => {
    this.session.permissions();
    const tab = (id: string, route: string, permission: string): TabLink[] =>
      this.session.can(permission) ? [{ id, label: this.translate.instant(`auth.tabs.${id}`) as string, route }] : [];
    return [
      ...tab('users', '/usuarios', 'user.read'),
      ...tab('profiles', '/usuarios/perfiles', 'profile.read'),
      ...tab('plans', '/usuarios/planes', 'approval_plan.read'),
      ...tab('segregation', '/usuarios/segregacion', 'approval_plan.read')
    ];
  });
}

/** The tab an address belongs to (`/usuarios/planes?modulo=ledger` is the plans). */
function tabOf(url: string): 'users' | 'profiles' | 'plans' | 'segregation' {
  const path = url.split(/[?#]/, 1)[0];
  if (path.startsWith('/usuarios/perfiles')) return 'profiles';
  if (path.startsWith('/usuarios/planes')) return 'plans';
  if (path.startsWith('/usuarios/segregacion')) return 'segregation';
  return 'users';
}
