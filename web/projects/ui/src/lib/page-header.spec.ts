import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { type BackTarget, OriginNav } from '@bba/core';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import { PageHeaderComponent } from './page-header';

@Component({
  imports: [PageHeaderComponent],
  template: `<bba-page-header [title]="title()" [back]="back()" />`
})
class Host {
  readonly title = signal('Cotización COT-7');
  readonly back = signal<BackTarget | null>(null);
}

describe('bba-page-header: origin-aware back (UX-2)', () => {
  const setup = () => {
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideTranslateService()] });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('es', { ui: { pageHeader: { backTo: 'Volver a {{label}}' } } });
    translate.use('es');
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    return { fixture, origin: TestBed.inject(OriginNav) };
  };
  const link = (root: HTMLElement) => root.querySelector<HTMLAnchorElement>('[data-testid="page-back"]');

  it('draws no back link on a page that gives none', () => {
    const { fixture } = setup();
    expect(link(fixture.nativeElement)).toBeNull();
  });

  it('names the page the user came from, and keeps its query string in the link', () => {
    const { fixture } = setup();
    fixture.componentInstance.back.set({ url: '/ventas?estado=ENVIADA', label: 'Facturas de venta', fromOrigin: true });
    fixture.detectChanges();
    const anchor = link(fixture.nativeElement)!;
    expect(anchor.textContent).toContain('Volver a Facturas de venta');
    expect(anchor.getAttribute('href')).toBe('/ventas?estado=ENVIADA');
  });

  it('tells OriginNav its title, and forgets it when the page goes away', () => {
    const { fixture, origin } = setup();
    expect(origin.pageTitle()).toBe('Cotización COT-7');
    fixture.componentInstance.title.set('Otra');
    fixture.detectChanges();
    expect(origin.pageTitle()).toBe('Otra');
    fixture.destroy();
    expect(origin.pageTitle()).toBeNull();
  });
});
