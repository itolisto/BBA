import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { TranslateService } from '@ngx-translate/core';
import { APP_VERSION } from '../app-version';
import { NamespaceLoader, Translations, provideI18n } from './i18n';

describe('Translations', () => {
  it('keeps an area namespace that arrives before the start-up files', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideI18n()] });
    const http = TestBed.inject(HttpTestingController);
    const translate = TestBed.inject(TranslateService);
    // The initializer's `use` asks for the four start-up files; the area's file answers first.
    const started = firstUse(translate);
    const loaded = TestBed.inject(Translations).load('areas/reporting');
    http.expectOne('/i18n/areas/reporting/i18n/es.json').flush({ reporting: { title: 'Reportes' } });
    await new Promise((resolve) => setTimeout(resolve));
    for (const name of ['core', 'ui', 'widgets', 'web']) http.expectOne(`/i18n/${name}/es.json`).flush({ [name]: { title: name } });
    await Promise.all([started, loaded]);
    expect(translate.instant('reporting.title')).toBe('Reportes');
    expect(translate.instant('core.title')).toBe('core');
  });
});

describe('NamespaceLoader', () => {
  it('versions the catalogue URLs with the release, so a deploy is not served from the browser cache', () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: APP_VERSION, useValue: '0.338.14+x' }]
    });
    const http = TestBed.inject(HttpTestingController);
    const loader = TestBed.inject(NamespaceLoader);
    loader.fetch('es', 'core').subscribe();
    loader.fetch('es', 'areas/org').subscribe();
    http.expectOne('/i18n/core/es.json?v=0.338.14%2Bx').flush({});
    http.expectOne('/i18n/areas/org/i18n/es.json?v=0.338.14%2Bx').flush({});
    http.verify();
  });

  it('asks for the bare URL when no release is provided', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const http = TestBed.inject(HttpTestingController);
    TestBed.inject(NamespaceLoader).fetch('es', 'core').subscribe();
    http.expectOne('/i18n/core/es.json').flush({});
    http.verify();
  });
});

function firstUse(translate: TranslateService): Promise<unknown> {
  return new Promise((resolve) => translate.use('es').subscribe(resolve));
}
