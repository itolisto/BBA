import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router } from '@angular/router';
import type { AssociationLoanResponse, LoanDocumentResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { type ApiError, OriginNav, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PrintHeaderComponent,
  SpinnerComponent,
  TableComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { bpsToPercent } from '../members/member-rules';
import { daysBetween, documentKindOf, documentMatchesLoan } from './request-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'mismatch'; document: LoanDocumentResponse }
  | { state: 'ready'; document: LoanDocumentResponse };

/**
 * The print view of a loan's request, contract or pagaré (UC-ASO-048; ADR-0024: the browser prints, the server makes no PDF). It
 * renders only the data of `GET /loans/{id}/documents/{kind}`, so a printed document cannot differ from the approved terms, and
 * before showing it compares the document's `termsHash` with the hash of the loan's own terms (BR-ASO-018): when they differ it
 * refuses to print and says so. The wording is the web's (the server sends codes and data), marked "Modelo de prueba · pendiente de
 * revisión legal"; the hash is in the footer. "Imprimir / PDF" is the browser's print.
 */
@Component({
  selector: 'bba-document-page',
  imports: [
    BannerComponent,
    ButtonComponent,
    ErrorStateComponent,
    KeyValueComponent,
    PrintHeaderComponent,
    SpinnerComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-print-header
      [title]="title()"
      [subtitle]="'association.documents.subtitle' | translate"
      [label]="'association.documents.print' | translate"
      [cut]="cut()"
      [printable]="load().state === 'ready'"
    >
      <bba-button
        actions
        variant="text"
        icon="arrow_back"
        data-testid="page-back"
        [label]="'association.documents.back' | translate: { label: parent().label }"
        (clicked)="back()"
      />
    </bba-print-header>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner class="no-print" [label]="'association.documents.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state class="no-print" [error]="$any(load()).error" (retry)="reload()" />
      }
      @case ('mismatch') {
        <bba-banner class="no-print" tone="danger" data-testid="document-mismatch">{{
          'association.documents.mismatch' | translate
        }}</bba-banner>
      }
      @default {
        @if (document(); as d) {
          <article class="paper" data-testid="document" [attr.data-kind]="d.kind">
            <bba-banner tone="warning" data-testid="document-notice">{{
              'association.documents.notice.' + d.notice | translate
            }}</bba-banner>
            <h2 class="doc-title">{{ title() }}</h2>
            <bba-key-value data-testid="document-numbers" [items]="numbers()" />

            @switch (d.kind) {
              @case ('SOLICITUD') {
                <p data-testid="document-text">{{ 'association.documents.SOLICITUD.body' | translate: params() }}</p>
                <p>{{ 'association.documents.SOLICITUD.schedule.' + (single() ? 'SINGLE' : 'INSTALMENTS') | translate: params() }}</p>
                <p>{{ 'association.documents.SOLICITUD.purpose' | translate: params() }}</p>
                <p>{{ 'association.documents.SOLICITUD.declaration' | translate }}</p>
              }
              @case ('CONTRATO') {
                <p data-testid="document-text">{{ 'association.documents.CONTRATO.first' | translate: params() }}</p>
                <p>
                  {{ 'association.documents.CONTRATO.second' | translate: params() }}
                  {{ 'association.documents.CONTRATO.schedule.' + (single() ? 'SINGLE' : 'INSTALMENTS') | translate: params() }}
                </p>
                <p>{{ 'association.documents.CONTRATO.third' | translate }}</p>
                <p>{{ 'association.documents.CONTRATO.fourth.' + (d.promissoryNumber ? 'ISSUED' : 'PENDING') | translate: params() }}</p>
              }
              @default {
                <bba-key-value data-testid="document-stats" [items]="stats()" />
                <p data-testid="document-text">{{ 'association.documents.PAGARE.clause' | translate: params() }}</p>
                <p>{{ 'association.documents.PAGARE.place' | translate: params() }}</p>
                @if (single()) {
                  <p data-testid="document-single">
                    <strong>{{ 'association.documents.PAGARE.singleTitle' | translate: params() }}</strong>
                    {{ 'association.documents.PAGARE.singleBody' | translate: params() }}
                  </p>
                } @else {
                  <p data-testid="document-annexed">
                    <strong>{{ 'association.documents.PAGARE.annexTitle' | translate }}</strong>
                    {{ 'association.documents.PAGARE.annexBody' | translate }}
                  </p>
                }
              }
            }

            <div class="signatures">
              <div class="line">
                <span>{{ 'association.documents.signature' | translate: params() }}</span>
                <span class="text-secondary">{{ 'association.documents.signedDate' | translate }}</span>
              </div>
            </div>

            @if (!(single() && d.kind === 'PAGARE')) {
              <section class="annex">
                <h3 class="annex-title">{{ 'association.documents.annex' | translate }}</h3>
                <bba-table data-testid="document-plan" [label]="'association.documents.annex' | translate">
                  <thead>
                    <tr>
                      <th scope="col" class="num">{{ 'association.simulator.plan.number' | translate }}</th>
                      <th scope="col">{{ 'association.simulator.plan.dueOn' | translate }}</th>
                      <th scope="col" class="num">{{ 'association.simulator.plan.opening' | translate }}</th>
                      <th scope="col" class="num">{{ 'association.simulator.plan.payment' | translate }}</th>
                      <th scope="col" class="num">{{ 'association.simulator.plan.interest' | translate }}</th>
                      <th scope="col" class="num">{{ 'association.simulator.plan.capital' | translate }}</th>
                      <th scope="col" class="num">{{ 'association.simulator.plan.closing' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (row of d.plan.instalments; track row.number) {
                      <tr [attr.data-number]="row.number">
                        <th scope="row" class="num">{{ row.number }}</th>
                        <td class="cell-nowrap">{{ day(row.dueOn) }}</td>
                        <td class="num">{{ amount(row.opening) }}</td>
                        <td class="num" data-testid="document-payment">{{ amount(row.payment) }}</td>
                        <td class="num">{{ amount(row.interest) }}</td>
                        <td class="num">{{ amount(row.capital) }}</td>
                        <td class="num">{{ amount(row.closing) }}</td>
                      </tr>
                    }
                  </tbody>
                  <tfoot>
                    <tr data-testid="document-totals">
                      <th scope="row" colspan="3">{{ 'association.simulator.plan.totals' | translate }}</th>
                      <td class="num">{{ amount(d.plan.totals.payments) }}</td>
                      <td class="num">{{ amount(d.plan.totals.interest) }}</td>
                      <td class="num">{{ amount(d.plan.totals.capital) }}</td>
                      <td></td>
                    </tr>
                  </tfoot>
                </bba-table>
              </section>
            }

            <footer class="foot">
              <p>{{ 'association.documents.footer' | translate }}</p>
              <p class="mono" data-testid="document-hash">{{ 'association.documents.hash' | translate }}: {{ d.termsHash }}</p>
            </footer>
          </article>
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
    .paper {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      padding: var(--space-5);
      background: var(--bg-surface);
      border: 1px solid var(--border);
      border-radius: var(--radius-card);
    }
    .paper p {
      margin: 0;
    }
    .doc-title {
      margin: 0;
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .annex-title {
      margin: 0 0 var(--space-2);
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .annex {
      break-before: page;
    }
    .signatures {
      margin-top: var(--space-6);
    }
    .line {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      gap: var(--space-3);
      padding-top: var(--space-2);
      border-top: 1px solid var(--text-primary);
    }
    .foot {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
      overflow-wrap: anywhere;
    }
    .num {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    @media print {
      .paper {
        border: none;
        padding: 0;
      }
    }
  `
})
export class DocumentPage {
  readonly id = input.required<string>();
  readonly kind = input.required<string>();

  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly origin = inject(OriginNav);
  /** "Volver a <the page the document was opened from>", else its request. */
  private readonly opener = this.origin.back({
    url: '/asociacion/solicitudes',
    label: this.translate.instant('association.documents.request') as string
  });
  protected readonly parent = computed(() =>
    this.opener.fromOrigin ? this.opener : { ...this.opener, url: `/asociacion/solicitudes/${this.id()}` }
  );

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly document = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.document : null;
  });
  protected readonly single = computed(() => this.document()?.termMonths == null);
  private generation = 0;

  protected readonly title = computed(() => {
    const kind = documentKindOf(this.kind());
    return this.translate.instant(`association.documents.${kind ?? 'SOLICITUD'}.title`) as string;
  });
  protected readonly cut = computed(() => {
    const document = this.document();
    return document ? `${document.folio} · ${document.member.name}` : '';
  });

  /** The interpolation values every text takes, formatted for es-GT from the document's data (cents and ISO dates). */
  protected readonly params = computed<Record<string, string | number>>((): Record<string, string | number> => {
    const d = this.document();
    if (!d) return {};
    return {
      association: d.association,
      member: d.member.name,
      number: d.member.number,
      product: this.translate.instant(`association.simulator.product.${d.product}`) as string,
      amount: this.amount(d.amount),
      rate: `${bpsToPercent(d.rateBps)} %`,
      method: this.translate.instant(`association.simulator.method.${d.method}`) as string,
      date: formatDate(d.disbursedOn),
      maturity: d.maturityOn ? formatDate(d.maturityOn) : '',
      count: d.termMonths ?? 1,
      purpose: d.purpose,
      issuePlace: d.issuePlace ?? '',
      paymentPlace: d.paymentPlace ?? '',
      issueDate: d.documentDate ? formatDate(d.documentDate) : '',
      promissory: d.promissoryNumber ?? '',
      total: this.amount(d.plan.totals.payments),
      days: d.maturityOn ? daysBetween(d.disbursedOn, d.maturityOn) : 0,
      dayBase: d.dayBase ?? 365
    };
  });
  protected readonly numbers = computed<KeyValueItem[]>(() => {
    const d = this.document();
    if (!d) return [];
    const t = (key: string) => this.translate.instant(`association.requests.numbers.${key}`) as string;
    const items: KeyValueItem[] = [
      { label: t('folio'), value: d.folio, mono: true },
      { label: t('request'), value: d.requestReference ?? null, mono: true },
      { label: t('contract'), value: d.contractNumber ?? null, mono: true },
      { label: t('promissory'), value: d.promissoryNumber ?? null, mono: true }
    ];
    if (d.documentDate)
      items.push({ label: this.translate.instant('association.documents.documentDate') as string, value: formatDate(d.documentDate) });
    return items;
  });
  protected readonly stats = computed<KeyValueItem[]>(() => {
    const d = this.document();
    if (!d) return [];
    const t = (key: string) => this.translate.instant(`association.documents.PAGARE.stats.${key}`) as string;
    return [
      { label: t('capital'), value: this.amount(d.plan.totals.capital) },
      { label: t('interest'), value: this.amount(d.plan.totals.interest) },
      { label: t('total'), value: this.amount(d.plan.totals.payments) }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      this.kind();
      untracked(() => void this.reload());
    });
  }

  protected amount(cents: number): string {
    return `Q ${formatMoney(cents)}`;
  }

  protected day(iso: string): string {
    return formatDate(iso);
  }

  protected back(): void {
    void this.router.navigateByUrl(this.parent().url);
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    const kind = documentKindOf(this.kind());
    if (!kind) {
      this.load.set({ state: 'error', error: { status: 404, code: 'RESOURCE_NOT_FOUND', params: {}, fieldErrors: [], traceId: null } });
      return;
    }
    this.load.set({ state: 'loading' });
    try {
      const [loan, document] = await Promise.all([
        firstValueFrom(this.api.getAssociationLoan({ path: { id: this.id() } })),
        firstValueFrom(this.api.getAssociationLoanDocument({ path: { id: this.id(), kind } }))
      ]);
      if (generation !== this.generation) return;
      // BR-ASO-018: the document is printed only when it is the approved terms the loan holds.
      const same = await documentMatchesLoan(document, loan as AssociationLoanResponse);
      this.load.set(same ? { state: 'ready', document } : { state: 'mismatch', document });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
