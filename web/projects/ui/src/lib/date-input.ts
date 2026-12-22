import { ChangeDetectionStrategy, Component, DoCheck, ElementRef, computed, inject, input, signal } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MAT_DATE_LOCALE, provideNativeDateAdapter } from '@angular/material/core';
import { MatDatepicker, MatDatepickerInput, MatDatepickerToggle } from '@angular/material/datepicker';
import { MatError, MatFormField, MatHint, MatLabel, MatSuffix } from '@angular/material/form-field';
import { ErrorStateMatcher } from '@angular/material/core';
import { MatInput } from '@angular/material/input';
import { TranslatePipe } from '@ngx-translate/core';
import { startWith, switchMap } from 'rxjs';
import { parseDisplayDate, toIso } from './date-text';
import { type FieldErrorText, hasRequiredValidator } from './field';
import { formatDate } from './format';

let nextId = 0;

/**
 * A calendar date typed as `DD/MM/YYYY` whose model is the ISO text `YYYY-MM-DD` (components.md, "Form controls"). Empty is `''`; text that
 * is not a real date leaves the model `''` and puts the `date` error on the control. Typed dates are parsed by hand and never become
 * a `Date`. The calendar popup hands over a `Date` at local midnight, which is read back through its local year, month and day only,
 * so no time zone can move the day picked. `min` and `max` (ISO) limit the calendar, for example to an accounting period.
 */
@Component({
  selector: 'bba-date-input',
  imports: [
    ReactiveFormsModule,
    MatFormField,
    MatLabel,
    MatInput,
    MatHint,
    MatError,
    MatSuffix,
    MatDatepicker,
    MatDatepickerInput,
    MatDatepickerToggle,
    TranslatePipe
  ],
  providers: [provideNativeDateAdapter(), { provide: MAT_DATE_LOCALE, useValue: 'es-GT' }],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-form-field appearance="outline" subscriptSizing="dynamic">
      <mat-label
        >{{ label() }}
        @if (marked()) {
          <span class="required-mark" aria-hidden="true">*</span>
        }
      </mat-label>
      <input
        matInput
        [id]="inputId"
        type="text"
        inputmode="numeric"
        autocomplete="off"
        placeholder="DD/MM/AAAA"
        [attr.aria-required]="marked() || null"
        [attr.name]="name()"
        [formControl]="text"
        [errorStateMatcher]="matcher"
        (input)="read()"
        (blur)="show()"
      />
      <!-- The calendar's own input: never shown or focused, it only carries the date to and from the popup. -->
      <input
        class="sr-only"
        tabindex="-1"
        aria-hidden="true"
        [matDatepicker]="picker"
        [value]="pickerDate()"
        [min]="toDate(min())"
        [max]="toDate(max())"
        (dateChange)="picked($event.value)"
      />
      <mat-datepicker-toggle matIconSuffix [for]="picker" [disabled]="disabledState()" [aria-label]="'ui.date.openCalendar' | translate" />
      <mat-datepicker #picker />
      @if (hint()) {
        <mat-hint>{{ hint() }}</mat-hint>
      }
      @if (error(); as error) {
        <mat-error>{{ error.key | translate: error.params }}</mat-error>
      }
    </mat-form-field>
  `,
  styles: `
    :host {
      display: block;
    }
    mat-form-field {
      width: 100%;
    }
  `
})
export class DateInputComponent implements DoCheck {
  readonly label = input.required<string>();
  /** Marks the field required (the asterisk); a control with the `required` validator is marked without it. */
  readonly required = input(false);
  protected readonly marked = computed(() => this.required() || hasRequiredValidator(this.control()));
  /** ISO `YYYY-MM-DD`, or `''`. */
  readonly control = input.required<FormControl<string>>();
  readonly hint = input<string | null>(null);
  readonly name = input<string | null>(null);
  /** The first and last day the calendar offers, ISO. Typing outside them is the form's own validation. */
  readonly min = input<string | null>(null);
  readonly max = input<string | null>(null);
  protected readonly inputId = `bba-date-${nextId++}`;
  protected readonly text = new FormControl('', { nonNullable: true });
  /** The input is bound to the text; the error belongs to the model, so the field shows the model's error once it was touched. */
  protected readonly matcher: ErrorStateMatcher = { isErrorState: () => this.control().invalid && this.control().touched };
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  private readonly events = toSignal(toObservable(this.control).pipe(switchMap((control) => control.events.pipe(startWith(null)))), {
    initialValue: null
  });

  /**
   * The box follows the model's disabled state: a field the page fixes is shown disabled (components.md, every state). Checked on
   * every change detection, since a control disabled or enabled without its events (`emitEvent: false`) emits nothing to follow.
   */
  protected readonly disabledState = signal(false);

  ngDoCheck(): void {
    const disabled = this.control().disabled;
    if (disabled === this.text.disabled) return;
    if (disabled) this.text.disable({ emitEvent: false });
    else this.text.enable({ emitEvent: false });
    this.disabledState.set(disabled);
  }

  protected readonly error = computed<FieldErrorText | null>(() => {
    this.events();
    const errors = this.control().errors;
    if (!errors) return null;
    const server = errors['server'] as FieldErrorText | undefined;
    if (server?.key) return server;
    return { key: `ui.validation.${Object.keys(errors)[0]}`, params: {} };
  });

  private readonly value = toSignal(
    toObservable(this.control).pipe(switchMap((control) => control.valueChanges.pipe(startWith(control.value)))),
    { initialValue: '' }
  );

  /** The model's date for the calendar, at local midnight. */
  protected readonly pickerDate = computed(() => this.toDate(this.value()));

  protected toDate(iso: string | null): Date | null {
    const match = iso ? /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso) : null;
    return match ? new Date(Number(match[1]), Number(match[2]) - 1, Number(match[3])) : null;
  }

  /** A day chosen in the calendar: its local year, month and day, never its UTC ones. */
  protected picked(date: Date | null): void {
    if (!date || this.control().disabled) return;
    const control = this.control();
    control.setValue(toIso(date.getFullYear(), date.getMonth() + 1, date.getDate()));
    control.markAsDirty();
    control.markAsTouched();
  }

  constructor() {
    toObservable(this.control)
      .pipe(switchMap((control) => control.valueChanges.pipe(startWith(control.value))))
      .subscribe((value) => {
        if (value !== (parseDisplayDate(this.text.value) ?? '')) this.text.setValue(value ? formatDate(value) : '', { emitEvent: false });
      });
  }

  protected read(): void {
    const control = this.control();
    const typed = this.text.value.trim();
    const iso = parseDisplayDate(typed);
    control.setValue(iso ?? '');
    control.markAsDirty();
    if (typed !== '' && iso === null) control.setErrors({ date: true });
  }

  protected show(): void {
    this.control().markAsTouched();
    const iso = parseDisplayDate(this.text.value);
    if (iso) this.text.setValue(formatDate(iso), { emitEvent: false });
  }

  focus(): void {
    this.host.nativeElement.querySelector('input')?.focus();
  }
}
