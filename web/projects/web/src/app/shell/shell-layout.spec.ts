import { BreakpointObserver } from '@angular/cdk/layout';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { provideRouter } from '@angular/router';
import { PageLeave, type PageLeaveState, SessionService } from '@bba/core';
import { ToastService } from '@bba/ui/toast';
import { provideTranslateService } from '@ngx-translate/core';
import { of } from 'rxjs';
import { PendingCount } from './pending-count';
import { ShellLayout } from './shell-layout';

/** The shell's two ways out, over the state of the page on show; its template is not under test. */
class Harness {
  readonly open = vi.fn(() => ({ afterClosed: () => of(true) }));
  readonly toast = { error: vi.fn(), success: vi.fn() };
  readonly signOut = vi.fn(async () => undefined);
  readonly assign = vi.fn();

  create(): { changeCompany(): Promise<void>; signOut(): Promise<void> } {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideTranslateService(),
        { provide: BreakpointObserver, useValue: { observe: () => of({ matches: false }) } },
        { provide: PendingCount, useValue: { count: () => 0, refresh: async () => 0, clear: () => undefined } },
        { provide: SessionService, useValue: { signOut: this.signOut } },
        { provide: MatDialog, useValue: { open: this.open } },
        { provide: ToastService, useValue: this.toast }
      ]
    });
    TestBed.overrideComponent(ShellLayout, { set: { template: '', imports: [] } });
    return TestBed.createComponent(ShellLayout).componentInstance as unknown as {
      changeCompany(): Promise<void>;
      signOut(): Promise<void>;
    };
  }
}

describe('ShellLayout, leaving an open page (UC-SAL-003 A11)', () => {
  let harness: Harness;

  beforeEach(() => {
    harness = new Harness();
    vi.stubGlobal('location', { assign: harness.assign });
  });

  afterEach(() => vi.unstubAllGlobals());

  it('TC-AUTH-020-18 refuses the company switch and the sign-out while the page is sending', async () => {
    const shell = harness.create();
    TestBed.inject(PageLeave).hold(signal<PageLeaveState>({ kind: 'busy', message: 'x.busy' }));

    await shell.changeCompany();
    await shell.signOut();

    expect(harness.toast.error).toHaveBeenCalledTimes(2);
    expect(harness.toast.error).toHaveBeenCalledWith('x.busy', undefined);
    expect(harness.open).not.toHaveBeenCalled();
    expect(harness.signOut).not.toHaveBeenCalled();
  });

  it('TC-AUTH-020-18 releases the page before the reload of a switch', async () => {
    const shell = harness.create();
    const pageLeave = TestBed.inject(PageLeave);
    pageLeave.hold(
      signal<PageLeaveState>({ kind: 'open', title: 'x.title', message: 'x.message', confirmLabel: 'x.ok', cancelLabel: 'x.stay' })
    );
    const release = vi.spyOn(pageLeave, 'release');

    await shell.changeCompany();

    expect(harness.assign).toHaveBeenCalledWith('/');
    expect(release.mock.invocationCallOrder[0]).toBeLessThan(harness.assign.mock.invocationCallOrder[0]);
  });
});
