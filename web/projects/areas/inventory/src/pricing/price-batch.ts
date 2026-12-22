import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import type { BranchRef, LightRuleNode, PriceBatchPreviewLine, PriceBatchPreviewResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CheckboxComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  FiltersBarComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  SwitchComponent,
  TableComponent,
  ToastService,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_MARGIN_BP, REASON_MAX, formatPercent, isId, lightTone, parsePercent, percentText, reasonLength } from './pricing-rules';

type Preview =
  { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: PriceBatchPreviewResponse };

const BASE = 'BASE';
const ROUTE = '/inventario/precios';

/**
 * "Modificar precios" of "Fijación de precios" (V231's tab; T-PRICE stage 2, `sale_price.update` and `stock_cost.read`): pick a list
 * (the base or a branch), the products (a class, family or subfamily and a search), the method (typed prices, or one margin on a
 * cost source, BR-INV-040), "Ver propuesta" (UC-INV-041: each product's current and proposed price, cost, margin, light and
 * below-cost mark), then tick the lines, write the reason, confirm the lines below cost and "Publicar precios" (UC-INV-042, one
 * `Idempotency-Key` per intention). Typed prices are written in the grid and "Ver propuesta" computes them again. A published batch
 * opens its rows in "Historial de cambios" (`?vista=historial&lote=MP-…`).
 */
@Component({
  selector: 'bba-price-batch',
  imports: [
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    CheckboxComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FieldComponent,
    FiltersBarComponent,
    MoneyInputComponent,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    SwitchComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <p class="text-secondary note">{{ 'inventory.pricing.batch.note' | translate }}</p>
    <bba-filters-bar [active]="false">
      <bba-select
        class="select"
        data-testid="batch-list"
        [label]="'inventory.pricing.batch.list' | translate"
        [control]="list"
        [options]="listOptions()"
      />
      <bba-select
        class="select"
        data-testid="batch-node"
        [label]="'inventory.pricing.batch.node' | translate"
        [control]="node"
        [options]="nodeOptions()"
        [emptyLabel]="'inventory.pricing.batch.allNodes' | translate"
      />
      <bba-field
        class="select"
        data-testid="batch-search"
        [label]="'inventory.pricing.search' | translate"
        [control]="q"
        [maxLength]="50"
        name="q"
      />
      <bba-select
        class="select"
        data-testid="batch-method"
        [label]="'inventory.pricing.margin.method' | translate"
        [control]="method"
        [options]="methodOptions"
      />
      @if (method.value === 'MARGIN') {
        <bba-field
          class="narrow"
          data-testid="batch-margin"
          [label]="'inventory.pricing.margin.margin' | translate"
          [control]="margin"
          inputMode="decimal"
          [maxLength]="8"
          name="marginBp"
        />
        <bba-select
          class="select"
          data-testid="batch-cost-source"
          [label]="'inventory.pricing.margin.costSource' | translate"
          [control]="costSource"
          [options]="sourceOptions"
        />
      }
      <bba-button
        variant="filled"
        icon="fact_check"
        data-testid="batch-preview"
        [label]="'inventory.pricing.batch.preview' | translate"
        [loading]="preview().state === 'loading'"
        (clicked)="runPreview()"
      />
    </bba-filters-bar>
    @if (selectionError(); as failed) {
      <div class="form-error" role="alert" data-testid="batch-selection-error">
        <span>{{ failed.key | translate: failed.params }}</span>
      </div>
    }

    @switch (preview().state) {
      @case ('idle') {
        <bba-empty-state
          icon="sell"
          [title]="'inventory.pricing.batch.idleTitle' | translate"
          [body]="'inventory.pricing.batch.idleBody' | translate"
        />
      }
      @case ('loading') {
        <bba-spinner [label]="'inventory.pricing.batch.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(preview()).error" (retry)="runPreview()" />
      }
      @default {
        @if (answer(); as result) {
          @if (result.lines.length === 0) {
            <bba-empty-state
              icon="search_off"
              [title]="'inventory.pricing.batch.noLinesTitle' | translate"
              [body]="'inventory.pricing.batch.noLinesBody' | translate"
            />
          } @else {
            <p class="text-secondary note" data-testid="batch-summary">
              {{
                'inventory.pricing.batch.summary'
                  | translate: { lines: result.lineCount, picked: picked().length, below: pickedBelow(), problems: result.problemCount }
              }}
            </p>
            <bba-table data-testid="batch-lines" [label]="'inventory.pricing.batch.lines' | translate">
              <thead>
                <tr>
                  <th scope="col">
                    <bba-checkbox
                      [label]="'inventory.pricing.batch.pickAll' | translate"
                      [labelHidden]="true"
                      [checked]="allPicked()"
                      [indeterminate]="picked().length > 0 && !allPicked()"
                      (checkedChange)="pickAll($event)"
                    />
                  </th>
                  <th scope="col">{{ 'inventory.common.code' | translate }}</th>
                  <th scope="col">{{ 'inventory.common.product' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.batch.current' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.batch.proposed' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.common.averageCost' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.batch.gain' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.batch.margin' | translate }}</th>
                  <th scope="col">{{ 'inventory.pricing.margins.light' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (line of result.lines; track line.product.id) {
                  <tr [attr.data-code]="line.product.code">
                    <td>
                      <bba-checkbox
                        [label]="line.product.code + ' ' + line.product.name"
                        [labelHidden]="true"
                        [checked]="isPicked(line)"
                        [disabled]="!pickable(line)"
                        (checkedChange)="pick(line, $event)"
                      />
                    </td>
                    <td class="mono cell-nowrap">{{ line.product.code }}</td>
                    <th scope="row">
                      {{ line.product.name }}
                      @if (line.problem; as problem) {
                        <span class="sub">
                          <bba-status-tag tone="danger" [label]="'inventory.pricing.batch.problem.' + problem | translate" />
                        </span>
                      }
                      @if (line.belowCost) {
                        <span class="sub">
                          <bba-status-tag tone="warning" [label]="'inventory.pricing.history.belowCost' | translate" />
                        </span>
                      }
                    </th>
                    <td class="num cell-nowrap" data-testid="batch-current">{{ money(line.currentPrice) }}</td>
                    <td class="num cell-nowrap" data-testid="batch-proposed">
                      @if (result.method === 'TYPED' && !line.problem) {
                        <bba-money-input
                          class="price"
                          [label]="'inventory.pricing.batch.proposed' | translate"
                          [ariaLabel]="('inventory.pricing.batch.proposed' | translate) + ' ' + line.product.code"
                          [control]="priceControl(line)"
                        />
                      } @else {
                        {{ money(line.proposedPrice) }}
                      }
                    </td>
                    <td class="num cell-nowrap">{{ money(line.averageCost) }}</td>
                    <td class="num cell-nowrap">{{ money(line.gain) }}</td>
                    <td class="num cell-nowrap" data-testid="batch-margin-value">{{ percent(line.marginBp) }}</td>
                    <td>
                      @if (line.light; as light) {
                        <bba-status-tag [tone]="tone(light)" [label]="'inventory.pricing.light.' + light | translate" />
                      } @else {
                        —
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>

            <div class="publish form-stack">
              @if (pickedBelow() > 0) {
                <bba-banner tone="warning" data-testid="batch-below-banner">
                  {{ 'inventory.pricing.batch.belowBanner' | translate: { count: pickedBelow() } }}
                </bba-banner>
                <bba-switch data-testid="batch-confirm" [label]="'inventory.pricing.batch.confirm' | translate" [control]="confirm" />
              }
              <bba-field
                data-testid="batch-reason"
                [label]="'inventory.pricing.dialog.reason' | translate"
                [control]="reason"
                [maxLength]="reasonMax"
                name="reason"
              />
              @if (edited()) {
                <p class="text-secondary note" data-testid="batch-edited">{{ 'inventory.pricing.batch.edited' | translate }}</p>
              }
              @if (failure(); as failed) {
                <div class="form-error" role="alert" data-testid="batch-failure">
                  <span>{{ failed.key | translate: failed.params }}</span>
                </div>
              }
              <div class="actions">
                <bba-button
                  variant="filled"
                  icon="task_alt"
                  data-testid="batch-publish"
                  [label]="'inventory.pricing.batch.publish' | translate: { count: picked().length }"
                  [disabled]="edited() || picked().length === 0 || (pickedBelow() > 0 && !confirmed())"
                  [loading]="publishing()"
                  (clicked)="publish()"
                />
              </div>
            </div>
          }
        }
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .note {
      margin: 0;
    }
    // Wide enough for the longest option ("Precio base (todas las sucursales)", "Calcular con un margen sobre el costo"): the values
    // were cut off at 12 rem (INVENTORY-10). They share the row and wrap to the next one when it is full.
    .select {
      flex: 1 1 20rem;
      min-width: 16rem;
      max-width: 28rem;
    }
    .narrow {
      max-width: 10rem;
    }
    .price {
      display: block;
      min-width: 9rem;
    }
    .sub {
      display: block;
    }
    .actions {
      display: flex;
      justify-content: flex-end;
    }
  `
})
export class PriceBatch implements OnInit {
  readonly branches = input<readonly BranchRef[]>([]);
  /** Opened from "Márgenes por familia" (UC-REP-020): the family, the margin in basis points and the list, previewed at once. */
  readonly nodo = input<string | undefined>();
  readonly margen = input<string | undefined>();
  readonly lista = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);

  protected readonly reasonMax = REASON_MAX;
  protected readonly list = new FormControl<string | null>(BASE);
  protected readonly node = new FormControl<string | null>(null);
  protected readonly q = new FormControl('', { nonNullable: true });
  protected readonly method = new FormControl<string | null>('MARGIN');
  protected readonly margin = new FormControl('', { nonNullable: true });
  protected readonly costSource = new FormControl<string | null>('AVERAGE');
  protected readonly reason = new FormControl('', { nonNullable: true, validators: [Validators.required, reasonLength] });
  protected readonly confirm = new FormControl(false, { nonNullable: true });

  protected readonly preview = signal<Preview>({ state: 'idle' });
  protected readonly nodes = signal<readonly LightRuleNode[]>([]);
  protected readonly picks = signal<ReadonlySet<string>>(new Set());
  protected readonly confirmed = signal(false);
  protected readonly edited = signal(false);
  protected readonly publishing = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly selectionError = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private readonly prices = new Map<string, FormControl<number | null>>();
  private readonly key = new IdempotencyKey();

  protected readonly methodOptions: SelectOption[] = [
    { value: 'MARGIN', label: this.t('inventory.pricing.margin.MARGIN') },
    { value: 'TYPED', label: this.t('inventory.pricing.margin.TYPED') }
  ];
  protected readonly sourceOptions: SelectOption[] = [
    { value: 'AVERAGE', label: this.t('inventory.pricing.margin.AVERAGE') },
    { value: 'LAST_PURCHASE', label: this.t('inventory.pricing.margin.LAST_PURCHASE') }
  ];
  protected readonly listOptions = computed<SelectOption[]>(() => [
    { value: BASE, label: this.t('inventory.pricing.batch.base') },
    ...this.branches()
      .filter((branch) => branch.active)
      .map((branch) => ({ value: branch.id, label: `${branch.code} ${branch.name}` }))
  ]);
  protected readonly nodeOptions = computed<SelectOption[]>(() =>
    this.nodes().map((node) => ({ value: node.id, label: `${node.path} ${node.name}` }))
  );
  protected readonly answer = computed(() => {
    const preview = this.preview();
    return preview.state === 'ready' ? preview.answer : null;
  });
  protected readonly picked = computed(() => (this.answer()?.lines ?? []).filter((line) => this.picks().has(line.product.id)));
  protected readonly pickedBelow = computed(() => this.picked().filter((line) => line.belowCost).length);
  protected readonly allPicked = computed(() => {
    const lines = (this.answer()?.lines ?? []).filter((line) => this.pickable(line));
    return lines.length > 0 && lines.every((line) => this.picks().has(line.product.id));
  });

  ngOnInit(): void {
    this.confirm.valueChanges.subscribe((value) => this.confirmed.set(value));
    void this.loadNodes();
    const margin = Number(this.margen());
    if (isId(this.nodo()) && Number.isInteger(margin) && margin >= 0 && margin <= MAX_MARGIN_BP) {
      this.node.setValue(this.nodo()!);
      this.method.setValue('MARGIN');
      this.margin.setValue(percentText(margin));
      if (isId(this.lista())) this.list.setValue(this.lista()!);
      void this.runPreview();
    }
  }

  /** A line may be published when it has a proposal that changes its price (BR-INV-025: an unchanged price writes nothing). */
  protected pickable(line: PriceBatchPreviewLine): boolean {
    return !line.problem && !!line.proposedPrice && line.proposedPrice !== line.currentPrice;
  }

  protected isPicked(line: PriceBatchPreviewLine): boolean {
    return this.picks().has(line.product.id);
  }

  protected pick(line: PriceBatchPreviewLine, on: boolean): void {
    const next = new Set(this.picks());
    if (on) next.add(line.product.id);
    else next.delete(line.product.id);
    this.picks.set(next);
  }

  protected pickAll(on: boolean): void {
    const lines = (this.answer()?.lines ?? []).filter((line) => this.pickable(line));
    this.picks.set(new Set(on ? lines.map((line) => line.product.id) : []));
  }

  protected priceControl(line: PriceBatchPreviewLine): FormControl<number | null> {
    let control = this.prices.get(line.product.id);
    if (!control) {
      control = new FormControl<number | null>(line.proposedPrice ?? null);
      // A typed price changed after the preview needs "Ver propuesta" again: the publish sends what the preview checked.
      control.valueChanges.subscribe(() => this.edited.set(true));
      this.prices.set(line.product.id, control);
    }
    return control;
  }

  /** UC-INV-041: the selection and the method; typed prices from the grid. */
  protected async runPreview(): Promise<void> {
    if (this.preview().state === 'loading') return;
    this.selectionError.set(null);
    const marginBp = this.method.value === 'MARGIN' ? parsePercent(this.margin.value) : null;
    if (this.method.value === 'MARGIN' && (marginBp === null || marginBp > MAX_MARGIN_BP)) {
      this.selectionError.set({ key: 'inventory.pricing.margin.invalid', params: {} });
      return;
    }
    const q = this.q.value.trim() || null;
    if (!this.node.value && !q) {
      this.selectionError.set({ key: 'inventory.pricing.batch.pickSomething', params: {} });
      return;
    }
    const typed = [...this.prices.entries()]
      .filter(([, control]) => control.value !== null && control.value > 0)
      .map(([productId, control]) => ({ productId, unitPrice: control.value! }));
    this.preview.set({ state: 'loading' });
    this.failure.set(null);
    try {
      const answer = await firstValueFrom(
        this.api.previewPriceBatch({
          branchId: this.list.value === BASE ? null : this.list.value,
          method: this.method.value === 'MARGIN' ? 'MARGIN' : 'TYPED',
          ...(this.method.value === 'MARGIN'
            ? { marginBp, costSource: this.costSource.value === 'LAST_PURCHASE' ? 'LAST_PURCHASE' : 'AVERAGE' }
            : { prices: typed }),
          nodeId: this.node.value,
          q
        })
      );
      for (const line of answer.lines) this.priceControl(line).setValue(line.proposedPrice ?? null, { emitEvent: false });
      this.preview.set({ state: 'ready', answer });
      this.edited.set(false);
      this.picks.set(new Set(answer.lines.filter((line) => this.pickable(line)).map((line) => line.product.id)));
      this.confirm.setValue(false);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VALIDATION_FAILED' && failure.fieldErrors.some((field) => field.code === 'TOO_LONG')) {
        this.preview.set({ state: 'idle' });
        this.selectionError.set({ key: 'inventory.pricing.batch.tooMany', params: { max: 500 } });
      } else {
        this.preview.set({ state: 'error', error: failure });
      }
    }
  }

  /** UC-INV-042: the ticked lines with their versions; one reason; one confirmation below cost. */
  protected async publish(): Promise<void> {
    if (this.publishing()) return;
    const answer = this.answer();
    this.reason.markAsTouched();
    if (!answer || this.edited() || this.reason.invalid || this.picked().length === 0) return;
    this.publishing.set(true);
    this.failure.set(null);
    const margin = answer.method === 'MARGIN';
    try {
      const batch = await firstValueFrom(
        this.api.publishPriceBatch(
          { header: { 'Idempotency-Key': this.key.current() } },
          {
            branchId: answer.branch?.id ?? null,
            reason: this.reason.value.trim(),
            confirmBelowCost: this.confirm.value,
            lines: this.picked().map((line) =>
              margin
                ? {
                    productId: line.product.id,
                    version: line.version,
                    method: 'MARGIN' as const,
                    marginBp: answer.marginBp!,
                    costSource: answer.costSource!
                  }
                : { productId: line.product.id, version: line.version, unitPrice: line.proposedPrice! }
            )
          }
        )
      );
      this.key.renew();
      this.toast.success('inventory.pricing.batch.published', { number: batch.number, count: batch.lineCount });
      await this.router.navigate([ROUTE], { queryParams: { vista: 'historial', lote: batch.number } });
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'INV_PRICE_BATCH_LINE_REFUSED') {
        const line = this.picked()[Number(failure.params['line'])];
        this.failure.set({
          key: 'inventory.pricing.batch.lineRefused',
          params: { code: line?.product.code ?? '', reason: this.t(errorKey(String(failure.params['reason']))) }
        });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          if (field.field === 'reason') this.reason.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        }
        if (!failure.fieldErrors.some((field) => field.field === 'reason')) {
          this.failure.set({ key: errorKey(failure.code), params: failure.params });
        }
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      // The key stays on every failure and edit: a refusal stored nothing, and a retry after a lost answer must reach the same answer.
    } finally {
      this.publishing.set(false);
    }
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected percent(bp: number | null | undefined): string {
    return formatPercent(bp);
  }

  protected tone(light: string): 'danger' | 'warning' | 'success' | 'neutral' {
    return lightTone(light);
  }

  private async loadNodes(): Promise<void> {
    try {
      const rules = await firstValueFrom(this.api.listMarginLightRules());
      this.nodes.set(rules.nodes.filter((row) => row.node.active).map((row) => row.node));
    } catch {
      this.nodes.set([]);
    }
  }

  private t(key: string): string {
    return this.translate.instant(key) as string;
  }
}
