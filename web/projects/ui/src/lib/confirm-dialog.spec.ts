import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DEFAULT_OPTIONS, MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import { CONFIRM_REFRESH_LIMIT_MS, ConfirmDialogService, LONG_CONFIRM_TITLE, type ConfirmOptions } from './confirm-dialog';

const options: ConfirmOptions = { title: 'x.title', message: 'x.message', confirmLabel: 'x.confirm', tone: 'warn' };

describe('ConfirmDialogService (destructive-actions.md)', () => {
  let service: ConfirmDialogService;
  let answer: boolean | undefined;

  beforeEach(() => {
    // No animation, so a dialog opens and closes at once in jsdom (which never fires animationend).
    TestBed.configureTestingModule({
      providers: [
        provideTranslateService(),
        { provide: MAT_DIALOG_DEFAULT_OPTIONS, useValue: { enterAnimationDuration: 0, exitAnimationDuration: 0 } }
      ]
    });
    service = TestBed.inject(ConfirmDialogService);
    answer = undefined;
  });

  afterEach(() => TestBed.inject(MatDialog).closeAll());

  const open = (config: ConfirmOptions = options) => service.confirm(config).subscribe((value) => (answer = value));
  const button = (text: string) =>
    [...document.querySelectorAll<HTMLButtonElement>('mat-dialog-container button')].find((candidate) =>
      candidate.textContent?.includes(text)
    )!;
  const settle = async () => {
    for (let round = 0; round < 3; round++) {
      await new Promise((resolve) => setTimeout(resolve, 20));
      TestBed.tick();
    }
  };

  it('asks with the question and the consequence', async () => {
    open();
    await settle();

    expect(document.querySelector('[mat-dialog-title], .mat-mdc-dialog-title')?.textContent).toContain('x.title');
    expect(document.querySelector('mat-dialog-content')?.textContent).toContain('x.message');
    // Focus on the safe button (Cancelar) is checked in the browser, TC-AUTH-003-08: jsdom has no layout, so nothing counts as tabbable.
  });

  it('answers true when the user confirms, and false when they cancel', async () => {
    open();
    await settle();
    button('x.confirm').click();
    await settle();
    expect(answer).toBe(true);

    open();
    await settle();
    button('ui.confirm.cancel').click();
    await settle();
    expect(answer).toBe(false);
  });

  it('runs the action, then answers true', async () => {
    let ran = 0;
    open({ ...options, action: () => Promise.resolve(++ran) });
    await settle();
    button('x.confirm').click();
    await settle();

    expect(ran).toBe(1);
    expect(answer).toBe(true);
  });

  it('keeps the dialog open and shows the error code when the action fails', async () => {
    open({
      ...options,
      action: () =>
        Promise.reject(
          new HttpErrorResponse({ status: 409, error: { code: 'VERSION_CONFLICT', params: {}, fieldErrors: [], traceId: 't' } })
        )
    });
    await settle();
    button('x.confirm').click();
    await settle();

    expect(answer).toBeUndefined();
    expect(document.querySelector('mat-dialog-content [role="alert"]')?.textContent).toContain('core.errors.VERSION_CONFLICT');
    button('ui.confirm.cancel').click();
    await settle();
    expect(answer).toBe(false);
  });

  it('runs refresh after the action and stays open, loading and not closable until it settles', async () => {
    const steps: string[] = [];
    let finish!: () => void;
    open({
      ...options,
      action: async () => void steps.push('action'),
      refresh: () => {
        steps.push('refresh');
        return new Promise<void>((resolve) => (finish = resolve));
      }
    });
    await settle();
    button('x.confirm').click();
    await settle();

    expect(steps).toEqual(['action', 'refresh']);
    expect(answer).toBeUndefined();
    expect(button('ui.confirm.cancel').disabled).toBe(true);
    expect(button('x.confirm').disabled).toBe(true);
    const [dialog] = TestBed.inject(MatDialog).openDialogs;
    expect(dialog.disableClose).toBe(true);
    document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', keyCode: 27, bubbles: true }));
    await settle();
    expect(TestBed.inject(MatDialog).openDialogs.length).toBe(1);

    finish();
    await settle();
    expect(answer).toBe(true);
    expect(steps).toEqual(['action', 'refresh']);
  });

  it('answers true when refresh fails: the action did succeed', async () => {
    open({ ...options, action: () => Promise.resolve(), refresh: () => Promise.reject(new Error('read failed')) });
    await settle();
    button('x.confirm').click();
    await settle();

    expect(answer).toBe(true);
  });

  it('stops waiting for a refresh that hangs after the limit', async () => {
    open({ ...options, action: () => Promise.resolve(), refresh: () => new Promise(() => undefined) });
    await settle();
    vi.useFakeTimers();
    try {
      button('x.confirm').click();
      await vi.advanceTimersByTimeAsync(CONFIRM_REFRESH_LIMIT_MS - 1);
      expect(answer).toBeUndefined();
      await vi.advanceTimersByTimeAsync(1);
      // The dialog's own closing timers, set on the same fake clock.
      await vi.runOnlyPendingTimersAsync();
    } finally {
      vi.useRealTimers();
    }
    await settle();

    expect(answer).toBe(true);
  });

  it('does not run refresh when the action fails', async () => {
    const refresh = vi.fn(() => Promise.resolve());
    open({ ...options, action: () => Promise.reject(new HttpErrorResponse({ status: 500 })), refresh });
    await settle();
    button('x.confirm').click();
    await settle();

    expect(refresh).not.toHaveBeenCalled();
    expect(answer).toBeUndefined();
    expect(button('x.confirm').disabled).toBe(false);
  });

  it("says a refusal with the API's params, or the screen's", async () => {
    TestBed.inject(TranslateService).setTranslation('es', { core: { errors: { PAY_STOCK_MOVED: 'Línea {{line}}: {{product}}' } } });
    TestBed.inject(TranslateService).use('es');
    const refusal = () =>
      Promise.reject(
        new HttpErrorResponse({ status: 409, error: { code: 'PAY_STOCK_MOVED', params: { line: 2, product: 'AB-001' }, traceId: 't' } })
      );
    open({ ...options, action: refusal });
    await settle();
    button('x.confirm').click();
    await settle();
    expect(document.querySelector('mat-dialog-content [role="alert"]')?.textContent).toContain('Línea 2: AB-001');
    button('ui.confirm.cancel').click();
    await settle();

    open({ ...options, action: refusal, errorParams: (error) => ({ ...error.params, product: 'Agua' }) });
    await settle();
    button('x.confirm').click();
    await settle();
    expect(document.querySelector('mat-dialog-content [role="alert"]')?.textContent).toContain('Línea 2: Agua');
  });

  it("says a refusal under the screen's own key when it names one", async () => {
    TestBed.inject(TranslateService).setTranslation('es', {
      core: { errors: { PAY_STOCK_MOVED: 'General' } },
      x: { own: 'Propia {{line}}' }
    });
    TestBed.inject(TranslateService).use('es');
    open({
      ...options,
      action: () =>
        Promise.reject(new HttpErrorResponse({ status: 409, error: { code: 'PAY_STOCK_MOVED', params: { line: 2 }, traceId: 't' } })),
      errorKey: (error) => (error.params['line'] ? 'x.own' : null)
    });
    await settle();
    button('x.confirm').click();
    await settle();
    expect(document.querySelector('mat-dialog-content [role="alert"]')?.textContent).toContain('Propia 2');
  });

  it('links a refusal to where it is resolved, and following the link closes the dialog and navigates', async () => {
    const router = TestBed.inject(Router);
    const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
    const refusal = () =>
      Promise.reject(
        new HttpErrorResponse({
          status: 409,
          error: { code: 'TRE_ENTRY_RECONCILED', params: { statementId: 's1', year: 2026, month: 11 }, traceId: 't' }
        })
      );
    open({
      ...options,
      action: refusal,
      errorLink: (error) => (error.code === 'TRE_ENTRY_RECONCILED' ? { label: 'x.link', route: ['/tesoreria/conciliacion', 's1'] } : null)
    });
    await settle();
    button('x.confirm').click();
    await settle();
    const link = document.querySelector<HTMLAnchorElement>('[data-testid="confirm-error-link"]');
    expect(link?.getAttribute('href')).toBe('/tesoreria/conciliacion/s1');
    link!.click();
    await settle();
    expect(answer).toBe(false);
    expect(navigate).toHaveBeenCalledWith(['/tesoreria/conciliacion', 's1'], { queryParams: {} });
  });
  it('asks a one-line reason in an input and says an API field error on it under the field (10a-2)', async () => {
    TestBed.inject(TranslateService).setTranslation('es', { core: { fieldErrors: { INVALID_FORMAT: 'Formato' } } });
    TestBed.inject(TranslateService).use('es');
    open({
      ...options,
      reason: { label: 'x.reason', maxLength: 500, singleLine: true },
      action: () =>
        Promise.reject(
          new HttpErrorResponse({
            status: 400,
            error: {
              code: 'VALIDATION_FAILED',
              params: {},
              fieldErrors: [{ field: 'reason', code: 'INVALID_FORMAT', params: {} }],
              traceId: 't'
            }
          })
        )
    });
    await settle();
    expect(document.querySelector('mat-dialog-content textarea')).toBeNull();
    const input = document.querySelector<HTMLInputElement>('mat-dialog-content input')!;
    input.value = 'Un motivo';
    input.dispatchEvent(new Event('input'));
    await settle();
    button('x.confirm').click();
    await settle();
    expect(document.querySelector('mat-dialog-content mat-error')?.textContent).toContain('Formato');
  });

  it('keeps the confirm enabled with a required reason, and says it is missing on submit without running the action (UX-1)', async () => {
    let ran = 0;
    TestBed.inject(TranslateService).setTranslation('es', { ui: { validation: { required: 'Falta', minlength: 'Muy corto' } } });
    TestBed.inject(TranslateService).use('es');
    open({ ...options, reason: { label: 'x.reason', maxLength: 500 }, action: () => Promise.resolve(++ran) });
    await settle();
    expect(button('x.confirm').disabled).toBe(false);
    expect(document.querySelector('mat-dialog-content mat-hint')?.textContent).toContain('ui.confirm.reasonHint');
    expect(document.querySelector('mat-dialog-content .required-mark')).not.toBeNull();

    button('x.confirm').click();
    await settle();
    expect(ran).toBe(0);
    expect(document.querySelector('mat-dialog-content mat-error')?.textContent).toContain('Falta');

    const area = document.querySelector<HTMLTextAreaElement>('mat-dialog-content textarea')!;
    area.value = 'ab';
    area.dispatchEvent(new Event('input'));
    await settle();
    button('x.confirm').click();
    await settle();
    expect(ran).toBe(0);
    expect(document.querySelector('mat-dialog-content mat-error')?.textContent).toContain('Muy corto');

    area.value = 'Un motivo';
    area.dispatchEvent(new Event('input'));
    await settle();
    button('x.confirm').click();
    await settle();
    expect(ran).toBe(1);
    expect(answer).toBe(true);
  });

  it('opens a short title at 440 px and a long one at 640 px (UX-7)', async () => {
    const width = () => document.querySelector<HTMLElement>('.cdk-overlay-pane')?.style.width;
    open();
    await settle();
    expect(width()).toBe('440px');
    TestBed.inject(MatDialog).closeAll();
    await settle();

    TestBed.inject(TranslateService).setTranslation('es', { x: { long: 'a'.repeat(LONG_CONFIRM_TITLE + 1) } });
    TestBed.inject(TranslateService).use('es');
    open({ ...options, title: 'x.long' });
    await settle();
    expect(width()).toBe('640px');
  });
});
