import { Directive, TemplateRef, ViewContainerRef, effect, inject, input } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { SIGN_IN_PATH, safeReturnUrl } from '../session/session.service';
import { SessionStore } from '../session/session.store';

export const NO_ACCESS_PATH = '/sin-acceso';

/** Screens behind sign-in: without a session, the sign-in screen, which returns here afterwards. */
export const signedIn: CanActivateFn = (_route, state) => {
  const store = inject(SessionStore);
  if (store.status() === 'signedIn') return true;
  return inject(Router).createUrlTree([SIGN_IN_PATH], { queryParams: { volver: safeReturnUrl(state.url) } });
};

/** The sign-in screen: with a session already, home. */
export const signedOut: CanActivateFn = () => (inject(SessionStore).status() === 'signedIn' ? inject(Router).parseUrl('/') : true);

/**
 * A screen that needs a permission. Without it the no-access page opens (UC-AUTH-004 TC-08, UC-COA-001 E1). This only decides what
 * the UI offers; the endpoint still refuses on the server (BR-APR-005).
 */
export function requirePermission(permission: string): CanActivateFn {
  return () => (inject(SessionStore).can(permission) ? true : inject(Router).parseUrl(NO_ACCESS_PATH));
}

/** `*bbaCan="'account.update'"`: renders its content only while the signed-in user has the permission. */
@Directive({ selector: '[bbaCan]' })
export class CanDirective {
  readonly bbaCan = input.required<string>();
  private readonly store = inject(SessionStore);
  private readonly template = inject(TemplateRef);
  private readonly container = inject(ViewContainerRef);
  private shown = false;

  constructor() {
    effect(() => {
      const allowed = this.store.can(this.bbaCan());
      if (allowed && !this.shown) this.container.createEmbeddedView(this.template);
      if (!allowed && this.shown) this.container.clear();
      this.shown = allowed;
    });
  }
}
