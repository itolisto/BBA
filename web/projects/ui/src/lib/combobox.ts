import {
  ChangeDetectionStrategy,
  Component,
  DoCheck,
  ElementRef,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  viewChild
} from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatAutocomplete, MatAutocompleteTrigger, type MatAutocompleteSelectedEvent } from '@angular/material/autocomplete';
import { MatOption } from '@angular/material/core';
import { MatError, MatFormField, MatHint, MatLabel, MatSuffix } from '@angular/material/form-field';
import { ErrorStateMatcher } from '@angular/material/core';
import { MatInput } from '@angular/material/input';
import { TranslatePipe } from '@ngx-translate/core';
import { startWith, switchMap } from 'rxjs';
import { type FieldErrorText, hasRequiredValidator } from './field';
import { InfoTipComponent } from './info-tip';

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

/** What Enter chooses when [ComboboxComponent.enterPicksCode] is on: the option whose code is the text, else the only match. */
export type EnterChoice = { readonly kind: 'pick'; readonly value: string } | { readonly kind: 'ambiguous' } | { readonly kind: 'none' };

/**
 * Enter in a box a barcode reader types into (the counter, 7d fix round P1): the option whose code equals the text, ignoring case and
 * surrounding spaces; else the only option the text matches; else ambiguous when several match, none when nothing does.
 */
export function enterChoiceOf(options: readonly ComboOption[], typed: string): EnterChoice {
  const text = typed.trim().toLowerCase();
  if (!text) return { kind: 'none' };
  const exact = options.find((option) => option.code?.toLowerCase() === text);
  if (exact) return { kind: 'pick', value: exact.value };
  const matches = filterOptions(options, typed);
  if (matches.length === 1) return { kind: 'pick', value: matches[0].value };
  return matches.length > 1 ? { kind: 'ambiguous' } : { kind: 'none' };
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
    MatSuffix,
    InfoTipComponent,
    MatAutocomplete,
    MatAutocompleteTrigger,
    MatOption,
    TranslatePipe
  ],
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
        role="combobox"
        autocomplete="off"
        [attr.name]="name()"
        [attr.aria-required]="marked() || null"
        [formControl]="text"
        [errorStateMatcher]="matcher"
        [matAutocomplete]="panel"
        [matAutocompleteDisabled]="!openOnFocus() && !armed()"
        (keydown)="arm($event)"
        (input)="typed()"
        (keydown.enter)="onEnterKey($event)"
        (blur)="left()"
      />
      <mat-autocomplete #panel="matAutocomplete" (optionSelected)="choose($event)" [autoActiveFirstOption]="!enterPicksCode()">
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
      @if (infoTip(); as tip) {
        <bba-info-tip matSuffix [text]="tip" [topic]="label()" />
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
    .code {
      margin-right: var(--space-2);
      color: var(--text-secondary);
    }
  `
})
export class ComboboxComponent implements DoCheck {
  readonly label = input.required<string>();
  /** Marks the field required (the asterisk); a control with the `required` validator is marked without it. */
  readonly required = input(false);
  protected readonly marked = computed(() => this.required() || hasRequiredValidator(this.control()));
  /** The id of the chosen option, or null. */
  readonly control = input.required<FormControl<string | null>>();
  readonly options = input<readonly ComboOption[]>([]);
  readonly hint = input<string | null>(null);
  readonly name = input<string | null>(null);
  /** An ⓘ at the field's end explaining it: a translation key (components.md, "Help"). */
  readonly infoTip = input<string | null>(null);
  /**
   * The list opens when the box takes the focus (the default, as Material's autocomplete does). A box that is focused as its dialog
   * opens, and whose list would hide the fields below, sets it false: the list then opens only once the person types or presses a
   * key (PAY-12).
   */
  readonly openOnFocus = input(true);
  /** [openOnFocus] is off and a key was pressed in the box: from here the list may open. */
  protected readonly armed = signal(false);
  /** The parent filters: the list is shown as given and `searchChange` reports what was typed. */
  readonly serverFilter = input(false);
  readonly searchChange = output<string>();
  /**
   * Enter chooses by code (a barcode reader types the code and Enter): the exact code, else the only match, else `enterAmbiguous`.
   * The first option is then not highlighted, so Enter never takes a mere first match; arrows and a click still choose.
   */
  readonly enterPicksCode = input(false);
  readonly enterAmbiguous = output<string>();
  /** The box lost the focus with no choice made (the counter falls back to the consumer final). */
  readonly leftEmpty = output<void>();
  private readonly trigger = viewChild(MatAutocompleteTrigger);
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
    // With [openOnFocus] off, the first text typed opens the list itself: the trigger's own input handler ran while it was still off.
    if (!this.openOnFocus() && this.text.value !== '') {
      this.armed.set(true);
      const trigger = this.trigger();
      if (trigger && !trigger.panelOpen) trigger.openPanel();
    }
    this.searchChange.emit(this.text.value);
    if (this.chosen !== null) {
      this.chosen = null;
      this.control().setValue(null);
    }
    this.control().markAsDirty();
  }

  /** A key other than Tab, Escape or Shift lets a box with [openOnFocus] off open its list (the next input event opens it). */
  protected arm(event: KeyboardEvent): void {
    if (event.key === 'Tab' || event.key === 'Escape' || event.key === 'Shift') return;
    this.armed.set(true);
  }

  protected left(): void {
    this.armed.set(false);
    this.control().markAsTouched();
    if (this.control().value === null) this.leftEmpty.emit();
  }

  /** [enterPicksCode]: Enter with no option highlighted chooses by [enterChoiceOf]. */
  protected onEnterKey(event: Event): void {
    if (!this.enterPicksCode() || this.trigger()?.activeOption || this.chosen !== null) return;
    event.preventDefault();
    const choice = enterChoiceOf(this.options(), this.text.value);
    if (choice.kind === 'pick') {
      this.pick(choice.value);
      this.trigger()?.closePanel();
    } else if (choice.kind === 'ambiguous') {
      this.enterAmbiguous.emit(this.text.value);
    }
  }

  protected choose(event: MatAutocompleteSelectedEvent): void {
    this.pick(event.option.value as string);
  }

  private pick(value: string): void {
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
