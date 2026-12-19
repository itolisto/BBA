import { ChangeDetectionStrategy, Component, input, viewChild } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatOption } from '@angular/material/core';
import { MatFormField, MatHint, MatLabel } from '@angular/material/form-field';
import { MatSelect } from '@angular/material/select';

let nextId = 0;

/** The class Angular Material puts on a select's panel while it fades out (100 ms) before the overlay detaches. */
const EXIT_CLASS = 'mat-select-panel-exit';

/**
 * Angular Material closes a select in two steps: `close()` adds `mat-select-panel-exit` (an opacity animation that ends at 0 and
 * keeps its end state) and the overlay detaches when the animation ends. Opening the select again inside those 100 ms cancels the
 * detach but leaves the class on the same panel, so the reopened panel is logically open and invisible, and its options vanish
 * from under the pointer (the user's second click on a parent picker right after choosing one). A panel that is open again must
 * not carry the exit class.
 */
export function clearExitAnimation(panel: HTMLElement | null | undefined): void {
  panel?.classList.remove(EXIT_CLASS);
}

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
      <mat-select [id]="selectId" [formControl]="control()" (openedChange)="onOpenedChange($event)">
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
  private readonly select = viewChild.required(MatSelect);

  protected onOpenedChange(opened: boolean): void {
    if (opened) clearExitAnimation(this.select().panel?.nativeElement);
  }
}
