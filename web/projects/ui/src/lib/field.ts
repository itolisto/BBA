import { ChangeDetectionStrategy, Component, ElementRef, afterNextRender, computed, inject, input } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatError, MatFormField, MatHint, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { TranslatePipe } from '@ngx-translate/core';
import { startWith, switchMap } from 'rxjs';

let nextId = 0;

/** The text of a field error: a translation key and its interpolation values. */
export interface FieldErrorText {
  readonly key: string;
  readonly params: Readonly<Record<string, unknown>>;
}

/**
 * A labelled text field (components.md, "Form controls"): the label is a real label, the required marker comes from the `required`
 * validator, the hint and the error line are in flow. The error line shows the translated validator key, or the key set as
 * `setErrors({ server: { key, params } })` for an API `fieldErrors[]` code, which clears when the value changes.
 */
@Component({
  selector: 'bba-field',
  imports: [ReactiveFormsModule, MatFormField, MatLabel, MatInput, MatHint, MatError, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-form-field appearance="outline" subscriptSizing="dynamic">
      <mat-label>{{ label() }}</mat-label>
      @if (multiline()) {
        <textarea
          matInput
          [id]="inputId"
          [formControl]="control()"
          [rows]="rows()"
          [attr.maxlength]="maxLength()"
          [attr.name]="name()"
        ></textarea>
      } @else {
        <input
          matInput
          [id]="inputId"
          [type]="type()"
          [formControl]="control()"
          [attr.autocomplete]="autocomplete()"
          [attr.inputmode]="inputMode()"
          [attr.name]="name()"
        />
      }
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
export class FieldComponent {
  readonly label = input.required<string>();
  readonly control = input.required<FormControl<string>>();
  readonly type = input<'text' | 'email' | 'password' | 'search'>('text');
  readonly autocomplete = input<string | null>(null);
  readonly inputMode = input<string | null>(null);
  readonly name = input<string | null>(null);
  /** A text area of [rows] lines (a reason, a motive); `maxLength` limits it in the browser as the API does. */
  readonly multiline = input(false);
  readonly rows = input(3);
  readonly maxLength = input<number | null>(null);
  readonly hint = input<string | null>(null);
  /** Focus the input when the field first renders (the first field of a screen whose only task is this form). */
  readonly autofocus = input(false);
  protected readonly inputId = `bba-field-${nextId++}`;

  private readonly events = toSignal(toObservable(this.control).pipe(switchMap((control) => control.events.pipe(startWith(null)))), {
    initialValue: null
  });

  /**
   * `server` carries an API field error as `{ key, params }` (set by the form from `fieldErrors[]`); any other error is a
   * validator's, translated by its name.
   */
  protected readonly error = computed<FieldErrorText | null>(() => {
    this.events();
    const errors = this.control().errors;
    if (!errors) return null;
    const server = errors['server'] as FieldErrorText | undefined;
    if (server?.key) return server;
    // A validator's own details are its params: `minlength` gives `requiredLength`.
    const [name, details] = Object.entries(errors)[0];
    return {
      key: `ui.validation.${name}`,
      params: typeof details === 'object' && details !== null ? (details as Record<string, unknown>) : {}
    };
  });

  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  constructor() {
    afterNextRender(() => {
      if (this.autofocus()) this.focus();
    });
  }

  focus(): void {
    this.host.nativeElement.querySelector<HTMLElement>('input, textarea')?.focus();
  }
}
