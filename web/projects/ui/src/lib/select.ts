import { ChangeDetectionStrategy, Component, computed, input, viewChild } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatOption } from '@angular/material/core';
import { MatFormField, MatHint, MatLabel, MatSuffix } from '@angular/material/form-field';
import { hasRequiredValidator } from './field';
import { InfoTipComponent } from './info-tip';
import { MatSelect } from '@angular/material/select';

let nextId = 0;

/** The class Angular Material puts on a select's panel while it fades out (100 ms) before the overlay detaches. */
const EXIT_CLASS = 'mat-select-panel-exit';

/**
 * Angular Material closes a select in two steps: `close()` adds `mat-select-panel-exit` (a 100 ms opacity animation) and the overlay,
 * its transparent backdrop included, detaches when the animation ends. Two things go wrong inside those 100 ms, both on a second
 * click on the same select right after choosing (a parent picker, a filter changed twice):
 *
 * - the click lands on the fading panel's backdrop, which still covers the page, and does nothing (found by TC-COA-005-24);
 * - a click that does reach the trigger cancels the detach but leaves the exit class on the same panel, so the reopened panel is
 *   open and invisible.
 *
 * So a closed select's backdrop lets clicks through, and a panel that is open again does not carry the exit class.
 */
export function clearExitAnimation(panel: HTMLElement | null | undefined): void {
  panel?.classList.remove(EXIT_CLASS);
}

/** The transparent backdrop an overlay put beside or inside its host: the nearest ancestor of the panel that has one. */
export function backdropOf(panel: HTMLElement | null | undefined): HTMLElement | null {
  for (let node = panel?.parentElement ?? null; node && !node.classList.contains('cdk-overlay-container'); node = node.parentElement) {
    const inside = [...node.children].find((child) => child.classList.contains('cdk-overlay-backdrop'));
    const before = node.previousElementSibling;
    if (inside) return inside as HTMLElement;
    if (before?.classList.contains('cdk-overlay-backdrop')) return before as HTMLElement;
  }
  return null;
}

/** Lets clicks through the backdrop of a select that is closing, and restores it when the select opens again. */
export function passThroughBackdrop(panel: HTMLElement | null | undefined, open: boolean): void {
  const backdrop = backdropOf(panel);
  if (backdrop) backdrop.style.pointerEvents = open ? '' : 'none';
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
  imports: [ReactiveFormsModule, MatFormField, MatLabel, MatHint, MatSuffix, MatSelect, MatOption, InfoTipComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-form-field appearance="outline" subscriptSizing="dynamic">
      <mat-label
        >{{ label() }}
        @if (marked()) {
          <span class="required-mark" aria-hidden="true">*</span>
        }
      </mat-label>
      <mat-select [id]="selectId" [formControl]="control()" (openedChange)="onOpenedChange($event)">
        @if (emptyLabel(); as empty) {
          <mat-option [value]="null">{{ empty }}</mat-option>
        }
        @for (option of options(); track option.value) {
          <mat-option [value]="option.value" [disabled]="option.disabled ?? false">{{ option.label }}</mat-option>
        }
      </mat-select>
      @if (infoTip(); as tip) {
        <bba-info-tip matSuffix [text]="tip" [topic]="label()" />
      }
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
  /** Marks the field required (the asterisk) although its control has no `required` validator; one with it is marked by Material. */
  readonly required = input(false);
  protected readonly marked = computed(() => this.required() && !hasRequiredValidator(this.control()));
  readonly control = input.required<FormControl<string | null>>();
  readonly options = input.required<readonly SelectOption[]>();
  readonly emptyLabel = input<string | null>(null);
  readonly hint = input<string | null>(null);
  /** An ⓘ at the field's end explaining it: a translation key (components.md, "Help"). */
  readonly infoTip = input<string | null>(null);
  protected readonly selectId = `bba-select-${nextId++}`;
  private readonly select = viewChild.required(MatSelect);

  protected onOpenedChange(opened: boolean): void {
    const panel = this.select().panel?.nativeElement as HTMLElement | undefined;
    if (opened) clearExitAnimation(panel);
    passThroughBackdrop(panel, opened);
  }
}
