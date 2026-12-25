import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { PageLeave, type PageLeaveState } from './page-leave';

const OPEN: PageLeaveState = { kind: 'open', title: 't', message: 'm', confirmLabel: 'c', cancelLabel: 's' };

/** True when the browser would ask before the tab is closed or reloaded. */
function browserAsks(): boolean {
  const event = new Event('beforeunload', { cancelable: true });
  window.dispatchEvent(event);
  return event.defaultPrevented;
}

describe('PageLeave (UC-SAL-003 A11)', () => {
  let leave: PageLeave;

  beforeEach(() => {
    leave = TestBed.inject(PageLeave);
  });

  afterEach(() => leave.release());

  it('is free until a page holds it, and asks the browser only while the page is not free', () => {
    const state = signal<PageLeaveState>({ kind: 'free' });
    leave.hold(state);
    TestBed.tick();
    expect(leave.state().kind).toBe('free');
    expect(browserAsks()).toBe(false);

    state.set(OPEN);
    TestBed.tick();
    expect(leave.state()).toBe(OPEN);
    expect(browserAsks()).toBe(true);

    state.set({ kind: 'busy', message: 'b' });
    TestBed.tick();
    expect(browserAsks()).toBe(true);

    state.set({ kind: 'free' });
    TestBed.tick();
    expect(browserAsks()).toBe(false);
  });

  it('is free again when its page gives it back, and keeps the page that took it after', () => {
    const giveBack = leave.hold(signal(OPEN));
    TestBed.tick();
    giveBack();
    TestBed.tick();
    expect(leave.state().kind).toBe('free');
    expect(browserAsks()).toBe(false);

    const first = leave.hold(signal(OPEN));
    leave.hold(signal<PageLeaveState>({ kind: 'busy', message: 'b' }));
    first();
    expect(leave.state().kind).toBe('busy');
  });

  it('lets an ordered reload pass at once, and never listens again', () => {
    const state = signal<PageLeaveState>(OPEN);
    leave.hold(state);
    TestBed.tick();

    leave.release();
    // Before any change detection: the reload is ordered in the same task.
    expect(browserAsks()).toBe(false);

    state.set({ kind: 'busy', message: 'b' });
    TestBed.tick();
    expect(browserAsks()).toBe(false);
  });
});
