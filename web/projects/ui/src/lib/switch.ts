import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatSlideToggle } from '@angular/material/slide-toggle';
import { TranslatePipe } from '@ngx-translate/core';
import { startWith, switchMap } from 'rxjs';

let nextId = 0;

/**
 * A yes/no setting (components.md, "Form controls"): the switch with its state word right after its label, so the state is never colour only.
 * Disabled through its control; `hint` explains why when it is not obvious.
 */
@Component({
  selector: 'bba-switch',
  imports: [ReactiveFormsModule, MatSlideToggle, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="row">
      <mat-slide-toggle [formControl]="control()" [attr.aria-describedby]="hint() ? hintId : null" [hideIcon]="false">
        {{ label() }}
      </mat-slide-toggle>
      <span class="state text-secondary" aria-hidden="true">{{ (value() ? 'ui.switch.on' : 'ui.switch.off') | translate }}</span>
    </div>
    @if (hint()) {
      <p class="text-caption" [id]="hintId">{{ hint() }}</p>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    // The state word follows the label right away (UX audit, theme 11: it sat at the far end of a wide row, away from what it names).
    .row {
      display: flex;
      align-items: center;
      justify-content: flex-start;
      gap: var(--space-2);
      min-height: var(--control-height);
    }
    .state {
      min-width: var(--space-6);
    }
  `
})
export class SwitchComponent {
  readonly label = input.required<string>();
  readonly control = input.required<FormControl<boolean>>();
  readonly hint = input<string | null>(null);
  protected readonly hintId = `bba-switch-hint-${nextId++}`;
  protected readonly value = toSignal(
    toObservable(this.control).pipe(switchMap((control) => control.valueChanges.pipe(startWith(control.value)))),
    {
      initialValue: false
    }
  );
}
