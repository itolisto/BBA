import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatRadioButton, MatRadioGroup } from '@angular/material/radio';
import { TranslatePipe } from '@ngx-translate/core';
import { startWith, switchMap } from 'rxjs';
import type { FieldErrorText } from './field';

let nextId = 0;

/** One choice of a radio group: its value, its label and an optional hint (the reason when it is `disabled`). */
export interface RadioOption {
  readonly value: string;
  readonly label: string;
  readonly hint?: string | null;
  readonly disabled?: boolean;
}

/**
 * Two to five exclusive choices, all in view (components.md, "Form controls"): a `fieldset` whose `legend` is the question, one
 * radio per option with its hint under it, one tab stop and the arrows to move (Material's radio group). The required marker comes
 * from the control's `required` validator; the error line is `bba-field`'s (a `server` key set from an API field error, else the
 * validator's name), shown once the control is touched.
 */
@Component({
  selector: 'bba-radio-group',
  imports: [ReactiveFormsModule, MatRadioGroup, MatRadioButton, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <fieldset [attr.aria-describedby]="error() ? errorId : null">
      <legend class="legend" [id]="legendId">
        {{ label() }}
        @if (required()) {
          <span aria-hidden="true">*</span>
        }
      </legend>
      <mat-radio-group class="options" [formControl]="control()" [attr.aria-labelledby]="legendId" [required]="required()">
        @for (option of options(); track option.value) {
          <div class="option">
            <mat-radio-button
              [value]="option.value"
              [disabled]="!!option.disabled"
              [attr.data-value]="option.value"
              [aria-describedby]="option.hint ? hintId + '-' + $index : ''"
              >{{ option.label }}</mat-radio-button
            >
            @if (option.hint) {
              <p class="hint text-caption text-secondary" [id]="hintId + '-' + $index">{{ option.hint }}</p>
            }
          </div>
        }
      </mat-radio-group>
      @if (error(); as shown) {
        <p class="error text-caption" role="alert" [id]="errorId">{{ shown.key | translate: shown.params }}</p>
      }
    </fieldset>
  `,
  styles: `
    :host {
      display: block;
    }
    fieldset {
      margin: 0;
      padding: 0;
      border: 0;
      min-width: 0;
    }
    .legend {
      padding: 0;
      margin-bottom: var(--space-1);
      font-size: var(--font-size-caption);
      color: var(--text-secondary);
    }
    .options {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .option {
      display: flex;
      flex-direction: column;
    }
    .hint {
      margin: 0 0 var(--space-1) var(--space-8);
    }
    .error {
      margin: var(--space-1) 0 0;
      color: var(--danger);
    }
  `
})
export class RadioGroupComponent {
  readonly label = input.required<string>();
  readonly control = input.required<FormControl<string | null>>();
  readonly options = input.required<readonly RadioOption[]>();
  protected readonly legendId = `bba-radio-legend-${nextId}`;
  protected readonly hintId = `bba-radio-hint-${nextId}`;
  protected readonly errorId = `bba-radio-error-${nextId++}`;

  private readonly events = toSignal(toObservable(this.control).pipe(switchMap((control) => control.events.pipe(startWith(null)))), {
    initialValue: null
  });

  protected readonly required = computed(() => {
    this.events();
    return this.control().hasValidator(Validators.required);
  });

  protected readonly error = computed<FieldErrorText | null>(() => {
    this.events();
    const control = this.control();
    if (!control.touched || !control.errors) return null;
    const server = control.errors['server'] as FieldErrorText | undefined;
    if (server?.key) return server;
    return { key: `ui.validation.${Object.keys(control.errors)[0]}`, params: {} };
  });
}
