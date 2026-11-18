import { ChangeDetectionStrategy, Component, ElementRef, computed, inject, input } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatError, MatFormField, MatHint, MatLabel } from '@angular/material/form-field';
import { ErrorStateMatcher } from '@angular/material/core';
import { MatInput } from '@angular/material/input';
import { TranslatePipe } from '@ngx-translate/core';
import { startWith, switchMap } from 'rxjs';
import { parseDisplayDate } from './date-text';
import type { FieldErrorText } from './field';
import { formatDate } from './format';

let nextId = 0;

/**
 * A calendar date typed as `DD/MM/YYYY` whose model is the ISO text `YYYY-MM-DD` (components.md, "Form controls"). Empty is `''`; text that
 * is not a real date leaves the model `''` and puts the `date` error on the control. Dates are parsed by hand and never become a `Date`,
 * so no time zone can move them. The calendar popup of the catalogue is not built: accountants type dates.
 */
@Component({
  selector: 'bba-date-input',
  imports: [ReactiveFormsModule, MatFormField, MatLabel, MatInput, MatHint, MatError, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-form-field appearance="outline" subscriptSizing="dynamic">
      <mat-label>{{ label() }}</mat-label>
      <input
        matInput
        [id]="inputId"
        type="text"
        inputmode="numeric"
        autocomplete="off"
        placeholder="DD/MM/AAAA"
        [attr.name]="name()"
        [formControl]="text"
        [errorStateMatcher]="matcher"
        (input)="read()"
        (blur)="show()"
      />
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
export class DateInputComponent {
  readonly label = input.required<string>();
  /** ISO `YYYY-MM-DD`, or `''`. */
  readonly control = input.required<FormControl<string>>();
  readonly hint = input<string | null>(null);
  readonly name = input<string | null>(null);
  protected readonly inputId = `bba-date-${nextId++}`;
  protected readonly text = new FormControl('', { nonNullable: true });
  /** The input is bound to the text; the error belongs to the model, so the field shows the model's error once it was touched. */
  protected readonly matcher: ErrorStateMatcher = { isErrorState: () => this.control().invalid && this.control().touched };
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  private readonly events = toSignal(toObservable(this.control).pipe(switchMap((control) => control.events.pipe(startWith(null)))), {
    initialValue: null
  });

  protected readonly error = computed<FieldErrorText | null>(() => {
    this.events();
    const errors = this.control().errors;
    if (!errors) return null;
    const server = errors['server'] as FieldErrorText | undefined;
    if (server?.key) return server;
    return { key: `ui.validation.${Object.keys(errors)[0]}`, params: {} };
  });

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
