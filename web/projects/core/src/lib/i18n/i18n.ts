import { HttpClient } from '@angular/common/http';
import { EnvironmentProviders, Injectable, inject, makeEnvironmentProviders, provideAppInitializer } from '@angular/core';
import {
  MissingTranslationHandler,
  MissingTranslationHandlerParams,
  TranslateLoader,
  TranslateService,
  TranslationObject,
  provideMissingTranslationHandler,
  provideTranslateService
} from '@ngx-translate/core';
import { Observable, firstValueFrom, forkJoin, map } from 'rxjs';
import { APP_VERSION } from '../app-version';

/** The language of the UI. Spanish only for now (root CLAUDE.md, "Language"). */
export const LANGUAGE = 'es';

/**
 * Translations are split into namespace files that each project owns (web/CLAUDE.md, i18n): `core`, `ui`, `widgets` and `web` load at start;
 * an area loads its own with its routes (`withNamespace`). A file holds its keys under its own name (`{ "ledger": { ... } }`).
 * Namespace `areas/<area>` is served from `/i18n/areas/<area>/i18n/<lang>.json` (angular.json assets).
 * The files have fixed, unhashed URLs, so a browser may serve an old copy after a deploy and new screens would show raw keys: every
 * request carries the release (`?v=<APP_VERSION>`), which changes the URL with each release.
 */
@Injectable({ providedIn: 'root' })
export class NamespaceLoader extends TranslateLoader {
  private readonly http = inject(HttpClient);
  private readonly version = inject(APP_VERSION, { optional: true });
  private readonly namespaces = new Set<string>(['core', 'ui', 'widgets', 'web']);

  has(namespace: string): boolean {
    return this.namespaces.has(namespace);
  }

  add(namespace: string): void {
    this.namespaces.add(namespace);
  }

  fetch(lang: string, namespace: string): Observable<TranslationObject> {
    const path = namespace.startsWith('areas/') ? `${namespace}/i18n` : namespace;
    const query = this.version ? `?v=${encodeURIComponent(this.version)}` : '';
    return this.http.get<TranslationObject>(`/i18n/${path}/${lang}.json${query}`);
  }

  getTranslation(lang: string): Observable<TranslationObject> {
    return forkJoin([...this.namespaces].map((namespace) => this.fetch(lang, namespace))).pipe(
      map((parts) => Object.assign({}, ...parts) as TranslationObject)
    );
  }
}

/** A missing error-code translation shows the generic message and is reported as a bug (web/CLAUDE.md, i18n). */
export class MissingKeyHandler implements MissingTranslationHandler {
  handle(params: MissingTranslationHandlerParams): string {
    if (params.key.startsWith('core.errors.') && params.key !== 'core.errors.UNKNOWN') {
      console.error(`no translation for error code ${params.key.slice('core.errors.'.length)}`);
      return params.translateService.instant('core.errors.UNKNOWN') as string;
    }
    console.warn(`missing translation ${params.key}`);
    return params.key;
  }
}

@Injectable({ providedIn: 'root' })
export class Translations {
  private readonly loader = inject(NamespaceLoader);
  private readonly translate = inject(TranslateService);

  /**
   * Loads a namespace once into the current language; later language loads include it. It waits for the start-up files of the language
   * first: `use()` replaces the language's catalogue when they arrive, so a namespace merged before that (the app initializer loads
   * every menu group's at the same time) was dropped while `has()` still answered true, and its screens showed raw keys.
   */
  async load(namespace: string): Promise<void> {
    if (this.loader.has(namespace)) return;
    const lang = this.translate.getCurrentLang() ?? LANGUAGE;
    const [catalogue] = await Promise.all([firstValueFrom(this.loader.fetch(lang, namespace)), firstValueFrom(this.translate.use(lang))]);
    if (this.loader.has(namespace)) return;
    this.translate.setTranslation(lang, catalogue, true);
    this.loader.add(namespace);
  }
}

/**
 * For an area's `loadChildren`: loads the area's namespace first, so its texts are there when its screens render. A namespace that
 * cannot be loaded is reported and the area still opens with keys showing; the next visit tries again.
 */
export function withNamespace<T>(namespace: string, load: () => Promise<T>): () => Promise<T> {
  return () => {
    const translations = inject(Translations);
    return translations
      .load(namespace)
      .catch((error: unknown) => console.error(`translations ${namespace} could not be loaded`, error))
      .then(load);
  };
}

export function provideI18n(): EnvironmentProviders {
  return makeEnvironmentProviders([
    provideTranslateService({
      loader: { provide: TranslateLoader, useExisting: NamespaceLoader },
      missingTranslationHandler: provideMissingTranslationHandler(MissingKeyHandler),
      fallbackLang: LANGUAGE
    }),
    provideAppInitializer(() => firstValueFrom(inject(TranslateService).use(LANGUAGE)).then(() => undefined))
  ]);
}
