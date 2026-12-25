import { Location } from '@angular/common';
import { provideLocationMocks } from '@angular/common/testing';
import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DEFAULT_OPTIONS, MatDialog } from '@angular/material/dialog';
import { Router, provideRouter, withRouterConfig } from '@angular/router';
import { PageLeave, type PageLeaveState, SessionStore } from '@bba/core';
import { provideTranslateService } from '@ngx-translate/core';
import { leaveGuard } from './leave-guard';
import { ToastService } from './toast';

@Component({ template: '' })
class Page {}

const FREE: PageLeaveState = { kind: 'free' };
const OPEN: PageLeaveState = { kind: 'open', title: 'x.title', message: 'x.message', confirmLabel: 'x.confirm', cancelLabel: 'x.stay' };
const BUSY: PageLeaveState = { kind: 'busy', message: 'x.busy' };

describe('leaveGuard (patterns.md, "Leaving with unsaved work")', () => {
  const state = signal<PageLeaveState>(FREE);
  const toast = { error: vi.fn(), success: vi.fn() };
  let router: Router;
  let store: SessionStore;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter(
          [
            { path: 'a', component: Page },
            { path: 'b', component: Page },
            { path: 'till', component: Page, canDeactivate: [leaveGuard] }
          ],
          // As app.config.ts.
          withRouterConfig({ canceledNavigationResolution: 'computed' })
        ),
        provideLocationMocks(),
        provideTranslateService(),
        { provide: ToastService, useValue: toast },
        { provide: MAT_DIALOG_DEFAULT_OPTIONS, useValue: { enterAnimationDuration: 0, exitAnimationDuration: 0 } }
      ]
    });
    toast.error.mockClear();
    state.set(FREE);
    store = TestBed.inject(SessionStore);
    store.signedIn({ permissions: [] } as unknown as Parameters<SessionStore['signedIn']>[0]);
    TestBed.inject(PageLeave).hold(state);
    router = TestBed.inject(Router);
    router.setUpLocationChangeListener();
    for (const url of ['/a', '/b', '/till']) await router.navigateByUrl(url);
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
    TestBed.inject(PageLeave).release();
  });

  const dialogs = () => TestBed.inject(MatDialog).openDialogs.length;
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

  it('asks nothing while the page is free', async () => {
    await router.navigateByUrl('/a');
    expect(router.url).toBe('/a');
    expect(dialogs()).toBe(0);
  });

  it('lets an ended session pass first, even while the page is sending', async () => {
    state.set(BUSY);
    store.signedOut();
    await router.navigateByUrl('/a');
    expect(router.url).toBe('/a');
    expect(dialogs()).toBe(0);
    expect(toast.error).not.toHaveBeenCalled();
  });

  it('refuses while the page is sending, and says why', async () => {
    state.set(BUSY);
    expect(await router.navigateByUrl('/a')).toBe(false);
    expect(router.url).toBe('/till');
    expect(dialogs()).toBe(0);
    expect(toast.error).toHaveBeenCalledWith('x.busy', undefined);
  });

  it('asks while the page is open: staying keeps it, confirming leaves', async () => {
    state.set(OPEN);
    const stayed = router.navigateByUrl('/a');
    await settle();
    button('x.stay').click();
    await settle();
    expect(await stayed).toBe(false);
    expect(router.url).toBe('/till');

    const left = router.navigateByUrl('/a');
    await settle();
    button('x.confirm').click();
    await settle();
    expect(await left).toBe(true);
    expect(router.url).toBe('/a');
  });

  it('does not ask on a change of the query string', async () => {
    state.set(OPEN);
    await router.navigateByUrl('/till?sucursal=2');
    expect(router.url).toBe('/till?sucursal=2');
    expect(dialogs()).toBe(0);
  });

  it('takes its question away when the session ends while it is open', async () => {
    state.set(OPEN);
    void router.navigateByUrl('/a');
    await settle();
    expect(dialogs()).toBe(1);

    store.signedOut();
    await router.navigateByUrl('/b');
    await settle();
    expect(router.url).toBe('/b');
    expect(dialogs()).toBe(0);
  });

  it('keeps the history after a refused Back, so the next Back goes one page back', async () => {
    const location = TestBed.inject(Location);
    state.set(OPEN);
    location.back();
    await settle();
    button('x.stay').click();
    await settle();
    expect(location.path()).toBe('/till');

    location.back();
    await settle();
    button('x.confirm').click();
    await settle();
    expect(location.path()).toBe('/b');
    expect(router.url).toBe('/b');
  });
});
