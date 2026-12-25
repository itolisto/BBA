import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatDialogRef } from '@angular/material/dialog';
import { PageLeave, type PageLeaveState, SessionService } from '@bba/core';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import { ChangeCompanyDialog } from './change-company-dialog';

describe('ChangeCompanyDialog (UC-AUTH-020)', () => {
  const state = signal<PageLeaveState>({ kind: 'free' });

  beforeEach(() => {
    state.set({ kind: 'free' });
    TestBed.configureTestingModule({
      providers: [provideTranslateService(), { provide: SessionService, useValue: {} }, { provide: MatDialogRef, useValue: {} }]
    });
    TestBed.inject(TranslateService).setTranslation('es', { x: { message: 'El ticket tiene {{count}} producto(s).' } });
    TestBed.inject(TranslateService).use('es');
    TestBed.inject(PageLeave).hold(state);
  });

  afterEach(() => TestBed.inject(PageLeave).release());

  const warning = () => {
    const fixture = TestBed.createComponent(ChangeCompanyDialog);
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).querySelector('[data-testid="switch-unsaved"]')?.textContent?.trim() ?? null;
  };

  it('TC-AUTH-020-18 says what the open page would lose', () => {
    state.set({
      kind: 'open',
      title: 'x.title',
      message: 'x.message',
      confirmLabel: 'x.ok',
      cancelLabel: 'x.stay',
      params: { count: 2 }
    });
    expect(warning()).toBe('El ticket tiene 2 producto(s).');
  });

  it('says nothing when there is nothing to lose', () => {
    expect(warning()).toBeNull();
  });
});
