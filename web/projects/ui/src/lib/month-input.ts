import { ChangeDetectionStrategy, Component, DestroyRef, DoCheck, computed, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { startWith, switchMap } from 'rxjs';
import { ButtonComponent } from './button';
import { hasRequiredValidator } from './field';
import { InfoTipComponent } from './info-tip';
import { SelectComponent, type SelectOption } from './select';

let nextId = 0;

const MONTH = /^(\d{4})-(0[1-9]|1[0-2])$/;

/** True for `YYYY-MM` with a real month. */
export const isYearMonth = (value: string | null | undefined): value is string => !!value && MONTH.test(value);

/** `YYYY-MM` moved by `steps` months (negative goes back), or null when it is not a month. */
export function shiftYearMonth(value: string, steps: number): string | null {
  const match = MONTH.exec(value);
  if (!match) return null;
  const index = Number(match[1]) * 12 + (Number(match[2]) - 1) + steps;
  return `${String(Math.floor(index / 12)).padStart(4, '0')}-${String((index % 12) + 1).padStart(2, '0')}`;
}

/** A month in a table: `12/2026` (UX-6, PAY-20: never the ISO text). */
export function formatYearMonth(value: string): string {
  const match = MONTH.exec(value);
  return match ? `${match[2]}/${match[1]}` : value;
}

/** A month in a title or a sentence: `diciembre 2026`, the month's name from `ui.months`. */
export function monthName(translate: TranslateService, value: string): string {
  const match = MONTH.exec(value);
  return match ? `${translate.instant(`ui.months.${Number(match[2])}`) as string} ${match[1]}` : value;
}

/**
 * A month chosen, never typed (components.md, "Form controls"; UX audit PAY-20): previous and next arrows around a month select and a
 * year select, one control for every screen that asks for a month. The model is the ISO month `YYYY-MM`; empty is `''` (nothing chosen,
 * or only half of it). `min` and `max` (`YYYY-MM`) bound the years offered and stop the arrows. Without them the years run from five
 * back to one ahead of today, always including the model's own year.
 */
@Component({
  selector: 'bba-month-input',
  imports: [ButtonComponent, SelectComponent, InfoTipComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="group" role="group" [attr.aria-labelledby]="labelId">
      <span class="text-caption label" [id]="labelId"
        >{{ label() }}
        @if (marked()) {
          <span class="required-mark" aria-hidden="true">*</span>
        }
        @if (infoTip(); as tip) {
          <bba-info-tip [text]="tip" [topic]="label()" />
        }
      </span>
      <div class="row">
        <bba-button
          variant="icon"
          icon="chevron_left"
          data-testid="month-previous"
          [ariaLabel]="'ui.monthInput.previous' | translate"
          [disabled]="!canStep(-1)"
          (clicked)="step(-1)"
        />
        <bba-select class="month" [label]="'ui.monthInput.month' | translate" [control]="monthControl" [options]="monthOptions()" />
        <bba-select class="year" [label]="'ui.monthInput.year' | translate" [control]="yearControl" [options]="yearOptions()" />
        <bba-button
          variant="icon"
          icon="chevron_right"
          data-testid="month-next"
          [ariaLabel]="'ui.monthInput.next' | translate"
          [disabled]="!canStep(1)"
          (clicked)="step(1)"
        />
      </div>
      @if (hint()) {
        <span class="text-caption text-secondary">{{ hint() }}</span>
      }
    </div>
  `,
  styles: `
    :host {
      display: block;
    }
    .group {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .row {
      display: flex;
      align-items: center;
      gap: var(--space-1);
    }
    .month {
      flex: 3 1 0;
      min-width: 0;
    }
    .year {
      flex: 2 1 0;
      min-width: 0;
    }
  `
})
export class MonthInputComponent implements DoCheck {
  readonly label = input.required<string>();
  /** The ISO month `YYYY-MM`, or `''`. */
  readonly control = input.required<FormControl<string>>();
  readonly min = input<string | null>(null);
  readonly max = input<string | null>(null);
  readonly hint = input<string | null>(null);
  /** Marks the field required (the asterisk); a control with the `required` validator is marked without it. */
  readonly required = input(false);
  /** An ⓘ after the label: a translation key (components.md, "Help"). */
  readonly infoTip = input<string | null>(null);

  protected readonly labelId = `bba-month-input-${nextId++}`;
  protected readonly marked = computed(() => this.required() || hasRequiredValidator(this.control()));
  protected readonly monthControl = new FormControl<string | null>(null);
  protected readonly yearControl = new FormControl<string | null>(null);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  /** The model as the control held it when last looked at: a set made without an event (`emitEvent: false`) is found by `ngDoCheck`. */
  private readonly current = signal('');

  ngDoCheck(): void {
    const value = this.control().value;
    if (value !== this.current() && !this.writing) this.show(value);
  }

  private show(value: string): void {
    this.current.set(value);
    const match = MONTH.exec(value);
    this.monthControl.setValue(match ? match[2] : null, { emitEvent: false });
    this.yearControl.setValue(match ? match[1] : null, { emitEvent: false });
  }

  protected readonly monthOptions = computed<SelectOption[]>(() =>
    Array.from({ length: 12 }, (_, index) => ({
      value: String(index + 1).padStart(2, '0'),
      label: this.translate.instant(`ui.months.${index + 1}`) as string
    }))
  );

  protected readonly yearOptions = computed<SelectOption[]>(() => {
    const today = new Date().getFullYear();
    const own = Number(this.current().slice(0, 4)) || today;
    const first = Math.min(own, Number(this.min()?.slice(0, 4)) || today - 5);
    const last = Math.max(own, Number(this.max()?.slice(0, 4)) || today + 1);
    return Array.from({ length: last - first + 1 }, (_, index) => ({ value: String(last - index), label: String(last - index) }));
  });

  constructor() {
    // The model shows in the two selects; a half choice (a year, no month yet) stays in the selects and leaves the model empty. What
    // this control wrote itself is not read back; any other change (a reset, a loaded record) is.
    toObservable(this.control)
      .pipe(
        switchMap((control) => control.valueChanges.pipe(startWith(control.value))),
        takeUntilDestroyed(this.destroyRef)
      )
      .subscribe((value) => {
        if (!this.writing) this.show(value);
      });
    this.monthControl.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.write());
    this.yearControl.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.write());
  }

  private writing = false;

  private write(): void {
    const month = this.monthControl.value;
    const year = this.yearControl.value;
    const value = month && year ? `${year}-${month}` : '';
    if (value === this.control().value) return;
    this.writing = true;
    this.current.set(value);
    this.control().setValue(value);
    this.control().markAsDirty();
    this.writing = false;
  }

  protected canStep(direction: -1 | 1): boolean {
    const current = this.current();
    if (!isYearMonth(current)) return false;
    const target = shiftYearMonth(current, direction);
    const limit = direction < 0 ? this.min() : this.max();
    return !!target && (!limit || (direction < 0 ? target >= limit : target <= limit));
  }

  protected step(direction: -1 | 1): void {
    const target = shiftYearMonth(this.current(), direction);
    if (!target || !this.canStep(direction)) return;
    this.control().setValue(target);
    this.control().markAsDirty();
  }
}
