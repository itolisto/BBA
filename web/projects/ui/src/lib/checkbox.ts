import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { MatCheckbox } from '@angular/material/checkbox';

/**
 * Pick several (components.md, "Form controls"): one checkbox with its label. In a table row the row already names the thing, so
 * `labelHidden` keeps the label for screen readers only; the hit area is the control height. The state lives in the screen
 * (`checked` in, `checkedChange` out), so a selection that spans pages of a list is the screen's own set.
 */
@Component({
  selector: 'bba-checkbox',
  imports: [MatCheckbox],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-checkbox
      [checked]="checked()"
      [disabled]="disabled()"
      [aria-label]="labelHidden() ? label() : ''"
      (change)="changed($event.checked)"
    >
      @if (!labelHidden()) {
        {{ label() }}
      }
    </mat-checkbox>
  `,
  styles: `
    :host {
      display: inline-flex;
      align-items: center;
      min-height: var(--control-height);
    }
  `
})
export class CheckboxComponent {
  readonly label = input.required<string>();
  readonly checked = input(false);
  readonly disabled = input(false);
  /** The label is read by screen readers only (a row of a table names what the box picks). */
  readonly labelHidden = input(false);
  readonly checkedChange = output<boolean>();

  protected changed(value: boolean): void {
    this.checkedChange.emit(value);
  }
}
