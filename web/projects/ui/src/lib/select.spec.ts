import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { FormControl } from '@angular/forms';
import { MatSelect } from '@angular/material/select';
import { provideTranslateService } from '@ngx-translate/core';
import { backdropOf, clearExitAnimation, passThroughBackdrop, SelectComponent, type SelectOption } from './select';

const options: SelectOption[] = [
  { value: 'a', label: '11101 · CAJA GENERAL' },
  { value: 'b', label: '1110101 · CAJA GENERAL' }
];

@Component({
  imports: [SelectComponent],
  template: `<bba-select label="Cuenta superior" [control]="control" [options]="options" />`
})
class HostComponent {
  readonly control = new FormControl<string | null>('b');
  readonly options = options;
}

describe('clearExitAnimation', () => {
  it('removes only the exit class of a panel', () => {
    const panel = document.createElement('div');
    panel.className = 'mat-mdc-select-panel mat-select-panel-exit';
    clearExitAnimation(panel);
    expect(panel.className).toBe('mat-mdc-select-panel');
  });

  it('accepts no panel', () => {
    expect(() => clearExitAnimation(null)).not.toThrow();
    expect(() => clearExitAnimation(undefined)).not.toThrow();
  });
});

describe('backdropOf and passThroughBackdrop', () => {
  const overlay = (placement: 'inside' | 'before') => {
    const container = document.createElement('div');
    container.className = 'cdk-overlay-container';
    const host = document.createElement('div');
    const backdrop = document.createElement('div');
    backdrop.className = 'cdk-overlay-backdrop';
    const pane = document.createElement('div');
    const panel = document.createElement('div');
    pane.append(panel);
    host.append(pane);
    if (placement === 'inside') host.prepend(backdrop);
    else container.append(backdrop);
    container.append(host);
    return { backdrop, panel, other: container.appendChild(document.createElement('div')) };
  };

  it('finds the backdrop prepended inside the host and the one inserted before it', () => {
    for (const placement of ['inside', 'before'] as const) {
      const { backdrop, panel } = overlay(placement);
      expect(backdropOf(panel)).toBe(backdrop);
    }
  });

  it('finds nothing for a panel without a backdrop', () => {
    expect(backdropOf(document.createElement('div'))).toBeNull();
    expect(backdropOf(null)).toBeNull();
  });

  it('lets clicks through while the select is closed and restores them when it opens', () => {
    const { backdrop, panel } = overlay('inside');
    passThroughBackdrop(panel, false);
    expect(backdrop.style.pointerEvents).toBe('none');
    passThroughBackdrop(panel, true);
    expect(backdrop.style.pointerEvents).toBe('');
  });
});

describe('SelectComponent (reopening inside the 100 ms fade-out of the first panel)', () => {
  const settle = async () => {
    for (let round = 0; round < 3; round++) {
      await new Promise((resolve) => setTimeout(resolve, 10));
      TestBed.tick();
    }
  };

  it('shows the second panel: a closed select lets clicks through its backdrop and the panel does not keep the exit class', async () => {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const fixture = TestBed.createComponent(HostComponent);
    fixture.detectChanges();
    const select = fixture.debugElement.children[0].children[0].query((node) => node.componentInstance instanceof MatSelect)
      .componentInstance as MatSelect;

    select.open();
    await settle();
    document.querySelector<HTMLElement>('mat-option')!.click();
    await settle();
    expect(select.panelOpen).toBe(false);
    expect(select.panel.nativeElement.classList.contains('mat-select-panel-exit')).toBe(true);
    // The fading panel's backdrop still covers the page: a click on the trigger must not land on it.
    expect(backdropOf(select.panel.nativeElement)?.style.pointerEvents).toBe('none');

    // The user clicks the trigger again before the fade-out ends: the overlay is the same one, still attached.
    select.open();
    await settle();
    expect(select.panelOpen).toBe(true);
    expect(select.panel.nativeElement.classList.contains('mat-select-panel-exit')).toBe(false);
    expect(backdropOf(select.panel.nativeElement)?.style.pointerEvents).toBe('');
  });
});
