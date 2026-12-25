import {
  ApplicationConfig,
  inject,
  provideAppInitializer,
  provideBrowserGlobalErrorListeners,
  provideZoneChangeDetection
} from '@angular/core';
import { provideRouter, withComponentInputBinding, withRouterConfig } from '@angular/router';
import { APP_VERSION, SessionService, Translations, provideApiHttp, provideI18n } from '@bba/core';
import { provideTheme } from '@bba/ui/theme';
import { version } from '../../../../package.json';
import { routes } from './app.routes';
import { MENU } from './shell/menu';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideZoneChangeDetection({ eventCoalescing: true }),
    // A refused Back (a page that asks before it is left, UC-SAL-003 A11) puts the history back where it was instead of rewriting
    // the entry, so the next Back still goes one page back and each entry keeps its "Volver" origin.
    provideRouter(routes, withComponentInputBinding(), withRouterConfig({ canceledNavigationResolution: 'computed' })),
    provideApiHttp(),
    provideI18n(),
    provideTheme(),
    // The release number, written once in web/package.json.
    { provide: APP_VERSION, useValue: version },
    // Who is signed in, before the first route is guarded (UC-AUTH-004); a 401 leaves the XSRF cookie the sign-in form needs.
    provideAppInitializer(() => inject(SessionService).start()),
    // The menu labels of every area, so the menu has its texts before an area is opened.
    provideAppInitializer(() => {
      const translations = inject(Translations);
      return Promise.all(MENU.map((group) => translations.load(group.namespace).catch((error: unknown) => console.error(error)))).then(
        () => undefined
      );
    })
  ]
};
