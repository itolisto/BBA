import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { InvoiceLineView, SupplierInvoiceResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, IdempotencyKey, OriginNav, type PageOrigin, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  CheckboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  SpinnerComponent,
  ToastService,
  formatDate,
  formatMoney,
  quantityText,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { carryOrigin } from '../origin-carry';
import { firstValueFrom } from 'rxjs';
import {
  CREDIT_NOTE_DTE_AUTHORIZATION_LENGTH,
  CREDIT_NOTE_DTE_NUMBER_LENGTH,
  CREDIT_NOTE_DTE_SERIES_LENGTH,
  CREDIT_NOTE_REASON_LENGTH,
  type DraftNoteLine,
  MAX_CREDIT_NOTE_AMOUNT,
  creditNoteBody,
  creditableKind,
  noteLinesReady
} from './credit-note-rules';

type Load =
  { state: 'loading' } | { state: 'missing' } | { state: 'error'; error: ApiError } | { state: 'ready'; invoice: SupplierInvoiceResponse };

interface Row {
  readonly line: InvoiceLineView;
  readonly kind: 'DEVOLUCION' | 'IMPORTE';
  readonly group: FormGroup<{
    included: FormControl<boolean>;
    quantityText: FormControl<string>;
    amount: FormControl<number | null>;
  }>;
}

/**
 * "Registrar nota de crédito" (UC-PAY-050, `/compras/notas-de-credito/nueva?factura=<id>`, from a posted invoice's page): the lines
 * of the invoice a note can cite (goods returned in a quantity, an expense lowered by an amount with IVA included), the note's DTE
 * (series, number, authorisation) and date, and its reason. The API checks each line against what the invoice still holds
 * (`PAY_RETURN_ABOVE_LINE`), the stock (`INV_INSUFFICIENT_STOCK`, `INV_RETURN_STOCK_VALUE`) and the period.
 */
@Component({
  selector: 'bba-credit-note-form-page',
  imports: [
    RouterLink,
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    BannerComponent,
    CheckboxComponent,
    DateInputComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FieldComponent,
    MoneyInputComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [back]="backLink()"
      [title]="'purchasing.creditNoteForm.title' | translate"
      [subtitle]="'purchasing.creditNoteForm.subtitle' | translate"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.creditNoteForm.loading' | translate" />
      }
      @case ('missing') {
        <bba-empty-state
          icon="undo"
          [title]="'purchasing.creditNoteForm.missingTitle' | translate"
          [body]="'purchasing.creditNoteForm.missingBody' | translate"
        >
          <a
            class="link"
            data-testid="missing-link"
            [routerLink]="['/compras/facturas']"
            [queryParams]="{ estado: 'CONTABILIZADA' }"
            [state]="origin.from()"
            >{{ 'purchasing.missing.toInvoices' | translate }}</a
          >
        </bba-empty-state>
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="start()" />
      }
      @default {
        @if (invoice(); as i) {
          @if (i.status !== 'CONTABILIZADA') {
            <bba-banner tone="warning" data-testid="invoice-not-posted">{{ 'purchasing.creditNoteForm.notPosted' | translate }}</bba-banner>
          }
          <form class="form-stack" [formGroup]="form" (ngSubmit)="save()" novalidate>
            <bba-card [heading]="'purchasing.creditNoteForm.invoice' | translate">
              <dl class="facts" data-testid="invoice-facts">
                <div>
                  <dt class="text-caption">{{ 'purchasing.creditNote.supplier' | translate }}</dt>
                  <dd>{{ i.supplier.code }} {{ i.supplier.legalName }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.creditNote.invoice' | translate }}</dt>
                  <dd class="mono">{{ i.number }} · {{ date(i.invoiceDate) }}</dd>
                </div>
              </dl>
            </bba-card>

            <bba-card [heading]="'purchasing.creditNoteForm.lines' | translate">
              @if (rows().length === 0) {
                <p class="text-secondary" data-testid="no-lines">{{ 'purchasing.creditNoteForm.noLines' | translate }}</p>
              }
              <ul class="lines">
                @for (row of rows(); track row.line.lineNo) {
                  <li [attr.data-line]="row.line.lineNo" [formGroup]="row.group">
                    <bba-checkbox
                      data-testid="credit-line-pick"
                      [label]="
                        'purchasing.creditNoteForm.pick'
                          | translate: { no: row.line.lineNo, description: row.line.description ?? '', kind: kindLabel(row.kind) }
                      "
                      [checked]="row.group.controls.included.value"
                      (checkedChange)="include(row, $event)"
                    />
                    <span class="held text-secondary">{{ held(row) }}</span>
                    @if (row.group.controls.included.value) {
                      @if (row.kind === 'DEVOLUCION') {
                        <bba-field
                          class="typed"
                          data-testid="credit-line-quantity"
                          [label]="'purchasing.creditNoteForm.quantity' | translate"
                          [control]="row.group.controls.quantityText"
                          name="quantity"
                        />
                      } @else {
                        <bba-money-input
                          class="typed"
                          data-testid="credit-line-amount"
                          [label]="'purchasing.creditNoteForm.amount' | translate"
                          [control]="row.group.controls.amount"
                          name="amount"
                        />
                      }
                    }
                  </li>
                }
              </ul>
            </bba-card>

            <bba-card [heading]="'purchasing.creditNoteForm.document' | translate">
              <div class="fields">
                <div class="trio">
                  <bba-field
                    data-testid="credit-note-series"
                    [label]="'purchasing.creditNote.dteSeries' | translate"
                    [control]="form.controls.dteSeries"
                    [maxLength]="seriesLength"
                    name="dteSeries"
                  />
                  <bba-field
                    data-testid="credit-note-number"
                    [label]="'purchasing.creditNote.dteNumber' | translate"
                    [control]="form.controls.dteNumber"
                    [maxLength]="numberLength"
                    name="dteNumber"
                  />
                  <bba-date-input
                    data-testid="credit-note-date"
                    [label]="'purchasing.creditNote.date' | translate"
                    [control]="form.controls.noteDate"
                    [min]="i.invoiceDate"
                    [max]="today"
                    name="noteDate"
                  />
                </div>
                <bba-field
                  data-testid="credit-note-authorization"
                  [label]="'purchasing.creditNote.authorization' | translate"
                  [control]="form.controls.dteAuthorization"
                  [maxLength]="authorizationLength"
                  name="dteAuthorization"
                />
                <bba-field
                  data-testid="credit-note-reason"
                  [label]="'purchasing.creditNote.reason' | translate"
                  [control]="form.controls.reason"
                  [maxLength]="reasonLength"
                  name="reason"
                />
              </div>
            </bba-card>

            @if (failure(); as failure) {
              <bba-banner tone="danger" data-testid="credit-note-error">{{ failure.key | translate: failure.params }}</bba-banner>
            }
            <div class="row-actions">
              <bba-button
                variant="text"
                [label]="'purchasing.creditNoteForm.cancel' | translate"
                [disabled]="saving()"
                (clicked)="back()"
              />
              <bba-button
                type="submit"
                variant="filled"
                icon="send"
                data-testid="credit-note-save"
                [label]="'purchasing.creditNoteForm.save' | translate"
                [loading]="saving()"
                [disabled]="i.status !== 'CONTABILIZADA'"
              />
            </div>
          </form>
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .form-stack,
    .fields {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(14rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
    }
    .lines {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .lines li {
      display: grid;
      grid-template-columns: 1fr auto minmax(10rem, 14rem);
      align-items: start;
      gap: var(--space-3);
      @include bp.down(sm) {
        grid-template-columns: 1fr;
      }
    }
    .held {
      font-variant-numeric: tabular-nums;
    }
    .trio {
      display: grid;
      gap: var(--space-3);
      grid-template-columns: repeat(3, minmax(0, 1fr));
      @include bp.down(sm) {
        grid-template-columns: 1fr;
      }
    }
    .row-actions {
      display: flex;
      flex-wrap: wrap;
      justify-content: flex-end;
      gap: var(--space-2);
    }
  `
})
export class CreditNoteFormPage implements OnInit {
  readonly factura = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/notas-de-credito',
    label: this.translate.instant('purchasing.creditNotes.title') as string
  });
  /** The link back: where the form was opened from; on a direct link, the record it belongs to, else the list (UX-2). */
  protected readonly backLink = computed<PageOrigin>(() => {
    const id = this.factura();
    return this.backTo.fromOrigin || !id
      ? this.backTo
      : { url: '/compras/facturas/' + id, label: this.translate.instant('purchasing.origin.invoice') as string };
  });
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly key = new IdempotencyKey();

  protected readonly today = todayInGuatemala();
  protected readonly seriesLength = CREDIT_NOTE_DTE_SERIES_LENGTH;
  protected readonly numberLength = CREDIT_NOTE_DTE_NUMBER_LENGTH;
  protected readonly authorizationLength = CREDIT_NOTE_DTE_AUTHORIZATION_LENGTH;
  protected readonly reasonLength = CREDIT_NOTE_REASON_LENGTH;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly rows = signal<Row[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly form = new FormGroup({
    dteSeries: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(CREDIT_NOTE_DTE_SERIES_LENGTH)]
    }),
    dteNumber: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(CREDIT_NOTE_DTE_NUMBER_LENGTH)]
    }),
    dteAuthorization: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(CREDIT_NOTE_DTE_AUTHORIZATION_LENGTH)] }),
    noteDate: new FormControl(this.today, { nonNullable: true, validators: [Validators.required] }),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(CREDIT_NOTE_REASON_LENGTH)] })
  });

  protected readonly invoice = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.invoice : null;
  });

  ngOnInit(): void {
    void this.start();
  }

  protected async start(): Promise<void> {
    const id = this.factura();
    if (!id) {
      this.load.set({ state: 'missing' });
      return;
    }
    this.load.set({ state: 'loading' });
    try {
      const invoice = await firstValueFrom(this.api.getSupplierInvoice({ path: { id } }));
      const rows: Row[] = [];
      for (const line of invoice.lines ?? []) {
        const kind = creditableKind(line);
        if (!kind) continue;
        rows.push({
          line,
          kind,
          group: new FormGroup({
            included: new FormControl(false, { nonNullable: true }),
            quantityText: new FormControl('', { nonNullable: true }),
            amount: new FormControl<number | null>(null, { validators: [Validators.min(1), Validators.max(MAX_CREDIT_NOTE_AMOUNT)] })
          })
        });
      }
      this.rows.set(rows);
      this.load.set({ state: 'ready', invoice });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected include(row: Row, included: boolean): void {
    row.group.controls.included.setValue(included);
    if (!included) {
      row.group.controls.quantityText.setValue('');
      row.group.controls.amount.setValue(null);
    }
  }

  /** What the invoice's line holds, said beside its box: the quantity of a purchase, the amount of an expense. */
  protected held(row: Row): string {
    return row.kind === 'DEVOLUCION' ? quantityText(row.line.quantity) : `Q ${formatMoney(row.line.amount)}`;
  }

  protected kindLabel(kind: string): string {
    return this.translate.instant(`purchasing.creditNoteLineKind.${kind}`) as string;
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** Cancelar: back to where the form was opened from (UX-2), as the header's link does. */
  protected back(): void {
    void this.router.navigateByUrl(this.backLink().url);
  }

  private lines(): DraftNoteLine[] {
    return this.rows().map((row) => {
      const v = row.group.getRawValue();
      return {
        invoiceLineNo: row.line.lineNo,
        kind: row.kind,
        included: v.included,
        quantityText: v.quantityText,
        amount: v.amount,
        description: ''
      };
    });
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    const invoice = this.invoice();
    this.form.markAllAsTouched();
    if (!invoice || this.form.invalid) return;
    const lines = this.lines();
    if (!noteLinesReady(lines)) {
      this.failure.set({ key: 'purchasing.creditNoteForm.linesIncomplete', params: {} });
      return;
    }
    const v = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    try {
      const saved = await firstValueFrom(
        this.api.createSupplierCreditNote(
          { header: { 'Idempotency-Key': this.key.current() } },
          creditNoteBody({ invoiceId: invoice.id, ...v, lines })
        )
      );
      this.toast.success('purchasing.creditNoteForm.done', { number: saved.number });
      void this.router.navigate(['/compras/notas-de-credito', saved.id], carryOrigin(this.backLink()));
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      if (failure.fieldErrors.length > 0) {
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: this.shaped(failure) });
      }
      this.saving.set(false);
    }
  }

  /** A refusal's amounts as the text shows them: `available` of a line is cents of an expense, thousandths of goods. */
  private shaped(failure: ApiError): Record<string, unknown> {
    const params = { ...failure.params } as Record<string, unknown>;
    if (typeof params['available'] === 'number') params['available'] = quantityText(params['available'] as number);
    if (typeof params['requested'] === 'number') params['requested'] = quantityText(params['requested'] as number);
    return params;
  }
}
