import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DoCheck, ElementRef, computed, inject, input, signal } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatError, MatFormField, MatHint, MatLabel, MatPrefix } from '@angular/material/form-field';
import { ErrorStateMatcher } from '@angular/material/core';
import { MatInput } from '@angular/material/input';
import { TranslatePipe } from '@ngx-translate/core';
import { startWith, switchMap } from 'rxjs';
import type { FieldErrorText } from './field';
import { formatMoney } from './format';
import { parseMoney } from './money';

let nextId = 0;

/**
 * An amount in quetzales whose model is integer cents (components.md, "Form controls"): the text is read without any float step,
 * shown formatted es-GT when the field loses focus, right-aligned and tabular. An empty field is `null`; text that is not an amount
 * is `null` too and puts the `format` error on the control, so a form cannot submit it.
 */
@Component({
  selector: 'bba-money-input',
  imports: [ReactiveFormsModule, MatFormField, MatLabel, MatInput, MatHint, MatError, MatPrefix, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-form-field appearance="outline" subscriptSizing="dynamic">
      <mat-label>{{ label() }}</mat-label>
      <span matTextPrefix class="prefix">Q&nbsp;</span>
      <input
        matInput
        class="amount"
        [id]="inputId"
        type="text"
        inputmode="decimal"
        autocomplete="off"
        [attr.name]="name()"
        [attr.aria-label]="ariaLabel()"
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
    .amount {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .prefix {
      color: var(--text-secondary);
    }
  `
})
export class MoneyInputComponent implements DoCheck {
  readonly label = input.required<string>();
  /** Integer cents, or null when empty or not an amount. */
  readonly control = input.required<FormControl<number | null>>();
  readonly hint = input<string | null>(null);
  readonly name = input<string | null>(null);
  /** The input's accessible name when the visible label is short and repeated (an amount per table row): it names the row. */
  readonly ariaLabel = input<string | null>(null);
  /** A leading minus sign is read (an amount that may be below zero, such as a budget cell); off by default. */
  readonly allowNegative = input(false);
  protected readonly inputId = `bba-money-${nextId++}`;
  protected readonly text = new FormControl('', { nonNullable: true });
  /** The input is bound to the text; the error belongs to the model, so the field shows the model's error once it was touched. */
  protected readonly matcher: ErrorStateMatcher = { isErrorState: () => this.control().invalid && this.control().touched };
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly changes = inject(ChangeDetectorRef);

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
    // A value set from outside (a form reset, a loaded draft, a "Pagar saldo") shows in the field; the field is checked again so
    // its label floats above the new text instead of overlapping it (OnPush: nothing else would check it).
    toObservable(this.control)
      .pipe(switchMap((control) => control.valueChanges.pipe(startWith(control.value))))
      .subscribe((value) => {
        if (value === this.parsed()) return;
        this.text.setValue(value === null ? '' : formatMoney(value), { emitEvent: false });
        this.changes.markForCheck();
      });
  }

  private parsed(): number | null {
    const cents = parseMoney(this.text.value, this.allowNegative());
    return cents === undefined ? null : cents;
  }

  /** On every keystroke: the model follows the text. */
  protected read(): void {
    const control = this.control();
    const cents = parseMoney(this.text.value, this.allowNegative());
    control.setValue(typeof cents === 'number' ? cents : null);
    control.markAsDirty();
    if (cents === null) control.setErrors({ format: true });
  }

  /** On blur: a valid amount is shown formatted. */
  protected show(): void {
    this.control().markAsTouched();
    const cents = parseMoney(this.text.value, this.allowNegative());
    if (typeof cents === 'number') this.text.setValue(formatMoney(cents), { emitEvent: false });
  }

  focus(): void {
    this.host.nativeElement.querySelector('input')?.focus();
  }
}
