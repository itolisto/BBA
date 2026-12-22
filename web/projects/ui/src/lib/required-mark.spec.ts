import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { FormControl, Validators } from '@angular/forms';
import { provideTranslateService } from '@ngx-translate/core';
import { ComboboxComponent } from './combobox';
import { DateInputComponent } from './date-input';
import { FieldComponent } from './field';
import { MoneyInputComponent } from './money-input';
import { SelectComponent } from './select';

@Component({
  imports: [FieldComponent, MoneyInputComponent, DateInputComponent, ComboboxComponent, SelectComponent],
  template: `
    <bba-field label="Con validador" [control]="withValidator" />
    <bba-field label="Forzado" [control]="plain" [required]="true" infoTip="x.tip" />
    <bba-field label="Opcional" [control]="plain" />
    <bba-money-input label="Monto" [control]="money" />
    <bba-money-input label="Monto opcional" [control]="moneyPlain" />
    <bba-date-input label="Fecha" [control]="date" />
    <bba-combobox label="Cuenta" [control]="choice" [required]="true" [options]="[]" />
    <bba-select label="Estado" [control]="choice" [options]="[]" [required]="true" />
  `
})
class Host {
  readonly withValidator = new FormControl('', { nonNullable: true, validators: [Validators.required] });
  readonly plain = new FormControl('', { nonNullable: true });
  readonly money = new FormControl<number | null>(null, Validators.required);
  readonly moneyPlain = new FormControl<number | null>(null);
  readonly date = new FormControl('', { nonNullable: true, validators: [Validators.required] });
  readonly choice = new FormControl<string | null>(null);
}

describe('the required asterisk (UX audit, theme 11)', () => {
  const marks = () => {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    const root = fixture.nativeElement as HTMLElement;
    const labelsOf = (selector: string) =>
      [...root.querySelectorAll(selector)].map((host) => host.querySelector('mat-label')!.textContent!.replace(/\s+/g, ' ').trim());
    return { root, labelsOf };
  };

  it('marks a field whose own control cannot tell Material, and never twice', () => {
    const { root } = marks();
    const manual = (label: string) =>
      [...root.querySelectorAll('mat-label')].filter((node) => node.textContent!.includes(label) && node.querySelector('.required-mark'))
        .length;
    expect(manual('Forzado')).toBe(1);
    expect(manual('Opcional')).toBe(0);
    // A control with the validator is marked by Material: no second, manual mark.
    expect(manual('Con validador')).toBe(0);
    expect(manual('Monto')).toBe(1);
    expect(manual('Monto opcional')).toBe(0);
    expect(manual('Fecha')).toBe(1);
    expect(manual('Cuenta')).toBe(1);
    expect(manual('Estado')).toBe(1);
  });

  it('hosts the ⓘ of a field at its end', () => {
    const { root } = marks();
    expect(root.querySelectorAll('bba-field bba-info-tip')).toHaveLength(1);
  });
});
