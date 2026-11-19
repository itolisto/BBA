import { ChangeDetectionStrategy, Component, ElementRef, computed, effect, inject, input, output, signal } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatAutocomplete, MatAutocompleteTrigger, type MatAutocompleteSelectedEvent } from '@angular/material/autocomplete';
import { MatOption } from '@angular/material/core';
import { MatError, MatFormField, MatHint, MatLabel } from '@angular/material/form-field';
import { ErrorStateMatcher } from '@angular/material/core';
import { MatInput } from '@angular/material/input';
import { TranslatePipe } from '@ngx-translate/core';
import { startWith, switchMap } from 'rxjs';
import type { FieldErrorText } from './field';

let nextId = 0;

/** One choice: its id (the model), the name, and an optional code shown first in monospace (an account code, a NIT). */
export interface ComboOption {
  readonly value: string;
  readonly label: string;
  readonly code?: string;
}

const MAX_SHOWN = 50;

const textOf = (option: ComboOption): string => (option.code ? `${option.code} ${option.label}` : option.label);

/** Options whose code or name contains every word typed, ignoring case and accents. The default filter of [ComboboxComponent]. */
export function filterOptions(options: readonly ComboOption[], typed: string): ComboOption[] {
  const fold = (text: string): string => text.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
  const words = fold(typed).split(/\s+/).filter(Boolean);
  return options.filter((option) => words.every((word) => fold(textOf(option)).includes(word)));
}

/**
 * A type-ahead choice (components.md, "Form controls") for accounts, partners and the like: the model is the chosen option's `value`
 * (null until one is chosen), the list shows code and name, arrow keys and Enter choose. It filters [options] itself; a list too big
 * to load (suppliers by NIT) sets `serverFilter` and answers `searchChange` with new options instead.
 */
@Component({
  selector: 'bba-combobox',
  imports: [
    ReactiveFormsModule,
    MatFormField,
    MatLabel,
    MatInput,
    MatHint,
    MatError,
    MatAutocomplete,
    MatAutocompleteTrigger,
    MatOption,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-form-field appearance="outline" subscriptSizing="dynamic">
      <mat-label>{{ label() }}</mat-label>
      <input
        matInput
        [id]="inputId"
        type="text"
        role="combobox"
        autocomplete="off"
        [attr.name]="name()"
        [formControl]="text"
        [errorStateMatcher]="matcher"
        [matAutocomplete]="panel"
        (input)="typed()"
        (blur)="control().markAsTouched()"
      />
      <mat-autocomplete #panel="matAutocomplete" (optionSelected)="choose($event)" [autoActiveFirstOption]="true">
        @for (option of shown(); track option.value) {
          <mat-option [value]="option.value">
            @if (option.code) {
              <span class="code mono">{{ option.code }}</span>
            }
            <span>{{ option.label }}</span>
          </mat-option>
        } @empty {
          <mat-option disabled>{{ 'ui.combobox.noResults' | translate }}</mat-option>
        }
      </mat-autocomplete>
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
    .code {
      margin-right: var(--space-2);
      color: var(--text-secondary);
    }
  `
})
export class ComboboxComponent {
  readonly label = input.required<string>();
  /** The id of the chosen option, or null. */
  readonly control = input.required<FormControl<string | null>>();
  readonly options = input<readonly ComboOption[]>([]);
  readonly hint = input<string | null>(null);
  readonly name = input<string | null>(null);
  /** The parent filters: the list is shown as given and `searchChange` reports what was typed. */
  readonly serverFilter = input(false);
  readonly searchChange = output<string>();
  protected readonly inputId = `bba-combobox-${nextId++}`;
  protected readonly text = new FormControl('', { nonNullable: true });
  /** The input is bound to the text; the error belongs to the model, so the field shows the model's error once it was touched. */
  protected readonly matcher: ErrorStateMatcher = { isErrorState: () => this.control().invalid && this.control().touched };
  private readonly query = signal('');
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  protected readonly shown = computed(() => {
    const all = this.serverFilter() ? this.options() : filterOptions(this.options(), this.query());
    return all.slice(0, MAX_SHOWN);
  });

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
    // A value set from outside (a reset, a loaded draft) shows its text; a cleared one empties the box.
    toObservable(this.control)
      .pipe(switchMap((control) => control.valueChanges.pipe(startWith(control.value))))
      .subscribe((value) => {
        if (value === null) {
          if (this.text.value !== '' && this.chosen === null) return;
          this.chosen = null;
          this.text.setValue('', { emitEvent: false });
          this.query.set('');
        } else if (value !== this.chosen) {
          const option = this.options().find((candidate) => candidate.value === value);
          this.chosen = value;
          this.text.setValue(option ? textOf(option) : '', { emitEvent: false });
        }
      });
  }

  private chosen: string | null = null;

  /**
   * Options that arrive after the value (a chart still loading when the URL already names the account) give the value its text.
   * Also covers a value set without an event.
   */
  private readonly lateOptions = effect(() => {
    const options = this.options();
    const value = this.control().value;
    if (value === null || (this.chosen === value && this.text.value !== '')) return;
    const option = options.find((candidate) => candidate.value === value);
    if (!option) return;
    this.chosen = value;
    this.text.setValue(textOf(option), { emitEvent: false });
  });

  /** Typing again after a choice drops the choice: the model is null until another one is picked. */
  protected typed(): void {
    this.query.set(this.text.value);
    this.searchChange.emit(this.text.value);
    if (this.chosen !== null) {
      this.chosen = null;
      this.control().setValue(null);
    }
    this.control().markAsDirty();
  }

  protected choose(event: MatAutocompleteSelectedEvent): void {
    const value = event.option.value as string;
    const option = this.options().find((candidate) => candidate.value === value);
    this.chosen = value;
    this.text.setValue(option ? textOf(option) : '', { emitEvent: false });
    this.query.set('');
    this.control().setValue(value);
    this.control().markAsDirty();
  }

  focus(): void {
    this.host.nativeElement.querySelector('input')?.focus();
  }
}
