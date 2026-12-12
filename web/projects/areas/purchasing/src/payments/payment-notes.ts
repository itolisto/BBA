import { ChangeDetectionStrategy, Component, DestroyRef, effect, inject, input, output, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, Validators } from '@angular/forms';
import { PayApi } from '@bba/api/pay';
import { SessionStore } from '@bba/core';
import { CheckboxComponent, MoneyInputComponent, SpinnerComponent, formatDate, formatMoney } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type NoteDraft, type NoteSource, noteSourcesOf } from './payment-notes-rules';

interface Row {
  readonly source: NoteSource;
  readonly amount: FormControl<number | null>;
}

/**
 * The notes a supplier payment may spend (UC-PAY-008 as revised by slice 14d-2, BR-PAY-052): the supplier's posted regularisation
 * notes with an open amount and its credit notes with a debit balance. A `CARGO` note or a credit note is an offset
 * ("Compensación": the bank pays less); an `ABONO` note is paid by a line ("Regularización": the bank pays more). Each is picked
 * with the amount to spend, up to what is open (the amount starts at all of it). The panel only reports the picked notes
 * (`draftsChange`); the form builds the body from them. A reader without `supplier_invoice.read` sees no panel.
 */
@Component({
  selector: 'bba-payment-notes',
  imports: [CheckboxComponent, MoneyInputComponent, SpinnerComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (loading()) {
      <bba-spinner [label]="'purchasing.paymentNotes.loading' | translate" />
    } @else if (rows().length > 0) {
      <section class="notes" data-testid="payment-notes">
        <h2 class="section-title">{{ 'purchasing.paymentNotes.title' | translate }}</h2>
        <p class="text-secondary note">{{ 'purchasing.paymentNotes.hint' | translate }}</p>
        <ul class="note-list">
          @for (row of rows(); track row.source.id) {
            <li [attr.data-note]="row.source.number">
              <bba-checkbox
                data-testid="note-pick"
                [label]="
                  'purchasing.paymentNotes.pick'
                    | translate
                      : {
                          number: row.source.number,
                          use: label('paymentNotes.use.' + row.source.use),
                          open: money(row.source.open),
                          date: date(row.source.noteDate)
                        }
                "
                [checked]="chosen().has(row.source.id)"
                (checkedChange)="toggle(row, $event)"
              />
              @if (chosen().has(row.source.id)) {
                <bba-money-input
                  class="note-amount"
                  data-testid="note-amount"
                  [label]="'purchasing.paymentNotes.amount' | translate"
                  [control]="row.amount"
                  [name]="'noteAmount'"
                />
              }
            </li>
          }
        </ul>
      </section>
    }
  `,
  styles: `
    :host {
      display: block;
    }
    .notes {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .section-title {
      margin: 0;
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .note {
      margin: 0;
    }
    .note-list {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      list-style: none;
      margin: 0;
      padding: 0;
    }
    .note-amount {
      display: block;
      max-width: 16rem;
    }
  `
})
export class PaymentNotes {
  /** The supplier whose notes are offered; null offers none. */
  readonly supplierId = input<string | null>(null);
  /** The picked notes, each with the amount typed, whenever either changes. */
  readonly draftsChange = output<NoteDraft[]>();

  private readonly api = inject(PayApi);
  private readonly session = inject(SessionStore);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly loading = signal(false);
  protected readonly rows = signal<Row[]>([]);
  protected readonly chosen = signal<ReadonlySet<string>>(new Set());
  private generation = 0;

  constructor() {
    effect(() => {
      const supplierId = this.supplierId();
      untracked(() => void this.load(supplierId));
    });
  }

  /** Every source of the supplier, read again when the supplier changes; a failure or a missing permission offers none. */
  private async load(supplierId: string | null): Promise<void> {
    const generation = ++this.generation;
    this.rows.set([]);
    this.chosen.set(new Set());
    this.emit();
    if (!supplierId || !this.session.can('supplier_invoice.read')) return;
    this.loading.set(true);
    try {
      const [regularisations, creditNotes] = await Promise.all([
        firstValueFrom(this.api.listSupplierRegularisations({ query: { supplierId, offsettable: true, sort: 'noteDate', size: 100 } })),
        firstValueFrom(this.api.listSupplierCreditNotes({ query: { supplierId, status: ['CONTABILIZADA'], sort: 'noteDate', size: 100 } }))
      ]);
      if (generation !== this.generation) return;
      const rows = noteSourcesOf(regularisations.items, creditNotes.items).map<Row>((source) => ({
        source,
        amount: new FormControl<number | null>(source.open, [Validators.min(1), Validators.max(source.open)])
      }));
      for (const row of rows) row.amount.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.emit());
      this.rows.set(rows);
    } catch {
      if (generation === this.generation) this.rows.set([]);
    } finally {
      if (generation === this.generation) this.loading.set(false);
    }
  }

  protected toggle(row: Row, on: boolean): void {
    const next = new Set(this.chosen());
    if (on) {
      next.add(row.source.id);
      row.amount.setValue(row.source.open, { emitEvent: false });
    } else next.delete(row.source.id);
    this.chosen.set(next);
    this.emit();
  }

  private emit(): void {
    const chosen = this.chosen();
    this.draftsChange.emit(
      this.rows()
        .filter((row) => chosen.has(row.source.id))
        .map((row) => ({ source: row.source, amount: row.amount.value }))
    );
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected label(key: string): string {
    return this.translate.instant(`purchasing.${key}`) as string;
  }
}
