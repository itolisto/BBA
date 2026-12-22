import { TestBed } from '@angular/core/testing';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import { ReasonComponent } from './reason';

describe('bba-reason (states.md, disabled with a reason)', () => {
  const create = (text: string | null, tone: 'default' | 'warning' = 'default') => {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('es', { x: { why: 'El período {{month}} está cerrado.' } });
    translate.use('es');
    const fixture = TestBed.createComponent(ReasonComponent);
    fixture.componentRef.setInput('text', text);
    fixture.componentRef.setInput('params', { month: '03/2026' });
    fixture.componentRef.setInput('tone', tone);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  };

  it('says the reason with its params, beside an icon the readers skip', () => {
    const host = create('x.why');
    expect(host.textContent).toContain('El período 03/2026 está cerrado.');
    expect(host.querySelector('mat-icon')?.getAttribute('aria-hidden')).toBe('true');
    expect(host.classList.contains('empty')).toBe(false);
  });

  it('renders nothing when nothing blocks', () => {
    const host = create(null);
    expect(host.textContent?.trim()).toBe('');
    expect(host.classList.contains('empty')).toBe(true);
  });

  it('takes the warning tone for an action that may still go ahead', () => {
    expect(create('x.why', 'warning').classList.contains('warning')).toBe(true);
  });
});
