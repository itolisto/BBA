import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import { InfoTipComponent } from './info-tip';

@Component({
  imports: [InfoTipComponent],
  template: `<bba-info-tip text="x.tip" [topic]="topic" /><button id="other" type="button">otro</button>`
})
class Host {
  topic: string | null = 'Crítico';
}

describe('bba-info-tip (UX-1)', () => {
  const create = async (topic: string | null = 'Crítico') => {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('es', {
      x: { tip: 'Todo evento de una diferencia de caja es crítico.' },
      ui: { infoTip: { label: 'Más información', labelFor: 'Más información: {{topic}}' } }
    });
    translate.use('es');
    const fixture = TestBed.createComponent(Host);
    fixture.componentInstance.topic = topic;
    fixture.detectChanges();
    await fixture.whenStable();
    const trigger = (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('button.trigger')!;
    const panel = () => document.querySelector<HTMLElement>('.cdk-overlay-container [role="status"]');
    const settle = async () => {
      fixture.detectChanges();
      await fixture.whenStable();
    };
    return { fixture, trigger, panel, settle };
  };

  afterEach(() => TestBed.resetTestingModule());

  it('is a named button, closed at first', async () => {
    const { trigger, panel } = await create();
    expect(trigger.getAttribute('aria-label')).toBe('Más información: Crítico');
    expect(trigger.getAttribute('aria-expanded')).toBe('false');
    expect(panel()).toBeNull();
  });

  it('falls back to the generic name without a topic', async () => {
    const { trigger } = await create(null);
    expect(trigger.getAttribute('aria-label')).toBe('Más información');
  });

  it('opens on a click with its text and closes on Escape, keeping the focus on the icon', async () => {
    const { trigger, panel, settle } = await create();
    trigger.focus();
    trigger.click();
    await settle();
    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    expect(panel()?.textContent).toContain('Todo evento de una diferencia de caja es crítico.');
    expect(trigger.getAttribute('aria-controls')).toBe(panel()?.id);

    trigger.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await settle();
    expect(panel()).toBeNull();
    expect(trigger.getAttribute('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(trigger);
  });

  it('closes on Tab and on a click outside, and a second click on the icon closes it too', async () => {
    const { fixture, trigger, panel, settle } = await create();
    trigger.click();
    await settle();
    trigger.dispatchEvent(new KeyboardEvent('keydown', { key: 'Tab', bubbles: true }));
    await settle();
    expect(panel()).toBeNull();

    trigger.click();
    await settle();
    (fixture.nativeElement as HTMLElement).querySelector<HTMLElement>('#other')!.click();
    document.body.click();
    await settle();
    expect(panel()).toBeNull();

    trigger.click();
    await settle();
    trigger.click();
    await settle();
    expect(panel()).toBeNull();
  });
});
