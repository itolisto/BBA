import {
  ApplicationConfig,
  inject,
  provideAppInitializer,
  provideBrowserGlobalErrorListeners,
  provideZoneChangeDetection
} from '@angular/core';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { SessionService, Translations, provideApiHttp, provideI18n } from '@bba/core';
import { provideTheme } from '@bba/ui';
import { routes } from './app.routes';
import { MENU } from './shell/menu';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideZoneChangeDetection({ eventCoalescing: true }),
    provideRouter(routes, withComponentInputBinding()),
    provideApiHttp(),
    provideI18n(),
    provideTheme(),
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
