import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, input } from '@angular/core';
import { takeUntilDestroyed, toObservable, toSignal } from '@angular/core/rxjs-interop';
import { AbstractControl, FormControl, ValidationErrors, Validators } from '@angular/forms';
import { BannerComponent, FieldComponent, RadioGroupComponent, type RadioOption } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { startWith, switchMap } from 'rxjs';
import {
  GOODS_OUTCOMES,
  GOODS_REFERENCE_MAX,
  GOODS_REFERENCE_MIN,
  GOODS_WITH_CUSTOMER,
  type GoodsOutcome,
  type NoteGoods,
  goodsReferenceProblem
} from './sale-note-rules';

// V344 N-103 (BR-SAL-039): what happened to the goods that come back, asked by a credit note (UC-SAL-036 E11) and by a sale's void
// (UC-SAL-004 E23). One question, its controls and one reading of the answers, for both screens.

/** The receipt number's length, as the server counts it; whether it is required is the caller's rule. */
function goodsReferenceShape(control: AbstractControl<string>): ValidationErrors | null {
  const problem = goodsReferenceProblem(control.value ?? '');
  if (!problem) return null;
  return { [problem]: { requiredLength: problem === 'minlength' ? GOODS_REFERENCE_MIN : GOODS_REFERENCE_MAX } };
}

export interface GoodsControls {
  readonly outcome: FormControl<string | null>;
  readonly reference: FormControl<string>;
}

/** The two controls of the question, nothing answered. */
export function goodsControls(destroy: DestroyRef): GoodsControls {
  const outcome = new FormControl<string | null>(null, Validators.required);
  const reference = new FormControl('', { nonNullable: true, validators: goodsReferenceShape });
  // Another outcome changes whether the receipt is required: what was said of it no longer holds.
  outcome.valueChanges.pipe(takeUntilDestroyed(destroy)).subscribe(() => reference.updateValueAndValidity());
  return { outcome, reference };
}

/**
 * The answers as they are sent, the receipt trimmed; null when they are incomplete or units are still with the customer, the faults
 * marked on their controls.
 */
export function readGoods({ outcome, reference }: GoodsControls, referenceRequired: boolean): NoteGoods | null {
  for (const control of [outcome, reference]) {
    control.updateValueAndValidity();
    control.markAsTouched();
  }
  const text = reference.value.trim();
  if (text === '' && referenceRequired) reference.setErrors({ required: true });
  if (outcome.invalid || reference.invalid || outcome.value === GOODS_WITH_CUSTOMER) return null;
  return { outcome: outcome.value as GoodsOutcome, reference: text };
}

/**
 * "¿Qué pasó con la mercadería?": the three choices and the receipt's number; "Quedan unidades con el cliente" is never sent, and in
 * the number's place [advice] says what to do instead. The caller disables its own action and says why.
 */
@Component({
  selector: 'bba-goods-question',
  imports: [BannerComponent, FieldComponent, RadioGroupComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-radio-group
      data-testid="goods-outcome"
      [label]="'sales.noteForm.goods.question' | translate"
      [control]="controls().outcome"
      [options]="options"
    />
    @if (withCustomer()) {
      <bba-banner tone="warning" data-testid="goods-with-customer">{{ advice() | translate }}</bba-banner>
    } @else {
      <bba-field
        class="reference"
        data-testid="goods-reference"
        [label]="'sales.noteForm.goods.reference' | translate"
        [control]="controls().reference"
        [required]="referenceRequired()"
        [infoTip]="tip()"
        name="goodsReference"
      />
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      min-width: 0;
    }
    .reference {
      max-width: 26rem;
    }
  `
})
export class GoodsQuestionComponent {
  readonly controls = input.required<GoodsControls>();
  readonly referenceRequired = input.required<boolean>();
  /** Translation keys: the receipt field's tip, and what to do while the customer still has units. */
  readonly tip = input.required<string>();
  readonly advice = input.required<string>();
  private readonly translate = inject(TranslateService);
  protected readonly options: RadioOption[] = [
    ...GOODS_OUTCOMES.map((value) => ({ value, label: this.translate.instant(`sales.goodsOutcome.${value}`) as string })),
    { value: GOODS_WITH_CUSTOMER, label: this.translate.instant('sales.noteForm.goods.withCustomer') as string }
  ];
  private readonly choice = toSignal(
    toObservable(this.controls).pipe(switchMap(({ outcome }) => outcome.valueChanges.pipe(startWith(outcome.value))))
  );
  protected readonly withCustomer = computed(() => this.choice() === GOODS_WITH_CUSTOMER);
}
