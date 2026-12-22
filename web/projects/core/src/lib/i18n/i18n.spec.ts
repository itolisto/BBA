import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { TranslateService } from '@ngx-translate/core';
import { Translations, provideI18n } from './i18n';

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

function firstUse(translate: TranslateService): Promise<unknown> {
  return new Promise((resolve) => translate.use('es').subscribe(resolve));
}
