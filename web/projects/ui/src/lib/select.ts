import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatOption } from '@angular/material/core';
import { MatFormField, MatHint, MatLabel } from '@angular/material/form-field';
import { MatSelect } from '@angular/material/select';

let nextId = 0;

/** One choice of a select. */
export interface SelectOption {
  readonly value: string;
  readonly label: string;
  /** Listed but not choosable; the field's hint says why (components.md, "Form controls"). */
  readonly disabled?: boolean;
}

/**
 * A choice among a few known values (components.md, "Form controls"): a state, a type, a document kind. Up to about a dozen options;
 * more, or values found by typing (accounts, partners), are a `bba-combobox`. `emptyLabel` adds a first option whose value is null
 * ("Todos"), for a filter.
 */
@Component({
  selector: 'bba-select',
  imports: [ReactiveFormsModule, MatFormField, MatLabel, MatHint, MatSelect, MatOption],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-form-field appearance="outline" subscriptSizing="dynamic">
      <mat-label>{{ label() }}</mat-label>
      <mat-select [id]="selectId" [formControl]="control()">
        @if (emptyLabel(); as empty) {
          <mat-option [value]="null">{{ empty }}</mat-option>
        }
        @for (option of options(); track option.value) {
          <mat-option [value]="option.value" [disabled]="option.disabled ?? false">{{ option.label }}</mat-option>
        }
      </mat-select>
      @if (hint()) {
        <mat-hint>{{ hint() }}</mat-hint>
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
export class SelectComponent {
  readonly label = input.required<string>();
  readonly control = input.required<FormControl<string | null>>();
  readonly options = input.required<readonly SelectOption[]>();
  readonly emptyLabel = input<string | null>(null);
  readonly hint = input<string | null>(null);
  protected readonly selectId = `bba-select-${nextId++}`;
}
