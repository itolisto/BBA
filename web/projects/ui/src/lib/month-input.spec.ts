import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { FormControl } from '@angular/forms';
import { provideTranslateService } from '@ngx-translate/core';
import { MonthInputComponent, formatYearMonth, isYearMonth, shiftYearMonth } from './month-input';

describe('month helpers (PAY-20)', () => {
  it('knows a real month and moves across years', () => {
    expect(isYearMonth('2026-12')).toBe(true);
    expect(isYearMonth('2026-13')).toBe(false);
    expect(isYearMonth('')).toBe(false);
    expect(shiftYearMonth('2026-12', 1)).toBe('2027-01');
    expect(shiftYearMonth('2026-01', -1)).toBe('2025-12');
    expect(shiftYearMonth('x', 1)).toBeNull();
  });

  it('shows a month as MM/AAAA in a table', () => {
    expect(formatYearMonth('2026-12')).toBe('12/2026');
    expect(formatYearMonth('')).toBe('');
  });
});

@Component({
  imports: [MonthInputComponent],
  template: `<bba-month-input label="Mes del ahorro" [control]="control" min="2026-01" max="2026-12" />`
})
class Host {
  readonly control = new FormControl('2026-12', { nonNullable: true });
}

describe('MonthInputComponent', () => {
  const buttons = (root: HTMLElement) =>
    root.querySelectorAll<HTMLButtonElement>('[data-testid="month-previous"] button, [data-testid="month-next"] button');

  it('steps the model with the arrows and stops at max and min', async () => {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    await fixture.whenStable();
    const [previous, next] = [...buttons(fixture.nativeElement)];
    expect(next.disabled).toBe(true);
    expect(previous.disabled).toBe(false);
    previous.click();
    fixture.detectChanges();
    expect(fixture.componentInstance.control.value).toBe('2026-11');
    expect(next.disabled).toBe(false);
  });

  it('follows a value set from outside and leaves an empty model alone', async () => {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.componentInstance.control.setValue('');
    fixture.detectChanges();
    await fixture.whenStable();
    const [previous, next] = [...buttons(fixture.nativeElement)];
    expect(previous.disabled).toBe(true);
    expect(next.disabled).toBe(true);
  });
});
