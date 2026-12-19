import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { FormControl } from '@angular/forms';
import { MatSelect } from '@angular/material/select';
import { provideTranslateService } from '@ngx-translate/core';
import { clearExitAnimation, SelectComponent, type SelectOption } from './select';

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

describe('SelectComponent (reopening inside the 100 ms fade-out of the first panel)', () => {
  const settle = async () => {
    for (let round = 0; round < 3; round++) {
      await new Promise((resolve) => setTimeout(resolve, 10));
      TestBed.tick();
    }
  };

  it('shows the second panel: it does not keep the exit class of the first', async () => {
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

    // The user clicks the trigger again before the fade-out ends: the overlay is the same one, still attached.
    select.open();
    await settle();
    expect(select.panelOpen).toBe(true);
    expect(select.panel.nativeElement.classList.contains('mat-select-panel-exit')).toBe(false);
  });
});
